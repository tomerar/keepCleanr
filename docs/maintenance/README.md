<!-- SPDX-License-Identifier: GPL-3.0-or-later -->
# KeepClear storage maintenance program

2027-01-01 · Owner-directed S0–S8 implementation plan · Android only · Documentation only

**Builder start** — [Opus assignment](OPUS_NEXT.md) · [Source study](OSS_IMPLEMENTATION.md) · [Safety cases P01–P15](SAFETY_CASES.md) · [Hebrew layout concept](home-downloads-he.svg)

**Next work** — [Product completion S10–S14](PRODUCT_COMPLETION.md) · [Home, Downloads and UX acceptance](S11-UX.md). S0–S9 landed on main. Start with S11a/b and prepare S10a separately.

**Getting files back** — [what works in which build, and what to do by hand](../RECOVERY.md)

**Progress of S10–S14** — [status by milestone](IMPLEMENTATION_STATUS.md#s10s14) · [screens before and after](UX_BEFORE_AFTER.md)

**Earlier assignment, 2027-01-02** — [Deliver to main](MAIN_DELIVERY.md) · [Research and merge tracker](RESEARCH_TRACKER.md) · [S9 verification](S9-HARDENING.md). These instructions supersede the earlier handoff on merge authority.

**State.** S0–S8 and S9 are on main: [implementation status](IMPLEMENTATION_STATUS.md) · [performance report](PERFORMANCE_REPORT.md) · [what each build can see and do](FLAVOR_CAPABILITIES.md) · [gallery integration](GALLERY_INTEGRATION.md). Nothing was checked on a phone yet: [M-1 to M-14](../verification/maintenance-2027-01-01.md#on-the-phone-oneplus-10t-no-computer).

**Original plan.** The first deliverable is evidence about refresh correctness. The first user-facing milestone is a Downloads review that survives rescans and explains what is actually visible. The long-term outcome is more days at a user-chosen free-space goal without sacrificing personal files. Read [the Opus handoff](OPUS.md) for the complete S0–S8 assignment.

## Reading order

| Document | Owner question | Builder output |
|---|---|---|
| [01 Product](01-product.md) | What helps on a phone that keeps filling up? | U1–U7, Hebrew and English drafts, ranking, accounting and trend rules |
| [02 Engine](02-engine.md) | How can a sparse refresh remain trustworthy? | Scope and cursor protocol, data model, cancellation and migration |
| [03 Research](03-research.md) | What can Android expose and what can we reuse? | Platform matrix, upstream references, privacy and recovery tests |
| [04 Delivery](04-delivery.md) | What goes first and when do we stop? | S0–S8 dependencies, estimates, approval gates and rollback |
| [05 Verification](05-verification.md) | What proves correctness and improvement? | T01–T16, lab method, phone walkthrough and evidence record |
| [Opus](OPUS.md) | What should the builder do now? | Copyable end-to-end instructions and resumption rules |

Read alongside [repository evidence and reuse](../research/storage-maintenance-plan.md), [delta research](../research/storage-maintenance-deltas.md), [approved requirements](../spec/requirements.md), [tasks](../spec/tasks.md) and [project rules](../../CLAUDE.md).

## Baseline and authority

Reviewed main at [738eafd](https://github.com/tomerar/keepCleanr/commit/738eafd660fa74fd4accf6eb13bb29c8ce7bf1c5). At review [#77](https://github.com/tomerar/keepCleanr/pull/77) was separate open gallery work, [#78](https://github.com/tomerar/keepCleanr/pull/78) held the research and this plan, and [#79](https://github.com/tomerar/keepCleanr/pull/79) was a draft test change. Verify status before acting. Repository milestone text can lag actual implementation. The owner subsequently assigned the entire S0–S8 maintenance program to Opus. This supersedes the earlier S1 stop. This documentation change itself ships no app behavior. Track implementation and verification separately.

## Product validation before investing further

Use a small formative study with synthetic downloads. Include a frequent downloader, a cautious photo owner, a partial-access user and a low-memory device. Ask participants to find new items, keep a document, defer an installer and explain whether storage was actually released. Compare current navigation and proposed Home entry in alternating order. Record task completion, time to first confident decision, wrong selections, misunderstood permission coverage and perceived pressure. Stop if users mistake a recommendation for confirmed backup or assume invisible files were cleaned.

For a voluntary local pilot, count observed days meeting the target divided by days with valid samples, show missing days, and compare the user's own preceding period. Track repeat suggestions after Keep, interruptions, restore failures and number of decisions needed to close a gap. No telemetry service. User-reported aggregate results only. Do not optimize gross deletion volume. A successful session can end with zero changes.
