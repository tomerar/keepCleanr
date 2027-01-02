<!-- SPDX-License-Identifier: GPL-3.0-or-later -->
# From research to working software

State of 2027-01-02. [Research](../research/storage-maintenance-plan.md) and [incremental design](../research/storage-maintenance-deltas.md) reached main via [#78](https://github.com/tomerar/keepCleanr/pull/78). **12 of 12 implementation pull requests (#80–#91) are merged into main**, each with a merge commit. S9, the hardening after them, is counted separately below. **No part was checked on a physical phone yet.**

Details of every milestone: [implementation status](IMPLEMENTATION_STATUS.md). Measurements: [performance report](PERFORMANCE_REPORT.md). What each build can do: [flavor capabilities](FLAVOR_CAPABILITIES.md). Similar photos: [gallery integration](GALLERY_INTEGRATION.md). Tests by number and the phone checklist: [verification record](../verification/maintenance-2027-01-01.md).

## How to read the states

`IMPLEMENTED`: the code exists. `TESTED`: automated tests pass. `MERGED`: it is on main with green CI. `DEVICE_VERIFIED`: someone did the phone check and wrote down the result. Each one is a claim of its own, and `MERGED` says nothing about a phone.

## Overview

| # | Need | Requirements | State | On main since | Phone checks |
|---|---|---|---|---|---|
| 1 | Know what is on the phone, also after an interruption | SCAN-3, SCAN-4, SCAN-5, SCAN-6, SAFE-2, MIG-1, MIG-2 | MERGED | #80–#83 | M-1, M-2, M-5: not run |
| 2 | Not going through Downloads by hand again and again | SCAN-8 | MERGED | #84 | M-3, M-4: not run |
| 3 | Stay above a free-space goal | SCAN-7, SCAN-9 | MERGED | #85 | M-6: not run |
| 4 | Upkeep that doesn't interrupt | SCAN-10, SET-4, SET-5 | MERGED, off by default | #86 | M-9: not run |
| 5 | A backup at home that can be brought back | MOVE-25, MOVE-26 | MERGED | #87 | M-8: not run |
| 6 | Order without moving files | REV-9, REV-10, REV-11 | MERGED | #88 | M-7: not run |
| 7 | Unused apps, without invented data | REV-6, REV-12, REV-13 | MERGED | #89 | M-10: not run |
| 8 | Photos and copies | REV-14, GAL-* | MERGED in part | #90 | G4a-1 to G4a-4: not run |
| 9 | Delivery people can trust | HELP-1, A11Y-* | MERGED | #91 | M-11: not run |
| 10 | Less time and memory, nothing lost in an upgrade (S9) | SCAN-4, SCAN-5, MIG-1 | MERGED | #86, [#94](https://github.com/tomerar/keepCleanr/pull/94), [#95](https://github.com/tomerar/keepCleanr/pull/95), [#98](https://github.com/tomerar/keepCleanr/pull/98) | M-2: not run |

S10–S14 continue from here ([backlog](PRODUCT_COMPLETION.md)); their state is in [implementation status](IMPLEMENTATION_STATUS.md#s10s14), not in this table, until they are on main.

## By need

### 1. Know what is on the phone, also after an interruption

- **From the research**: Syncthing's reconciliation. A list of changes alone never proves that a file is gone ([deltas](../research/storage-maintenance-deltas.md)).
- **Where**: `engine/scan/inventory` (`MediaReader`, `InventoryRefresher`, `ReviewLedger`), `core/database/Inventory.kt`, `app/Inventory.kt`, `HomeViewModel.scan`. Decision: [ADR 0016](../adr/0016-incremental-inventory.md).
- **Automated tests**: T01–T13. Random histories against an independent full scan, a stop at every store call, a failure at every statement of a publication, copies of the database taken in the middle of a run, and an upgrade of a used version 8 app (S9).
- **Limits**: a folder tree has no list of changes, so the FOSS build walks it in every scan. With "Selected photos" everything selected is read again.
- **Remaining**: M-2 on the owner's phone. Until then SCAN-4 (60 s) and SCAN-5 (10 s) are not proven.

### 2. Not going through Downloads by hand again and again

- **From the research**: Sift's review that can be continued later ([roadmap](../research/storage-maintenance-plan.md), [journeys U1–U7](01-product.md)).
- **Where**: `engine/classify/DownloadsReview`, `app/Downloads.kt`, `app/DownloadsScreen.kt`.
- **Automated tests**: U1–U7, T09, T12, T13; every kind of file in both flavors (`MaintenanceS9FlavorTest`).
- **Limits**: Google Play's build sees only photos, videos and audio there. The screen says so and opens Android's own Downloads (S9). A file that was trashed and restored can be listed as new again.
- **Remaining**: M-3 and M-4.

### 3. Stay above a free-space goal

- **From the research**: disk usage tools, and the rule that nothing is promised ([goal and trends](01-product.md)).
- **Where**: `engine/classify` (`SpaceHistory`, `SpaceTrend`, `SpaceGoal`), `app/Space.kt`, `app/SpaceScreen.kt`.
- **Automated tests**: T14; E-SP-1 to 7. Space in a trash on the same volume never counts as freed.
- **Limits**: measured only on days KeepClear is open. The thresholds are reasoned, not tuned on real phones.
- **Remaining**: M-6. Compare an estimate with what was later measured.

### 4. Upkeep that doesn't interrupt

- **From the research**: SD Maid SE's scheduler, without its background cleaning ([research](03-research.md)).
- **Where**: `app/Maintenance.kt`, `app/MaintenanceSettings.kt`. Decision: [ADR 0017](../adr/0017-background-look.md).
- **Automated tests**: T16; E-BG-1 to 8; who may read and publish when several requests meet (S9.1, `MaintenanceS9ConcurrencyTest`).
- **Limits**: both switches are off until battery use is known. It never deletes, moves, uploads or uninstalls anything.
- **Remaining**: M-9 on OxygenOS, after a restart and with battery saving on.

### 5. A backup at home that can be brought back

- **From the research**: LocalSend and Immich ([reuse decisions](../research/storage-maintenance-plan.md)).
- **Where**: `engine/restore` (`RestoreDrill`, `VerifiedCopy`), `app/BackupGuide.kt`.
- **Automated tests**: E-PR-1 to 7; real SMB and Nextcloud servers in CI.
- **Limits**: three files prove three files. A practice is no proof for freeing originals. In the Play build a restore into the phone's folders isn't possible inside KeepClear.
- **Remaining**: M-8; a computer that goes to sleep in the middle of a transfer.

### 6. Order without moving files

- **From the research**: organize's rules, as views only ([roadmap](../research/storage-maintenance-plan.md)).
- **Where**: `engine/classify/FileGroups.kt`, `app/FileGroupsModel.kt`, `app/FileGroupsScreens.kt`.
- **Automated tests**: E-GR-1 to 7.
- **Limits**: a renamed file counts as another file, so it can come back into a group it was taken out of.
- **Remaining**: M-7.

### 7. Unused apps, without invented data

- **From the research**: Android keeps usage records for a limited time ([Android APIs](../research/04-android-apis.md)).
- **Where**: `engine/classify/AppsReport`, `app/AppGuideSheet.kt`, `app/SystemScreens.kt`.
- **Automated tests**: E-AP-1 to 4.
- **Limits**: which of Android's screens exist differs by maker.
- **Remaining**: M-10 on a OnePlus.

### 8. Photos and copies

- **From the research**: Aves and Czkawka ([other projects](../research/03-other-oss.md)).
- **Where**: `engine/gallery`, `core/gallery-android`, `app/Gallery.kt`; the entry from "What could help".
- **Automated tests**: GAL-* and E-GC-1 to 5.
- **Limits**: with All files access no photo is compared yet. Exact copies are found anywhere since S10c, when the user asks; "Clean now" still offers only a messenger's "Sent" copies. Similar never means equal and never leads to a deletion for good.
- **Remaining**: [#77](https://github.com/tomerar/keepCleanr/pull/77) (choosing photos for the trash) in its own pull request ([#96](https://github.com/tomerar/keepCleanr/pull/96)); then the reader for photos found by walking ([design](GALLERY_INTEGRATION.md)).

### 9. Delivery people can trust

- **Where**: the help topic "Keeping space free", the verification record, the test build.
- **Automated tests**: T15, T16 and the whole suite in both flavors; screenshots in Hebrew and English at 200% text.
- **Limits**: a green CI run says nothing about speed, battery or whether it helps.
- **Remaining**: M-11 with TalkBack, by a person.

### 10. Hardening (S9)

- **From**: [S9](S9-HARDENING.md).
- **Where**: #86, [#94](https://github.com/tomerar/keepCleanr/pull/94), [#95](https://github.com/tomerar/keepCleanr/pull/95), [#98](https://github.com/tomerar/keepCleanr/pull/98).
- **Results**: two looks could read at the same time and a stale summary could stay; fixed in #86 before it was merged (S9.1). Scans cost less time and memory ([report](PERFORMANCE_REPORT.md)). A used version 8 app upgrades with everything in it. A duplicate is read completely again before it goes to the trash. A backup that is continued while the last run ends goes on (#98). Four faults around #77 are fixed on its integration branch.
- **Limits**: all numbers are from a development computer.
- **Remaining**: the phone table of the performance report.

## Merge ledger

Every merge was made with "Create a merge commit" and the tested head as a condition. After each one the head was an ancestor of main, and main's content was the tested content plus the documents of #92. The one exception is #89: two files there already held the fix that had gone into #88 (see below). Both were, byte for byte, the files tested in #88 and #91.

| Work | PR | Tested head | Merge commit on main |
|---|---|---|---|
| S0 + S1 | [#80](https://github.com/tomerar/keepCleanr/pull/80) | `d01db42` | [`98eb59d`](https://github.com/tomerar/keepCleanr/commit/98eb59de47efbcfd67d2fa9672e19f4696a5ecfc) |
| S2 | [#81](https://github.com/tomerar/keepCleanr/pull/81) | `c32bf81` | [`20ccf4a`](https://github.com/tomerar/keepCleanr/commit/20ccf4a27cd55661547b5ded7f26e0dcfd8e88c6) |
| S3 | [#82](https://github.com/tomerar/keepCleanr/pull/82) | `a40002c` | [`60c5dd7`](https://github.com/tomerar/keepCleanr/commit/60c5dd781fe6c6013824c17fd75ba0878bbc4794) |
| S4 | [#83](https://github.com/tomerar/keepCleanr/pull/83) | `4aff1fb` | [`eea635b`](https://github.com/tomerar/keepCleanr/commit/eea635b9da0c10356820542202b00a0f41014c42) |
| S5 | [#84](https://github.com/tomerar/keepCleanr/pull/84) | `aabfb5e` | [`238aee0`](https://github.com/tomerar/keepCleanr/commit/238aee03d5588800edcfc7324dab92e4abcb46bc) |
| S6 | [#85](https://github.com/tomerar/keepCleanr/pull/85) | `96a22b1` | [`1bc9cdc`](https://github.com/tomerar/keepCleanr/commit/1bc9cdce6f4fa3032d93c64b1cc2c4f4040da2ac) |
| S7 with S9.1 | [#86](https://github.com/tomerar/keepCleanr/pull/86) | `fee9dfa` | [`8a83a38`](https://github.com/tomerar/keepCleanr/commit/8a83a382017ed0bfe059818dc54c7bc8a564b3f2) |
| S8a | [#87](https://github.com/tomerar/keepCleanr/pull/87) | `c9eea32` | [`e8de0eb`](https://github.com/tomerar/keepCleanr/commit/e8de0eb14022fd73bd17335929578820f4e6fb65) |
| S8b | [#88](https://github.com/tomerar/keepCleanr/pull/88) | `671179d` | [`1ddd497`](https://github.com/tomerar/keepCleanr/commit/1ddd497e78d087feed33c2b581fa955c2f0e12fb) |
| S8c | [#89](https://github.com/tomerar/keepCleanr/pull/89) | `eec38fd` | [`bc825d2`](https://github.com/tomerar/keepCleanr/commit/bc825d257b260e5bcabd63028e7cc3b27aea82d0) |
| S8d | [#90](https://github.com/tomerar/keepCleanr/pull/90) | `19df4f7` | [`d627c44`](https://github.com/tomerar/keepCleanr/commit/d627c44bde6ff50d327a9e3a922ba99dd3a3fb50) |
| S8e | [#91](https://github.com/tomerar/keepCleanr/pull/91) | `9b79ce0` | [`0ae60d0`](https://github.com/tomerar/keepCleanr/commit/0ae60d0b8b5dc697d4f6e95ae98cc593a1fe555c) |

The heads of #86–#91 are newer than in the snapshot of #92: the fix of S9.1 went into #86, where the fault was, and from there upwards. #88 got one more commit, a fix of #90 that its own CI run turned out to need.

[#79](https://github.com/tomerar/keepCleanr/pull/79) is superseded: its only file, `ScanIndexRefreshTest.kt`, is on main byte for byte since #80 (Git object `8f4ac6b`). It wasn't merged and can be closed.

## S9, counted separately

| Part | PR | Merge commit on main |
|---|---|---|
| S9.1 Who may read and publish | inside [#86](https://github.com/tomerar/keepCleanr/pull/86) | [`8a83a38`](https://github.com/tomerar/keepCleanr/commit/8a83a382017ed0bfe059818dc54c7bc8a564b3f2) |
| CI: Android images kept between runs | [#93](https://github.com/tomerar/keepCleanr/pull/93) | [`09111d3`](https://github.com/tomerar/keepCleanr/commit/09111d3030f0ba223adefabf9dac9b837c5421ed) |
| S9.2 and S9.3: time, memory, duplicates read again, upgrade | [#94](https://github.com/tomerar/keepCleanr/pull/94) | [`7cad3dd`](https://github.com/tomerar/keepCleanr/commit/7cad3dd1f009bb30f1c430589511476c4837bf74) |
| S9.4: both builds, and the gallery plan | [#95](https://github.com/tomerar/keepCleanr/pull/95) | [`d3f9e69`](https://github.com/tomerar/keepCleanr/commit/d3f9e695111b123a91a6b03b16f1c9397b77faa5) |
| A backup continued while the last run ends | [#98](https://github.com/tomerar/keepCleanr/pull/98) | [`58b49df`](https://github.com/tomerar/keepCleanr/commit/58b49df62a86536aec90576ab1f4f3810a008e80) |
| S9.4: #77 together with main | [#96](https://github.com/tomerar/keepCleanr/pull/96) | not merged: waits for the owner |

## Dated record

    2027-01-02 | main 58b49df | 12 / 12 | CI https://github.com/tomerar/keepCleanr/actions/runs/53243802439 | test APK [`keepclear-test-347-58b49df.apk`](https://github.com/tomerar/keepCleanr/actions/runs/53243802439/artifacts/18444975511) (kept until 2027-02-01)
    M-1 through M-11 | no device available | not run | –

| Remaining gap | What it means for the user | Next pull request | It is done when |
|---|---|---|---|
| No phone result | Speed, battery and OxygenOS behaviour are unknown | none needed: the owner's Device check | M-1 to M-14 are written down with the device and its version |
| Photos in the FOSS build aren't compared | "Similar photos" doesn't show with All files access | Gallery: compare walked photos through their MediaStore row | The same groups with and without All files access; a replaced photo is never compared |
| The Play build can't restore inside KeepClear | Copies have to be brought back by hand | Restore into the photo library | Every restored file is read back and equal; no existing file is touched |
| Album copies of memories are shown, not offered | The same photo in the camera's folder and in an album takes space twice | none: a decision for the owner (S10c built the rest) | The owner says whether an album copy may go to the trash while the camera's own stays |

## Reporting contract

Replace a state only with evidence: a merge commit, a CI run, or a phone result with the device and its version. Keep source, CI, merged, phone and released apart. Only #80–#91 count in "12 / 12". #77 is independent gallery work, and S9 has its own table. Optional AI and moving files automatically are outside this delivery.
