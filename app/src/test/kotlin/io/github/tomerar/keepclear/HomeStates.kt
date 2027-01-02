// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import io.github.tomerar.keepclear.core.model.Category
import io.github.tomerar.keepclear.core.storage.media.MediaAccess
import io.github.tomerar.keepclear.engine.classify.SpaceGoal
import io.github.tomerar.keepclear.engine.scan.inventory.Arrival

/** Maintenance S11a: every state Home can be in, for its tests and pictures. All made up, on [OwnerPhone]'s clock. */
internal object HomeStates {
    private const val HOUR = 3_600_000L
    private val full = OwnerPhone.home.copy(space = SpaceUi(goal = 50 * SpaceGoal.GB))
    private val noResults = full.copy(summary = null, scan = ScanState.Idle, lastCheckedAt = null)

    /** Every download that waits arrived later; none was changed or put off. */
    private val downloads = DownloadsPhone.full.let { ui ->
        val changed = ui.review.entries.values.filter { it.arrival != Arrival.NEW }.mapTo(HashSet()) { it.path }
        ui.copy(review = ui.review.without(changed))
    }

    private fun only(vararg keep: Category) = OwnerPhone.summary.without(
        listOf(Category.SAFE, Category.REVIEW, Category.MOVE).filter { it !in keep }
            .flatMap { c -> OwnerPhone.summary.groups(c).flatMap { it.items } }.mapTo(HashSet()) { it.item.path },
    )

    /** What is new since the last look comes first. */
    val downloadsWait = full.copy(downloads = downloads)
    val starting = HomeUiState(starting = true)
    val noAccess = OwnerPhone.beforeAccess.copy(space = SpaceUi(), allFiles = false)
    val neverScanned = noResults
    val firstScan = noResults.copy(scan = ScanState.Running(4_120, 9_000_000_000))
    val rescan = downloadsWait.copy(scan = ScanState.Running(4_120, 9_000_000_000))
    val stopped = downloadsWait.copy(
        scan = ScanState.Idle,
        scanStopped = true,
        lastCheckedAt = OwnerPhone.NOW - 26 * HOUR,
    )

    /** A scan that ended without seeing everything, after access to only some photos was given. */
    val partial = full.copy(
        mediaAccess = MediaAccess.PARTIAL,
        allFiles = false,
        scan = ScanState.Done(412, 1_900_000_000, complete = false, at = OwnerPhone.NOW - HOUR),
        lastCheckedAt = OwnerPhone.NOW - 50 * HOUR,
    )
    val goalReached = downloadsWait.copy(space = SpaceUi(goal = 10 * SpaceGoal.GB))
    val quiet = full.copy(summary = only())
    val nothingMeasured = full.copy(totalBytes = 0, freeBytes = 0)

    val all: Map<String, HomeUiState> = mapOf(
        "starting" to starting,
        "no_access" to noAccess,
        "never_scanned" to neverScanned,
        "first_scan" to firstScan,
        "downloads" to downloadsWait,
        "rescan" to rescan,
        "stopped" to stopped,
        "partial" to partial,
        "goal_reached" to goalReached,
        "quiet" to quiet,
        "nothing_measured" to nothingMeasured,
    )
}
