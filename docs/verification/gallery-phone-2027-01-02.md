<!-- SPDX-License-Identifier: GPL-3.0-or-later -->
# Similar photos: the test build and the phone checklist

2027-01-02 · S10a · Branch `claude/gallery-g4b-integration` ([#96](https://github.com/tomerar/keepCleanr/pull/96)), not merged. Everything below needs only the phone. **No item was run on a phone yet.**

## Which build

Use only the APK named in the description of #96: `keepclear-test-<run>-<commit>.apk`, where `<commit>` is on this branch. The test builds of `main` (353 and its neighbours) don't contain this work: there, a group of similar photos can be looked at but nothing in it can be chosen.

- **How to tell**: Settings › About shows the version; the file name of the download holds the commit. In "Find similar photos", a group of saved pictures offers a choice only in this build.
- **Signing**: the same public test key as every test build, certificate SHA-256 `d72da6cad700142bc45864c863c89a8430936c847793a640bfddd20f73769db4`. It installs as "KeepClear test" (`io.github.tomerar.keepclear.test`) and can never replace a real install.
- **Over an installed test build**: yes, in both directions between this build and the builds of `main` since #82. They have the same version code, the same key and the same database version (9). Settings, trash and backup records stay. A build older than #82 can be updated to this one, but Android must not go back to it afterwards.
- **After the checks**: installing the newest build of `main` over it takes the choice away again. Photos already moved stay in the gallery's bin.

## Before you start

1. Leave **test mode** on (the banner says so) for part 1. Nothing can be moved or deleted then.
2. Give photo access **without** "All files access". With All files access the build of #96 doesn't compare photos; it says so and counts them. A build with S10b compares them, for looking only: see part 3.
3. For part 2 use copies made for the test: take three pictures, save copies of them to an album of their own, and work only with those.

## Part 1: test mode on, nothing can change

| | Do | Expect | Result |
|---|---|---|---|
| G4a-1 | Choose what to delete › Find similar photos, with only a few photos allowed | It says it sees only the photos you picked, never "all photos". Taking photo access away and coming back empties the groups | |
| G4a-2 | Airplane mode on, compare, Stop, Continue | The count moves, and the same run goes on to the end | |
| G4a-3 | Look at a burst and at a group of saved pictures | Nothing is chosen. At most one photo is recommended to keep, with a reason; otherwise it says there is no clear recommendation. Camera photos offer only "Back up" | |
| G4a-4 | Hebrew and English, largest text, TalkBack, dark mode | Every photo is read once with its date and size; nothing is cut | |
| G4b-1 | In a group of saved pictures choose two of three, continue to the confirmation, then cancel. Do it again and confirm | The last one can't be chosen. The confirmation lists exactly the two. After confirming, the result says what *would* have happened, Android shows no dialog, and all three are still in the gallery | |
| G4b-4 | Hold the phone sideways while two photos are chosen; lock and unlock it | The same two are chosen, or nothing is; never others | |
| G4b-5 | Choose a photo, then take photo access away in Android's settings and come back | No photo, name or choice of before is on the screen | |

## Part 2: at home, test mode off, only the test copies

| | Do | Expect | Result |
|---|---|---|---|
| G4b-2 | Choose a copy, close KeepClear from the recent apps, open it again | Nothing is chosen and no confirmation comes back | |
| G4b-2b | Choose a copy, edit the one you keep in the gallery app, come back and confirm | Nothing moves; the result says a photo you kept has changed | |
| G4b-3 | Choose one copy, confirm, and in Android's dialog say **no** | The copy is still in the gallery, and the result doesn't count it | |
| G4b-3b | The same, and say yes; then Undo, and allow again | The copy goes to the gallery's bin and comes back; the kept one never moved | |
| G4b-6 | Make one photo of a group a favourite in the gallery app, scan and compare again | The favourite is in no group and can't be chosen | |

## Part 3: with All files access (a build with S10b)

| | Do | Expect | Result |
|---|---|---|---|
| S10b-1 | Compare without All files access and note the number of photos and groups. Then allow All files access, scan and compare again | The same groups of the same photos, or more when folders hold photos the gallery hides. The earlier groups are gone until the new comparison | |
| S10b-2 | Open a group | No photo can be chosen, and the screen says so. A tap shows the photo larger. Camera photos offer "Back up" | |
| S10b-3 | "See details" after the comparison | "Changed or gone" is 0 or close to it. A large number would mean that this phone reports file times differently from Android's photo library: write it down | |
| S10b-4 | Stop in the middle, then Continue | It stops at once and goes on with the same run | |

Write down for each row: passed, failed or not run, the phone, the Android version and the file name of the APK. A row that wasn't done stays empty.
