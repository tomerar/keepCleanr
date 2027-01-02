// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import io.github.tomerar.keepclear.core.designsystem.KeepClearTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Maintenance S7: what the switches say and do, and what is really asked of WorkManager. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MaintenanceS7SettingsTest {
    @get:Rule
    val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private var look by mutableStateOf(false)
    private var summary by mutableStateOf(false)
    private var answer: ((Boolean) -> Unit)? = null

    private fun show(needsPermission: Boolean) = compose.setContent {
        KeepClearTheme(reducedMotion = true) {
            SettingsScreen(
                testModeOn = true,
                onTestModeOn = {},
                onTestModeOff = {},
                onBack = {},
                actions = SettingsActions(
                    maintenance = MaintenanceSettings(look, { look = it }, summary, { summary = it }),
                    needsNotificationPermission = needsPermission,
                    onAskNotifications = { answer = it },
                ),
            )
        }
    }

    private fun switch(tag: String) = compose.onNodeWithTag(tag).performScrollTo()

    @Test
    fun `two switches, both off, and one doesn't turn the other on`() {
        show(needsPermission = false)
        switch("lookSwitch").assertIsOff().performClick().assertIsOn()
        switch("summarySwitch").assertIsOff().performClick().assertIsOn()
        switch("lookSwitch").performClick().assertIsOff()
        assertEquals(false to true, look to summary)
    }

    @Test
    fun `T16 the summary stays off and says why when notifications are refused`() {
        show(needsPermission = true)
        switch("lookSwitch").performClick().assertIsOn() // needs no notification
        switch("summarySwitch").performClick().assertIsOff()
        compose.runOnIdle { answer!!(false) }
        switch("summarySwitch").assertIsOff()
        compose.onNodeWithText("so this stays off", substring = true).assertExists()
        switch("summarySwitch").performClick()
        compose.runOnIdle { answer!!(true) }
        switch("summarySwitch").assertIsOn()
    }

    @Test
    fun `T16 one daily look that only runs while charging, and turning off takes it back`() {
        WorkManager.initialize(context, Configuration.Builder().setMinimumLoggingLevel(android.util.Log.ERROR).build())
        val wm = WorkManager.getInstance(context)

        fun active(name: String) = wm.getWorkInfosForUniqueWork(name).get(10, TimeUnit.SECONDS)
            .filter { it.state != WorkInfo.State.CANCELLED }
        // Turning it on again never makes a second one.
        repeat(2) { MaintenanceWork.schedule(context, MaintenanceWork.LOOK, true) }
        val look = active(MaintenanceWork.LOOK).single()
        assertTrue(look.constraints.requiresCharging())
        assertTrue(look.constraints.requiresBatteryNotLow())
        assertTrue(look.constraints.requiresStorageNotLow())
        assertEquals(NetworkType.NOT_REQUIRED, look.constraints.requiredNetworkType)
        assertEquals(TimeUnit.DAYS.toMillis(1), look.periodicityInfo!!.repeatIntervalMillis)
        assertEquals(emptyList<WorkInfo>(), active(MaintenanceWork.SUMMARY))

        MaintenanceWork.schedule(context, MaintenanceWork.SUMMARY, true)
        MaintenanceWork.schedule(context, MaintenanceWork.LOOK, false)
        assertEquals(emptyList<WorkInfo>(), active(MaintenanceWork.LOOK))
        assertNotNull(active(MaintenanceWork.SUMMARY).single())
        // The reminders that were there before keep their own names.
        assertFalse(
            setOf("space-reminder", "check-reminder").any {
                it in
                    setOf(MaintenanceWork.LOOK, MaintenanceWork.SUMMARY)
            },
        )
    }

    @Test
    fun `the summary speaks both languages, with counts and no name`() {
        val facts = { files: Int -> WaitingFacts(files, 1_300_000_000, 1, "s", 1) }

        fun text(tag: String, files: Int, gap: Long?): String {
            val config = android.content.res.Configuration(context.resources.configuration)
            config.setLocale(Locale.forLanguageTag(tag))
            return WeeklySummary.text(context.createConfigurationContext(config), facts(files), gap)
                .filterNot { it in "\u2066\u2067\u2068\u2069" }
        }
        assertEquals("1 new download waits for you · 1.3 GB.", text("en", 1, null))
        assertEquals(
            "6 new downloads wait for you · 1.3 GB. 2.0 GB missing to your goal.",
            text("en", 6, 2_000_000_000),
        )
        assertEquals("הורדה חדשה אחת מחכה לכם · 1.3GB.", text("iw", 1, 0))
        assertEquals("שתי הורדות חדשות מחכות לכם · 1.3GB.", text("iw", 2, null))
        assertEquals("6 הורדות חדשות מחכות לכם · 1.3GB. חסרים 2.0GB ליעד שבחרתם.", text("iw", 6, 2_000_000_000))
    }
}
