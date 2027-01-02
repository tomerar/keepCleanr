<!-- SPDX-License-Identifier: GPL-3.0-or-later -->
# S15 · What should the owner see first?

2027-01-02 · Design research for use after S14. The owner chose a storage assistant with quick cleanup. Treat 70/30 as a priority cue, never a mandated screen ratio. Baseline 6004274. Reinspect completed S14 before changing anything. [Earlier source review](OSS_IMPLEMENTATION.md) and [S11 UX](S11-UX.md) remain useful.

## Evidence and limits

Desk research across 15 references. The first eight are documented flows and store descriptions. Remaining rows use the earlier project research, including source reads for Czkawka, Aves and Syncthing. No competitor was instrumented. Vendor descriptions are product claims. Store feedback below is anecdotal. No claim about market rank, frequency, measured usability or unseen animations.

| Reference | Pattern reviewed | Decision and falsifiable test |
|---|---|---|
| [Files by Google](https://support.google.com/files/answer/9764075) | Duplicate sets identify an original. [Junk cleanup](https://support.google.com/files/answer/9713869) differs in reversibility. | Explain the surviving copy and actual destination per operation. Ask where the item will go before confirmation. |
| [Google Photos](https://support.google.com/photos/answer/6128843) | Local space release depends on backed-up photos. | Name the storage location. Ask which copy is available offline. Never infer verification of another app's library. |
| [Samsung My Files](https://www.samsung.com/in/support/mobile-devices/how-to-find-and-remove-duplicate-files-on-your-galaxy-device/) | Storage analysis leads to duplicate review. | Keep group context and location visible while selecting. Test same name in two folders. |
| [Apple Photos](https://support.apple.com/en-euro/guide/iphone/iph1978d9c23/ios) | Dedicated duplicate collection with a count at confirmation. | Show count and retained items. Never imply metadata merging if KeepClear only moves files. |
| [iPhone Storage](https://support.apple.com/en-gb/guide/iphone/iph47c931112/ios) | Capacity and options for unused apps. | Keep measured free space visible. Distinguish application removal from data clearing. |
| [Google Play archiving](https://support.google.com/googleplay/answer/15523443) | Archiving preserves app data but changes app availability. | Explain consequences before opening supported system management. Do not promise every app supports archiving. |
| [OneDrive](https://support.microsoft.com/en-us/onedrive/clean-up-space-on-your-android-device-with-onedrive) | Removing local camera copies is separate from transfer. | Separate copy, verify and free-source decisions. Simulate disconnect between them. |
| [Cleanup](https://apps.apple.com/il/app/cleanup-clean-storage-space/id1510944943) | Multiple media actions in one product. | Prefer one clear review flow. Test whether users can find batch actions without swiping. |
| [SD Maid SE](https://play.google.com/store/apps/details?id=eu.darken.sdmse) | Rule-based storage tools. | Collapse technical details behind “Why this file?”. No broad permission wall. |
| [Sift](https://github.com/bolgapdf/Sift) | Resume a media review. | Leave after three items and verify remaining decisions persist. |
| [Czkawka](https://github.com/qarmin/czkawka) | Staged duplicate detection. | Explain exact vs similar. Never equate a preview match with proof. |
| [Aves](https://github.com/deckerst/aves) | Storage-dependent trash. | Disable unsafe action when recovery destination disappears. |
| [Syncthing](https://docs.syncthing.net/users/syncing.html) | Events plus reconciliation. | Show last reliable scope if interrupted. Do not turn incomplete into “nothing new”. |
| [LocalSend](https://github.com/localsend/localsend) | Local transfer targeting. | Ask participants to identify the destination before transfer. |
| [Immich](https://github.com/immich-app/immich) | Scoped backup. | Show verified count, skipped count and recovery limits. |

Store feedback sampled from [Files](https://play.google.com/store/apps/details?id=com.google.android.apps.nbu.files) and [Cleanup](https://apps.apple.com/il/app/cleanup-clean-storage-space/id1510944943) suggests two questions worth testing: can users understand residual usage they cannot act on, and can they find batch actions? These are prompts for tests, not prevalence estimates. Do not optimize for deleting more bytes or time spent.

## Design choice

A: quick cleanup first. Fast entry for urgent users. Risks presenting estimated bytes as guaranteed.
B: assistant first with one visible Quick Review shortcut. Recommended because the owner wants prevention and immediate relief.
C: media first. Useful for a photo-heavy library. Poor default when installers dominate or gallery access is limited.

Prototype all three using the same fixture before committing navigation changes. Compare B against current S14. Keep current tabs if changing them makes key tasks slower. The four-tab hypothesis is Home / Clean / Media / Backup, with Apps under Clean, trash accessible at Home. A destination without a supported workflow must never be a dead end.

## Validation

Use five participants if available, synthetic files and counterbalanced order. Include inexperienced users and Hebrew speakers. Give no navigation hints. After five seconds ask free space, recommended next action and whether anything has already changed. Then ask for the largest installer, keep one photo, postpone another, restore a disposable item and explain which copy remains. Log only anonymous task outcomes, wrong taps, time and confidence with consent. Target at least four of five unassisted per task and zero destructive misunderstandings. Small samples guide iteration only. Keep automated checks distinct from human findings. If no participants are available, mark study unrun.

Implementation references: [Compose semantics](https://developer.android.com/develop/ui/compose/testing/semantics), [accessible defaults](https://developer.android.com/develop/ui/compose/accessibility/api-defaults), [adaptive navigation](https://developer.android.com/develop/adaptive-apps/guides/build-adaptive-navigation).
