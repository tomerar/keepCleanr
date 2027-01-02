// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** S12 (UI-3): the suggestions, one of them explained, and what changed by kind, in {en, he} × {light, dark}. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h800dp-xhdpi")
class MaintenanceS12ScreenshotTest(private val locale: String, private val night: Boolean) {
    @get:Rule
    val compose = createComposeRule()

    private fun Shots.at(tag: String) {
        show { SpaceScreen(SuggestPhone.all, SpaceActions(), {}, {}) }
        compose.onNodeWithTag("space").performScrollToNode(hasTestTag(tag))
    }

    @Test
    fun suggestions() {
        val s = Shots(compose, locale, night)
        s.at("suggestCover")
        s.capture("suggest")
    }

    @Test
    fun explained() {
        val s = Shots(compose, locale, night)
        s.at("suggest_BACK_UP")
        compose.onNodeWithTag("suggest_BACK_UP").performSemanticsAction(SemanticsActions.OnClick)
        s.capture("suggest_backup")
    }

    @Test
    fun changed() {
        val s = Shots(compose, locale, night)
        s.at("whatChanged")
        s.capture("space_changed")
    }

    @Test
    @Config(sdk = [36], qualifiers = "w320dp-h640dp-xhdpi")
    fun smallPhoneLargeText() {
        if (night || locale != "iw") return
        val s = Shots(compose, locale, night, fontScale = 2f)
        s.at("suggest_screenshots")
        compose.onNodeWithTag("suggest_screenshots").performSemanticsAction(SemanticsActions.OnClick)
        s.capture("suggest_group")
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0} night={1}")
        fun parameters() = listOf("en", "iw").flatMap { l -> listOf(false, true).map { arrayOf<Any>(l, it) } }
    }
}
