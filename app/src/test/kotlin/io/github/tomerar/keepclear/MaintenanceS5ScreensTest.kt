// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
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
import io.github.tomerar.keepclear.engine.scan.ScanItem
import io.github.tomerar.keepclear.engine.scan.inventory.Arrival
import io.github.tomerar.keepclear.engine.scan.inventory.ContentVersion
import io.github.tomerar.keepclear.engine.scan.inventory.ReviewDecision
import io.github.tomerar.keepclear.engine.scan.inventory.ReviewEntry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A made-up Downloads folder in every state the screens have to show (maintenance S5). */
internal object DownloadsPhone {
    const val NOW = OwnerPhone.NOW
    private const val DAY = 86_400_000L
    private const val FOLDER = "/storage/emulated/0/Download"

    private fun file(name: String, size: Long, daysAgo: Int) =
        "$FOLDER/$name".let { ScanItem(KPath.Local(it), it, size, NOW - daysAgo * DAY) }

    private fun seen(item: ScanItem, arrival: Arrival) = item.path to
        ReviewEntry(item.path, "walk:/storage/emulated/0", ContentVersion.of(item), arrival, NOW - 9 * DAY, NOW - DAY)

    private val fresh = listOf(
        file("maps-11.140.apk", 142_000_000, 2),
        file("game.xapk", 812_000_000, 3),
        file("photos-from-dana.zip", 356_000_000, 5),
        file("חשבונית ינואר.pdf", 240_000, 1),
        file("boarding-pass.pdf", 90_000, 1),
        file("voice-note.opus", 1_200_000, 4),
    )
    private val old = file("family-film.mkv", 2_400_000_000, 300)
    private val later = file("manual.pdf", 18_000_000, 8)
    val items = fresh + old + later
    val summary = ClassificationSummary.of(items.map { Classifier().classify(it, now = NOW) })
    private val ledger = (fresh.map { seen(it, Arrival.NEW) } + seen(old, Arrival.BASELINE) + seen(later, Arrival.NEW))
        .toMap() + seen(fresh[2], Arrival.CHANGED)
    private val decisions = mapOf(
        later.path to
            ReviewDecision(later.path, ContentVersion.of(later), ReviewDecision.Kind.LATER, NOW, NOW + 7 * DAY),
    )

    val full = DownloadsUi(DownloadsReview.of(summary, ledger, decisions, NOW))
    val nothingNew = DownloadsUi(DownloadsReview())
    val firstLook = DownloadsUi(DownloadsReview(existing = full.review.existing), firstLook = true)
    val stale = DownloadsUi(DownloadsReview(), upToDate = false)

    fun state(ui: DownloadsUi?, allFiles: Boolean? = true) = HomeUiState(
        totalBytes = OwnerPhone.home.totalBytes,
        freeBytes = OwnerPhone.home.freeBytes,
        mediaAccess = MediaAccess.FULL,
        allFiles = allFiles,
        scan = ScanState.Done(items.size, items.sumOf { it.size }, complete = ui?.upToDate != false),
        summary = summary,
        downloads = ui,
        lastCheckedAt = NOW - DAY,
    )
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MaintenanceS5ScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private var state by mutableStateOf(DownloadsPhone.state(DownloadsPhone.full))
    private val calls = mutableListOf<String>()
    private val actions = DownloadsActions(
        onKeep = { calls += "keep ${it.map { p -> p.substringAfterLast('/') }}" },
        onLater = { paths, due -> calls += "later ${paths.size} in ${(due - DownloadsPhone.NOW) / 86_400_000.0}" },
        onUndo = { calls += "undo ${it.before.size}" },
        onNoticeDone = { calls += "done" },
        onScanAgain = { calls += "scan" },
        onOpenSystemDownloads = { calls += "system" },
    )

    private fun show() = compose.setContent {
        KeepClearTheme(reducedMotion = true) {
            CompositionLocalProvider(LocalClock provides { DownloadsPhone.NOW }) {
                AppScreens(
                    state = state,
                    onOpen = { state = Nav.open(state, it) },
                    onBack = { state = Nav.back(state) },
                    home = {
                        HomeScreen(
                            state,
                            showDebugTools = false,
                            actions = HomeActions(onOpenDownloads = { state = Nav.open(state, Screen.Downloads) }),
                        )
                    },
                    selectionActions = SelectionActions(
                        onSelect = { key, paths -> state = state.copy(selections = state.selections + (key to paths)) },
                    ),
                    downloadsActions = actions,
                )
            }
        }
    }

    private fun openGroup(id: String) {
        state = state.copy(screens = listOf(Screen.Home, Screen.Downloads, Screen.Group(id, Category.REVIEW)))
    }

    @Test
    fun `Home says what waits in one line, and it leads to lists where nothing is selected`() {
        show()
        compose.onNodeWithTag("openDownloads").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("downloadsLine", useUnmergedTree = true).assertTextContains("6 files", substring = true)
        compose.onNodeWithTag("openDownloads").performClick()
        val list = compose.onNodeWithTag("downloads")
        for (id in listOf("installers", "archives", "documents", "other", "existing")) {
            list.performScrollToNode(hasTestTag("group_downloads_$id"))
        }
        list.performScrollToNode(hasTestTag("downloadsLater"))
        list.performScrollToNode(hasTestTag("group_downloads_installers"))
        compose.onNodeWithTag("group_downloads_installers").performClick()
        compose.onNodeWithTag("grid").assertIsDisplayed()
        compose.onAllNodesWithTag("deleteSelected").assertCountEquals(0)
        compose.onAllNodesWithTag("keepVersion").assertCountEquals(0)
    }

    @Test
    fun `every state has its own words, and a stale list can be scanned again from there`() {
        show()
        val line = compose.onNodeWithTag("downloadsLine", useUnmergedTree = true)
        for ((ui, text) in listOf(
            DownloadsPhone.nothingNew to "Nothing new since your last review.",
            DownloadsPhone.firstLook to
                "KeepClear now knows what is in Downloads. Files that arrive from now on will show here.",
            DownloadsPhone.stale to
                "This scan didn't finish or couldn't be saved, so new files may be missing here.",
        )) {
            state = DownloadsPhone.state(ui)
            compose.waitForIdle()
            line.assertTextEquals(text)
        }
        state = state.copy(screens = listOf(Screen.Home, Screen.Downloads))
        compose.onNodeWithTag("downloadsStale").assertIsDisplayed()
        compose.onAllNodesWithTag("downloadsEmpty").assertCountEquals(0)
        compose.onNodeWithTag("downloadsScan").performClick()
        assertEquals(listOf("scan"), calls)
        // Before any scan there is no card that promises something.
        state = HomeUiState(mediaAccess = MediaAccess.NONE, lastCheckedAt = DownloadsPhone.NOW)
        compose.waitForIdle()
        compose.onAllNodesWithTag("openDownloads").assertCountEquals(0)
        compose.onNodeWithTag("lastChecked").assertExists()
    }

    @Test
    fun `without All files access the screen says what it can't see`() {
        for (access in listOf(false, null)) {
            if (access == false) show()
            state = DownloadsPhone.state(DownloadsPhone.nothingNew, allFiles = access)
                .copy(screens = listOf(Screen.Home, Screen.Downloads))
            compose.waitForIdle()
            compose.onNodeWithTag("downloadsMediaOnly").assertIsDisplayed()
            // S9: and where the rest can be seen.
            calls.clear()
            compose.onNodeWithTag("downloadsOpenSystem").performClick()
            assertEquals(listOf("system"), calls)
        }
        state = state.copy(allFiles = true)
        compose.waitForIdle()
        compose.onAllNodesWithTag("downloadsMediaOnly").assertCountEquals(0)
        compose.onAllNodesWithTag("downloadsOpenSystem").assertCountEquals(0)
    }

    @Test
    fun `the decisions are for what is selected, and the sheet asks when`() {
        openGroup("downloads_installers")
        show()
        compose.onNodeWithTag("selectAll").performClick()
        compose.onNodeWithTag("keepVersion").performClick()
        compose.onNodeWithTag("remindLater").performClick()
        compose.onNodeWithText("There is no notification.", substring = true).assertExists()
        compose.onNodeWithTag("later_WEEK").performClick()
        assertEquals("keep [maps-11.140.apk, game.xapk]", calls[0])
        assertEquals(true, calls[1].startsWith("later 2 in 6.") || calls[1].startsWith("later 2 in 7."))
        compose.onAllNodesWithTag("laterSheet").assertCountEquals(0)
    }

    @Test
    fun `the review lane's own groups have no download decisions`() {
        state = state.copy(screens = listOf(Screen.Home, Screen.Group("apk_files", Category.REVIEW)))
        show()
        compose.onNodeWithTag("selectAll").performClick()
        compose.onNodeWithTag("deleteSelected").assertExists()
        compose.onAllNodesWithTag("keepVersion").assertCountEquals(0)
    }

    @Test
    fun `U4 one file says when it was seen, what the trash means, and can be decided`() {
        val path = DownloadsPhone.items[2].path
        openGroup("downloads_archives")
        state = Nav.open(state, Screen.Preview(path, "downloads_archives", Category.REVIEW))
        show()
        val preview = compose.onNodeWithTag("preview")
        preview.performScrollToNode(hasTestTag("downloadsSeen"))
        compose.onNodeWithTag("downloadsSeen").assertTextContains("Changed since it was last seen", substring = true)
        preview.performScrollToNode(hasTestTag("keepVersion"))
        compose.onNodeWithText("The space comes back only when the trash is emptied.", substring = true).assertExists()
        compose.onNodeWithTag("keepVersion").performClick()
        assertEquals(listOf("keep [photos-from-dana.zip]"), calls)
        assertEquals(Screen.Group("downloads_archives", Category.REVIEW), state.screens.last())
    }

    @Test
    fun `large files from before open largest first`() {
        openGroup(DownloadsReview.EXISTING)
        show()
        compose.onNodeWithText("Largest first").assertExists()
    }

    @Test
    fun `the notice undoes a decision, and a failed save has nothing to undo`() {
        state =
            state.copy(downloadsNotice = DownloadsNotice(DownloadsNotice.Kind.KEPT, mapOf("/a" to null, "/b" to null)))
        show()
        compose.onNodeWithText("stay as they are now", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("downloadsNoticeUndo").assertTextEquals("Undo").performClick()
        state = state.copy(downloadsNotice = DownloadsNotice(DownloadsNotice.Kind.NOT_SAVED))
        compose.waitForIdle()
        compose.onNodeWithTag("downloadsNoticeUndo").assertTextEquals("Close").performClick()
        assertEquals(listOf("undo 2", "done"), calls)
    }
}
