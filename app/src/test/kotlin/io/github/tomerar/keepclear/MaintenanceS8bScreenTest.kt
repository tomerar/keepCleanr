// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import io.github.tomerar.keepclear.core.designsystem.KeepClearTheme
import io.github.tomerar.keepclear.engine.classify.FilePlace
import io.github.tomerar.keepclear.engine.classify.FileType
import io.github.tomerar.keepclear.engine.classify.GroupRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Maintenance S8b: the screens of the user's own groups, and what each tap asks for. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h1400dp-xhdpi")
class MaintenanceS8bScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val did = mutableListOf<String>()
    private val saved = mutableListOf<GroupRule>()
    private val previewed = mutableListOf<GroupRule?>()
    private val opened = mutableListOf<Screen>()
    private var backs = 0
    private val actions = FileGroupsActions(
        onSave = { saved += it },
        onSwitch = { id, on -> did += "switch $id $on" },
        onRemove = { did += "remove $it" },
        onExclude = { id, path -> did += "out $id ${path.substringAfterLast('/')}" },
        onInclude = { id, path -> did += "in $id ${path.substringAfterLast('/')}" },
        onReset = { did += "reset $it" },
        onPreview = { previewed += it },
        onStartOver = { did += "start over" },
        onRemind = { path, _ -> did += "remind ${path.substringAfterLast('/')}" },
        onForgetReminder = { did += "forget ${it.substringAfterLast('/')}" },
    )
    private var ui by mutableStateOf(GroupsPhone.ui())
    private var screen by mutableStateOf<Screen>(Screen.FileGroups)

    private fun show() = compose.setContent {
        KeepClearTheme(reducedMotion = true) {
            CompositionLocalProvider(LocalThumbnailLoader provides OwnerPhone.thumbnails) {
                AppScreens(
                    state = DownloadsPhone.state(DownloadsPhone.full).copy(screens = listOf(Screen.Home, screen)),
                    onOpen = { opened += it },
                    onBack = { backs++ },
                    home = {},
                    fileGroups = FileGroupsHost(ui, actions),
                )
            }
        }
    }

    private fun press(tag: String) = compose.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick)

    @Test
    fun `the list shows each group once, counts shared files once, and opens one`() {
        show()
        compose.onNodeWithTag("fileGroup_papers").assertTextContains("2 files", substring = true)
        compose.onNodeWithTag("groupDue_papers", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("fileGroup_films").assertTextContains("Turned off")
        compose.onAllNodesWithTag("groupsTogether").assertCountEquals(0)
        press("fileGroup_big")
        compose.onNodeWithTag("groupSwitch_films").performClick()
        compose.onNodeWithTag("groupSwitch_big").performClick()
        press("newGroup")
        assertEquals(listOf(Screen.FileGroup("big"), Screen.FileGroupForm(null)), opened)
        assertEquals(listOf("switch films true", "switch big false"), did)

        // The same files in two groups: the sum of the cards would count them twice.
        val big = GroupsPhone.group("big")
        ui = ui.copy(groups = ui.groups + big.copy(rule = big.rule.copy(id = "twin")))
        compose.onNodeWithTag("groupsTogether").assertIsDisplayed()
    }

    @Test
    fun `a file can be looked at, reminded about, or taken out, and nothing else`() {
        screen = Screen.FileGroup("papers")
        show()
        compose.onNodeWithTag("groupTotal").assertTextContains("2 files", substring = true)
        compose.onAllNodesWithTag("groupFile").assertCountEquals(2)
        compose.onAllNodesWithTag("fileReminder", useUnmergedTree = true).assertCountEquals(2)

        fun open(name: String) {
            compose.onNode(hasTestTag("groupFile") and hasText(name, substring = true)).performClick()
            compose.waitForIdle()
        }
        open("boarding-pass.pdf")
        press("fileDetails")
        open("manual.pdf")
        press("fileExclude")
        open("manual.pdf")
        press("fileForget")
        open("manual.pdf")
        press("fileRemind")
        press("later_WEEK")
        compose.waitForIdle()
        compose.onAllNodesWithTag("laterSheet").assertCountEquals(0)
        assertEquals(listOf("out papers manual.pdf", "forget manual.pdf", "remind manual.pdf"), did)
        val preview = opened.single() as Screen.Preview
        assertTrue(preview.path.endsWith("/boarding-pass.pdf"))
        // A real screen opens for it, whichever list the file is in.
        screen = preview
        compose.onNodeWithTag("preview").assertIsDisplayed()
    }

    @Test
    fun `a file without a reminder has none to remove, and a full list of files says so`() {
        val big = GroupsPhone.group("big")
        val full = big.rule.copy(excluded = (1..GroupRule.MAX_EXCLUDED).mapTo(HashSet()) { "/x/$it" })
        ui = ui.copy(groups = listOf(big.copy(rule = full)))
        screen = Screen.FileGroup("big")
        show()
        compose.onNode(hasTestTag("groupFile") and hasText("game.xapk", substring = true)).performClick()
        compose.onNodeWithTag("fileRemind").assertIsDisplayed()
        compose.onAllNodesWithTag("fileForget").assertCountEquals(0)
        compose.onAllNodesWithTag("fileExclude").assertCountEquals(0)
        compose.onNodeWithText("1,000 files", substring = true).assertIsDisplayed()
    }

    @Test
    fun `files come back one by one or all together, and removing a group asks first`() {
        screen = Screen.FileGroup("papers")
        show()
        compose.onNodeWithTag("excludedCount").assertTextContains("\u20681\u2069 file was taken out")
        press("includeFile")
        press("includeAll")
        press("removeGroup")
        compose.onNodeWithTag("removeGroupSheet").assertIsDisplayed()
        assertEquals("nothing before the answer", 2, did.size)
        press("confirmRemoveGroup")
        press("editGroup")
        assertEquals(listOf("in papers חשבונית ינואר.pdf", "reset papers", "remove papers"), did)
        assertEquals(1, backs)
        assertEquals(listOf<Screen>(Screen.FileGroupForm("papers")), opened)
    }

    @Test
    fun `the form saves only a group with a name and a rule`() {
        ui = FileGroupsUi(loaded = true, scanned = true)
        screen = Screen.FileGroupForm(null)
        show()
        compose.onNodeWithTag("saveGroup").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithTag("groupName").performScrollTo().performTextInput("Invoices")
        compose.onNodeWithTag("saveGroup").performScrollTo().assertIsNotEnabled()
        for (chip in listOf("DOCUMENTS", "PHOTOS", "PHOTOS", "DOWNLOADS", "365", "10000000")) {
            compose.onNodeWithTag("chip_$chip").performScrollTo().performClick()
        }
        compose.onNodeWithTag("saveGroup").performScrollTo().assertIsEnabled()
        press("saveGroup")
        val expected = GroupRule(
            "",
            "Invoices",
            types = setOf(FileType.DOCUMENTS),
            place = FilePlace.DOWNLOADS,
            olderThanDays = 365,
            minBytes = 10_000_000,
        )
        assertEquals(listOf(expected), saved)
        assertEquals(expected.copy(name = "Invoices"), previewed.last())
        assertEquals(1, backs)
        screen = Screen.FileGroups
        compose.waitForIdle()
        assertEquals("the preview ends with the form", null, previewed.last())
    }

    @Test
    fun `editing keeps the group, its switch and the files taken out`() {
        screen = Screen.FileGroupForm("papers")
        show()
        compose.onNodeWithTag("chip_ANYWHERE").performScrollTo().performClick()
        compose.onNodeWithTag("saveGroup").performScrollTo()
        press("saveGroup")
        assertEquals(GroupsPhone.group("papers").rule.copy(place = FilePlace.ANYWHERE), saved.single())
    }

    @Test
    fun `a group that isn't there any more shows the list, never an empty form`() {
        screen = Screen.FileGroup("gone")
        show()
        compose.onNodeWithTag("fileGroups").assertIsDisplayed()
        screen = Screen.FileGroupForm("gone")
        compose.onNodeWithTag("fileGroups").assertIsDisplayed()
        compose.onAllNodesWithTag("saveGroup").assertCountEquals(0)
    }

    @Test
    fun `unreadable, not saved, no scan and a full list are said in words`() {
        ui = FileGroupsUi(loaded = true, scanned = true, unreadable = true)
        show()
        compose.onAllNodesWithTag("newGroup").assertCountEquals(0)
        press("groupsStartOver")
        assertEquals(listOf("start over"), did)

        ui = GroupsPhone.ui().copy(notSaved = true)
        compose.onNodeWithTag("groupsNotSaved").assertIsDisplayed()

        val empty = GroupsPhone.ui().groups.map { it.copy(items = emptyList(), due = emptySet()) }
        ui = FileGroupsUi(empty, loaded = true)
        compose.onNodeWithTag("groupsNoScan").assertIsDisplayed()
        compose.onAllNodesWithText("No files match right now.").assertCountEquals(0)

        ui = ui.copy(
            groups = (1..GroupRule.MAX_RULES).map { empty.first().copy(rule = empty.first().rule.copy(id = "$it")) },
        )
        compose.onNodeWithTag("fileGroups").performScrollToNode(hasTestTag("groupsLimit"))
        compose.onAllNodesWithTag("newGroup").assertCountEquals(0)
    }

    @Test
    fun `Home says how many files wait for another look, and nothing before a scan`() {
        var opens = 0
        compose.setContent { KeepClearTheme { FileGroupsCard(ui) { opens++ } } }
        compose.onNodeWithTag(
            "groupsLine",
            useUnmergedTree = true,
        ).assertTextContains("\u20681\u2069 file is waiting for another look")
        compose.onNodeWithTag("openGroups").performClick()
        assertEquals(1, opens)
        ui = ui.copy(due = 0)
        compose.onNodeWithTag("groupsLine", useUnmergedTree = true).assertTextContains("\u20683\u2069 groups")
        ui = ui.copy(scanned = false)
        compose.onAllNodesWithTag("openGroups").assertCountEquals(0)
        assertFalse(ui.scanned)
    }
}
