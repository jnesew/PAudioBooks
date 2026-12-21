"""Sign or verify PAudioBooks APKs with Android hybrid signatures (v3.2)."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile

HERE = Path(__file__).resolve().parent
PACKAGE = "io.github.jnesew.paudiobooks"


def status(message):
    print(message, file=sys.stderr, flush=True)


def run(*args, **kwargs):
    return subprocess.run(args, check=True, **kwargs)


def policy_args(policy, code):
    names = ("base", "classical", "pqc")
    pins = [policy.get(name) for name in names]
    invalid = [name for name, pin in zip(names, pins)
               if not isinstance(pin, str) or not re.fullmatch("[0-9a-f]{64}", pin)]
    if invalid:
        raise ValueError("Set reviewed SHA-256 certificate pins in policy.json for " + ", ".join(invalid))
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


def hybrid_alias(role):
    prefix = os.environ.get("HYBRID_ALIAS_PREFIX")
    return f"{prefix}-{role}" if prefix else ""


def sign(tools, probe, policy, source, output, directory, base, extra=(), package=PACKAGE):
    if output.exists():
        raise FileExistsError(f"Choose a new output file. {output} already exists.")
    status(f"Checking unsigned APK {source}")
    code = inspect_apk(tools, source, package)
    expected = policy_args(policy, code)
    status(f"Checking classical and post-quantum signing lineages for version code {code}")
    run(*probe, directory, *expected)
    options = ["--hybrid-min-sdk-version", "37", *base]
    for role in ("classical", "pqc"):
        alias = hybrid_alias(role)
        key_args = ["--ks-key-alias", alias] if alias else []
        options.extend(["--next-signer", "--ks", directory / (role + ".p12"),
                        *key_args, *extra,
                        "--hybrid-signer-role", role, "--signer-lineage", directory / (role + ".lineage")])
    with tempfile.TemporaryDirectory(dir=output.parent) as temp:
        signed = Path(temp) / "signed.apk"
        status("Signing with apksigner. Match each password prompt to its key.\n"
               "  signer #1                 Original release keystore (base)\n"
               "  hybrid classical signer   RSA-4096 (classical.p12)\n"
               "  hybrid PQC signer         ML-DSA-65 (pqc.p12)\n"
               "A separate key password belongs to the same signer.")
        run(tools / "apksigner", "sign", "--out", signed, "--alignment-preserved", "true",
            "--debuggable-apk-permitted", "false", "--v4-signing-enabled", "false", *options, source)
        status("Checking signed APK alignment, signatures and certificate pins")
        if inspect_apk(tools, signed, package) != code:
            raise ValueError("Version changed during signing")
        run(*probe, signed, *expected)
        os.link(signed, output)  # Publish only verified bytes, never overwrite.


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    actions = parser.add_subparsers(dest="action", required=True)
    verify = actions.add_parser("verify", help="Check an existing hybrid APK without private keys",
                                description="Check alignment, signatures, certificate pins and rollback policy.")
    verify.add_argument("apk", type=Path, metavar="SIGNED_APK", help="Hybrid APK to verify")
    create = actions.add_parser("sign", help="Sign the unsigned Gradle release and verify the result",
                                description="Sign app/build/outputs/apk/release/app-release-unsigned.apk. "
                                            "Enter passwords only at apksigner prompts.",
                                epilog="Hybrid stores use their sole key by default. Set HYBRID_ALIAS_PREFIX "
                                       "to select PREFIX-classical and PREFIX-pqc explicitly.")
    create.add_argument("directory", type=Path, metavar="HYBRID_DIR",
                        help="Absolute directory containing classical.p12, pqc.p12 and both .lineage files")
    create.add_argument("keystore", type=Path, metavar="RELEASE_KEYSTORE",
                        help="Absolute path to the original release keystore")
    create.add_argument("alias", metavar="RELEASE_KEY_ALIAS", help="Original release key alias")
    create.add_argument("apk", type=Path, metavar="OUTPUT_APK", help="New file for the verified hybrid APK")
    args = parser.parse_args()
    if not os.environ.get("ANDROID_HOME"):
        parser.error("Set ANDROID_HOME to the Android SDK with Build Tools 37.0.0")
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
            status(f"Checking hybrid APK {args.apk} against policy.json")
            code = inspect_apk(tools, args.apk, PACKAGE)
            run(*probe, args.apk, *policy_args(policy, code))
    status(f"Verified APK v2, v3 and hybrid v3.2 signatures for {args.apk}")
    with args.apk.open("rb") as stream:
        print("Verified APK SHA-256", hashlib.file_digest(stream, "sha256").hexdigest())


if __name__ == "__main__":
    try:
        main()
    except (ValueError, OSError) as exc:
        sys.exit(f"Hybrid APK error: {exc}")
    except subprocess.CalledProcessError as exc:
        sys.exit(f"Hybrid APK check or signing failed in {Path(exc.cmd[0]).name} (exit {exc.returncode})")
