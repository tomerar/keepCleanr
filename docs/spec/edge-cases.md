# KeepClear: Edge cases

Status: **Approved by owner 2026-10-31** · Date: 2026-10-31
Each case: **trigger → required behaviour → test**. IDs are referenced from [tasks.md](tasks.md). The global invariant behind all of them:

> **No-loss invariant.** At every instant, every user file KeepClear has touched is in exactly one of these places: its original path, the KeepClear/MediaStore trash (with a sidecar or MediaStore row), or a backup target where it is L3-verified *and* the original is still in trash. Property tests assert this after random kill points.

Test kinds: **U** = JVM unit/property with `FakeStorageGateway`, **I** = instrumented (emulator), **D** = manual on owner's device.

---

## 1. MOVE: copy and verify

| ID | Trigger | Behaviour | Test |
|---|---|---|---|
| E-MOVE-1 | Backup interrupted (app killed, OOM, reboot) mid-file | Temp file (`.kc-tmp-<uuid>`) on target is deleted on resume; file restarts from 0. Files already VERIFIED are not re-copied. Nothing on the phone was deleted (deletion only happens after the receipt). | U (kill at every state), I |
| E-MOVE-2 | USB cable / OTG drive unplugged mid-copy | IOException → job PAUSED("Drive disconnected"), notification "Reconnect the drive to continue". On reconnect the same SAF tree URI is re-validated (persisted permission + marker file `KeepClear/.keepclear-target-id`); if the user plugs a *different* drive, refuse to resume into it. | U, D |
| E-MOVE-3 | Target runs out of space mid-batch | Pre-flight should prevent it; if it still happens (other writers), stop at the current file, delete its temp, report "Drive full after N files (X GB). Free space on the drive or pick another." Already-verified files remain deletable. | U |
| E-MOVE-4 | **Phone** runs low on space during backup | Copy needs no phone space (stream), but Room/WAL and thumbnails do: keep a 100 MB reserve (LOW-2); if raw free space < reserve, pause and offer "Let Android trim caches" (SAFE-5). | U |
| E-MOVE-5 | Source file changed after hashing but before delete (edited, re-saved by Gallery) | At delete time size+mtime differ → SRC_CHANGED, skipped, re-queued; receipt shows "1 file changed since backup — backed up again or kept". | U |
| E-MOVE-6 | Source changed *during* copy (WhatsApp still downloading a video) | `stat` after copy differs from before → discard and retry later; files with mtime < 2 min ago are deferred to the end of the job. After 3 tries the file is settled in that job (receipt: "changed"); the rest of the job is done (owner review E9, C67). | U |
| E-MOVE-7 | Read-back hash mismatch (bad cable, flaky card, FUSE bug) | Re-copy up to 2×; still mismatching → FAILED("Copy on drive is damaged"), never deletable; suggest another drive. | U (corrupting fake) |
| E-MOVE-8 | File > 4 GiB to FAT32 target | Pre-flight detects the file system where possible (mount info via all-files on foss; otherwise unknown) and lists those files as "Can't copy to this drive (FAT32 limit). Reformat as exFAT or use another target." Unknown FS: attempt, catch `EFBIG`, mark FAILED with the same message. | U, D |
| E-MOVE-9 | Duplicate target names (two `IMG_0001.jpg` from different folders, or case-only differences on case-insensitive FS) | Name resolution at plan time: same rel path → append ` (2)`, ` (3)`; recorded in manifest `nameChanged`. Identical content already at target (same SHA-256) → reuse, mark VERIFIED without re-copy. | U |
| E-MOVE-10 | Target already contains a different file with the same name (previous backup, user files) | Never overwrite. Compare hash: equal → reuse; different → suffix. | U |
| E-MOVE-11 | Illegal characters / reserved names / trailing dots for FAT/exFAT/NTFS/SMB | Sanitize (`<>:"\|?*` and control chars → `_`, `CON`, `NUL`… → `_CON`), record original in manifest. | U (table) |
| E-MOVE-12 | Path too long (Windows SMB 260, FAT 255 per component) | Truncate the stem (keep extension, add short hash), record mapping. | U |
| E-MOVE-13 | Hebrew / emoji / NFD filenames | Normalize target names to NFC; compare names by NFC; keep original bytes in manifest. Test a file named `תמונה של אמא 🎂.jpg` and an NFD-decomposed name. | U, D |
| E-MOVE-14 | SAF provider reports success but data not durable (async cloud providers, e.g. Drive) | Provider not on read-back allowlist → copy allowed, delete disabled (MOVE-14), explained. Unknown providers too. | U |
| E-MOVE-23 | Fake-capacity USB stick (reports more space than it has; writes wrap around) or a read served from the page cache | The first read-back can pass. Freeing needs "Check backup" after unplug + replug (or a reboot); wrapped files then fail and go back to "copy again"; the copy is re-hashed again at free time (H1). | U (`FakeCapacityDrive`) |
| E-MOVE-24 | Unexpected storage error during a job | Job pauses ("paused after an unexpected error"), every checkpoint kept; the service never crashes. | U |
| E-MOVE-25 | Manifest on the drive is huge or has giant lines | Streamed line by line (8 KB per line, 16 MB total); over the cap → left untouched, this job writes its own manifest file. | U |
| E-MOVE-26 | Freeing originals for good (owner decision P1): a copy damaged or gone on the drive after "Check backup", a copy that reads back wrong only at free time, an original edited since (even with the same size and date), the drive unplugged mid-free, the app killed mid-free, a free confirmed in an earlier session | Per file: copy re-hashed at free time (batch by batch) and the original re-checked and re-hashed right before its delete; any mismatch → skipped, counted, kept on the phone (never sent to the trash instead). Drive gone → the free stops, the rest is untouched. Killed → every original is still at its path or verified twice on the drive; freeing again needs a new confirmation. | U (`FreeOriginalsTest`, `FreeKillPointPropertyTest`) |
| E-MOVE-27 | A backup is started or continued at the very moment the last run, check or restore ends (S9) | Android delivers the start and the end decides to stop the service at the same time. The service is stopped only from the main thread, where the starts arrive, and only when nothing runs in it: the new backup goes on, and a start whose work is already over leaves no service or notification behind. | U |
| E-MOVE-15 | Android 15 `dataSync` FGS 6 h limit hit | `onTimeout` → checkpoint, stop FGS, notification "Paused by Android after 6 hours. Tap to continue." | I |
| E-MOVE-16 | Battery low / overheating | Owner decision P3 (2026-11-03): start refused below 10% unless charging; 10–19% starts with a calm note; while running, pause with a checkpoint at 10% not charging and go on by itself once charging or back at 15% (no verified file is copied again). Thermal pause (`THERMAL_STATUS_SEVERE`) is still to do. | U (`BatteryTest`, fake battery), D |
| E-MOVE-17 | User revokes SAF grant to target mid-job | SecurityException → PAUSED("Access to the drive was removed") → re-pick same drive (marker check). | I |
| E-MOVE-18 | Target drive is also the source (user picks SD card that holds DCIM) | Pre-flight refuses: "This drive is where the photos are now." Volumes come from the target tree and the source paths (the app used to pass an empty set; review H3). Internal-storage roots (`primary:`, `home:`, Downloads, Media providers) are "on this phone". The backup folder is PROTECTED at the choke point. | U |
| E-MOVE-19 | Two MOVE jobs at once | Only one active job; second is queued. | U |
| E-DEL-22 | One path backed up twice with different contents; the newer copy is damaged, the older intact | "Release now" for the newer trash entry is refused: the check matches the trash entry's path, size and SHA-256 (PR #43 review, C57). | U |
| E-MOVE-21 | Files verified before per-file proof existed (database ≤ 6) | The first check request records a baseline (boot + drive generation); a later restart or real unplug/plug-in proves them (PR #43 review, C54). | U |
| E-MOVE-20 | Very many small files (10k JPEG) | Single sequential stream; manifest appended in batches of 500; progress by bytes and files. Benchmark target in NFR-3. | U (perf), D |
| E-MOVE-21 | Live Photos / motion photos / burst groups / RAW+JPEG pairs | Move all parts of a group together (same base name + known sidecars `.xmp`, `.dng`, `MVIMG_`/`PXL_*.MP` embedded). A group is deletable only if all parts verified. | U |
| E-MOVE-22 | The phone's clock is wrong / timezone change | Year/month buckets use `DATE_TAKEN` then EXIF then mtime; receipt shows the bucket source. | U |

## 2. Deletion, trash, restore

| ID | Trigger | Behaviour | Test |
|---|---|---|---|
| E-DEL-1 | WhatsApp writes to a folder while we trash files in it | Per-file stat check (SAFETY-6); files modified < 2 min ago excluded; never trash directories as a unit in WhatsApp trees, only files. | U |
| E-DEL-2 | Any path under WhatsApp `Databases/`, `Backups/`, `*.crypt*` reaches the executor (bug) | Guard rejects, logs, test fails. This must be impossible from the UI. | U (fuzz random plans incl. protected paths) |
| E-DEL-3 | `createTrashRequest` dialog denied by user | Nothing changes; plan marked "cancelled by you"; no retry loop. | I |
| E-DEL-4 | Batch > 2,000 URIs (target 36 cap) | Chunk into ≤ 2,000; one dialog per chunk unless `MANAGE_MEDIA`; progress "batch 2 of 4". | U, I |
| E-DEL-5 | SAF provider doesn't support move (`FLAG_SUPPORTS_MOVE` absent) | Item shown as "can't be put in trash here"; no hard delete fallback. User may choose "Back up then delete" (MOVE) instead. | U, I |
| E-DEL-6 | Restore target path is occupied (user saved a new file with same name) | Restore as `name (restored).ext`; tell the user. | U |
| E-DEL-16 | The file in the trash was swapped or changed (size or SHA-256 differs from the record; without a recorded SHA-256, size or modification time, owner review D6) | Never restored in place. The Trash shows it as "changed since it was deleted"; after an explicit confirm it can be restored into `KeepClear/Restored-changed/`, never over another file (owner decision 1.2, T1.6). | U |
| E-DEL-17 | A folder inside the trash is a symlink, or a user folder elsewhere is named `.KeepClearTrash` | Purge only inside `<volume root>/.KeepClearTrash` with every folder on the way a real folder; otherwise refused. | U (real FS) |
| E-DEL-18 | A duplicate's other copy was deleted or changed between scan and Clean | Executor re-stats the witness (size, modification time and, when recorded, SHA-256; owner review D6) and skips the item ("its other copy is gone"). | U |
| E-DEL-19 | The original is deleted (e.g. from Review) after its duplicate was already cleaned into the trash | The trash entry records its witnesses; before trashing a file that is a witness of an active entry with the same size + SHA-256, the executor skips it as LAST_COPY and the app asks "This is the last copy" (owner decision 1.3). Different sizes (archive vs. extracted file) are blocked too (conservative). | U |
| E-DEL-7 | Restore target folder no longer exists | Recreate folder (if allowed) else restore to `Download/KeepClear Restored/`. | U |
| E-DEL-8 | Trash index (Room) lost (app data cleared / reinstall) | On start, `TrashManager.recover()` scans `.KeepClearTrash/*/*.json` sidecars and MediaStore `IS_TRASHED` items owned by us, rebuilds index. | U, I |
| E-DEL-9 | User or another cleaner deletes `.KeepClearTrash` | Index entries whose files are missing are dropped with a one-time notice. | U |
| E-DEL-10 | Device clock jumped forward 1 year (purge too early), also across a reboot | Purge needs 30 days of wall time **and** 30 days of stored uptime (elapsed realtime added up across reboots; power-off time only delays). A run where the wall clock moved backwards, or forward faster than uptime within one boot, is refused and logged. Entries without an uptime stamp (recovered, older versions) get one conservatively and wait at least 24 h of real time. | U |
| E-DEL-11 | Partial success (some items failed: locked, permission, vanished) | Result screen lists succeeded/failed with reasons; totals only count succeeded. | U |
| E-DEL-12 | App uninstalled with non-empty trash | Trash folder remains (shared storage) → survives; after reinstall, recover() finds it. About screen and Trash screen explain this. | D |
| E-DEL-13 | Item is in MediaStore *and* a `.nomedia` folder edge (indexed before `.nomedia` added) | Prefer MediaStore trash if a row exists and file is at that path; else FolderTrash. | U |
| E-DEL-14 | Trashing would cross volumes (SD card file, trash on internal) | Never cross volumes: each volume has its own `.KeepClearTrash`. | U |
| E-DEL-15 | Undo immediately after a big clean | Snackbar "Undo" restores the whole plan (all ops) via TrashManager. | U, I |

## 3. Storage and devices

| ID | Trigger | Behaviour | Test |
|---|---|---|---|
| E-STO-6 | A backup drive (or a folder holding KeepClear's backup marker) is mounted while scanning | Never scanned: the whole volume of every known backup folder is left out of the walk and of MediaStore rows, and any folder holding `.keepclear-target` is skipped; the classifier protects the same backup folders as the executor (owner review D5, C55). | U |
| E-STO-7 | A plan reaches the executor with a PROTECTED item (kept by the user meanwhile, a backup folder) | That item is skipped with reason PROTECTED and counted in the result; the rest runs (owner review D5, C50). | U |
| E-DEL-20 | The trash index (Room) throws, e.g. `SQLiteFullException`, during clean, restore or purge | Reported as failed, the rest of that run is skipped, never a crash; the next start recovers the trash; no-loss invariant holds (owner review D6, C53). | U (property) |
| E-DEL-21 | "Release now" while the backup copy is gone, changed or unreachable | The copy is re-checked right before (size + SHA-256 read back); the original stays in the trash and the Trash says how many stayed (owner review D6, C52). | U |
| E-MOVE-20 | "Check backup" after the drive only failed to open once, or after a re-run paused mid-way in the same boot | No proof → those files are not read and stay unconfirmed; only a first check in an earlier boot or a real unmount → mount of the same volume UUID counts (owner review D4, C54). | U |
| E-STO-1 | SD card removed during scan | No errors for other volumes; the scan is marked incomplete, so the index keeps that volume's rows (owner review E10, C61). | U |
| E-STO-2 | SD card removed while its trash has items | Entries marked "on removed SD card"; purge skips them; reappear when re-inserted (volume UUID). | U |
| E-STO-3 | Huge folders (100k+ entries, e.g. `.thumbnails`, WhatsApp Statuses) | Streaming list, paged insert, no full in-memory list; UI shows aggregate rows, not 100k cells. | U (perf) |
| E-STO-4 | Symlink loops / bind mounts (`/sdcard` vs `/storage/emulated/0`) | Canonicalize roots once; don't follow symlinks; dedupe by inode (File) or document id. | U |
| E-STO-5 | Hebrew / emoji / RTL-mark / zero-width chars in names | Display through bidi isolates; matching rules use NFC-normalized names. | U, screenshot |
| E-STO-6 | Files with no read permission / FUSE errors | Counted as "couldn't read N files"; never classified SAFE. A folder or root that fails to list makes the scan incomplete, so the index keeps what it knew about it; only a folder deleted since its parent was listed counts as gone (maintenance S1). | U |
| E-STO-20 | MediaStore gives no answer (null cursor, provider died, access taken back) | Never an empty library: the walk goes on, the scan is incomplete, nothing of it is saved, and files whose favourite flag is unknown count as favourites (never "Clean now" unless they rebuild themselves) (maintenance S1). | U |
| E-STO-7 | Private space / work profile (Android 15) | Out of scope; documented "KeepClear only sees your main profile". | Doc |
| E-STO-8 | Multiple users | Same as above. | Doc |
| E-LOW-1 | Phone has 40 MB free on launch | Minimal mode (LOW-2); app opens; first card is "Let Android trim caches"; no DB writes until space ≥ 100 MB. | U, I |
| E-LOW-2 | Space drops below 100 MB during a MOVE job | Job pauses after the current file; checkpoint written from the reserved budget; message "Phone almost full, paused". | U |
| E-LOW-3 | `ENOSPC` while writing a trash sidecar | Op aborted before the rename (LOW-3); file untouched. | U |
| E-LOW-4 | `SQLiteFullException` mid-scan | Scan stops, partial results shown as incomplete, no crash. | U |
| E-STO-9 | Owner's legacy `/sdcard/WhatsApp` *and* scoped `Android/media/com.whatsapp` both exist | Both shown; legacy is REVIEW "old folder from before 2022"; its `Databases/` is still PROTECTED. | U |
| E-STO-10 | WhatsApp Business (`com.whatsapp.w4b`) present | Same rules applied to its tree (MSG-1); its `Databases/`/`Backups/` PROTECTED (MSG-2). Items labelled "WhatsApp Business". | U (w4b fixture) |
| E-MSG-1 | Both WhatsApp and WhatsApp Business, plus a cloned WhatsApp under `/storage/emulated/999/` | Three separate groups; PROTECTED applies in all three; totals never double-count. | U (fixture with 3 roots) |
| E-MSG-2 | Cloned-app storage not readable | Info card, no error, no guessed numbers (MSG-3). | U |
| E-MSG-3 | Telegram media only in `Android/data` (no Shizuku) | Telegram card shows "Telegram keeps its files where Android doesn't let other apps look" + deep link; no numbers invented. | U |
| E-MSG-4 | Same photo in WhatsApp `Sent/` and Telegram `Pictures/Telegram` and Camera | Hash twins; Camera is canonical; the other two may be SAFE (WhatsApp Sent) or REVIEW (Telegram saved copy, user explicitly saved it). | U |

## 4. Permissions and lifecycle

| ID | Trigger | Behaviour | Test |
|---|---|---|---|
| E-PERM-1 | All-files / media permission revoked mid-scan | Scan stops cleanly; results so far marked incomplete ("The last scan couldn't see everything, so some files may be missing", with the last full scan's time); the next step on Home asks for access when none is left. A single folder without permission is skipped and the walk goes on, incomplete; the scan stops only when the root can't be read either (owner review E10, C61). When KeepClear comes back with less access than before, everything found with the wider access (names, previews, selections) leaves the screen at once (maintenance U7). If access changes while a scan runs, nothing of that scan is shown or saved, and it starts over at most twice. With "Selected photos", a photo taken out of the selection leaves the screen on return, although no permission changed. | I, U |
| E-PERM-2 | Permission revoked mid-trash/executor | Current op fails safely (SecurityException), remaining ops not attempted, plan "stopped: permission removed". | U, I |
| E-PERM-3 | Partial media access (Android 14+) | Banner: "Seeing only N selected photos"; MOVE totals marked partial. | I |
| E-PERM-4 | Usage access denied | Apps tab shows cache trim (no permission) but not per-app sizes. | I |
| E-PERM-5 | SAF grant for WhatsApp lost after WhatsApp reinstall/update | Detect invalid URI → ask to re-grant with guide. | I |
| E-PERM-6 | Shizuku stops (reboot) (v1) | Tier drops to Basic/Full; Shizuku-only items greyed with "Start Shizuku". | I |
| E-PERM-7 | A permission was refused twice, so Android answers "no" by itself and shows nothing | The refusal is explained in a sheet with the way to Android's settings ("KeepClear still can't see your photos", "Notifications are off"); what works without it goes on. A first refusal is respected without a sheet. Allowed music doesn't count: photos refused for good lead there too. An interrupted question says nothing (ONB-11). | U, D |
| E-PERM-8 | The phone has no screen for one app's All files access | Android's general list opens, or KeepClear's own page; if none of them exists a notice says so. Never a crash. | U |
| E-LIFE-1 | Process death on any screen | State restored from Room/SavedState; no plan executes twice (plan id idempotency). | U, I |
| E-LIFE-2 | Configuration change (rotation, language switch to Hebrew mid-flow) | No lost selection; layout flips; plan unchanged. | UI test |
| E-LIFE-3 | OEM battery killer stops FGS (OnePlus) | Job resumable; if killed twice, show a one-time tip about battery optimisation. | D |
| E-NOTIF-1 | Notification permission denied before a MOVE job | Job runs; no drawer notification; in-app progress; result on next open (ONB-10). | I |
| E-NOTIF-2 | User blocks KeepClear's notification channel mid-job | Same as E-NOTIF-1; job not cancelled. | I |
| E-LIFE-4 | Fold/unfold or enter multi-window during a confirm sheet or MOVE | Selection and plan preserved; layout switches (UI-2). | UI |
| E-MIG-1 | App updated while MOVE copies | Process killed by installer; on next launch (or MY_PACKAGE_REPLACED) job resumes from Room (MIG-4). | I |
| E-MIG-2 | App updated while an `ActionPlan` is half-executed | Finished ops stay done; remaining ops wait for a new confirmation (MIG-5). | U, I |
| E-MIG-3 | Downgrade (user installs older APK) | Room refuses newer schema → app shows "This version is older than your data. Install the latest version." No data wiped. | I |
| E-MIG-4 | Trash sidecar written by a newer app version | Read as untrusted-recovered, never dropped (MIG-2). | U |
| E-DL-1 | A download is replaced by another file under the same name after "Keep this version" or while the decision is saved | The decision covers the version that was on screen only; the new one is asked about again. | U, I |
| E-DL-2 | A selected file changed or went away before the next scan is shown | It isn't selected any more; the executor's own re-check stays as before. | I |
| E-DL-3 | First scan after the update, a rebuilt media index, another card in the slot, or a folder that was unreadable until now | Nothing in it is called new (baseline); large files are offered apart. | U, I |
| E-DL-4 | The scan didn't finish, couldn't be saved, or KeepClear sees only media | The Downloads screen says so next to what it does show; "nothing new" is never claimed then. | U, UI |
| E-DL-5 | A decision can't be saved (disk full) | A notice says so; the file goes on waiting. | I |
| E-DL-6 | A download was moved to the trash, a scan ran, and it was restored | It can be listed as new again: the record of a file ends when the file is gone. | known limit |
| E-DL-7 | A selected download is hidden by a filter, a search or another view, or leaves the list after a decision | It leaves the selection, the screen says how many did, and showing it again doesn't select it. The confirmation lists exactly what was selected on the screen. | U, UI |
| E-DL-8 | A download's name is very long, mixes directions, or hides its ending behind spaces or a direction mark ("photo … .apk") | The beginning and the ending are both on the screen, direction marks are removed, and the type is written next to the name. TalkBack reads the whole name. | U, UI |
| E-DL-9 | No finished scan has this version of a download on record | It is listed without "new", it can be selected, and no decision is offered until a scan has finished. | U, UI |

### Free space, the goal and the suggestions (maintenance S6, S12)

| ID | Trigger | Behaviour | Test |
|---|---|---|---|
| E-SP-1 | The goal is zero, negative, not a whole number or larger than the phone | It can't be saved; the sheet says what is possible. A stored goal stays. | U |
| E-SP-2 | Free space can't be measured | No gap, no options and no estimate. The screen says that it couldn't be measured. | U |
| E-SP-3 | The phone's clock goes back | Days that were "ahead" are dropped and a new series starts; the two are never joined or compared. A flight west stays one day. | U |
| E-SP-4 | The storage has another size than yesterday | A new series starts. | U |
| E-SP-5 | One file is listed in two groups, under two names, or as one of several identical copies | It counts once; the last copy never counts. | U |
| E-SP-6 | Files wait in the trash of a memory card | They don't count: emptying it frees nothing on the phone. | U |
| E-SP-7 | The disk is full or the file with the measurements is damaged | The measurements are lost or not saved; the screen works, and a damaged line costs only itself. | U |
| E-SP-8 | A file is new in Downloads, in a review group and one of several identical copies at once | It is in the first suggestion that has it and in no other; the list never adds up to more than the files there are. | U (property) |
| E-SP-9 | A group has files that were kept, put off, are on a card or are in another suggestion | The suggestion counts the rest, and says how many more the list there shows. | U, UI |
| E-SP-10 | The last scan stopped or couldn't read everything | The suggestions say that files may be missing. That scan is no day's number. Files of an earlier scan that are only sorted again, after a decision, keep the day of that scan. | I, UI |
| E-SP-11 | Access was changed, taken back or given again between two scans | The days aren't compared, also when the earlier one saw less. Access taken back hides the comparison with everything else (U7). | U, I |
| E-SP-12 | No scan for a week or more, or the clock went back | Days without a scan are stepped over and the two days used are named; after the clock went back the comparison starts over. | U |
| E-SP-13 | Two downloads have the same size and the same name apart from a browser's number | A hint without an amount that leads to "Find exact copies". It never says that they are the same. What was kept or put off isn't asked about again. | U |

### The background look and the weekly summary (maintenance S7)

| ID | Trigger | Behaviour | Test |
|---|---|---|---|
| E-BG-1 | The look is turned off while it reads | It ends; rows, checkpoints, dates and counts stay as they were. | U |
| E-BG-2 | The user scans while a look runs | The look is stopped first and saves nothing; the user's scan is complete. | U |
| E-BG-3 | Access was taken back | No look and no count; a count made with another access isn't shown. | U |
| E-BG-4 | MediaStore doesn't answer, or a folder can't be read | Two more tries with growing pauses, then tomorrow. "Last checked" and the count of what waits stay those of the last whole look. | U |
| E-BG-5 | Less than 500 MB free, KeepClear on screen, or a backup running | The look is skipped, not retried. | U |
| E-BG-6 | Notifications are refused, or KeepClear or this kind is turned off in Android's settings | Without the permission the switch stays off with the reason. Nothing is marked as shown, so it can still come once it is allowed. | U |
| E-BG-7 | The clock was far ahead once | The summary isn't silenced until then: later dates are set to now. | U |
| E-BG-8 | The phone restarts, or Android restricts KeepClear in the background | WorkManager keeps the schedule; with restrictions the look may not run at all, and everything still works by hand. | D |

### The practice restore (maintenance S8a)

| ID | Trigger | Behaviour | Test |
|---|---|---|---|
| E-PR-1 | A chosen file is missing, shorter, longer or different on the place | It counts as "didn't come back"; the guide asks to keep the originals and check the whole backup. | U |
| E-PR-2 | The place doesn't answer, or another drive or computer answers under the same name | Nothing is tried; what was known before stays. | U |
| E-PR-3 | The connection is lost in the middle | "Nothing is known yet". Neither a pass nor damage is recorded, and no copy stays on the phone. | U |
| E-PR-4 | The phone is nearly full, or its free space can't be measured | Nothing is tried. What an earlier practice left is removed first, so it can't be the reason. | U |
| E-PR-5 | The user stops it, or Android ends KeepClear | The unfinished copy is removed, at the latest when the next practice starts. | U |
| E-PR-6 | The drive could still answer from the phone's memory | The practice is offered only after the second check (MOVE-15). For a place that isn't read back it is never offered. | U |
| E-PR-7 | A practice found damage, and the copies were repaired | Another practice is offered after a second check found every copy right, and not before: a practice that happens to read other files proves nothing. A copy that was made again is tried instead of the damaged one that stays beside it. | U, I |

### Restoring into a folder the user picks (maintenance S13b)

| ID | Trigger | Behaviour | Test |
|---|---|---|---|
| E-RF-1 | The folder is in a cloud, in another app, on a memory card or on a USB drive | Refused with the reason; the picker is one tap away. Nothing was written. | U, UI |
| E-RF-2 | The folder is KeepClear's trash, a messenger's, `Android/…` or a hidden one | Refused: KeepClear leaves these alone. | U |
| E-RF-3 | Android lets KeepClear read the folder but not write there | Refused before the list of files is shown. | I |
| E-RF-4 | The access is taken back or the folder is removed during the restore | It stops. What came back stays, the rest isn't tried file by file, and another folder can be chosen. | U, I |
| E-RF-5 | A file with that name is there | Equal content: "already on the phone". Otherwise the restored file gets a number. Names that differ only in case count as the same. Nothing is replaced. | U |
| E-RF-6 | Another app takes the name between the look and the rename | Android would pick a name of its own. KeepClear notices, takes its file back and uses the next number. | U |
| E-RF-7 | The phone fills up, or its free space can't be measured | As E-RES-3. | U, I |
| E-RF-8 | The drive is pulled out, a cloud-backed place is offline, or a copy is damaged | That file counts as not restored; no half file stays. | U |
| E-RF-9 | The user stops it, or Android ends KeepClear | The unfinished file is removed, at the latest by the next restore into the same folder. Only files with KeepClear's own temporary name are ever removed. | U |
| E-RF-10 | A backup has a name that Android can't store, or that is too long | The characters are replaced with `_` and the name is cut; the ending stays. | U |
| E-RF-11 | Trial mode | Nothing is written, and the result says so with the folder's name. | U, I |

### Files the user picks (maintenance S13a)

| ID | Trigger | Behaviour | Test |
|---|---|---|---|
| E-CF-1 | A picked file was deleted, or its access ended, before KeepClear is in front again or while files are compared | It leaves the screen with its name, and the screen says how many did. The result it was part of is dropped. | U |
| E-CF-2 | A file changes while it is read | It isn't called the same as any other. The list shows its new size and date. | U |
| E-CF-3 | Android shows one file in two places of its picker | The same place under two addresses is listed once. When Android doesn't say where a file is, KeepClear says that two with the same content may be one file. | U, UI |
| E-CF-4 | The file is held by another app and may be in a cloud, or has no content of its own | Listed, and the screen says that it isn't read. It is never opened, also not for the comparison. The picker is asked for files on the phone only. | U, I |
| E-CF-5 | A provider fails, in any way | As if the file were gone; the others stay. | U |
| E-CF-6 | A file has no known size | Listed last; it isn't in the total, and the screen says so. | U |
| E-CF-7 | The user stops, leaves the screen or leaves KeepClear while files are compared | Reading ends within one file. After leaving the screen nothing of it remains; after coming back, only what is still there. | U, UI |
| E-CF-8 | Android ends KeepClear behind the picker | The answer opens the screen with the files that were picked now. Earlier ones are forgotten. | phone |
| E-CF-9 | The phone has no file picker | KeepClear says that it couldn't be opened. | shared with E-AP |

### The computer at home and the Nextcloud (maintenance S13c)

| ID | Trigger | Behaviour | Test |
|---|---|---|---|
| E-NET-1 | The Wi-Fi drops in the middle of a file, and "Continue" is tapped before the computer noticed | The computer still holds the unfinished file open for the connection that is gone. KeepClear takes it out of the way under another temporary name and goes on at once. Every file already checked stays checked; nothing is copied twice. | I (Samba, `SmbDrillTest`) |
| E-NET-2 | The network drops while a backup is being restored | The restore stops and says so. What was restored and checked stays, no unfinished file is left on the phone, and the next try brings only the rest. | I (`SmbDrillTest`) |
| E-NET-3 | Another computer changes the folder while KeepClear looks at it, or KeepClear just deleted something there | The listing always comes from the computer. smbj's memory of folders (SMB3 directory leases) is off. | I (`SmbBackupTargetTest`, 2,400 turns; Samba 4.22) |
| E-NET-4 | A file or an empty folder is open in another program on the computer | A file gives its name free at once and is removed when the other program lets go. A folder stays, and KeepClear says it couldn't be removed instead of counting it as gone. | I |
| E-NET-5 | The computer is off, asleep, or the phone is on another network | Paused: "can't reach" with its name, and what to check. "Continue" goes on from the same file. | U, UI |
| E-NET-6 | The name or password changed there, or the place was forgotten or set up differently in Settings | Paused: KeepClear can't get in any more, and where to set it up. Not "can't reach": waiting wouldn't help. | U, UI |
| E-NET-7 | No space left there | The pause says how much is needed and how much is free, by the place's name. | UI |
| E-NET-8 | The user pastes the whole address (`\\my-pc\Photos`, `smb://nas/photos`) | Split into the form's fields; each part passes the same rules as if it was typed, so this phone's own address and `..` are refused. A name or password inside the address isn't taken from it. | U, UI |
| E-NET-9 | A restore from a place whose folder or marker is missing or damaged | Nothing is made or repaired there. Every file is checked against the backup's own list; without a list there is nothing to restore, which is said. | I (Samba), U (WebDAV) |

### Apps and Android's own screens (maintenance S8c)

| ID | Trigger | Behaviour | Test |
|---|---|---|---|
| E-AP-1 | Android has no record of when an app was last opened (history lost, a restored phone, an app used only through its widgets) | "No record of use", apart from the unused ones; nothing suggests removing it. | U, I, UI |
| E-AP-2 | Usage access is off, was never decided, or was taken back | Nothing about any app is read; the tab explains what the access is for. | I |
| E-AP-3 | An app's size can't be read | It isn't listed; no size is guessed. | I |
| E-AP-4 | The phone has no such settings screen, keeps it to itself, or the app was just removed | A notice says so. Space that becomes free later isn't credited to that app. | I, UI |

### The gallery comparison and the saved list of files (maintenance S8d)

| ID | Trigger | Behaviour | Test |
|---|---|---|---|
| E-GC-1 | One photo is in a comparison group, in the user's own groups and among the files to back up | Each total counts it once, and a comparison changes none of them. | I |
| E-GC-2 | A scan finds nothing changed and takes the photos from the saved list | They have the same MediaStore row and version, so the next comparison reads none of them again. | I |
| E-GC-3 | A photo became a favourite, was replaced or went away since the comparison | It leaves its group after the next scan; one photo alone is no group. | I |
| E-GC-4 | Photos were found by walking folders (All files access) | The comparison can't open them yet, so the free-space screen has no link to it. | I, UI |
| E-GC-5 | A new comparison is started at the very moment the last one ends | It starts. Before, it was lost without a word. | U |

### Exact copies anywhere (maintenance S10c)

| ID | Trigger | Behaviour | Test |
|---|---|---|---|
| E-CP-1 | Two files have the same name, size and date, and one byte differs | They are no copies, wherever that byte is: the whole content is compared. | U |
| E-CP-2 | The same file is there under two names (a hard link, another way to one folder) | It is one file. It makes no group, adds nothing to the sum, and is refused as "the copy that stays". | U |
| E-CP-3 | All copies of a group are memories, favourites or uncertain (two albums with the same photo) | The group is shown with the reasons and no box. A backup is offered instead. | U, UI |
| E-CP-4 | The user selects every copy but one | The last one can't be selected; its row says "This copy stays". Another one can stay instead. A plan with all of them is refused anyway (SAFETY-8). | U, UI |
| E-CP-5 | The copy that stays was deleted, or written over with the same size and date, after the comparison | The chosen copy stays: both are read again right before. In the Play build this happens before Android asks. | U, I |
| E-CP-6 | A file changes, is removed or can't be opened while it is compared | It is skipped, in no group, and the screen says how many. | U |
| E-CP-7 | The user stops, leaves the screen or the app, or a clean or a backup starts | The comparison ends inside the file it reads. What was compared to the end stays, with "there may be more". Continuing reads only what is missing while the app is open. | U, I |
| E-CP-8 | Access is taken back during or after the comparison | Names, pictures, groups and the selection leave the screen; a late answer changes nothing. | I |
| E-CP-9 | After the next scan a file of a group changed, was kept, went away or came back from the trash | The groups follow the latest scan. A group of one is no group. | I |
| E-CP-10 | A scan ends, or access changes, while the confirmation is open, and the copy that stays is gone | The sheet follows the latest scan: a file without a second copy leaves it, and with nothing left it closes and the screen says that something changed. The same for a messenger's copy and an unpacked archive confirmed in "Clean now" or a review group: without the other file they aren't moved, and they are counted as skipped. | U, I, UI |

### The user's own groups (maintenance S8b)

| ID | Trigger | Behaviour | Test |
|---|---|---|---|
| E-GR-1 | The saved groups are damaged, or were written by a newer KeepClear | The screen says so. Nothing is written over them until the user taps "Start with an empty list". No file is affected. | U, I |
| E-GR-2 | A change can't be saved (disk full) | The screen says so and shows the groups as they really are saved. | I |
| E-GR-3 | Access was taken back, or there is no scan yet | The groups stay and show no file, no name and no count; "no files match" isn't claimed then. | I, UI |
| E-GR-4 | A file changed under the same name | It is in the groups that match it now. Its reminder is gone; "taken out of the group" stays, because that is about the place. | U, I |
| E-GR-5 | A file without a known date | It never counts as "not changed for a year". | U |
| E-GR-6 | The phone's clock was set back | A reminder made "in the future" counts as due: better once too often than never. | U |
| E-GR-7 | A group that was removed is still on the way back | The list is shown, never an empty form. | UI |

## 5. Classification correctness

| ID | Trigger | Behaviour | Test |
|---|---|---|---|
| E-CLS-1 | A photo in WhatsApp `Sent/` whose "twin" in Camera is a different edit (same name, different bytes) | Not a duplicate (hash differs) → REVIEW. | U |
| E-CLS-2 | A zip partially extracted / extracted then edited | Partial → REVIEW with "N of M files found next to it". | U |
| E-CLS-3 | User-favourite photo older than 12 months | MOVE eligible only if user selects it; never pre-selected (SAFETY-10, CLS-5). | U |
| E-CLS-4 | `Pictures/Screenshots` contains photos of documents the user needs | Screenshots are REVIEW, never SAFE; grouped by month with preview. | U |
| E-CLS-5 | Folder named like a known junk folder but contains user data (e.g. user's own `temp/` with documents) | Junk rules match on known parents/patterns only; `*.tmp` only by extension; unknown folders → REVIEW. | U (negative fixtures) |
| E-CLS-6 | Call recordings | Always REVIEW ("may contain conversations you want to keep"), offer MOVE. | U |
| E-CLS-7 | `.trashed-*` files (another app's MediaStore trash) | SAFE "already in gallery bin", with expiry date shown; action = MediaStore delete with confirmation. Owner decision 2026-11-02: deleted for good after the clean's confirmation (not into KeepClear's trash) only when the name has Android's exact form `.trashed-<digits>-<name>` (no invisible or bidi characters); a MediaStore row is deleted for good only while it is still `IS_TRASHED` when Android is asked (else skipped as changed). Any other `.trashed`-looking name goes to the 30-day trash. A file in KeepClear's trash that came from the gallery's bin shows its original name with „מסל הגלריה” (SEC-10). | I |

## 6. UX / trust edge cases

| ID | Trigger | Behaviour |
|---|---|---|
| E-UX-1 | Nothing to clean | Say so honestly ("Your junk is under 50 MB. Not worth it.") — no fake numbers. |
| E-UX-2 | Trash would hold most of the freed space | Completion screen shows "Moved to trash: 14 GB. Space returns on 30 Nov or tap Empty now." |
| E-UX-3 | User taps "Empty now" on a MOVE item without a verified copy | Second confirmation is stronger: type-free but explicit "This is the only copy." |
| E-UX-4 | User picks Google Drive as target | Explain no read-back; copy allowed, delete disabled. |

---

## 7. Security (E-SEC) — see [threat-model.md](threat-model.md)

| ID | Trigger | Behaviour | Test |
|---|---|---|---|
| E-SEC-1 | Sidecar `originalPath` uses `../`, an absolute path elsewhere, or points into WhatsApp `Databases/` | `RestorePathValidator` rejects; entry shown as "can't restore to that location" with option to restore into `Download/KeepClear Restored/`. Nothing is written outside allowed roots. | U (fuzz) |
| E-SEC-2 | Sidecar MAC missing/invalid (reinstall, edited by another app) | Entry becomes *untrusted-recovered*; restore needs explicit confirmation showing the destination. | U |
| E-SEC-3 | Sidecar oversized (> 64 KiB), malformed, unknown version | Ignored with a log line; the trashed file is listed as "unknown item" for manual review. | U |
| E-SEC-4 | Archive with `../` / absolute / backslash / NUL entry names, or > 100k entries | Never SAFE (→ REVIEW "unusual archive"); nothing extracted. | U (crafted zips) |
| E-SEC-5 | Manifest on drive with paths escaping `KeepClear/` or invalid hashes | Lines rejected; restore offers only valid entries; MOVE deletion unaffected (uses Room). | U |
| E-RES-1 | A manifest's `src` names a place this phone never moved that file from (another phone's backup, a reinstall, an edited manifest), or another name than the backed-up file | Restored only into `Pictures/KeepClear Restored/` (D2). | U |
| E-RES-2 | A backup lists `.nomedia`, other hidden files or programs (`.apk`, `.sh`, `.exe`, …) | Never written, counted as "not restored (hidden files or apps)"; other types outside the photo/video/audio/document list go only to the restore folder (D2). | U (table) |
| E-RES-3 | The selection doesn't fit, free space can't be measured, or the phone fills up during a restore (another app) | Nothing starts unless the selection fits with max(5%, 1 GB) left free; the catalog offers the months that fit; free space is measured before each file and the restore stops cleanly at the reserve, keeping what was restored (D1). | U, UI |
| E-RES-4 | The target streams more bytes than the manifest's size for a file (hostile server) | The read stops at the manifest's size; the temporary file is removed and the file counts as damaged (D1). | U |
| E-SEC-6 | Marker file copied to a different drive | Resume refused (tree/volume identity differs). | U |
| E-SEC-7 | File swapped for a symlink or a different file between plan and action | Skipped (identity changed); symlinks moved as links, never followed. | U (fake gateway) |
| E-SEC-8 | Another app sends an intent to our service/receiver | Not exported → `SecurityException` in the sender; no action. | Robolectric |
| E-SEC-9 | PROTECTED path written as `whatsapp/DATABASES`, NFD, with zero-width chars, or under `/storage/emulated/999/` | Still PROTECTED. | U (table) |
| E-SEC-10 | Overlay app covers the confirm sheet | Touches ignored; hint "Something is covering the screen". Checked on each touch inside `SafeConfirmButton` (`FLAG_WINDOW_IS_OBSCURED` / `…PARTIALLY_OBSCURED`), because Compose dialogs are separate windows that don't inherit the activity's `filterTouchesWhenObscured` (review PR B). | UI (`ObscuredTouchTest`) |
| E-SEC-11 | An app names a file `.trashed-1-IMG_1.jpg`, `.trashed-x-IMG.jpg`, `.trashed-1-‮gpj.exe`, or puts it in `DCIM/.FileManagerRecycler/` | Only Android's exact `.trashed-<digits>-<name>` (no bidi/invisible characters) or the volume-root `.FileManagerRecycler/` counts as "already in another app's bin" and is deleted for good after the confirmation; every look-alike goes to the 30-day trash. (A file another app could rename is a file it could delete anyway; the risk is only that KeepClear makes a deletion permanent that the user might have expected in the trash.) | U (`PermanentKindsTest`, `PermanentDeleteTest`) |

## Gallery extension — accepted scope 2026-11-08

[gallery-edge-cases.md](gallery-edge-cases.md) owns E-G01…E-G32: permissions/source identity, false merges, formats, bounded compute, low space/lifecycle, selective AI/caching/global budgets and recommendation abstention. Existing E-DEL/E-MOVE/E-RES/E-PERM/E-SEC contracts still apply at handoff. Related [requirements](gallery-requirements.md), [threats](gallery-threat-model.md), [benchmarks](gallery-benchmarks.md) and [owner decisions](gallery-decisions.md) are normative. Tests are to be implemented; this addition is not a passing device report.
