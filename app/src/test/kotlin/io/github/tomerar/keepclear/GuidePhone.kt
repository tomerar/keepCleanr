// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import io.github.tomerar.keepclear.engine.move.JobState
import io.github.tomerar.keepclear.engine.move.MoveJob
import io.github.tomerar.keepclear.engine.move.Receipt

/** Maintenance S8a: backups for the guide's screen tests and screenshots. */
internal object GuidePhone {
    private val job = MoveJob(
        "j1",
        "home-1",
        "home-pc",
        "KeepClear/Phone",
        createdAt = OwnerPhone.NOW - 3_600_000,
        state = JobState.DONE,
    )

    private fun view(verified: Int, confirmed: Int, readBack: Boolean = true, guest: Boolean = false) = JobView(
        job,
        Receipt(
            "j1",
            job.targetLabel,
            job.rootRel,
            verified = verified,
            verifiedBytes = verified * 4_500_000L,
            failed = emptyMap(),
            changed = 0,
            pending = 0,
            namesChanged = 0,
            unverified = 6_830 - verified,
            confirmed = confirmed,
            confirmedBytes = confirmed * 4_500_000L,
        ),
        canReadBack = readBack,
        copyOnly = guest,
    )

    val copied = view(6_830, confirmed = 0)
    val checked = view(6_830, confirmed = 6_830)
    val guest = view(6_830, confirmed = 0, guest = true)
    val cloud = view(0, confirmed = 0, readBack = false)

    fun trial(damaged: Int = 0) =
        TrialRecord(OwnerPhone.NOW, job.targetId, job.rootRel, tried = 3, damaged = damaged)
}
