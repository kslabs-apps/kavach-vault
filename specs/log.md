# 2026-12-26

* **Update**: `ks-utility` moved to `v0.37.0`.
* **Update**: [Build plan](plan.md#a-forgotten-secret) (Spec 46, owner, 2026-12-26): a 4-digit or 6-digit PIN as the lock, and "Forgot PIN?" through the phone's own lock on Android 11 and later. The key file's format is unchanged. No new dependency.
* **Update**: [Build plan](plan.md): a vault whose key file cannot be read, or is missing, is never set up anew. Up to 1.7.0 the app took such a file for "no vault yet", and finishing the setup would have replaced the only key to the data. Device tests in `UnreadableVaultTest`.
* **Update**: [Build plan](plan.md#a-forgotten-secret), after a review: erasing is not offered after a closed question or a "not now"; a recovery that failed at the setup is tried again at the next unlock; the notice says "Now on". `DatabaseMigrationTest` could never run (JUnit refused its signature) and does now. `CHANGELOG.md` has version 1.8.0.

# 2026-12-22

* **Creation**: [CSV and JSON, and no duplicates](import-export.md) (D73): the Login entry with earlier passwords, plain CSV and JSON import and export, duplicate detection on import and restore, `sync_id` and `ops` (database version 2). New module `shared/core`. No new third-party dependency in the Android app.
* **Creation**: [Desktop apps](desktop.md) (D73): first macOS and Windows apps (lock, encrypted store, Settings). Dependencies, desktop only: Compose Multiplatform 1.12.2 (Material 3 1.9.0) and kotlinx-coroutines 1.11.0 (Apache-2.0), the versions the suite already uses; `org.jetbrains.compose` and `org.jetbrains.kotlin.jvm` plugins; `compose.uiTest` for tests.
* **Update**: [Backup file](backup.md): still format 1, so 1.6.0 opens new files; logins, sync ids and earlier passwords travel where it does not look; adding a backup skips what is already there.
* **Update**: [Constraints](constraints.md): a plain export is allowed only behind the lock secret and a warning; [Overview](overview.md): the platforms.

# 2026-12-19

* **Update**: [App updates](app-updates.md): Settings has the suite's shared "Updates" section in its offline form (ks-utility `v0.33.0`, `com.ks:utility-app-update-ui`); **Check for updates** opens the app's place on the KS Labs page in the browser. Still no network permission.

# 2026-12-17

* **Update**: [Overview](overview.md#names): the app is now called Kavach Vault (कवच वॉल्ट in Hindi); ids, data and file names stay. `CHANGELOG.md` added. Entries below use the earlier name, KS Vault.
* **Update**: [Overview](overview.md#dev-build): test builds are a separate app, `com.ks.vault.dev`, and can no longer replace the released one.

# 2026-12-16

* **Update**: Dependency, tests only: `androidx.test.espresso:espresso-core` 3.7.0 (Apache-2.0), because the Espresso 3.5 that Compose's test library brings fails on Android 17; it adds nothing to the app.
* **Update**: Patterns from earlier versions keep working after the update ([Build plan](plan.md#vaults-from-before-the-shared-app-lock)); device tests in `UpdateFromVersion146Test`.
* **Update**: [Progress](progress.md) and tests: a device test starts from a vault made by the code of version 1.4.6 and checks that the password or pattern, the entries, the count of wrong tries, a running wait and the biometric setting survive the update; forty drawn patterns give the characters they had before. Device checks of fingerprint unlock after the update and of Hindi at the largest font (without TalkBack's buttons) are done.
* **Update**: Workflows as in ks-zipextractor: trunk `main`; `ci.yml` (suite checks, unit tests, language files, no-network check) on pushes to `main`, pull requests and by hand, with no macOS job; `release.yml` and `ks-utility-bump.yml` call ks-utility at `@release`, and `release.yml` takes the manual `platform` and `production-commit` inputs. `pr-check.yml`, `merge-to-prod.yml` and the `notify-site` job are removed (the shared release workflow tells the site). ks-utility moves to `v0.32.1`.
* **Creation**: [Progress](progress.md) added: the open task and its next step.
* **Update**: The lock moves to the shared app lock, `com.ks:utility-applock-android` of ks-utility (pattern pad, wrong tries and waits, biometric unlock, window protection); KS Vault's own copies are removed. An updated vault keeps its password or pattern, its biometric setting and everything in it, and its count of wrong tries. While a wait runs, TalkBack says it once when it starts and once when it ends. [Build plan](plan.md), [Dependencies](dependencies.md) and the Gradle wiring updated.
* **Update**: D53 pilot (KS-Suite `templates/workflows/`): `pr-check.yml` (ks-suite-check, unit tests, language files and the no-network check on ubuntu-24.04, job `gate` to be required), `merge-to-prod.yml` (a merge to `main` computes the release tag; a DRY RUN that pushes nothing until the repository variable `KS_HANDS_FREE_RELEASE` is `true`; needs the secret `KS_APPS_DISPATCH_TOKEN`) and a `notify-site` job in `release.yml`. `dev` is not retired yet. New empty `specs/issues.md` (ks-suite-check requires it).

# 2026-11-27

* **Update**: `ks-utility` moved to `v0.18.3`. `android-v1.4.4` was never released: its CI run could not download the Kotlin Gradle plugin for the ks-utility build (a passing failure; nothing had changed), and v0.18.3 came out before a re-run.
* **Update**: `ks-utility` moved to `v0.18.2`. The failed automatic bumps came from `main`, which still had the bump caller at `@v0.16.0` (scheduled and dispatched runs use the default branch's workflow file); releasing `android-v1.4.4` brings `main` to the `@main` callers.
* **Update**: `ks-utility` moved to `v0.18.1` by hand: the automatic bump runs for v0.17.0, v0.18.0 and v0.18.1 passed KS Vault's tests but failed at their own commit step (reported to ks-utility); their issues are closed.
* **Update**: `ks-utility` moved to `v0.18.0`; `release.yml` and `ks-utility-bump.yml` now call ks-utility's workflows at `@main`, which is always its newest release (owner's decision, KS-Suite aa0ea92), so only the code pin moves with each new tag.
* **Update**: `ks-utility-bump.yml` no longer passes `KS_WORKFLOWS_TOKEN` (owner's decision, KS-Suite aa0ea92: apps will call ks-utility's workflows at `@main`, so only the code pin moves).
* **Update**: `ks-utility` moved to `v0.17.0` and both workflows call it (`ks-suite-check` passes; nothing KS Vault uses changed).
* **Update**: `ks-utility` moved to `v0.16.0` (`ks-suite-check` passes; it also requires every reference to ks-utility's workflows to be the newest tag); the release workflow calls `kotlin-app-release.yml@v0.16.0`; new `.github/workflows/ks-utility-bump.yml` moves the pin to each new ks-utility tag by itself (with Node for the language tool, KS Vault's unit tests and language check, and `KS_WORKFLOWS_TOKEN` so it can also rewrite the workflow references). `android-v1.4.2` was never released: its run stopped because v0.16.0 came out between the test and the tag.
* **Update**: App icons (suite rule, KS-Suite `specs/conventions.md`): the adaptive icon's monochrome layer and the reminder notification icon are now KS Vault's shield with the check cut out (`ic_launcher_monochrome`, `ic_notification`), so the check stays visible as a one-colour silhouette; legacy launcher PNGs (48 to 192 px) added from the store icon. No default Android or Kotlin icon in any build.
* **Creation**: [Google Play readiness](google-play.md) added and built: a `play` build type for the AAB (no GitHub update link; Settings says updates come through Google Play), `PRIVACY.md` (English and Hindi), the store listing in English and Hindi with screenshots, icon and feature graphic made by a test; the release workflow builds the AAB from it (`play-build-type: "play"`). The Play Console steps are the owner's.
* **Update**: Fixes found while checking the known Compose crash: no early `return` inside composable lambdas any more (the likely cause of the crash while disposing a `Scaffold`; none in eight full runs since); the app no longer reads its settings at process start, so it cannot crash before the phone's first unlock; the reminder device test waits for Android's asynchronous notification posting and cancelling.

# 2026-11-26

* **Update**: The workspace repository is now `kumasumit/ks-suite` (landing page https://kumasumit.github.io/ks-suite/): links in the README, `CLAUDE.md` and [Per-platform optimization plan](plan-per-platform.md) updated.
* **Update**: `ks-utility` moved from `v0.10.1` to `v0.14.0` (suite rule: the newest tag before each release); the release workflow calls `kotlin-app-release.yml@v0.14.0`. Only Hindi terms and helpers KS Vault does not call changed; the stricter language check passes; still no network code in ks-utility.
* **Release**: `android-v1.1.0` (TalkBack pattern pad, wide layout, backup and restore), `android-v1.2.0` (fingerprint or face unlock, in-app camera, Save to KS Vault) and `android-v1.3.0` (sharing out, expiry reminders, search shortcut), each after its tests passed on the phone emulator.
* **Creation**: [Sharing in and out](sharing.md) and [ID card expiry reminders](reminders.md) added (build plan stage 3): sharing out with a confirmation through an in-memory file, ID card reminders 30 and 7 days before, and the home-screen shortcut "Search the vault". New permissions `POST_NOTIFICATIONS` and `RECEIVE_BOOT_COMPLETED` (reminders only), no network. Fixed while testing: the grace that keeps the vault open for a picker or a share now ends as soon as KS Vault's screen resumes. One test run crashed inside Compose while disposing the test's screen (no KS Vault code in the stack); four further full runs passed.
* **Update**: In-app camera (CameraX core, camera2 and lifecycle 1.7.0, Apache-2.0; the photo stays in memory and is encrypted at once; `CAMERA` permission, camera not required) and "Save to KS Vault" from the share sheet for photos and PDFs (unlock first, then choose ticket, ID card or note). `camera-view` is not used: it pulls in camera-video and Media3, which add `ACCESS_NETWORK_STATE` (the no-network check caught it).
* **Update**: Fingerprint or face unlock (build plan stage 2): a second Keystore key, strong biometrics only, invalidated by a new enrolment, wraps a copy of the vault key; offered only until the phone restarts and never during a lockout. New dependency AndroidX Biometric 1.1.0 (Apache-2.0); it adds the normal permissions `USE_BIOMETRIC` and `USE_FINGERPRINT`, no network. Tested on the emulator with an enrolled fingerprint: turn on, unlock, a non-enrolled finger refused.
* **Creation**: [Backup file](backup.md) added: backup to an encrypted file with its own password and restore (add or replace) in one transaction (build plan stage 2).
* **Update**: TalkBack pattern pad (the dots as buttons, same skipped-dot rule as drawing) and list and detail side by side at 720 dp and wider ([Per-platform optimization plan](plan-per-platform.md) step 3).
* **Update**: Releases no longer wait for the owner (owner, 2026-11-26): tested work is released with the next tag, and hand checks never block. [Build plan](plan.md) and `CLAUDE.md` updated.
* **Release**: KS Vault `android-v1.0.0` published (stage 1 and per-platform step 1): `ks-vault-v1.0.0.apk` (7.3 MB) and `.aab`, versionCode 10000, signed with the suite certificate (SHA-256 `2a:a2:5f:08…`), build-provenance attestation verified, only permission AndroidX's internal `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`. Rehearsal passed first.
* **Update**: The repository moved to the GitHub account `kumasumit` (suite commit 05b83d7): the release workflow calls `kslabs-apps/ks-utility/.github/workflows/kotlin-app-release.yml@v0.10.1`, the submodule URL is `kslabs-apps/ks-utility`, Settings' Get the new version opens `kslabs-apps/kavach-vault`'s releases page, and the spec and README links follow.

# 2026-11-25

* **Update**: Releases are tagged `android-vX.Y.Z` (suite rule "Platform tags"): `.github/workflows/release.yml` on `kotlin-app-release.yml@v0.10.1`, triggered by `android-v*.*.*` (and plain `v*.*.*`); [Per-platform optimization plan](plan-per-platform.md), [Build plan](plan.md) and the README updated. No bridge release: KS Vault has no update checker.
* **Update**: `ks-utility` moved from `v0.9.0` to `v0.10.1`: KS Vault's new Hindi terms are in its term list (owner review); the new release-list helpers are not used here (no network). Still no network code in ks-utility.
* **Update**: [Per-platform optimization plan](plan-per-platform.md) step 1 built: unlocked-only Keystore key, window hardening (overlay filter, autofill off, accessibility data sensitive), keyboard without learning, predictive back, `x86` dropped (APK 9.6 → 7.3 MB), labelled Add button; cold start and key-derivation times recorded.
* **Update**: [Per-platform optimization plan](plan-per-platform.md) approved: all five hardening items, `x86` dropped, baseline profile after measuring, step 1 before build-plan stage 2.
* **Creation**: [Per-platform optimization plan](plan-per-platform.md) added (proposed), for the suite rule that each platform build is optimized for its OS: an audit of the Android build and the Android-specific changes; waiting for the owner's approval.
* **Update**: `ks-utility` moved from `v0.6.0` to `v0.9.0` (more languages, the translation tools; [ks-utility translation tools](https://github.com/kslabs-apps/ks-utility/blob/main/specs/translating.md)).

# 2026-11-24

* **Update**: Stage 1 built on `dev`: Gradle build in `mobile/android` (`:mobile:android`), the root `app/` skeleton removed; `ks-utility` moved to `v0.6.0`; release workflow on `kotlin-app-release.yml@v0.6.0` with `android-module: ":mobile:android"` and no TV module. [Build plan](plan.md) records the test results.
* **Update**: [Dependencies](dependencies.md) added for stage 1 (all Apache-2.0 unless noted): AndroidX Activity Compose 1.13.0, AppCompat 1.8.0 (per-app language), Compose UI and Foundation 1.12.1, Material 3 1.4.0, Material Icons core 1.7.8, Lifecycle process and runtime-compose 2.11.0 (auto-lock), Room 2.8.5 with its KSP compiler (build time), AndroidX SQLite 2.7.1, SQLCipher for Android 4.20.0 (BSD-3-Clause, Zetetic); tests: JUnit 4.13.2 (EPL-1.0), AndroidX Test runner 1.7.0 and ext-junit 1.3.0, Compose UI Test 1.12.1. None adds a permission; the build fails if the merged manifest asks for network access.
* **Update**: [Build plan](plan.md) approved by the owner: PBKDF2 (600,000 rounds), stage 1 as the first version, minimums 4 dots and 6 characters, debug build on the same package.
* **Creation**: [Build plan](plan.md) added (proposed): features, security design, backup, languages, libraries with licences and a staged roadmap; waiting for the owner's approval.

# 2026-11-23

* **Update**: Release: `.github/workflows/release.yml` now calls ks-utility's shared release workflow (`kotlin-app-release.yml@v0.4.0`, [spec](https://github.com/kslabs-apps/ks-utility/blob/main/specs/release-workflow.md)): one workflow for every Kotlin app, with a rehearsal input, pinned actions, signature checks, build-provenance attestations and `gh` publishing.
* **Creation**: [App updates](app-updates.md) added: the App updates section shows the version and a Get the new version link to the GitHub releases page; no update check or download, because of the offline constraint.
* **Update**: `ks-utility` moved to `v0.3.0`.

# 2026-11-21

* **Update**: [Dependencies](dependencies.md): `ks-utility` added as a git submodule for shared generic utilities.
* **Initialization**: `specs/` created as an Open Knowledge Format (OKF) v0.2 bundle with this log and `index.md`.
* **Creation**: [Overview](overview.md), [Constraints](constraints.md) added as drafts, from `README.md` and `CLAUDE.md`.
* **Creation**: [Dependencies](dependencies.md) added: third-party dependencies are kept to the minimum.
