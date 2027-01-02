<!-- SPDX-License-Identifier: GPL-3.0-or-later -->
# Storage maintenance S0–S8: evidence record

2027-01-01. The record asked for by [the verification plan](../maintenance/05-verification.md). What was built, and its limits and rollback per milestone, is in [the implementation status](../maintenance/IMPLEMENTATION_STATUS.md).

**No physical phone was used.** Everything below ran on JVM and Robolectric in a container with 4 cores and 15 GB, or in GitHub Actions. Synthetic files only. Nothing here is a claim about a phone's speed, battery, or behaviour after Android ends the app.

## Runs

- **Base**: `main` at `b8d7839`.
- **Full local run**: everything `ciCheck` runs, in three parts one after the other, at `81ac72a`: 3,769 tests, 0 failed, 356 skipped by the suites themselves (slow or environment-bound cases and screenshot recorders), in both flavors, with lint, screenshots, policies and both debug APKs. Gradle reuses the result of a module whose inputs didn't change. The commits after it change documents and add one test (T11, deep folders), which passed with its module.
- **CI**: every pull request of the stack runs build, tests, lint and policies, a reproducible `fossRelease` build, and a launch smoke test on emulators with API 30 and 36. Links are in the status table.
- **Full local run after S9**: the same three parts on the code of [`58b49df`](https://github.com/tomerar/keepCleanr/commit/58b49df62a86536aec90576ab1f4f3810a008e80): 3,826 tests, 0 failed, 361 skipped by the suites themselves, in both flavors, with lint, screenshots, policies and both debug APKs. The 46 tests of the build rules passed too. The modules outside `app` ran just before #98, which doesn't touch them.
- **After the merge**: every commit of the stack passed CI on its own head, and [main passed](https://github.com/tomerar/keepCleanr/actions/runs/53243802439) at [`58b49df`](https://github.com/tomerar/keepCleanr/commit/58b49df62a86536aec90576ab1f4f3810a008e80) with S9 in it. S9 added `MaintenanceS9ConcurrencyTest`, `UpgradeTest`, `MaintenanceS9UpgradeTest`, `MaintenanceS9DuplicateTest`, `MaintenanceS9FlavorTest` and `MaintenanceS9ServiceStopTest`.

## T01–T16

"Passed" means an automated test passed. Class names are enough to find the cases: their names start with the ID.

| Case | Where | Result | Still needs |
|---|---|---|---|
| T01 replayed changes | `MediaReaderTest`, `MaintenanceS4Test` | Passed | – |
| T02 arrivals, edits, a deletion | `MediaReaderTest`, `RefreshBaselineTest`, `MaintenanceS4Test` | Passed | – |
| T03 two volumes, a rebuilt volume | `MediaReaderTest`, `RefreshBaselineTest` | Passed with a fake MediaStore | Phone: a real memory card or USB volume |
| T04 cancel at any point | `InventoryRefresherTest`, `MaintenanceS4Test` | Passed | – |
| T05 access lost, no answer, a changed selection | `InventoryRefresherTest`, `MediaReaderTest`, `MaintenanceS1Test`, `MaintenanceS4Test`, `MaintenanceS5Test`, `MaintenanceS8dTest` | Passed | Phone: Android's own "Select photos" screen |
| T06 replaced file, changed flags | `MediaReaderTest`, `RefreshBaselineTest`, `ReviewLedgerTest` | Passed | – |
| T07 page borders, failed publication | `MediaReaderTest`, `InventoryStoreTest` | Passed; the store on a real database file | – |
| T08 two writers | `InventoryRefresherTest`, `InventoryStoreTest` | Passed | – |
| T09 upgrade, low space, failed write | `MigrationTest`, `UpgradeTest`, `MaintenanceS4Test`, `MaintenanceS5Test`, `MaintenanceS9UpgradeTest` | Passed | Phone: install over the previous test build |
| T10 one file from two sources | `InventoryRefresherTest` | Passed | – |
| T11 names, loops, depth, many files | `RefreshBaselineTest`, `ScannerTest` | Passed. 100,000 files: run by hand with `MaintenanceMeasureTest`, not in CI | Phone: the real number of files |
| T12 nothing changed | `RefreshBaselineTest`, `MaintenanceS4Test` (named SCAN-5 there) | Passed: no body opened, no row read or written | – |
| T13 pending, keep, later, replaced | `ReviewLedgerTest`, `DownloadsReviewTest`, `MaintenanceS5Test` | Passed | – |
| T14 goal and trend | `SpaceGoalTest`, `SpaceHistoryTest`, `MaintenanceS6Test` | Passed | Phone: two weeks of real days |
| T15 renamed parent, new backup place, interrupted check | `ActionExecutorTest`, `BackupProtectionTest`, `FreeOriginalsTest`, `MoveEngineTest` | Passed | Phone: a real drive |
| T16 background look | `MaintenanceS7Test`, `MaintenanceS7SettingsTest`, `MaintenanceS9ConcurrencyTest` | Passed | Phone: restart, battery limits, real charging hours |

## U1–U7

| Flow | Where | Result |
|---|---|---|
| U1 Home without access, last full scan | `MaintenanceS5Test`, `MaintenanceS1Test` | Passed |
| U2 the first look announces nothing | `InventoryRefresherTest`, `DownloadsReviewTest`, `MaintenanceS5Test` | Passed |
| U3 return after downloading | `MaintenanceS5Test`, `MaintenanceS5ScreensTest` | Passed |
| U4 inspect one file | `MaintenanceS5ScreensTest` | Passed |
| U5 decide; a changed file isn't selected | `MaintenanceS5Test`, `MaintenanceS5ScreensTest` | Passed |
| U6 finish: moved to trash is not "freed" | `H1bFlowTest`, `DesignQaTest`, `H3HistoryTest` (existing), `MaintenanceS6ScreensTest` | Passed |
| U7 access taken back | `MaintenanceS1Test`, `MaintenanceS4Test`, `MaintenanceS8bTest`, `MaintenanceS8dTest` | Passed |

## S8 drills

| Drill | Where | Result |
|---|---|---|
| Connection lost, continued, practice restore, originals still not free to delete | `RestoreDrillTest` | Passed with fake storage |
| Damaged, missing, shortened and longer copies | `RestoreDrillTest`, `MaintenanceS8aTest` | Passed |
| KeepClear ended in the middle of a practice | `RestoreDrillTest` | Passed: leftovers go before the next one |
| A group changes no file, and stays when access is taken back | `MaintenanceS8bTest` | Passed |
| A system screen that doesn't exist or is refused | `MaintenanceS8cTest` | Passed |
| Comparison over the saved inventory | `MaintenanceS8dTest`, `GalleryCoordinatorTest` | Passed |

Accessibility was checked with the existing suites (`AccessibilityChecksTest`, `ContrastTest`, screenshots in Hebrew, dark and large text). TalkBack itself was **not run**.

## Time and memory

> Newer and with twenty runs: [performance report](../maintenance/PERFORMANCE_REPORT.md).

Measured on the development computer with 100,000 empty files: the table is in [S4 of the status](../maintenance/IMPLEMENTATION_STATUS.md#s4-home-uses-it). Three runs, not the twenty that the plan asks for before a tail claim, so no p95 is given.

| Target | State |
|---|---|
| SCAN-4, full scan in at most 60 s on the phone | **Not run** |
| SCAN-5, unchanged scan in at most 10 s on the phone | **Not run** |
| Battery cost of the daily look (S7) | **Not run**. It stays off by default |

Settings › Advanced › Device check measures the first two on the phone, read-only, and counts differences between the saved inventory and an independent scan.

## Privacy and recovery

- No new permission, dependency or network use in the program.
- The new tables and files hold no content of a file. The inventory holds paths, as the old index did, and stays on the phone. The space history holds numbers only. A group file holds its rules and the files that were taken out or have a reminder.
- Schema 8 → 9 only adds tables. An older build can't open schema 9. It says so and changes nothing (`MaintenanceS9UpgradeTest`). A fault is therefore fixed with a newer build; going back to an older one, clearing KeepClear's storage or emptying the trash is never the way out.
- No milestone added a way to delete. Everything still goes through `ActionExecutor`.

## On the phone (OnePlus 10T, no computer)

Test mode stays **on**. Use two harmless documents that you download for this. Write down only numbers and times.

| # | Do | Expect |
|---|---|---|
| M-1 | Install the test APK over the old "KeepClear test" and open it | Settings, trash and backups are as before; test mode is on |
| M-2 | Scan twice. Then Settings › Advanced › Device check, and send the report | Nothing disappears between scans. "Repeated scan" shows two times and 0 differences |
| M-3 | Download two documents, scan, open "What's new in Downloads", leave, open again | The same two wait |
| M-4 | "Keep this version" on one, "Remind me later" on the other, scan | Neither waits now |
| M-5 | Take file access away in Android's settings, return, give it back, scan | No names while access is missing; the decisions are still there |
| M-6 | Set a free space goal | Home says what is missing in one line; nothing is selected |
| M-7 | Create a group, look at the preview, save, remove | No file changes |
| M-8 | Backup tab, with a backup on a drive: "A practice restore" | Three files come back exactly, and nothing stays behind |
| M-9 | Settings: turn on "Check once a day what's new", charge overnight, look at the battery page next day | One look at most; KeepClear isn't near the top. Otherwise turn it off |
| M-10 | Apps: open an app, then its storage page | Android's page opens, or KeepClear says it couldn't |
| M-11 | Hebrew, largest text, dark mode, TalkBack on the new screens | Nothing is cut off; every button has a name |
| M-12 | Refuse the photos question twice, then tap "Allow access" again. Do the same with notifications and a switch in Settings (S11c) | A sheet says what is missing; its button opens Android's page of KeepClear, where it can be allowed |
| M-13 | Scan to the end, take some photos and a video, and scan again a week or more later with the same access. Then switch All files access off and on (S12) | "What changed by kind" names both days, and the growth is close to what was added. With other access it says that the days can't be compared |
| M-14 | Turn test mode off for this one. In Android's settings turn off All files access of "KeepClear test", or use the Play build. Backup tab › "Restore from a backup" › the drive › "Restore to a folder you choose" › Pictures. Restore one month; then restore it again. Then pick a folder on a memory card (S13b) | The files are in Pictures › KeepClear Restored and open in the gallery. The second time all of them "were already on the phone". The card's folder is refused with a reason. Write down how long 100 photos take |
| M-15 | Play build, or All files access off: Downloads › "Look at files you choose". Pick an installer, a PDF and a copy of it. Look for exact copies. Then delete one in Android's Downloads and come back. Then leave the screen and open it again (S13a) | Sizes are those of the Files app. The copy is found. The deleted one is gone from the list, which says so. After leaving, the screen is empty |
| M-16 | A computer or network drive at home, best a Windows 11 one: Settings › Advanced › "Set up a computer at home", paste the folder's address. Back up about 200 photos. Turn the phone's Wi-Fi off in the middle, on again after 10 seconds, and tap Continue at once. Then put the computer to sleep and tap Continue. Then restore 3 photos (S13c) | It connects. It goes on from the same file right away. With the computer asleep it says by name that it can't be reached. The restored photos open. Nothing new appears in the backup's folder because of the restore |
