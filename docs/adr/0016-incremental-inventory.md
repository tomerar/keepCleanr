<!-- SPDX-License-Identifier: GPL-3.0-or-later -->
# ADR 0016: A per-source inventory that reuses only what it can prove

Status: **Accepted for implementation under the owner's S0–S8 assignment (2027-01-01)** · engine in S2, storage in S3, used by Home from S4

Relates to SCAN-3, SCAN-5, SAFE-2, MIG-1/2, ADR 0005, 0006 and 0010. Design input: [maintenance engine notes](../maintenance/02-engine.md). Evidence: [source observations](../research/storage-maintenance-deltas.md).

## Context

Every refresh read all of MediaStore, walked every folder and wrote every row again. The index had one generation for all volumes, showed batches of unfinished scans, and could only treat a run as "complete, drop what it didn't see" or "incomplete, keep everything". A change list fits neither: as complete it would drop the whole library, as incomplete it would never move its checkpoint.

MediaStore offers per-volume generations and a version (API 30), but no record of a deletion. A folder tree offers no change token at all.

## Decision

1. **Sources.** Rows belong to a source: one concrete MediaStore volume, or one walked root. A file can be a member of several. Each source has its own checkpoint (access scope, version, generation), and only a complete reading of a source can say that something in it is gone.
2. **Changes plus membership.** With a trusted checkpoint L and a mark H taken before reading, a volume is read as: rows with L < generation ≤ H, ordered by (generation, id) in keyset pages, and then the ids of everything that exists. Deletions are learned from the ids, so a refresh ends at the same rows as a full reading. Changes above H belong to the next refresh.
3. **Distrust.** First use, another access scope, another version, a generation that went back, "Selected photos" access, or a change list that doesn't add up with the ids: the volume is read in full. A provider that ignores order or bounds, or gives no answer, makes the whole refresh use the older one-query reader instead, and nothing is concluded about single volumes: their rows wait, hidden, with their checkpoints.
4. **Walks are always walked.** `foss` keeps enumerating folder trees. What becomes incremental there is the MediaStore part and the writing. No promise of "no enumeration" is made.
5. **One merge.** `Scanner` keeps the only merge rules. The engine feeds it MediaStore rows and watches its events, so a refresh and an independent full scan are compared item by item in the tests.
6. **Publishing.** Differences are staged, invisible, while reading. At the end access is checked again, and rows, checkpoints, the review ledger and the next revision are written in one transaction, only if the revision is still the one the run started from. Otherwise nothing is written. What the user sees comes from what was read, so a failed save never changes the result.
7. **Coverage.** A source that can't be read keeps its rows, hidden. Folders that fail inside a walk are "holes": rows below them are kept and hidden, the rest is reconciled. After 90 days without a source its rows are forgotten; they can always be read again.
8. **The review clock.** Scans only record evidence: first seen, and when the content version changed. Files that were there at a source's first complete reading are its baseline and are never announced as new. The same holds for what appears in a folder that was unreadable last time: nobody can say whether it is old. The user's decision (keep this version, remind later) is stored apart, belongs to one version, and is never written by a scan. Protecting a location stays the existing CLS-7 choice.
9. **Favourites (P2).** A walked row keeps the favourite flag the same refresh learned for its path from MediaStore. When nobody could say (no answer, "Selected photos"), the flag is unknown, which MOVE treats as a favourite. It is never stored as "no".
10. **Nothing here is permission to act.** Stored rows, scopes and decisions are hints. `SafetyGuard` and `ActionExecutor` keep re-checking every item live.

## Consequences

- An unchanged refresh reads no MediaStore row and writes none; it still reads ids, and in `foss` still walks.
- Reading ids costs a query per volume. It is the price for never claiming that a deleted file still exists.
- "Same version" is size and second, plus the inode on the phone's own storage. Inodes on cards change at every mount and are not used. A file replaced within the same second by one of the same size, seen only through MediaStore, is not recognised as new.
- More tables (schema 9), all recomputable except the user's decisions.
- Speed on a phone is not claimed before it is measured there.

## Addendum, 2027-01-02 (S9): less memory and fewer writes, same answers

Measured in [the performance report](../maintenance/PERFORMANCE_REPORT.md). No table and no column changed.

- **Side by side.** MediaStore ids ascend in every list, so what was published and what is there now are compared like a zip. The rows themselves are the only thing as big as the library, and an unchanged row is held once. Before, a refresh held maps of the published rows, of the current rows and of the ids at the same time.
- **Differences are handed on page by page** (`MediaChanges`). The store takes them back (`InventoryStore.unstage`) when a reading has to start over, or when another volume gives no answer. So point 6 stays as it is: no change is ever published without its checkpoint.
- **A first reading is written once.** The rows of a source that was never published wait in `inventory_row` itself, under a source marked as not published. No query answers for such a source. Publishing sets the mark; a discarded, superseded or killed run leaves rows that the next run removes first. Changes of a published source still wait in `inventory_stage`.
- **The published files of a folder tree are gone through only when one is missing.** The walk counts the published files it meets. When the count is the whole number, none is gone. The comparison itself didn't change, and a walk still visits every folder.
- **Paths are kept in plain arrays** (`RowsByPath`, `PathSet`) instead of a map and a set per file. Their hash has a random part, so an app can't slow a scan down by choosing names that collide.

The files that came out of an archive are read again only when something about them changed: their checksums are remembered in memory for the same path, size, date and file identity (`HashCache`). Nothing of it is stored. A zip without a folder beside it isn't opened at all; of the others, the list of names is read at every scan. The evidence now carries the SHA-256 of every extracted file, and the executor reads each of them again before the archive goes. Before, it compared only size and date there.

What is remembered never decides alone. A file written over in place can keep its size and its date, so every scan still looks at the beginning and the end of a duplicate and of its original. The executor then reads the whole duplicate, and the whole copy that stays, right before it goes. Before S9 it read only the copy that stays.

## Alternatives considered

- **Trust the change list alone** and reconcile deletions later: cheaper, but Home would show files that are gone.
- **Immutable snapshots with a pointer swap**: simpler rollback, but doubles the stored rows at every refresh. Kept as an option if publishing proves too slow.
- **A file observer service**: continuous work and battery use for something the user asks for now and then.
- **One checkpoint for everything**: wrong as soon as there is a second volume (`RefreshBaselineTest`, T03).

## Installers and SAFE-2

SAFE-2 once listed APK files "whose package is installed at the same or a newer version" as SAFE. The classifier never did that (`apk_files` is REVIEW), and it stays that way: an installer can be the only copy of an app that is no longer available, a file name proves nothing about what is installed, and split packages (`.apks`) can't be compared. The requirement is amended to match; this only makes it stricter.
