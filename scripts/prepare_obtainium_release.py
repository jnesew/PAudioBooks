#!/usr/bin/env python3
"""Prepare local PAudioBooks bundles. Never tag, push or publish."""
import argparse
import datetime
import hashlib
import json
import os
from pathlib import Path
import re
import shlex
import shutil
import subprocess
import sys
import tempfile

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "tools/signing"))
import hybrid

BUILD = Path("app/build.gradle.kts")
LOCAL = Path("signing/release.local.json")
MAX_CODE = 2_100_000_000
STABLE = r"(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)"
VERSION = r'^([ \t]*versionName[ \t]*=[ \t]*)"([^"]+)"[ \t]*$'
CODE = r"^([ \t]*versionCode[ \t]*=[ \t]*)([1-9]\d*)[ \t]*$"


class ReleaseError(Exception):
    pass


def require(condition, message):
    if not condition:
        raise ReleaseError(message)


def version(value):
    require(re.fullmatch(STABLE, value), f"Expected X.Y.Z, got {value!r}.")
    return tuple(map(int, value.split(".")))


def read_version(root):
    text = (root / BUILD).read_text()
    names = re.findall(VERSION, text, re.M)
    codes = re.findall(CODE, text, re.M)
    packages = re.findall(r'^\s*applicationId\s*=\s*"([^"]+)"', text, re.M)
    require(len(names) == len(codes) == 1 and packages == [hybrid.PACKAGE],
            "Check applicationId, versionName and versionCode in app/build.gradle.kts.")
    name, code = names[0][1], int(codes[0][1])
    version(name)
    require(code <= MAX_CODE, "Android version code out of range.")
    return name, code


def validate_notes(root, name, public):
    notes = root / f"docs/RELEASE-NOTES-{name}.md"
    text = notes.read_text()
    require(text.startswith(f"# PAudioBooks {name}\n") and text.partition("\n")[2].strip(),
            "Release notes need the correct version heading and content.")
    log = (root / "CHANGELOG.md").read_text()
    match = re.search(r"^## " + re.escape(name) + r" ([^\n]+)\n(.*?)(?=^## |\Z)", log, re.M | re.S)
    require(match and match[2].strip(), "Missing changelog entry.")
    if public or match[1] != "(unreleased)":
        require(re.fullmatch(r"[—-] \d{4}-\d{2}-\d{2}", match[1]), "Date the changelog before public staging.")
        datetime.date.fromisoformat(match[1][2:])
    require(not re.search(r"\b(TODO|TBD|FIXME)\b", text + "\n" + match[2], re.I), "Finish the release notes.")
    return notes


def bump(root, name, code, records, kind):
    parts = list(max([version(name)] + [version(r["version_name"]) for r in records]))
    index = ("major", "minor", "patch").index(kind)
    parts[index] += 1
    parts[index + 1:] = [0] * (2 - index)
    new_name = ".".join(map(str, parts))
    new_code = max([code] + [r["version_code"] for r in records]) + 1
    require(new_code <= MAX_CODE, "No supported version code remains.")
    notes = root / f"docs/RELEASE-NOTES-{new_name}.md"
    log = root / "CHANGELOG.md"
    text = log.read_text()
    require(not notes.exists() and not notes.is_symlink() and
            not re.search(r"^## " + re.escape(new_name) + r"(?: |$)", text, re.M),
            "Release notes or changelog entry already exist.")
    first = re.search(r"^## ", text, re.M)
    require(first, "Missing changelog sections.")
    entry = f"## {new_name} (unreleased)\n\n- TODO: Summarize changes.\n\n"
    build = root / BUILD
    updated = re.sub(VERSION, lambda m: m[1] + f'"{new_name}"', build.read_text(), flags=re.M)
    updated = re.sub(CODE, lambda m: m[1] + str(new_code), updated, flags=re.M)
    files = {notes: f"# PAudioBooks {new_name}\n\nTODO: Write release notes.\n",
             log: text[:first.start()] + entry + text[first.start():], build: updated}
    originals = {path: path.read_bytes() if path.exists() else None for path in files}
    try:
        for path, value in files.items():
            path.write_text(value)
    except BaseException:
        for path, data in originals.items():
            if data is None:
                path.unlink(missing_ok=True)
            else:
                path.write_bytes(data)
        raise
    print(f"Prepared v{new_name}, code {new_code}. Review the three edited files.")


def digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def run(root, args, capture=True, check=True):
    return subprocess.run(args, cwd=root, text=True, stdout=subprocess.PIPE if capture else None, check=check)


def git(root, *args):
    return run(root, ["git", *args]).stdout.strip()


def clean_commit(root, expected=None):
    require(not git(root, "status", "--porcelain", "--untracked-files=normal"),
            "Commit source-tree changes before release preparation.")
    commit = git(root, "rev-parse", "HEAD")
    require(expected is None or commit == expected, "HEAD changed during release preparation.")
    return commit


def repository(root):
    url = git(root, "config", "--get", "remote.origin.url")
    match = re.fullmatch(
        r"(?:https://github\.com/|git@github\.com:|ssh://git@github\.com/)"
        r"([A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+?)(?:\.git)?/?", url)
    require(match, "origin must identify a GitHub repository over HTTPS or SSH.")
    return match.group(1)


def apk_info(root, tools, apk):
    badging = run(root, [tools / "aapt2", "dump", "badging", apk]).stdout
    line = next((line for line in badging.splitlines() if line.startswith("package: ")), "")
    fields = dict(re.findall(r"(\w+)='([^']*)'", line))
    require(all(key in fields for key in ("name", "versionCode", "versionName")),
            f"Cannot read APK package/version: {apk.name}")
    require(re.fullmatch(r"[1-9]\d*", fields["versionCode"]), "Invalid APK version code.")
    return {"package": fields["name"], "version_name": fields["versionName"],
            "version_code": int(fields["versionCode"]), "debuggable": "application-debuggable" in badging}


def published(root, tools, probe, policy):
    repo = repository(root)
    pages = json.loads(run(root, ["gh", "api", "--hostname", "github.com", f"repos/{repo}/releases",
                                  "--paginate", "--slurp"]).stdout)
    records, assets = [], {}
    cache = root / "dist/release-cache"
    require(not cache.is_symlink(), "Invalid release cache.")
    cache.mkdir(parents=True, exist_ok=True)
    for release in (item for page in pages for item in page if not item["draft"]):
        tag = release["tag_name"]
        require(tag.startswith("v"), "Unexpected release tag.")
        version(tag[1:])
        apks = [a for a in release["assets"] if a["name"].lower().endswith(".apk")]
        require(len(apks) == 1, f"Expected exactly one published APK for {tag}.")
        asset = apks[0]
        checksum = asset.get("digest") or ""
        require(re.fullmatch(r"sha256:[0-9a-f]{64}", checksum), f"Missing GitHub APK digest for {tag}.")
        path = cache / f"{int(asset['id'])}.apk"
        require(not path.is_symlink(), "Invalid cached APK.")
        if not path.is_file() or digest(path) != checksum[7:]:
            with tempfile.TemporaryDirectory(dir=cache) as temp:
                download = Path(temp) / "download.apk"
                with download.open("wb") as stream:
                    subprocess.run(["gh", "api", "--hostname", "github.com",
                                    f"repos/{repo}/releases/assets/{int(asset['id'])}",
                                    "-H", "Accept: application/octet-stream"], stdout=stream, check=True)
                require(digest(download) == checksum[7:], f"Wrong download digest for {tag}.")
                download.replace(path)
        info = apk_info(root, tools, path)
        require(info["package"] == hybrid.PACKAGE and info["version_name"] == tag[1:] and not info["debuggable"],
                f"Unexpected published APK identity for {tag}.")
        code = info["version_code"]
        if code >= 3:
            hybrid.run(*probe, path, *hybrid.policy_args(policy, code))
        else:
            output = run(root, [tools / "apksigner", "verify", "--print-certs", path]).stdout
            pins = re.findall(r"^.*?certificate SHA-256 digest: ([0-9a-f]{64})$", output, re.M)
            require(pins == [policy["base"]], f"Wrong original signing certificate for {tag}.")
        info.update(tag=tag, prerelease=release["prerelease"], sha256=checksum[7:],
                    certificate_sha256=policy["base"])
        records.append(info)
        assets[tag] = path
    require(records, "No published APK baseline. Establish the first release manually.")
    require(len(assets) == len(records) and len({r["version_code"] for r in records}) == len(records),
            "Conflicting published tags or version codes.")
    return repo, records, assets


def validate_history(records, name, code):
    latest = max(records, key=lambda r: version(r["version_name"]))
    require(version(name) >= version(latest["version_name"]), "A newer version is published.")
    same = latest["version_name"] == name
    maximum = max(r["version_code"] for r in records)
    if same:
        require(code == maximum == latest["version_code"], "Published version code differs.")
    else:
        require(code > maximum, f"Version code must exceed {maximum}.")
    return same


def signing_settings(root, probe, policy, code, setup=False, inspect=False):
    local = root / LOCAL
    require(not local.is_symlink() and local.parent.resolve().is_relative_to(root),
            "Use a regular local signing configuration.")
    saved = json.loads(local.read_text()) if local.exists() else {}
    names = ("RELEASE_KEYSTORE", "RELEASE_KEY_ALIAS", "HYBRID_DIR")
    if local.exists():
        require(isinstance(saved, dict) and set(saved) == set(names)
                and all(isinstance(value, str) and value for value in saved.values()),
                "Unexpected local settings. Store only paths and alias.")
    config = {}
    for key in names:
        value = os.environ.get(key) or saved.get(key)
        if not value and setup:
            value = input(f"{key}: ").strip()
        require(isinstance(value, str) and value, f"Set {key} or run --setup.")
        config[key] = value
    store, alias, directory = Path(config[names[0]]), config[names[1]], Path(config[names[2]])
    keys = [("Original release", store, alias, policy["base"])]
    for role in ("classical", "pqc"):
        keys.append((role.upper(), directory / f"{role}.p12", hybrid.hybrid_alias(role), policy[role]))
    for path in [k[1] for k in keys] + [directory / f"{r}.lineage" for r in ("classical", "pqc")]:
        require(path.is_absolute() and path.is_file() and not path.resolve().is_relative_to(root),
                f"Expected external signing file for {path.name}.")
    hybrid.run(*probe, directory, *hybrid.policy_args(policy, code))
    if setup or inspect:
        for label, path, key, pin in keys:
            hybrid.run("java", "--source", "17", root / "tools/signing/SigningKeyProbe.java",
                       label, path, key, pin)
    if setup:
        require(run(root, ["git", "check-ignore", "-q", "--", LOCAL], check=False).returncode == 0,
                "Signing configuration must be untracked and ignored.")
        local.parent.mkdir(exist_ok=True)
        with tempfile.TemporaryDirectory(dir=local.parent) as temp:
            path = Path(temp) / "settings"
            path.write_text(json.dumps(config, indent=2) + "\n")
            path.chmod(0o600)
            path.replace(local)
        print(f"Verified signers. Saved only paths and alias to {LOCAL}.")
    return directory, ["--ks", store, "--ks-key-alias", alias]


def remote_source(root, tag, commit, branch="main"):
    remote_ref = f"refs/remotes/origin/{branch}"
    git(root, "fetch", "--no-tags", "origin", f"+refs/heads/{branch}:{remote_ref}")
    result = run(root, ["git", "merge-base", "--is-ancestor", commit, remote_ref], check=False)
    require(result.returncode == 0, f"Release commit is not on remote {branch}; push/merge the source first.")
    local = run(root, ["git", "rev-parse", "--verify", f"refs/tags/{tag}^{{commit}}"], check=False)
    require(local.returncode == 0 and local.stdout.strip() == commit, f"HEAD needs the exact local tag {tag}.")
    refs = dict(line.split()[::-1] for line in git(root, "ls-remote", "--tags", "origin", f"refs/tags/{tag}", f"refs/tags/{tag}^{{}}").splitlines())
    require((refs.get(f"refs/tags/{tag}^{{}}") or refs.get(f"refs/tags/{tag}")) == commit,
            f"Push the exact tag {tag} to origin before public release preparation.")


def finish_bundle(staging, destination):
    """Never overwrite a staged release. Identical, complete reruns are harmless."""
    if destination.exists() or destination.is_symlink():
        require(destination.is_dir() and not destination.is_symlink(), "Staging destination is not a regular directory.")
        old = {p.name: digest(p) for p in destination.iterdir() if p.is_file() and not p.is_symlink()}
        new = {p.name: digest(p) for p in staging.iterdir()}
        require(len(list(destination.iterdir())) == len(old) and old == new,
                f"Conflicting output already exists at {destination}; nothing was overwritten.")
        return
    staging.rename(destination)


def check_existing_bundle(destination, commit, name, code, expected, *, candidate_tree=None):
    require(not destination.is_symlink(), "Staging destination must not be a symbolic link.")
    if not destination.exists():
        return
    require(destination.is_dir() and not destination.is_symlink(), "Staging destination is not a regular directory.")
    path = destination / "release.json"
    require(path.is_file() and not path.is_symlink(),
            f"Existing output has no release manifest: {destination}; nothing will be overwritten.")
    manifest = json.loads(path.read_text(encoding="utf-8"))
    # Signing/amending the Git commit can change its hash without changing the source tree.
    source = {"tree": candidate_tree} if candidate_tree else {"commit": commit}
    require(all(manifest.get(key) == value for key, value in {
        **source, "version_name": name, "version_code": code,
        "certificate_sha256": expected, "publishable": expected is not None and not candidate_tree,
    }.items()), "Existing bundle belongs to a different source/version/certificate; nothing will be overwritten.")
    files = manifest.get("files", {})
    require(isinstance(files, dict) and len(files) == 2 and "release-notes.md" in files,
            "Expected an APK and release notes in the existing inventory.")
    for filename, sha256 in files.items():
        require(Path(filename).name == filename, "Invalid filename in existing bundle manifest.")
        item = destination / filename
        require(item.is_file() and not item.is_symlink() and digest(item) == sha256,
                "Existing bundle is incomplete or modified; nothing will be overwritten.")
    apks = [filename for filename in files if filename.endswith(".apk")]
    require(len(apks) == 1, "Existing bundle must contain exactly one APK.")
    checksum = apks[0] + ".sha256"
    require({p.name for p in destination.iterdir()} == set(files) | {"release.json", checksum},
            "Existing bundle has unexpected or missing files.")
    require(not (destination / checksum).is_symlink() and (destination / checksum).read_text(encoding="ascii") == f"{files[apks[0]]}  {apks[0]}\n",
            "Existing bundle checksum was modified.")
    return destination / apks[0]


def toolchain(root):
    require(os.environ.get("ANDROID_HOME"), "Set ANDROID_HOME.")
    sdk = Path(os.environ["ANDROID_HOME"]).resolve()
    tools = sdk / "build-tools/37.0.0"
    require((sdk / "platforms/android-37.0/android.jar").is_file(), "Install Android SDK Platform 37.0.")
    for revision in ("36.0.0", "37.0.0"):
        for tool in ("apksigner", "aapt2", "zipalign"):
            require(os.access(sdk / "build-tools" / revision / tool, os.X_OK), f"Install Build Tools {revision}.")
    java = run(root, ["java", "--version"]).stdout.splitlines()[0]
    require(re.search(r"\b17[. ]", java) and run(root, ["javac", "-version"]).stdout.startswith("javac 17"),
            "Select JDK 17 for JAVA_HOME and PATH.")
    wrapper = (root / "gradle/wrapper/gradle-wrapper.properties").read_text()
    catalog = (root / "gradle/libs.versions.toml").read_text()
    return tools, {"java": java, "platform": 37, "build_tools": "36.0.0", "signing_build_tools": "37.0.0",
                   "gradle": re.search(r"gradle-([\d.]+)-bin.zip", wrapper)[1],
                   "agp": re.search(r'^agp = "([\d.]+)"', catalog, re.M)[1]}


def build(root, work, commit):
    gradle = ["./gradlew", "--offline", "--no-daemon", "--no-build-cache",
              "--dependency-verification", "strict", "--console", "plain"]
    outputs = []
    for index in (1, 2):
        checkout = work / f"source-{index}"
        checkout.mkdir()
        archive = work / "source.tar"
        run(root, ["git", "archive", "--format=tar", "-o", archive, commit])
        run(checkout, ["tar", "-xf", archive])
        tasks = [":app:assembleRelease"]
        if index == 1:
            schemas = checkout / "app/schemas"
            before = {p: digest(p) for p in schemas.rglob("*.json")}
            tasks.extend([":app:lintRelease", ":app:testDebugUnitTest", ":app:processReleaseMainManifest"])
        print(f"Unsigned release build {index}/2", flush=True)
        run(checkout, gradle + tasks, capture=False)
        if index == 1:
            require(before == {p: digest(p) for p in schemas.rglob("*.json")}, "Room schemas changed.")
            deps = work / "dependencies.txt"
            deps.write_text(run(checkout, gradle + [":app:dependencies", "--configuration",
                                                     "releaseRuntimeClasspath"]).stdout)
            manifest = "app/build/intermediates/merged_manifest/release/processReleaseMainManifest/AndroidManifest.xml"
            run(checkout, [sys.executable, "tools/verification/check_release.py", manifest, deps], capture=False)
            run(checkout, [sys.executable, "-m", "unittest", "discover", "-s", "tools/verification"], capture=False)
        outputs.append(checkout / "app/build/outputs/apk/release/app-release-unsigned.apk")
    require(digest(outputs[0]) == digest(outputs[1]), "Independent unsigned APKs differ.")
    return outputs[0]


def verify_signed(root, tools, probe, policy, apk, unsigned, info):
    require(apk_info(root, tools, apk) == info, "Signed APK identity differs from unsigned build.")
    hybrid.run(*probe, apk, *hybrid.policy_args(policy, info["version_code"]))
    run(root, [tools / "zipalign", "-c", "-P", "16", "4", apk])
    run(root, [sys.executable, "scripts/compare_apk_signatures.py", "--exact",
               "--apksigner", tools / "apksigner", apk, unsigned], capture=False)


def bundle_path(root, name, commit, mode):
    suffix = f"-{commit[:12]}" if mode == "development" else ""
    return root / "dist" / f"{mode}-v{name}{suffix}"


def publish_command(repo, destination, apk, tag, prerelease):
    command = ["gh", "release", "create", tag, apk, str(apk) + ".sha256", destination / "release.json",
               "--repo", repo, "--verify-tag", "--title", tag, "--notes-file", destination / "release-notes.md"]
    if prerelease:
        command.append("--prerelease")
    return shlex.join(map(str, command))


def stage(root, args, work, tools, tool_info, probe, policy, name, code, commit):
    tree = git(root, "rev-parse", "HEAD^{tree}")
    mode = "development" if args.development else "candidate" if args.candidate else "obtainium"
    public = mode == "obtainium"
    tag = f"v{name}"
    target = bundle_path(root, name, commit, mode)
    notes = validate_notes(root, name, public)
    reuse = expected = None
    rebuilding = False
    baseline = []
    if args.development:
        check_existing_bundle(target, commit, name, code, None)
    else:
        require(code >= 3, "Hybrid releases start at version code 3.")
        hybrid.policy_args(policy, code)
        expected = policy["base"]
        repo, records, assets = published(root, tools, probe, policy)
        rebuilding = validate_history(records, name, code)
        baseline = [r for r in records if r["tag"] != tag]
        require(not rebuilding or public, "Use public mode for an exact rebuild.")
        if public:
            remote_source(root, tag, commit)
        run(root, [sys.executable, "scripts/compare_apk_signatures.py", "--check"], capture=False)
        prior = check_existing_bundle(bundle_path(root, name, commit, "obtainium"), commit, name, code, expected)
        tested = check_existing_bundle(bundle_path(root, name, commit, "candidate"), commit, name, code,
                                        expected, candidate_tree=tree)
        if rebuilding:
            args.prerelease = next(r["prerelease"] for r in records if r["tag"] == tag)
        saved = [p for p in (assets.get(tag), prior, tested) if p]
        if saved:
            reuse = saved[0]
            reuse_hash = digest(reuse)
            require(all(digest(p) == reuse_hash for p in saved), "Saved and published APKs disagree.")
            hybrid.run(*probe, reuse, *hybrid.policy_args(policy, code))
            print(f"Reusing verified APK {reuse_hash}")
        else:
            settings = signing_settings(root, probe, policy, code, inspect=args.check)
    clean_commit(root, commit)
    if args.check:
        print(f"Preflight passed for {mode} {tag}, code {code}. No build or signing performed.")
        return
    unsigned = build(root, work, commit)
    info = apk_info(root, tools, unsigned)
    require(info == {"package": hybrid.PACKAGE, "version_name": name, "version_code": code, "debuggable": False},
            "Unexpected unsigned APK identity.")
    run(root, [tools / "zipalign", "-c", "-P", "16", "4", unsigned])
    result = subprocess.run([tools / "apksigner", "verify", unsigned], capture_output=True, text=True)
    require(result.returncode != 0 and "Missing META-INF/MANIFEST.MF" in result.stdout + result.stderr,
            "Expected unsigned Gradle output.")
    clean_commit(root, commit)
    staging = work / "bundle"
    staging.mkdir()
    suffix = "-development-unsigned" if args.development else ""
    apk = staging / f"PAudioBooks-{tag}{suffix}.apk"
    if args.development:
        shutil.copyfile(unsigned, apk)
    else:
        if reuse:
            shutil.copyfile(reuse, apk)
            require(digest(apk) == reuse_hash, "Saved APK changed.")
        else:
            require(sys.stdin.isatty(), "Use a terminal for interactive signing.")
            hybrid.sign(tools, probe, policy, unsigned, apk, *settings)
        verify_signed(root, tools, probe, policy, apk, unsigned, info)
        require(published(root, tools, probe, policy)[:2] == (repo, records),
                "Release history changed during preparation.")
        if public:
            remote_source(root, tag, commit)
    shutil.copyfile(notes, staging / "release-notes.md")
    checks = dict.fromkeys(("release_lint", "unit_tests", "room_schemas", "release_boundary",
                            "independent_reproducibility"), "passed")
    checks.update(connected_android_tests="not_run", manual_device_tests="not_run",
                  hybrid_verification="not_run" if args.development else "passed",
                  exact_signature_transfer="not_run" if args.development else "passed")
    manifest = {"schema": 1, "publishable": public, "tag": tag if public else None,
                "prerelease": args.prerelease if public else None, "commit": commit, "tree": tree,
                **info, "certificate_sha256": expected, "unsigned_sha256": digest(unsigned),
                "toolchain": tool_info, "checks": checks, "published_baseline": baseline,
                "files": {p.name: digest(p) for p in sorted(staging.iterdir())}}
    if expected:
        # Only known public certificate metadata belongs in a distribution bundle.
        manifest["hybrid_signing"] = {role: policy[role] for role in ("base", "classical", "pqc")}
        manifest["hybrid_signing"]["rollback"] = hybrid.policy_args(policy, code)[3] == "true"
    (staging / "release.json").write_text(json.dumps(manifest, indent=2, sort_keys=True) + "\n")
    (staging / (apk.name + ".sha256")).write_text(f"{digest(apk)}  {apk.name}\n")
    clean_commit(root, commit)
    finish_bundle(staging, target)
    print(f"Prepared {mode} bundle at {target}")
    if public and not rebuilding:
        print("After device testing and review, publish manually with:")
        print(publish_command(repo, target, target / apk.name, tag, args.prerelease))


def parse_args(argv=None):
    parser = argparse.ArgumentParser(prog="scripts/prepare-obtainium-release.sh", description=__doc__, allow_abbrev=False,
                                     epilog="Default: prepare the tagged Obtainium release as a prerelease.")
    action = parser.add_mutually_exclusive_group()
    action.add_argument("--setup", action="store_true", help="Verify keys and save only local paths and alias")
    action.add_argument("--check", action="store_true", help="Run preflight without building or signing")
    action.add_argument("--bump", choices=("patch", "minor", "major"), help="Start a cycle and draft release notes")
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--development", action="store_true", help="Offline unsigned development bundle")
    mode.add_argument("--candidate", action="store_true", help="Signed test APK before pushing or tagging")
    channel = parser.add_mutually_exclusive_group()
    channel.add_argument("--prerelease", dest="prerelease", action="store_true", help="Suggest a GitHub prerelease")
    channel.add_argument("--stable", dest="prerelease", action="store_false", help="Suggest a stable GitHub release")
    parser.set_defaults(prerelease=None)
    args = parser.parse_args(argv)
    if (args.setup or args.bump) and (args.development or args.candidate):
        parser.error("Choose a build mode only for preparation or --check.")
    if args.prerelease is not None and (args.setup or args.bump or args.development or args.candidate):
        parser.error("Select a release channel only for public staging.")
    args.prerelease = args.prerelease is not False
    return args


def prepare(root, args):
    name, code = read_version(root)
    if os.environ.get("JAVA_HOME"):
        os.environ["PATH"] = str(Path(os.environ["JAVA_HOME"]) / "bin") + os.pathsep + os.environ["PATH"]
    tools, info = toolchain(root)
    policy = json.loads((root / "tools/signing/policy.json").read_text()) if not args.development else None
    if args.setup:
        with tempfile.TemporaryDirectory() as temp:
            probe = hybrid.compile_probe(tools, Path(temp))
            hybrid.policy_args(policy, code)
            signing_settings(root, probe, policy, code, setup=True)
        return
    commit = clean_commit(root)
    dist = root / "dist"
    require(not dist.is_symlink(), "dist must be a local directory.")
    require(run(root, ["git", "check-ignore", "-q", "--", "dist/release.json"], check=False).returncode == 0,
            "Release output must be ignored by Git.")
    dist.mkdir(exist_ok=True)
    lock = dist / ".release-preparation.lock"
    try:
        lock.mkdir()
    except FileExistsError as error:
        raise ReleaseError("Inspect dist/.release-preparation.lock for another active run.") from error
    try:
        with tempfile.TemporaryDirectory(prefix=".release-", dir=dist) as temp:
            work = Path(temp)
            probe = None if args.development else hybrid.compile_probe(tools, work)
            if args.bump:
                _, records, _ = published(root, tools, probe, policy)
                clean_commit(root, commit)
                bump(root, name, code, records, args.bump)
                return
            stage(root, args, work, tools, info, probe, policy, name, code, commit)
    finally:
        lock.rmdir()


if __name__ == "__main__":
    try:
        prepare(ROOT, parse_args())
    except subprocess.CalledProcessError as error:
        sys.exit(f"Release preparation failed in {Path(error.cmd[0]).name} (exit {error.returncode}).")
    except (ReleaseError, OSError, ValueError, KeyError, EOFError) as error:
        sys.exit(f"Release preparation failed: {error}")
    except KeyboardInterrupt:
        sys.exit("Release preparation interrupted.")
