---
type: Reference
title: Issues
description: The ledger of Kavach Vault's issues, each with its ID, when it was found, its fix and the regression test that keeps it fixed.
tags: [issues, regression, testing]
---

# Issues

Rules: [Issue tracking and regression tests](https://github.com/kumasumit/ks-suite/blob/main/specs/issue-tracking.md). Prefix `VT`, newest first. Started on 2026-12-16 (empty): ks-suite-check requires the ledger, and the hands-free release's PR check runs it.

| ID | Found | Platform | Issue | Status | Fixed in | Test |
|---|---|---|---|---|---|---|
| VT-003 | 2027-01-02 --:-- | Desktop | Spec 110 C22: Desktop backup restore with "Replace all" deleted entries one-by-one outside a transaction, so a midway error left the vault wiped; `VaultBackup.read` also silently discarded non-extras attachment records without warning. Fix: execute `replaceAll` delete + re-insert (with histories) inside one atomic SQLite transaction (`RecordDatabase.replaceAll`), count skipped attachments in `VaultBackupData.skippedAttachments`, and show an explicit warning/count in `VaultHome` | fixed | next release | `VaultStoreTest.replaceAllBackupRollsBackOnMidwayFailure`, `VaultStoreTest.replaceAllBackupReplacesEntriesAndHistoriesAtomically`, `VaultStoreTest.backupReadCountsSkippedAttachments` |
| VT-002 | 2027-01-02 --:-- | Android | Spec 110 C22: `Clipboard.copySensitive` used a static `"Kavach Vault"` label and cleared the clipboard after 60 s without checking `primaryClipDescription`, risking wiping another app's clip. Fix: stamp a unique token+timestamp in `ClipDescription.label`, keep `EXTRA_IS_SENSITIVE`, and verify `primaryClipDescription` (when accessible) before clearing or invalidating on clip change | fixed | next release | `ClipboardAndIntentTest.clipboardTagsSensitiveExtraAndUniqueLabel`, `ClipboardAndIntentTest.clipboardClearSkipsNonMatchingClipLabelFromAnotherApp` |
| VT-001 | 2027-01-02 --:-- | Android | Spec 110 C22: `MainActivity.onCreate` called `receiveShare(intent)` unconditionally, re-processing the initial share/search intent on Activity recreation. Fix: guard with `if (savedInstanceState == null) receiveShare(intent)` | fixed | next release | `ClipboardAndIntentTest.mainActivityGuardsInitialReceiveShareWithSavedInstanceState` |
