<!-- SPDX-License-Identifier: GPL-3.0-or-later -->
# Implementation study · decisions for S10–S14

Reviewed 2027-01-02 against b602515. This is a targeted source reading, not a runtime comparison. Preserve [earlier research and license references](../research/storage-maintenance-plan.md). No upstream code, UI assets or translations imported.

## 1 · Exact copies without trusting the cache

[Czkawka duplicate implementation](https://github.com/qarmin/czkawka/blob/a228f11891cd8c1332baf1185cc8aca108f2a2e9/czkawka_core/src/tools/duplicate/mod.rs). Inspect hash_calculation_limit, tail seek, overlap tests, hash_calculation and the separate prehash-cache threshold. The prehash buffer is 4 KiB. Matching head and tail does not establish equality.

For KeepClear start with the [existing gallery design](GALLERY_INTEGRATION.md). Count confirmed distinct objects by length. Skip singleton lengths. Benchmark a bounded first/last sample on seekable local sources against direct full hashing. For short files avoid overlapping reads. For slow non-seekable sources skip the sample or defer with an explanation. Hash in bounded memory with cancellation. Cache only search evidence with source identity, version and algorithm tag. Invalidate on replacement, scope change, missing identity or cache version change. A newly colliding file can require reading the old unique file too.

Before any action re-read the candidate and surviving witness through existing safety checks. Test identical ends with a different middle, same size and mtime replacement, hard links, revoked access halfway and last witness also selected. Compare bytes read and p95 on mixed sizes and true copies. Reject sampling if overall workload worsens. Do not import a native runtime for this optimization.

## 2 · Recovery tied to a real storage destination

[Aves StorageUtils.trashDirFor](https://github.com/deckerst/aves/blob/d9cf3ea321772c01a1049d02e2c6016b6e497018/android/app/src/main/kotlin/deckers/thibault/aves/storage/StorageUtils.kt) resolves a path-specific app external files directory, tries to create a trash location and returns null when unavailable. This is a failure-handling pattern. A directory existing alone does not guarantee it is writable. Do not adopt upstream path-bearing logging.

KeepClear should surface destination and recoverability before confirming. Respect the [actual flavor behavior](FLAVOR_CAPABILITIES.md). If the expected trash is missing, read-only, unexpectedly replaced or detached, skip and explain. Never fall back to permanent removal. Verify recovery after restart, mount loss and name collision. Preserve the existing trash format. A successful trash operation does not guarantee immediate free bytes.

## 3 · Events are hints

[Syncthing folder loop](https://github.com/syncthing/syncthing/blob/main/lib/model/folder.go) separately receives scanTimer and watchChan and uses watchaggregator.Aggregate. [Syncing documentation](https://docs.syncthing.net/users/syncing.html) describes batching notifications and periodic scans. This reference tracks upstream main. Repin the reviewed revision before any code reuse.

Keep the existing Android scheduling model. Do not add a resident watcher. If optional hints are later available, coalesce affected roots, deduplicate overlapping requests, retain authoritative membership reconciliation, and preserve each volume checkpoint. Simulate lost notifications, provider reset, foreground takeover and charging interruption. Verify eventual parity with an independent full inventory. Measure membership reads separately from content reads. Do not copy desktop scan intervals or propagate remote deletion.

## 4 · Review and backup patterns studied at product level

| Reference | Implementation experiment in KeepClear | Reject if |
|---|---|---|
| [Sift](https://github.com/bolgapdf/Sift) | Resume after item 3 of 10. Save a decision only for the observed version and restore scroll position. | Closing the view silently resolves the remaining seven. |
| [SD Maid SE](https://github.com/d4rken-org/sdmaid-se) | Preview which rule matched an old installer, let the user exclude it and recalculate estimates. | Age alone changes safety class. |
| [LocalSend](https://github.com/localsend/localsend) | Show a recognizable target, capacity and per-file transfer state using existing LAN targets. | A receipt enables removal before destination verification. |
| [Immich](https://github.com/immich-app/immich) | Use scoped backup selection and exception reporting. | An album badge is treated as proof for every file. |

These four are product references only. No claim of source-level audit. [Android document selection](https://developer.android.com/training/data-storage/shared/documents) permits explicit document selection subject to provider restrictions. Do not assume Download root access. Distinguish selection from recurring inventory and avoid accidental cloud reads.

## License and supply-chain decision

Use original Kotlin and current dependencies for the first pass. Czkawka core MIT, Aves BSD-3-Clause, Syncthing MPL-2.0 and SD Maid SE GPL licensing are starting points only. Review exact component, pinned commit, notices, file-level exceptions, assets, translations, model/data rights, transitive dependencies, attribution and distribution obligations before any import. Record evidence in THIRD_PARTY.md, verify checksums and measure APK impact. Unknown license means no import. Keep a behavioral reference test independent of upstream code.
