---
type: Specification
title: Desktop apps (macOS and Windows)
description: The Compose Desktop apps for macOS on Apple Silicon and Windows, their lock and encryption, what they can do so far and what waits for the owner.
tags: [desktop, macos, windows, compose, encryption, lock]
---

# Desktop apps

D73 adds macOS (Apple Silicon, `.dmg`) and Windows (`.exe`) apps. **So far:** set up and unlock, an encrypted store, lock on demand, on minimise and after 2 minutes untouched, and Settings with Language and Theme drop-downs. **Not yet:** entries, attachments, backup, import and export, change of secret, fingerprint unlock, sync, app updates and release workflows. Nothing has been published.

## Modules

`shared/core` (all platforms), `shared/desktop` (interface, lock, store), `desktop/mac` and `desktop/windows` (entry point and packaging). `-PksVariant=dev` makes **Kavach Vault DEV**, with its own data and Keychain entry.

## Lock and encryption

- PIN (4 to 12 digits), pattern (4 dots or more) or password (6 characters or more).
- A random 256-bit data key, sealed with AES-256-GCM under `HMAC-SHA256(device key, PBKDF2-HMAC-SHA256(secret, salt, 600,000))`. The device key is in the macOS Keychain or under Windows DPAPI, so copied files do not open on another computer. PBKDF2 and the OS store run off the interface thread. No verifier is stored; a wrong secret fails the GCM tag.
- After 5 wrong tries each further one waits (30 s, 1 min, 5 min, then 15 min), counted before the check.
- Data: one AES-256-GCM file under the data key (`RecordDatabase`). The same OS-user limit as every desktop secret store applies (ks-utility `specs/encrypted-store.md`).
- Files: `~/Library/Application Support/Kavach Vault/` or `%APPDATA%\Kavach Vault\`.

From ks-utility, compiled from the pinned submodule without copying: `OsSecretStore` (file-engine), `Kdf` and `Secrets` (utility-applock-android). Language files use `utility-lang`, the theme choice `utility-theme`.

## Waiting for the owner

A desktop database with SQLite's `UNIQUE` needs a new dependency ([Dependencies](dependencies.md)). Until then the store is the single encrypted file, and nothing is written to it yet.

## Tests

`LockTest` (key, wrong tries and waits, another computer, pattern), `RenderTest` (headless: set up, lock, Settings drop-downs in Hindi). On real machines (not yet done): Keychain and DPAPI, the packaged apps, window sizes and scaling.

## Database

`org.xerial:sqlite-jdbc` 3.55.0.0 (Apache-2.0), approved by the owner on 2026-12-22 on the condition that no plaintext sensitive data reaches disk. No encrypted SQLite driver. `RecordDatabase` keeps each record sealed with AES-256-GCM (its `sync_id` authenticated) under the data key the lock gives out, and that key needs the device key in the Keychain or DPAPI. In the clear: random ids, the kind of each change and its time. `sync_ops.op_id` is unique and written with `INSERT OR IGNORE`. `VaultStore` and `VaultHome` layer the desktop list, search (excluding passwords), add/edit/delete (including masked Login entries with 60 s clipboard auto-clear and password history), CSV/JSON export (with plaintext warning and lock-secret re-auth) and import (with dedup preview), and `.ksvault` format 1 backup/restore on top of `RecordDatabase`.

**Gap in ks-utility:** the encrypted DataSource on `feat/d73-encrypted-datasource` (b4178ce) reads byte ranges of `KSENC1` media files for the player; it has no record or database encryption. `RecordCipher` is the place to take a shared one when it exists.
