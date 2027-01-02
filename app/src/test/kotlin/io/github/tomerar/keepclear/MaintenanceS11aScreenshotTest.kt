// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Maintenance S11a (UI-3): Home in every state, in {en, he} × {light, dark}; a small phone at 200% in Hebrew. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h800dp-xhdpi")
class MaintenanceS11aScreenshotTest(private val locale: String, private val night: Boolean) {
    @get:Rule
    val compose = createComposeRule()

    private fun shot(name: String, state: HomeUiState, font: Float = 1f, backupStopped: Boolean = false) {
        val s = Shots(compose, locale, night, fontScale = font)
        s.show {
            AppScreens(state = state, onOpen = {}, onBack = {}, home = {
                HomeScreen(state, showDebugTools = false, backupStopped = backupStopped)
            })
        }
        s.capture("home_step_$name")
    }

    @Test fun downloads(): Unit = shot("downloads", HomeStates.downloadsWait)

    @Test fun neverScanned(): Unit = shot("never_scanned", HomeStates.neverScanned)

    @Test fun rescan(): Unit = shot("rescan", HomeStates.rescan)

    @Test fun stopped(): Unit = shot("stopped", HomeStates.stopped)

    @Test fun partial(): Unit = shot("partial", HomeStates.partial)

    @Test fun goalReached(): Unit = shot("goal_reached", HomeStates.goalReached)

    @Test fun backupStopped(): Unit = shot("backup_stopped", HomeStates.downloadsWait, backupStopped = true)

    @Test
    fun theRestIsSaidOnce() {
        if (night) return
        shot("first_scan", HomeStates.firstScan)
    }

    @Test
    fun quiet() {
        if (night) return
        shot("quiet", HomeStates.quiet)
    }

    @Test
    @Config(sdk = [36], qualifiers = "w320dp-h640dp-xhdpi")
    fun smallPhoneLargeText() {
        if (night || locale != "iw") return
        shot("small", HomeStates.stopped, font = 2f)
        compose.onNodeWithTag("scanNow").performScrollTo()
        Shots(compose, locale, night, fontScale = 2f).capture("home_step_small_button")
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0} night={1}")
        fun parameters() = listOf("en", "iw").flatMap { l -> listOf(false, true).map { arrayOf<Any>(l, it) } }
    }
}
