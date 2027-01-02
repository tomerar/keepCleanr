// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import io.github.tomerar.keepclear.engine.classify.ClassificationSummary
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Maintenance S8d (UI-3): the free-space screen with the way to similar photos, in {en, he} × {light, dark}. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h800dp-xhdpi")
class MaintenanceS8dScreenshotTest(private val locale: String, private val night: Boolean) {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun compare() {
        val s = Shots(compose, locale, night)
        val phone = SpacePhone.short
        val items = phone.summary!!.groups.flatMap { it.items } + (1..3).map { GalleryFakes.photo(it) }
        val state = phone.copy(summary = ClassificationSummary.of(items))
        s.show { AppScreens(state = state, onOpen = {}, onBack = {}, home = {}) }
        compose.onNodeWithTag("space").performScrollToNode(hasTestTag(GALLERY_ENTRY_TAG))
        s.capture("space_compare")
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0} night={1}")
        fun parameters() = listOf("en", "iw").flatMap { l -> listOf(false, true).map { arrayOf<Any>(l, it) } }
    }
}
