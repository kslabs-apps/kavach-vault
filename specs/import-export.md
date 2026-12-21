---
type: Specification
title: CSV and JSON, and no duplicates
description: Plain CSV and JSON import and export behind the lock secret, the Login entry and its earlier passwords, and the rules that keep sync, import and manual entry from making duplicates (D73).
tags: [import, export, csv, json, duplicates, sync, login]
---

# CSV and JSON, and no duplicates

The encrypted [backup](backup.md) stays the way to keep a copy. CSV and JSON are for moving entries to or from other apps.

## Login entries

A fourth kind beside note, ID card and ticket: website or app, user name, password, notes. The password is dots until **Show**. Changing it keeps the old one under **Earlier passwords** (`password_history`), so an update never loses a secret. Search covers the site and user name, never the password.

## Export

Settings › Backup › **Export CSV or JSON**: a warning that the file is not encrypted, then the lock password or pattern again (counted like an unlock try; no fingerprint), then the file picker. The file holds every entry, but no photos, files or earlier passwords.

- CSV: `kind,title,site,username,password,notes,idType,idNumber,idName,idIssued,idExpires,ticketType,from,to,travelDate,travelTime,bookingRef,seat,pinned,sync_id`. Dates are `yyyy-MM-dd`.
- A cell that a spreadsheet would run as a formula (starting with `=`, `+`, `-`, `@`, tab or return) gets an apostrophe in front; importing our own file takes exactly that apostrophe off again.
- JSON: `{"app":"kavach-vault","version":1,"items":[…]}`, the same names plus `createdAt` and `updatedAt`.

## Import

Settings › Backup › **Import CSV or JSON**, at most 10 MB, UTF-8. Also reads password files of browsers and other managers (`name`, `url`, `username`, `password`, `note`, `login_uri`, `login_username`, `login_password`); a row with a site, user name or password becomes a Login. A date or type that cannot be read is written into the notes rather than dropped. Nothing is saved before the preview is confirmed.

## The three guards against duplicates

1. **Sync (schema only; no sync yet).** Every entry, attachment and earlier password has a permanent `sync_id` (UUID, `UNIQUE`). Every save and delete writes a row to `ops` with its own `op_id` (`UNIQUE`, inserted with `OR IGNORE`). The shared `ks-sync` (ks-utility) is the only thing still to come; nothing here sends or receives.
2. **Import and restore.** An incoming entry matches by `sync_id`, else by identical content (every typed field), else, for a login, by site and user name (`https://www.x.com/a` and `x.com` are one site). The preview shows **new** and **duplicates skipped**; a login whose password differs is asked about: **Keep existing** (default) or **Update existing** (the old password goes to Earlier passwords). Restoring a backup adds, to an entry already there, only the files it lacks. The same rules apply within one file. An entry changed since its export keeps its current content.
3. **Manual entry.** Save locks on the first tap. A new Login for a site and user name already saved shows **Update existing entry**.

## Code

`shared/core` (plain Kotlin, also for desktop): `Exchange`, `Csv`, `DedupPlanner`, `loginKey`, `SaveLock`, `Migrations`. Android: `data/VaultRepository.kt`, `settings/ImportExportScreens.kt`.

## Tests

`shared/core`: `ExchangeTest`, `DedupTest`, `MigrationTest` (database version 1 to 2 on real SQLite, built from the exported schemas). `BackupTest`: logins, sync ids, earlier passwords, format 1. On a device (not yet run): `DatabaseMigrationTest` (SQLCipher and Room), `KeystoreAndDatabaseTest` (restoring twice adds nothing), and the three screens by hand.
