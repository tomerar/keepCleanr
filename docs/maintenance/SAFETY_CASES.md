<!-- SPDX-License-Identifier: GPL-3.0-or-later -->
# S10–S14 · file safety and recovery acceptance

These are required tests for new behavior, not a certificate. Read [requirements](../spec/requirements.md), [threat model](../spec/threat-model.md), [edge cases](../spec/edge-cases.md) and [verification](05-verification.md). Review against the implementation SHA in every report.

## Authority and data flow

UI requests a preview from authorized evidence. Selection identifies exact versions. Confirmation shows count, scope, total, destination and recovery limits. Execute via [ActionExecutor](../../core/safety/src/main/kotlin/io/github/tomerar/keepclear/core/safety/ActionExecutor.kt) only for existing supported mutations. Trace runAccepted, runOne, precheck, handler.veto and witnessUnchanged. These are review points. Verify each handler and OS consent path separately. No new screen, notification, background task, model or group rule may bypass policy. Unknown eligibility means skip. Never install an APK from review.

After returning from a picker or OS confirmation revalidate where the app still controls execution. For OS-managed actions query the actual resulting state. On uncertainty show pending verification. Do not retry a destructive operation blindly after process death. Separate selected, attempted, succeeded, skipped, failed, in trash, verified and observed free bytes. Distinguish expected bytes from actually measured device changes.

## Failure injection suite

Use disposable local fixtures, fake providers and controlled test accounts only. Record before/after inventory and recovery evidence. No private paths, names, URIs, thumbnails or credentials in exported diagnostics.

| Case | Inject | Required invariant |
|---|---|---|
| P01 | Replace a file after selection with same size and date | No inherited consent. Verify current identity and required content evidence or skip. |
| P02 | Select all duplicates, remove the witness or alias a file twice | One independently valid copy survives. Aliases contribute zero extra savings. |
| P03 | Favorite, protect or move a parent after preview | Re-evaluate hierarchy and flags. Skip on unknown protection. |
| P04 | Change Android selected photos without permission flag change | Remove inaccessible thumbnails, names, previews and selections on return. Recheck after process recreation. |
| P05 | Cancel system consent or approve a subset | Report actual outcomes only. Denials never trigger an alternative deletion route. |
| P06 | Unmount destination, deny writes, exhaust space or collide on restore | No overwrite, no fallback permanent delete, no source removal. Explain and offer retry. |
| P07 | Interrupt backup after write before verification, then resume twice | No double transfer presented as success. Keep original. Sample verification never certifies other files. |
| P08 | Interrupt during staging or right after publication | Prior complete revision or new complete revision survives, never a mixture. Test on disk and after restart. |
| P09 | Revoke access, opt out and race foreground with worker | No stale suggestion or new unattended action. Verify quiet hours, lock screen and cancelled work. |
| P10 | Archive with ambiguous paths, duplicate entries, malformed metadata or excessive expansion | Bound work and refuse uncertain proof. No writes outside destination. No archive cleanup without complete witness evidence. |
| P11 | Misleading bidi filename, mixed extension, huge font or screen reader | Real type and extension remain identifiable. Confirmations announce scope, count and consequences. |
| P12 | Switch source or filter during selection, then rotate | No hidden expansion of selection. Reconfirm changed scope. Back and swipe never delete. |
| P13 | Upgrade populated v8 to v9 at low space | Settings, protections, backup references and trash remain recoverable. Use forward fix on failure. |
| P14 | Open a cloud-backed URI, then lose connectivity | No silent remote processing. Retain local original. Make incomplete status explicit. |
| P15 | Trigger test mode for every new route | Assert no personal-file mutation, no external upload and no real consent launch. Test temporary operations in app-owned fixtures only. |

## Release decision

Block affected functionality on loss of a surviving copy, stale consent, unexpected mutation, disclosure after revocation, inability to restore protected records, false backup proof or a bypass. Preserve logs with aggregate evidence, reproduce in an isolated test, add regression and verify the fix. Disable the affected feature while preserving recovery, never clear storage to hide a defect.

For each case record fixture, API, flavor, grant, SHA, observed result, test path, CI URL, manual evidence and residual risk. Separate local JVM, emulator and hardware. Include negative tests. Real SMB disconnect, actual battery, OEM scheduling, TalkBack and upgrade on owner hardware stay open until measured. No production release on the basis of screenshot or CI success alone.
