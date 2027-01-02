<!-- SPDX-License-Identifier: GPL-3.0-or-later -->
# Opus assignment — integrate and verify main

Owner update 2027-01-02. Deliver the existing maintenance stack #80–#91 and scoped S9 fixes to main. This supersedes the earlier no-merge instruction for those changes only. No release, store submission, signing changes, bypass of repository protection or unrelated merges. #77 is a separate integration review. The target is a verified main build and an accurate [research ledger](RESEARCH_TRACKER.md).

> **Done on 2027-01-02.** All twelve pull requests are merged, in order, each with a merge commit: [ledger](RESEARCH_TRACKER.md#merge-ledger). Kept as the record of how.

## Before merging

1. Fetch origin and inspect status without destroying local changes. Read CLAUDE.md, the spec, active CI policy, OPUS.md and [S9](S9-HARDENING.md). Check live GitHub state against the ledger. Do not recreate the stack.
2. Record main SHA, exact heads, bases, mergeability, CI and review threads. Verify ancestry and diff for every PR. If a head changed, review the actual change and rerun checks. Inspect base-branch drift, especially documentation changes.
3. Rehearse integration in a disposable worktree. Compare resulting source with the tested candidate. Run required build, migration, safety, lint, architecture, localization, emulator and flavor tests. Reproduce S9.1 early. Fix any confirmed integrity or privacy defect before affected code is merged. Preserve existing required device gates. Record M-1 and M-2 as soon as a phone is available. Do not infer device results from CI.
4. Do not merge duplicate #79. Verify ScanIndexRefreshTest.kt remains present on main after #80. Record #79 as superseded only if content matches.

## Merge loop

For each number 80 through 91 in ascending order:

- Fetch current main and inspect live PR state. If merged, verify its head is in main before skipping. If closed without merge, inspect and reconcile. Never merge a child into an obsolete maintenance branch.
- Before merging the parent, preserve its head and downstream refs. After the parent lands, verify or explicitly retarget the next open PR to main. Check the incremental diff again. Avoid deleting stack branches while dependents exist.
- Use GitHub Create a merge commit to preserve ancestry, with the exact reviewed head SHA as a condition. No squash or rebase for this stack. If repository rules disallow the method, report the conflict and prepare a compatible reviewed plan without overriding protections.
- Require green applicable CI on the actual candidate and resolved review findings. Recheck after retargeting or conflict resolution. Respect branch protection and required independent approvals. Continue unrelated verification during waits.
- Confirm GitHub merged=true, fetch origin/main, verify the original head is an ancestor and record the merge SHA. On failure stop dependent merges, diagnose, fix through reviewed PRs and resume. Never reset shared history.

## After integration

Verify the final main tree contains all intended changes. Run CI on main and obtain the test APK from that exact SHA. Verify application ID, test signing identity and upgrade path. Keep test mode enabled. Provide a URL, expiry and commit. Never present build 297 as the integrated build. Deliver reviewed S9 changes through green PRs to main and repeat final checks if code changes.

Rehearse #77 separately and document remaining conflicts. Complete S9 reports. Reconcile the tracker against GitHub and publish updates on main. Report in Hebrew with actual merged count, remaining blockers, next action, CI links and device checklist. If a gate cannot be completed, preserve the last good state and continue independent work. Do not claim success while work exists only on a branch.
