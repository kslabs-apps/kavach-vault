---
okf_version: "0.2"
---

# Product specifications

* [Overview](overview.md) - What Kavach Vault is for, the platforms it runs on and its tech stack.
* [Backup file](backup.md) - The encrypted backup file Kavach Vault writes and restores, its format, and how restoring keeps the vault safe from a wrong password or a damaged file.
* [CSV and JSON, and no duplicates](import-export.md) - Plain CSV and JSON import and export behind the lock secret, the Login entry and its earlier passwords, and the rules that keep sync, import and manual entry from making duplicates (D73).
* [Desktop apps (macOS and Windows)](desktop.md) - The Compose Desktop apps for macOS on Apple Silicon and Windows, their lock and encryption, what they can do so far and what waits for the owner.
* [Sharing in and out](sharing.md) - How photos and PDFs come into Kavach Vault from other apps, and how an item or a file leaves it, always after a confirmation and never through a plain file on disk.
* [ID card expiry reminders](reminders.md) - The local notification before an ID card expires, what is kept while the vault is locked, and why it never names the card.
* [App updates](app-updates.md) - How Kavach Vault tells the user how to get a newer version without any network access, following the suite's app-update behaviour within its offline rule.
* [Per-platform optimization plan](plan-per-platform.md) - How Kavach Vault's one build, the Android phone app, is made the best it can be on Android, following the suite rule that each platform build is optimized for its own OS.
* [Google Play readiness](google-play.md) - What Kavach Vault needs to be published on Google Play, what is built in the repository, and the steps only the owner can do in the Play Console.
* [Build plan](plan.md) - What Kavach Vault does, how it keeps data safe, the libraries it uses and the stages it is built in, starting with a minimal first version.

# Policies

* [Constraints](constraints.md) - The security constraints every change to Kavach Vault must keep.
* [Dependencies](dependencies.md) - Third-party dependencies are kept to the minimum; the order of preference and what must be reported for each new one.
* [Progress](progress.md) - What is being worked on now and the next step, so that anybody can go on from the last commit.
* [Issues](issues.md) - The ledger of Kavach Vault's issues, each tied to the regression test that keeps it fixed.
