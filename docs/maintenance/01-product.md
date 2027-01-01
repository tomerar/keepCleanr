<!-- SPDX-License-Identifier: GPL-3.0-or-later -->
# Product contract and review experience

Proposal for Android. The user decides every change to personal files. The first useful question is “What took space since I last looked, and which decisions would get me back to my goal?” Primary audience downloads frequently and repeatedly clears storage. Secondary audience wants to protect memories before moving them. Support people who decline broad access or never enable reminders.

## User journeys and acceptance

| ID | Entry and decision | Required result | Counterexample to test |
|---|---|---|---|
| U1 | Open Home without permissions | Show measurable device space, last successful refresh time if known, coverage and one contextual grant action. Goal optional. | Permission declined twice must leave a useful screen without another automatic prompt. |
| U2 | First successful scan | Establish baseline. Offer existing large downloads separately. Show first-seen dates as observations. | Importing 3 years of files does not create a “new today” storm. |
| U3 | Return after downloading | One Home entry opens existing REVIEW filtered to accessible unresolved changes, grouped by installers, archives, documents and other. | An APK saved under two source IDs appears once when identity is proven. |
| U4 | Inspect | Show type, size, location, age evidence, why suggested, what an action will do and whether recovery exists. Open only through existing safe preview. | A filename ending in .apk is no proof of installed state or disposability. Never launch an installer. |
| U5 | Decide | Keep this version, remind later, protect location or enter current review flow. No preselection. Closing the screen preserves pending items. | Refresh while selecting cannot transfer a selection to replacement content. |
| U6 | Finish | Report separate totals for selected potential, moved to trash, verified copies, failures and measured free space. Offer current restore path if applicable. | Moving 2 GB to same-volume trash cannot be advertised as 2 GB released. |
| U7 | Revoke access | Remove previews, names and selections from visible surfaces immediately. Explain coverage loss. Offer user-driven reconnection. | Disappearing data never creates a success message. |

## Proposed Home content, in reading order

Preserve SCAN-1/2 and Paper & Ink. Prototype a single compact row below existing action totals. Expand into current review navigation. No fourth action lane. Keep swipe and Back non-destructive.

| State | English draft | Hebrew draft |
|---|---|---|
| Ready | 5 new downloads · Review | 5 הורדות חדשות · לסקירה |
| Initial | First scan complete · View large files | הסריקה הראשונה הסתיימה · לקבצים גדולים |
| Limited | Only selected files are visible | מוצגים רק הקבצים שנבחרו |
| Stale | Refresh interrupted · Try again | הסריקה הופסקה · לנסות שוב |
| Goal reached | Enough space for your goal | יש מספיק מקום לפי היעד שבחרת |
| No changes | No changes in checked folders | אין שינויים בתיקיות שנבדקו |

Drafts require repository voice review, localized plurals including zero and two, isolated bidirectional filenames, TalkBack order, 48 dp touch targets, 200% text, 320 dp and dark theme. Show full location on demand with extension visible. Do not place filenames in notifications. Test a Hebrew name with embedded directional control characters and a misleading extension.

## Goal and ordering model

Use measured available bytes on the eligible phone volume. Reject negative, non-finite or above-capacity goals. Store integer bytes, format consistently using project units. Unknown measurement disables the gap and forecast. Compute gap = max(0, goal − available). An illustrative 30 GB goal and 10 GB available leave 20 GB. The goal is user-selected, with no default cleanup quota.

1. Exclude protected, unknown, inaccessible, pending, trashed, expired-evidence and unsupported items. Respect policy even at zero space.
2. Collapse confirmed aliases. Ambiguous overlap contributes zero to combined estimates until resolved. Never add backup bytes to immediate savings. Keep at least one valid copy wherever retention applies.
3. Apply existing classification first. Installers stay in REVIEW pending resolution of SAFE-2. Age means modified or first observed as labeled, never inferred last use. Recent arrivals appear in the inbox without urgency.
4. Within a lane order by explicit user preference, then expected eligible bytes descending, then stable key. Stop suggesting additional groups once cumulative eligible bytes meet gap. This greedy order is explainable and does not claim global optimality. Remaining items stay browsable.
5. A 6 GB archive also matching a duplicate category plus one 3 GB installer contributes at most 9 GB before retention. If only 6 GB are eligible against a 20 GB gap, show 14 GB still uncovered. Offer backup education without relaxing safety.

## Retention and trends

Proposed experiment after approval. Keep one local daily available-space sample per volume for 30 days. Replace a same-day sample rather than overweighting frequent users. Draw gaps for missing days. With at least seven distinct days in the last 14 and a span of six days, take median pairwise slope in bytes/day across valid samples. Suppress forecasts on scope or volume resets, clock rollback, flat or rising space, or conflicting recent direction. Below target show current gap. Otherwise days to target = floor((available − goal) / −slope). Label as estimate and show sample period. Example 40 GB available, 30 GB target and −2 GB/day gives about five days. Compare predictions to held-out weeks before enabling alerts. OS updates and other apps affect free space, so never attribute the trend to KeepClear.

No automatic organization on disk. Start with virtual groups. Timers create a review reminder only. A later move requires preview of source and destination, collision policy, verification and a separate decision about the original. Preserve the refusal path throughout.
