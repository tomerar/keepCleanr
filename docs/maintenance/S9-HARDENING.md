<!-- SPDX-License-Identifier: GPL-3.0-or-later -->
# S9 engineering work and acceptance evidence

Use [the tracker](RESEARCH_TRACKER.md) and [original verification plan](05-verification.md). This is work to perform. Findings below distinguish measured observations from risks. Treat confirmed safety failures as integration blockers for affected code. Performance opportunities can proceed in parallel.

## S9.1 — Worker ownership and cancellation

[BackgroundLook.run](https://github.com/tomerar/keepCleanr/blob/f09282c05dce24141427cbfdb61a5f63a4acae13/app/src/main/kotlin/io/github/tomerar/keepclear/Maintenance.kt#L177) creates an eager async before compareAndSet. Hypothesis: a losing request can start reading before cancellation. No observed corruption. Reproduce using a controlled dispatcher and barriers before ownership, at first provider call, before publication and before summary persistence. Count active readers and successful writes. Avoid sleep-based assertions.

- Trigger two background requests together. Assert only the winning request enters the reader. Try lazy start after successful registration or equivalent serialization. Ensure the losing child is cancelled and joined.
- Interleave foreground takeover, opt-out and scheduler cancellation. Verify no abandoned worker publishes after cancellation wins, no stale notification and no invisible staging exposed. Test cancellation after commit separately. A committed revision must stay internally consistent.
- Inject provider and database failure. The next request must acquire ownership and succeed. Record deterministic regression tests and fix evidence.

## S9.2 — Performance

Candidate desktop median of three runs, 100,000 empty files. First saved pass 1.7→2.6 s, unchanged 8.5→1.7 s, peak read memory 34→61 MB. Unchanged full media rows and writes fell to zero. Membership still reads 100,000 ID/generation pairs. FOSS still walks roots and archives may be inspected again.

Repeat baseline and candidate on matched 100k, 250k and 500k fixtures where feasible. Report infeasible sizes and reasons. Include unchanged, 1% edits, rename, deletion, many equal-size files and realistic mixed archives. Compare cold and warm separately. Count metadata rows, membership pairs, walks, archive opens, content bytes, DB reads/writes, CPU, wall time, heap, peak PSS and temporary disk. Run at least five paired trials for screening and twenty for p95. Keep raw samples and fixture seed.

Profile retained rows and simultaneous collections before changes. Trial bounded batches or streamed membership comparison. Cache archive work only with reliable invalidation. Test same-size replacement, permission change and unsupported metadata. Reject any optimization causing parity loss, false removal, missed protection or unbounded growth. Retain the full fallback. Device acceptance follows SCAN-4 and SCAN-5. Write PERFORMANCE_REPORT.md with separate desktop and device tables.

## S9.3 — Upgrade and data integrity

Seed a disposable v8 DB with settings, protections, trash references and backup manifests. Upgrade to v9. Kill the process after staging, reopen from disk and verify prior committed revision, recovery records and stage cleanup. Inject disk-full and unavailable-provider failures. Compare counts and stable IDs. Test reinstall on isolated data only. Never suggest downgrading a live v9 database, clearing storage or emptying user trash as a routine rollback.

## S9.4 — Flavor coverage and gallery integration

Write FLAVOR_CAPABILITIES.md with rows for APK, APKS, PDF, ZIP, photos, video, audio, selected items and revoked access. For each flavor record grant, visibility, available action, denial UI and evidence. Test downloads from another app. Do not describe partial media access as complete Downloads coverage.

Prepare an isolated #77 integration against the actual final main tree. Inspect conflicts again. Preserve both gallery retention and maintenance changes. Run both flavors, gallery regression, timing, favorite, duplicate-accounting and selection tests. Write GALLERY_INTEGRATION.md identifying unsupported all-files paths, exact-copy scope and next acceptance cases. Keep broader gallery implementation separate from S9.

## Exit evidence

Attach failing reproduction where applicable, change explanation, passing test, head SHA, CI, remaining limits and rollback to each PR. Update IMPLEMENTATION_STATUS.md and RESEARCH_TRACKER.md. Missing device results stay explicitly unverified. No new network service, silent user actions, model, release signing change or store publication.
