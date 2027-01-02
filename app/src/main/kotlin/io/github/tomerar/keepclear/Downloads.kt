// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import android.content.SharedPreferences
import androidx.core.content.edit
import io.github.tomerar.keepclear.core.model.Category
import io.github.tomerar.keepclear.engine.classify.ClassificationSummary
import io.github.tomerar.keepclear.engine.classify.ClassifiedItem
import io.github.tomerar.keepclear.engine.classify.DownloadsReview
import io.github.tomerar.keepclear.engine.classify.GroupSummary
import io.github.tomerar.keepclear.engine.scan.inventory.ContentVersion
import io.github.tomerar.keepclear.engine.scan.inventory.RefreshReport
import io.github.tomerar.keepclear.engine.scan.inventory.ReviewDecision
import java.time.Instant
import java.time.ZoneId

/** Maintenance S5: "What changed since my last review?" for the download folders. */
data class DownloadsUi(
    val review: DownloadsReview,
    /** False when the last refresh didn't read or save everything: new downloads may be missing here. */
    val upToDate: Boolean = true,
    /** This refresh looked at the folders for the first time, so nothing can be called new yet (U2). */
    val firstLook: Boolean = false,
)

/** A decision just made, for the short notice with „חזרה”. [before] is what each file had: null for nothing. */
data class DownloadsNotice(
    val kind: Kind,
    val before: Map<String, ReviewDecision?> = emptyMap(),
    val dueAt: Long? = null,
) {
    enum class Kind { KEPT, LATER, NO_REMINDER, NOT_SAVED }
}

/** What the download screens can do. Nothing here touches a file: cleaning stays [SafeActions]. */
class DownloadsActions(
    /** "Keep this version": not asked about again unless the file changes. */
    val onKeep: (Set<String>) -> Unit = {},
    /** "Remind me later": back in the list at the given time. */
    val onLater: (Set<String>, Long) -> Unit = { _, _ -> },
    val onUndo: (DownloadsNotice) -> Unit = {},
    val onNoticeDone: () -> Unit = {},
    val onScanAgain: () -> Unit = {},
    /** S9: Android's own Downloads, where documents, installers and archives can be seen too. */
    val onOpenSystemDownloads: () -> Unit = {},
)

/** When „להזכיר מאוחר יותר” brings a file back: the start of that day, in the phone's own time zone. */
internal enum class LaterChoice(val days: Long) {
    TOMORROW(1),
    WEEK(7),
    MONTH(30),
    ;

    fun dueAt(now: Long, zone: ZoneId): Long =
        Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
            .plusDays(days).atStartOfDay(zone).toInstant().toEpochMilli()
}

internal object Downloads {
    /** Whether the last refresh can say what is new. Another refresh that published first knows at least as much. */
    fun upToDate(outcome: RefreshReport.Outcome?, complete: Boolean): Boolean = complete &&
        (outcome == RefreshReport.Outcome.PUBLISHED || outcome == RefreshReport.Outcome.SUPERSEDED)

    /** A reminder's day has come, so the lists have to be worked out again. */
    fun isDue(ui: DownloadsUi?, now: Long): Boolean = ui?.review?.nextDueAt?.let { now >= it } == true

    fun decisions(
        items: List<ClassifiedItem>,
        kind: ReviewDecision.Kind,
        now: Long,
        dueAt: Long? = null,
    ): List<ReviewDecision> =
        items.map { ReviewDecision(it.item.path, ContentVersion.of(it.item), kind, now, dueAt) }

    /** Large files from before are about space; everything else is about what is new. */
    fun sortOf(groupId: String): GroupSort =
        if (groupId == DownloadsReview.EXISTING) GroupSort.LARGEST else GroupSort.NEWEST

    fun isGroup(screen: Screen): Boolean = when (screen) {
        is Screen.Group -> screen.ruleId in DownloadsReview.groupIds
        is Screen.Preview -> screen.ruleId in DownloadsReview.groupIds
        else -> false
    }

    /** After a decision: a download list that is empty now closes, back to the overview. */
    fun closeEmptyGroups(state: HomeUiState): HomeUiState {
        var screens = state.screens
        // Not while the result of a clean is shown there: its „חזרה” must stay in reach.
        while (screens.size > 1 && isGroup(screens.last()) && state.cleanResult?.origin != screens.last() &&
            state.groupOf(screens.last()) == null
        ) {
            screens = screens.dropLast(1)
        }
        return state.copy(screens = screens)
    }

    private fun HomeUiState.groupOf(screen: Screen): GroupSummary? = when (screen) {
        is Screen.Group -> reviewGroup(screen.ruleId, screen.category)
        is Screen.Preview -> reviewGroup(screen.ruleId, screen.category)
        else -> null
    }
}

/** The group a review screen shows: one of the scan's groups, or one of the download lists. */
internal fun HomeUiState.reviewGroup(ruleId: String, category: Category): GroupSummary? =
    if (ruleId in DownloadsReview.groupIds) downloads?.review?.group(ruleId) else summary?.group(ruleId, category)

/**
 * U5: a selection was made for a file's content as it was shown. When a newer scan shows other content under the same
 * name, or doesn't show the file, it isn't selected any more.
 */
internal object SelectionVersions {
    fun stillSame(
        selections: Map<String, Set<String>>,
        before: ClassificationSummary?,
        after: ClassificationSummary,
    ): Map<String, Set<String>> {
        if (selections.isEmpty() || before == null) return selections
        val chosen = selections.values.flatMapTo(HashSet()) { it }
        val old = before.versions(chosen)
        val new = after.versions(chosen)
        return selections.mapValues { (_, paths) ->
            paths.filterTo(LinkedHashSet()) { path -> old[path]?.let { new[path]?.sameAs(it) } == true }
        }.filterValues { it.isNotEmpty() }
    }

    private fun ClassificationSummary.versions(paths: Set<String>): Map<String, ContentVersion> =
        groups.asSequence().flatMap { it.items }.filter { it.item.path in paths }
            .associate { it.item.path to ContentVersion.of(it.item) }
}

/** Maintenance: small facts about the scans themselves, kept on the phone only. */
class MaintenancePrefs(private val prefs: SharedPreferences) {
    /** When the phone was last read to the end and saved; null when that never happened. */
    var lastCheckedAt: Long?
        get() = prefs.getLong(LAST_CHECKED, 0).takeIf { it > 0 }
        set(value) = prefs.edit(commit = true) { putLong(LAST_CHECKED, value ?: 0) }

    /** S6: the free space the user would like, in bytes; null without a goal (the default). */
    var goalBytes: Long?
        get() = prefs.getLong(GOAL, 0).takeIf { it > 0 }
        set(value) = prefs.edit(commit = true) { putLong(GOAL, value ?: 0) }

    private companion object {
        const val GOAL = "goalBytes"
        const val LAST_CHECKED = "lastCheckedAt"
    }
}
