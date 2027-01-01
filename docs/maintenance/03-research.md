<!-- SPDX-License-Identifier: GPL-3.0-or-later -->
# Platform evidence, reuse decisions and protection model

Research snapshot 2027-01-01. Documentation and upstream repository review. No instrumented competitor comparison, user interviews, legal clearance or hardware measurements. Recheck release policy at submission. [Earlier project audit and pinned component links](../research/storage-maintenance-plan.md) and [OSS research](../research/03-other-oss.md) complement this matrix.

## Reachability determines the product

| Environment | What to offer | Failure or denial |
|---|---|---|
| Play, Android 11+ | MediaStore within current authorization and user-selected SAF documents or eligible subfolders. Other apps’ Downloads records require SAF. The system tree picker restricts the Download root. | Say “selected downloads”. Support multi-file selection where available. Never claim every installer is visible. If persistent grants fail, keep session-only scope. |
| FOSS with all-files grant | Enumerate approved shared phone roots under repository policy. Exclude private and backup areas. | If grant is absent or revoked, reduce scope, clear affected previews and show partial coverage. Never instruct Play users to evade restrictions. |
| Android 13+ | Respect granular media permissions and notification choices separately. | A denied alert permission cannot block manual review. |
| Android 14+ selected media | Re-evaluate access on resume and provide explicit reselection. | A different selection can have the same permission flags. Hide cached details until checked. |
| Removable storage and SAF providers | Distinguish absent, read-only, slow, non-seekable and cloud-backed sources. | No implicit network reads. Backup targets stay outside phone cleanup. Unsupported provider becomes an explained partial result. |

Primary sources for implementation and review

- [Android shared media and Downloads ownership](https://developer.android.com/training/data-storage/shared/media), [SAF restrictions and persistent grants](https://developer.android.com/training/data-storage/shared/documents), [Android 11 storage changes](https://developer.android.com/about/versions/11/privacy/storage).
- [MediaStore versions and generation per volume](https://developer.android.com/reference/android/provider/MediaStore), [generation columns](https://developer.android.com/reference/android/provider/MediaStore.MediaColumns), [partial photo access](https://developer.android.com/about/versions/14/changes/partial-photo-video-access).
- [Play all-files policy](https://support.google.com/googleplay/android-developer/answer/10467955), [photo and video policy](https://support.google.com/googleplay/android-developer/answer/14115180). Preserve ADR 0005. Audit merged manifests, actual core use and store declarations independently. A technically possible permission does not establish store approval.
- [WorkManager constraints and scheduling](https://developer.android.com/develop/background-work/background-tasks/persistent/getting-started/define-work). Periodic work is inexact. The 15-minute platform minimum is inappropriate as a maintenance default.
- [Google Photos API changes](https://developers.google.com/photos/support/updates) and [Google Photos free up space](https://support.google.com/photos/answer/6128843). Library API access focused on app-created items cannot certify the entire camera roll. Offer education about Google's own flow. Never infer per-file cloud verification from a signed-in account, thumbnail or installed app.

## What to build, adapt and defer

| Reference | Hypothesis and economical experiment | Decision |
|---|---|---|
| [Files by Google](https://support.google.com/files/answer/9764075), Android | An original label helps orientation. Test whether users can explain which copy remains. | Show evidence and abstain on ambiguous originals. UX benchmark only. |
| [SD Maid SE](https://github.com/d4rken-org/sdmaid-se), Android | Rules and exclusions reduce repeated work. Compare one reason line with a category-only card. | Adopt explanations and preview. No privileged service or unattended cleaning. |
| [Aves](https://github.com/deckerst/aves), Android | Storage paths can differ by volume. Simulate an unavailable trash location. | Reuse project trash recovery and fail closed. |
| [Sift](https://github.com/bolgapdf/Sift/blob/main/README.md), iOS | Resumable cached review can shorten repeat sessions. Close after item 3 of 10 and reopen. | Preserve remaining seven decisions locally. No swipe-to-delete default. |
| [Czkawka](https://github.com/qarmin/czkawka), Linux and desktop | Size buckets then optional partial comparison can reduce full reads. Compare many equal-size different files with true duplicates. | Existing exact proof remains mandatory. Reject extra pass if slower or more bytes. |
| [Syncthing](https://docs.syncthing.net/users/syncing.html), desktop | Watchers can miss events. Drop simulated notifications and compare later reconciliation with full state. | Adopt reconciliation. No deletion propagation. |
| [LocalSend](https://github.com/localsend/localsend) and [Immich](https://github.com/immich-app/immich) | Familiar LAN destinations and selected albums may simplify onboarding. Test offline target and failed verification. | Use existing backup modules. A transfer receipt alone cannot permit source removal. |
| [Baobab](https://github.com/GNOME/baobab) and [WinDirStat](https://github.com/windirstat/windirstat) | Large folders are easy to locate on a desktop. Test top three growth contributors on a narrow screen. | Prefer accessible sorted rows before adding a treemap. |
| [organize](https://github.com/tfeldmann/organize) | Preview which files match a rule. Compare expected and actual selection before accepting. | Virtual labels and reminders only. No scripting interface. |

No code imports proposed. For any later reuse pin commit, component and file, inspect SPDX and exceptions, assets, transitive licenses and distribution requirements, document notices in THIRD_PARTY.md, verify checksums and policy checks, compare binary size and performance, then review independently. Do not extend a core library license to a GUI, translation or dataset.

## Threat and recovery checklist

| Risk | Control | Required failure test |
|---|---|---|
| Replacement between review and action | Re-resolve identity, size, location, flags, protections and current retention through existing executor. Invalidate stale confirmation. | Replace same-name same-size item after preview. No action on uncertain identity. |
| Leakage through history, logs or notifications | Local minimal data, no analytics, no content or tokens in logs, generic lock-screen wording, purge revoked previews and validate Android backup exclusions. | Search exported debug report for seeded private filename. No match. |
| Low disk during staging | Preflight available capacity, cap temporary metadata, preserve prior revision, clean stale stage on next launch. | Inject write failure after page two. Recovery does not touch user files. |
| Folder rule captures backup or memories | Apply protected paths before ranking and again at execution. No wildcard authorization. | Place a backup inside a downloads subfolder. Zero cleanup candidates from it. |
| Incomplete copy or wrong remote | Bind verified evidence to source version and destination. Follow ADR 0011 and existing target-specific verification. SMB guest stays copy-only. | Disconnect after final write before verification. Source remains. |
| Automation overreach | Independent opt-ins for space reminder, metadata refresh and digest. On disable cancel queued work and check consent before each batch and publication. | Disable mid-run, reboot and recheck. No new work or alert. |

Future LAN flow uses existing target selection, authenticated connection, capacity check, collision-safe copy, target-supported verification, restore test and separate source decision. No new protocol, account, discovery or remote deletion in the initial plan. Defer app-usage suggestions until usage visibility, permission costs and false positives have been reviewed. Prefer guided system settings. Defer AI to the existing gallery policy with synthetic evaluation, offline execution and abstention. A model cannot grant file access, prove backup or decide deletion.
