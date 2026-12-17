---
type: Reference
title: Progress
description: What is being worked on now and the next step, so that anybody can go on from the last commit.
tags: [progress, handover]
---

# Progress

## Moving the app lock to the shared module (2026-12-16)

KS Vault is paused; this is the one task open on it. The app lock moves to the shared module, `com.ks:utility-applock-android` of ks-utility ([Build plan](plan.md#vaults-from-before-the-shared-app-lock)). Nothing else changes, also not the display name.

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
