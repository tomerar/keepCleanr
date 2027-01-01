<!-- SPDX-License-Identifier: GPL-3.0-or-later -->
# Verification plan and evidence template

All cases below are planned unless linked to a recorded run at the exact SHA. Synthetic files only. Never benchmark by modifying a real personal library. Separate tests of current behavior from tests of the proposed contract.

## Oracle

Generate an independent expected map from a fixed seed and explicit operations. Do not call production diff or merge to compute expectations. Compare stable identity, source memberships, size, flags, visibility, review state and eligibility, not only counts. Compare only identical grant scopes at a stable observation point. Preserve a known absent row as unconfirmed during patch-only operation.

| ID | Fixture and stimulus | Required observation |
|---|---|---|
| T01 | Baseline keys 1..100. Replay upsert 101 twice. | 101 distinct rows. Old metadata remains. Incomplete legacy runs leave last complete generation unchanged. |
| T02 | 1..10000. Add 10001..10005, edit 11 and 12, remove 13 externally. | 10005 cached keys before absence check if no deletion hint. 10004 visible after complete reconciliation. Five arrivals and two edits. No claimed savings. |
| T03 | Two volumes both contain ID 7. First generation advances 950→951, second 3→4. | Both changes seen. A reset to 1 with new version rebuilds only affected scope. |
| T04 | Cancel after stage write, during validation and before commit. Kill and reopen a file-backed test DB. | Previous visible revision and checkpoint agree. No orphan staging exposed. Test legacy standalone batches separately from an outer transaction. |
| T05 | Deny access halfway, return null cursor, or restrict selected photos without changing permission flags. | Hidden names, no pruning of unknown coverage, no new checkpoint for failed scan. |
| T06 | Same path and size, different identity. Toggle favorite and trash on unchanged content. | Old selection and unsafe evidence invalidated. Flag change reaches UI. |
| T07 | 513 same-generation rows with page size 128. Change one above H mid-query. | No boundary loss. Later change appears on catch-up. Replayed page creates no duplicates. |
| T08 | Two writers start at R. Slow reader commits last. | Only one compare-and-set succeeds. Stale candidate cannot replace later inventory. |
| T09 | Upgrade populated DB, low disk, simulated write failure, restart. | Recovery, protection, settings and decisions survive. Unknown legacy checkpoint forces safe bootstrap. |
| T10 | Same object via SAF and MediaStore. Drop one alias, then revoke the other. | One contribution, no false deletion or stale preview. |
| T11 | 100k entries, deep path, loop, Hebrew, emoji, normalization variants, deceptive extension. | No escape or UI block. Distinct provider identities remain distinct. |
| T12 | No changes, then one file matching an older unique size. | Metadata pass opens zero unchanged bodies. Separate duplicate analysis may read necessary old candidate. Sample alone never proves equality. |
| T13 | First scan, dismiss, two refreshes, Keep, replacement, snooze expiry. | Pending survives dismiss and refresh. Decisions apply only to intended version. Expiry causes no mutation. |
| T14 | Goal above capacity, missing sample, date rollback, rising free space, same-volume trash. | Invalid input rejected, misleading projection suppressed, no false reclaimed total. |
| T15 | Preview then rename a protected parent, attach backup media or interrupt verification. | No protected selection, no source deletion, existing recovery route remains available. |
| T16 | Disable scheduled refresh mid-read, deny notifications, reboot, force battery restrictions. | No subsequent publication from cancelled work, no repeated alerts, manual access still works. |

## Lab procedure

1. Record SHA, variant, OS/API, available memory, free bytes, thermal and charging state, source, grant mode, file count, distribution and fixture seed. Use Android 11 low-memory hardware or emulator for correctness, an owner-class OnePlus 10T, Android 13 and 14+ partial access, and the latest supported API. Keep emulator performance separate.
2. Baseline and candidate use identical seed, scope, build type and provider. Run cold full scan, warm unchanged scan, sparse changes and access loss. Alternate baseline and candidate order. Record at least five paired trials for screening. For tail claims use at least 20 per condition, report raw samples, median and nearest-rank p95. Disclose cache and thermal effects.
3. Time from request to stable visible inventory and separately first useful result. Record listing rows per source, body opens, bytes read, DB writes, peak PSS, temporary DB growth, cancellations and mismatches. Separate metadata, hashing and UI work. Mark unavailable metrics unknown.
4. Existing SCAN-4 target ≤60 s for the specified owner-scale full scan excluding hashing. SCAN-5 unchanged rescan ≤10 s. Report individual runs against targets. Do not claim success from reduced body reads alone. No false removals, unauthorized mutations or stale private previews tolerated.
5. For S7 compare background-off and opt-in days with matched workload, screen time, network and charging. Repeat at least three pairs, log job count, duration, wake time and battery attribution. If noise obscures cost leave the job off. No continuous polling to collect metrics.

## Owner phone checklist

Use test mode and disposable fixtures. No computer required. Record only counts and timings.

- Open Home and note free space, coverage and last scan. Refresh twice. Verify that existing entries remain.
- Download two harmless test documents. Refresh, close without deciding, reopen. Verify that the same two remain pending if the source is accessible.
- Keep one, refresh and verify only the second remains pending. Change the first outside the app and verify the new version can return.
- Cancel a scan. Restrict permission using system settings. Return and check that inaccessible details disappear. Restore access and recheck.
- Switch to Hebrew, enlarge text, and inspect the primary action and Back. No real deletion, backup or move is required. Mark unavailable features “not built”.

## Evidence record to append per implementation PR

```text
Package / requirement IDs / base SHA / head SHA
Commands, exit codes, CI links and review thread status
Fixture seed / device / variant / grant scope / repeats
Case | expected | actual | pass / fail / blocked / not run | evidence
Cold / warm / sparse timing, rows, opens, bytes, PSS, DB growth
Privacy and migration checks / known gaps / rollback
Phone-only instructions / next permitted package / decision needed
```

Never treat a SQLite analogue, passing unit suite or successful build as proof of device speed, recovery after process death or Play approval.
