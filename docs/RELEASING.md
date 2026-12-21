# Versioning and release preparation

PAudioBooks version values live in `defaultConfig` in
[app/build.gradle.kts](../app/build.gradle.kts). Assigned source values identify
the current release cycle; they are not a publication record. Published versions
and changes are recorded in the [changelog](../CHANGELOG.md) and release notes.

## Choose the bump

Use a three-part numeric `MAJOR.MINOR.PATCH` version name. Choose the largest bump
required by the complete set of changes in the release:

| Bump | Use | Example from 1.2.3 |
| --- | --- | --- |
| Patch | Compatible fixes, cleanup, build tooling, or documentation | 1.2.4 |
| Minor | Compatible features or substantial functionality improvements | 1.3.0 |
| Major | Deliberate breaking changes, including dropping supported Android versions or requiring data resets | 2.0.0 |

A migration that preserves library data does not by itself require a major bump.
A version bump does not authorize a destructive migration or data reset; the
[data-retention contract](ARCHITECTURE.md#data-model) still applies.
These project rules also apply during `0.x` development.

## One version per release cycle

Choose the version once for the complete release cycle. Feature and fix branches
inherit the version already selected on their staging branch, or on `main` when
there is no separate staging branch. If the intended version is already set,
keep it. Do not bump again for each task, commit, review fix, build, or merge.
When the planned scope requires a larger bump, revise that cycle's target once
and carry the revised version forward.

For a new cycle, compare numeric versions from the current source and published
releases for this application ID. Increment the selected component from the
higher version base and reset lower components to zero. For example, a minor
bump from 1.2.3 is 1.3.0. Published prereleases count in that baseline; drafts and
local test tags do not. New release targets use plain `X.Y.Z` names, including
when GitHub marks the release as a prerelease.

Unpublished development work and documentation-only commits can share the assigned
cycle version. The initial development version can remain until the first
publication cycle is deliberately prepared.

## Android version code

`versionCode` is a separate positive integer used by Android to order updates;
it is not calculated from the semantic version components. See
[Android's versioning guidance](https://developer.android.com/studio/publish/versioning).

Every newly distributed APK whose contents changed needs a higher code. When
starting a cycle, assign one above the highest current or published code for the
same application ID. Published prereleases count; drafts and local test tags do
not. If a changed APK is distributed later within that cycle, increase the code
again. Ordinary local builds do not consume codes.

Check the actual published APK's package, version name, code, and signing
certificate rather than guessing from its filename or tag. Stop and resolve
missing or conflicting release information before choosing the baseline. A
different application ID has its own version history; a fork uses its own
published baseline.

## Notes, tags, and APKs

Prepare a dated `CHANGELOG.md` entry and `docs/RELEASE-NOTES-X.Y.Z.md` when preparing
a release. Cover the complete cycle, user-visible changes, compatibility, and
known limitations. Review the date and remove placeholders before release.

The version name, release notes, and Git tag must agree: version `X.Y.Z` uses
`vX.Y.Z`. The tag must identify the exact clean, committed source on the release
branch (`main`) used to build the reviewed APK. Never move a published tag or
replace a published APK with changed contents under the same version/code.
An exact rebuild of an existing release must preserve its source, version/code,
and byte-identical signed APK; otherwise prepare a new version.

Run [Building](BUILDING.md) and [Testing](TESTING.md), review the
[release gates](IMPLEMENTATION_PLAN.md#release-criteria), then follow
[Signing](SIGNING.md). For PAudioBooks version codes 3 and above, verify
both hybrid signers and the original certificate before distribution.
The release helper can sign an APK. Git signing, tagging, pushing and publishing
remain separate manual steps.

## Obtainium release preparation

Run the [helper](../scripts/prepare-obtainium-release.sh) from the repository
root. It stages local files and prints a suggested publication command for
a new tagged release. It never creates tags, pushes commits or publishes.
The default public channel is **prerelease**. Use `--stable` explicitly to
prepare a new stable release. Both channels use the same plain version and tag.

### Requirements

Follow [Building](BUILDING.md) and [Signing](SIGNING.md#provision-once).
Use Bash, Git, tar, Python 3.11+, JDK 17 with ML-DSA-65 support, SDK platform
37.0 and Build Tools 36.0.0 and 37.0.0. Set `ANDROID_HOME` and `JAVA_HOME`.
Warm the wrapper and dependency caches with the documented Gradle checks.
The helper uses offline builds in fresh directories.

For signed bundles install the [pinned comparison tools](../scripts/release-tools.requirements.txt)
in a Python environment outside the checkout. The helper uses the active
`python3` interpreter.

```sh
python3 -m pip install --require-hashes --only-binary=:all: -r scripts/release-tools.requirements.txt
python3 scripts/compare_apk_signatures.py --check
```

History checks require an authenticated GitHub CLI with `gh api --paginate --slurp`
and a GitHub `origin`. The helper checks each published release, including
prereleases, and skips drafts. It expects one APK per release, checks its
GitHub SHA-256, package, version and signing identity, and caches it under
`dist/release-cache/`. A fork with no published baseline must prepare its first
release manually. Development builds and key setup do not contact GitHub.

### Choose a mode

| Command arguments | Result |
| --- | --- |
| `--setup` | Check all three keys and both signing lineages. Save paths and alias locally. |
| `--bump patch`, `--bump minor`, `--bump major` | Start a new cycle. Update Kotlin Gradle values and create draft notes and a changelog entry. |
| `--development` | Build an unsigned, offline bundle for local inspection. |
| `--candidate` | Prepare a signed test APK before tagging or pushing. |
| `--prerelease` or no arguments | Prepare a tagged Obtainium release and suggest a GitHub prerelease. |
| `--stable` | Prepare a tagged Obtainium release and suggest stable publication. |
| `--check` | Preflight the selected preparation mode. No build, signing or bundle creation. |

Except for setup, start from clean committed source. Use `--bump` only when
starting a new cycle. It uses the higher of current and published versions
and increments the highest Android code. Complete both drafts before building.
Development and candidate modes accept an `(unreleased)` changelog heading.
Date it before making a candidate intended for promotion. Editing the date
later changes the source tree.

### Prepare and test a candidate

Configure the original keystore, its alias and the hybrid directory using
the [signing guide](SIGNING.md). Export `RELEASE_KEYSTORE`, `RELEASE_KEY_ALIAS`
and `HYBRID_DIR`, or enter them at setup. Environment values override saved
settings. If either hybrid store has multiple keys, also export
`HYBRID_ALIAS_PREFIX` for each run as described in [Signing](SIGNING.md#provision-once).
Setup writes only the original three values to ignored
`signing/release.local.json`. Enter passwords at terminal prompts. A signed
preflight checks key access unless it can verify a saved APK.

```sh
scripts/prepare-obtainium-release.sh --setup
scripts/prepare-obtainium-release.sh --candidate --check
scripts/prepare-obtainium-release.sh --candidate
```

Every full run builds two independent archives of the same Git commit.
The first also runs release lint, debug unit tests, Room schema comparisons
and the manifest and runtime dependency checks. The two unsigned APKs must
match byte for byte. Signed runs verify the hybrid policy and require the
original signatures copied onto the rebuild to reproduce the exact signed APK.
Test the candidate on devices using the [update checks](SIGNING.md#sign-and-verify).
Device checks remain manual.

### Stage a tagged release

After review, use the exact release commit on remote `main` and matching
local and remote `vX.Y.Z` tags. For a prerelease, run

```sh
scripts/prepare-obtainium-release.sh --prerelease --check
scripts/prepare-obtainium-release.sh --prerelease
```

A matching candidate is reused even if signing the Git commit changed its
hash while preserving the tree. Without a saved APK, public preparation
prompts for signing credentials. An existing published version can only
be checked as an exact rebuild. The helper never suggests republishing it.
To promote an unchanged prerelease, edit its GitHub prerelease status and
preserve the existing assets and tag. Use a new version and code for changes.

| Directory under `dist/` | APK |
| --- | --- |
| `development-vX.Y.Z-<12-character-commit>/` | `PAudioBooks-vX.Y.Z-development-unsigned.apk` |
| `candidate-vX.Y.Z/` | `PAudioBooks-vX.Y.Z.apk` |
| `obtainium-vX.Y.Z/` | `PAudioBooks-vX.Y.Z.apk` |

Each directory includes the APK, its `.apk.sha256` checksum, `release-notes.md`
and `release.json` with source, toolchain, checks and hashes. Only the Obtainium
bundle is intended for publication. Review the printed command and assets
before running it. The helper refuses conflicting or modified bundles. Archive
an obsolete bundle outside `dist/` before preparing a replacement. If interrupted,
confirm no run is active before removing a stale `dist/.release-preparation.lock`.
