<!-- SPDX-License-Identifier: GPL-3.0-or-later -->
# S15 · Design and implementation after S14

Start on the verified S14 candidate. Do not rebuild completed functionality. Read [research](S15-RESEARCH.md), [design system](../design/design-system.md), [UX contracts](S11-UX.md), [safety](SAFETY_CASES.md) and [device gate](S16-DEVICE.md). This is an implementation brief, not evidence that S14 has shipped.

## S15.0 · Inventory and design comparison

Record baseline SHA, both flavors, navigation graph, screenshots, existing feature flags and open defects. Trace every visible control to a working action and Back destination. Remove unsupported promises. Produce three runnable Compose previews with the same fixture and an image comparison in docs/maintenance. Do not maintain three production themes.

- A · Fast. Compact header, persistent quick review, category rows. Test urgent access.
- B · Calm assistant. Spacious storage summary, one contextual card with action, secondary Quick Review and compact categories. Default for implementation.
- C · Visual. Media previews and storage change chart. Use only synthetic imagery. Validate access denial and revocation.

Use Paper & Ink tokens. Keep one action color, subdued separators, semantic lane colors, readable numeric hierarchy, at least 48 dp targets. No fake scan animations or streak pressure. Test left and right hand. Keep frequent actions reachable near the lower edge without overlapping system gestures. Primary action stays stable during refresh. Motion only for continuity, approximately 150–250 ms when enabled, no blocking animation. Honor reduced motion and TalkBack.

## S15.1 · Home anatomy and reference fixture

Synthetic fixture: 256 GB capacity, 10 GB free, 30 GB goal. Six new downloads totaling 1.3 GB, including two installers totaling 954 MB. Older archive 2.4 GB outside new subtotal. Never bind sample values to real screens.

| Order | Hebrew draft | English draft | Tap result |
|---|---|---|---|
| 1 | מצב בדיקה · קריאה בלבד | Read-only test | Explain enabled and blocked capabilities. Only claim this if enforced. |
| 2 | 10 ג״ב פנויים מתוך 256 | 10 GB free of 256 GB | History and goal editor. Show 20 GB gap, no urgency colors. |
| 3 | הסריקה הושלמה לפני 5 דקות | Checked 5 minutes ago | Accessible scope, last success, rescan or cancel. |
| 4 | 6 הורדות חדשות לבדיקה | 6 new downloads to review | Version-aware inbox. Total means reviewable size. |
| 5 | סקירה מהירה | Quick review | Open eligible groups with zero preselection. |
| 6 | כלים נוספים | More tools | Apps, media, backup, virtual groups, trash and settings reachable. |

When attention is unnecessary use a short healthy state, no manufactured task. On limited access replace the count with the known subset and a labeled route to system Downloads. Incomplete results cannot drive actions. Permission requests appear in context with a working decline route.

## S15.2 · Two complete journeys

**Urgent.** Home → Quick review → eligible groups → details and explicit selection → consequence summary → existing executor or OS confirmation → observed result and recovery. Target 20–30 seconds to reach a confident preview for a simple fixture, never a countdown. Explain that trash may not release space now. Disallow mixed irreversible and recoverable actions in one consent. Show retained witness and location. Never label estimated bytes as released. In read-only testing stop at a simulated summary with no execution capability.

**Weekly.** Home → changes since last user decision → filters and largest first → Keep / Later / Protect / backup planning / review queue → return to exact scroll position. A swipe can reveal controls, never authorize a mutation. Provide buttons for every gesture. Use localized due dates and undo. Stop and resume freely. Zero unresolved items yields a quiet state. Target one to three minutes for the small fixture.

## S15.3 · Complete the product

| Journey | Required states and exit |
|---|---|
| First run | No grant, limited, full, refusal, settings return. Useful capacity and test mode before prompts. |
| Downloads | New, visible, later, search, sort, detail, changed file, no results. APK preview never installs. |
| Photos | Similar vs exact, zoom, unselected groups, favorite, last copy, unavailable reader. Explain why comparison is unavailable. |
| Backup | Target, capacity, transfer, pause/resume, verification, incomplete evidence, restore, conflict, disconnected. No silent original removal. |
| Apps | Known and unknown use, system handoff, return and refresh. |
| Trash | Actual provider, retention if known, restore, expired, partial failure. No permanent fallback. |
| History | No goal, reached, gap, insufficient history, clock jump. Text equivalent for chart. |
| Settings | Independent opt-ins, notifications denied, privacy explanation, diagnostics preview and reset scope. |
| Global | Loading, cancelled, offline, stale, denied, low space, process restart, interrupted consent. No stale sensitive content. |

## S15.4 · Acceptance and handoff

Use deterministic fake clocks and synthetic fixtures. Test compact 320 dp and 360 dp, large phone and tablet, font scales 1 and 2, Hebrew RTL and English, light and dark. Cover every route at default size and critical actions in all adverse configurations. Verify Back, rotation, process death, keyboard, focus, TalkBack order, mixed directional filenames, dark contrast and no hidden selections. Test contrast 4.5:1 for normal text, 3:1 for large text and meaningful controls. Pair each changed screenshot with its baseline and review, never approve goldens blindly.

Measure first usable frame, scroll jank, repeated navigation, peak memory and provider calls on equivalent builds. Changing tabs or recomposing must not launch another scan. Fail on reproducible regression without explanation and mitigation. Attach task-level results, missing evidence and rollback to each PR. Continue into S16 only with the actual integrated candidate.
