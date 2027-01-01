<!-- SPDX-License-Identifier: GPL-3.0-or-later -->
# ADR 0017: An opt-in daily look, and a separate weekly summary

Status: **Accepted for implementation under the owner's S0–S8 assignment (2027-01-01)** · off by default; its cost on a phone is not measured yet

Relates to SCAN-10, SET-4, SET-5, SAFETY-1, ADR 0008 and 0016. Design input: [delivery notes, "Background design"](../maintenance/04-delivery.md).

## Context

KeepClear knows what is new in Downloads only after the user opens it. The plan proposed one constrained metadata job and a digest, each with its own consent, and said to leave the job off if its battery cost can't be shown. No phone was available while this was built, so nothing about battery, wake time or duration on a phone is known.

## Decision

1. **Two opt-ins, both off.** "Check once a day what's new" and "Weekly summary" don't depend on each other and don't turn each other on. The two reminders that exist (low space, check the backup) are untouched.
2. **The look is Home's refresh.** Same reader, same roots and exclusions, same publication rules (ADR 0016). There is no second scanner and no continuous observer. It gets no executor, no plan and no network: it can't delete, move, copy or send anything. Classification runs on names, sizes and dates; the second pass that opens files doesn't run.
3. **Only while charging.** The plan proposed "battery not low" daily and a full reading weekly while charging. Because the cost isn't measured, every look needs charging, a battery and storage that aren't low, and runs at most once a day in a six-hour window. This can be relaxed once a phone has shown what it costs.
4. **Off means off.** Turning it off cancels the schedule and ends a running look. The switch is asked again right before anything is saved. The same holds when the access changes.
5. **The user goes first.** A look doesn't start while KeepClear is on screen or a backup runs, and the user's own scan stops one that is running. What it had prepared is dropped (ADR 0016, publishing). From the moment the user asks for a scan until it has been shown, no look can start, also when KeepClear has left the screen meanwhile. A look takes its turn before its first step, so a second one never begins (S9, `RefreshTurn`).
   A count belongs to the access it was read with. When that access goes, when nothing waits any more, when the user has seen the downloads or turns summaries off, a summary still on the screen goes away.
6. **Errors.** Two more tries with growing pauses, then the next day. Home's "last checked" date doesn't move, so a stale state is visible. Missing access isn't an error and isn't retried.
7. **The summary** is a separate, tiny job every twelve hours that reads a few stored numbers. It shows at most one notification a week, never between 22:00 and 9:00 on the phone's clock, only if something came since the user last looked, only for a count made with the access there is now, and never for a count older than two weeks. It holds counts and sizes, never a name; a locked phone shows its title only.

## Consequences

- With both switches off nothing changes: no job, no read, no notification.
- A phone that is never on a charger for long isn't looked at. That is accepted until measurements exist.
- The count in the summary comes from names and dates only. Home also looks into archives, so it can show one or two fewer.
- KeepClear declares no boot receiver of its own; WorkManager keeps its schedule over a restart.

## To be measured before this may be recommended or turned on by default

Three pairs of days with and without the look, with the same use, screen time and charging ([verification plan](../maintenance/05-verification.md)): number of runs, duration and wake time from the log line `KeepClear-Maintenance`, and Android's battery attribution. If noise hides the cost, the look stays opt-in.
