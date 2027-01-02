<!-- SPDX-License-Identifier: GPL-3.0-or-later -->
# Opus full implementation assignment

```text
OWNER UPDATE 2027-01-02. Read docs/maintenance/MAIN_DELIVERY.md first.
The existing S0–S8 stack is ready for integration review. Continue from the live state.
Execute S9-HARDENING.md and maintain RESEARCH_TRACKER.md. Deliver to main.

You own end-to-end implementation of KeepClear Android in tomerar/keepCleanr.
Complete S0 through S8, including S8a–S8e. The owner supersedes the old S1-only instruction. Start now. Do not stop after planning, tests, one PR or one milestone. Continue through all feasible implementation, integration, verification, fixes and documentation. Do not ask for routine phase approval.

1. Establish a safe working baseline
Fetch origin/main, inspect status, open PRs, review threads, CI and real commit history. Preserve existing local and gallery work. Use an isolated branch or worktree. Check #77, #78 and #79 by live state. Reuse existing tests and merged work. Never assume a PR is merged or green. Avoid duplicate PRs, force pushes and destructive resets.

2. Read before editing
Read applicable AGENTS.md, CLAUDE.md, docs/maintenance/README.md, all five numbered maintenance documents and OPUS.md, docs/research/storage-maintenance-plan.md and storage-maintenance-deltas.md. Read docs/spec requirements, design, tasks, edge-cases, threat-model, gallery decisions, docs/adr, design system and progress. Check actual code against the documents. This assignment covers S0–S8 only. Preserve existing safety, privacy, gallery, CI, review and release gates. Resolve routine technical choices independently and record rationale. Escalate genuine safety conflicts while continuing independent work.

3. Execute in order with small reviewable changes
S0 — Map current modules and actual call paths, test baseline, open defects, reusable components and access by flavor. Record exact starting SHA and commands.
S1 — Verify #79 or equivalent. Build an independent oracle, sparse update fixtures, cancellation and permission-loss tests and counters for listing, opens and bytes. Reproduce defects before fixing. Continue to S2.
S2 — Implement pure incremental merge, coverage and invalidation rules. Reconcile SCAN-3/5 and SAFE-2 with owner decisions. Keep installers in REVIEW when ambiguous. Document design decisions.
S3 — Implement bounded invisible staging, scope-specific checkpoints, atomic publication, stale-writer protection, safe Room migrations and recovery. Preserve existing protections, review decisions, trash and backup evidence. Never reset user data.
S4 — Wire foreground refresh through actual adapters and Home. Handle concrete volumes, versions, generation bounds, ties, deletes, partial access, revoked grants, missing providers, direct roots and SAF fallback. Compare with full scans before enabling. Retain a safe fallback.
S5 — Deliver the real Downloads review on Home with existing review routes. Show coverage, reasons, first scan, changes, keep-this-version, protect, snooze, empty, stale, denied and recovery states. Preserve pending decisions through rescans. Support English and Hebrew, RTL, TalkBack and large text.
S6 — Deliver optional free-space goals, deduplicated opportunity totals, local bounded history, reset and trend estimates with uncertainty. Separate observed free space, potential savings, copies and trash. Suppress unreliable forecasts.
S7 — Implement independent opt-in constrained WorkManager refresh and digest. Preserve cheap existing reminders. Coalesce work, respect revocation, battery, quiet hours and low disk. Verify cancellation and reboot. Leave unproven background behavior disabled by default.
S8 — Complete all S8a–e acceptance criteria in 04-delivery.md. Include guided supported LAN backup and recovery, virtual organization with preview and reminders, permitted app guidance, safe integration with existing gallery review, full regression and test-build handoff.

4. Mandatory invariants
A patch is never a complete inventory. Absence is not proof of deletion. Revalidate scope, identity, protection, retention and permissions before any action. Abort safely on uncertainty. Never surface revoked details. Never use a scan as a user decision. No automatic deletion, move, upload or uninstall. Backup verification and source removal are separate decisions. No real personal data in tests or logs. Preserve Play/FOSS boundaries. No unrelated permissions, telemetry, cloud AI, paid service or new network protocol. Review licenses and repository policy before importing anything.

5. Verification and continuous delivery
Use the repository wrapper and declared JDK/SDK. Run focused tests, both flavors, architecture, migration, lint, string parity, UI and accessibility checks, ./gradlew ciCheck and applicable emulator tests serially. Execute U1–U7, T01–T16 and S8 failure drills. Measure cold, warm and sparse scans against comparable fixtures. Report SCAN-4 and SCAN-5 separately. Never invent results.
Keep commits small. Follow repository PR policy. Use stacked branches if review is pending and safe to proceed. Fix regressions and review findings, verify CI at the exact head. Merge #80–#91 and scoped S9 PRs into main following MAIN_DELIVERY.md. Do not publish releases or bypass required gates. Keep working on independent packages during external waits.
Maintain a durable progress record under docs/maintenance with status per package, SHA, PR, changed files, tests, actual results, blockers, rollback and next action. Update relevant specs and ADRs as behavior changes. Resume from that record after context limits. Do not confuse implemented, tested, merged and device-verified.
Finish with a Hebrew report covering all S0–S8 outcomes, PRs and commits, actual measurements, remaining risks, installable test artifact if available, rollback and a phone-only OnePlus 10T checklist. If blocked, state exactly what remains and why after exhausting safe alternatives. Never claim complete while mandatory work remains.
```
