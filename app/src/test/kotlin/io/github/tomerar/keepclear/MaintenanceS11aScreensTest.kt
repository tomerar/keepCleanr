// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import io.github.tomerar.keepclear.core.common.Bidi
import io.github.tomerar.keepclear.core.designsystem.KeepClearTheme
import io.github.tomerar.keepclear.core.designsystem.component.HERO_NUMBER_TAG
import io.github.tomerar.keepclear.core.model.Category
import io.github.tomerar.keepclear.core.storage.media.MediaAccess
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Maintenance S11a: Home says how much is free, what was checked and one next step, in every state (SCAN-1, UI-8). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h800dp-xhdpi")
class MaintenanceS11aScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private var state by mutableStateOf(HomeStates.downloadsWait)
    private var backupStopped by mutableStateOf(false)
    private val calls = mutableListOf<String>()
    private val actions = HomeActions(
        onRequestMedia = { calls += "media" },
        onPickWhatsApp = { calls += "folder" },
        onScanAgain = { calls += "scan" },
        onCancelScan = { calls += "cancel" },
        onOpenCategory = { calls += "list $it" },
        onOpenBackup = { calls += "backup" },
        onOpenDownloads = { calls += "downloads" },
        onOpenSpace = { calls += "space" },
        onClean = { items, _ -> calls += "clean ${items.size}" },
    )

    private fun content(): @androidx.compose.runtime.Composable () -> Unit = {
        KeepClearTheme(reducedMotion = true) {
            CompositionLocalProvider(
                LocalClock provides { OwnerPhone.NOW },
                LocalThumbnailLoader provides OwnerPhone.thumbnails,
            ) {
                AppScreens(
                    state = state,
                    onOpen = { state = Nav.open(state, it) },
                    onBack = { state = Nav.back(state) },
                    home = {
                        HomeScreen(state, showDebugTools = false, actions = actions, backupStopped = backupStopped)
                    },
                )
            }
        }
    }

    private fun show() = compose.setContent(content())

    private fun SemanticsNodeInteraction.top() = fetchSemanticsNode().boundsInRoot.top

    /** The text on Home, as it is read; numbers and names without their bidi marks. */
    private fun texts(): List<String> = compose.onAllNodes(
        androidx.compose.ui.test.SemanticsMatcher("any text") { SemanticsProperties.Text in it.config },
        useUnmergedTree = true,
    ).fetchSemanticsNodes().flatMap { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }
        .map { t -> t.filterNot { it in '\u2066'..'\u2069' || it == '\u200e' || it == '\u200f' } }

    @Test
    fun `the first screen has the free space, what was checked and one next step, without scrolling`() {
        show()
        compose.onNodeWithTag("hero").assertIsDisplayed()
        compose.onNodeWithTag("spaceLine", useUnmergedTree = true).assertIsDisplayed()
            .assertTextContains("missing", substring = true)
        compose.onNodeWithTag("scope", useUnmergedTree = true).assertIsDisplayed()
        // The whole button, not only its edge.
        val button = compose.onNodeWithTag("reviewDownloads").assertIsDisplayed().fetchSemanticsNode()
        assertEquals(button.size.height.toFloat(), button.boundsInRoot.height, 1f)
        val text = texts()
        // The number and its label are read as one.
        val spoken = compose.onNodeWithTag(HERO_NUMBER_TAG, useUnmergedTree = true).assertIsDisplayed()
            .fetchSemanticsNode().config[SemanticsProperties.ContentDescription].joinToString()
        assertEquals("16.8 GB free of 128.0 GB", Bidi.strip(spoken))
        assertTrue(
            "$text",
            "Checked: today, 11:55 AM" in text.map { it.replace('\u202f', ' ') } && "17,864 files" in text,
        )
        assertTrue("$text", "5 new downloads" in text)
        assertTrue("$text", "956 MB in total. Nothing is selected." in text)
    }

    @Test
    fun `every state has at most one main button, and a next step that says what it is`() {
        show()
        // Filled buttons are the only 56 dp ones (KcButtonDefaults.PrimaryMinHeight).
        val main = setOf(
            "openStoppedBackup",
            "allowAccess",
            "scanNow",
            "reviewDownloads",
            "open_SAFE",
            "bigWinButton",
        )
        val expected = mapOf(
            "starting" to ("step_starting" to null),
            "no_access" to ("step_access" to "allowAccess"),
            "never_scanned" to ("step_firstScan" to "scanNow"),
            "first_scan" to ("step_scanning" to null),
            "downloads" to ("step_downloads" to "reviewDownloads"),
            "rescan" to ("step_downloads" to "reviewDownloads"),
            "stopped" to ("step_scanStopped" to "scanNow"),
            "partial" to ("step_clean" to "open_SAFE"),
            "goal_reached" to ("step_quiet" to null),
            "quiet" to ("step_quiet" to null),
            "nothing_measured" to ("step_clean" to "open_SAFE"),
        )
        assertEquals(expected.keys, HomeStates.all.keys)
        for ((name, s) in HomeStates.all) {
            state = s
            compose.waitForIdle()
            val (step, button) = expected.getValue(name)
            compose.onAllNodesWithTag(step).fetchSemanticsNodes().let { assertEquals("$name: $step", 1, it.size) }
            val shown = main.filter { compose.onAllNodesWithTag(it).fetchSemanticsNodes().isNotEmpty() }
            assertEquals(name, listOfNotNull(button), shown)
        }
    }

    @Test
    fun `the next step leads to its screen and never chooses a file`() {
        show()
        compose.onNodeWithTag("reviewDownloads").performClick()
        state = HomeStates.stopped
        compose.onNodeWithTag("scanNow").performClick()
        state = HomeStates.neverScanned
        compose.onNodeWithTag("scanNow").performClick()
        backupStopped = true
        compose.onNodeWithTag("openStoppedBackup").performClick()
        backupStopped = false
        state = HomeStates.noAccess
        compose.onNodeWithTag("allowAccess").performClick()
        compose.waitForIdle()
        // The reason comes first (ONB-2); nothing was asked of Android yet.
        compose.onNodeWithTag("explainerContinue").assertExists()
        assertEquals(listOf("downloads", "scan", "scan", "backup"), calls)
        assertEquals(emptyMap<String, Set<String>>(), state.selections)
    }

    @Test
    fun `cleaning still asks first, with everything in the list`() {
        state = OwnerPhone.home
        show()
        compose.onNodeWithTag("open_SAFE").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("confirmClean").assertExists()
        assertEquals(emptyList<String>(), calls)
    }

    @Test
    fun `what was checked, when and how much can be seen stays next to the numbers`() {
        val scope = mapOf(
            "all folders, except other apps' private" to HomeStates.downloadsWait,
            "photos, videos and audio only" to HomeStates.downloadsWait.copy(allFiles = false),
            "photos, videos, audio and WhatsApp's folder" to
                HomeStates.downloadsWait.copy(allFiles = null, grantedFolders = listOf("/storage/emulated/0/wa")),
            "WhatsApp's folder only" to HomeStates.downloadsWait.copy(
                allFiles = null,
                mediaAccess = MediaAccess.NONE,
                grantedFolders = listOf("/storage/emulated/0/wa"),
            ),
            "only the photos you picked" to HomeStates.partial,
        )
        show()
        for ((words, s) in scope) {
            state = s
            compose.waitForIdle()
            compose.onNodeWithTag("scope", useUnmergedTree = true).assertTextContains(words, substring = true)
        }
        // Some photos only: a way to change it, which explains first.
        compose.onNodeWithTag("changeAccess").assertExists()
        // The scan that just ended missed something; the last one that didn't is named apart.
        assertTrue(texts().any { "some files may be missing" in it })
        compose.onNodeWithTag("lastChecked", useUnmergedTree = true)
            .assertTextContains("Last full scan", substring = true)
        state = HomeStates.noAccess
        compose.waitForIdle()
        compose.onNodeWithTag("scanLine").assertDoesNotExist()
    }

    @Test
    fun `a scan runs without moving anything, and can be stopped`() {
        show()

        fun places() = listOf("hero", "step_downloads", "lanes", "more").map { compose.onNodeWithTag(it).top() }
        val before = places()
        state = HomeStates.rescan
        compose.waitForIdle()
        assertEquals(before, places())
        compose.onNodeWithTag("cancelScan").performClick()
        state = HomeStates.downloadsWait
        compose.waitForIdle()
        assertEquals(before, places())
        compose.onNodeWithTag("scanAgain").performClick()
        assertEquals(listOf("cancel", "scan"), calls)
    }

    @Test
    fun `after the goal is reached nothing is pushed, and everything can still be opened`() {
        state = HomeStates.goalReached
        show()
        compose.onNodeWithTag("stepTitle", useUnmergedTree = true).assertTextContains("Nothing urgent")
        compose.onNodeWithTag("spaceLine", useUnmergedTree = true).assertTextContains("Enough space", substring = true)
        for (tag in listOf("list_SAFE", "open_REVIEW", "open_MOVE", "openDownloads", "openSpace")) {
            compose.onNodeWithTag(tag).performScrollTo().performClick()
        }
        assertEquals(
            listOf("list ${Category.SAFE}", "list ${Category.REVIEW}", "backup", "downloads", "space"),
            calls,
        )
    }

    @Test
    fun `no name of a file is ever on Home`() {
        show()
        for ((name, s) in HomeStates.all) {
            state = s
            compose.waitForIdle()
            val names = (DownloadsPhone.items.map { it.path } + OwnerPhone.items.take(50).map { it.item.path })
                .map { it.substringAfterLast('/') }
            val text = texts()
            assertEquals(name, emptyList<String>(), names.filter { n -> text.any { n in it } })
        }
    }

    @Test
    fun `Back returns to the same place, also after the phone is turned`() {
        val restore = StateRestorationTester(compose)
        restore.setContent(content())
        compose.onNodeWithTag("openDownloads").performScrollTo()
        val place = compose.onNodeWithTag("openDownloads").top()
        assertTrue(
            compose.onNodeWithTag("homeScreen").fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
                .value() > 0f,
        )
        state = Nav.open(state, Screen.Downloads)
        compose.waitForIdle()
        compose.onNodeWithTag("homeScreen").assertDoesNotExist()
        state = Nav.back(state)
        compose.waitForIdle()
        assertEquals(place, compose.onNodeWithTag("openDownloads").top(), 1f)
        restore.emulateSavedInstanceStateRestore()
        assertEquals(place, compose.onNodeWithTag("openDownloads").top(), 1f)
    }

    @Test
    @Config(sdk = [36], qualifiers = "iw-w320dp-h640dp-xhdpi", fontScale = 2f)
    fun `a small phone with the largest text scrolls to everything, and every target is big enough`() {
        show()
        for ((name, s) in HomeStates.all) {
            state = s
            compose.waitForIdle()
            val targets = compose.onAllNodes(hasClickAction()).fetchSemanticsNodes()
            val small = targets.filter { n ->
                n.touchBoundsInRoot.let { it.width < 47.5.dp.px() || it.height < 47.5.dp.px() }
            }
            assertEquals(
                name,
                emptyList<String>(),
                small.filter { it.touchBoundsInRoot.height > 0f && it.boundsInRoot.height >= it.size.height - 1f }
                    .map { it.config.getOrNull(SemanticsProperties.TestTag) ?: "#${it.id}" },
            )
        }
        state = HomeStates.stopped
        compose.waitForIdle()
        for (tag in listOf("openSpace", "scanNow", "open_MOVE", "openDownloads")) {
            val node = compose.onNodeWithTag(tag).performScrollTo().assertIsDisplayed().fetchSemanticsNode()
            assertTrue(tag, node.boundsInRoot.left >= 0 && node.boundsInRoot.right <= 320.dp.px())
        }
    }

    private fun androidx.compose.ui.unit.Dp.px() = with(compose.density) { toPx() }

    @Test
    fun `TalkBack reads each row once, as one button with its name and numbers`() {
        show()
        compose.onNodeWithTag("open_REVIEW").performScrollTo().assert(
            hasClickAction() and hasText("Choose what to delete") and hasText("2,931 files", substring = true),
        )
        // The strip says in words what its colours show, and the step's title is a heading.
        val spoken = compose.onNodeWithTag("storage").fetchSemanticsNode()
            .config[SemanticsProperties.ContentDescription].joinToString()
        assertTrue(spoken, "Clean now" in spoken && "Back up" in spoken)
        assertTrue(
            SemanticsProperties.Heading in
                compose.onNodeWithTag("stepTitle", useUnmergedTree = true).fetchSemanticsNode().config,
        )
        assertTrue(SemanticsActions.OnClick in compose.onNodeWithTag("openSpace").fetchSemanticsNode().config)
        compose.onAllNodes(hasTestTag("downloadsLine"), useUnmergedTree = true).fetchSemanticsNodes().let {
            assertEquals(1, it.size)
        }
    }
}
