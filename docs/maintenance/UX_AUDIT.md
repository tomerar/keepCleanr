<!-- SPDX-License-Identifier: GPL-3.0-or-later -->
# UX audit of every journey (S11c)

Method: every screen was looked at as a picture drawn by the tests (Hebrew and English, light and dark, 320–360 dp, text at 100% and 200%), and its code was read for what a picture can't show: what TalkBack hears, what happens after a refusal, what a raw value looks like. This is a review by the builder. No person was watched using the app and no phone was used, so "better" below is a reasoned expectation, not a result. Before and after: [UX_BEFORE_AFTER.md](UX_BEFORE_AFTER.md).

## Found and changed

| Journey | What was wrong | For whom | Change | Requirement |
|---|---|---|---|---|
| Permissions | After two refusals Android answers by itself and shows nothing. "Allow access" then did nothing at all | Anyone who refused twice; a dead end | A sheet says what is missing and opens Android's settings on a tap | ONB-11, E-PERM-7 |
| Permissions | All files access was opened without a second choice; a phone without that screen would have closed the app | Owners of such phones | Three screens in order, and a notice if none exists | ONB-11, E-PERM-8 |
| Notifications | Two of the switches stayed off without a word when Android refused | Anyone who refused | The same sheet | ONB-11 |
| First launch | The buttons moved with the length of the text, so the second tap could miss | Everyone, one-handed use | Buttons fixed at the bottom; only the text scrolls | UI-9 |
| Choosing (Downloads, groups, backup age, language, sort, year) | A chosen chip differed by a light fill only (about 1.1:1) | Low vision, strong sunlight | Check mark and ink outline | UI-9, UI-1 |
| Backup | Three ages took three lines | Everyone | One and two | UI-9 |
| Settings | One long list of cards without headings | Everyone | Six groups with headings, which TalkBack can jump between | UI-9 |
| Settings | Text touched the switch; only the switch could be tapped | One-handed use, TalkBack | The whole row is the switch | UI-9, A11Y-1 |
| Applications | "Open app info" repeated in every row and squeezed names and sizes into half the width | Everyone, more so at 200% | One row with one action; the button is inside | REV-12 |
| Applications | "Temporary files 0B" | Everyone | Left out when there are none | UI-7 |
| Delete confirmation, one file, "always offer to clean" | Raw paths such as `/storage/emulated/0/Pictures` | Everyone | The place in words | UI-7 |
| One file | The name was only in the path; "Maybe a memory" looked like a disabled button and was read as one | Everyone, TalkBack | The name as a title; a label | UI-9 |
| Trash, restore | The search hint didn't fit in its field | Everyone | Shorter | – |
| Free space | Missing days could only be worked out from the dates | TalkBack users above all | Said in the list | SCAN-9 |
| Downloads | Install files had the icon of the Apps tab | Everyone | An icon of their own | – |
| Every sub-screen | A title in two lines of the largest text touched the edge of the bar | 200% text | A margin | A11Y-1 |

## Looked at and left as it is

| Journey | Why |
|---|---|
| Home, Downloads | Changed in S11a and S11b |
| Exact copies | New in S10c; its states were reviewed there |
| Comparing similar photos | Zoom, the favourite mark and moving to the next group belong to the gallery's own branch (S10b), which is tested apart |
| Backup | Destination, progress, the second check, problems and the receipt are separate steps with their own words. The practice restore says how many files it tried and is never called a full check. Freeing space is always a later, separate decision |
| Backup's bar at the bottom is there before anything is chosen | Owner's decision (brief H1) |
| Restore | Says where files go, that nothing is replaced, and what fits |
| Trash | Days left per item, the day the space comes back, one place for deleting for good. Other bins are never called KeepClear's trash, and no number of days is promised for them |
| Applications, totals | "Apps take 11.4 GB", never "can be freed" |
| History | Only space that was really freed is added up, and the screen says so |
| Daily check, weekly summary | "While the phone charges" and "at most once a week": conditions, never a promised hour |
| Recovery after a crash or after the phone stopped a backup | One card each, with the next step; nothing is sent |
| The top bar at 200% | Tight on purpose: the wordmark gives way to the size in the Trash chip (owner brief F3) |
| Motion | Every animation has a path without one; a test scans for it |

## Open

| Item | Why it is open |
|---|---|
| Five tasks with people (find the free space, find the largest installer, keep a version, snooze another, explain which copy stays) | Needs people and phones. Target 4 of 5 unassisted; unverified |
| TalkBack's order and words on a phone | The semantics are tested; listening to them is a phone check (M-11) |
| Android's answers after a second refusal, by version and maker | Phone check M-12 |
| A search inside Settings | Not built: six headings are enough for what is there now |
