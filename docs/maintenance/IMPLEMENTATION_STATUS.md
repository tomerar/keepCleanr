<!-- SPDX-License-Identifier: GPL-3.0-or-later -->
# Storage maintenance: implementation status

The record of the S0–S8 program, of S9, the hardening after it ([backlog](04-delivery.md), [verification plan](05-verification.md)), and of S10–S14 ([backlog](PRODUCT_COMPLETION.md)). One section per milestone, updated in the pull request that changes it. Statuses: `NOT_STARTED`, `IN_PROGRESS`, `IMPLEMENTED`, `TESTED` (automated tests pass), `BLOCKED`, `MERGED`, `DEVICE_VERIFIED` (checked on a physical phone). Nothing here is a claim about a phone unless it says `DEVICE_VERIFIED`.

| ID | Milestone | Status | Pull request | Merge commit on main |
|---|---|---|---|---|
| S0 | Baseline audit | MERGED | [#80](https://github.com/tomerar/keepCleanr/pull/80) | [`98eb59d`](https://github.com/tomerar/keepCleanr/commit/98eb59de47efbcfd67d2fa9672e19f4696a5ecfc) |
| S1 | Correctness tests and defects found by them | MERGED | [#80](https://github.com/tomerar/keepCleanr/pull/80) | [`98eb59d`](https://github.com/tomerar/keepCleanr/commit/98eb59de47efbcfd67d2fa9672e19f4696a5ecfc) |
| S2 | Incremental engine (pure Kotlin) | MERGED | [#81](https://github.com/tomerar/keepCleanr/pull/81) | [`20ccf4a`](https://github.com/tomerar/keepCleanr/commit/20ccf4a27cd55661547b5ded7f26e0dcfd8e88c6) |
| S3 | Inventory persistence (schema 9) | MERGED | [#82](https://github.com/tomerar/keepCleanr/pull/82) | [`60c5dd7`](https://github.com/tomerar/keepCleanr/commit/60c5dd781fe6c6013824c17fd75ba0878bbc4794) |
| S4 | Foreground integration, both flavors | MERGED | [#83](https://github.com/tomerar/keepCleanr/pull/83) | [`eea635b`](https://github.com/tomerar/keepCleanr/commit/eea635b9da0c10356820542202b00a0f41014c42) |
| S5 | Downloads review | MERGED | [#84](https://github.com/tomerar/keepCleanr/pull/84) | [`238aee0`](https://github.com/tomerar/keepCleanr/commit/238aee03d5588800edcfc7324dab92e4abcb46bc) |
| S6 | Goal, history and trend | MERGED | [#85](https://github.com/tomerar/keepCleanr/pull/85) | [`1bc9cdc`](https://github.com/tomerar/keepCleanr/commit/1bc9cdce6f4fa3032d93c64b1cc2c4f4040da2ac) |
| S7 | Optional background maintenance | MERGED, off by default | [#86](https://github.com/tomerar/keepCleanr/pull/86) | [`8a83a38`](https://github.com/tomerar/keepCleanr/commit/8a83a382017ed0bfe059818dc54c7bc8a564b3f2) |
| S8a | Guided backup and practice restore | MERGED | [#87](https://github.com/tomerar/keepCleanr/pull/87) | [`e8de0eb`](https://github.com/tomerar/keepCleanr/commit/e8de0eb14022fd73bd17335929578820f4e6fb65) |
| S8b | Virtual groups | MERGED | [#88](https://github.com/tomerar/keepCleanr/pull/88) | [`1ddd497`](https://github.com/tomerar/keepCleanr/commit/1ddd497e78d087feed33c2b581fa955c2f0e12fb) |
| S8c | App guidance | MERGED | [#89](https://github.com/tomerar/keepCleanr/pull/89) | [`bc825d2`](https://github.com/tomerar/keepCleanr/commit/bc825d257b260e5bcabd63028e7cc3b27aea82d0) |
| S8d | Gallery integration | MERGED | [#90](https://github.com/tomerar/keepCleanr/pull/90) | [`d627c44`](https://github.com/tomerar/keepCleanr/commit/d627c44bde6ff50d327a9e3a922ba99dd3a3fb50) |
| S8e | Final regression and handoff | MERGED; the phone part is open | [#91](https://github.com/tomerar/keepCleanr/pull/91) | [`0ae60d0`](https://github.com/tomerar/keepCleanr/commit/0ae60d0b8b5dc697d4f6e95ae98cc593a1fe555c) |
| S9.1 | Who may read and publish in the background | MERGED | inside [#86](https://github.com/tomerar/keepCleanr/pull/86) | [`8a83a38`](https://github.com/tomerar/keepCleanr/commit/8a83a382017ed0bfe059818dc54c7bc8a564b3f2) |
| S9.2 | Time and memory of scans; duplicates read again before they go | MERGED | [#94](https://github.com/tomerar/keepCleanr/pull/94) | [`7cad3dd`](https://github.com/tomerar/keepCleanr/commit/7cad3dd1f009bb30f1c430589511476c4837bf74) |
| S9.3 | Upgrade of a used version 8 app | MERGED | [#94](https://github.com/tomerar/keepCleanr/pull/94) | [`7cad3dd`](https://github.com/tomerar/keepCleanr/commit/7cad3dd1f009bb30f1c430589511476c4837bf74) |
| S9.4 | Both builds, and the gallery integration plan | MERGED | [#95](https://github.com/tomerar/keepCleanr/pull/95) | [`d3f9e69`](https://github.com/tomerar/keepCleanr/commit/d3f9e695111b123a91a6b03b16f1c9397b77faa5) |
| S9 | A backup continued while the last run ends | MERGED | [#98](https://github.com/tomerar/keepCleanr/pull/98) | [`58b49df`](https://github.com/tomerar/keepCleanr/commit/58b49df62a86536aec90576ab1f4f3810a008e80) |
| S9 CI | Android images kept between runs | MERGED | [#93](https://github.com/tomerar/keepCleanr/pull/93) | [`09111d3`](https://github.com/tomerar/keepCleanr/commit/09111d3030f0ba223adefabf9dac9b837c5421ed) |

### S10–S14

Nothing here is merged without the owner's approval. The pull requests build on each other in the order S11a → S11b → S10c → S11c → S12 → S13 → S14; the gallery's (S10a, S10b) stay on their own branch.

| ID | Milestone | Status | Pull request | Phone |
|---|---|---|---|---|
| S11a | Home: storage summary and one next step | TESTED | [#102](https://github.com/tomerar/keepCleanr/pull/102) | not run |
| S11b | Downloads: list, filters, search, sort, details | TESTED | [#103](https://github.com/tomerar/keepCleanr/pull/103) | not run |
| S10a | Gallery test build from #96 on current main | TESTED | [#96](https://github.com/tomerar/keepCleanr/pull/96) | not run |
| S10b | Gallery with All files access, read-only | NOT_STARTED | – | – |
| S10c | More exact duplicates, read-only first | TESTED | [#104](https://github.com/tomerar/keepCleanr/pull/104) | not run |
| S11c | The other journeys | TESTED | [#105](https://github.com/tomerar/keepCleanr/pull/105) | not run |
| S12 | Suggestions that explain themselves, changes by kind | TESTED | [#106](https://github.com/tomerar/keepCleanr/pull/106) | not run |
| S13b | Restore without All files access, recovery guide | TESTED | [#107](https://github.com/tomerar/keepCleanr/pull/107) | not run |
| S13a | Files the user chooses, in Play | TESTED | [#108](https://github.com/tomerar/keepCleanr/pull/108) | not run |
| S13c | Home backup, SMB #36, Google Photos | TESTED | [#109](https://github.com/tomerar/keepCleanr/pull/109) | not run |
| S14 | Release-readiness audit | NOT_STARTED | – | – |

## S0: baseline

- **Base**: `main` at `b8d7839` (2027-01-01). Open at that moment: #77 (gallery G4b, not part of this program, left alone) and #79 (`ScanIndexRefreshTest`, a draft; its commit is included here with its author).
- **CI on that commit**: all five jobs green (build/tests/lint/policies, reproducible build, launch smoke tests on API 30 and 36, test APK).
- **Local run of the same tasks** (`ciCheck`, split into lanes; container with 4 cores and 15 GB, no device): 3,153 tests, 0 failed, 354 skipped by the suite itself (slow or environment-bound cases and screenshot recorders), screenshots verified.

Four things failed first because of the container, not the repository. They are listed so nobody mistakes them for defects: Maven Central answered HTTP 429 (solved with Google's public mirror; the repository's SHA-256 verification still applied), Robolectric's own downloader hit the same limit (`keepclear.robolectricRepoUrl`), two full lanes at once ran out of memory (run one at a time), and without a UTF-8 locale Gradle can't write a report for a test whose name contains "›".

### What the code did at the baseline

| Step | Where | Observed |
|---|---|---|
| Start | `HomeViewModel.scan()` | Every refresh is a full scan. `sinceGeneration` was never passed by the app. |
| MediaStore | `MediaStoreSource.query(null)` | One query over the merged `external` view of all volumes. |
| Walk | `Scanner` | Walks every root on every refresh (`foss` with All files access), then merges MediaStore flags by path. Opens no file. |
| Save | `ScanIndex.write` / `finish` | Writes **every** row again, in batches that are visible at once; a complete run deletes what it didn't see. |
| Read back | `ScanIndex.favourites` | The only production reader (MOVE's "keep favourites", P2). `previous()`, `lastGeneration()` and `ScanDiff` had no production caller. |
| Classify | `classifyRun` | From the items in memory, never from the index. |
| Act | `SafetyGuard`, `ActionExecutor` | Re-checks each item live. Not touched by this program. |

Consequence for the plan: reading bodies is not the cost of a refresh (there are none), so "no body is read again" is a guard, not a saving. The costs are the walk, the MediaStore rows and rewriting the index. In `foss` the walk stays (there is no change token for a folder tree); the other two can become incremental.

## S1: correctness tests and defects

- **Requirements**: SCAN-3, SCAN-5, SCAN-6, E-STO-6, E-PERM-1; T01–T03, T05, T06, T11, T12 and U7.
- **New test support** (`engine/scan` test fixtures, usable by every module): `FakeMediaStore` follows Android's documented generation and version rules and is the independent oracle; `CountingGateway` counts folders, entries, opened bodies and bytes.

Defects reproduced by a test and fixed here:

| # | Defect | Effect | Now |
|---|---|---|---|
| D1 | A null MediaStore cursor was read as an empty library. | The scan passed as complete, so the index dropped every media row. | `MediaUnavailableException`; the scan is incomplete and the index is left alone. |
| D2 | A MediaStore error ended the scan with an uncaught exception. | Home could crash. | The walk goes on without MediaStore; the result is marked incomplete. |
| D3 | Without MediaStore's answer, every walked file counted as "not a favourite". | A favourite could be offered under "Clean now", and the saved flags used by MOVE were overwritten. | `ScanItem.flagsKnown`: unknown counts as a favourite, and nothing is saved from such a run. |
| D4 | A folder that failed with an I/O error still gave a complete scan; so did a root that wasn't there. | Its index rows were dropped and the result looked complete. | Incomplete. A folder deleted during the scan is still simply gone. |
| D5 | After access was taken back, Home kept showing names, previews and selections from before. | Private names stayed visible (U7). | `AccessChange`: they leave the screen on the next resume, whatever is still running. |

`ScannerTest` "unreadable directory is reported" asserted `complete = true`; that assertion was the D4 defect and now asserts `false`. No other existing assertion changed.

- **Known and not fixed here**: batches of an unfinished scan are visible in the index (SCAN-3 "no partial DB state visible"), and one generation for all volumes can't be a checkpoint (`RefreshBaselineTest`, T03). Both are what S2–S4 replace.
- **Safety**: no deletion, trash, MOVE or permission code changed. The classifier only became stricter.
- **Rollback**: revert the commits; no stored format changed.
- **Needs a phone**: taking access back in Android's settings while a group or a preview is open, with both the photo permission and All files access.

## S2: the incremental engine

- **Requirements**: SCAN-3, SCAN-5, SAFE-2 (amended); T01–T08, T10, T12, T13 and U2 at engine level. Decision: [ADR 0016](../adr/0016-incremental-inventory.md).
- **Code** (`engine/scan`, pure Kotlin, no new dependency): `MediaCatalog` (port), `MediaReader` (one volume), `InventoryRefresher` (one refresh), `InventoryStore` (port), `ReviewLedger`, `ContentVersion`, `ReviewArea`. `Scanner` only gained two facts in its events: the end of a root, and whether an unreadable folder is gone.
- **Nothing in the app uses it yet**: Home still scans as before.
- **Tests**: 37 new. The oracle is an independent full `Scanner` run, or the fake MediaStore itself. 150 random histories of one volume and 120 of a whole phone, with changes, failures and rebuilt volumes in between; a stop at every single store call, both as a cancellation and as a full disk.
- **Do the tests catch anything?** Ten deliberate defects were put in one at a time (deletions not stored, scope ignored, rebuilt volume unnoticed, holes ignored, …). Nine were caught at once. The tenth (a replacement of the same size) got through, so its test was added; now all ten are caught.
- **Cost, counted not timed**: 10,000 rows with seven changes read 7 rows and 10,004 ids, against 10,004 rows at the baseline. An unchanged refresh reads and writes no row and opens no file.
- **Limits**: see "Consequences" in the ADR.
- **Rollback**: revert; nothing stored, nothing wired.

## S3: persistence

- **Requirements**: SCAN-3 ("no partial DB state visible"), SCAN-5, MIG-1/2, P2; T07–T09 on a real database file.
- **Code**: `core/database/Inventory.kt` (`RoomInventoryStore`, `ReviewDecisions`), schema 9 as an auto-migration that only adds tables. No existing table, column or row changes; the migration test compares every authoritative row (trash, backup proofs, hashes, scan index) before and after.
- **Nothing in the app uses it yet.**
- **How failure was tested**: an SQL trigger makes each statement of a publication fail in turn (eight places); the database file and its log are copied while rows are staged and again just before the commit, and the copies are opened as a new process would find them. Each time the last publication is intact and the next run works.
- **Model test**: 300 random runs on Room and on the in-memory contract give the same inventory after every step.
- **Changed in the S2 engine while building this**: walked rows store a three-state favourite flag. The first version would have answered "not a favourite" for a new file whenever MediaStore fell back to the older reader. The device number of a file's identity is no longer stored, because a restart would have rewritten every row.
- **Do the tests catch anything?** Four deliberate defects in the store: two were caught, two got through (a cleared run that publishes; flags of an absent card). Both now have a test that catches them (checked by putting the defects back).
- **Rollback**: revert before a release. An installed build that already opened schema 9 can't be downgraded to schema 8 (Android refuses a lower version and Room has no downgrade); that is the same as for every earlier schema, and no user data is in the new tables until S5.

## S4: Home uses it

- **Requirements**: SCAN-3, SCAN-5, LOW-1/3/4, P2, U7; T01–T05, T09, T12, T13 through Home's real ViewModel, in both flavors.
- **Code**: `MediaStoreCatalog` and `MediaQueries` (`core/storage-media`), `app/Inventory.kt` (access scope, refresher, "Selected photos" check, log line), `HomeViewModel.scan`, `KeepClearApplication.favourites`, device check section "Repeated scan".
- **What changed for the user**: nothing to look at. Repeated scans write only what changed. After access is taken back *while* a scan runs, nothing of that scan is shown. With "Selected photos", taking a photo out of the selection removes it from the screen on return.
- **Safe fallbacks**: no answer from the page-by-page reader → the older one-query reader; no volume at all counts as no answer; a full disk → the scan goes on in memory and says "incomplete"; under 500 MB free → nothing is saved (LOW-1).
- **The old index** (`scan_item`, `scan_run`) is no longer written. It answers MOVE's favourites until the first refresh after the update is saved, then it is emptied. It held nothing a user chose or did.
- **The oracle**: after each of 12 random rounds of changes Home must show exactly what an independent full scan shows through the same rules. On the phone, "Device check" does the same comparison read-only and reports the two times and the number of differences.
- **Measured on the development computer, not on a phone** (100,000 real empty files, half of them in one folder; real database file; median of three runs; `MaintenanceMeasureTest`, run by hand with `KEEPCLEAR_MEASURE=100000`):

  | | Before S4 | S4 |
  |---|---|---|
  | First scan, saved | 1.7 s | 2.6 s (rows are staged, then published) |
  | Unchanged scan, saved | 8.5 s | 1.7 s |
  | 100 files changed | – | 1.7 s |
  | MediaStore rows read, unchanged | 100,000 | 0 (and 100,000 ids) |
  | Rows written, unchanged | 100,000 | 0 |
  | Most memory in use while reading | 34 MB | 61 MB |
  | Database file | not measured | 34 MB |

  Reading alone, with nothing saved, takes 0.65 s there. SCAN-4 (60 s) and SCAN-5 (10 s) are phone targets and stay **unproven until Device check runs on the owner's phone**.
- **Not incremental**: the folder walk (`foss`), and the second pass that looks into archives in every scan, as before.
- **Limits**: with "Selected photos", and for photo access without All files access, MediaStore doesn't show everything; files it hides have no favourite flag. Their stored flag is "unknown" for MOVE. The classification of a granted WhatsApp folder in that mode is unchanged by this program.
- **Rollback**: revert this PR; Home then scans as before and the old index fills again at the next scan.

## S5: what's new in Downloads

- **Requirements**: SCAN-8 (new), SAFETY-10, CLS-7; U1–U6, T09, T12, T13, and T05 for the new screens; E-DL-1…6.
- **Code**: `engine/classify/DownloadsReview` (pure: what waits, from the scan's own items, the ledger and the decisions), `Downloads.kt` and `DownloadsScreen.kt` in the app, `HomeViewModel.keepDownloads/laterDownloads/undoDownloads`, `ReviewDecisions.restore`. Texts are in their own file, `maintenance.xml`.
- **Reused, not copied**: the review grid, one-by-one review, preview, confirmation, trash and undo. The download lists are views over the same items as the review lane, so there is no second way to a deletion and nothing is counted twice: the lane totals don't change.
- **Decisions**
  - The decisions are "keep this version", "remind me later" and the existing "don't suggest this again" as "protect". Keeping a version doesn't hide the file from the review lane.
  - A reminder is a date in the list, not a notification. Notifications are S7's, and off by default.
  - Kinds go by the end of the name only, and the text says so.
  - "Large" starts at 50 MB.
  - A decision about a file that is gone is forgotten after a year.
- **U5** applies to every review group, not only to downloads: a selected file that changed or went away before the next scan isn't selected any more.
- **Found while checking the screens**: at 200% text on a 320 dp phone the selection bar broke "954MB" in the middle and covered the files. It did the first before S5. The bar now wraps and takes at most half the window.
- **Limit**: a download that was trashed, scanned as gone and restored can be listed as new again (E-DL-6).
- **Fixed after the first commit**: lint found a date function that Android has only from version 14, so "Remind me later" would have crashed on Android 11–13. The automated review found that a cancelled scan kept saying "nothing new"; now the card says that the last look didn't finish.
- **Rollback**: revert this PR. Decisions stay in their table, unused.

## S6: free-space goal, history and trend

- **Requirements**: SCAN-7 (made precise), SCAN-9 (new); T14; E-SP-1…7.
- **Code**: `engine/classify` `SpaceHistory`, `SpaceTrend`, `SpaceGoal` (pure); `DayLine` in the design system; `Space.kt` and `SpaceScreen.kt` in the app; `HomeViewModel.setGoal/clearSpaceHistory`. `CleanPlanner.copies` is the piece that already knew which files are copies of each other, now with a name.
- **Decisions**
  - The measurements are one small text file in private storage, like "What KeepClear did", and not a database table: 30 lines of five numbers don't justify a migration. Schema stays 9.
  - A measurement is taken when Home reads the free space anyway. Nothing runs for it.
  - The plan asked for a trend in "shadow mode" before predictions are shown. Each phone does that for itself: the days before the last three must have foretold today's free space within 2% of the phone, otherwise no number of days is shown.
  - Three more reasons to stay silent than planned: the days lie further from the line than it falls, a quarter of them point up, or the goal is more than 30 days away. An uneven fall gives a range.
  - The trash comes first in "What could help", because the user already decided about those files.
- **Kept apart**: measured free space, what could be freed, copies (never counted) and the trash (its own row). What KeepClear really freed stays in its own screen.
- **Do the tests catch anything?** Ten deliberate defects in the engine, one at a time (series joined, last copy counted, unconfirmed estimate shown, …): all caught.
- **Limits**: free space is only measured on days KeepClear is open. The thresholds are reasoned, not tuned on real phones.
- **Rollback**: revert this PR. The file and the goal stay unused in private storage.

## S7: the daily look and the weekly summary

- **Requirements**: SCAN-10, SET-4, SET-5 (new); T16; E-BG-1…8. Decision: [ADR 0017](../adr/0017-background-look.md).
- **Code**: `Maintenance.kt` (switches, `SummaryPolicy`, `BackgroundLook`, two thin workers, schedule, notification) and `MaintenanceSettings.kt`. `homeRefresher` got one question it asks again before saving: is this still allowed? `DownloadsReview.newestAt` says when the newest waiting file came.
- **Reused**: Home's refresh with its publication rules, WorkManager, the channel list, the permission question and the app language for notifications. `SpaceReminder` and `CheckReminder` are unchanged.
- **Differences from the plan**
  - Every look needs charging, not only a weekly full one: what a look costs on a phone isn't known.
  - The summary doesn't keep a list or a hash of what it showed. It compares one time: when the newest waiting file came, and when the user last looked.
- **Limits**: no physical phone was available. Not proven: battery cost, how often OxygenOS really runs the job, restarts and battery restrictions (E-BG-8). That is why both switches are off.
- **Rollback**: turn the switches off, or revert this PR. After a revert, a job that was scheduled finds no worker class and WorkManager drops it as failed.

## S8a: guided backup and a practice restore

- **Requirements**: MOVE-25, MOVE-26 (new); E-PR-1…7. Safety rules unchanged: a passed practice is no proof for freeing originals (SAFETY-5), and nothing is deleted when a transfer ends.
- **Code**: `RestoreDrill.kt` and `VerifiedCopy.kt` in `engine:restore`; `BackupGuide.kt` in the app (the four steps, the stored result, the card); `TaskKind.TRIAL`. `RestoreEngine` now reads files through the same `fetchVerified`, so the practice tests what a real restore does.
- **Reused**: the backup places, the capacity check and resuming (MOVE-5), the name rules, the second check (MOVE-15), guest places as copy-only, and the task runner with its stop button. None of them was written again.
- **Defect found in the existing restore and fixed here**: stopping a restore in the middle left an unfinished `.kc-restore-…` file in the photo folder. The clean-up ran in a coroutine that was already cancelled, and the phone's storage refuses such calls. The tests didn't see it because the fake storage accepted them; now it refuses them too, for every module.
- **Changed wording of a result**: if the copy read from the place is right and the phone stores it wrongly, the file counts as "failed" and no longer as "damaged". The backup is fine in that case.
- **Limits**
  - Three files prove three files. The card says so.
  - A practice that Android ends leaves at most one copy in KeepClear's cache, until the next practice or until Android clears it.
  - Real Wi-Fi, a real router and a computer that goes to sleep were not available.
- **Rollback**: revert this PR. It adds no database change; the last practice's result is a small private settings file nothing else reads.

## S8b: the user's own groups

- **Requirements**: REV-9, REV-10, REV-11 (new); E-GR-1…7. No safety rule changes: a group gives no permission for any action.
- **Code**: `FileGroups.kt` in `engine:classify` (rules, matching, totals, the versioned file format); `FileGroupsModel.kt` (the store and a ViewModel of its own) and `FileGroupsScreens.kt` in the app; three screens and one Home card.
- **Reused**: the scan's own result, so there is no second scan and no second index; the kinds of Downloads; the reminders of S5 with their undo; the detail screen of the review lists.
- **Stored**: `groups/groups-v1.json` in KeepClear's private storage, which Android never backs up to a cloud. It holds the rules and the paths the user took out of a group, never what matched.
- **Changed from S5**: a reminder older than a year is forgotten only when no scan knows the file any more. Before, that looked at Downloads alone and would have dropped reminders about files elsewhere.
- **Decisions**
  - Reminders are shared with Downloads: the same file and version has one reminder, wherever it was set.
  - "Older than" counts days of 24 hours, so a trip to another time zone moves no file in or out.
  - No deletion from a group. That stays in the lists with their own explanations and checks.
- **Limits**: a file that was renamed or moved counts as another file, so it can come back into a group it was taken out of. The `play` build sees only photos, videos and audio, as everywhere.
- **Rollback**: revert this PR. There is no database change; the file with the groups is then simply not read.

## S8c: what an app keeps

- **Requirements**: REV-6 (changed), REV-12, REV-13 (new); E-AP-1…4. No new permission.
- **Defect found in the existing Apps tab and fixed here**: an app installed long ago that Android has no usage record of was listed as "Not opened in about 6 months", with an Uninstall button. A missing record is not a sign of anything: Android keeps that history for a limited time and can lose it.
- **Code**: `AppsReport.unknownUse` in `engine:classify`; `AppGuideSheet.kt` and `SystemScreens.kt` in the app. Opening another app no longer crashes when it was removed a moment before.
- **Reused**: the sizes Android reports, the hints per app (SAFE-9), Android's own uninstall and archive windows, and the rule that test mode opens neither (SAFETY-9).
- **Limits**: which screens a phone has differs by maker. What a OnePlus shows for "Open Android's storage screen" has to be looked at on the phone.
- **Rollback**: revert this PR; nothing is stored.

## S8d: similar photos

- **Requirements**: REV-14 (new); E-GC-1…5. The gallery's own rules are unchanged (GAL-1, GAL-4, GAL-10, GAL-21).
- **What was integrated**: the free-space screen leads to the existing comparison, and only when it has photos to open. Everything else here is verification: the comparison works on what the inventory saved, counts stay single, favourites and changed files leave, and access taken back hides the groups.
- **Kept small on purpose**: the gallery is developed in its own open pull request (#77). This one changes its coordinator in one place, a defect that CI hit on #85: a start at the moment the previous run ends was dropped.
- **Limits**:
  - With All files access (the usual `foss` setup) photos are found by walking folders, and the gallery has no reader for those yet (an open item of G1b/G4a). The link then doesn't show.
  - Exact copies are still only looked for between a messenger's "Sent" folder and the rest of the phone, and only for files read by path. In `play` they are not reported as exact copies.
  - "Keep this version" and "Later" in Downloads are about that list. They don't take a photo out of a comparison; "Don't suggest this again" does.
- **Rollback**: revert this PR; nothing is stored.

## S8e: final regression and handoff

- **Requirements**: HELP-1 (a twelfth topic, "Keeping space free"). No other behaviour changed.
- **Evidence**: [the record](../verification/maintenance-2027-01-01.md) has T01–T16, U1–U7 and the S8 drills with their tests, what only a phone can show, and the phone checklist M-1…M-11.
- **Added while collecting it**: T15 had no test of its own at the choke point, and T11 none for very deep folders. Both exist now; neither found a defect.
- **Test build**: the CI job "Test APK (fossDebug)", started by hand on this branch. It carries the public test key or the private one from the Actions secrets, as on `main`. Release signing wasn't touched.
- **Merging**: lowest pull request first (#80, then #81 and so on). Each one is based on the branch below it.
- **Together with #77** (gallery G4b, open): six files conflict, checked with a trial merge that was thrown away: `CHANGELOG.md`, `AppScreens.kt`, `MainActivity.kt`, `H3HelpTest.kt`, the English `help.xml` and the generated `hebrew-review.md`. In each of them both sides add lines at the same place, so both stay. Whichever is merged second needs a new full test run.
- **Left open**: everything marked "phone" in the record. Until M-2 is done, SCAN-4 and SCAN-5 are not proven.
- **Rollback**: each milestone names its own. The whole program: revert the pull requests from the top down. On main that means a newer build with the revert in it and schema 9 kept. A phone that already ran schema 9 is never asked to go back to an older build, clear the storage or empty the trash (see S9.3).

## S9: hardening

Assignment: [S9](S9-HARDENING.md). No new feature, permission, table or column.

### S9.1: who may read and publish

- **Defect, reproduced**: `BackgroundLook.run` started its work before it knew whether it was its turn. Of 12 new tests with barriers, 6 failed on the old code. A second look read the phone next to the first, and one that had lost its turn could still be reading when a scan of the user began.
- **Defect, reproduced**: a weekly summary stayed in the notification shade after the downloads were opened, the switch was turned off or access was taken back.
- **Now**: a look registers first and starts only then. A scan of the user, the switch or the scheduler ends it and waits for it. Whatever is published is complete, and a summary that isn't true any more is taken away.
- **Tests**: `MaintenanceS9ConcurrencyTest`, 15 cases in both flavors, none with a fixed waiting time. Eight deliberate defects: all caught.
- **Where**: inside #86, before it was merged, because the fault was there.

### S9.2: time and memory

- **Measured first**: [performance report](PERFORMANCE_REPORT.md), with what each step of a refresh costs.
- **Changes** (#94): published and current rows are compared side by side; a first reading is written once; paths are kept in plain arrays; the saved list of a folder tree is gone through only when a file is missing; checking a path makes no other texts. Every scan still compares with everything that exists.
- **Archives** (#94): the files that came out of an archive are read again only when they changed. Their checksums live in memory and never lead to a deletion by themselves.
- **Safety gain**: before an unpacked archive goes to the trash, every unpacked file is read again and compared by content; it was size and date before. Before a duplicate goes, all of it is read again too; before, only the copy that stays was.
- **A fault of this work, found by the review of #94 and fixed before the merge**: the first version skipped the look at the beginning and the end of a duplicate whose checksum was remembered. A file written over in place with the same size and date then still counted as a copy. Three tests reproduce it and its neighbours.
- **Tests**: existing oracles, plus the new tables against the standard ones. 21 deliberate defects: 17 caught at once; the other four have a test now. Three more for the duplicate check: all caught.

### S9.3: a used version 8 app

- `UpgradeTest` and `MaintenanceS9UpgradeTest`: settings, kept choices, backup records, trash and history go through the upgrade unchanged, also when the disk is full in the middle and when the app is killed between staging and publishing and opened again.
- **Limit on going back**: a phone that opened schema 9 can't run a build with schema 8. The way back is a newer build, never clearing the storage or emptying the trash.

### S9.4: both builds, and the gallery

- [What each build can see and do](FLAVOR_CAPABILITIES.md), with a test for every kind of file in both flavors (`MaintenanceS9FlavorTest`). Where the Play build can't see documents, it now opens Android's own Downloads.
- [Similar photos and maintenance](GALLERY_INTEGRATION.md): #77 put together with main on a branch of its own. Git merged one place without a word and wrongly; it is fixed there with tests. So is a fault of #77 that its review found: a photo whose group had been refused could still be in the list Android asks about.

### Found while merging

- CI of #88 failed in a gallery test: a comparison started at the moment the last one ended was lost. That was a real fault with a fix in #90. The fix was brought forward into #88, where its test fails without it.
- A gallery test failed now and then because it did what the user does on a thread of its own, which the app never does. The test acts on the app's thread now; no assertion changed (#95).
- The SMB test of issue #36 failed once more, on #94, and this time the diagnostic caught it: the folder was already gone, and only the first listing after the delete was behind. Nothing of S9 touches it. The issue stays open.
- A test of #94 failed in CI because its set-up called the executor on the main thread, where the executor now reads a whole duplicate. The app calls it in the background everywhere. The set-up does too now, the check is unchanged, and `MaintenanceS9DuplicateTest` shows the same through the app: a copy written over since the scan stays, and nothing is read on the main thread.
- A device test failed once on #97, which has no code: a backup that was paused and continued said "paused" again. That was a real fault, older than this work. A run ends on a thread of its own, and it stopped the service with the number of the newest start, which could already be the continued backup's. The same happened when a check or restore ended. `MaintenanceS9ServiceStopTest` holds the stop in the middle and fails every time without the fix (#98). The device test itself could also take one run for another; the log doesn't tell which of the two it was, and both are fixed. No file was at risk: originals are freed only in a step of their own.
- CI downloads Robolectric's Android images in every run, and Maven Central refused several runs at once (HTTP 429). #93 keeps them between runs. No check was skipped for it.

## Automated review of #80–#82 (2027-01-01)

Six findings, all confirmed in the code and fixed on the PR they were about, then merged upwards. All but the second were reproduced by a failing test first.

| PR | Found | Now |
|---|---|---|
| #80 | Losing photo access while music stays allowed is "partial" before and after, so names stayed on screen | The single permissions are compared |
| #80 | A running classification could show its result after access was taken back (a suspension between the check and the update) | Check and update are one step. No test forces this timing; the order of the code rules it out |
| #81 | One volume's changes were saved without their checkpoint when a later volume failed | Nothing is staged until every volume answered |
| #81 | The fallback reader never re-checked "Selected photos" | It is asked again at the end; no answer counts as changed. S4 also compares again on return |
| #81 | A folder unreadable the first time counted as read: old files would later be "new" | They are baseline |
| #82 | Favourite flags below an unreadable folder were still answered | Unknown, unless another source sees the file |

Later findings, each confirmed in the code. Those of #86 and #87 were reproduced by a failing test first.

| PR | Found | Now |
|---|---|---|
| #84 | After a cancelled scan, Downloads was still called up to date | Only a finished scan says so |
| #86 | An interrupted look forgot the notification that was still waiting | The waiting one stays until a complete look replaces it |
| #86 | "Shown" was recorded although Android blocks KeepClear's notifications or this kind of them | The permission, the app's switch and the kind's own switch are all asked |
| #87 | After a practice found damage, another one was never offered, also when the copies were repaired | A second check that finds every copy right offers it again. Of a copy that was made again the newer one is tried |
| #87 | What a killed practice left could itself be the reason for "no room" | It is removed before the free space is measured |
| #88 | The form of a group went on showing what matched before the last scan | It follows every scan while it is open |

CI found two more: the gallery said a stopped comparison could continue although a file action was running (a race in the existing code, C237), and a settings file of S8a was opened outside the allowance for the main thread.

## S11a: Home

- **User problem**: Home had up to nine panels of the same weight. The free-space goal was below the fold, the scan line didn't say when or with which access the scan ran, and the most useful action moved around. Before and after: [UX_BEFORE_AFTER.md](UX_BEFORE_AFTER.md).
- **Requirements**: UI-8 (new), SCAN-1, SCAN-2, SCAN-7, SCAN-8, SCAN-9, ONB-3, E-PERM-1 (amended in this pull request); [S11-UX](S11-UX.md), part S11a.
- **Code**: `app/NextStep.kt` (the order of the recommendations, a pure function), `app/NextStepCard.kt`, `app/HomeSummary.kt`, `app/HomeScreen.kt`, `HomeViewModel` (`starting`, `scanStopped`, the time of the finished scan), `core/designsystem` `KcListCard`. `DownloadsReview` also counts what came back after "Remind me later". The strip's legend moved to the free-space screen.
- **What decides the next step** (the first that applies): a backup that stopped by itself → access → first scan → a scan that was stopped → new downloads (50 MB or more, or nothing else to do) → "Clean now" → back up → choose → quiet. With the goal reached nothing is pushed; what waits stays in the rows. During a repeated scan the step doesn't change.
- **No new authority**: a step only opens a screen, starts a scan, or opens the confirmation that existed before. Nothing is selected.
- **Defects found while building it**: cancelling a scan left Home as if nothing had happened (now "The scan was stopped. Files may be missing", and what is shown is called older); on a narrow screen with the largest text the Trash chip showed "258M" for 258 MB (now the word alone; TalkBack still says the size).
- **Database**: no change. **Permissions**: no change.
- **Tests**: `MaintenanceS11aTest` (the order, as a table, in every state), `MaintenanceS11aScreensTest` (what each state says, one tap to Downloads, no jump during a scan, touch targets, 320 dp at 200%), `MaintenanceS11aScreenshotTest` (11 states). Tests that looked for moved parts now look where they are; no assertion was dropped.
- **Limits**: the thresholds (50 MB) are reasoned, not tuned. No usability session was run; the five tasks of S11-UX stay unverified.
- **Needs a phone**: TalkBack's order on a real reader, one-handed reach, the look of the progress line on OxygenOS.
- **Rollback**: revert; nothing stored.

## S11b: Downloads

- **User problem**: Downloads was an overview of up to five groups, and each group a grid without names. Finding one file meant opening groups one after the other; older files below 50 MB were nowhere; a decision of an earlier day couldn't be seen or taken back.
- **Requirements**: SCAN-8 (amended in this pull request), SAFETY-10, REV-5, CLS-7, E-DL-7…9 (new); U1–U6, P11, P12; [S11-UX](S11-UX.md), part S11b.
- **Code**: `engine/classify/DownloadsReview` (one list with the standing of each file; the five groups and their texts are gone), `app/DownloadsFilter.kt` (view, type, size, search, order and the short name; pure), `app/DownloadsScreen.kt`. From `ReviewScreens.kt` the selection bar, the confirmation and the one-by-one review are shared, not copied. File types come from `FileType`, which "Your groups" already used.
- **The same safe path**: the list hands the scan's own items and the paths confirmed on the screen to `ActionExecutor`, as every review group does. No new way to delete, and no way to open or install a file.
- **Selection**: always a part of what is on the screen. What a filter hides leaves it, with a note; widening never adds; a file that changed or left the list isn't selected; leaving the list or losing access empties it.
- **Partial access**: without All files access the screen says that only photos, videos and audio are shown, and leads to Android's own Downloads. It never says "all files" then.
- **Database**: no change; a decision is the same row as in S5. **Permissions**: no change.
- **Tests**: `DownloadsReviewTest` (the standing of every kind of file), `DownloadsFilterTest` (views, filters, search, order, short names), `MaintenanceS5Test` (on Home's real ViewModel, both flavors), `MaintenanceS5ScreensTest` (selection, filters, confirmation, decisions, return, back), `MaintenanceS5ScreenshotTest` (eight states). Assertions about the five groups became assertions about the list.
- **Performance**: the list is worked out once after a scan, a decision or a return, not while drawing; filtering and sorting run only when the filter or the list changes. No provider is asked while scrolling, except for the pictures, as before.
- **Limits**: after Android ends the process the app starts on Home; the place in the list isn't kept then, on purpose, because nothing may be selected from an old result. In the Play flavor documents, installers and archives can't be listed (S13 looks at what the user can choose by hand).
- **Needs a phone**: M-3 and M-4 again with this list, TalkBack on the boxes and the sideways chips, thumbnails of real videos.
- **Rollback**: revert; nothing stored changed.

## S10c: exact copies anywhere

- **User problem**: the same film, document or photo takes space two and three times, under other names and in other folders. KeepClear found copies only between a messenger's "Sent" folder and the rest of the phone.
- **Requirements**: REV-15 (new), SAFETY-8 (amended: another name of one file is no second copy), SAFETY-2, SAFETY-6, SAFETY-10, CLS-7, E-CP-1…10 (new); P01, P02, P05, P09, P15.
- **Code**: `engine/enrich/ExactCopies.kt` (which files are worth comparing, size → a sample that can only rule out → whole SHA-256, groups, what may be chosen), `app/Copies.kt` (when it reads and when it ends), `app/CopiesScreen.kt`. `ActionExecutor` refuses a witness that is the target's own file. The confirmation, the selection bar and the picture of a file are the ones Downloads and the review already use.
- **The same safe path**: the screen hands the chosen items, the paths confirmed and what each copy relies on to `HomeViewModel.clean`. `CleanPlanner`, `SafetyGuard` and `ActionExecutor` are unchanged otherwise: a plan with every copy of a group is refused, and both files are read again before one moves.
- **What stays, and why it says so**: memories (camera photos and everything under `Pictures/`), favourites, and files without a rule or with an unknown favourite flag. KeepClear recommends no copy: which folder is the right one is the user's to know.
- **Left out on purpose**: files under 100 KB (many, and little to gain), other apps' own folders, bins, kept and protected files, memory cards and backup folders (a copy on a card that can be pulled out is no safe witness, review H2), and a button that selects all extra copies at once.
- **Ideas from other projects**: Czkawka compares sizes, then a part, then the whole file (`czkawka_core/src/tools/duplicate/mod.rs` at `a228f11`). Only the order of steps was taken; no code was copied or added as a dependency. Here a part of a file never confirms a copy.
- **Measured, then decided**: with and without a sample on five sets of files ([performance](PERFORMANCE_REPORT.md)). The sample stays at 4 KB at each end; 64 KB was slower in most sets.
- **Found on the way**: a hard link to a file passed as its own second copy at the choke point. Deleting one name of such a file keeps the content, so nothing was lost, but no space came back either and the next deletion would have had no copy behind it. Now it is refused, with a test.
- **Found in review** (#104): a scan that ended while the confirmation was open, and no longer found the copy that stays, left the chosen file without anything to check against, so the last copy could go to the trash. The older confirmations of a messenger's "Sent" copies and of unpacked archives had the same gap since M7. Now nothing that was offered because of another file goes without naming it (`CleanPlanner.withoutProof`), the sheet follows the latest scan, and leaving the screen ends the comparison, as REV-15 says (E-CP-7, E-CP-10).
- **Database**: no change; checksums are remembered only while the app is open. **Permissions**: no change.
- **Tests**: `ExactCopySearchTest` (with a property test over random sets, the trash, and Android's library), `ActionExecutorTest` (hard link), `MaintenanceS10cTest` (the controller, and the whole app to the trash), `MaintenanceS10cScreensTest`, `MaintenanceS10cScreenshotTest` (six states), `H3HelpTest`.
- **Limits**: it reads whole files, so a phone with many equally large videos needs minutes; the screen says how much there is before it starts. After Android ends the app it starts over. In Play only photos, videos and audio are seen.
- **Needs a phone**: the time and the battery of a real comparison; Android's own dialog in Play; TalkBack on the boxes.
- **Rollback**: revert; nothing stored changed.

## S11c: the other journeys

- **User problem**: after Home, Downloads and the exact copies, the rest of the app still had a dead end (a permission refused for good), choices told apart by colour alone, a list of settings without order, raw paths, and rows squeezed by repeated buttons. All findings, and what was left as it is: [UX_AUDIT.md](UX_AUDIT.md); pictures: [UX_BEFORE_AFTER.md](UX_BEFORE_AFTER.md).
- **Requirements**: UI-9 and ONB-11 (new), E-PERM-7 and E-PERM-8 (new), UI-7, A11Y-1, REV-12, SCAN-9; [S11-UX](S11-UX.md), part S11c; P09, P11.
- **Code**: `core/designsystem` `KcChoiceChip`, `KcSwitchCard`, `NoteChip`, `BalancedLines` (one short line first) and two icons drawn for KeepClear; `app/RefusedAccess.kt`, `SystemScreens` (All files access with two fallbacks), `SettingsScreen`, `AppsScreen`, `ReviewScreens`, `SpaceScreen`.
- **No new screen and no new authority**: two sheets that explain and open Android's settings on a tap. What is deleted, moved or kept doesn't change; the confirmation shows the same files with their place in words.
- **Database**: no change. **Permissions**: no change; nothing more is asked for, and a first refusal is respected without a word.
- **Tests**: `MaintenanceS11cScreensTest` (the intro's buttons, whole-row switches, every setting still there under a heading, one row per app, places in words, missing days, refused access), `BalancedLinesTest`, `MaintenanceS11cScreenshotTest` (one file, refused access, six screens at 320 dp and 200%). Two tests that tapped "Open app info" in the row now tap it in the app's sheet; what they check is unchanged.
- **Performance**: no work added; the app list draws fewer things per row.
- **Limits**: reviewed by the builder, not by users. Zoom, the favourite mark and the move to the next group are in S10b, on the gallery's branch.
- **Needs a phone**: M-11 again, and M-12 (Android's answers after the second refusal).
- **Rollback**: revert; nothing stored changed.

## S12: suggestions and changes by kind

- **User problem**: "What could help" was there only with a goal that wasn't reached, and was a list of names and sizes: not why, not how sure, not which files. What grew since last time was nowhere.
- **Requirements**: SCAN-11 and SCAN-12 (new), SCAN-9 (amended), E-SP-5, E-SP-6, E-SP-8…13 (new), SAFETY-8, SAFETY-10, U4, U7; backlog S12a and S12b; P03, P09, P11, P15.
- **Code**: `engine/classify/Suggestions.kt` (which suggestions, in which order, what each may count; a pure function), `engine/classify/KindHistory.kt` (one line of numbers a day, the comparison and its format), `app/SuggestionsUi.kt`, `KindStore` in `app/Space.kt`. `SpaceGoal.options` and its section are gone; what they checked is in `SuggestionsTest`.
- **The order** follows Home's next step: what the user asked to be reminded of, downloads that wait, "Clean now", the trash (only while a goal is missing space), other downloads, the largest review groups, likely repeated downloads, what can be backed up. With a goal the groups stop when the gap is covered; without one, after three.
- **Counting**: every file in one suggestion only, by its identity; one of each set of identical files never; nothing on a memory card; nothing that was kept or put off. A property test over 300 random phones checks that the list never adds up to more than there is. What needs something else first (a comparison, a checked backup) has no amount.
- **Growth** is a reason in the backup suggestion, never a suggestion or an amount of its own. Two days are compared only with the same access on both and now. The access is kept as a short checksum, because granted folders have names.
- **What is not there on purpose**: no score, no "unused" files, no suggestion to remove an app (S8c has its own list with Android's dates), no notification. The weekly summary and "Remind me later" (S5, S7) stay as they were; the estimate of S6 is still shown only when the last three days would have confirmed it.
- **No new authority**: a suggestion opens a screen that existed. Nothing is selected, and the trash, the executor and the confirmations didn't change.
- **Database**: no change. One more small text file in private storage (`space/kinds-v1.txt`), cleared by "Clear the measurements" and by uninstalling. **Permissions**: no change.
- **Tests**: `SuggestionsTest`, `KindHistoryTest`, `MaintenanceS12Test` (Home's real ViewModel in both flavors: decisions, growth over a restart, access taken back, selected photos, clearing, a stopped scan), `MaintenanceS12ScreensTest` (every suggestion's explanation and where it leads), `MaintenanceS12ScreenshotTest`.
- **Performance**: with 100,000 files the suggestions took about 340 ms at first, too long for a screen. The check whether a file is on the phone no longer cleans up paths that need none, which more than halved it, and above 2,000 files it is worked out off the main thread ([numbers](PERFORMANCE_REPORT.md)).
- **Limits**: 50 MB and three groups are reasoned, not tuned. Growth needs two complete scans a week apart, so a new user sees only the reason for a while. Whether people find the reasons helpful is not known: no session with users was run.
- **Needs a phone**: M-13 (growth over a real week) and TalkBack on the sheet.
- **Rollback**: revert; the extra file is ignored by older versions.

## S13b: restore into a folder the user picks

- **User problem**: the Play build could back up and free photos but not put them back. It said what it needs, and the way ended there. A drive that is locked against writing couldn't be restored from in any build, because opening it wrote a marker file first.
- **Requirements**: MOVE-27 (new), E-RF-1…11 (new), MOVE-17, SAFETY-6, SAFETY-9, SEC-3; backlog S13b; P06, P07, P09, P15.
- **Why a folder**: [Android's picker](https://developer.android.com/training/data-storage/shared/documents-files#grant-access-directory) is the only way to write many files without a permission that lasts, and one question covers all of them. Adding photos to the library instead would leave out documents. Android refuses the top of the storage, `Download` and `Android` there; the picker opens at `Pictures`.
- **Code**: `Restorer` holds what every restore shares (room, order, trial mode, stopping), taken out of `RestoreEngine` without a change in what it does; `FolderRestore` writes into a picked folder; `app/RestoreFolder.kt` checks, holds and gives back the access. `SafTargets.open(reading = true)` opens a backup without writing to it.
- **The same proof as before**: each file is written under a temporary name, read back from the phone, compared by SHA-256 with the list and with the copy, and only then gets its name.
- **Two things in the folder access itself** (`SafGateway`), found by reading [Android's own provider](https://github.com/aosp-mirror/platform_frameworks_base/blob/master/core/java/com/android/internal/content/FileSystemProvider.java): it answers a question about a missing file with an error, and it renames to a free name of its own when the name was taken meanwhile. The first is understood as "not there" now; after the second KeepClear takes its file back and uses the next number. In Android's own storage one file is asked for by name instead of listing the whole folder each time.
- **No new authority**: no permission, no way to delete. The only thing a restore ever removes is a file with its own temporary name, in its own folder.
- **Help was wrong in two places** and is corrected: on a new phone files don't go back to their old folders, and files left in the trash are not lost when KeepClear is removed (`TrashManagerTest`, "signed with another key").
- **Guide**: [Getting files back](../RECOVERY.md), by build, and by hand where KeepClear can't.
- **Tests**: `FolderRestoreTest`, `RestoreEngineTest` (unchanged), `MaintenanceS13bTest` (the whole way with a stand-in for Android's provider, both flavors), `MaintenanceS13bScreensTest`, `MaintenanceS13bScreenshotTest`.
- **Limits**: only the phone's own storage is accepted. Restored files get the day of the restore as their date. Opening SMB or Nextcloud to restore still wrote the marker file there until S13c. Android ends the access when the restore screen closes, so a second restore asks again, on purpose.
- **Needs a phone**: M-14. The provider of a real phone, its speed with hundreds of files and OxygenOS's picker are not known.
- **Rollback**: revert; no stored format changed.

## S13a: files the user picks

- **User problem**: the Play build can't see documents, installers and archives, which is most of what fills Downloads. It said so and sent people to Android's Downloads.
- **Requirements**: REV-16 (new), E-CF-1…9 (new), SAFETY-1, PRIV-1; backlog S13a; P01, P02, P04, P09, P14, P15 (nothing here changes a file, so test mode and the real one are the same).
- **What it does**: Android's file picker, several files at once, no permission. Sizes and total, largest first; on request, which have the same content, by SHA-256 of all of it. Only files on the phone with the size of another one are read.
- **What it doesn't, and why**: no deletion. A file's own address lets an app delete it for good (`DocumentsContract.deleteDocument`) and not move it to a trash, and rule 2 allows no such deletion. Whether to offer it behind "Delete for good" is the owner's decision. Nothing is opened or installed.
- **One file, two addresses**: Android's picker shows a file under Downloads, Images and its folder, each with its own address. KeepClear says so instead of calling it a copy, unless it knows both places.
- **Session access**: no address is kept and no lasting access is asked for. Coming back to KeepClear looks at every file again; what is gone leaves the screen.
- **Code**: `ChosenFiles.kt` (`ChosenFilesController`, pure but for `AndroidChosenSource`), `ChosenFilesScreen.kt`. `ChosenSource` can only look and read.
- **Found by the tests while building it**: one file without a known size emptied the whole list; a stop in the very first moment of a comparison was lost. Both are fixed and tested.
- **Tests**: `MaintenanceS13aTest`, `MaintenanceS13aScreensTest`, `MaintenanceS13aScreenshotTest`, both flavors.
- **Limits**: a provider that never answers keeps "Looking at the files…" on the screen until the user leaves. Not in totals, suggestions or groups, on purpose.
- **Needs a phone**: M-15. OxygenOS's picker, and what its providers say about size and date, are not known.
- **Rollback**: revert; nothing is stored.

## S13c: the computer at home, and Google Photos

- **User problem**: a backup over the home network stopped again right after a Wi-Fi drop, with "an unexpected error" and advice about a USB drive. Setting the computer up asked for seven things, three of which hardly anybody needs. What Google Photos means for a backup was one sentence.
- **Requirements**: MOVE-3, MOVE-16 (both extended), E-NET-1…9 (new), SEC-3, D3; backlog S13c; P06, P07.
- **Two faults in the network drive** (`SmbBackupTarget`), both found by new drills against a real Samba server and both on `main` since M15:
  1. **After a drop, "Continue" paused again.** The computer still held the unfinished file open for the connection that was gone, so deleting or creating it ended in a sharing violation until the computer noticed, which takes minutes. KeepClear opens its files so that they can be renamed and removed meanwhile, and takes such a file out of the way first.
  2. **An old list of a folder.** The library ([smbj 0.15.0](../research/06-backup-targets-and-verification.md)) remembers folders when the server grants it, which Samba does from 4.22 on. Right after a deletion the deleted file was still listed. This memory is off now, and the same test takes 11 seconds instead of 37.
- **Issue [#36](https://github.com/tomerar/keepCleanr/issues/36)**: the second fault shows exactly what #36 describes, on Samba 4.22. CI runs Samba 4.19.5, which grants no such memory, and 20,000 turns with 8 clients at once showed nothing there. So the cause of that one CI failure is **not proven**; the issue stays open with its diagnostics.
- **What a pause says** (`pauseNextStep`, `pauseText`): the place by name, and what to do: it can't be reached, it is full and by how much, or it no longer lets KeepClear in. The last one is new as a reason of its own: waiting for a computer whose password changed wouldn't help. `TargetProblem.of` picks the words for restoring and freeing too.
- **Setting up**: four fields, "More settings" for the rest, and the whole address as the computer shows it. What is split off passes the same rules as what is typed.
- **Restoring reads only**: `SmbTargets.open` and `WebDavTargets.open` have the mode that S13b gave to drives. Nothing is made there, and a damaged marker no longer stands between people and their photos.
- **Google Photos**: a Help topic next to the photos. Its facts are from Google's own pages, read on 2027-01-02: [free up space](https://support.google.com/photos/answer/6128843), [delete](https://support.google.com/photos/answer/6128858), [backup status](https://support.google.com/photos/answer/6193313), [quality](https://support.google.com/photos/answer/6220791). A test keeps the app from using Google Photos for anything but opening it.
- **Tests**: `SmbDrillTest` (a backup cut four times and continued, a restore cut and repeated, over a wire that only the phone's side loses), `SmbBackupTargetTest`, `SmbSecurityTest`, `SmbTargetsTest`, `SmbFieldsTest`, `WebDavTargetsTest`, `MaintenanceS13cTest`, `MaintenanceS13cResumeTest`, `MaintenanceS13cScreenshotTest`. One test changed its meaning: an `smb://` address typed as the computer's name used to be refused and is now split into the fields.
- **Limits**: a folder that another program holds open can't be removed, which is said. No search for computers on the network. The form can't tell which of the address, the folder or the name is wrong when the computer only says no.
- **Needs a phone and a computer**: M-16. Nothing was tried with Windows or a store-bought network drive.
- **Rollback**: revert; no stored format changed.
