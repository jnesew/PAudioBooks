# Signing

## Repository configuration

`debug` and `minifiedValidation` use Android's development signing key. The
production `release` variant has no signing configuration and produces
`app/build/outputs/apk/release/app-release-unsigned.apk`. It cannot be installed
until signed. See [the variant decision](decisions/0004-minified-validation.md).

Build and verify first using [Building](BUILDING.md) and [Testing](TESTING.md).
Choose the release version and code using [Releasing](RELEASING.md) before signing.
An unsigned release should fail `apksigner verify` because it has no signature;
inspect the actual error rather than treating every verification failure as
expected. Development signatures and optimized validation builds do not establish
release readiness.

## Manual APK signing

The [signing helper](../tools/signing/hybrid.py) supports PAudioBooks version
codes 3 and above. It uses [APK Signature Scheme v3.2](https://source.android.com/docs/security/features/apksigning/v3-2).
Android 17 (API 37) verifies both a classical signer and a post-quantum signer.
Each has a separate proof of rotation from the original signing key. Android
API 26–36 continue to use the original certificate through v2/v3.

For an existing app, preserve the application ID and original signing key.
For an [independent fork](FORKING.md#choose-an-installation-identity), use your
own keys and set the application ID and version code limits in the helper to
match your release history. The [signing policy](../tools/signing/policy.json)
requires three distinct certificate fingerprints.

### Provision once

Use Python 3.11+, Android Build Tools **37.0.0** under `ANDROID_HOME` and a JDK
with ML-DSA-65 support. Put that JDK's bin directory first on PATH and set
`JAVA_HOME` consistently. Run the [fixture test](TESTING.md#hybrid-signing)
before handling keys. This tooling is separate from the Gradle build.

1. For a first release, record the SHA-256 fingerprint of your original signing
   certificate with `keytool -list -v`. For updates, compare it with a trusted
   previous APK using
   `"$ANDROID_HOME/build-tools/37.0.0/apksigner" verify --print-certs FILE.apk`.
   Set `base` in the policy to that fingerprint.
2. Set `RELEASE_KEYSTORE` and `RELEASE_KEY_ALIAS` for that identity and
   `HYBRID_DIR` to a new private directory. Use absolute paths outside the
   checkout. Store each secret separately, use interactive prompts and keep
   secure recovery backups of all three keys, passwords and both lineages.
3. In a shell that stops on error, generate the two PKCS12 stores once. Use
   each store's password for its key. Review validity and certificate names
   before generation. Set `ALLOW_ROLLBACK` to `true` or `false` according to
   your [rollback policy](#rollback-policy).

```sh
set -eu
case "${ALLOW_ROLLBACK:-}" in true|false) ;; *) echo "Set ALLOW_ROLLBACK to true or false" >&2; exit 1 ;; esac
umask 077
mkdir "$HYBRID_DIR"
signer="$ANDROID_HOME/build-tools/37.0.0/apksigner"
keytool -genkeypair -storetype PKCS12 -keystore "$HYBRID_DIR/classical.p12" -alias paudiobooks-classical -keyalg RSA -keysize 4096 -validity 36500 -dname "CN=PAudioBooks Classical"
keytool -genkeypair -storetype PKCS12 -keystore "$HYBRID_DIR/pqc.p12" -alias paudiobooks-pqc -keyalg ML-DSA-65 -sigalg ML-DSA-65 -validity 36500 -dname "CN=PAudioBooks PQC"
for role in classical pqc; do
    keytool -list -v -keystore "$HYBRID_DIR/$role.p12" -alias "paudiobooks-$role"
    "$signer" rotate --out "$HYBRID_DIR/$role.lineage" \
        --old-signer --ks "$RELEASE_KEYSTORE" --ks-key-alias "$RELEASE_KEY_ALIAS" --set-rollback "$ALLOW_ROLLBACK" \
        --new-signer --ks "$HYBRID_DIR/$role.p12" --ks-key-alias "paudiobooks-$role"
done
```

Independently review each certificate fingerprint against the provisioning
record. Store the public fingerprints in `base`, `classical` and `pqc` as
lowercase hex without separators. Never derive trusted pins from a candidate APK.

### Rollback policy

Rollback lets the original key alone authorize a higher-version update on
devices that have accepted a hybrid release. This can help with recovery,
but anyone who obtains that key gains the same authority.

Both signing lineages must use the same rollback setting. The helper expects
rollback enabled when `remove_rollback_from_code` is `null`. A numeric value
identifies the first version code that requires rollback disabled. Choose
the cutoff for your own release history and test the corresponding update
paths before distribution.

### Sign and verify

Build a fresh, reviewed unsigned release from clean committed source. Check
package, version name and code against the release plan. The helper uses the
fixed Gradle output above and requires a new output filename. It checks
alignment, both lineages and their capabilities, then checks the signed APK
before exposing the output. Run verification again on the exact delivery copy.

```sh
apk=app/build/outputs/apk/release/PAudioBooks-hybrid.apk
python3 tools/signing/hybrid.py sign "$HYBRID_DIR" "$RELEASE_KEYSTORE" "$RELEASE_KEY_ALIAS" "$apk"
python3 tools/signing/hybrid.py verify "$apk"
```

Keep the verified bytes and record the printed SHA-256, source revision,
version and certificate pins. Signing again can produce different bytes.
Never modify the APK after signing. Check [apksigner](https://developer.android.com/tools/apksigner)
and [zipalign](https://developer.android.com/tools/zipalign) for SDK usage.
App bundles and store re-signing require separate procedures.

Before stable rollout test an in-place update from the last published release
on API 36 and 37, including the actual distribution channel and stock hardware.
Check offline launch, library grants, bookmarks, resume and subsequent updates.
Never uninstall or clear a preserved library to work around a signer mismatch.
Test recovery and its eventual rejection on isolated disposable installations.

## Before distribution

Retain the project's [MIT notice](../LICENSE) and bundled third-party notices with
distributed copies. Publish only the intended signed production artifact; debug,
test, unsigned, and `.validation` APKs are not release downloads. Review the
version, certificate, artifact hash, known limitations, and acceptance evidence
before tagging or uploading. The README's Obtainium link uses this repository's
GitHub release assets, so it needs an actual signed APK there. A fork must update
that source to its own repository. No workflow here automatically signs or publishes.
