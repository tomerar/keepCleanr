// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import io.github.tomerar.keepclear.GuideStep.CHECK
import io.github.tomerar.keepclear.GuideStep.COPY
import io.github.tomerar.keepclear.GuideStep.PLACE
import io.github.tomerar.keepclear.GuideStep.TRIAL
import io.github.tomerar.keepclear.StepState.CANT
import io.github.tomerar.keepclear.StepState.DONE
import io.github.tomerar.keepclear.StepState.LATER
import io.github.tomerar.keepclear.StepState.NEXT
import io.github.tomerar.keepclear.StepState.PROBLEM
import io.github.tomerar.keepclear.engine.move.FailReason
import io.github.tomerar.keepclear.engine.move.JobState
import io.github.tomerar.keepclear.engine.move.MoveJob
import io.github.tomerar.keepclear.engine.move.Receipt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Maintenance S8a: what the guide may call done, and what it never may. */
class BackupGuideTest {
    private val job = MoveJob("j", "home-1", "pc", "KeepClear/Phone", createdAt = 100, state = JobState.DONE)

    private fun view(
        verified: Int = 10,
        confirmed: Int = 0,
        pending: Int = 0,
        failed: Map<FailReason, Int> = emptyMap(),
        unverified: Int = 0,
        canReadBack: Boolean = true,
        copyOnly: Boolean = false,
    ) = JobView(
        job,
        Receipt("j", "pc", job.rootRel, verified, 1_000, failed, 0, pending, 0, unverified, confirmed),
        canReadBack,
        copyOnly = copyOnly,
    )

    private fun states(view: JobView?, last: TrialRecord? = null, place: Boolean = true) =
        BackupGuide.of(view, place, last).steps.values.toList()

    private fun trial(at: Long = 200, target: String = "home-1", damaged: Int = 0) =
        TrialRecord(at, target, job.rootRel, tried = 3, damaged = damaged)

    @Test
    fun `one step at a time, from a place to a trial`() {
        assertEquals(listOf(NEXT, LATER, LATER, LATER), states(null, place = false))
        assertEquals(listOf(DONE, NEXT, LATER, LATER), states(null))
        assertEquals(listOf(DONE, NEXT, LATER, LATER), states(view(verified = 4, pending = 6)))
        // Copied, but the drive could still answer from the phone's memory: first the second check, then a trial.
        assertEquals(listOf(DONE, DONE, NEXT, LATER), states(view()))
        assertEquals(listOf(DONE, DONE, NEXT, LATER), states(view(confirmed = 9)))
        assertEquals(listOf(DONE, DONE, DONE, NEXT), states(view(confirmed = 10)))
        assertEquals(listOf(DONE, DONE, DONE, DONE), states(view(confirmed = 10), trial()))
        for (v in listOf(null, view(), view(confirmed = 10), view(pending = 1))) {
            assertEquals("never two next steps", 1, states(v).count { it == NEXT })
        }
    }

    @Test
    fun `files that weren't copied stay visible as a problem`() {
        assertEquals(
            PROBLEM,
            BackupGuide.of(view(failed = mapOf(FailReason.TARGET_ERROR to 2)), true, null).steps[COPY],
        )
        assertEquals(listOf(DONE, NEXT, LATER, LATER), states(view(verified = 0)))
    }

    @Test
    fun `a guest's computer and a place that isn't read back never look checked`() {
        assertEquals(listOf(DONE, DONE, CANT, NEXT), states(view(copyOnly = true)))
        assertEquals(listOf(DONE, DONE, CANT, DONE), states(view(copyOnly = true), trial()))
        // A cloud provider may answer from the phone: a trial there proves nothing, whatever was recorded.
        val cloud = view(verified = 0, unverified = 10, canReadBack = false)
        assertEquals(listOf(DONE, DONE, CANT, CANT), states(cloud, trial()))
        assertNull(BackupGuide.of(cloud, true, trial()).next)
    }

    @Test
    fun `a trial speaks only for its own backup, and only for what was there then`() {
        val done = view(confirmed = 10)
        assertEquals(NEXT, BackupGuide.of(done, true, trial(target = "another drive")).steps[TRIAL])
        assertEquals("the backup is newer", NEXT, BackupGuide.of(done, true, trial(at = 99)).steps[TRIAL])
        val bad = BackupGuide.of(done, true, trial(damaged = 1))
        assertEquals(PROBLEM, bad.steps[TRIAL])
        assertEquals(DONE, bad.steps[PLACE])
        assertEquals(DONE, bad.steps[CHECK])
    }

    @Test
    fun `no trial changes what may be freed`() {
        for (v in listOf(view(), view(copyOnly = true), view(confirmed = 10))) {
            val before = v.canFree to v.freeablePaths
            BackupGuide.of(v, true, trial())
            assertEquals(before, v.canFree to v.freeablePaths)
        }
        assertFalse(view().canFree)
        assertFalse(view(copyOnly = true, confirmed = 10).canFree)
        assertTrue(view(confirmed = 10).canFree)
    }
}
