<!-- SPDX-License-Identifier: GPL-3.0-or-later -->
# S16 · First personal phone candidate

Status at planning: NOT CLEARED. This is a proposed conservative pilot policy. An approved limited pilot is not a production release or a guarantee of safety. Physical-device results are gathered after admission, never presumed before it.

## Gate A · Identity and provenance

At 6004274 [app/build.gradle.kts](../../app/build.gradle.kts) can use a configured private test keystore or fall back to a committed public debug key. A public keypair cannot establish who signed an update. A test suffix separates production but does not protect one public-key test install from another. Do not recommend public-key builds for the owner's personal library.

Use a dedicated isolated pilot application ID distinct from production and existing public-key test installs, a private non-production signer and a non-debuggable pilot. Reuse approved private signing infrastructure where suitable. If absent, keep the build on synthetic emulators until owner-controlled protected signing is provisioned. No private material in Git, chat, job output or untrusted PR workflows. No silent fallback. Do not rotate an existing signer or remove installed apps to solve a conflict.

Produce evidence from the final APK: exact reviewed source commit, job URL, package ID, version, flavor, min/target SDK, actual debuggable flag, exported components, merged permissions, signer certificate SHA-256 and APK file SHA-256. Use apksigner verify --verbose --print-certs and package inspection. Compare signer to an independently trusted enrollment record. Distinguish artifact archive digest from extracted APK digest. Recheck provenance after every rebuild. [Android signing](https://developer.android.com/studio/publish/app-signing).

## Gate B · Enforced first-run limits

Implement a pilot policy below the UI. Only app-private preferences, indexes and bounded disposable caches may change. Deny personal-file writes, trash, restore, permanent delete, rename, upload, credentials, install/uninstall intents, OS mutation requests and background work. Never rely on a mutable test mode toggle alone. Use a fresh sandbox, private storage backup exclusions and no inherited jobs. Do not request all-files access on first launch. Disable real network targets and remote providers. Use synthetic content first. Clearly label simulated results. Explicitly state what a restricted pilot cannot measure.

Cross-check all entry points including deep links, notifications, pending work, stale selections, rotation and restart. Assert zero mutating gateway calls and zero outbound transfers. Verify before/after fixture inventory and content. Test mode must not be escapable by normal settings in this build. Introduce no second production action path. Keep full mutation and restore testing on isolated disposable emulator datasets.

## Gate C · Evidence before handing out a link

- Both application flavors and exact pilot variant build, automated tests, policy, lint, architecture, migration, localized screenshots, emulator launch and critical journeys green. Verify the exact pilot install and upgrade on an emulator. Check unrelated app data is untouched.
- Map [P01–P15](SAFETY_CASES.md) and [T01–T16](05-verification.md) to a test or reasoned exclusion. Explicit review of grants, logs, backups, external intents, temporary data, network and recovery. No unresolved risk of mutation, credential exposure, stale private display or data loss.
- Return GO LIMITED only with A–C satisfied. Otherwise report NO GO, concrete failing evidence, fix and next test. Never imply missing physical results already passed.

## OnePlus 10T · phone-only owner walkthrough after GO LIMITED

1. Use the verified job link and matching filename. Keep Play Protect enabled. Do not bypass warnings. Allow the intended install source only if needed, then revoke it. If an unexpected replacement prompt appears, cancel. [Play Protect](https://support.google.com/android/answer/2812853).
2. Confirm the permanent read-only pilot banner. Refuse access first. Inspect free space and scope. Do not enter backup credentials. Use the built-in demo dataset before selecting any local disposable fixtures.
3. Check Quick Review, Keep, Later, Back and restart with demo files. No actual change to originals. Check missing permissions, large text, Hebrew, dark mode and TalkBack. Use two manual scans and compare like-for-like scope. A sandbox result cannot establish full-library speed.
4. Stop on unexpected permission, network, mutation prompt, warning, heat, unexplained disappearance or repeated crash. Revoke grants and force stop. Do not clear another install, downgrade schema 9, empty trash or uninstall with pending recovery data.
5. Share only redacted aggregate results. Broader access, overnight jobs, real backup and write tests require a separate later decision and disposable data. Track M-1–M-11 and gallery cases separately. An isolated pilot does not test upgrading the original package.

## Evidence form

    Candidate SHA / CI / package / version / certificate / APK digest
    Gate A, B, C | pass, fail, blocked | evidence URL | reviewer
    Device model / OS / grant / fixture count / UI language
    Task | expected | actual | screenshot redacted | defect | next action
    Decision | GO LIMITED or NO GO | remaining restrictions | owner
