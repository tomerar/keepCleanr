// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import io.github.tomerar.keepclear.core.designsystem.KeepClearTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Made-up files a user picked. */
object ChosenFixture {
    private const val DOWNLOAD = "/storage/emulated/0/Download"

    private fun file(
        name: String,
        mb: Double,
        days: Int,
        place: String? = "$DOWNLOAD/$name",
        onPhone: Boolean = true,
    ) = ChosenFile(
        "content://$days/$name",
        name,
        (mb * 1_000_000).toLong(),
        OwnerPhone.NOW - days * OwnerPhone.DAY,
        place,
        onPhone,
    )

    private val installer = file("maps-11.140.apk", 182.0, 210)
    private val manual = file("מדריך למשתמש.pdf", 48.2, 90)
    private val manualAgain = file("מדריך למשתמש (1).pdf", 48.2, 12)
    private val invoice = file("invoice-2026.pdf", 1.4, 30)
    private val invoiceToo = invoice.copy(uri = "content://x/invoice-2026.pdf", place = null)
    private val shared = file("shared report.docx", 3.1, 5, place = null, onPhone = false)

    val ready = ChosenUi(
        ChosenPhase.READY,
        ChosenUi.sorted(listOf(installer, manual, manualAgain, invoice, invoiceToo, shared)),
    )
    val comparing = ready.copy(phase = ChosenPhase.COMPARING, compared = 1, toCompare = 4)
    val done = ready.copy(
        phase = ChosenPhase.DONE,
        same = listOf(ChosenUi.same(listOf(manual, manualAgain)), ChosenUi.same(listOf(invoice, invoiceToo))),
        compared = 4,
        toCompare = 4,
    )
}

/** S13a: the way in and the screen's states. It offers no way to select or delete. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h4000dp")
class MaintenanceS13aScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<String>()
    private var ui by mutableStateOf(ChosenUi())
    private val actions = ChosenActions(
        onPick = { calls += "pick" },
        onCompare = { calls += "compare" },
        onStop = { calls += "stop" },
        onLeave = { calls += "leave" },
        onOpenSystemDownloads = { calls += "downloads" },
    )

    private fun tap(tag: String) {
        compose.onNodeWithTag(tag).performClick()
        compose.waitForIdle()
    }

    @Test
    fun `each state has its next step, and none of them deletes`() {
        compose.setContent { KeepClearTheme { ChosenFilesScreen(ui, actions) { } } }
        tap("chosenPick")
        ui = ChosenFixture.ready
        compose.waitForIdle()
        compose.onAllNodesWithTag("chosenFile").assertCountEquals(6)
        compose.onNodeWithTag("chosenElsewhere").assertExists()
        tap("chosenCompare")
        ui = ChosenFixture.comparing
        compose.waitForIdle()
        tap("chosenStop")
        ui = ChosenFixture.done
        compose.waitForIdle()
        compose.onAllNodesWithTag("chosenSame").assertCountEquals(2)
        compose.onAllNodesWithTag("chosenMaybeOne", useUnmergedTree = true).assertCountEquals(1)
        tap("chosenOpenSystem")
        assertEquals(listOf("pick", "compare", "stop", "downloads"), calls)
        ui = ChosenUi(ChosenPhase.LOOKING)
        compose.waitForIdle()
        compose.onNodeWithTag("chosenPick").assertIsNotEnabled()
        ui = ChosenUi(gone = 3)
        compose.waitForIdle()
        compose.onNodeWithTag("chosenGone").assertExists()
        compose.onAllNodesWithTag("chosenFile").assertCountEquals(0)
    }

    @Test
    fun `leaving the screen forgets the files`() {
        var shown by mutableStateOf(true)
        compose.setContent { KeepClearTheme { if (shown) ChosenFilesScreen(ui, actions) { } } }
        compose.waitForIdle()
        shown = false
        compose.waitForIdle()
        assertEquals(listOf("leave"), calls)
    }

    @Test
    fun `it is offered in Downloads only where KeepClear can't see everything`() {
        var state by mutableStateOf(
            DownloadsPhone.state(DownloadsPhone.full).copy(screens = listOf(Screen.Home, Screen.Downloads)),
        )
        compose.setContent {
            KeepClearTheme(reducedMotion = true) {
                AppScreens(
                    state = state,
                    onOpen = { state = Nav.open(state, it) },
                    onBack = { state = Nav.back(state) },
                    home = { },
                    downloadsActions = DownloadsActions(
                        onChooseFiles = { state = Nav.open(state, Screen.ChosenFiles) },
                    ),
                    chosen = ChosenHost(value = ChosenFixture.ready, actions = actions),
                )
            }
        }
        state = state.copy(allFiles = true)
        compose.waitForIdle()
        compose.onNodeWithTag("downloadsChooseFiles").assertDoesNotExist()
        state = state.copy(allFiles = false)
        compose.waitForIdle()
        tap("downloadsChooseFiles")
        assertEquals(Screen.ChosenFiles, state.screens.last())
        compose.onNodeWithTag("chosenTotal").assertExists()
    }
}

/** S13a (UI-3, A11Y-1): in {en, he} × {light, dark}, and on a small phone with the largest text. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h800dp-xhdpi")
class MaintenanceS13aScreenshotTest(private val locale: String, private val night: Boolean) {
    @get:Rule
    val compose = createComposeRule()

    private fun shoot(name: String, ui: ChosenUi, fontScale: Float = 1f) {
        val s = Shots(compose, locale, night, fontScale = fontScale)
        s.show { ChosenFilesScreen(ui, ChosenActions()) { } }
        s.capture(name)
    }

    @Test
    fun empty() {
        shoot("chosen_empty", ChosenUi())
    }

    @Test
    fun ready() {
        shoot("chosen_ready", ChosenFixture.ready)
    }

    @Test
    @Config(sdk = [36], qualifiers = "w360dp-h1500dp-xhdpi")
    fun done() {
        shoot("chosen_done", ChosenFixture.done)
    }

    @Test
    @Config(sdk = [36], qualifiers = "w320dp-h640dp-xhdpi")
    fun small() {
        if (!night && locale == "iw") shoot("chosen_done", ChosenFixture.done, 2f)
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0} night={1}")
        fun cases() = listOf("en", "iw").flatMap { l -> listOf(arrayOf<Any>(l, false), arrayOf<Any>(l, true)) }
    }
}
