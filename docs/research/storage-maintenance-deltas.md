<!-- SPDX-License-Identifier: GPL-3.0-or-later -->
# Storage maintenance on Android 11 and later

Research proposal · 2027-01-01 · Read-only review of source and documentation. No new permissions, product commitments or implementation changes. No device measurements.

Companion: [Delivery plan, current coverage and reuse decisions](storage-maintenance-plan.md).

## Decision to test

Show **what changed since the last review**. Start with downloads and installers. Keep the storage target user-defined. When space is healthy, show the trend without prompting a cleanup. When space is low, suggest the smallest practical set of low-risk decisions that could close the gap. Distinguish potential savings, bytes in trash and observed free space. Never count an item twice.

Example with synthetic data. An existing folder contains 10,000 files. Five arrive, two change and one disappears. Show five arrivals, distinguish the two edits and mark the missing entry unconfirmed until the source is reconciled. The provider may still require listing 10,006 metadata records. Reading 10,006 file bodies again would defeat the design. If a new file matches the size of a previously unique old file, the old candidate may need a first read too.

## Evidence in KeepClear

Source snapshot [738eafd](https://github.com/tomerar/keepCleanr/tree/738eafd660fa74fd4accf6eb13bb29c8ce7bf1c5). Verify against the working branch before implementation. See [requirements](https://github.com/tomerar/keepCleanr/blob/main/docs/spec/requirements.md) SCAN-3 to SCAN-7, SAFETY-1/3/6, SET-3 and [prior open-source research](https://github.com/tomerar/keepCleanr/blob/main/docs/research/03-other-oss.md).

| Component | Observed | Consequence |
|---|---|---|
| [HomeViewModel](https://github.com/tomerar/keepCleanr/blob/738eafd660fa74fd4accf6eb13bb29c8ce7bf1c5/app/src/main/kotlin/io/github/tomerar/keepclear/HomeViewModel.kt) and [Scanner](https://github.com/tomerar/keepCleanr/blob/738eafd660fa74fd4accf6eb13bb29c8ce7bf1c5/engine/scan/src/main/kotlin/io/github/tomerar/keepclear/engine/scan/Scanner.kt) | Home invokes `scanner.scan(roots)`. The optional generation defaults to null. The scanner also walks configured roots. | Passing a number alone would leave the filesystem walk and could omit metadata for unchanged rows. Measure each path independently. |
| [MediaStoreSource](https://github.com/tomerar/keepCleanr/blob/738eafd660fa74fd4accf6eb13bb29c8ce7bf1c5/core/storage-media/src/main/kotlin/io/github/tomerar/keepclear/core/storage/media/MediaStoreSource.kt) | Reads a merged external collection and can filter by a single modified generation. | Android generation counters belong to individual volumes. Avoid a shared maximum. Limit Home to the existing eligible phone storage. |
| [ScanDiff](https://github.com/tomerar/keepCleanr/blob/738eafd660fa74fd4accf6eb13bb29c8ce7bf1c5/engine/scan/src/main/kotlin/io/github/tomerar/keepclear/engine/scan/ScanDiff.kt) | Compares path, size, time and identity. Anything absent from current is marked removed. | This requires comparable complete inventories. A delta page is never the current inventory. Merge changes first. |
| [SpaceReminder](https://github.com/tomerar/keepCleanr/blob/738eafd660fa74fd4accf6eb13bb29c8ce7bf1c5/app/src/main/kotlin/io/github/tomerar/keepclear/SpaceReminder.kt) and [CheckReminder](https://github.com/tomerar/keepCleanr/blob/738eafd660fa74fd4accf6eb13bb29c8ce7bf1c5/app/src/main/kotlin/io/github/tomerar/keepclear/CheckReminder.kt) | Daily opt-in checks for free space and backup reminders. | Preserve the cheap reminder. A background inventory refresh needs a separate choice and disclosure. Existing backup checks remain separate. |
| [MediaGateway](https://github.com/tomerar/keepCleanr/blob/738eafd660fa74fd4accf6eb13bb29c8ce7bf1c5/core/storage-media/src/main/kotlin/io/github/tomerar/keepclear/core/storage/media/MediaGateway.kt) | Rechecks metadata and trash state before an action. | Cached analysis cannot authorize an operation. Keep the existing executor. |

**Do not run snapshot finalization on a delta.** [ScanIndex](https://github.com/tomerar/keepCleanr/blob/738eafd660fa74fd4accf6eb13bb29c8ce7bf1c5/core/database/src/main/kotlin/io/github/tomerar/keepclear/core/database/ScanIndex.kt) writes batches with a run ID. Its complete-run path invokes `replaceStale`, pruning other run IDs from the index. A five-row patch must not be finalized as a complete 10,005-row inventory. This concerns index rows, not removal of files from storage. Preserve the full-run path and build a separate transactional patch path. The UI must not issue actions based on uncommitted data.

## What to borrow from other projects

Study behavior and algorithms. Reuse no code, assets or translations here. Review each component's license and dependencies separately before importing anything.

| Project | Platform and concrete pattern | Adopt or adapt | Avoid |
|---|---|---|---|
| [SD Maid SE](https://github.com/d4rken-org/sdmaid-se) | Android filters and scheduler | Preview why a rule matched APK, ZIP or PDF | Privileged access or scheduled cleanup as a dependency |
| [Sift](https://github.com/bolgapdf/Sift/blob/main/README.md) | iPhone, cached resumable review, indexed visual fingerprints | Compare a new photo against nearby candidates in the existing index | Treating visual similarity as equality or adopting claimed speeds |
| [Krokiet / Czkawka](https://github.com/qarmin/czkawka/blob/master/instructions/INSTRUCTION_KROKIET.md) | Desktop, group by size, then sample, then full hash | Use on demand for same-size candidates. Skip sampling if a provider cannot seek cheaply | Treating a sample match as proof |
| [Syncthing](https://docs.syncthing.net/users/syncing.html) | Desktop and Linux, change notifications plus reconciliation | Batch hints and periodically reconcile the inventory | Copying the desktop scan frequency or propagating deletion |
| [Immich](https://docs.immich.app/features/mobile-backup/) | Android and iOS, selected albums and content checksums | Make destination and verified scope explicit. Skip redundant transfers | Treating a transfer receipt alone as fresh proof for removal |
| [Baobab](https://github.com/GNOME/baobab) | Linux, folder size and percentage by branch | Show which folder grew most with drill-down | Double counting parent and child directories |
| [WinDirStat](https://github.com/windirstat/windirstat) | Windows, interactive treemap and large files | Offer a simple ranked list first, optional map later | Tiny touch targets on phones |
| [organize](https://github.com/tfeldmann/organize) | Desktop, rules by file type and location | Local virtual categories and a preview of suggested destinations | Automatically moving files when a rule matches |
| [Fossify issue 513](https://github.com/FossifyOrg/File-Manager/issues/513) | Android report about favorites after a parent rename | Test renamed protected folders and unresolved exclusions | Assuming path strings always preserve user intent. This is an issue report, not a verified finding in KeepClear |

## The two independent clocks

1. **Scan checkpoint** per eligible source, concrete volume, provider version and visibility scope. A successful scan advances it. Track permission changes, selected-media changes, protected-root changes and analyzer version separately.
2. **Review state** per user-visible item version. Only review or explicit dismissal consumes a suggestion. A second background pass must never make unseen items disappear. Snooze until a chosen date. Incremental ingestion computes additions and changes. Time rules and target changes re-evaluate the local index even if no files arrived.

## Read-only refresh proposal

- **Scope first.** Respect Play/FOSS differences, selected media, revoked access and backup-root exclusions. Never request additional access from a worker. Android 11+ restricts selecting the Download root through the system tree picker. Show actual coverage and the last successful refresh time. Never claim a partial view covers the whole device.
- **Baseline.** Collect authorized metadata in bounded batches, on demand, with cancel and resume. Stage a snapshot privately and publish atomically. Skip protected content. Do not build image embeddings or read every file body.
- **MediaStore.** For each eligible concrete volume, sample version and high generation before reading. In stable scope, query added or modified rows in the window (last, high]. Merge by volume and media ID. If version changes, rebuild the authorized baseline. Recheck version and visibility before committing the staged merge and cursor together. If a refresh fails or is cancelled, keep the prior snapshot marked stale. Never use a global generation across volumes.
- **Missing rows.** Generation queries cannot return a deleted row. Reconcile IDs periodically and after inconsistencies. A disappearance can reflect access loss, unmount, trash or a move. Purge inaccessible previews and hide stale actions immediately. Do not count unavailability as recovered space.
- **Filesystem and document providers.** Reconcile allowed directories using lightweight listings and stable identities where available. Events are hints. Missed events, null timestamps and provider failures require bounded rechecks. Unknown metadata means uncertainty. A rename must not silently remove protection. For unresolved protected identities, pause recommendations for that scope until reviewed. Exclude backup targets even if renamed or remounted.
- **Content analysis.** Reuse valid results when identity, version, source and algorithm still match. Compare new candidates with existing ones. Shared size, name, timestamp or perceptual hash alone never proves equality. Invalidate affected groups after edits, moves and removals. Recheck the proposed target and surviving copy before any confirmed duplicate action.
- **Performance.** Begin with one worker and a bounded queue. Provisional experiment: 128 metadata rows per batch, yield after 5 seconds of background work, resume from a durable staging checkpoint on the next eligible pass. Avoid concurrent manual and periodic inventories. On low memory, shrink batches and drop previews. Pause heavy processing under battery saver, heat, low storage or low battery. Keep the cheap free-space check independent so low storage cannot suppress its own warning.
- **Schedule.** Existing reminder stays opt-in. Propose a separate opt-in daily metadata pass with WorkManager and a weekly reconciliation while charging. These are flexible targets, not exact times. No resident polling service. First compare foreground refresh on app open against daily refresh. Only ship background refresh after measuring its incremental value and updating privacy disclosures.

## Protection and organization

| User choice | Behavior |
|---|---|
| Protected | Hard exclusion at discovery and execution. Preserve existing policy exclusions. Never downgrade automatically. |
| Personal | Memories stay on the verified backup path. Preview target, copy, verify and obtain separate explicit approval before local removal. Explain when only one copy would remain. |
| Review | Show reason, count and bytes. Keep, snooze or inspect. Unknown or incomplete downloads remain here. |
| Temporary | Expiration means review due. Never automatic deletion. Older APKs may be deliberate rollback copies. |

These are user preferences layered over the existing SAFE, REVIEW, MOVE and PROTECTED rules. The stricter outcome always wins. Never preselect a file on similarity alone. Use virtual views first. Real moves require preview, conflict handling, a fresh identity check and confirmation. Keep the existing trash retention policy separate and visible. No new background transfer, deletion, restore or overwrite. No external LLM, filenames in logs, analytics or network requirement for the scan.

## Acceptance tests before rollout

| Case | Required observation |
|---|---|
| No changes after baseline | No unchanged file bodies opened by the metadata pass. Log row count and content bytes separately. Review queue persists. |
| Add 5, edit 2, remove 1 in 10,000 | Reconciled result equals clean inventory in the same scope. No false removals on a delta page. |
| New duplicate of an old unique file | Existing candidate participates. Only necessary candidates read. |
| Rename protected parent or attach a backup disk | No newly actionable protected content. No backup bytes counted. |
| Selected access shrinks or provider disappears | No stale previews, inferred deletions or savings. Scope displayed as partial. |
| Kill process mid-batch, then edit during resume | No partial live snapshot, no skipped changes, no doubled suggestions. |
| Generation reset or two volumes with different counters | Correct per-source recovery, no cross-volume omissions. |
| Time passes with no new files | Due reminders appear once. A snoozed item stays hidden until due. |
| Background run or reminder | No mutation of user files, permission prompts, network or upload. |
| Battery saver, low storage, thermal pressure | Defer heavy work and preserve foreground responsiveness. |

Measure on a 4 GB Android 11 device, a mid-generation device and the latest supported Android with partial access. Use synthetic files and consented test media. Compare five runs each of cold, warm, small-delta and interrupted scans. Record elapsed time, peak memory, metadata rows, content bytes, wakeups and energy against an idle control. Report actual observations separately from targets. Existing SCAN-4/5 targets remain unverified here.

## First engineering task

Instrument the existing foreground scanner on synthetic fixtures. Add a failing test for a partial delta incorrectly treated as a full snapshot. Implement the merge and compare it to a full scan. Then prototype a read-only “Since last review” view. Defer background scheduling, automatic physical organization and model integration until this gate passes.

## Platform references

- [MediaStore version and generation](https://developer.android.com/reference/android/provider/MediaStore#getGeneration(android.content.Context,%20java.lang.String)) and [row generations](https://developer.android.com/reference/android/provider/MediaStore.MediaColumns#GENERATION_MODIFIED)
- [Android shared document access](https://developer.android.com/training/data-storage/shared/documents-files) and [all-files policy](https://support.google.com/googleplay/android-developer/answer/10467955)
- [Selected media access](https://developer.android.com/about/versions/14/changes/partial-photo-video-access) and [WorkManager constraints](https://developer.android.com/develop/background-work/background-tasks/persistent/getting-started/define-work)
