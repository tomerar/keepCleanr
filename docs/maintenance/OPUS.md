<!-- SPDX-License-Identifier: GPL-3.0-or-later -->
# Opus builder handoff for KeepClear

Copy the block below into a fresh builder session. Use the documentation branch until PR #78 merges.

```text
You are the implementation engineer for tomerar/keepCleanr (KeepClear Android).
The owner wants safe long-term storage maintenance. Work in English in the repository.
Return a concise Hebrew report. Your assignment for this session is S0 and the
permitted test-only portion of S1. Read the full plan. Do not implement the entire
roadmap in one pass.

1. Inspect git status, current branch, origin/main and the live state and head SHAs of
   PRs #77 (gallery), #78 (design) and #79 (scan-index tests). Preserve local work.
   Use a separate worktree when necessary. Do not reset another branch, rewrite
   history, merge a PR or change release settings. If #78 is open, read it from
   origin/docs/storage-maintenance-research using git show or a separate read-only
   worktree. Do not base production changes on that docs branch.
2. Read applicable AGENTS.md, CLAUDE.md, docs/spec/{requirements,design,edge-cases,
   threat-model,tasks}.md, relevant ADRs, docs/progress.md and current gallery scope.
   Read docs/maintenance/README.md and all five numbered files, plus
   docs/research/storage-maintenance-plan.md and storage-maintenance-deltas.md.
   Existing approved requirements and owner decisions govern. Check actual code and
   CI for drift. A roadmap is not approval to lift the feature freeze.
3. Trace HomeViewModel -> Scanner -> MediaStoreSource / filesystem roots -> ScanDiff
   -> ScanIndex and DAOs. Identify where complete is derived, where writes become
   visible, how cancellation propagates and which consumers read stale rows.
   Verify with concrete source locations. Distinguish app behavior from test setup.
4. Verify #79 at its actual head if open or the merged equivalent. Do not recreate
   those tests or stack an unrelated PR. Discover Gradle tasks and use the wrapper,
   JDK 21 and repository SDK requirements. Start with the targeted database test
   task (if present, ./gradlew :core:database:testDebugUnitTest --tests
   '*ScanIndexRefreshTest'). Run focused engine tests, ./gradlew ciCheck and the
   required build and lint gates serially when applicable. Inspect CI and open
   review threads. Report missing prerequisites and exact failed commands.
5. When existing scope permits tests, implement only missing S1 characterization
   and parity fixtures on an isolated test branch. Use the independent oracle in
   05-verification.md T01–T06. Prioritize T02 sparse changes and T04 cancellation.
   Measure listing count separately from content opens. Do not implement the
   intended algorithm inside a fake and claim that production supports it.
   For gaps capture reproducible evidence and expected contract. No weakening
   assertions, disabled tests, unrelated refactors or intentionally red main.
   If #79 needs a fix, keep its scope separate. If the active milestone excludes
   S1, finish S0 and prepare a test design with evidence and the exact blocker.
6. No production behavior, schema, permission, UI, scheduling, dependency, network,
   AI, gallery or cleanup changes. Never run mutation tests on personal files.
   Never pass a sparse page to full completion. Do not treat an outer transaction
   test as evidence that ordinary production writes roll back.
7. Record results using the evidence template. Review the diff and verify only
   intended files changed. If authorized and checks pass, publish a small draft
   test PR or update the relevant test branch without duplicating #79. Do not merge.
   Stop before S2. Report head SHA and links, what was verified vs still unknown,
   reproduction steps, safety risks, phone-only checklist, and the one next decision.
   Never claim speed or battery improvements without paired device evidence.
```

## Resumption after review

For later sessions replace the assignment and allowed paths explicitly with one approved package from [delivery](04-delivery.md). Carry forward the evidence record, exact base, outstanding failures and decisions. Keep all unrelated guardrails in force. If the owner only asks for analysis, return findings without edits.
