<!-- SPDX-License-Identifier: GPL-3.0-or-later -->
# Similar photos and the maintenance program

2027-01-02 · S9.4 · What was put together, what "similar photos" and "exact copies" cover today, and how photos found by walking folders are compared (S10b). [#77](https://github.com/tomerar/keepCleanr/pull/77) (G4b) is a separate work line: it is integrated on a branch of its own and **not merged by this program**.

## Where it stands

| Part | State |
|---|---|
| G4a: compare similar photos, read-only | On main (#76) |
| S8d: the entry from "What could help", and the fix of a start that got lost | #90 |
| G4b: choose photos in a group for the trash, with a keep-one guard | #77, open. Put together with main in [#96](https://github.com/tomerar/keepCleanr/pull/96), where every check passes, both emulators included; it waits for the owner's decision |
| S10b: compare photos with All files access, read-only | Built on top of #96 ([#110](https://github.com/tomerar/keepCleanr/pull/110)). Choosing them is the next step |
| Phone checks G4a-1 to G4a-4, G4b-1 to G4b-6 | Not run; [build and checklist](../verification/gallery-phone-2027-01-02.md) |

## Putting #77 together with S0–S8

Six files conflict. In every one both sides add lines at the same place, so both stay; nothing of either side was dropped.

| File | #77 adds | Maintenance adds | Result |
|---|---|---|---|
| `AppScreens.kt` (3 places) | `galleryReview` | `downloadsActions`, `spaceActions`, `fileGroups` | All four |
| `MainActivity.kt` | A scan updates what the groups may show | A scan updates the user's groups | Both effects |
| `H3HelpTest.kt` | The similar-photos topic quotes more labels | The "Keeping space free" topic is checked | Both |
| `help.xml` (English) | A comment | A topic | Both |
| `CHANGELOG.md` | One entry | Ten entries | All |
| `docs/hebrew-review.md` | Generated | Generated | Generated again |

**One conflict Git merged without a word, and wrongly.** Maintenance made "access taken back" empty the scan's summary, and the gallery answered by emptying its groups. #77 replaced that function with one that does nothing without a summary. Put together, photos of an access that is gone would have stayed on the screen, still chosen. Two smaller weaknesses were in the same place in #77 itself: an older update of the groups could finish after a newer one, and a comparison that began before a scan ended could bring that scan's older photos back. The integration branch fixes all three in `GalleryController`, and `MaintenanceS9GalleryTest` fails without each of them.

What else Git can't see, and what was checked for it:

| Question | Finding |
|---|---|
| Does a refresh that skips unchanged files still give #77 what it needs? | Yes. `sync` compares the latest summary by MediaStore key, size and time. The inventory keeps all three |
| Is a photo's generation still known when its row comes from the inventory? | Yes. The expected generation comes from the comparison's own reading, not from the scan |
| Does the background look change a comparison? | No. It writes the inventory only, and never the summary on the screen |
| Can a similar photo be counted twice as freed space? | No. Choosing changes no total, and the goal of S6 counts only what left the volume. A photo in a trash on the same volume isn't counted |
| Favourites | A favourite isn't compared. One that became a favourite later leaves its groups at the next scan, and the choke point refuses a group whose kept photo was kept or protected since |
| Access taken back | The groups and choices are emptied (the fix above), and the comparison's result is hidden (E-G02). The inventory of the earlier access isn't shown (S4) |
| Changed or deleted since it was chosen | A changed photo leaves the choice at the next scan. A kept photo that is gone is no evidence any more, so its group can't be confirmed |
| Overlap in the choke point | S9 (#94) has a duplicate and the files of an archive read again in the same file (`ActionExecutor`). The two changes are about different evidence, Git merged them without a conflict, and the tests of both pass together in both flavors |
| Photos that wait for Android's dialog | **A fault of #77, found by its review.** A photo that passed the check stayed in the list Android asks about, even when its group was refused after it. Every group is now looked at once more right before the dialog |
| An edit in the same second | MediaStore takes a file of the same size from the same second for unchanged, so its row, and KeepClear, can't tell that it was edited ([ADR 0016](../adr/0016-incremental-inventory.md)). #77's own emulator test did exactly that and failed at its last commit; it edits in a later second now, as a person would. The edited photo itself is never touched, and the chosen one is in the 30-day trash |

## What is covered today

**Similar photos.** JPEG and PNG, read through MediaStore, with limits on file size, pixels and memory. Skipped files are counted and named under "Details", and the screen never says "all photos" then.

**Photos in the FOSS build with All files access: the same ones, for looking only (S10b).** This was the largest gap, because it is the usual set-up of that build. The scan finds photos by walking folders, and each is read through its MediaStore row by the same bounded reader. Nothing in such a group can be chosen yet, the screen says so, and the link from "What could help" still doesn't show: it would lead people who want space to a screen that can't give any. A photo MediaStore doesn't know is counted as "in places KeepClear can't compare yet".

**Exact copies.** A file under a messenger's `Sent` folder, and only when a file with the same bytes is elsewhere on the phone. Both must be readable by path. Two equal photos in two albums aren't offered, and in Play none are, because nothing is read by path there.

## Design: photos found by walking folders

The scan already notes the MediaStore id of a walked file it also found there (`ScanItem.mediaId`). So no second reader for raw files is needed.

1. **Admit** a walked still image when it has a MediaStore row. *Built (S10b).* The comparison gets a *reading reference* (`ScanItem.mediaRef`: volume and id) next to the item's own reference (its path). A file without a row stays "can't compare yet", and is counted by its name's ending: MediaStore is the only one that says what a file is.
2. **Observe** through the row as today: size, time, generation, not a favourite, not in the trash. *Built (S10b).* In addition the row must lead to the walked file's path, and **the file itself is looked at too**: a real file with exactly the size, time and identity the scan saw. Otherwise the photo is skipped and counted as changed.
3. **Read** with the same bounded reader, and observe again afterwards, row and file. *Built (S10b).* No new decoder, no new limit.
4. **Act** on the path, not on the row. *Not built.* The photo goes to KeepClear's own 30-day trash like any other file there, and "Undo" is the usual one. The identity checked at the choke point is the file's own.
5. **Keep-one evidence** names the kept photos by path and file identity. *Not built.* `VisualRetention` already accepts both kinds. Until then a group with a walked photo in it offers no choice at all, nor does any other group that shares a photo with it.
6. **Key** of the cache: volume and row id as today. *Built (S10b).* A stored result also holds the file's own time and identity, so a changed file makes it worthless even when MediaStore hasn't looked again.

Two things turned out differently from the design. MediaStore keeps whole seconds and the walk milliseconds, so the row is compared by the second and the file exactly. And results are not shared when the access changes: the cache drops everything of an earlier access on purpose (GAL-12), so the photos are looked at once more.

Not in this step: files without a MediaStore row, formats other than JPEG and PNG, and any change to what is compared automatically (nothing is).

| Acceptance | State |
|---|---|
| The same made-up library gives the same groups with and without All files access | Passed: `WalkedPhotosTest`, real files through the real scanner and reader |
| A photo replaced under the same path between scan and reading is never compared on old facts | Passed: `WalkedPhotosTest`, also with the same size and date, and also while it is being read |
| The same between reading and confirmation, before anything moves | Open, with steps 4–5 |
| A file whose row says something else than the disk is skipped and counted | Passed: `WalkedPhotosTest` |
| Favourites, kept files, protected places, the trash and backup drives are refused on the walked path too | Passed: `WalkedPhotosTest` |
| Memories can't be chosen | Passed: nothing walked can be (`MaintenanceS10bTest`) |
| Killing the process at any step leaves the kept photo of every group in place | Open, with steps 4–5. Nothing acts yet |
| 20,000 photos: one at a time, nothing is opened after "Stop" | Passed with made-up readers: `GalleryCoordinatorTest`. Memory with real pictures of that number was not measured |
| On a phone: G4a-1 to G4a-4 with All files access | Not run |

Steps 1–3 and 6 are one pull request (read-only). Steps 4–5 (actions) are the next one.

## Design: exact copies anywhere

Wanted: two photos with the same bytes in two folders. The pieces exist (size, then a part, then the whole SHA-256; the witness that is read again before acting). What is missing is a rule for **which** copy may go: the camera's own is a memory and never offered, a favourite stays, and two albums of equal standing have no right answer, so the user picks. Next step: show such groups in the comparison, marked "exactly the same", with nothing chosen. Acceptance: the last copy can't be chosen, equal bytes are read again right before the move, and one file reached by two paths is never called a copy.

## Limits that stay

- Similar never means equal. A similar photo is never deleted for good and never counts as a backup.
- The thresholds were not calibrated on real photos (G2 is blocked: no labelled pictures, no test phones).
- No model, no cloud and no upload.
