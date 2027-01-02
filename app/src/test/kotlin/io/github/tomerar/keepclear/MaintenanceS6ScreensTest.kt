// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import io.github.tomerar.keepclear.core.designsystem.KeepClearTheme
import io.github.tomerar.keepclear.core.model.Category
import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.core.storage.media.MediaAccess
import io.github.tomerar.keepclear.engine.classify.ClassificationSummary
import io.github.tomerar.keepclear.engine.classify.Classifier
import io.github.tomerar.keepclear.engine.classify.DownloadsReview
import io.github.tomerar.keepclear.engine.classify.KindChange
import io.github.tomerar.keepclear.engine.classify.SpaceGoal
import io.github.tomerar.keepclear.engine.classify.SpaceSample
import io.github.tomerar.keepclear.engine.scan.ScanItem
import io.github.tomerar.keepclear.engine.scan.inventory.Arrival
import io.github.tomerar.keepclear.engine.scan.inventory.ContentVersion
import io.github.tomerar.keepclear.engine.scan.inventory.ReviewEntry
import io.github.tomerar.keepclear.engine.trash.TrashEntry
import io.github.tomerar.keepclear.engine.trash.TrashState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneId

/** A made-up phone for the free-space screen (maintenance S6): 128 GB, a goal, and 30 days with gaps. */
internal object SpacePhone {
    private const val GB = SpaceGoal.GB
    private const val DAY = 86_400_000L
    private const val NOW = OwnerPhone.NOW
    private const val ROOT = "/storage/emulated/0"
    private const val TOTAL = 128 * GB

    private fun file(rel: String, size: Long) =
        "$ROOT/$rel".let { ScanItem(KPath.Local(it), it, size, NOW - 400 * DAY) }

    private val app = file("Download/app.apk", 3_200_000_000)
    private val summary = ClassificationSummary.of(
        listOf(
            file("DCIM/.thumbnails/1.jpg", 2_100_000_000),
            app,
            file("Download/old.zip", 1_400_000_000),
            file("DCIM/Camera/film.jpg", 50 * GB),
        ).map { Classifier().classify(it, now = NOW) },
    )

    private val seen = mapOf(
        app.path to ReviewEntry(app.path, "walk", ContentVersion.of(app), Arrival.NEW, NOW - 9 * DAY, NOW - 9 * DAY),
    )

    private fun trashed(id: String, volume: String, size: Long) = TrashEntry(
        id = id,
        originalPath = "$volume/Download/$id.zip",
        trashedPath = "$volume/.KeepClearTrash/20261031/$id/$id.zip",
        volumeRoot = volume,
        size = size,
        mtimeMillis = 1,
        reason = "TRASH",
        deletedAt = NOW,
        expiresAt = NOW + 30 * DAY,
        deletedAtElapsed = 0,
        bootId = "b",
        state = TrashState.ACTIVE,
    )

    /** [free] in tenths of a GB, one a day up to today; 0 is a day without a measurement. */
    private fun days(vararg free: Int): List<SpaceSample> {
        val today = NOW / DAY
        return free.toList().mapIndexedNotNull { i, tenths ->
            val day = today - free.size + 1 + i
            if (tenths == 0) null else SpaceSample(day, day * DAY, tenths * GB / 10, TOTAL)
        }
    }

    private fun state(samples: List<SpaceSample>, goal: Long?) = HomeUiState(
        mediaAccess = MediaAccess.FULL,
        allFiles = true,
        scan = ScanState.Done(4, 1, complete = true),
        summary = summary,
        downloads = DownloadsUi(DownloadsReview.of(summary, seen, emptyMap(), NOW)),
        kindChange = KindChange.TooEarly,
        totalBytes = TOTAL,
        freeBytes = samples.last().free,
        space = SpaceUi.of(samples, goal, NOW, ZoneId.of("UTC")),
        trash = TrashUi(listOf(trashed("a", ROOT, 900_000_000), trashed("b", "/storage/1234-5678", 7 * GB))),
        screens = listOf(Screen.Home, Screen.Space),
    )

    private val falling = days(
        *intArrayOf(412, 405, 398, 0, 0, 380, 371, 369, 352, 340, 333, 0, 318, 420, 411),
        *intArrayOf(402, 394, 0, 377, 366, 359, 350, 340, 332, 321, 313, 304, 295, 287, 279),
    )

    val near = state(falling, goal = 20 * GB)
    val short = state(falling, goal = 50 * GB)
    val noGoal = state(falling, goal = null)
    val firstDay = state(days(279), goal = null)
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MaintenanceS6ScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private var state by mutableStateOf(SpacePhone.short)
    private val calls = mutableListOf<String>()
    private val actions = SpaceActions(
        onGoal = { calls += "goal $it" },
        onClear = { calls += "clear" },
        onOpenTrash = { calls += "trash" },
        onOpenBackup = { calls += "backup" },
    )

    private fun show() = compose.setContent {
        KeepClearTheme(reducedMotion = true) {
            AppScreens(
                state = state,
                onOpen = { state = Nav.open(state, it) },
                onBack = { state = Nav.back(state) },
                home = {
                    HomeScreen(
                        state,
                        showDebugTools = false,
                        actions = HomeActions(onOpenSpace = { state = Nav.open(state, Screen.Space) }),
                    )
                },
                spaceActions = actions,
            )
        }
    }

    private fun on(tag: String) = compose.onNodeWithTag("space").performScrollToNode(hasTestTag(tag))
        .let { compose.onNodeWithTag(tag) }

    private fun plain(text: String) = text.filterNot { it in "\u2066\u2067\u2068\u2069\u200e\u200f" }

    private fun textOf(tag: String) = on(tag).fetchSemanticsNode().config
        .first { it.key.name == "Text" }.value.toString().let(::plain)

    @Test
    fun `Home says what is missing in one line and leads to the screen`() {
        state = state.copy(screens = listOf(Screen.Home))
        show()
        compose.onNodeWithTag("openSpace").performScrollTo().performClick()
        assertEquals(Screen.Space, state.screens.last())
        assertEquals("[22.1 GB missing to your goal of 50.0 GB.]", textOf("goalLine"))
    }

    @Test
    fun `the suggestions add up, lead to the usual screens, and say what is still missing`() {
        show()
        // 22.1 - 0.9 (the phone's trash, not the card's) - 2.1 - 3.2 - 1.4; the photos only count once backed up.
        val cover = textOf("suggestCover")
        assertEquals(cover, true, "could free up to 7.6 GB. 14.5 GB would still be missing" in cover)

        fun go(tag: String) {
            on("suggest_$tag").performClick()
            compose.onNodeWithTag("suggestOpen").performClick()
        }
        on("suggest_TRASH").assertTextContains("900 MB", substring = true)
        go("TRASH")
        go("BACK_UP")
        assertEquals(listOf("trash", "backup"), calls)
        go("CLEAN")
        assertEquals(Screen.CategoryList(Category.SAFE), state.screens.last())
        assertEquals(emptyMap<String, Set<String>>(), state.selections)
        state = Nav.back(state)
        go("DOWNLOADS")
        assertEquals(Screen.Downloads, state.screens.last())
    }

    @Test
    fun `a reached goal offers nothing to delete`() {
        state = SpacePhone.near
        show()
        assertEquals("[Enough space for your goal of 20.0 GB.]", textOf("goalLine"))
        compose.onNodeWithTag("suggest_CLEAN").assertDoesNotExist()
        compose.onNodeWithTag("suggestCover").assertDoesNotExist()
        // Only what waits for a decision is still there.
        on("suggest_DOWNLOADS")
        val trend = textOf("spaceTrend")
        assertEquals(trend, true, "This is an estimate." in trend && "Down by about" in trend)
    }

    @Test
    fun `T14 only a possible goal can be saved`() {
        state = SpacePhone.noGoal
        show()
        on("setGoal").performClick()
        compose.onNodeWithTag("saveGoal").assertIsNotEnabled()
        for (wrong in listOf("0", "129", "3.5", "-1", "many")) {
            compose.onNodeWithTag("goalField").performTextReplacement(wrong)
            compose.onNodeWithTag("saveGoal").assertIsNotEnabled()
            compose.onNodeWithTag("goalInvalid", useUnmergedTree = true).assertExists()
        }
        compose.onNodeWithTag("goalField").performTextReplacement("40")
        compose.onNodeWithTag("saveGoal").assertIsEnabled().performClick()
        assertEquals(listOf("goal ${40 * SpaceGoal.GB}"), calls)
        compose.onNodeWithTag("goalSheet").assertDoesNotExist()
    }

    @Test
    fun `a goal can be removed, and the measurements cleared only after asking`() {
        show()
        on("removeGoal").performClick()
        on("clearSpace").performClick()
        compose.onNodeWithTag("clearSpaceSheet").assertIsDisplayed()
        assertEquals(listOf("goal null"), calls)
        compose.mainClock.advanceTimeBy(CONFIRM_READY_MILLIS)
        compose.onNodeWithTag("confirmClearSpace").performClick()
        assertEquals(listOf("goal null", "clear"), calls)
    }

    @Test
    fun `every measured day is a line of text, and the chart says its numbers`() {
        show()
        on("spaceLineChart")
        val spoken = compose.onNodeWithTag("spaceLineChart").fetchSemanticsNode().config
            .first { it.key.name == "ContentDescription" }.value.toString().let(::plain)
        assertEquals(spoken, true, "Lowest 27.9 GB, highest 42.0 GB, last 27.9 GB" in spoken)
        on("spaceDetails").performClick()
        compose.onNodeWithTag("spaceDaysSheet").assertIsDisplayed()
    }

    @Test
    fun `the first day shows no line and no estimate, and before a scan nothing is promised`() {
        state = SpacePhone.firstDay
        show()
        on("spaceFirstDay").assertTextEquals("The first measurement is from today. A line shows after another day.")
        compose.onNodeWithTag("spaceTrend").assertDoesNotExist()
        state = SpacePhone.short.copy(summary = null)
        on("suggestAfterScan").assertIsDisplayed()
    }
}
