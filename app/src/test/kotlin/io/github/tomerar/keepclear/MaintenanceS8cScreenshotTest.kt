// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import io.github.tomerar.keepclear.engine.classify.AppInfo
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Maintenance S8c (UI-3): apps without a record of use, and one app's space, in {en, he} × {light, dark}. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h800dp-xhdpi")
class MaintenanceS8cScreenshotTest(private val locale: String, private val night: Boolean) {
    @get:Rule
    val compose = createComposeRule()

    private val day = 86_400_000L

    private fun show(fontScale: Float = 1f, missing: Boolean = false): Shots {
        val s = Shots(compose, locale, night, fontScale = fontScale)
        val quiet = AppInfo("com.example.compass", "Compass", 45_000_000, 9_000_000, 2_000_000, null, 0)
        val apps = OwnerPhone.apps.filter { OwnerPhone.NOW - (it.lastUsedMillis ?: 0) < 30 * day } + quiet
        val state = OwnerPhone.home.copy(
            tab = Tab.APPS,
            screens = listOf(Screen.Apps),
            trash = OwnerPhone.trash,
            appsInfo = apps,
            appsLoaded = true,
            screenMissing = missing,
        )
        s.show { AppScreens(state, onOpen = {}, onBack = {}, home = {}) }
        return s
    }

    @Test
    fun unknownUse() {
        val s = show(missing = true)
        compose.onNodeWithTag("apps").performScrollToNode(hasTestTag("openStorage"))
        s.capture("apps_unknown")
    }

    private fun guide(fontScale: Float = 1f) {
        val s = show(fontScale)
        compose.onNodeWithTag("apps").performScrollToNode(hasTestTag("app_com.spotify.music"))
        compose.onNodeWithTag("app_com.spotify.music").performSemanticsAction(SemanticsActions.OnClick)
        s.capture("apps_guide")
    }

    @Test
    fun oneApp() {
        guide()
    }

    @Test
    @Config(sdk = [36], qualifiers = "w320dp-h640dp-xhdpi")
    fun smallPhoneLargeText() {
        if (night || locale != "iw") return
        guide(fontScale = 2f)
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0} night={1}")
        fun parameters() = listOf("en", "iw").flatMap { l -> listOf(false, true).map { arrayOf<Any>(l, it) } }
    }
}
