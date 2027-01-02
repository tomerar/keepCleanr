// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import io.github.tomerar.keepclear.core.model.Category
import io.github.tomerar.keepclear.core.storage.media.MediaAccess
import io.github.tomerar.keepclear.engine.classify.ClassificationSummary
import io.github.tomerar.keepclear.engine.classify.SpaceGoal
import io.github.tomerar.keepclear.engine.classify.Total
import io.github.tomerar.keepclear.engine.move.JobState
import io.github.tomerar.keepclear.engine.move.MoveJob
import io.github.tomerar.keepclear.engine.move.PauseReason
import io.github.tomerar.keepclear.engine.move.Receipt
import org.junit.Assert.assertEquals
import org.junit.Test

/** Maintenance S11a (SCAN-1): which one thing Home suggests next, and that it is always the same for the same facts. */
class MaintenanceS11aTest {
    private val full = OwnerPhone.home
    private val downloads = DownloadsPhone.full
    private val twoDownloads = ClassificationSummary.of(
        OwnerPhone.summary.groups(Category.SAFE).flatMap { it.items }.take(2),
    )

    private fun only(vararg keep: Category) = OwnerPhone.summary.without(
        listOf(Category.SAFE, Category.REVIEW, Category.MOVE).filter { it !in keep }
            .flatMap { c -> OwnerPhone.summary.groups(c).flatMap { it.items } }.mapTo(HashSet()) { it.item.path },
    )

    private fun goal(state: HomeUiState, goal: Long) = state.copy(space = SpaceUi(goal = goal))

    private val before = HomeUiState(totalBytes = full.totalBytes, freeBytes = full.freeBytes)
    private val noResults = full.copy(summary = null, scan = ScanState.Idle)
    private val interrupted = full.copy(scan = ScanState.Idle, scanStopped = true)
    private val waiting = full.copy(downloads = downloads)

    @Test
    fun `one next step for every state, the most urgent first`() {
        val pending = downloads.review.pending
        val table = listOf(
            "before the first look" to HomeUiState(starting = true) to NextStep.Starting,
            "no access" to before to NextStep.Access,
            "one folder is enough to scan" to before.copy(grantedFolders = listOf("/storage/emulated/0/x")) to
                NextStep.FirstScan,
            "never scanned" to noResults to NextStep.FirstScan,
            "the first scan runs" to noResults.copy(scan = ScanState.Running(3, 9)) to NextStep.Scanning,
            "the first scan ended, its groups aren't worked out yet" to
                noResults.copy(scan = ScanState.Done(3, 9, complete = true)) to NextStep.Scanning,
            "the first scan was stopped" to noResults.copy(scanStopped = true) to NextStep.ScanStopped(earlier = false),
            "a later scan was stopped" to interrupted to NextStep.ScanStopped(earlier = true),
            "stopped comes before downloads" to interrupted.copy(downloads = downloads) to
                NextStep.ScanStopped(earlier = true),
            "downloads come before cleaning" to waiting to NextStep.Downloads(pending, allNew = false),
            "a later scan changes nothing until it ends" to waiting.copy(scan = ScanState.Running(5, 5)) to
                NextStep.Downloads(pending, allNew = false),
            "cleaning" to full to NextStep.Clean(OwnerPhone.summary.phoneTotal(Category.SAFE)),
            "the biggest lane: backup" to full.copy(summary = only(Category.REVIEW, Category.MOVE)) to
                NextStep.BackUp(OwnerPhone.summary.phoneTotal(Category.MOVE).bytes),
            "the biggest lane: choosing" to full.copy(summary = only(Category.REVIEW)) to
                NextStep.Choose(OwnerPhone.summary.phoneTotal(Category.REVIEW).bytes),
            "nothing at all" to full.copy(summary = only()) to NextStep.Quiet(goalReached = false),
            "a goal that isn't reached changes nothing" to goal(waiting, 50 * SpaceGoal.GB) to
                NextStep.Downloads(pending, allNew = false),
            "the goal is reached: no pressure" to goal(waiting, 10 * SpaceGoal.GB) to
                NextStep.Quiet(goalReached = true),
            "the goal is reached, but the scan was stopped" to goal(interrupted, 10 * SpaceGoal.GB) to
                NextStep.ScanStopped(earlier = true),
        )
        for ((case, expected) in table) {
            val (name, state) = case
            assertEquals(name, expected, NextStep.of(state, backupStopped = false))
            assertEquals("$name, asked again", expected, NextStep.of(state, backupStopped = false))
            if (!state.starting) assertEquals(name, NextStep.BackupStopped, NextStep.of(state, backupStopped = true))
        }
    }

    @Test
    fun `a few small downloads don't hide something larger to clean`() {
        val small = downloads.review.let { r ->
            r.without(r.all.filter { it.item.item.size >= NextStep.SMALL_DOWNLOADS / 10 }.mapTo(HashSet()) { it.path })
        }
        check(small.pending.files > 0 && small.pending.bytes < NextStep.SMALL_DOWNLOADS)
        val state = full.copy(downloads = DownloadsUi(small))
        assertEquals(NextStep.Clean(OwnerPhone.summary.phoneTotal(Category.SAFE)), NextStep.of(state, false))
        // With less than that to clean they come first again.
        val little = twoDownloads.phoneTotal(Category.SAFE)
        val tiny = state.copy(summary = only(), downloads = DownloadsUi(small))
        check(little.files == 2)
        assertEquals(NextStep.Downloads(small.pending, small.allNew), NextStep.of(tiny, false))
    }

    @Test
    fun `nothing is suggested from what can't be seen any more`() {
        // E-PERM-1: access was taken away while results were on screen.
        val revoked = AccessChange.hideResults(waiting.copy(mediaAccess = MediaAccess.NONE, allFiles = false))
        assertEquals(NextStep.Access, NextStep.of(revoked, false))
        assertEquals(Total(), revoked.summary?.phoneTotal(Category.SAFE) ?: Total())
    }

    @Test
    fun `only the latest backup that stopped by itself asks for the user`() {
        fun job(id: String, at: Long, state: JobState, why: PauseReason?) = JobView(
            MoveJob(id, "t", "SanDisk USB", "KeepClear/Phone", at, state, why),
            Receipt(id, "SanDisk USB", "KeepClear/Phone", 1, 1, emptyMap(), 0, 0, 0),
            canReadBack = true,
        )
        val mine = setOf(PauseReason.PAUSED_BY_USER, PauseReason.CANCELLED, PauseReason.BATTERY_LOW)
        for (why in PauseReason.entries) {
            val state = MoveUiState(jobs = listOf(job("new", 2, JobState.PAUSED, why)))
            assertEquals(why.name, why !in mine, state.stoppedUnasked)
            assertEquals("$why, running again", false, state.copy(running = "new").stoppedUnasked)
        }
        val old = job("old", 1, JobState.PAUSED, PauseReason.TARGET_DISCONNECTED)
        assertEquals(false, MoveUiState().stoppedUnasked)
        assertEquals(false, MoveUiState(jobs = listOf(job("new", 2, JobState.DONE, null), old)).stoppedUnasked)
        assertEquals(true, MoveUiState(jobs = listOf(old)).stoppedUnasked)
    }
}
