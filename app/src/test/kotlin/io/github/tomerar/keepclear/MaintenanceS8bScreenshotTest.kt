// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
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

/** Maintenance S8b (UI-3): the user's own groups in {en, he} × {light, dark}; Hebrew at 200% too. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h800dp-xhdpi")
class MaintenanceS8bScreenshotTest(private val locale: String, private val night: Boolean) {
    @get:Rule
    val compose = createComposeRule()

    private val hebrew get() = locale == "iw"

    private fun capture(
        name: String,
        screen: Screen,
        ui: FileGroupsUi = GroupsPhone.ui(hebrew),
        fontScale: Float = 1f,
        then: () -> Unit = {},
    ) {
        val s = Shots(compose, locale, night, fontScale = fontScale)
        val state = DownloadsPhone.state(DownloadsPhone.full).copy(screens = listOf(Screen.Home, screen))
        s.show { AppScreens(state, onOpen = {}, onBack = {}, home = {}, fileGroups = FileGroupsHost(ui)) }
        then()
        s.capture(name)
    }

    @Test
    fun list() {
        capture("groups", Screen.FileGroups)
    }

    @Test
    fun group() {
        capture("group_papers", Screen.FileGroup("papers"))
    }

    @Test
    fun file() {
        capture("group_file", Screen.FileGroup("papers")) {
            compose.onNode(hasTestTag("groupFile") and hasText("boarding-pass.pdf", substring = true))
                .performSemanticsAction(SemanticsActions.OnClick)
        }
    }

    @Test
    fun form() {
        capture("group_form", Screen.FileGroupForm("papers"))
    }

    @Test
    fun preview() {
        val rule = GroupsPhone.group("big", hebrew).rule
        capture("group_form_preview", Screen.FileGroupForm("big"), GroupsPhone.ui(hebrew, rule)) {
            compose.onNodeWithTag("groupForm").performScrollToNode(hasTestTag("saveGroup"))
        }
    }

    @Test
    fun home() {
        val s = Shots(compose, locale, night)
        val state = OwnerPhone.home.copy(trash = OwnerPhone.trash)
        s.show {
            AppScreens(state, onOpen = {}, onBack = {}, home = {
                HomeScreen(state, showDebugTools = false, fileGroups = GroupsPhone.ui(hebrew))
            })
        }
        compose.onNodeWithTag("homeScreen").performScrollToNode(hasTestTag("openGroups"))
        s.capture("groups_home")
    }

    @Test
    @Config(sdk = [36], qualifiers = "w320dp-h640dp-xhdpi")
    fun smallPhoneLargeText() {
        if (night || !hebrew) return
        capture("groups", Screen.FileGroups, fontScale = 2f)
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0} night={1}")
        fun parameters() = listOf("en", "iw").flatMap { l -> listOf(false, true).map { arrayOf<Any>(l, it) } }
    }
}
