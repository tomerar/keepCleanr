// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import io.github.tomerar.keepclear.core.designsystem.KeepClearTheme
import io.github.tomerar.keepclear.core.model.Category
import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.core.storage.media.MediaAccess
import io.github.tomerar.keepclear.engine.classify.ClassificationSummary
import io.github.tomerar.keepclear.engine.classify.Classifier
import io.github.tomerar.keepclear.engine.classify.DownloadsReview
import io.github.tomerar.keepclear.engine.classify.FileType
import io.github.tomerar.keepclear.engine.classify.KindChange
import io.github.tomerar.keepclear.engine.classify.SpaceGoal
import io.github.tomerar.keepclear.engine.classify.SpaceSample
import io.github.tomerar.keepclear.engine.scan.ScanItem
import io.github.tomerar.keepclear.engine.scan.inventory.Arrival
import io.github.tomerar.keepclear.engine.scan.inventory.ContentVersion
import io.github.tomerar.keepclear.engine.scan.inventory.ReviewDecision
import io.github.tomerar.keepclear.engine.scan.inventory.ReviewEntry
import io.github.tomerar.keepclear.engine.trash.TrashEntry
import io.github.tomerar.keepclear.engine.trash.TrashState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneId

/** A phone with every kind of suggestion at once. */
internal object SuggestPhone {
    private const val GB = SpaceGoal.GB
    private const val MB = 1_000_000L
    private const val NOW = OwnerPhone.NOW
    private const val DAY = OwnerPhone.DAY
    private const val ROOT = "/storage/emulated/0"

    private fun file(rel: String, size: Long) =
        "$ROOT/$rel".let { ScanItem(KPath.Local(it), it, size, NOW - 400 * DAY) }

    private val due = file("Download/game.xapk", 812 * MB)
    private val fresh = file("Download/photos-from-dana.zip", 1_356 * MB)
    private val report = listOf("", " (1)").map { file("Download/דוח שנתי$it.pdf", 24 * MB) }
    private val shots = listOf(640L, 410, 180, 90).mapIndexed { i, mb ->
        file("Pictures/Screenshots/Screenshot_2026030$i.png", mb * MB)
    }
    private val kept = file("Pictures/Screenshots/map.png", 30 * MB)
    private val items = shots + report + listOf(
        due,
        fresh,
        kept,
        file("DCIM/.thumbnails/1.jpg", 2_100 * MB),
        file("DCIM/Camera/VID_20260301.mp4", 31 * GB),
        file("DCIM/Camera/IMG_2041.jpg", 9 * GB),
    )
    private val summary = ClassificationSummary.of(items.map { Classifier().classify(it, now = NOW) })

    private fun seen(item: ScanItem, arrival: Arrival) =
        item.path to ReviewEntry(item.path, "walk", ContentVersion.of(item), arrival, NOW - 9 * DAY, NOW - 9 * DAY)

    private val decisions = mapOf(
        due.path to
            ReviewDecision(due.path, ContentVersion.of(due), ReviewDecision.Kind.LATER, NOW - 9 * DAY, NOW - DAY),
        kept.path to ReviewDecision(kept.path, ContentVersion.of(kept), ReviewDecision.Kind.KEEP, NOW - 9 * DAY),
    )
    private val today = NOW / DAY
    private val trashed = TrashEntry(
        id = "a",
        originalPath = "$ROOT/Download/a.zip",
        trashedPath = "$ROOT/.KeepClearTrash/20261031/a/a.zip",
        volumeRoot = ROOT,
        size = 900 * MB,
        mtimeMillis = 1,
        reason = "TRASH",
        deletedAt = NOW,
        expiresAt = NOW + 30 * DAY,
        deletedAtElapsed = 0,
        bootId = "b",
        state = TrashState.ACTIVE,
    )
    private val ledger = mapOf(seen(due, Arrival.NEW), seen(fresh, Arrival.NEW)) +
        report.associate { seen(it, Arrival.BASELINE) }

    val all = HomeUiState(
        mediaAccess = MediaAccess.FULL,
        allFiles = true,
        scan = ScanState.Done(items.size, 1, complete = true),
        summary = summary,
        downloads = DownloadsUi(DownloadsReview.of(summary, ledger, decisions, NOW), decisions = decisions),
        kindChange = KindChange.Between(
            today - 12,
            today,
            listOf(FileType.VIDEOS to 6 * GB, FileType.PHOTOS to 800 * MB, FileType.DOCUMENTS to -120 * MB),
        ),
        totalBytes = 128 * GB,
        freeBytes = 24 * GB,
        space = SpaceUi.of(listOf(SpaceSample(today, NOW, 24 * GB, 128 * GB)), 50 * GB, NOW, ZoneId.of("UTC")),
        trash = TrashUi(listOf(trashed)),
        screens = listOf(Screen.Home, Screen.Space),
    )
}

/** Maintenance S12: each suggestion says why, which files, what to know and how much, and only leads somewhere. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MaintenanceS12ScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private var state by mutableStateOf(SuggestPhone.all)
    private val opened = mutableListOf<Any>()

    private fun show() = compose.setContent {
        KeepClearTheme(reducedMotion = true) {
            SpaceScreen(
                state,
                SpaceActions(onOpenTrash = { opened += "trash" }, onOpenBackup = { opened += "backup" }),
                onOpen = { opened += it },
                onBack = {},
            )
        }
    }

    private fun on(tag: String) = compose.onNodeWithTag("space").performScrollToNode(hasTestTag(tag))
        .let { compose.onNodeWithTag(tag) }

    private fun plain(text: String) = text.filterNot { it in "\u2066\u2067\u2068\u2069\u200e\u200f" }

    private fun textOf(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config
        .first { it.key.name == "Text" }.value.toString().let(::plain)

    /** The row as TalkBack reads it. */
    private fun textIn(tag: String) =
        plain(compose.onNodeWithTag(tag).fetchSemanticsNode().config.first { it.key.name == "Text" }.value.toString())

    private fun inSheet(text: String) =
        compose.onNodeWithText(text, substring = true).performScrollTo().assertIsDisplayed()

    @Test
    fun `every suggestion explains itself and leads to the screen where it is decided`() {
        show()
        val leads = listOf(
            "DUE" to Screen.Downloads,
            "DOWNLOADS" to Screen.Downloads,
            "CLEAN" to Screen.CategoryList(Category.SAFE),
            "TRASH" to "trash",
            "screenshots" to Screen.Group("screenshots", Category.REVIEW),
            "REPEATED" to Screen.Copies,
            "BACK_UP" to "backup",
        )
        for ((tag, to) in leads) {
            on("suggest_$tag").performClick()
            compose.onNodeWithTag("suggestSheet").assertIsDisplayed()
            for (part in listOf("Why is this here?", "Which files", "How much could be freed")) {
                compose.onNodeWithText(part).performScrollTo().assertIsDisplayed()
            }
            compose.onNodeWithTag("suggestOpen").performClick()
            compose.onNodeWithTag("suggestSheet").assertDoesNotExist()
            assertEquals(tag, to, opened.last())
        }
        assertEquals("one tap on the sheet's button, one place", leads.size, opened.size)
    }

    @Test
    fun `a group says what it shows beyond the suggestion, and its files by size`() {
        show()
        on("suggest_screenshots").assertTextContains("4 files", substring = true).performClick()
        assertEquals(
            "[The list there shows one more file · 30 MB: it's in another suggestion, on a memory card, or you " +
                "already decided about it.]",
            textOf("suggestElsewhere"),
        )
        inSheet("Screenshot_20260300.png")
        assertTrue("Up to 1.3 GB" in textOf("suggestEffect"))
    }

    @Test
    fun `what can't be counted isn't, and growth is a reason with its two days`() {
        show()
        on("suggest_REPEATED").performClick()
        assertEquals("[Only comparing them can tell.]", textOf("suggestEffect"))
        compose.onNodeWithText("Close").performClick()
        on("suggest_BACK_UP").performClick()
        assertTrue(textOf("suggestEffect").startsWith("[A copy alone frees nothing."))
        assertTrue(textOf("suggestGrew"), "grew by about 6.8 GB from" in textOf("suggestGrew"))
    }

    @Test
    fun `the goal says what would still be missing and where the rest is`() {
        show()
        on("suggestCover")
        // 26 GB missing; 0.812 + 1.356 + 2.1 + 0.9 + 1.32 could come back.
        val cover = textOf("suggestCover")
        assertTrue(cover, "up to 6.5 GB. 19.5 GB would still be missing to your goal. The rest is in" in cover)
        state = state.copy(freeBytes = 46 * SpaceGoal.GB)
        compose.waitForIdle()
        on("suggestCover")
        assertTrue(textOf("suggestCover"), "That is enough for your goal." in textOf("suggestCover"))
    }

    @Test
    fun `an unfinished scan, nothing to suggest and a reached goal each say so`() {
        state = state.copy(scan = ScanState.Done(3, 1, complete = false))
        show()
        on("suggestIncomplete").assertTextContains("couldn't see everything", substring = true)
        val nothing = state.copy(
            summary = ClassificationSummary.of(emptyList()),
            downloads = DownloadsUi(DownloadsReview()),
            trash = TrashUi(),
            scan = ScanState.Done(0, 0, complete = true),
        )
        state = nothing.copy(space = nothing.space!!.copy(goal = null))
        compose.waitForIdle()
        on("suggestNone").assertTextContains("Nothing to suggest right now.")
        state = nothing.copy(freeBytes = 60 * SpaceGoal.GB)
        compose.waitForIdle()
        on("suggestNone").assertTextContains("enough space for your goal", substring = true)
    }

    @Test
    fun `what changed is said in words, or why it can't be`() {
        show()
        on("changed_VIDEOS")
        assertEquals("[Videos, 6.0 GB more]", textIn("changed_VIDEOS"))
        assertEquals("[Documents, 120 MB less]", textIn("changed_DOCUMENTS"))
        for ((change, text) in listOf(
            KindChange.TooEarly to "at least a week apart",
            KindChange.OtherAccess to "access to files has changed",
            KindChange.OnlyChosen to "only to photos you chose",
            KindChange.Between(1, 9, emptyList()) to "No kind of file changed by more than 50 MB.",
        )) {
            state = state.copy(kindChange = change)
            compose.waitForIdle()
            compose.onNodeWithTag("space").performScrollToNode(hasText(text, substring = true))
            compose.onNodeWithText(text, substring = true).assertIsDisplayed()
        }
        state = state.copy(kindChange = null)
        compose.waitForIdle()
        compose.onNodeWithTag("whatChanged").assertDoesNotExist()
    }
}
