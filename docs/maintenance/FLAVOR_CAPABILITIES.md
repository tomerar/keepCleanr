<!-- SPDX-License-Identifier: GPL-3.0-or-later -->
# What each build can see and do

2027-01-02 · S9.4, updated in S10c, S12 and S13 · [ADR 0005](../adr/0005-flavors-play-foss.md) decides the permissions, this page what follows from them. "Tested" means automated tests on a made-up phone in both flavors. **Nothing here was checked on a real phone yet** (M-1 to M-14).

- **FOSS** (F-Droid, GitHub): All files access, and the list of installed apps.
- **Google Play**: photos, videos and audio, plus WhatsApp's own folder when the user picks it. No All files access: Google doesn't list cleaners among its permitted uses ([research 05](../research/05-play-policy-and-flavors.md)).

FOSS without All files access behaves like the Play column, and its screens offer the switch.

## Files

"Move to trash" is always a choice of the user, one confirmation each time. In FOSS a file goes to KeepClear's 30-day trash. In Play a photo, video or sound goes to Android's own trash, and Android shows its own confirmation too.

| Kind | FOSS with All files access | Google Play | Evidence |
|---|---|---|---|
| Photos and videos | Sees all. Trash, backup, free after a checked backup | The same, with Android's confirmation | `MaintenanceS9FlavorTest`, `MaintenanceS4Test` |
| Audio | Sees all. Listed in Downloads and in the user's groups. Trash | The same, with the audio permission and Android's confirmation | `MaintenanceS9FlavorTest` |
| Downloads | Everything in the folder, and what is new since the last review | **Only photos, videos and audio in it.** The screen says so and opens Android's own Downloads (added in S9) | `MaintenanceS9FlavorTest`, `MaintenanceS5ScreensTest` |
| APK, APKS | Sees them. REVIEW, never pre-selected | **Not visible** | `MaintenanceS9FlavorTest` |
| ZIP | Sees them. SAFE only when every file in it is also in the folder beside it, by content | **Not visible** | `FactEnricherTest`, `MaintenanceS9FlavorTest` |
| PDF, documents | Sees them. REVIEW when old and in Downloads, otherwise only listed in the user's groups | **Not visible**. The user can pick some and see sizes and exact copies, nothing more (S13a) | `MaintenanceS9FlavorTest`, `MaintenanceS13aTest` |
| WhatsApp media | Sees the folder | After the user picks WhatsApp's folder in Android's picker; its own trash inside that folder | `WhatsAppFolderTest` |
| WhatsApp chats and their backups | Protected, never offered | Protected, never offered | `core:safety` |
| Exact copies under "Clean now" | A messenger's "Sent" files against the rest of the phone, by content | Only between files KeepClear can read by path, so in practice none | [Gallery](GALLERY_INTEGRATION.md) |
| "Find exact copies" (S10c) | Every kind of file it sees, from 100 KB. Trash | The photos, videos and audio it may see. The screen says so. Android's confirmation and trash | `ExactCopySearchTest`, `MaintenanceS10cScreensTest`; with Android's real library: not run |
| Hidden junk, other apps' bins, thumbnails | Sees them where Android allows | Not visible | `engine:classify` |
| `Android/data`, `Android/obb` | Not visible since Android 11, in any build | Not visible | [research 04](../research/04-android-apis.md) |

## Access that is partial, refused or taken back

| State | What the user gets | Evidence |
|---|---|---|
| Selected photos (Android 14 and later) | Only the selected ones, labelled as partial. Nothing known from an earlier, wider access stays on the screen. A photo taken out of the selection disappears at the next return to KeepClear | `MaintenanceS9FlavorTest`, `MaintenanceS4Test` |
| One of photos, videos or audio refused | The others, labelled as partial | `MaintenanceS9FlavorTest` |
| Access taken back | Nothing is shown, and a refresh that was running is thrown away. A weekly summary counted with that access is not shown (S9.1) | `MaintenanceS9FlavorTest`, `MaintenanceS9ConcurrencyTest` |
| All files access turned off (FOSS) | Falls back to the Play column. The inventory of the wider access is not used | `MaintenanceS9FlavorTest` |
| Usage access refused | App sizes and last use are "unknown", never guessed | `MaintenanceS8cTest` |
| Play build installed over FOSS | The same app id and key, so settings, trash and backup records stay. Files outside the photo library are not visible any more, and neither is KeepClear's trash on the phone's storage until FOSS is back | ADR 0005; on a phone: not run |

## Places

| Place | FOSS | Google Play | Evidence |
|---|---|---|---|
| SD card | Read as part of the phone | Its photos, videos and audio, through Android's library | `MediaReaderTest` (several volumes); on a phone: not run |
| USB drive, folder on the phone or card, as a backup place | Yes, through Android's picker | Yes, the same | `backup:target-saf` |
| SMB (home network), Nextcloud | Yes | Yes | real servers in CI, also with the network cut in the middle (S13c); with Windows or a store-bought network drive: not run (M-16) |
| Dropbox | Engine only, no screen | Engine only | ADR 0011 |
| Checking a backup, practice restore | Yes | Yes | `MaintenanceS8aTest` |
| Restoring files from a backup | Yes, to where they were. Without All files access as in Play | Yes, since S13b: into `KeepClear Restored` inside a folder the user picks in the phone's own storage. Not back to where they were: Android gives Play no way to write there | `RestoreEngineTest`, `FolderRestoreTest`, `MaintenanceS13bTest`; on a phone: not run (M-14) |
| Clear all apps' caches in one dialog | Yes | No | ADR 0005 |

## Gaps, most important first

1. **A restore in Play needs one more question and keeps less.** Done in S13b with a folder the user picks; what is left: files don't go back to their old folders, a memory card can't be the destination, and restored files get the day of the restore as their date. [How to get files back](../RECOVERY.md) says what to do by hand.
2. **Play doesn't show documents, installers or archives in Downloads.** Android offers no permission for it below All files access, and its picker refuses the Download folder itself ([research 04](../research/04-android-apis.md)). S9 adds a button to Android's own Downloads, and S13a a screen for files the user picks there. KeepClear doesn't delete picked files: a single file's access reaches no trash, and deleting for good is not an option here. Asking Google for All files access would be a new decision (ADR 0005, research 05 §8.3), not a fix.
3. **Exact copies among photos in Play**: done in S10c with "Find exact copies", through the library and without a new permission. A test covers the route with a stand-in for the library; a phone hasn't run it.

No build asks for anything it didn't ask for before S9.
