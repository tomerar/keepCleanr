<!-- SPDX-License-Identifier: GPL-3.0-or-later -->
# Performance of scans: before and after S9.2

2027-01-02 · [S9.2](S9-HARDENING.md) · code of [#94](https://github.com/tomerar/keepCleanr/pull/94)

**Every number here is from a development computer. None is from a phone**, and none says how long a scan takes on one. The phone table at the end is empty because no phone was available.

## In short

| FOSS, Home | Files | Before | After | Change |
|---|---|---|---|---|
| First scan | 100,000 | 2.6 s | 1.7 s | −35% |
| First scan | 500,000 | 13.3 s | 8.7 s | −34% |
| Scan again, nothing changed | 100,000 | 1.7 s | 1.4 s | −20% |
| Scan again, nothing changed | 500,000 | 8.4 s | 6.8 s | −19% |
| Most memory in use, first scan | 100,000 | 87 MB | 48 MB | −45% |
| Most memory in use, first scan | 500,000 | 452 MB | 242 MB | −46% |
| Database rows changed by a first scan | 20,000 | 120,008 | 40,008 | a third |
| Content read when it looks again at archives and copies | see below | 410 MB | 6 MB | −99% |

**What didn't get better, or got worse**

- **The first look at unpacked archives takes longer**: 512 → 714 ms in the test. Every unpacked file gets a SHA-256 now, so that its content can be checked before an archive goes.
- **Scans after files were renamed or deleted** are 5 to 7% faster. That isn't more than chance explains: the scan from before S4, which S9.2 hardly touched, differs by 1 to 9% between the same runs. With media only at 100,000 files the same goes for scans after edits, renames and deletions (1 to 4%).
- **Saving a first reading takes longer, and publishing it almost nothing** (352 → 498 ms and 264 → 3 ms at 100,000 files), because the rows now go to their final place at once. Together it is less.
- **A first scan is still slower than before S4** (1.7 s and 1.3 s at 100,000 files), because it saves what it found. A scan with no changes is what S4 was for: 8.7 s before S4, 1.4 s now.

## How it was measured

- **Before**: the code of #80–#91 (`9b79ce0`, the tested head of #91). **After**: the code of #94 (`bffc034`; its later commits only add tests).
- **The same benchmark for both**: `MaintenancePhasesTest`, by hand only. It uses KeepClear's own MediaStore reader over a real SQLite provider, so every row crosses a cursor; real empty files on disk; a real database file; and real folders to walk. Only the wrapper that watches the store differs, because #94 added two calls to it.
- **The files are made up** and depend only on their number, so there is no seed to keep: file *i* always has the same name, folder, date and MediaStore row. Half of all files are in one folder, the camera's. One file in fifty is a document in Downloads, and the rest are in albums of 200.
- **Access**: "FOSS" walks all folders and reads MediaStore, as with All files access. "Media only" reads MediaStore, as the Google Play build does.
- **Order**: a run of the old code and a run of the new one took turns, each in a process of its own. Nothing else that is heavy ran next to them, only small Git and text commands. Twelve runs were added at the end, old and new in turn, where a figure had fewer than five. At 100,000 files most runs come from four processes with five rounds each, so they are not fully independent of each other. The first round of every process is among the samples, so a cold start of the program counts. The disk's own cache wasn't emptied between runs; that needs rights this computer doesn't give, so there is no number for a cold disk.
- **The changes**: 100 files marked as favourites; then one file in a hundred edited, renamed or deleted, others every time, both on disk and in MediaStore.
- **Correct as well as fast**: after all changes the benchmark compares what KeepClear shows with an independent reading of everything. Every run of both versions passed.
- **Memory** is what is really in use after a collection, looked at again and again during a scan, minus what was in use before it. "Home" also keeps every file for the screen. The daily look doesn't.
- **Computer**: 4 processor cores, 15 GB, Linux, Java 21, 3 GB for the test. Medians; p95 is the nearest rank and is given only with 20 runs or more.
- Every single sample: [`data/s9-samples.csv`](data/s9-samples.csv).

To repeat it:

    KEEPCLEAR_PHASES=100000 KEEPCLEAR_PHASES_PART=whole KEEPCLEAR_PHASES_ROUNDS=5 \
      ./gradlew :app:testFossDebugUnitTest --rerun --no-configuration-cache --tests '*MaintenancePhasesTest*' -i

Without `--no-configuration-cache` Gradle hands the test the values of an earlier run. An earlier attempt at these tables ran into that and was thrown away.

## Development computer: whole scans

### FOSS, 100,000 files

| Step | Before, ms | After, ms | p95 ms, before / after | Change | CPU ms, before / after | MB allocated, before / after | Runs |
|---|---|---|---|---|---|---|---|
| Reading only, nothing saved | 884 | 746 | 1,191 / 1,027 | −16% | 1,455 / 1,155 | 292 / 183 | 26 / 26 |
| First refresh | 2,621 | 1,692 | 3,177 / 2,154 | −35% | 3,280 / 2,285 | 562 / 234 | 26 / 26 |
| Unchanged refresh | 1,735 | 1,394 | 2,177 / 1,683 | −20% | 2,355 / 1,860 | 554 / 226 | 26 / 26 |
| 100 files changed | 1,936 | 1,541 | 2,230 / 1,959 | −20% | 2,460 / 1,770 | 556 / 227 | 26 / 26 |
| 1% edited | 2,044 | 1,786 | 2,372 / 2,008 | −13% | 2,580 / 2,110 | 559 / 230 | 26 / 26 |
| 1% renamed | 2,039 | 1,894 | 2,425 / 2,276 | −7% | 2,665 / 2,310 | 560 / 245 | 26 / 26 |
| 1% deleted | 1,940 | 1,825 | 2,291 / 2,174 | −6% | 2,500 / 2,110 | 550 / 240 | 26 / 26 |

### Media only, 100,000 files

| Step | Before, ms | After, ms | p95 ms, before / after | Change | CPU ms, before / after | MB allocated, before / after | Runs |
|---|---|---|---|---|---|---|---|
| Reading only, nothing saved | 222 | 196 | 304 / 265 | −11% | 380 / 320 | 112 / 61 | 20 / 20 |
| First refresh | 722 | 572 | 914 / 754 | −21% | 1,070 / 745 | 142 / 88 | 20 / 20 |
| Unchanged refresh | 282 | 252 | 401 / 335 | −11% | 390 / 320 | 118 / 67 | 20 / 20 |
| 100 files changed | 301 | 274 | 420 / 333 | −9% | 350 / 340 | 118 / 68 | 20 / 20 |
| 1% edited | 330 | 321 | 435 / 361 | −3% | 425 / 455 | 119 / 68 | 20 / 20 |
| 1% renamed | 326 | 322 | 413 / 360 | −1% | 390 / 430 | 119 / 68 | 20 / 20 |
| 1% deleted | 322 | 308 | 368 / 331 | −4% | 435 / 415 | 118 / 68 | 20 / 20 |

### FOSS, 250,000 and 500,000 files

| Files | Step | Before, ms | After, ms | Change | CPU ms, before / after | MB allocated, before / after | Runs |
|---|---|---|---|---|---|---|---|
| 250,000 | Reading only, nothing saved | 2,163 | 1,794 | −17% | 3,385 / 2,665 | 742 / 454 | 6 / 6 |
| 250,000 | First refresh | 6,229 | 4,167 | −33% | 8,115 / 5,020 | 1,426 / 584 | 6 / 6 |
| 250,000 | Unchanged refresh | 4,140 | 3,330 | −20% | 5,950 / 4,315 | 1,399 / 564 | 6 / 6 |
| 250,000 | 100 files changed | 4,508 | 3,684 | −18% | 6,280 / 4,755 | 1,402 / 566 | 6 / 6 |
| 250,000 | 1% edited | 4,682 | 4,153 | −11% | 6,225 / 5,175 | 1,407 / 575 | 6 / 6 |
| 250,000 | 1% renamed | 4,860 | 4,554 | −6% | 6,535 / 5,410 | 1,413 / 612 | 6 / 6 |
| 250,000 | 1% deleted | 4,566 | 4,282 | −6% | 6,080 / 5,200 | 1,392 / 600 | 6 / 6 |
| 500,000 | Reading only, nothing saved | 4,674 | 3,734 | −20% | 7,615 / 5,350 | 1,472 / 914 | 6 / 6 |
| 500,000 | First refresh | 13,291 | 8,714 | −34% | 17,900 / 10,510 | 2,842 / 1,174 | 6 / 6 |
| 500,000 | Unchanged refresh | 8,382 | 6,804 | −19% | 11,880 / 8,855 | 2,792 / 1,129 | 6 / 6 |
| 500,000 | 100 files changed | 8,792 | 7,633 | −13% | 12,755 / 9,445 | 2,794 / 1,130 | 6 / 6 |
| 500,000 | 1% edited | 9,401 | 8,336 | −11% | 12,650 / 10,140 | 2,814 / 1,149 | 6 / 6 |
| 500,000 | 1% renamed | 9,842 | 9,290 | −6% | 13,515 / 11,150 | 2,820 / 1,226 | 6 / 6 |
| 500,000 | 1% deleted | 9,112 | 8,670 | −5% | 12,555 / 10,500 | 2,778 / 1,202 | 6 / 6 |

### Media only, 500,000 files

| Files | Step | Before, ms | After, ms | Change | CPU ms, before / after | MB allocated, before / after | Runs |
|---|---|---|---|---|---|---|---|
| 500,000 | Reading only, nothing saved | 1,186 | 960 | −19% | 2,220 / 1,270 | 582 / 308 | 6 / 6 |
| 500,000 | First refresh | 3,572 | 2,785 | −22% | 4,770 / 3,370 | 733 / 444 | 6 / 6 |
| 500,000 | Unchanged refresh | 1,600 | 1,269 | −21% | 2,510 / 1,565 | 607 / 346 | 6 / 6 |
| 500,000 | 100 files changed | 1,724 | 1,389 | −19% | 2,575 / 1,570 | 607 / 346 | 6 / 6 |
| 500,000 | 1% edited | 2,022 | 1,820 | −10% | 2,925 / 2,195 | 611 / 350 | 6 / 6 |
| 500,000 | 1% renamed | 2,072 | 1,830 | −12% | 2,950 / 2,185 | 611 / 350 | 6 / 6 |
| 500,000 | 1% deleted | 1,749 | 1,519 | −13% | 2,610 / 1,975 | 605 / 346 | 6 / 6 |

"Stop" ends a scan within 8 ms in every run, at every size.

### For comparison: scans before S4

The scan KeepClear had before the inventory, in the same runs. It is the same code in both columns, so the difference between them shows how far two runs differ by chance, apart from what S9.2 changed in the shared walk and path code.

| Files | Step | Before, ms | After, ms | Change | CPU ms, before / after | MB allocated, before / after | Runs |
|---|---|---|---|---|---|---|---|
| 100,000 | First scan before S4 | 1,376 | 1,330 | −3% | 1,730 / 1,580 | 274 / 228 | 6 / 6 |
| 100,000 | Unchanged scan before S4 | 8,770 | 8,670 | −1% | 10,170 / 9,750 | 3,078 / 3,025 | 6 / 6 |
| 250,000 | First scan before S4 | 4,374 | 3,988 | −9% | 5,935 / 4,785 | 697 / 562 | 6 / 6 |
| 250,000 | Unchanged scan before S4 | 22,390 | 21,410 | −4% | 26,380 / 24,515 | 7,720 / 7,558 | 6 / 6 |
| 500,000 | First scan before S4 | 10,188 | 9,513 | −7% | 12,965 / 11,280 | 1,384 / 1,128 | 6 / 6 |
| 500,000 | Unchanged scan before S4 | 44,448 | 42,925 | −3% | 53,175 / 51,075 | 15,434 / 15,118 | 6 / 6 |

## Where the time goes

FOSS, one part at a time. The parts are measured alone and aren't meant to add up to a scan, because a scan does some of them side by side.

### 100,000 files

| Part | Before, ms | After, ms | MB allocated, before / after | Runs |
|---|---|---|---|---|
| MediaStore: every row, in pages | 186 | 187 | 31 / 31 | 6 / 6 |
| MediaStore: every row in one query (before S4) | 221 | 216 | 30 / 30 | 6 / 6 |
| MediaStore: which rows exist (ids and generations) | 38 | 36 | 4 / 4 | 6 / 6 |
| MediaStore: what changed, nothing did | 12 | 12 | 0 / 0 | 6 / 6 |
| Folders: walk all of them | 467 | 392 | 163 / 116 | 6 / 6 |
| Database: read the published media rows | 192 | 208 | 43 / 44 | 6 / 6 |
| Database: read the published walked rows by path | 554 | 584 | 256 / 51 | 6 / 6 |
| Database: read the review ledger | 1 | 1 | 0 / 0 | 6 / 6 |
| Database: stage a first media reading | 352 | 498 | 30 / 27 | 6 / 6 |
| Database: publish it | 264 | 3 | 0 / 0 | 6 / 6 |
| Rules: classify every file | 484 | 378 | 726 / 756 | 6 / 6 |

### 500,000 files

| Part | Before, ms | After, ms | MB allocated, before / after | Runs |
|---|---|---|---|---|
| MediaStore: every row, in pages | 796 | 772 | 158 / 158 | 6 / 6 |
| MediaStore: every row in one query (before S4) | 3,102 | 3,115 | 152 / 152 | 6 / 6 |
| MediaStore: which rows exist (ids and generations) | 158 | 152 | 23 / 23 | 6 / 6 |
| MediaStore: what changed, nothing did | 52 | 52 | 0 / 0 | 6 / 6 |
| Folders: walk all of them | 2,835 | 2,348 | 824 / 574 | 6 / 6 |
| Database: read the published media rows | 939 | 997 | 216 / 220 | 6 / 6 |
| Database: read the published walked rows by path | 2,241 | 2,504 | 1,280 / 257 | 6 / 6 |
| Database: read the review ledger | 0 | 0 | 0 / 0 | 6 / 6 |
| Database: stage a first media reading | 1,498 | 2,208 | 152 / 136 | 6 / 6 |
| Database: publish it | 1,372 | 2 | 0 / 0 | 6 / 6 |
| Rules: classify every file | 2,070 | 1,925 | 3,852 / 3,750 | 6 / 6 |

## Memory

The most that was in use at once during a scan.

| Files | Access | Who and when | Before, MB | After, MB | Change |
|---|---|---|---|---|---|
| 100,000 | FOSS | Home (keeps the items), scan before S4 | 69 | 47 | −32% |
| 100,000 | FOSS | Home (keeps the items), first refresh | 87 | 48 | −45% |
| 100,000 | FOSS | Home (keeps the items), unchanged refresh | 68 | 50 | −26% |
| 100,000 | FOSS | Daily look, scan before S4 | 58 | 35 | −40% |
| 100,000 | FOSS | Daily look, first refresh | 75 | 35 | −53% |
| 100,000 | FOSS | Daily look, unchanged refresh | 56 | 37 | −34% |
| 250,000 | FOSS | Home (keeps the items), scan before S4 | 181 | 119 | −34% |
| 250,000 | FOSS | Home (keeps the items), first refresh | 228 | 121 | −47% |
| 250,000 | FOSS | Home (keeps the items), unchanged refresh | 180 | 124 | −31% |
| 250,000 | FOSS | Daily look, scan before S4 | 151 | 88 | −42% |
| 250,000 | FOSS | Daily look, first refresh | 197 | 89 | −55% |
| 250,000 | FOSS | Daily look, unchanged refresh | 149 | 91 | −39% |
| 500,000 | FOSS | Home (keeps the items), scan before S4 | 359 | 240 | −33% |
| 500,000 | FOSS | Home (keeps the items), first refresh | 452 | 242 | −46% |
| 500,000 | FOSS | Home (keeps the items), unchanged refresh | 356 | 245 | −31% |
| 500,000 | FOSS | Daily look, scan before S4 | 299 | 174 | −42% |
| 500,000 | FOSS | Daily look, first refresh | 390 | 176 | −55% |
| 500,000 | FOSS | Daily look, unchanged refresh | 294 | 179 | −39% |
| 500,000 | Media only | Home (keeps the items), scan before S4 | 225 | 151 | −33% |
| 500,000 | Media only | Home (keeps the items), first refresh | 293 | 153 | −48% |
| 500,000 | Media only | Home (keeps the items), unchanged refresh | 327 | 154 | −53% |
| 500,000 | Media only | Daily look, scan before S4 | 171 | 97 | −43% |
| 500,000 | Media only | Daily look, first refresh | 242 | 99 | −59% |
| 500,000 | Media only | Daily look, unchanged refresh | 273 | 100 | −63% |

Database file after all of it: 100,000 files: 46 → 46 MB; 250,000 files: 113 → 114 MB; 500,000 files: 228 → 229 MB.

## What a scan reads and writes

20,000 files. These numbers don't depend on the computer. One value: the same before and after.

| Access | Step | Rows read | Ids read | Folders listed | Entries seen | Files opened | Inventory rows written | Database changes | Database and its log, MB |
|---|---|---|---|---|---|---|---|---|---|
| FOSS | First refresh | 20,000 | 0 | 55 | 20,054 | 0 | 40,000 | 120,008 → 40,008 | 23 → 9 |
| FOSS | Unchanged refresh | 0 | 20,000 | 55 | 20,054 | 0 | 0 | 5 | 9 |
| FOSS | 100 files changed | 100 | 20,000 | 55 | 20,054 | 0 | 200 | 605 | 10 |
| FOSS | 1% edited | 200 | 20,000 | 55 | 20,054 | 0 | 400 | 1,205 | 10 |
| FOSS | 1% renamed | 200 | 20,000 | 55 | 20,054 | 0 | 600 | 1,805 | 12 |
| FOSS | 1% deleted | 0 | 19,800 | 55 | 19,854 | 0 | 400 | 1,205 | 12 |
| Media only | First refresh | 20,000 | 0 | 0 | 0 | 0 | 20,000 | 60,006 → 20,006 | 12 → 5 |
| Media only | Unchanged refresh | 0 | 20,000 | 0 | 0 | 0 | 0 | 4 | 5 |
| Media only | 100 files changed | 100 | 20,000 | 0 | 0 | 0 | 100 | 304 | 5 |
| Media only | 1% edited | 200 | 20,000 | 0 | 0 | 0 | 200 | 604 | 5 |
| Media only | 1% renamed | 200 | 20,000 | 0 | 0 | 0 | 200 | 604 | 6 |
| Media only | 1% deleted | 0 | 19,800 | 0 | 0 | 0 | 200 | 604 | 6 |

A scan still asks which files exist and walks every folder each time. That is how a file that is gone is noticed, and S9 doesn't touch it. "Files opened" is 0: the scan itself reads no content. Looking for copies and unpacked archives comes after it, and is below.

## Archives and copies

200 archives with their unpacked folder beside them (20 files of 100 kB each, all of the same size), 200 archives without one, and 200 photos sent in a messenger with their originals.

| Look | Version | Times an archive was opened | Times an unpacked file was opened | Times a photo was opened | Content read | ms | Runs |
|---|---|---|---|---|---|---|---|
| The first time | before | 800 | 4,000 | 800 | 450 MB | 512 | 5 |
| The first time | after | 400 | 4,000 | 800 | 446 MB | 714 | 5 |
| Again | before | 800 | 4,000 | 400 | 410 MB | 165 | 14 |
| Again | after | 400 | 0 | 400 | 6 MB | 70 | 14 |

- The first look costs more than before: every unpacked file now also gets a SHA-256, which the executor needs to check its content before the archive goes.
- "Again" still opens each archive that has a folder, for its list of names, and looks at the beginning and the end of every photo that may be a copy. A first version of #94 skipped that and was wrong: see [implementation status](IMPLEMENTATION_STATUS.md).
- What is remembered is in memory only. After Android ends the app, the first look is a first look again.

## Exact copies anywhere (S10c)

"Find exact copies" reads files of the same size. Does reading a small part of each first save work? Measured on real files of a development computer's disk, 21 runs each, in turns; every variant had to find the same groups. Raw numbers: [s10c-copies.csv](data/s10c-copies.csv).

| Files | No sample | 4 KB at each end | 64 KB at each end |
|---|---|---|---|
| Mixed: 220 files, 41 groups | 340 MB, 281 ms | **173 MB, 144 ms** | 200 MB, 174 ms |
| 200 files of one size, no copies | 473 MB, 404 ms | **2 MB, 5 ms** | 26 MB, 33 ms |
| 200 files, every one has a copy | **473 MB, 403 ms** | 474 MB, 411 ms | 499 MB, 433 ms |
| 600 small files, half of them copies | 78 MB, 73 ms | **44 MB, 49 ms** | 112 MB, 130 ms |
| 4 long videos of two sizes | 162 MB, 117 ms | **80 MB, 58 ms** | 81 MB, 59 ms |

- 4 KB at each end is used. It loses 2% where everything is a copy, and saves half or more elsewhere.
- A sample only rules a copy out. Every group shown was read from the first byte to the last.
- Times are medians; the files were in the computer's memory already, so a phone's storage will be slower. Megabytes read are what carries over.
- Checksums are remembered while the app is open, after the size, the date and a sample are checked again. Looking a second time reads the samples only. Removing a copy never trusts that: it reads both files again.

## Suggestions and sizes by kind (S12)

100,000 made-up files in seven folders, the third to sixth run in one process on a development computer. It is arithmetic on a list in memory: no file and no provider is read.

| Step | At first | Now |
|---|---|---|
| The suggestions | 340 to 425 ms | 102 to 140 ms |
| Sizes by kind, once after a scan | 158 to 167 ms | 51 to 83 ms |

- Most of the time went into asking for every file whether it is on the phone itself: each path was cleaned up first. Ordinary paths (every name starts with a letter or a number, no backslash) are now answered from their start. A test compares both ways on 84 paths.
- A phone is slower than this, so above 2,000 files the suggestions are worked out off the main thread. The earlier list stays until the new one is ready. Sizes by kind never ran on the main thread.

## What was changed

| Cost found | Change |
|---|---|
| Published and current rows were two maps with a set of keys each | Both are read in the same order and compared side by side, a page at a time |
| A first reading was written twice: once to the stage, once to the inventory | It is written once, under a source nothing answers for until it is published |
| All saved paths were read again to find the missing ones | The walk counts the saved files it meets; the list is gone through only when the count is short |
| A map entry and two texts per path | Plain arrays with a hash that has a random part |
| Every path was split into pieces to see whether it is protected | A check that makes no other text comes first |
| The same unpacked files were read in every scan | Their checksums are remembered for the same path, size, date and file identity |

Why it is still safe: [ADR 0016](../adr/0016-incremental-inventory.md).

## Development computer: what wasn't measured

- **Peak PSS**: it is a phone's number (`dumpsys meminfo`). A test on a computer shares its process with the test tools, so a number from here would mean nothing. Memory in use is above.
- **A cold disk**: see the method.
- **Database reads**: not counted one by one. A scan reads every published row once, and its review ledger once.
- **Battery and heat.**
- **Real content at 250,000 and 500,000 files**: the files there are empty. A scan doesn't open files, and the disk of this computer has no room for a real library of that size.

## Phone

Not run. It is for the owner's Device check (M-2 in the [verification record](../verification/maintenance-2027-01-01.md)).

| Requirement | Goal | Device and version | First | Again | Result |
|---|---|---|---|---|---|
| SCAN-4: a full scan of the owner's phone, or as many files (10.5k camera files and 40 GB of WhatsApp media) | 60 s | – | – | – | Not run |
| SCAN-5: a second scan with no changes | 10 s | – | – | – | Not run |
| Peak memory (PSS) during a scan | None set | – | – | – | Not run |
| "Stop" during a scan | At once | – | – | – | Not run |
| Battery over a week with the daily look on | None set; the switch stays off until it is known | – | – | – | Not run |
