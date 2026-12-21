---
type: Specification
title: Overview
description: What Kavach Vault is for, the platforms it runs on and its tech stack.
tags: [overview, platform, stack]
status: draft
---

# Overview

A private, fully offline vault and notekeeper protected by pattern/password authentication. Stores notes, government IDs, and tickets encrypted on-device with no network access.

| | |
|---|---|
| **Platform** | Android; macOS and Windows in progress ([Desktop apps](desktop.md)) |
| **Tech stack** | Kotlin, Jetpack Compose, Room + SQLCipher, Android Keystore, BiometricPrompt |

## Stack

- Kotlin, Jetpack Compose, Room + SQLCipher, Android Keystore, BiometricPrompt (optional unlock)
- Package: `com.ks.vault`. Features: `auth/`, `crypto/`, `notes/`, `documents/`
- minSdk 26 · targetSdk latest stable

The first version (stage 1 of the [Build plan](plan.md)) is built: the Gradle build is in `mobile/android/` (Gradle path `:mobile:android`).

## Names

The app is called **Kavach Vault**, in Hindi **कवच वॉल्ट**. Up to version 1.4.6 it was KS Vault. Only what people read changed; everything an installed copy, its data or its files are found by stays: the package `com.ks.vault`, the Keystore keys, the database and files, the share address, backup files (`KS-Vault-<date>.ksvault` and their format), the repository folder `ks-vault` and the release files `ks-vault-…`. So the new version installs over the old one and keeps the vault. `NamesTest` checks this.

## DEV build

Every debug build, and any build with `-PksVariant=dev`, is another app, as in the rest of the suite: package `com.ks.vault.dev`, "DEV" after its name in the launcher and the share sheet, and the icon on amber. It installs next to the released app. Android gives each package its own files, settings, Keystore and notifications; what an app names itself follows the package too: the share provider `<package>.share` and the search shortcut (`src/dev/res/xml/shortcuts.xml`). `-PksDevVersion` names its version. The released app keeps `com.ks.vault` and everything it has. `DevVariantTest` checks this.
