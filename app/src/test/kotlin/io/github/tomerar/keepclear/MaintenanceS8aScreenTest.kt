// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import io.github.tomerar.keepclear.core.designsystem.KeepClearTheme
import io.github.tomerar.keepclear.core.i18n.R
import io.github.tomerar.keepclear.engine.restore.DrillReport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Maintenance S8a: the guide's card shows one next step, and says plainly what a practice restore found. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MaintenanceS8aScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val did = mutableListOf<String>()
    private val actions = GuideActions(
        onSetUp = { did += "set up" },
        onCheck = { did += "check $it" },
        onTry = { did += "try $it" },
        onStopTrial = { did += "stop" },
    )
    private var guide by mutableStateOf(BackupGuide.of(null, placeSetUp = false, last = null))
    private var running by mutableStateOf<TrialUi?>(null)
    private var busy by mutableStateOf(false)
    private val buttons = listOf("guideSetUp", "guideCheck", "guideTry", "stopTrial")

    private fun show() = compose.setContent {
        KeepClearTheme { BackupGuideCard(guide, running, busy, actions) }
    }

    private fun only(tag: String?) {
        compose.waitForIdle()
        for (b in buttons) compose.onAllNodesWithTag(b).assertCountEquals(if (b == tag) 1 else 0)
    }

    private fun text(id: Int) = ApplicationProvider.getApplicationContext<android.app.Application>().getString(id)

    @Test
    fun `one button for the next step, and none while the next step is elsewhere`() {
        show()
        only("guideSetUp")
        compose.onNodeWithTag("guideSetUp").performClick()
        guide = BackupGuide.of(null, placeSetUp = true, last = null)
        only(null)
        guide = BackupGuide.of(GuidePhone.copied, true, null)
        only("guideCheck")
        compose.onNodeWithTag("guideCheck").performClick()
        guide = BackupGuide.of(GuidePhone.checked, true, null)
        only("guideTry")
        compose.onNodeWithTag("guideTry").performClick()
        running = TrialUi.Running("j1")
        only("stopTrial")
        compose.onNodeWithTag("stopTrial").performClick()
        assertEquals(listOf("set up", "check j1", "try j1", "stop"), did)
    }

    @Test
    fun `after a file that didn't come back it offers the whole check, and after a pass another try`() {
        show()
        guide = BackupGuide.of(GuidePhone.checked, true, GuidePhone.trial(damaged = 1))
        only("guideCheck")
        guide = BackupGuide.of(GuidePhone.checked, true, GuidePhone.trial())
        only("guideTry")
        // A guest's computer has no second check to offer.
        guide = BackupGuide.of(GuidePhone.guest, true, GuidePhone.trial(damaged = 1))
        only("guideTry")
        guide = BackupGuide.of(GuidePhone.cloud, true, null)
        only(null)
    }

    @Test
    fun `on the Backup tab it stays while a practice runs, and makes way for a backup or a check`() {
        var move by mutableStateOf(MoveUiState(jobs = listOf(GuidePhone.checked)))
        val state = OwnerPhone.home.copy(tab = Tab.BACKUP, screens = listOf(Screen.Backup))
        compose.setContent {
            KeepClearTheme { AppScreens(state = state, onOpen = {}, onBack = {}, home = {}, move = move) }
        }
        val list = compose.onNodeWithTag("moveScreen")
        list.performScrollToNode(hasTestTag("guideTry"))
        move = move.copy(task = TaskProgress(TaskKind.TRIAL, 1, 3), trial = TrialUi.Running("j1"))
        list.performScrollToNode(hasTestTag("stopTrial"))
        for (other in listOf(
            MoveUiState(jobs = move.jobs, running = "j1"),
            MoveUiState(jobs = move.jobs, task = TaskProgress(TaskKind.CHECK, 1, 3)),
        )) {
            move = other
            compose.waitForIdle()
            assertTrue(runCatching { list.performScrollToNode(hasTestTag("backupGuide")) }.isFailure)
        }
    }

    @Test
    fun `it waits while KeepClear does something else`() {
        busy = true
        guide = BackupGuide.of(GuidePhone.checked, true, null)
        show()
        compose.onNodeWithTag("guideTry").assertIsNotEnabled()
        busy = false
        compose.onNodeWithTag("guideTry").assertIsEnabled()
    }

    @Test
    fun `a practice that says nothing says why`() {
        guide = BackupGuide.of(GuidePhone.checked, true, null)
        show()
        mapOf(
            TrialUi.NotThere("j1") to R.string.guide_trial_not_there,
            TrialUi.Done(
                "j1",
                DrillReport(tried = 3, fine = 1, interrupted = true),
            ) to R.string.guide_trial_interrupted,
            TrialUi.Done("j1", DrillReport(noBackup = true)) to R.string.guide_trial_no_backup,
            TrialUi.Done("j1", DrillReport(notEnoughRoom = true)) to R.string.guide_trial_no_room,
            TrialUi.Done("j1", DrillReport(tried = 3, fine = 2, failed = 1)) to R.string.guide_trial_phone,
        ).forEach { (trial, text) ->
            running = trial
            compose.onNodeWithTag("trialLine").assertTextContains(text(text))
        }
        // What a practice did find is in the step itself, once.
        running = TrialUi.Done("j1", DrillReport(tried = 3, fine = 3))
        compose.onAllNodesWithTag("trialLine").assertCountEquals(0)
    }
}
