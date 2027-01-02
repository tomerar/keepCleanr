<!-- SPDX-License-Identifier: GPL-3.0-or-later -->
# From research to working software

Snapshot 2027-01-02. [Research](../research/storage-maintenance-plan.md) and [incremental design](../research/storage-maintenance-deltas.md) reached main via [#78](https://github.com/tomerar/keepCleanr/pull/78). At this snapshot 12 of 12 implementation PRs were open, zero of 12 merged. [Candidate f09282c](https://github.com/tomerar/keepCleanr/tree/f09282c05dce24141427cbfdb61a5f63a4acae13) includes all twelve. Its [implementation record](https://github.com/tomerar/keepCleanr/blob/f09282c05dce24141427cbfdb61a5f63a4acae13/docs/maintenance/IMPLEMENTATION_STATUS.md) and [verification record](https://github.com/tomerar/keepCleanr/blob/f09282c05dce24141427cbfdb61a5f63a4acae13/docs/verification/maintenance-2027-01-01.md) are pinned for audit. [Test build 297](https://github.com/tomerar/keepCleanr/actions/runs/53210412014) is a branch build. No physical-device pass is recorded.

## What the research delivered

| Need and reference | Candidate implementation | What must still be demonstrated |
|---|---|---|
| Maintain an accurate inventory after interruptions, inspired by Syncthing reconciliation | S0–4, #80–83. Per-volume changes, membership pass, Room 8→9 staging and foreground integration | T01–T12. Verify process death and upgrade with populated records. Compare independent scans on device. |
| Avoid repeatedly clearing Downloads by hand, with resumable review like Sift | S5, #84. Pending versions, Keep, Later, protection and review routing | U1–U7. Verify two real downloads in FOSS. Check Play access to third-party installers separately. No universal APK coverage claim. |
| Stay above a personal free-space goal, inspired by disk usage tools | S6, #85. Goal, gap, 30-day history, conditional trend | T14. Check estimates against later observations, demonstrate no double counting and no savings attributed to same-volume trash. |
| Low-interruption maintenance, informed by SD Maid SE | S7, #86. Charging-only optional metadata refresh and weekly summary | T16. Concurrency, disable, restart, OxygenOS and battery. Both opt-ins remain off by default. |
| Home backup and recovery, informed by LocalSend and Immich | S8a, #87. Guided existing targets and sample restore | Test authenticated LAN disconnect and recovery with synthetic files. Up to three successful samples cannot certify a whole backup. |
| Organization without moving originals, inspired by organize | S8b, #88. Virtual groups, exclusions and version reminders | Verify overlapping groups, reboot, snooze expiry and replacement. Rename may surface an item again. |
| Unused apps without invented usage data | S8c, #89. App storage guidance and unknown-use handling | Verify denied usage access and unavailable system settings. No automatic uninstall. |
| Photos and duplicates, inspired by Aves and Czkawka | S8d, #90. Existing gallery entry and timing fix | Partial. All-files gallery reader and device-wide exact duplicate coverage remain open. Preserve #77 separately. Similarity never authorizes deletion. |
| Confident delivery | S8e, #91. Regression record, help and test build | Final main SHA, integrated CI, phone checks M-1–M-11, large text and TalkBack. |

## Merge ledger

Each link is live. Candidate SHAs are historical references. A changed head needs a fresh review.

| Work | PR | Candidate | Main at snapshot |
|---|---|---|---|
| S0–1 | [#80](https://github.com/tomerar/keepCleanr/pull/80) | d01db42 | Pending |
| S2 | [#81](https://github.com/tomerar/keepCleanr/pull/81) | c32bf81 | Pending |
| S3 | [#82](https://github.com/tomerar/keepCleanr/pull/82) | a40002c | Pending |
| S4 | [#83](https://github.com/tomerar/keepCleanr/pull/83) | 4aff1fb | Pending |
| S5 | [#84](https://github.com/tomerar/keepCleanr/pull/84) | aabfb5e | Pending |
| S6 | [#85](https://github.com/tomerar/keepCleanr/pull/85) | 96a22b1 | Pending |
| S7 | [#86](https://github.com/tomerar/keepCleanr/pull/86) | e13568c | Pending |
| S8a | [#87](https://github.com/tomerar/keepCleanr/pull/87) | de2f972 | Pending |
| S8b | [#88](https://github.com/tomerar/keepCleanr/pull/88) | 651350f | Pending |
| S8c | [#89](https://github.com/tomerar/keepCleanr/pull/89) | 1f5fbda | Pending |
| S8d | [#90](https://github.com/tomerar/keepCleanr/pull/90) | 32c2f3c | Pending |
| S8e | [#91](https://github.com/tomerar/keepCleanr/pull/91) | f09282c | Pending |

## Reporting contract

Opus owns the live ledger. After each accepted merge replace Pending with the merge SHA and evidence link in the working copy. Publish the updated table in the next documentation change and reconcile against GitHub before resuming. Keep source, CI, merged, phone and released states separate. Track blocked cases with reason, next action and responsible person. Use a dated entry with this format.

    Date | main SHA | integrated PRs / 12 | CI URL | test APK SHA and URL
    M-1 through M-11 | device and OS | pass / fail / not run | evidence
    Remaining research gap | user impact | next PR | acceptance test

Count only #80–91 in the denominator. #79 is a duplicate test candidate, #77 is independent gallery work. Report S9 separately. A successful CI run does not measure device speed, battery use or user benefit. Optional AI and physical automatic organization are outside this delivery.
