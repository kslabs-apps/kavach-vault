---
type: Reference
title: Progress
description: What is being worked on now and the next step, so that anybody can go on from the last commit.
tags: [progress, handover]
---

# Progress

## Forgot PIN through the phone's lock (2026-12-26)

On the branch `feat/forgot-pin`: [A forgotten secret](plan.md#a-forgotten-secret). `ForgotPinTest` uses the real Keystore and Android's real question, on an emulator without a lock only; `UnreadableVaultTest` and `CryptoTest` have the rest. ks-utility points at the unreleased branch `feat/forgot-pin` of ks-core.

Checked on emulators on 2026-12-26: the device tests on Android 16 and `ForgotPinTest` on Android 17, and an update from a build of 1.7.0 to a build of this branch, both minified, as the DEV app with a throwaway key: the note was there, the old password worked, the notice came, and "Forgot password?" set a new lock. Not checked: a real phone with a real fingerprint, and the update of the released app itself, which needs the release key.

**Next step:** ks-core's pull request and release, then this submodule at that release and the date of 1.8.0 in `CHANGELOG.md`; a check on a real phone by the owner; the release, with the owner's approval.

## The name Kavach Vault, and a DEV build (2026-12-17)

On the branch `feat/kavach-name-and-dev-variant`, from `main`: test builds are the separate app `com.ks.vault.dev` ([Overview](overview.md#dev-build)), the app is called Kavach Vault ([Overview](overview.md#names)), and `CHANGELOG.md` is there for the next release. Checked: the unit tests, the language and no-network checks, the six device test classes on the phone emulator (36 tests, `UpdateFromVersion146Test` among them) as the DEV app next to an installed `com.ks.vault`, the lock screen in English and Hindi, and both identities in the built APKs. The store images are made again with the new name.

**Not done:** a `KS_SELFTEST` suite (the app asks for none yet, `self-test` is off in `release.yml`).

**Next step:** the pull request into `main`; then the release, with the owner's approval.

## Moving the app lock to the shared module (2026-12-16)

Kavach Vault is paused; this is the one task open on it. The app lock moves to the shared module, `com.ks:utility-applock-android` of ks-utility ([Build plan](plan.md#vaults-from-before-the-shared-app-lock)). The name and the DEV build follow below.

**Done**
- The code, the English and Hindi texts and the specs. ks-utility is at `v0.32.2` (`713bf0e`).
- Workflows as in ks-zipextractor: trunk `main`, pull requests, `@release`, no macOS job on a push ([Log](log.md)).
- Tests: unit tests; device tests on the phone emulator, among them `UpdateFromVersion146Test`, which starts from a vault made by the code of version 1.4.6 (copied into `androidTest/.../version146/`) and checks the password or pattern, the entries, the count of wrong tries, a running wait and the biometric setting after the update; `PatternEntryTest` checks that forty drawings give the characters they had in 1.4.6.
- Device checks on the phone emulator with a `.dev` copy of the app (R8 build), updating from 1.4.6: a password vault, a pattern vault, a running wait, the app ended at many moments, the clock changed, a restart, changing the secret; fingerprint unlock after the update (turned on in 1.4.6, opened by the same fingerprint after it, no prompt after a restart or during a wait, turned off by a new fingerprint); Hindi at font scale 2 on the lock, wait, change and set-up screens.
- Patterns from earlier versions keep working after the update (`auth/EarlierPattern.kt`), tested in `UpdateFromVersion146Test`.

**Not done yet:** the Hindi screens at the largest font with TalkBack's buttons (on the emulator, TalkBack runs but the pad stays the drawn one; the switch to buttons is the same code as in 1.4.6, so this needs TalkBack on a real phone).

**Next step**
1. The orchestrator pushes `dev` and opens the pull request into `main`; CI (`ci.yml`) must be green.
2. A release: an `android-vX.Y.Z` tag on `main`, with the owner's approval.
