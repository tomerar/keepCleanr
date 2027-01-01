<!-- SPDX-License-Identifier: GPL-3.0-or-later -->
# Incremental inventory design and consistency rules

Proposed design review, not an approved ADR. Trace to SCAN-3/4/5/6, SAFETY and SEC. See [source observations](../research/storage-maintenance-deltas.md). Recheck callers at the actual implementation SHA.

## Current boundary

HomeViewModel collects scanner.scan(roots) and writes batches through ScanIndex. MediaStoreSource currently queries VOLUME_EXTERNAL and optionally filters GENERATION_MODIFIED above a single watermark. Scanner also walks roots. ScanDiff treats absence as removal. ScanIndex.finish(complete=true) can prune every row not stamped by that run. Incomplete batches can already be visible through previous(). The three tests in #79 characterize this and an explicitly wrapped transaction. They do not establish cancellation safety for a real Home scan.

**Failure example**. Marking a one-row patch complete after a 100-row baseline can discard 100 index entries. Marking it incomplete forever leaves no advancing durable checkpoint. Neither option is a production delta protocol. This concerns cached records, not physical deletion.

## Ownership and proposed interfaces

| Boundary | Responsibility | Must not do |
|---|---|---|
| core/storage-media | Resolve concrete volumes, read version and generation, expose bounded pages with cancellation and explicit errors | Treat null cursor as empty success |
| engine/scan | Pure merge and coverage decisions over supplied facts, no Android dependencies | Infer a removal from a delta or compare unrelated volume generations |
| core/database | Stage changes, check expected revision, publish visible inventory and checkpoint atomically | Hold a writer lock during storage I/O |
| app | Single coordinator for Home and future workers, lifecycle permission checks, presentation and review choices | Turn a scan result into permission to mutate a file |
| core/safety and existing executors | Live identity, protection, retention and destination checks at action time | Trust cached classification or a background decision |

Use existing types where possible. Proposed input is Full(scope, coverage, rows), Patch(scope, from, through, upserts), Unavailable(reason) or Cancelled. Outputs are Published(revision, coverage), NeedsReconcile(reason) or Aborted. Full means exhaustive over **one declared source scope**. Patch never calls global replaceStale. A successful empty full inventory requires affirmative evidence that the source is mounted, still authorized and completely enumerated.

```mermaid
flowchart TD
  A["Capture scope and revision"] --> B{"Trusted checkpoint?"}
  B -->|No| C["Enumerate authorized scope"]
  B -->|Yes| D["Read bounded changes"]
  C --> E["Stage by run and scope"]
  D --> E
  E --> F{"Complete read and stable access?"}
  F -->|No| G["Discard staging and hide revoked rows"]
  F -->|Yes| H{"Revision still current?"}
  H -->|No| I["Retry from published revision"]
  H -->|Yes| J["Publish rows and checkpoint together"]
```

## Cursor protocol

1. Serialize writers. Capture visible revision R, flavor, concrete volume, authorized root set, grant mode, provider version V and high watermark H before enumeration. Use only currently eligible phone storage. Do not expand to attached backup media. A persisted scope tag is an invalidation hint, never proof of access.
2. For first use, version mismatch, H below previous L, unknown scope, changed selection or invalid checkpoint, invalidate that scope and rebuild authorized metadata. Re-check partial visual access on resume even if the permission enum is unchanged. Where selection cannot be reliably compared, refresh the permitted set before displaying cached rows.
3. For stable MediaStore use L < GENERATION_MODIFIED ≤ H. Use deterministic order by generation then ID with keyset continuation for ties, or a single cancellable cursor consumed in bounded batches. Check provider behavior. A provider ignoring bounds needs local filtering or fallback. Do not advance to a value fetched after enumeration. Changes above H belong to a later pass.
4. Keep favorite and trash transitions, exclude pending from action eligibility, handle an item disappearing mid-read. A deleted row may have no change record. Mark the view as last observed until separate authoritative membership reconciliation. Do not claim complete equality after delta alone when deletion is possible.
5. For SAF or direct filesystem roots without reliable change tokens, enumerate permitted metadata, compare path, size, time and reliable identity evidence. Missing timestamps, coarse times or reused IDs lower confidence. Revalidate before action. A changed path can be a rename. Do not transfer protected decisions blindly. Never follow symlinks outside allowed roots.
6. Confirm access, version, scope and revision again before publishing. For provider churn preserve H and schedule bounded catch-up. If completeness is in doubt defer absence reconciliation. On cancellation propagate CancellationException, including through runCatching sites. Publish no partial state. Recheck visibility again before rendering or acting.
7. Reconcile on explicit user request, invalidation and a later approved maintenance cadence. Only remove absent membership for the exhaustively verified source. Keep an object still visible through another authorized source. A missing membership never releases bytes.

## Logical persistence proposal

| Record | Key and fields | Lifecycle |
|---|---|---|
| SourceState | source, volume, scope epoch, provider version, committed generation, revision, last full time | Invalid on scope/version change. Separate from review state. |
| Membership | source + native ID + epoch, canonical item link, metadata fingerprint, flags | Unique per source. Path alone cannot link ambiguous aliases. |
| Stage | run + source + row key, observed metadata, run status | Invisible to normal queries. Discard abandoned runs at restart. Bound disk consumption. |
| ReviewDecision | canonical ID + content version + decision type, optional due time | Keep applies to this version. Location protection is separate. |
| DailySpace | volume + local day, available bytes, sample time | Optional, aggregate only, bounded retention. |

Prefer a separate staging table and short final transaction with compare-and-set on R. Upsert changes, reconcile authorized memberships only for full runs, update review events and checkpoint, commit. If 100k-row publication exceeds budgets, evaluate immutable snapshots with pointer swap and deferred cleanup. Do not duplicate large media bodies. Multiple writers require a database revision guard even with an in-process mutex.

Before any schema PR inventory Room version, exported schemas, foreign keys, indexes, all readers of previous(), favourites(), hash caches and recovery records. Write migration fixtures from every supported version. Preserve protections, trash, verified backup manifests and user settings. Existing unscoped generations cannot seed new per-volume state. Initialize as unknown and rebuild. No destructive migration. Test disk-full rollback, interrupted upgrade, stale-stage cleanup and independent old-reader behavior. Roll back via a compatible code path or forward fix, never downgrade a live database blindly.

## Review clock

A scan updates evidence. A user decision resolves a particular version. Example: A arrives, two workers finish, A remains pending. User keeps A, unchanged A stays quiet. Same path receives B, B requires new review. An edited favorite or permission reduction immediately changes eligibility even when bytes match. Snooze expiry returns the same accessible version to pending without performing an action. Introduce no global last-open timestamp that can swallow items the user never saw.
