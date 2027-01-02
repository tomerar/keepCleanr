// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import io.github.tomerar.keepclear.core.storage.media.MediaAccess
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** S10c (UI-3): "Exact copies" in {en, he} × {light, dark}, and in Hebrew at 200% on a 320 dp phone. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h800dp-xhdpi")
class MaintenanceS10cScreenshotTest(private val locale: String, private val night: Boolean) {
    @get:Rule
    val compose = createComposeRule()

    private fun Shots.copies(ui: CopiesUi, state: HomeUiState = CopiesPhone.state()) = show {
        AppScreens(state = state, onOpen = {}, onBack = {}, home = {}, copies = CopiesHost(value = ui))
    }

    private fun Shots.chosen() {
        copies(CopiesPhone.done)
        for (copy in CopiesPhone.film.copies.drop(1)) {
            val tag = "select_${copy.path.substringAfterLast('/')}"
            compose.onNodeWithTag("copies").performScrollToNode(hasTestTag(tag))
            // Without a touch: a touch leaves a fading ripple.
            compose.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick)
        }
    }

    @Test
    fun ready() {
        val s = Shots(compose, locale, night)
        s.copies(CopiesPhone.ready, CopiesPhone.state().copy(allFiles = false, mediaAccess = MediaAccess.PARTIAL))
        s.capture("copies_ready")
    }

    @Test
    fun running() {
        val s = Shots(compose, locale, night)
        s.copies(CopiesPhone.running)
        s.capture("copies_running")
    }

    @Test
    fun done() {
        val s = Shots(compose, locale, night)
        s.copies(CopiesPhone.done)
        s.capture("copies")
    }

    @Test
    fun chosen() {
        val s = Shots(compose, locale, night)
        s.chosen()
        s.capture("copies_chosen")
    }

    @Test
    fun onlyMemories() {
        val s = Shots(compose, locale, night)
        s.copies(CopiesPhone.onlyMemories)
        s.capture("copies_memories")
    }

    @Test
    fun none() {
        val s = Shots(compose, locale, night)
        s.copies(CopiesPhone.none)
        s.capture("copies_none")
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun largeText() {
        if (locale != "iw" || night) return
        val s = Shots(compose, locale, night, fontScale = 2f)
        s.chosen()
        s.capture("copies_chosen")
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0} night={1}")
        fun cases() = listOf("en", "iw").flatMap { l -> listOf(false, true).map { arrayOf<Any>(l, it) } }
    }
}
