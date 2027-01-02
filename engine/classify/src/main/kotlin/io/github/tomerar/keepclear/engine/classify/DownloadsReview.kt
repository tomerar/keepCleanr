// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.engine.classify

import io.github.tomerar.keepclear.core.model.Category
import io.github.tomerar.keepclear.engine.scan.inventory.Arrival
import io.github.tomerar.keepclear.engine.scan.inventory.ContentVersion
import io.github.tomerar.keepclear.engine.scan.inventory.ReviewArea
import io.github.tomerar.keepclear.engine.scan.inventory.ReviewDecision
import io.github.tomerar.keepclear.engine.scan.inventory.ReviewEntry
import io.github.tomerar.keepclear.engine.scan.inventory.ReviewLedger

/** Where a download stands. Only the first three [waits] for the user. */
enum class DownloadState(val waits: Boolean = false) {
    /** It arrived after KeepClear first looked, and nobody has decided about it. */
    NEW(waits = true),

    /** Its content is another one than the one seen, or decided about, before. */
    CHANGED(waits = true),

    /** Its "remind me later" day came. */
    DUE(waits = true),

    /** Put off until [Download.dueAt]. */
    LATER,

    /** "Keep this version": not asked about again unless it changes. */
    KEPT,

    /** It was there when KeepClear first looked; never called new (U2). */
    BEFORE,

    /** No scan that ended has this version on record, so nothing can be said about it, and nothing decided. */
    UNKNOWN,

    /** Not in the review lane: protected, kept, a memory to back up, or something "Clean now" takes. */
    NOT_REVIEWED,
}

/** One file in the download folders: the scan's own [item], unchanged, and where it stands. */
data class Download(
    val item: ClassifiedItem,
    val state: DownloadState,
    /** What scans saw of exactly this version; null when it isn't known. */
    val entry: ReviewEntry? = null,
    val dueAt: Long? = null,
) {
    val path: String get() = item.item.path
    val type: FileType = FileType.of(item.item.path)

    /** Only what the review lane offers can be chosen here, by the same rules, confirmation and trash. */
    val selectable: Boolean get() = state != DownloadState.NOT_REVIEWED
    val large: Boolean get() = item.item.size >= DownloadsReview.LARGE_BYTES
}

/**
 * The download folders as of the latest scan (maintenance S5, S11b): every file KeepClear may see there, and for each
 * whether it still waits for the user. Every item is one of the scan's own items, unchanged; being listed here allows
 * nothing.
 */
data class DownloadsReview(
    /** In no particular order; the screen sorts what it shows. */
    val all: List<Download> = emptyList(),
    /** When the newest of what waits came to the review, or came back to it after "later"; null when nothing waits. */
    val newestAt: Long? = null,
) {
    /** What is new, changed or due (U1). */
    val waiting: List<Download> = all.filter { it.state.waits }
    val pending: Total = waiting.total()

    /** Large downloads that were already there when KeepClear first looked; never called new (U2). */
    val existing: Total = all.filter { it.state == DownloadState.BEFORE && it.large }.total()

    /** What the user put off, and when the first of it comes back. */
    val later: Total = all.filter { it.state == DownloadState.LATER }.total()
    val nextDueAt: Long? = all.filter { it.state == DownloadState.LATER }.mapNotNull { it.dueAt }.minOrNull()

    /** Everything that waits arrived after KeepClear first looked, and nobody has decided about any of it before. */
    val allNew: Boolean get() = waiting.isNotEmpty() && waiting.all { it.state == DownloadState.NEW }

    fun find(path: String): Download? = all.firstOrNull { it.path == path }

    /** Without the items at [paths] (cleaned just now). */
    fun without(paths: Set<String>): DownloadsReview =
        if (all.none { it.path in paths }) this else copy(all = all.filter { it.path !in paths })

    companion object {
        /** From this size on a file is "large". */
        const val LARGE_BYTES = 50_000_000L

        /**
         * [ledger] is what scans saw, [decisions] what the user decided. An item waits only when the ledger knows
         * exactly the version that is shown; otherwise nothing can be said about it yet.
         */
        fun of(
            summary: ClassificationSummary,
            ledger: Map<String, ReviewEntry>,
            decisions: Map<String, ReviewDecision>,
            now: Long,
        ): DownloadsReview {
            val all = mutableListOf<Download>()
            var newestAt: Long? = null
            for (group in summary.groups) {
                if (group.ruleId == AppContent.RULE_ID) continue
                for (item in group.items) {
                    if (item.item.isTrashed || !ReviewArea.contains(item.item.path)) continue
                    val version = ContentVersion.of(item.item)
                    val entry = ledger[item.item.path]?.takeIf { it.version.sameAs(version) }
                    val decision = decisions[item.item.path]?.takeIf { it.version.sameAs(version) }
                    val state = stateOf(item, entry, decision, now)
                    all += Download(item, state, entry, decision?.dueAt.takeIf { state == DownloadState.LATER })
                    if (entry != null && state.waits) {
                        newestAt = maxOf(newestAt ?: 0, entry.versionSeenAt, decision?.dueAt ?: 0)
                    }
                }
            }
            return DownloadsReview(all, newestAt)
        }

        private fun stateOf(
            item: ClassifiedItem,
            entry: ReviewEntry?,
            decision: ReviewDecision?,
            now: Long,
        ): DownloadState = when {
            item.category != Category.REVIEW -> DownloadState.NOT_REVIEWED

            entry == null -> DownloadState.UNKNOWN

            ReviewLedger.isPending(entry, decision, now) -> when {
                decision?.kind == ReviewDecision.Kind.LATER -> DownloadState.DUE
                entry.arrival == Arrival.CHANGED -> DownloadState.CHANGED
                else -> DownloadState.NEW
            }

            decision?.kind == ReviewDecision.Kind.LATER -> DownloadState.LATER

            decision?.kind == ReviewDecision.Kind.KEEP -> DownloadState.KEPT

            else -> DownloadState.BEFORE
        }

        private fun List<Download>.total(): Total = fold(Total()) { t, d -> t + d.item }
    }
}
