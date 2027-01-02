// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import io.github.tomerar.keepclear.engine.classify.FileGroup
import io.github.tomerar.keepclear.engine.classify.FileGroups
import io.github.tomerar.keepclear.engine.classify.FilePlace
import io.github.tomerar.keepclear.engine.classify.FileType
import io.github.tomerar.keepclear.engine.classify.GroupRule
import io.github.tomerar.keepclear.engine.scan.inventory.ContentVersion
import io.github.tomerar.keepclear.engine.scan.inventory.ReviewDecision

/** The made-up Downloads folder seen through groups a user could make (maintenance S8b). */
internal object GroupsPhone {
    private const val DAY = 86_400_000L
    private const val NOW = DownloadsPhone.NOW

    private fun item(name: String) = DownloadsPhone.items.first { it.path.endsWith("/$name") }

    private val pass = item("boarding-pass.pdf")
    private val manual = item("manual.pdf")

    private fun rules(hebrew: Boolean) = listOf(
        GroupRule(
            "papers",
            if (hebrew) "מסמכים לבדוק" else "Papers to check",
            types = setOf(FileType.DOCUMENTS),
            place = FilePlace.DOWNLOADS,
            excluded = setOf(item("חשבונית ינואר.pdf").path),
        ),
        GroupRule("big", if (hebrew) "קבצים גדולים" else "Large files", minBytes = 100_000_000),
        GroupRule(
            "films",
            if (hebrew) "סרטים ישנים" else "Old films",
            false,
            setOf(FileType.VIDEOS),
            olderThanDays = 180,
        ),
    )

    private fun later(item: io.github.tomerar.keepclear.engine.scan.ScanItem, decided: Long, due: Long) = item.path to
        ReviewDecision(item.path, ContentVersion.of(item), ReviewDecision.Kind.LATER, decided, due)

    private val decisions = mapOf(later(pass, NOW - 8 * DAY, NOW - DAY), later(manual, NOW, NOW + 7 * DAY))

    fun ui(hebrew: Boolean = false, preview: GroupRule? = null): FileGroupsUi {
        val groups = FileGroups.of(rules(hebrew), DownloadsPhone.summary, decisions, NOW)
        return FileGroupsUi(
            groups,
            FileGroups.together(groups),
            FileGroups.due(groups).size,
            mapOf(manual.path to NOW + 7 * DAY),
            loaded = true,
            scanned = true,
            preview = preview?.let { FileGroups.preview(it, DownloadsPhone.summary, NOW) },
        )
    }

    fun group(id: String, hebrew: Boolean = false): FileGroup = ui(hebrew).groups.first { it.rule.id == id }
}
