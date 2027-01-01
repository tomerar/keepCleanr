// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Maintenance S6 (UI-3): the Home line, the goal and the last 30 days, in {en, he} × {light, dark}; Hebrew at 200% too. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h800dp-xhdpi")
class MaintenanceS6ScreenshotTest(private val locale: String, private val night: Boolean) {
    @get:Rule
    val compose = createComposeRule()

    private fun Shots.app(state: HomeUiState) = show {
        AppScreens(state = state, onOpen = {}, onBack = {}, home = { HomeScreen(state, showDebugTools = false) })
    }

    @Test
    fun home() {
        val s = Shots(compose, locale, night)
        s.app(SpacePhone.short.copy(screens = listOf(Screen.Home)))
        compose.onNodeWithTag("openSpace").performScrollTo()
        s.capture("space_home")
    }

    @Test
    fun missing() {
        val s = Shots(compose, locale, night)
        s.app(SpacePhone.short)
        s.capture("space_missing")
    }

    @Test
    fun reached() {
        val s = Shots(compose, locale, night)
        s.app(SpacePhone.near)
        s.capture("space_reached")
        // Without a touch: its fading ripple would be in the picture on some machines.
        compose.onNodeWithTag("setGoal").performSemanticsAction(SemanticsActions.OnClick)
        s.capture("space_goal")
    }

    @Test
    fun firstDay() {
        val s = Shots(compose, locale, night)
        s.app(SpacePhone.firstDay)
        s.capture("space_first")
    }

    @Test
    @Config(sdk = [36], qualifiers = "w320dp-h640dp-xhdpi")
    fun smallPhoneLargeText() {
        if (night || locale != "iw") return
        val s = Shots(compose, locale, night, fontScale = 2f)
        s.app(SpacePhone.short)
        s.capture("space_missing")
        compose.onNodeWithTag("space").performScrollToNode(hasTestTag("spaceLineChart"))
        s.capture("space_days")
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0} night={1}")
        fun parameters() = listOf("en", "iw").flatMap { l -> listOf(false, true).map { arrayOf<Any>(l, it) } }
    }
}
