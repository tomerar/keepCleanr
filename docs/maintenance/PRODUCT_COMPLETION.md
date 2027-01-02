<!-- SPDX-License-Identifier: GPL-3.0-or-later -->
# KeepClear · S10–S14 delivery backlog

2027-01-02. Baseline [b602515](https://github.com/tomerar/keepCleanr/commit/b602515cc5f686bf866da37bd752ee113ed56e3d). S0–S9 reached main. The next milestone prioritizes a complete everyday experience. Existing test APK 353 excludes [#96](https://github.com/tomerar/keepCleanr/pull/96). Read [research tracker](RESEARCH_TRACKER.md), [capability matrix](FLAVOR_CAPABILITIES.md), [gallery integration](GALLERY_INTEGRATION.md) and [S11 UX](S11-UX.md). This is a backlog, not a completion report.

## Work order

Start S11a and S11b now. Prepare S10a concurrently in an isolated worktree. Keep navigation changes and gallery action changes independently reviewable. Continue independent work during phone tests. Never ship unverified delete or restore paths. Existing #80–91/S9 merge authorization does not automatically extend to #96 or new feature PRs.

| ID | Deliverable | Proof before calling it complete |
|---|---|---|
| S11a | Home storage summary and contextual action | Goal, no goal, stale scope, interrupted and healthy states. Compare old/new fixtures. |
| S11b | Downloads list, filters, search, sorting, details and return state | Find the largest accessible installer, separate new and old totals, keep/snooze, undo, refresh, revoke access. |
| S10a | Recheck #96 against current main, build a separate signed test APK with source SHA and installation guidance | G4a and G4b phone checklist on supported access mode. Never infer pass from build 353. Keep #77 separate from direct merging. |
| S10b | Read-only FOSS all-files gallery reader following existing integration design | Same accessible photos across source modes without duplicates. Cancel within one image, respect exclusions, favorites, orientation, decode errors, low memory and scope changes. |
| S10c | Broader exact duplicates, starting with images then documents, installers and video | Cross-folder synthetic corpus, aliases, hard links, missing paths, matching metadata with altered contents, last-copy protection. |
| S11c | Complete onboarding, gallery, backup, apps, history, settings and recovery flows | Accessible English/Hebrew evidence for each changed route plus cancellation, denial and recovery tests. |
| S12a | Explainable local recommendations | Deterministic ranking, abstention and overlap tests. No new action authority. |
| S12b | Change history by category, review reminders and forecast validation | Distinguish observed growth from changed visibility. Handle missing samples, clock changes, delayed jobs, repeated notifications. |
| S13a | Play selected document review | Prototype Android document picker for explicitly chosen files. No claim of automatic folder access. Revoked or temporary grants degrade safely. |
| S13b | Play restore feasibility and recovery | Test a user-chosen writable destination, collision, low space, provider interruption and cancellation. Publish a supported recovery guide wherever an implementation is infeasible. |
| S13c | LAN backup reliability and Google Photos coexistence | Investigate #36, exercise interrupted SMB and restore drills. Explain Google Photos' own free-space flow. Never infer a verified backup from account presence. |
| S14 | Release-readiness audit | Upgrade, privacy, permissions, translations, accessibility, performance, battery, recovery and physical-device evidence. No store publication in this assignment. |

## Safety-critical contracts

**Exact vs similar.** Group by size first. Optional samples can reject pairs only. Confirm exact bytes with existing proof machinery and recheck both selected item and surviving witness at execution. Collapse aliases before counting. A two-file group of identical 500 MB files contributes at most 500 MB. Keep camera memories, protected paths, favorites, backup destinations and unknown evidence outside automatic suggestions. Never label a similar image an exact duplicate. No preselection. Start read-only until protections have independent tests. Do not introduce another deletion executor.

**Ranking.** Use current accessible, eligible evidence. Hide resolved versions and active snoozes. Prioritize explicit preferences and unresolved low-risk review groups. Show the reason, uncertainty and effect separately. For a 20 GB gap with 6 GB eligible, explain the remaining 14 GB. A due reminder is never consent. No fabricated inactivity, paid AI, cloud analysis, new analytics or model downloads. Local AI stays deferred pending labeled evaluation and device budgets.

**Play and restore.** Explore selected documents in a separate adapter. Distinguish session and persistent access. Do not ask for all-files or package visibility to close feature gaps. Treat remote providers as potentially network-backed. No automatic reads of remote content. Restore to new names, protect existing data, verify restored bytes and clean up only app-owned temporary outputs. Handle missing providers without an unsafe fallback.

## Delivery discipline

Audit outstanding requirements against docs/spec and the live branch before coding. Add any uncovered gaps to the ledger with requirement, owner, risk, test and milestone. Use one small PR per coherent behavior. Record implemented, CI, merged, physical verification and released independently. Attach branch, head SHA, CI, screenshot pairs, changed permissions, migration impact, rollback, unresolved risk and next action. Update RESEARCH_TRACKER.md and IMPLEMENTATION_STATUS.md with verified facts. Do not mark skipped tests passed.

Use existing safety, review and CI gates. Keep a compatible forward repair path for schema 9. Test only with disposable fixtures. No automatic movement, uploads, deletion or uninstall. Keep heavy background work opt-in. No new release signing or distribution. Provide a Hebrew owner report with a fresh APK for the tested candidate, exactly which features it contains, and phone-only checks.
