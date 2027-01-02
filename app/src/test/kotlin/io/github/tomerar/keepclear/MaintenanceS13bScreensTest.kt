// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import io.github.tomerar.keepclear.core.designsystem.KeepClearTheme
import io.github.tomerar.keepclear.core.i18n.R
import io.github.tomerar.keepclear.engine.restore.RestorePreview
import io.github.tomerar.keepclear.engine.restore.RestoreReport
import io.github.tomerar.keepclear.engine.restore.Where
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** MOVE-27 (S13b): what the restore into a picked folder says, and that none of its steps is a dead end. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MaintenanceS13bScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val folder = "/storage/emulated/0/Pictures/KeepClear Restored"

    private fun string(id: Int, vararg args: Any) =
        ApplicationProvider.getApplicationContext<android.app.Application>().getString(id, *args)

    private fun text(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
        .config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString { it.text }
        .filterNot { it in '\u2066'..'\u2069' }

    private fun show(step: RestoreStep, actions: RestoreActions = RestoreActions()) =
        compose.setContent { KeepClearTheme { RestoreDialogs(step, actions) } }

    @Test
    fun `every reason a folder was refused is said, with the picker one tap away`() {
        var picked = 0
        val step = mutableStateOf(RestoreStep.Folder())
        compose.setContent {
            KeepClearTheme { RestoreDialogs(step.value, RestoreActions(onPickDestination = { picked++ })) }
        }
        compose.onNodeWithTag("restoreFolderProblem").assertDoesNotExist()
        val said = RestoreFolderProblem.entries.map { problem ->
            step.value = RestoreStep.Folder(problem)
            compose.waitForIdle()
            compose.onNodeWithTag("restoreFolderPick").assertIsDisplayed().performClick()
            text("restoreFolderProblem")
        }
        assertEquals("each one differs", RestoreFolderProblem.entries.size, said.toSet().size)
        assertEquals(RestoreFolderProblem.entries.size, picked)
    }

    @Test
    fun `without All files access there are two ways on`() {
        var toFolder = 0
        show(RestoreStep.NeedsAllFiles, RestoreActions(onToFolder = { toFolder++ }, onAllFilesAccess = {}))
        compose.onNodeWithTag("restoreAllFilesSettings").assertIsDisplayed()
        compose.onNodeWithTag("restoreToFolder").assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(1, toFolder)
    }

    @Test
    fun `the list says which folder everything goes to, and it can be changed`() {
        var other = 0
        val month = OwnerPhone.restoreCatalog.groups.first().copy(toOriginal = 0, toRestoreFolder = 12)
        show(
            OwnerPhone.restoreCatalog.copy(files = emptyList(), groups = listOf(month), folder = folder),
            RestoreActions(onOtherFolder = { other++ }),
        )
        assertEquals(
            string(R.string.restore_destination_folder, "Pictures › KeepClear Restored"),
            text("restoreDestination"),
        )
        compose.onNodeWithTag("restoreWhere_${month.key}").assertDoesNotExist()
        compose.onNodeWithTag("restoreOtherFolder").performClick()
        assertEquals(1, other)
    }

    @Test
    fun `the result names the folder, and says so when it was only a trial`() {
        val step =
            mutableStateOf(RestoreStep.Done(RestoreReport(restored = listOf("Camera/a.jpg"), redirected = 1), folder))
        compose.setContent { KeepClearTheme { RestoreDialogs(step.value, RestoreActions()) } }
        assertTrue(text("restoreDone"), "Pictures › KeepClear Restored" in text("restoreDone"))
        assertEquals("said once", 2, text("restoreDone").lines().size)
        step.value = RestoreStep.Done(
            RestoreReport(
                simulated = RestorePreview(toOriginal = 0, toRestoreFolder = 3, skipped = 0, bytes = 9_000_000),
            ),
            folder,
        )
        compose.waitForIdle()
        assertTrue(text("restoreDone"), "Nothing was written" in text("restoreDone"))
        assertFalse(text("restoreDone"), "back to where they were" in text("restoreDone"))
    }

    @Test
    fun `a folder that is gone isn't the end`() {
        var other = 0
        show(
            RestoreStep.Done(RestoreReport(restored = listOf("Camera/a.jpg"), folderGone = true), folder),
            RestoreActions(onOtherFolder = { other++ }),
        )
        assertTrue(string(R.string.restore_stopped_folder) in text("restoreDone"))
        compose.onNodeWithTag("restoreOtherFolder").performClick()
        assertEquals(1, other)
    }
}

/** S13b (UI-3, A11Y-1): the restore into a picked folder in {en, he} × {light, dark}, and with the largest text. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h800dp-xhdpi")
class MaintenanceS13bScreenshotTest(private val locale: String, private val night: Boolean) {
    @get:Rule
    val compose = createComposeRule()

    private val folder = "/storage/emulated/0/Pictures/KeepClear Restored"
    private val catalog = OwnerPhone.restoreCatalog.let { c ->
        c.copy(
            groups = c.groups.map { it.copy(toOriginal = 0, toRestoreFolder = it.toOriginal) },
            files = c.files.map { it.copy(where = Where.RESTORE_FOLDER) },
            folder = folder,
        )
    }

    private fun shoot(name: String, step: RestoreStep, fontScale: Float = 1f) {
        val s = Shots(compose, locale, night, fontScale = fontScale)
        s.show { RestoreDialogs(step, RestoreActions(onAllFilesAccess = {})) }
        s.capture(name)
    }

    @Test
    fun folder() {
        shoot("restore_folder", RestoreStep.Folder())
    }

    @Test
    fun refused() {
        shoot("restore_folder_refused", RestoreStep.Folder(RestoreFolderProblem.NOT_ON_PHONE))
    }

    @Test
    fun twoWays() {
        shoot("restore_two_ways", RestoreStep.NeedsAllFiles)
    }

    @Test
    fun list() {
        shoot("restore_to_folder", catalog)
    }

    @Test
    fun done() {
        val report = RestoreReport(
            restored = List(21) { "Camera/$it.jpg" },
            alreadyThere = 3,
            redirected = 21,
            restoredBytes = 90_000_000,
        )
        shoot("restore_folder_done", RestoreStep.Done(report, folder))
    }

    @Test
    @Config(sdk = [36], qualifiers = "w320dp-h640dp-xhdpi")
    fun small() {
        if (!night && locale == "iw") {
            shoot("restore_folder_refused", RestoreStep.Folder(RestoreFolderProblem.READ_ONLY), 2f)
        }
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0} night={1}")
        fun cases() = listOf("en", "iw").flatMap { l -> listOf(arrayOf<Any>(l, false), arrayOf<Any>(l, true)) }
    }
}
