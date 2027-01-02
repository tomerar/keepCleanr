// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.engine.classify

import io.github.tomerar.keepclear.core.model.Category
import io.github.tomerar.keepclear.engine.scan.inventory.Arrival
import io.github.tomerar.keepclear.engine.scan.inventory.ContentVersion
import io.github.tomerar.keepclear.engine.scan.inventory.ReviewDecision
import io.github.tomerar.keepclear.engine.scan.inventory.ReviewEntry
import io.github.tomerar.keepclear.engine.scan.inventory.ReviewLedger
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneOffset
import java.util.Locale

/**
 * What a download is, by the end of its name only. That orders a list; it says nothing about what is really inside,
 * whether an app is installed, or whether a file may go. [groupId] is the review group it is shown in.
 */
enum class DownloadKind(val groupId: String, private vararg val extensions: String) {
    INSTALLERS("downloads_installers", "apk", "apks", "apkm", "xapk"),
    ARCHIVES("downloads_archives", "zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "xz", "zst"),
    DOCUMENTS(
        "downloads_documents",
        "pdf",
        "doc",
        "docx",
        "odt",
        "rtf",
        "txt",
        "md",
        "xls",
        "xlsx",
        "ods",
        "csv",
        "ppt",
        "pptx",
        "odp",
        "epub",
    ),
    OTHER("downloads_other"),
    ;

    companion object {
        fun of(path: String): DownloadKind {
            val name = path.substringAfterLast('/')
            val extension = name.substringAfterLast('.', "").trim().lowercase(Locale.ROOT)
            return entries.firstOrNull { extension in it.extensions } ?: OTHER
        }
    }
}

/**
 * "What changed since my last review?" (maintenance S5): the downloads of the latest scan that still wait for the
 * user. Every item is one of the scan's own REVIEW items, unchanged, so it goes through the same selection,
 * confirmation and trash as in the review lane; being listed here allows nothing.
 */
data class DownloadsReview(
    /** New or changed and not decided yet, one group per [DownloadKind] that has any, by month, newest first. */
    val groups: List<GroupSummary> = emptyList(),
    /** Large downloads that were already there when KeepClear first looked; never called new (U2). */
    val existing: GroupSummary? = null,
    /** What the user put off, and when the first of it comes back. */
    val later: Total = Total(),
    val nextDueAt: Long? = null,
    /** When the newest of what waits came to the review, or came back to it after "later"; null when nothing waits. */
    val newestAt: Long? = null,
    /** The evidence behind every item above, by path. */
    val entries: Map<String, ReviewEntry> = emptyMap(),
    /** What waits because its "remind me later" day came, by path. */
    val due: Set<String> = emptySet(),
) {
    val pending: Total get() = groups.fold(Total()) { t, g -> Total(t.files + g.total.files, t.bytes + g.total.bytes) }

    /** Everything that waits arrived after KeepClear first looked, and nobody has decided about any of it before. */
    val allNew: Boolean get() = groups.isNotEmpty() && groups.all { g ->
        g.items.all { entries[it.item.path]?.arrival == Arrival.NEW && it.item.path !in due }
    }

    fun group(groupId: String): GroupSummary? = (groups + listOfNotNull(existing)).firstOrNull { it.ruleId == groupId }

    /** Without the items at [paths] (cleaned or decided just now). */
    fun without(paths: Set<String>): DownloadsReview = if (paths.none { it in entries }) {
        this
    } else {
        copy(
            groups = groups.mapNotNull { g -> group(g.ruleId, g.items.filter { it.item.path !in paths }) },
            existing = existing?.let { g -> group(g.ruleId, g.items.filter { it.item.path !in paths }) },
            entries = entries - paths,
            due = due - paths,
        )
    }

    companion object {
        const val EXISTING = "downloads_existing"

        /** From this size on a file that was already there is offered as "large". */
        const val LARGE_BYTES = 50_000_000L

        val groupIds: List<String> = DownloadKind.entries.map { it.groupId } + EXISTING

        /**
         * [ledger] is what scans saw, [decisions] what the user decided. An item counts only when the ledger knows
         * exactly the version that is shown; otherwise nothing can be said about it yet, and it is only in the lane.
         */
        fun of(
            summary: ClassificationSummary,
            ledger: Map<String, ReviewEntry>,
            decisions: Map<String, ReviewDecision>,
            now: Long,
        ): DownloadsReview {
            val pending = mutableListOf<ClassifiedItem>()
            val existing = mutableListOf<ClassifiedItem>()
            val entries = HashMap<String, ReviewEntry>()
            val due = HashSet<String>()
            var later = Total()
            var nextDueAt: Long? = null
            var newestAt: Long? = null
            for (item in summary.groups(Category.REVIEW).flatMap { it.items }) {
                if (item.item.isTrashed || item.ruleId == AppContent.RULE_ID) continue
                val version = ContentVersion.of(item.item)
                val entry = ledger[item.item.path]?.takeIf { it.version.sameAs(version) } ?: continue
                val decision = decisions[item.item.path]?.takeIf { it.version.sameAs(version) }
                when {
                    ReviewLedger.isPending(entry, decision, now) -> {
                        pending += item
                        if (decision?.kind == ReviewDecision.Kind.LATER) due += item.item.path
                        newestAt = maxOf(newestAt ?: 0, entry.versionSeenAt, decision?.dueAt ?: 0)
                    }

                    decision?.kind == ReviewDecision.Kind.LATER -> {
                        later += item
                        nextDueAt = listOfNotNull(nextDueAt, decision.dueAt).minOrNull()
                        continue
                    }

                    decision == null && entry.arrival == Arrival.BASELINE && version.size >= LARGE_BYTES -> {
                        existing += item
                    }

                    else -> {
                        continue
                    }
                }
                entries[item.item.path] = entry
            }
            val byKind = pending.groupBy { DownloadKind.of(it.item.path) }
            return DownloadsReview(
                groups = DownloadKind.entries.mapNotNull { kind -> group(kind.groupId, byKind[kind].orEmpty()) },
                existing = group(EXISTING, existing),
                later = later,
                nextDueAt = nextDueAt,
                newestAt = newestAt,
                entries = entries,
                due = due,
            )
        }

        private fun group(id: String, items: List<ClassifiedItem>): GroupSummary? {
            if (items.isEmpty()) return null
            val byMonth = items.groupBy { month(it) }.toSortedMap(reverseOrder())
                .map { (month, files) -> month to files.sortedWith(newestFirst) }
            return GroupSummary(id, Category.REVIEW, items.fold(Total()) { t, i -> t + i }, byMonth)
        }

        private val newestFirst = compareByDescending<ClassifiedItem> { it.item.mtimeMillis }.thenBy { it.item.path }

        private fun month(item: ClassifiedItem): String =
            YearMonth.from(Instant.ofEpochMilli(item.item.mtimeMillis).atZone(ZoneOffset.UTC)).toString()
    }
}
