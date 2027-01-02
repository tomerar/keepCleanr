# Changelog

All notable changes to KeepClear are documented here. Format: [Keep a Changelog](https://keepachangelog.com/en/1.1.0/). Versioning: [SemVer](https://semver.org/) (see [ADR 0009](docs/adr/0009-signing-and-release.md)).

## [Unreleased]

### Documentation
- Add a developer-only on-device gallery evaluation harness (instrumentation test, never in the app) that runs the real still-image pipeline over a developer's local corpus and writes the scorer's inputs and an aggregate timing/memory report with opaque IDs only, a read-only candidate-stage hook in the engine, and an adb runbook. Record G2 honestly: tooling ready, evaluation blocked (no consented labelled corpus or physical devices, nothing measured); G3 not started because its prerequisites are unmet.
- Add a developer-only offline gallery evaluation scorer and synthetic counterexample tests. No real-image benchmark results are claimed.
- Adopt the owner's 2026-11-08 gallery scope: zero additional payment, on-device-only similar/duplicate grouping, deterministic-first selective local AI, incremental reuse and reasoned keeper advice. Add requirements/architecture/accepted ADR policies, edge/threat/test/benchmark/phase annexes, source evidence and a complete builder handoff; link them from the main specs and record G1a as the next unimplemented milestone. No application feature, ML dependency, runtime approval or measured device result is included in this documentation change.

### Fixed
- Backup to a computer at home: after the Wi-Fi dropped in the middle of a file, "Continue" could stop again with an unexpected error for some minutes. It goes on at once now (maintenance S13c).
- Backup to a computer at home: KeepClear could see an old list of a folder's files for a moment. It always asks the computer now (maintenance S13c).
- A paused backup to a computer at home or a Nextcloud spoke of a USB drive. It now names the place and says what is wrong: it can't be reached, it is full, or it no longer lets KeepClear in (maintenance S13c).
- Restoring from a computer at home or a Nextcloud no longer writes anything there (maintenance S13c).
- A backup on a locked or read-only drive can be restored. KeepClear no longer writes anything to a drive that you only restore from (maintenance S13b).
- Help said that on a new phone files go back to their old folders. They go to Pictures › KeepClear Restored, and it says so now. It also said that files left in the trash are lost when KeepClear is removed; installed again, KeepClear finds them (maintenance S13b).
- "Allow access" and the switches for notifications no longer seem broken after Android stopped asking. KeepClear says what is missing and offers Android's settings (maintenance S11c).
- A phone without Android's screen for All files access gets the nearest one that exists, instead of an error that closes the app (maintenance S11c).
- A copy confirmed for the trash stays when a scan that ends at that moment no longer finds the other one. This goes for exact copies, a messenger's "Sent" files and unpacked archives (maintenance S10c).
- A second name of the same file no longer counts as the copy that stays when a duplicate is removed (maintenance S10c).
- On a narrow screen with the largest text, the Trash button could cut its size ("258M" for 258 MB). It now shows the word alone there; TalkBack still says the size.
- "Continue" tapped right after Pause no longer leaves the backup paused again: the run that was ending could stop the new one (maintenance S9).
- The daily check no longer gets in the way of a scan you started, and two checks never run at the same time (maintenance S9).
- A weekly summary leaves the notification shade when it is no longer true: after you open the new downloads, turn summaries off or take access back (maintenance S9).
- Similar photos: "Compare again" tapped at the very moment a comparison ends is no longer lost (maintenance S8d).
- Apps that Android has no record of are no longer listed as "Not opened in about 6 months". They have their own list, without a suggestion to remove them (maintenance S8c).
- A button that opens a screen of Android or another app says so when the phone doesn't have that screen, instead of doing nothing (maintenance S8c).
- Stopping a restore in the middle no longer leaves an unfinished file among the photos (maintenance S8a).
- Scans: when Android's media index can't answer, or a folder fails to open, the result is now marked incomplete instead of looking like an empty phone, a favourite is never offered under "Clean now" because its flag couldn't be read, and a failing media index no longer ends the scan (maintenance S1).
- Privacy: after you take a permission back, names, previews and selections found with it leave the screen as soon as you return to KeepClear. The same happens when you take single photos out of "Selected photos" (maintenance U7).

### Changed
- Setting up a computer at home asks for four things instead of seven, and takes the whole address of the shared folder as the computer shows it (maintenance S13c).
- "Free space goal" is called "Free space" now, and its suggestions show without a goal too (maintenance S12).
- Settings is in groups, and a whole row is its switch. What is chosen in a row of chips has a check mark. Apps are shorter rows that open what each app keeps. The intro's buttons stay in one place. Places are written in words everywhere a file is shown or confirmed (maintenance S11c).
- Free space: days without a check are said in the list of days (maintenance S11c).
- Downloads is one list now. It opens on what is new; older files and what you put off are one tap away. You can search by name, show only large files or one type, and sort by date or size. Only what you see can be selected: what a filter hides leaves the selection (maintenance S11b).
- "Remind me later" shows the day before you choose it, and a decision about a download can be taken back later, on the file's own screen (maintenance S11b).
- Home says one thing at a time: how much space is free and what is missing to your goal, when KeepClear last checked and what it can see, and one next step. Everything else is a short list below. When your goal is reached, nothing is pushed (maintenance S11a).
- After you stop a scan, Home says that files may be missing until another scan ends (maintenance S11a).
- Scans are quicker and need less memory, and files that were unpacked from an archive are not read again in the next scan (maintenance S9).
- Before a duplicate goes to the trash, KeepClear reads all of it again, not only the copy that stays (maintenance S9).
- Before an archive whose files were all unpacked goes to the trash, every unpacked file is read again and compared by content, not only by size and date (maintenance S9).
- New downloads: when KeepClear sees only photos, videos and audio there, a button opens Android's own Downloads, which shows the rest (maintenance S9).
- Repeated scans read only what changed in Android's media index and save only the differences. What you see is still checked against everything that exists (maintenance S4, ADR 0016).
- Device check (test builds) compares a repeated scan with a full one and shows both times.
- Thumbnails, temp files, WhatsApp statuses older than 24 hours and OS junk now stay in "Clean now" even when they are recent (owner decision B1; rules v3). Favourites and everything else recent still go to Review.

### Added
- Help: Google Photos and KeepClear. What KeepClear can't know about it, what its own way to free up space does, and which of the two comes first (maintenance S13c).
- Restore from a backup without All files access, also in the Google Play build: into a folder you choose on the phone. Every file is checked, nothing is replaced, and KeepClear gives the access to the folder up afterwards (maintenance S13b).
- Files you choose: where KeepClear can't see documents, installers and archives, as in the Google Play build, you can pick some in Android's file picker, see how much space each one takes and look for exact copies among them. KeepClear changes nothing, doesn't read files of other apps, and forgets the list when you leave the screen (maintenance S13a).
- Suggestions: what could be done next, each with its reason, the files it is about, what to know and how much it could free. They are worked out on the phone from the last scan and from what you decided, every file counts once, and nothing is selected or deleted because of them (maintenance S12).
- What changed by kind: which kinds of files grew or shrank between two complete scans at least a week apart, only when KeepClear could see the same files on both days (maintenance S12).
- Find exact copies: files with the same content, in any folder and under any name, when you ask for it. Nothing is selected for you, the last copy can't be chosen, and both files are read again before one goes to the trash (maintenance S10c).
- Help: a topic about keeping space free: what's new in Downloads, the goal, your groups and the daily check (maintenance S8e).
- Free space goal: "What could help" also leads to the comparison of similar photos, when there are photos to compare (maintenance S8d).
- Apps: tap an app to see what takes its space and where each part can be cleared. At the end of the list there is a way to Android's own storage screen (maintenance S8c).
- Your groups: see files from all over the phone by rules you choose (kind, place, age, size, a word in the name), with a preview before you save. You can take files out of a group and be reminded about one later. A group only shows files: nothing is moved, deleted or selected (maintenance S8b).
- "Can you rely on your backup?" on the Backup tab: what is done, what comes next, and a practice restore of up to 3 files into KeepClear's own storage. It changes none of your files and frees nothing (maintenance S8a).
- Two new switches in Settings, both off: "Check once a day what's new" looks at names, sizes and dates in the background while the phone charges, and "Weekly summary" shows at most one notification a week, never at night. Neither deletes, moves or sends anything (maintenance S7, ADR 0017).
- Free space goal: if you like, say how much free space you want. KeepClear shows what is missing, what could help and what would still be missing, and never cleans anything for it. The last 30 days of free space show as a line, with an estimate only when the days really carry one. You can clear the measurements at any time (maintenance S6).
- What's new in Downloads: after a scan, Home says how many new or changed downloads wait for a decision. They are listed as installers, archives, documents and other files. You can keep a version, be reminded later, or move files to the trash in the usual way. Nothing is selected for you, files from before are never called new, and a file that changes is asked about again (maintenance S5).
- Home shows when the phone was last scanned to the end (maintenance U1).
- Find similar photos (read-only): in "Choose what to delete", compare photos that look almost the same, side by side, on the phone only. The screen says which photos it can see, shows "N of M" with Stop and Continue, never says "all photos" when some were skipped or only selected photos are visible, and marks a photo "Suggested to keep" with its reason or says there is no clear recommendation. Nothing is chosen or deleted; memories offer the existing backup. A backup, clean, free or restore pauses a running comparison, and a comparison neither starts nor continues while one runs; leaving the app stops it until Continue. Photos cleaned or kept since a comparison leave its groups.
- Add an internal gallery analysis coordinator: it works out the current photo access (none, selected photos, all photos, all files) on every check, hides cached results at once when that access changes, analyses only still images the latest scan found and that are not protected, kept, in a bin or on a backup drive, reuses unchanged results, pauses when the phone is nearly full and can be stopped and continued. Nothing in the app starts it yet.
- Add internal bounded JPEG still decoding (marker, dimension and EXIF checks before decoding; orientation applied once; progressive, CMYK, Motion Photo, multi-picture and trailing-data files skipped as unsupported) and make the guarded MediaStore read choose PNG or JPEG by content signature with explicit unsupported results. Nothing is connected to the application.
- Add an internal, private gallery feature cache (database schema 8): numeric facts only, reused only for the same source version, feature version and permission scope, bounded in size, paused when the phone is nearly full, and clearable without touching the trash, backups or kept choices. Nothing uses it yet.
- Begin an internal guarded PNG read that compares MediaStore observations before and after decoding; no application entry or action is enabled.
- Add a limited internal PNG stream decoder with byte and pixel caps, CRC validation, animated/EXIF rejection and cooperative cancellation; it is not connected to the application.
- Begin G1b with a bounded Android bitmap-to-feature primitive; no gallery UI, source access or storage changes are enabled.
- G1a internal gallery JVM engine: bounded full-digest/complete-link visual groups, versioned read-only contracts, factual keeper advice with abstention, explicit uncertainty routes and a global numeric inference-budget policy. This is test-only groundwork: no application entry, Android decoder/cache, model/runtime, network or file-action integration.
- Get one photo back (H1c): the Trash and "Restore from a backup" show pictures by month with search by name or date, restore a single file, open as sheets, say where files go, offer the newest files that fit when the phone is full, and give TalkBack actions on each picture.
- Test mode: test builds start with a banner and change no files; actions show what they would have freed. Turning it off takes Settings › Advanced and two confirmations.
- Backup drives: KeepClear reads the drive's format where Android shows it; on exFAT (and other non-FAT32) drives, files over 4 GB can be backed up. If the format can't be read, the 4 GB limit stays and the screen explains why.
- Test builds: CI publishes a signed test APK from `main` for installing on a phone (no GitHub Release).
- M10: Move to backup on a USB-C drive or SD card: pick sources and age, pre-flight checks, copy and verify in a foreground service with pause/stop and resume after unplug or app update, receipt with how to get files back, then free the verified originals into the 30-day trash.
- M9: MOVE engine (JVM): copy → hash → place → read-back verify per file, resumable after unplug or full drive, never overwrites, `SHA256SUMS` that `sha256sum -c` accepts, manifest with original paths; crash-safety property test.
- M8: Review actions: multi-select (nothing pre-selected, select a whole month), editable confirm list, delete to trash with Undo; "Move instead" placeholder.
- M7: "Clean now": byte-identical WhatsApp Sent copies, fully extracted archives and junk are found; pre-selected SAFE groups move to the trash after one confirmation, with Undo; Android cache trim with a measured result; foss-only external cache clear.
- M6: 30-day trash with restore and "Empty now" (second, delayed confirmation), signed sidecars for recovery after reinstall, daily expiry purge, Trash screen; crash-safety property test over 2,000 random kill points.
- M5: Home shows Clean now / Review / Move to backup totals and where space is; read-only browsing by category, group (month headers, thumbnails) and item, with why / what-happens texts.
- M4: deterministic classifier with a versioned rule table (WhatsApp variants, Telegram, junk, screenshots, AI images, old-phone folders, camera), keep signals, and English/Hebrew explanations for every rule.
- M3: storage scan: java.nio file gateway, MediaStore reader, read-only cancellable scanner, Room scan index with schema export and migration harness, media/all-files permission flow with plain-language explainers, scan summary on Home, low-space modes.
- M2: safety core: canonical PROTECTED-path matching (all WhatsApp variants, any volume/user root), plan guard, single-choke-point executor with re-checks, strict re-hash and dry-run; SHA-256 module.
- M1: storage abstraction (`core:storage-api`), fault-injecting in-memory fake with a gateway contract suite, owner-shaped test fixtures.
- M0 foundations: Gradle multi-module skeleton (Kotlin 2.4, AGP 9.5, Compose), `foss`/`play` flavors, placeholder Home in English and Hebrew (RTL), light/dark themes.
- CI guard rails: manifest policy (no INTERNET, restricted permissions only in `foss`, only the launcher exported, PRIVACY.md in sync), dependency allowlist, en/he string parity, ktlint, Android Lint, Konsist architecture rules, screenshot tests, Gradle dependency verification, SHA-pinned GitHub Actions.
- Research (`docs/research/`), specification (`docs/spec/`), threat model, privacy policy and ADRs 0001–0009. No app code yet.
