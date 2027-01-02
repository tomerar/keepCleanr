// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.engine.classify

import io.github.tomerar.keepclear.core.model.Category
import io.github.tomerar.keepclear.engine.scan.inventory.ContentVersion
import io.github.tomerar.keepclear.engine.scan.inventory.ReviewArea
import io.github.tomerar.keepclear.engine.scan.inventory.ReviewDecision

/** What a suggestion is about, in the order they are shown. Each has its own reason, limit and place it opens. */
enum class SuggestionKind {
    /** The user asked to be reminded about these, and the day came. */
    DUE,

    /** Downloads that wait for a decision. */
    DOWNLOADS,

    /** What "Clean now" offers. */
    CLEAN,

    /** KeepClear's own trash: the user already decided, but the space comes back only when it is emptied. */
    TRASH,

    /** Downloads nobody decided about that aren't new: they were there first, or it isn't known since when. */
    OLDER_DOWNLOADS,

    /** One group of "Choose what to delete", without what is in the download folders. */
    GROUP,

    /** Downloads with the same name and size. Whether they are the same only a comparison can tell. */
    REPEATED,

    /** Photos and videos to back up. A copy frees nothing. */
    BACK_UP,
}

/**
 * One suggestion, worked out from the latest scan. It opens a screen and decides nothing. [files] is what is behind it
 * and isn't behind an earlier suggestion.
 */
data class Suggestion(
    val kind: SuggestionKind,
    val files: Total,
    /** Of [SuggestionKind.GROUP]. */
    val ruleId: String? = null,
    /**
     * The most it could free, each file counted once over the whole list and one of identical copies never; null when
     * nobody can say before something else is done.
     */
    val upTo: Long? = null,
    /** In the same group, but behind an earlier suggestion or already decided by the user. */
    val elsewhere: Total = Total(),
    /** How much photos and videos grew, when that is known and worth a line ([SuggestionKind.BACK_UP]). */
    val grewBy: Long? = null,
    /** The largest of [files], to show what it is about. */
    val largest: List<ClassifiedItem> = emptyList(),
) {
    companion object {
        const val EXAMPLES = 3
    }
}

/** What is missing to the goal, and how much of it the list could cover. Only when there is a goal. */
data class GoalCover(val gap: Long, val covered: Long) {
    val missing: Long get() = (gap - covered).coerceAtLeast(0)
}

/**
 * The suggestions for the phone as it was last seen (maintenance S12a). The same facts always give the same list.
 *
 * Left out: what the user kept or put off, memory cards (they free nothing on the phone), and every group under
 * [SMALL]. With the goal reached only what waits for a decision stays; nothing is pushed then. Nothing is suggested
 * from a folder that wasn't seen, and nothing is said to be unused.
 */
data class Suggestions(val list: List<Suggestion> = emptyList(), val goal: GoalCover? = null) {
    val quiet: Boolean get() = list.isEmpty()

    /** What the lists are worked out from, besides the scan itself. */
    data class Facts(
        val downloads: DownloadsReview = DownloadsReview(),
        /** Everything the user kept or put off, by path. */
        val decisions: Map<String, ReviewDecision> = emptyMap(),
        /** Files with the same content, already proven (SAFETY-8): one of each set always stays. */
        val copies: Collection<Set<String>> = emptyList(),
        /** KeepClear's trash on the phone itself. */
        val trash: Total = Total(),
        /** What is missing to the goal; 0 when it is reached, null without one. */
        val gap: Long? = null,
        val change: KindChange = KindChange.TooEarly,
    )

    companion object {
        /** A group below this size isn't worth a suggestion of its own. */
        const val SMALL = 50_000_000L

        /** Without a goal, only the largest groups; with one, as many as it takes. */
        const val MOST_GROUPS = 3

        fun of(summary: ClassificationSummary, facts: Facts, now: Long): Suggestions = Builder(facts, now).of(summary)
    }

    private class Builder(private val facts: Facts, private val now: Long) {
        private val seen = HashSet<Any>()
        private val copies = LastCopies(facts.copies)
        private val list = mutableListOf<Suggestion>()
        private var covered = 0L

        fun of(summary: ClassificationSummary): Suggestions {
            val gap = facts.gap
            val calm = gap == 0L
            val waiting = facts.downloads.waiting.map { it.state to it.item }
            add(SuggestionKind.DUE, waiting.filter { it.first == DownloadState.DUE }.map { it.second })
            add(SuggestionKind.DOWNLOADS, waiting.filter { it.first != DownloadState.DUE }.map { it.second })
            if (!calm) {
                add(SuggestionKind.CLEAN, summary.groups(Category.SAFE).flatMap { it.items })
                if (gap != null && facts.trash.bytes > 0) {
                    list += Suggestion(SuggestionKind.TRASH, facts.trash, upTo = facts.trash.bytes)
                    covered += facts.trash.bytes
                }
                val older = facts.downloads.all.filter {
                    it.state == DownloadState.BEFORE || it.state == DownloadState.UNKNOWN
                }.map { it.item }
                if (older.sumOf { it.item.size } >= SMALL) add(SuggestionKind.OLDER_DOWNLOADS, older)
                groups(summary, gap)
                repeated()
                backUp(summary)
            }
            return Suggestions(list, gap?.takeIf { it > 0 }?.let { GoalCover(it, covered) })
        }

        private fun add(kind: SuggestionKind, items: List<ClassifiedItem>) {
            val (files, upTo, largest) = count(items)
            if (files.files > 0) {
                list += Suggestion(kind, files, upTo = upTo, largest = largest)
                covered += upTo
            }
        }

        private fun groups(summary: ClassificationSummary, gap: Long?) {
            var shown = 0
            for (group in summary.groups(Category.REVIEW).filter { it.ruleId != AppContent.RULE_ID }) {
                if (if (gap == null) shown == MOST_GROUPS else covered >= gap) break
                val onPhone = group.items.filter { PhoneStorage.contains(it.item.path) }
                val mine = onPhone.filter { !ReviewArea.contains(it.item.path) && !isDecided(it) }
                if (mine.sumOf { it.item.size } < SMALL) continue
                val (files, upTo, largest) = count(mine)
                if (files.files == 0) continue
                val all = group.items.fold(Total()) { t, i -> t + i }
                list += Suggestion(
                    SuggestionKind.GROUP,
                    files,
                    group.ruleId,
                    upTo,
                    elsewhere = Total(all.files - files.files, all.bytes - files.bytes),
                    largest = largest,
                )
                covered += upTo
                shown++
            }
        }

        /**
         * Counted as files only: how much would come back nobody knows before they were compared. A file that was kept
         * or put off isn't asked about again.
         */
        private fun repeated() {
            val open = facts.downloads.all.filter { it.selectable }.map { it.item }.filterNot(::isDecided)
            val files = RepeatedDownloads.of(open).flatten()
            if (files.isEmpty()) return
            val total = files.fold(Total()) { t, i -> t + i }
            list += Suggestion(SuggestionKind.REPEATED, total, largest = largest(files))
        }

        private fun backUp(summary: ClassificationSummary) {
            val files = summary.phoneTotal(Category.MOVE)
            if (files.bytes < SMALL) return
            val grew = (facts.change as? KindChange.Between)?.grewBy(FileType.PHOTOS, FileType.VIDEOS)
            list += Suggestion(
                SuggestionKind.BACK_UP,
                files,
                grewBy = grew?.takeIf { it >= KindHistory.NOTICEABLE },
                largest = largest(summary.groups(Category.MOVE).flatMap { it.items }),
            )
        }

        /** The files of [items] on the phone that no earlier suggestion has, and the most they could free. */
        private fun count(items: List<ClassifiedItem>): Triple<Total, Long, List<ClassifiedItem>> {
            val mine = items.filter {
                PhoneStorage.contains(it.item.path) && seen.add(it.item.identity ?: it.item.path)
            }
            val upTo = mine.sumOf { if (copies.isLast(it.item.path)) 0 else it.item.size }
            return Triple(mine.fold(Total()) { t, i -> t + i }, upTo, largest(mine))
        }

        private fun largest(items: List<ClassifiedItem>): List<ClassifiedItem> {
            val top = ArrayList<ClassifiedItem>(Suggestion.EXAMPLES + 1)
            for (item in items) {
                if (!PhoneStorage.contains(item.item.path)) continue
                val at = top.indexOfFirst { item.item.size > it.item.size }.takeIf { it >= 0 } ?: top.size
                if (at < Suggestion.EXAMPLES) top.add(at, item)
                if (top.size > Suggestion.EXAMPLES) top.removeAt(Suggestion.EXAMPLES)
            }
            return top
        }

        /** Kept, or put off and not due: the user has decided about exactly this version. */
        private fun isDecided(item: ClassifiedItem): Boolean {
            val decision = facts.decisions[item.item.path] ?: return false
            return decision.version.sameAs(ContentVersion.of(item.item)) &&
                (decision.kind == ReviewDecision.Kind.KEEP || (decision.dueAt ?: 0) > now)
        }
    }
}

/** Of every set of identical files one never counts as space, because one always stays (SAFETY-8). */
internal class LastCopies(copies: Collection<Set<String>>) {
    private val others = copies.map { it.size - 1 }.toIntArray()
    private val groupsOf = HashMap<String, MutableList<Int>>()

    init {
        copies.forEachIndexed { i, paths -> paths.forEach { groupsOf.getOrPut(it) { mutableListOf() } += i } }
    }

    /** Whether [path] is the one that stays. Ask once for each file. */
    fun isLast(path: String): Boolean {
        val groups = groupsOf[path] ?: return false
        if (groups.any { others[it] == 0 }) return true
        groups.forEach { others[it]-- }
        return false
    }
}

/**
 * Downloads that look like the same file taken twice: the name a browser gives the second time ("report (1).pdf") and
 * the same size. A hint and nothing more: it never says that two files are equal, and never counts as space.
 */
object RepeatedDownloads {
    private val NUMBERED = Regex("^(.*\\S)\\s*\\((\\d{1,3})\\)$")

    /** Sets of two files or more, each file in one set. */
    fun of(items: List<ClassifiedItem>): List<List<ClassifiedItem>> = items
        .filter { it.item.size > 0 }
        .groupBy { key(it.item.path) to it.item.size }
        .values.filter { set -> set.size > 1 }

    /** The name without the browser's number, and its ending, in the same letters whatever the case. */
    internal fun key(path: String): String {
        val name = path.substringAfterLast('/')
        val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
        val base = name.substring(0, dot)
        return (NUMBERED.matchEntire(base)?.groupValues?.get(1) ?: base).lowercase() + name.substring(dot).lowercase()
    }
}
