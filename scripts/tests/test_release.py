"""Offline release checks. No GitHub credentials or production keys."""
import contextlib
import io
import json
from pathlib import Path
import shlex
import shutil
import sys
from types import SimpleNamespace
import tempfile
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import prepare_obtainium_release as release


class ReleaseTests(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        (self.root / "app").mkdir()
        (self.root / "docs").mkdir()
        (self.root / release.BUILD).write_text(
            f'applicationId = "{release.hybrid.PACKAGE}"\n    versionName = "1.2.3"\n    versionCode = 4\n')
        (self.root / "CHANGELOG.md").write_text("# Changes\n\n## 1.2.3 — 2026-01-03\n\nReviewed.\n")
        (self.root / "docs/RELEASE-NOTES-1.2.3.md").write_text("# PAudioBooks 1.2.3\n\nNotes.\n")
        self.history = [{"tag": "v1.2.2", "version_name": "1.2.2", "version_code": 3, "prerelease": True}]

    def test_bump_counts_prereleases_and_requires_review(self):
        self.assertEqual(release.read_version(self.root), ("1.2.3", 4))
        release.bump(self.root, "1.2.3", 4, [{"version_name": "1.9.9", "version_code": 20,
                                            "prerelease": True}], "minor")
        self.assertEqual(release.read_version(self.root), ("1.10.0", 21))
        with self.assertRaises(release.ReleaseError):
            release.validate_notes(self.root, "1.10.0", False)
        with self.assertRaises(release.ReleaseError):
            release.bump(self.root, "1.2.3", 4, [{"version_name": "1.9.9", "version_code": 20}], "minor")

    def test_history(self):
        self.assertTrue(release.validate_history(self.history, "1.2.2", 3))
        self.assertFalse(release.validate_history(self.history, "1.2.3", 4))
        for name, code in [("1.2.1", 4), ("1.2.3", 3), ("1.2.2", 4)]:
            with self.assertRaises(release.ReleaseError):
                release.validate_history(self.history, name, code)

    def test_published_cache_checks_identity_and_ignores_drafts(self):
        cache = self.root / "dist/release-cache"
        cache.mkdir(parents=True)
        apk = cache / "17.apk"
        apk.write_bytes(b"published fixture")
        asset = {"id": 17, "name": "audio.apk", "digest": "sha256:" + release.digest(apk)}
        pages = [[{"draft": True}], [{"draft": False, "tag_name": "v0.1.1",
                                     "prerelease": True, "assets": [asset]}]]
        info = dict(package=release.hybrid.PACKAGE, version_name="0.1.1", version_code=2, debuggable=False)
        pin = "f" * 64
        with patch.object(release, "repository", return_value="owner/repo"), \
                patch.object(release, "apk_info", return_value=info), patch.object(release, "run") as run:
            for expected in [pin, "a" * 64]:
                run.side_effect = [SimpleNamespace(stdout=json.dumps(pages)),
                                   SimpleNamespace(stdout="V3.0 Signer: certificate SHA-256 digest: " + pin)]
                if expected == pin:
                    _, records, assets = release.published(self.root, self.root, [], {"base": expected})
                    self.assertEqual(len(records), 1)
                    self.assertTrue(records[0]["prerelease"])
                    self.assertEqual(assets["v0.1.1"], apk)
                else:
                    with self.assertRaises(release.ReleaseError):
                        release.published(self.root, self.root, [], {"base": expected})

    def test_channels(self):
        for args, prerelease in [([], True), (["--prerelease"], True), (["--stable"], False)]:
            parsed = release.parse_args(args)
            cmd = release.publish_command("owner/repo", self.root, self.root / "file name.apk",
                                          "v1.2.3", parsed.prerelease)
            self.assertEqual("--prerelease" in shlex.split(cmd), prerelease)
            self.assertIn("--verify-tag", shlex.split(cmd))
        with contextlib.redirect_stderr(io.StringIO()), self.assertRaises(SystemExit):
            release.parse_args(["--candidate", "--stable"])

    def test_unreleased_notes(self):
        (self.root / "CHANGELOG.md").write_text("## 1.2.3 (unreleased)\n\nComplete.\n")
        release.validate_notes(self.root, "1.2.3", False)
        with self.assertRaises(release.ReleaseError):
            release.validate_notes(self.root, "1.2.3", True)

    def test_candidate_promotion(self):
        # Exercise bundle creation and reuse independently of the SDK integration tests.
        policy = dict(base="a"*64, classical="b"*64, pqc="c"*64, remove_rollback_from_code=None)
        info = dict(package=release.hybrid.PACKAGE, version_name="1.2.3", version_code=4, debuggable=False)
        unsigned = self.root / "unsigned.apk"
        unsigned.write_bytes(b"fixture")
        (self.root / "dist").mkdir()

        def fake_sign(tools, probe, pins, source, output):
            shutil.copyfile(source, output)

        with contextlib.ExitStack() as stack:
            for name, value in [("published", ("owner/repo", self.history, {})), ("git", "tree"),
                                ("signing_settings", ()), ("build", unsigned), ("apk_info", info),
                                ("remote_source", None), ("clean_commit", None), ("run", None)]:
                stack.enter_context(patch.object(release, name, return_value=value))
            stack.enter_context(patch.object(release.hybrid, "run"))
            stack.enter_context(patch.object(sys.stdin, "isatty", return_value=True))
            sign = stack.enter_context(patch.object(release.hybrid, "sign", side_effect=fake_sign))
            verify = stack.enter_context(patch.object(release, "verify_signed"))
            sdk = stack.enter_context(patch.object(release.subprocess, "run"))
            sdk.return_value.returncode = 1
            sdk.return_value.stdout = "Missing META-INF/MANIFEST.MF"
            sdk.return_value.stderr = ""
            for args, commit in [(["--candidate"], "before"), (["--prerelease"], "after")]:
                with tempfile.TemporaryDirectory(dir=self.root) as work:
                    release.stage(self.root, release.parse_args(args), Path(work), self.root, {}, [],
                                  policy, "1.2.3", 4, commit)
            sign.assert_called_once()
            self.assertEqual(verify.call_count, 2)
        public = self.root / "dist/obtainium-v1.2.3"
        manifest = json.loads((public / "release.json").read_text())
        self.assertTrue(manifest["publishable"] and manifest["prerelease"])
        self.assertEqual(manifest["commit"], "after")
        apk = release.check_existing_bundle(public, "after", "1.2.3", 4, policy["base"])
        apk.write_bytes(b"changed")
        with self.assertRaises(release.ReleaseError):
            release.check_existing_bundle(public, "after", "1.2.3", 4, policy["base"])
        with self.assertRaises(release.ReleaseError):
            release.check_existing_bundle(self.root / "dist/candidate-v1.2.3", "after", "1.2.3",
                                          4, policy["base"], candidate_tree="different")
