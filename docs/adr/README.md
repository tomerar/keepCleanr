# Architecture Decision Records

Short records of the big, hard-to-reverse choices. Format: Context → Decision → Consequences → Alternatives considered. Status is one of Proposed / Accepted / Superseded.

Initial ADRs were accepted with the spec on 2026-10-31; later decisions carry their own dates and amendments. Acceptance of gallery ADRs is policy/scope approval, not proof of implemented features or passed measurements.

| # | Title | Status |
|---|---|---|
| [0001](0001-kotlin-compose-native.md) | Native Kotlin + Jetpack Compose, not Flutter | Accepted |
| [0002](0002-license-gpl-3.0.md) | License: GPL-3.0-or-later | Accepted |
| [0003](0003-min-sdk.md) | minSdk 30 (Android 11), target/compile 36 | Accepted |
| [0004](0004-privilege-tiers-shizuku-optional.md) | Privilege tiers; Shizuku and root strictly optional | Accepted (Shizuku tier moved to Later, 2026-11-01) |
| [0005](0005-flavors-play-foss.md) | Two flavors: `play` and `foss` | Accepted |
| [0006](0006-own-trash.md) | Own 30-day trash; never permanent-delete user files directly | Accepted |
| [0007](0007-verify-by-hash.md) | MOVE deletes only after per-file SHA-256 verification | Accepted |
| [0008](0008-no-accessibility-no-network.md) | No AccessibilityService, no INTERNET in v1 | Accepted (0011/0012 propose amendments) |
| [0009](0009-signing-and-release.md) | Signing keys, Play App Signing, versioning, changelog, release checklist | Accepted |
| [0010](0010-mvp-folder-trash.md) | MVP uses the folder trash for every file it can reach by path (amends 0006) | Accepted for `foss` (2026-11-01) |
| [0011](0011-network-and-cloud-targets.md) | Network and cloud backup targets; server digests may free originals (amends 0008) | Accepted (Drive first, 2026-11-01) |
| [0012](0012-foss-accessibility-cache-cleaner.md) | Accessibility "Clear cache" automation: foss only, "Later", behind gates | Accepted (none in v1, 2026-11-01) |
| [0013](0013-paper-and-ink-design-system.md) | "Paper & Ink" design system on stable Material 3 (colours, fonts, no Expressive beta, dynamic colour off) | Accepted (2026-11-02) |
| [0014](0014-gallery-suggestions-and-safety.md) | Free local advisory gallery, deterministic-first, reasoned keeper advice and existing safety boundaries | Accepted by owner (2026-11-08); implementation pending |
| [0015](0015-local-model-admission.md) | Admit local AI only for a bounded ambiguous subset after quality/resource/dependency gates | Accepted policy (2026-11-08); no runtime selected |
| [0016](0016-incremental-inventory.md) | Per-source incremental inventory, atomic publishing and the review clock | Accepted for implementation under the S0–S8 assignment (2027-01-01) |
| [0017](0017-background-look.md) | Opt-in daily look while charging, and a separate weekly summary; both off by default | Accepted for implementation under the S0–S8 assignment (2027-01-01); phone cost not measured |
