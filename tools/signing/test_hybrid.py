"""Host integration tests using only ephemeral keys and a code-free fixture."""
import hashlib
import os
from pathlib import Path
import secrets
import subprocess
import tempfile
import unittest
import unittest.mock

import hybrid


class HybridTest(unittest.TestCase):
    def test_rollout(self):
        sdk = Path(os.environ["ANDROID_HOME"]).resolve()
        tools = sdk / "build-tools/37.0.0"
        signer = tools / "apksigner"
        with tempfile.TemporaryDirectory() as temp:
            work = Path(temp)
            probe = hybrid.compile_probe(tools, work)
            package = hybrid.PACKAGE + ".signingfixture"
            manifest = work / "AndroidManifest.xml"
            manifest.write_text(f"""<manifest xmlns:android="http://schemas.android.com/apk/res/android"
                package="{package}" android:versionCode="3" android:versionName="1.0.0">
                <uses-sdk android:minSdkVersion="26" android:targetSdkVersion="37"/>
                <application android:hasCode="false"/>
            </manifest>""")
            source = work / "unsigned.apk"
            hybrid.run(tools / "aapt2", "link", "-I", sdk / "platforms/android-37.0/android.jar",
                       "--manifest", manifest, "-o", work / "raw.apk")
            hybrid.run(tools / "zipalign", "-P", "16", "4", work / "raw.apk", source)
            policy = {"remove_rollback_from_code": None}
            stores = {}
            password = ["--ks-pass", "env:FIXTURE_SECRET"]
            with unittest.mock.patch.dict(os.environ, FIXTURE_SECRET=secrets.token_urlsafe(32)):
                for role in ("base", "classical", "pqc"):
                    store = work / (role + ".p12")
                    alias = "paudiobooks-" + role
                    key = ["-alias", alias, "-keystore", store, "-storetype", "PKCS12",
                           "-storepass:env", "FIXTURE_SECRET"]
                    algorithm = (["-keyalg", "ML-DSA-65", "-sigalg", "ML-DSA-65"] if role == "pqc"
                                 else ["-keyalg", "RSA", "-keysize", "4096"])
                    hybrid.run("keytool", "-genkeypair", *key, *algorithm, "-validity", "1",
                               "-dname", "CN=Disposable " + role)
                    der = subprocess.check_output(["keytool", "-exportcert", *key])
                    policy[role] = hashlib.sha256(der).hexdigest()
                    stores[role] = ["--ks", store, "--ks-key-alias", alias, *password]

                def reject(apk, pins, reason):
                    result = subprocess.run([*probe, apk, *pins], capture_output=True, text=True)
                    self.assertNotEqual(result.returncode, 0)
                    self.assertIn(reason, result.stderr)

                legacy = work / "legacy.apk"
                hybrid.run(signer, "sign", "--out", legacy, *stores["base"], source)
                reject(legacy, hybrid.policy_args(policy, 3), "Missing or unexpected scheme")
                for cutoff in (None, 3):
                    policy["remove_rollback_from_code"] = cutoff
                    pins = hybrid.policy_args(policy, 3)
                    self.assertEqual(pins[-1], "true" if cutoff is None else "false")
                    for role in ("classical", "pqc"):
                        hybrid.run(signer, "rotate", "--out", work / (role + ".lineage"),
                                   "--old-signer", *stores["base"], "--set-rollback", pins[-1],
                                   "--new-signer", *stores[role])
                    output = work / f"signed-{cutoff}.apk"
                    hybrid.sign(tools, probe, policy, source, output, work, stores["base"], password, package)
                    reject(output, [pins[0], pins[2], pins[1], pins[3]], "Wrong hybrid signer")
                    reject(output, pins[:3] + ["false" if cutoff is None else "true"],
                           "Unexpected rotation capabilities")
                    reject(output, ["0" * 64, *pins[1:]], "Wrong legacy signer")
                    with self.assertRaises(ValueError):
                        hybrid.inspect_apk(tools, output, hybrid.PACKAGE)
                with self.assertRaises(ValueError):
                    hybrid.policy_args(dict(policy, pqc=None), 3)


if __name__ == "__main__":
    unittest.main()
