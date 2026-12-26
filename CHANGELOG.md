# Changelog

What changes for the people who use Kavach Vault, named KS Vault up to version 1.4.6. Earlier releases are described on their release pages.

## [Unreleased]

- **An unreadable vault is never set up over:** if the vault's key file is damaged or missing, the app now says so and deletes nothing. Before, it offered the first-time setup, which would have replaced the only key to the data.

## [1.7.0] - 2026-12-22

- **Logins, CSV/JSON import & export, and duplicate protection:** added masked Login entries with auto-clearing clipboard, CSV/JSON import and export, duplicate detection, and permanent sync IDs.
- **Backward-compatible backups:** `.ksbackup` exports stay readable by Kavach Vault 1.6.0 (additive format).
- **Desktop foundation & `ks-core`:** added sealed SQLite desktop modules and updated to `kslabs-apps/ks-core v0.34.2`.

## [1.6.0] - 2026-12-20

- **Check for updates** in Settings opens the app's page on KS Labs in your browser. The app itself still never goes online.

## [1.5.0] - 2026-12-18

- **New name: Kavach Vault** (कवच वॉल्ट in Hindi). Your notes, ID cards, tickets, password or pattern, settings and backup files stay as they are.
- **Install this version once by hand.** Download it from the release page and open it on the phone: it installs over KS Vault. Do not uninstall KS Vault first, because that deletes the vault.
- **The lock** now works the same way as in the other KS Labs apps. Your password or pattern and fingerprint or face unlock keep working.
- **Choosing a password:** the box says from the start that it needs at least 6 characters, and turns red with the reason when a shorter one is tried.
- **Fingerprint and face unlock** open the vault more smoothly.
