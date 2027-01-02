// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import io.github.tomerar.keepclear.core.model.Category
import io.github.tomerar.keepclear.core.storage.media.MediaAccess
import io.github.tomerar.keepclear.engine.classify.Total
import io.github.tomerar.keepclear.engine.move.JobState
import io.github.tomerar.keepclear.engine.move.PauseReason

/**
 * Maintenance S11a: the one thing Home suggests next. Worked out from what is already known, so the same state always
 * gives the same answer; it starts nothing, selects nothing and says nothing about space that isn't measured.
 */
internal sealed interface NextStep {
    /** KeepClear just opened and hasn't looked at its own permissions yet. */
    data object Starting : NextStep

    /** The latest backup stopped and not because the user asked for it. */
    data object BackupStopped : NextStep

    /** Nothing can be looked at yet. */
    data object Access : NextStep

    data object FirstScan : NextStep

    data object Scanning : NextStep

    /** The user stopped the scan; [earlier] results, if there are any, are still shown. */
    data class ScanStopped(val earlier: Boolean) : NextStep

    /** [total] is what waits for a decision, never what would be freed. [allNew]: none of it was seen before. */
    data class Downloads(val total: Total, val allNew: Boolean) : NextStep

    data class Clean(val total: Total) : NextStep

    /** Nothing left to clean: the lane with the most space. */
    data class BackUp(val bytes: Long) : NextStep

    data class Choose(val bytes: Long) : NextStep

    /** [goalReached]: there is enough space, so nothing is suggested even when something could be. */
    data class Quiet(val goalReached: Boolean) : NextStep

    companion object {
        /** New downloads below this size don't come before something larger that can be cleaned. */
        const val SMALL_DOWNLOADS = 50_000_000L

        fun of(state: HomeUiState, backupStopped: Boolean): NextStep {
            val summary = state.summary
            return when {
                state.starting -> Starting
                backupStopped -> BackupStopped
                !state.canScan -> Access
                summary == null && state.scanStopped -> ScanStopped(earlier = false)
                summary == null && state.scan == ScanState.Idle -> FirstScan
                summary == null -> Scanning
                state.scanStopped -> ScanStopped(earlier = true)
                state.goalGap == 0L -> Quiet(goalReached = true)
                else -> suggestion(state)
            }
        }

        private fun suggestion(state: HomeUiState): NextStep {
            fun lane(category: Category) = state.summary?.phoneTotal(category) ?: Total()
            val safe = lane(Category.SAFE)
            val downloads = state.downloads?.review?.pending ?: Total()
            val backup = lane(Category.MOVE).bytes
            val choose = lane(Category.REVIEW).bytes
            return when {
                downloads.files > 0 && (downloads.bytes >= SMALL_DOWNLOADS || downloads.bytes >= safe.bytes) -> {
                    Downloads(downloads, state.downloads?.review?.allNew == true)
                }

                safe.bytes > 0 -> {
                    Clean(safe)
                }

                // Owner brief H2 item 6: the biggest win left.
                backup > 0 && backup >= choose -> {
                    BackUp(backup)
                }

                choose > 0 -> {
                    Choose(choose)
                }

                else -> {
                    Quiet(goalReached = false)
                }
            }
        }
    }
}

/** Something on the phone may be read: photos and videos, or a folder the user chose. */
internal val HomeUiState.canScan: Boolean
    get() = mediaAccess != MediaAccess.NONE || grantedFolders.isNotEmpty()

/**
 * The latest backup waits for the user: it stopped for a reason they didn't choose. Pause and Stop are their own
 * decisions, and one that waits for the battery goes on by itself.
 */
internal val MoveUiState.stoppedUnasked: Boolean
    get() {
        val latest = jobs.maxByOrNull { it.job.createdAt }?.job ?: return false
        return running == null && latest.state == JobState.PAUSED && when (latest.pauseReason) {
            null, PauseReason.PAUSED_BY_USER, PauseReason.CANCELLED, PauseReason.BATTERY_LOW -> false
            else -> true
        }
    }
