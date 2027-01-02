// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import io.github.tomerar.keepclear.core.model.Category
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Maintenance S5 and S11b (UI-3): the Home entry, the Downloads list in its views and states, a selection with its
 * decisions and one file, in {en, he} × {light, dark}; and the list and decisions in Hebrew at 200% on a 320 dp phone.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h800dp-xhdpi")
class MaintenanceS5ScreenshotTest(private val locale: String, private val night: Boolean) {
    @get:Rule
    val compose = createComposeRule()

    private val file = Screen.Preview(DownloadsPhone.items[0].path, Downloads.LIST, Category.REVIEW)

    private fun Shots.app(state: HomeUiState) = show {
        AppScreens(state = state, onOpen = {}, onBack = {}, home = { HomeScreen(state, showDebugTools = false) })
    }

    private fun on(vararg screens: Screen) =
        DownloadsPhone.state(DownloadsPhone.full).copy(screens = listOf(Screen.Home) + screens)

    /** Without a touch: a touch leaves a fading ripple, and how much of it is in the picture depends on the machine. */
    private fun press(tag: String) = compose.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick)

    private fun selected(s: Shots) {
        s.app(on(Screen.Downloads))
        compose.onNodeWithTag("downloads").performScrollToNode(hasTestTag("type_INSTALLERS"))
        press("type_INSTALLERS")
        compose.onNodeWithTag("downloads").performScrollToNode(hasTestTag("selectAll"))
        press("selectAll")
    }

    @Test
    fun home() {
        val s = Shots(compose, locale, night)
        s.app(on())
        compose.onNodeWithTag("openDownloads").performScrollTo()
        s.capture("downloads_home")
    }

    @Test
    fun overview() {
        val s = Shots(compose, locale, night)
        s.app(on(Screen.Downloads))
        s.capture("downloads")
    }

    @Test
    fun firstLook() {
        val s = Shots(compose, locale, night)
        s.app(
            DownloadsPhone.state(DownloadsPhone.firstLook, allFiles = false)
                .copy(screens = listOf(Screen.Home, Screen.Downloads)),
        )
        s.capture("downloads_first")
    }

    @Test
    fun everyState() {
        val s = Shots(compose, locale, night)
        s.app(DownloadsPhone.state(DownloadsPhone.everyState).copy(screens = listOf(Screen.Home, Screen.Downloads)))
        press("view_ALL")
        compose.onNodeWithTag("downloads").performScrollToNode(hasTestTag("download_keys-backup.zip"))
        s.capture("downloads_all")
    }

    @Test
    fun nothingNew() {
        val s = Shots(compose, locale, night)
        s.app(DownloadsPhone.state(DownloadsPhone.quiet).copy(screens = listOf(Screen.Home, Screen.Downloads)))
        s.capture("downloads_quiet")
    }

    @Test
    fun interrupted() {
        val s = Shots(compose, locale, night)
        val stale = DownloadsPhone.full.copy(upToDate = false)
        s.app(DownloadsPhone.state(stale).copy(screens = listOf(Screen.Home, Screen.Downloads)))
        s.capture("downloads_stale")
    }

    @Test
    fun decisions() {
        val s = Shots(compose, locale, night)
        selected(s)
        s.capture("downloads_group")
        press("remindLater")
        s.capture("downloads_later")
    }

    @Test
    fun oneFile() {
        val s = Shots(compose, locale, night)
        s.app(on(Screen.Downloads, file))
        compose.onNodeWithTag("preview").performScrollToNode(hasTestTag("keepItem"))
        s.capture("downloads_file")
    }

    @Test
    @Config(sdk = [36], qualifiers = "w320dp-h640dp-xhdpi")
    fun smallPhoneLargeText() {
        if (night || locale != "iw") return
        val s = Shots(compose, locale, night, fontScale = 2f)
        s.app(on(Screen.Downloads))
        s.capture("downloads")
    }

    @Test
    @Config(sdk = [36], qualifiers = "w320dp-h640dp-xhdpi")
    fun smallPhoneLargeTextDecisions() {
        if (night || locale != "iw") return
        val s = Shots(compose, locale, night, fontScale = 2f)
        selected(s)
        s.capture("downloads_group")
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}-night={1}")
        fun params(): List<Array<Any>> = listOf("en", "iw").flatMap { l -> listOf(false, true).map { arrayOf(l, it) } }
    }
}
