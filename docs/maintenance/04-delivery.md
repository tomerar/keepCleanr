<!-- SPDX-License-Identifier: GPL-3.0-or-later -->
# Implementation backlog, gates and rollback

Planning estimates in focused engineering days for one builder familiar with the code. These are sizing hypotheses. Re-estimate after the first green run. Excludes external review, device availability, policy decisions and elapsed background observation. Split a row into smaller PRs when needed. No release dates implied.

## Work packages in dependency order

| Package | Depends on | Files or boundaries and implementation | Exit evidence | Estimate |
|---|---|---|---|---|
| S0 | Current checkout | Reconcile main, #77, #78, #79, tasks, actual gallery work, CI and freeze. Verify existing ScanIndexRefreshTest in isolation. Record discrepancies. | Reproducible command log, status and scope decision. No product edits. | 0.5–1 |
| S1 | S0 | Extend engine/scan and core/database test fixtures. Compare prior + changes + authoritative reconciliation to independently constructed inventory. Add fake reader counters. | T01–T06 evidence and documented reproduction for any current defect. No permanent failing test on main. | 1–3 |
| S2 | S1 | ADR and explicit spec reconciliation for SCAN-3/5, coverage and installer treatment. Pure Kotlin merge and invalidation rules in engine/scan. Avoid UI/database coupling. | Property tests, deterministic replay and independent review of invariants. | 2–4 |
| S3 | S2 | Add bounded staging and scope state to core/database. Audit existing readers, migrate safely, transactional publication and startup cleanup. | T04–T09 including migration and low-disk recovery. No user-data reset. | 3–6 |
| S4 | S2 and S3 | Add per-volume adapters, metadata fallback and cancellation propagation. Connect Home foreground in internal shadow comparison, preserve trusted path. | T01–T12 in both flavors. No new permissions. Record performance separately from shadow overhead. | 3–6 |
| S5 | S4 parity and UX review | Add versioned review decisions, Downloads grouping and one Home entry, partial states and localizations. Reuse review routes. | U1–U7, T13–T15 and owner walkthrough. No new action authority. | 3–5 |
| S6 | S5 | Add optional target and aggregate history. Test a trend in shadow mode before exposing predictions. | Byte arithmetic, gaps, clock changes, no duplicate counting and a reset control. | 2–4 |
| S7 | S6, battery evidence and consent design | Optional constrained metadata job and separate digest. Reuse WorkManager patterns, preserve SpaceReminder and CheckReminder. | T16 and controlled device comparison. Disable path verified. | 2–5 |
| S8 | S5, S6 and S7 integration | Guided backup improvements, virtual organization, optional app guidance. Each needs its own risk and UX review. | Restore drill, clear separation of copy and source decisions. | Estimate after S0 |

S0–S5 total 12.5–25 focused days by addition, before review. S6–S7 add 4–9. After S1 identify if the dominant cost is metadata enumeration, the full root walk, database materialization or file content. If listing dominates, optimize provider projections, batching and cancellation first. If hashing dominates, inspect existing hash reuse. If accuracy is uncertain, keep full enumeration for that scope.

## Decisions to document before activation

- D1. Keep current gallery work isolated. The owner assigned S0–S8 end to end as a scoped exception. Continue through packages without routine approval pauses. Verify actual recent commits because status summaries can lag. Carry pending gallery tests and safety gates forward.
- D2. Recommend keeping APK/APKS in REVIEW. Reconcile SAFE-2 with current classification, tests and owner decisions before behavior changes. An installer may be the only available copy.
- D3. Prefer foreground-only until repeatability and cost are demonstrated. Later background default off. Distinguish fresh, partial, stale and unavailable. Decide acceptable freshness with the owner.
- D4. Goal optional, reminders explicit and reversible, no new telemetry. A storage target cannot override classification or authorization.
- D5. Keep the first experiment Android-only, existing modules and formatting. No new server, account, native library, model or remote analytics.

## Background design only after S6

One uniquely named periodic metadata job using the existing scheduling infrastructure. Proposed daily flexible window, battery-not-low, no network requirement for local metadata. Avoid heavy work with low available space. Weekly reconciliation only when charging and eligible. Preserve cheap free-space checks when heavy work is skipped. Coalesce foreground demand and scheduled work through the same revision guard. Start with one reader, bounded batches and a cancellation check per page. On foreground takeover discard stale staging before restarting. No continuous observer service.

A revoked grant needs user action. A transient provider error gets bounded backoff. Storage pressure, offline targets or repeated provider failures yield a visible stale state with no retry storm. Suppress duplicate alerts for unchanged unresolved sets, respect quiet hours, and prefer one weekly digest. No new personal data on the lock screen. Frequency is a hypothesis to test, not an exact scheduler promise.

## Rollout

1. Tests and read-only baseline. Keep #79 independent of documentation.
2. Debug-only shadow comparison on synthetic sources. Log aggregate mismatch counts only. No extra production scan for diagnostics.
3. Internal foreground trial, then owner device in test mode. Both flavors require explicit coverage checks.
4. Enable only when evidence and repository gates are satisfied. Keep a local fallback until the first verified upgrade and recovery drill. Background is separately gated.
5. Stop on any false removal, stale exposure, protected suggestion, integrity mismatch, unapproved permission or irreversible action. Disable the new reader and jobs, invalidate the affected checkpoint, rebuild the currently authorized scope, preserve decision and recovery records, document incident and add regression test before retry.

## S8 required delivery

- S8a. Guide the user through existing supported home backup targets over Wi-Fi. Include destination validation, capacity, conflicts, interrupted copy, verification status and a restore drill. Keep guest connections copy-only. Exercise failure before verification and loss of the target. Never delete on transfer completion.
- S8b. Add local virtual grouping rules with preview, exclusions, edit, disable, reset and explicit per-version reminders. Test overlapping rules, moves, revoked grants, time-zone change and snooze. No physical auto-moves.
- S8c. Surface existing permitted app storage facts and system management actions. When usage is unknown say so. No broad new visibility permission, automatic uninstall or fabricated inactivity. Test denied access and missing settings handlers.
- S8d. Integrate existing approved gallery review where available. Verify duplicate accounting, retention and favorite guards. Preserve separate gallery work. No new model or external service required.
- S8e. Re-run T01–T16, U1–U7, upgrade, recovery, accessibility and both flavor checks. Add regression cases for S8a–d. Produce an installable test build when supported and an evidence report with remaining physical-device checks. Keep release signing and distribution separate.

## Operating agreement

Owner chooses priorities and approves product exceptions. Architect reviews contract, risks and evidence. Opus implements one package at a time and reports the exact head. Keep open work separate. No merge on a stale green run. Each implementation PR links requirement IDs, lists user-visible changes, scope and failure behavior, migration and fallback, commands with outcomes, unresolved review threads and phone-only checklist. Update progress only for outcomes actually verified.
