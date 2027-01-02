<!-- SPDX-License-Identifier: GPL-3.0-or-later -->
# S11 · Home and Downloads first

Implementation brief for Compose. Retain [Paper & Ink](../design/design-system.md), existing routes, Hebrew voice, current safety and test mode. Snapshot b602515. This is a review of test fixtures and source, not observed user behavior.

## Evidence and design hypotheses

| Existing evidence | Cost to test | Change |
|---|---|---|
| [Hebrew Home, scrolled](../../app/src/test/screenshots/space_home_iw_light_api36.png) and HomeScreen.kt put SpaceCard after other actions | Goal context is separated from review decisions | Show goal and gap in the existing storage summary. Keep one link to history. |
| [Downloads](../../app/src/test/screenshots/downloads_iw_light_api36.png) shows 6 new files totaling 1.3 GB, then a separate older 2.4 GB file | A user may add unrelated totals or miss the largest file | Label the count by scope. Offer a size-sorted view across visible downloads with age badges. |
| Repeated rounded panels give very different actions similar weight | Too much scanning and scrolling | One featured next step, compact rows with dividers for the rest. Keep review, safe cleanup and backup totals separately reachable. |
| [Flavor evidence](FLAVOR_CAPABILITIES.md) | The user can mistake restricted visibility for an empty folder | Persistent scope line next to counts. Offer system Downloads and supported selection where appropriate. |

## S11a · Home

Preserve current navigation. Keep trash, help, settings and test-mode status accessible. Use the existing design tokens, start-aligned text, tabular storage values where supported and a single accent action. No decorative gradients, urgency scores, continuous animations or new icon library. Prefer one accessible storage bar with a text equivalent, no ring of unlabeled slices.

Vertical order, example only, unit formatting delegated to existing formatters

1. Compact app bar and test-mode indicator. Critical recovery and permission warnings precede any action.
2. **10 GB פנויים מתוך 256 GB**. Supporting text **חסרים 20 GB ליעד שבחרת**. Tap the summary to view history and edit the goal. With no goal show an optional inline link. No implied quota.
3. Last successful scan time, accessible scope, rescan or cancel. Preserve visible progress without relayout. Distinguish the last successful result from the active attempt.
4. Featured next step **6 הורדות חדשות · 1.3 GB** with **לסקירת ההורדות**. Review is the only primary action in this example. Explain that size is the total available for review. Do not claim savings.
5. Compact SAFE, REVIEW and MOVE rows with their own totals, explicit verbs and existing confirmations. Downloads can overlap REVIEW. Never sum these with the featured row. Keep virtual groups and other tools discoverable below.

Recommendation priority: recovery required → stale permission or unavailable scope → first scan → interrupted scan → unresolved downloads → existing eligible review suggestions → quiet state. When the goal is reached suppress cleanup pressure, keep pending decisions available. Do not reorder while the user is interacting. A suggestion opens a read-only preview. A scan, returning from system settings or tapping a notification must never select files.

Acceptance: on a 360 dp wide, 800 dp high test viewport at normal text the first screen shows available space, scope and one safe next step. At 320 dp / 200% permit scrolling rather than clipping. No hidden access warnings. Home to new downloads in one tap and to largest individual file preview within three. Preserve Back position after preview, rotation and process recreation. Discard selections if the evidence changed.

## S11b · Downloads

Default “New” view with count, total size, scope and latest completed scan. Provide “All accessible” for older files and “Later” for reminders. Filter by type and sort by size or newest. Search locally by name with no query history or logs. Keep older items out of the New subtotal. On partial access never say “all files”. Avoid repeated full list copies or provider queries during recomposition.

Each compact row shows safe type icon, name with visible extension, formatted size, source location on demand, and a text badge for new, changed or due. Preserve bidi isolation and extension for long names. APK example: **קובץ התקנה · 480 MB**. Explain why it appears. Never imply the installed app is obsolete. Never launch an installer.

Tap → details → Keep this version / Remind later / Protect / existing Review. Offer an accessible alternative to long press. Keep and Later support undo. Show due date before saving. Clearing a filter must not expand a prior selection. Make hidden selected rows explicit or clear them. Disable destructive actions while identity is uncertain. Return to the same position after a decision. Post-action summary separates actual free space from trash, pending operations and failures.

| State | English draft | Hebrew draft |
|---|---|---|
| Baseline | First scan complete. Review large downloads | הסריקה הראשונה הסתיימה. אפשר לבדוק הורדות גדולות |
| Partial | Only accessible media is shown | מוצגים רק קובצי מדיה שיש אליהם גישה |
| Interrupted | Scan stopped. Results may be incomplete | הסריקה הופסקה. ייתכן שחסרים פריטים |
| Empty | No new downloads in the folders checked | אין הורדות חדשות בתיקיות שנבדקו |
| Changed | The file changed. Check it again | הקובץ השתנה. כדאי לבדוק אותו שוב |
| Kept | This version will stay off the new list | הגרסה הזאת לא תופיע שוב ברשימת החדשים |

## S11c · Remaining journeys

- First run: let the user see available space before permission prompts. Explain the value of each grant in context. Decline leads to a useful limited state. No account.
- Gallery: side-by-side comparison, zoom, favorite and keeper evidence, uncertainty label, no automatic selection. Return focus to the next group. Retain the last valid copy.
- Backup: show destination, copy progress, verified count, failures and recovery. Distinguish sample restore from full verification. Source removal always a separate decision.
- Apps: disclose unknown use, separate data from cache and open system management. No claim that all shown bytes are recoverable.
- History and reminders: accessible trend values as text, missing days, next eligible check rather than promised exact time, distinct controls for refresh and digest.
- Trash: destination, remaining retention where known, restore and explicit irreversible confirmation. Never imply Android trash and app trash share retention.

## Evidence for every screen PR

Capture before and after with identical fixtures, both locales, light/dark, narrow/large text, loading, empty, denied, stale and populated. Include TalkBack ordering and action labels, 48 dp targets, keyboard focus, reduced motion, RTL arrows, numeric and mixed Hebrew filenames. Verify no filename remains after revocation. Review changed goldens individually. Keep failing assertions intact.

Test five tasks with disposable fixtures: identify free space, find largest installer, keep one version, snooze another, explain which copy remains after backup. Log aggregate success, wrong taps, time and whether users confuse potential with reclaimed bytes. Target 4/5 participants completing each unassisted and zero unsafe misunderstandings. Targets are hypotheses. Unrun sessions remain unverified.
