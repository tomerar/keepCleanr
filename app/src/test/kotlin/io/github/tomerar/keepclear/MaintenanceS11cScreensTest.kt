// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import io.github.tomerar.keepclear.core.designsystem.KeepClearTheme
import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.engine.classify.Classifier
import io.github.tomerar.keepclear.engine.classify.SpaceSample
import io.github.tomerar.keepclear.engine.scan.ScanItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** S11c: what the other journeys have in common: one clear target per row, one place for a button, places in words. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h800dp")
class MaintenanceS11cScreensTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun show(content: @Composable () -> Unit) =
        compose.setContent { KeepClearTheme(reducedMotion = true) { content() } }

    private fun role(role: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)

    private fun item(path: String) = Classifier().classify(
        ScanItem(KPath.Local(path), path, 4_000_000, OwnerPhone.NOW - 90 * OwnerPhone.DAY),
        now = OwnerPhone.NOW,
    )

    @Test
    fun `the intro's button stays in one place on every page, and each page starts at its top`() {
        show { IntroScreen({}) }
        val first = compose.onNodeWithTag("introNext").getUnclippedBoundsInRoot()
        repeat(2) {
            compose.onNodeWithTag("introNext").performClick()
            val now = compose.onNodeWithTag("introNext").getUnclippedBoundsInRoot()
            assertEquals(first.top, now.top)
            assertEquals(first.bottom, now.bottom)
        }
        compose.onNodeWithTag("introArt_BACKUP").assertIsDisplayed()
    }

    @Test
    fun `a switch in Settings is its whole row, read as one item with its state`() {
        var on by mutableStateOf(false)
        show {
            SettingsScreen(
                testModeOn = false,
                onTestModeOn = {},
                onTestModeOff = {},
                onBack = {},
                actions = SettingsActions(keepOriginalsInTrash = on, onKeepOriginalsInTrash = { on = it }),
            )
        }
        compose.onNodeWithTag("settings").performScrollToNode(hasTestTag("keepOriginalsSwitch"))
        val row = compose.onNodeWithTag("keepOriginalsSwitch")
        row.assert(role(Role.Switch)).assertIsOff().assertWidthIsAtLeast(280.dp)
            .assertTextContains("trash", substring = true, ignoreCase = true)
        row.performClick().assertIsOn()
        assertTrue(on)
    }

    @Test
    fun `Settings is in groups, each with a heading, and no setting is lost`() {
        show {
            SettingsScreen(
                testModeOn = false,
                onTestModeOn = {},
                onTestModeOff = {},
                onBack = {},
                actions = SettingsActions(trashBytes = 1_000_000),
            )
        }
        val heading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
        for (title in listOf(
            "Language",
            "Help and getting files back",
            "Reminders and checks",
            "Cleaning and backup",
            "About",
            "Advanced",
        )) {
            compose.onNode(heading.and(hasText(title))).assertExists()
        }
        for (tag in listOf(
            "languages",
            "openHelpSettings",
            "getBackTrash",
            "getBackRestore",
            "beforeUninstall",
            "openHistory",
            "openReport",
            "reminderSwitch",
            "checkReminderSwitch",
            "lookSwitch",
            "summarySwitch",
            "keepOriginalsSwitch",
            "swipeSwapSwitch",
            "privacy",
            "openAbout",
            "replayIntro",
            "testModeSwitch",
            "setUpNetwork",
            "openNextcloud",
        )) {
            compose.onAllNodesWithTag(tag).assertCountEquals(1)
        }
    }

    @Test
    fun `an app is one row with its size and last use, and what it keeps is one tap away`() {
        var info: String? = null
        show { AppsScreen(OwnerPhone.apps, OwnerPhone.NOW, AppsActions(onOpenAppInfo = { info = it })) }
        val app = OwnerPhone.apps.first { it.label == "WhatsApp" }
        compose.onNodeWithTag("apps").performScrollToNode(hasTestTag("app_${app.pkg}"))
        compose.onAllNodesWithTag("info_${app.pkg}").assertCountEquals(0)
        compose.onAllNodesWithTag("split_${app.pkg}", useUnmergedTree = true).assertCountEquals(0)
        compose.onNodeWithTag("app_${app.pkg}").assertTextContains("GB", substring = true).performClick()
        compose.onNodeWithTag("part_DATA").assertIsDisplayed()
        compose.onNodeWithTag("guideAppInfo").performClick()
        assertEquals(app.pkg, info)
    }

    @Test
    fun `one file says its name and its place in words, never a raw path`() {
        val path = "/storage/emulated/0/Pictures/Screenshots/צילום מסך 12.png"
        show { PreviewScreen(item(path), onBack = {}) }
        compose.onNodeWithTag("previewName").assertTextContains("12.png", substring = true)
        compose.onNodeWithTag("path").assertTextContains("Pictures › Screenshots", substring = true)
        compose.onAllNodes(hasText("/storage/", substring = true)).assertCountEquals(0)
    }

    @Test
    fun `the confirmation tells two files with one name apart by their place in words`() {
        val items = listOf("DCIM/Memes/a.zip", "Download/a.zip").map { item("/storage/emulated/0/$it") }
        show { EditableConfirm(items, onRemove = {}, onConfirm = {}, onDismiss = {}) }
        val places = compose.onAllNodesWithTag("confirmFolder", useUnmergedTree = true).fetchSemanticsNodes()
            .map { node -> node.config[SemanticsProperties.Text].joinToString { it.text } }
        assertEquals(2, places.toSet().size)
        assertTrue(places.any { "DCIM › Memes" in it })
        assertFalse(places.any { "/storage" in it })
    }

    @Test
    fun `days without a check are said between the days that have one`() {
        val today = SpacePhone.short.space!!.today
        val space = SpacePhone.short.space.copy(
            samples = listOf(today - 5, today - 1, today)
                .map { SpaceSample(it, it * OwnerPhone.DAY, 20_000_000_000, 128_000_000_000) },
        )
        show { SpaceScreen(SpacePhone.short.copy(space = space), SpaceActions(), {}, {}) }
        compose.onNodeWithTag("space").performScrollToNode(hasTestTag("spaceDetails"))
        compose.onNodeWithTag("spaceDetails").performClick()
        compose.onNode(hasText("days without a check", substring = true)).assertTextContains("3", substring = true)
    }

    @Test
    fun `a refusal Android won't ask about again leads to its settings, and only then`() {
        val photos = "android.permission.READ_MEDIA_IMAGES"
        val music = "android.permission.READ_MEDIA_AUDIO"
        // Android's answer, whether it would ask again, and whether only its settings are left.
        val cases = listOf(
            Triple(mapOf(photos to false, music to false), emptySet<String>(), true),
            Triple(mapOf(photos to false, music to false), setOf(photos), false), // the first refusal: it's respected
            Triple(mapOf(photos to true, music to false), emptySet(), false),
            Triple(emptyMap(), emptySet(), false), // the question was interrupted
        )
        for ((answer, again, expected) in cases) {
            assertEquals(answer.toString(), expected, RefusedAccess.onlyInSettings(answer) { it in again })
        }
    }

    @Test
    fun `photos refused for good lead to the settings also when music is allowed`() {
        val photos = "android.permission.READ_MEDIA_IMAGES"
        val videos = "android.permission.READ_MEDIA_VIDEO"
        val music = "android.permission.READ_MEDIA_AUDIO"
        val some = "android.permission.READ_MEDIA_VISUAL_USER_SELECTED"
        val refused = mapOf(photos to false, videos to false, music to true, some to false)

        fun onlySettings(answer: Map<String, Boolean>, vararg again: String) =
            RefusedAccess.photosOnlyInSettings(answer) { it in again }
        assertTrue(onlySettings(refused))
        assertFalse("Android asks again", onlySettings(refused, photos))
        assertFalse("some photos were chosen", onlySettings(refused + (some to true)))
        assertFalse("videos are allowed", onlySettings(refused + (videos to true)))
        assertFalse("only music was refused", onlySettings(mapOf(photos to true, videos to true, music to false)))
        assertTrue(onlySettings(mapOf("android.permission.READ_EXTERNAL_STORAGE" to false))) // Android 11 and 12
        assertFalse("the question was interrupted", onlySettings(emptyMap()))
    }

    @Test
    fun `the way to Android's settings opens only after a tap, and there is always a way on`() {
        var opened = 0
        var what by mutableStateOf<RefusedAccess?>(RefusedAccess.PHOTOS)
        show { what?.let { RefusedAccessSheet(it, onOpenSettings = { opened++ }, onDismiss = { what = null }) } }
        compose.onNodeWithText("You can go on without it", substring = true).assertExists()
        assertEquals(0, opened)
        compose.onNodeWithTag("refusedSettings").performClick()
        compose.waitForIdle()
        assertEquals(1, opened)
        assertEquals(null, what)
    }

    @Test
    fun `a phone without Android's screen for all files still gets a screen, never a crash`() {
        val pkg = "io.github.tomerar.keepclear.test"
        assertEquals(
            listOf(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION,
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            ),
            SystemScreens.allFiles(pkg).map { it.action },
        )
        assertEquals(
            listOf(Settings.ACTION_APP_NOTIFICATION_SETTINGS, Settings.ACTION_APPLICATION_DETAILS_SETTINGS),
            SystemScreens.refused(pkg, RefusedAccess.NOTIFICATIONS).map { it.action },
        )
        assertEquals(
            listOf(Settings.ACTION_APPLICATION_DETAILS_SETTINGS),
            SystemScreens.refused(pkg, RefusedAccess.PHOTOS).map { it.action },
        )
    }
}
