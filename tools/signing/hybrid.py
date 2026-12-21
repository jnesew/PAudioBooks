"""PAudioBooks APK signing and verification. Passwords stay with apksigner."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile

HERE = Path(__file__).resolve().parent
PACKAGE = "io.github.jnesew.paudiobooks"


def run(*args, **kwargs):
    return subprocess.run(args, check=True, **kwargs)


def policy_args(policy, code):
    pins = [policy[name] for name in ("base", "classical", "pqc")]
    if any(not isinstance(p, str) or not re.fullmatch("[0-9a-f]{64}", p) for p in pins):
        raise ValueError("Configure all three reviewed certificate SHA-256 pins in policy.json")
    if len(set(pins)) != 3:
        raise ValueError("Expected distinct certificate pins")
    cutoff = policy["remove_rollback_from_code"]
    if cutoff is not None and (type(cutoff) is not int or cutoff < 3):
        raise ValueError("Invalid rollback cutoff")
    return [*pins, str(cutoff is None or code < cutoff).lower()]


def inspect_apk(tools, apk, package):
    if not apk.is_file():
        raise ValueError("Expected an APK file")
    run(tools / "zipalign", "-c", "-P", "16", "4", apk)
    info = run(tools / "aapt2", "dump", "badging", apk, stdout=subprocess.PIPE, text=True)
    match = re.match(r"package: name='([^']+)' versionCode='([0-9]+)'", info.stdout)
    if not match or match[1] != package or int(match[2]) < 3:
        raise ValueError("Expected the intended application ID and version code >= 3")
    return int(match[2])


def compile_probe(tools, work):
    jar = tools / "lib/apksigner.jar"
    run("javac", "-proc:none", "--release", "17", "-cp", jar, "-d", work,
        HERE / "HybridSigningProbe.java")
    return ["java", "-cp", os.pathsep.join(map(str, (work, jar))), "HybridSigningProbe"]


def sign(tools, probe, policy, source, output, directory, base, extra=(), package=PACKAGE):
    if output.exists():
        raise FileExistsError(output)
    code = inspect_apk(tools, source, package)
    expected = policy_args(policy, code)
    run(*probe, directory, *expected)
    options = ["--hybrid-min-sdk-version", "37", *base]
    for role in ("classical", "pqc"):
        options.extend(["--next-signer", "--ks", directory / (role + ".p12"),
                        "--ks-key-alias", "paudiobooks-" + role, *extra,
                        "--hybrid-signer-role", role, "--signer-lineage", directory / (role + ".lineage")])
    with tempfile.TemporaryDirectory(dir=output.parent) as temp:
        signed = Path(temp) / "signed.apk"
        run(tools / "apksigner", "sign", "--out", signed, "--alignment-preserved", "true",
            "--debuggable-apk-permitted", "false", "--v4-signing-enabled", "false", *options, source)
        if inspect_apk(tools, signed, package) != code:
            raise ValueError("Version changed during signing")
        run(*probe, signed, *expected)
        os.link(signed, output)  # Publish only verified bytes, never overwrite.


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    actions = parser.add_subparsers(dest="action", required=True)
    actions.add_parser("verify").add_argument("apk", type=Path)
    create = actions.add_parser("sign")
    create.add_argument("directory", type=Path)
    create.add_argument("keystore", type=Path)
    create.add_argument("alias")
    create.add_argument("apk", type=Path)
    args = parser.parse_args()
    tools = Path(os.environ["ANDROID_HOME"]).resolve() / "build-tools/37.0.0"
    policy = json.loads((HERE / "policy.json").read_text())
    with tempfile.TemporaryDirectory() as temp:
        probe = compile_probe(tools, Path(temp))
        if args.action == "sign":
            for path in (args.directory, args.keystore):
                if not path.is_absolute() or path.resolve().is_relative_to(HERE.parents[1]):
                    parser.error("Use absolute signing paths outside the checkout")
            source = HERE.parents[1] / "app/build/outputs/apk/release/app-release-unsigned.apk"
            sign(tools, probe, policy, source, args.apk, args.directory,
                 ["--ks", args.keystore, "--ks-key-alias", args.alias])
        else:
            code = inspect_apk(tools, args.apk, PACKAGE)
            run(*probe, args.apk, *policy_args(policy, code))
    with args.apk.open("rb") as stream:
        print("Verified APK SHA-256", hashlib.file_digest(stream, "sha256").hexdigest())


if __name__ == "__main__":
    main()
