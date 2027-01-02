// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Maintenance S8a (UI-3): "Can you rely on your backup?" in {en, he} × {light, dark}; Hebrew at 200% too. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h800dp-xhdpi")
class MaintenanceS8aScreenshotTest(private val locale: String, private val night: Boolean) {
    @get:Rule
    val compose = createComposeRule()

    private fun capture(name: String, move: MoveUiState, fontScale: Float = 1f) {
        val s = Shots(compose, locale, night, fontScale = fontScale)
        val state = OwnerPhone.home.copy(tab = Tab.BACKUP, screens = listOf(Screen.Backup), trash = OwnerPhone.trash)
        s.show { AppScreens(state = state, onOpen = {}, onBack = {}, home = {}, move = move) }
        compose.onNodeWithTag("moveScreen").performScrollToNode(hasTestTag("backupGuide"))
        s.capture(name)
    }

    @Test
    fun first() {
        capture("guide_first", MoveUiState())
    }

    @Test
    fun copied() {
        capture("guide_copied", MoveUiState(jobs = listOf(GuidePhone.copied)))
    }

    @Test
    fun guest() {
        capture("guide_guest", MoveUiState(jobs = listOf(GuidePhone.guest), trial = TrialUi.NotThere("j1")))
    }

    @Test
    fun passed() {
        capture("guide_passed", MoveUiState(jobs = listOf(GuidePhone.checked), lastTrial = GuidePhone.trial()))
    }

    @Test
    fun failed() {
        capture("guide_failed", MoveUiState(jobs = listOf(GuidePhone.checked), lastTrial = GuidePhone.trial(1)))
    }

    @Test
    @Config(sdk = [36], qualifiers = "w320dp-h640dp-xhdpi")
    fun smallPhoneLargeText() {
        if (night || locale != "iw") return
        capture("guide_passed", MoveUiState(jobs = listOf(GuidePhone.checked), lastTrial = GuidePhone.trial()), 2f)
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0} night={1}")
        fun parameters() = listOf("en", "iw").flatMap { l -> listOf(false, true).map { arrayOf<Any>(l, it) } }
    }
}
