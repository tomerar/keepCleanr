<!-- SPDX-License-Identifier: GPL-3.0-or-later -->
# Getting files back

What works today, in which build, and what to do by hand where KeepClear can't. Everything in the first two tables needs only the phone. KeepClear's own help says the same in English and Hebrew (Settings › Help).

**A backup is ordinary files.** Nothing is packed or encrypted, so a backup never depends on KeepClear. On the drive or computer: `KeepClear/<phone>/<source>/<year>/<month>/<file>`, with a list of what was copied (`keepclear-manifest.jsonl`) and the checksums (`SHA256SUMS`).

## From a backup, in KeepClear

Backup tab › "Restore from a backup" › where the backup is › the months or the single photos.

| | GitHub / F-Droid, with All files access | Google Play, or without All files access |
|---|---|---|
| Where files go | Back where they were, if KeepClear moved them from there on this phone. Everything else to Pictures › KeepClear Restored | `KeepClear Restored`, inside a folder that you choose |
| From a USB drive or memory card | Yes | Yes |
| From a shared folder on a computer (SMB), Nextcloud | Yes | Yes |
| Every file is read back and compared | Yes | Yes |
| Something is already there | It stays. Equal content counts as back; otherwise the restored file gets a number | The same |
| A new phone | Everything goes to Pictures › KeepClear Restored | The same as on the old one |

Not restored by KeepClear, in any build: installers and other programs, and hidden files. Copy those by hand.

Restored files have the day of the restore as their file date. Photos keep the date inside the photo, which is what most galleries sort by.

## By hand, with the phone only

| When | How |
|---|---|
| KeepClear isn't installed, or can't open the place | Connect the drive, open Android's Files app, go to `KeepClear/<phone>/…`, choose files or folders, and copy them to the phone |
| Files should go to a memory card or another drive | The same. KeepClear restores only to the phone's own storage |
| A backup on a shared folder of a computer, without KeepClear | Any file app that opens network folders, or copy the files to a USB drive on that computer |
| One file came back as damaged, or didn't come back | Look for a second copy beside it with a number in its name: KeepClear makes one when a check finds a damaged copy. If the original is still on the phone, back it up again |

On a computer `sha256sum -c SHA256SUMS`, in the folder of the phone, checks the whole backup. Nobody needs it: "Check backup" in KeepClear does the same on the phone.

## From the trash

| When | How |
|---|---|
| Within 30 days, in KeepClear | "Trash" at the top of the screen › the file › "Restore" |
| A photo or video deleted with the Google Play build | The same, or the trash of the gallery: it is Android's own trash |
| KeepClear was uninstalled and Android was told to keep its data | Install it again. The trash is as it was |
| KeepClear was uninstalled without its data (GitHub / F-Droid) | The files are still on the phone, in the hidden folder `.KeepClearTrash` at the top of the storage, each with its own name. KeepClear, installed again with All files access, finds them and restores them to Download › KeepClear Restored: without its old data it can't be sure that the noted places are right. They don't leave by themselves after 30 days then. With a file app that shows hidden files they can also be copied by hand |
| The Google Play build was installed over the one from GitHub | The files in `.KeepClearTrash` can't be seen by the Play build. Install the GitHub build again and restore them, before the 30 days are over |

## What can't come back

- What was deleted for good: thumbnails and temporary files, which the phone makes again; what was in another app's bin; what left the trash after 30 days or with "Empty now".
- Photos whose space was freed after a backup, when the only copy, on the drive, is lost. One copy is one copy. Keep a second one of what matters.
- What Google Photos or another service shows but no backup of KeepClear holds. KeepClear doesn't know what a service really stored, and never says it does.

## What was tested

Restores run in tests on made-up files: a round trip with equal bytes, names that are taken, a full phone, access taken back, a folder removed, a drive pulled out, stopping in the middle, and lists that were tampered with (`RestoreEngineTest`, `FolderRestoreTest`, `MaintenanceS13bTest`). **No restore was run on a real phone yet** ([M-8 and M-14](verification/maintenance-2027-01-01.md#on-the-phone-oneplus-10t-no-computer)).
