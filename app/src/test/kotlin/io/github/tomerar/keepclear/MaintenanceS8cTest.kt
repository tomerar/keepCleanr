// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import android.app.AppOpsManager
import android.app.Application
import android.app.usage.StorageStats
import android.app.usage.StorageStatsManager
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInfo
import android.os.Parcel
import android.os.Process
import android.os.storage.StorageManager
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import io.github.tomerar.keepclear.core.designsystem.KeepClearTheme
import io.github.tomerar.keepclear.engine.classify.AppInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowUsageStatsManager.UsageStatsBuilder

/** Maintenance S8c: what is known about an app is shown, what isn't is said, and no screen fails in silence. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h1400dp-xhdpi")
class MaintenanceS8cTest {
    @get:Rule
    val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val now = System.currentTimeMillis()
    private val day = 86_400_000L

    private fun access(mode: Int) = shadowOf(context.getSystemService(AppOpsManager::class.java))
        .setMode(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName, mode)

    private fun install(pkg: String, daysAgo: Int) {
        val pm = shadowOf(context.packageManager)
        pm.installPackage(
            PackageInfo().apply {
                packageName = pkg
                applicationInfo = android.content.pm.ApplicationInfo().apply {
                    packageName = pkg
                    name = pkg
                }
                firstInstallTime = now - daysAgo * day
            },
        )
        val home = ComponentName(pkg, "$pkg.Main")
        pm.addActivityIfNotPresent(home)
        pm.addIntentFilterForActivity(
            home,
            IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) },
        )
    }

    private fun sizes(pkg: String, app: Long, data: Long, cache: Long) {
        // StorageStats has no public constructor with values: it is written and read back as Android sends it.
        val parcel = Parcel.obtain()
        val stats = StorageStats::class.java.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
        for ((name, value) in mapOf("codeBytes" to app, "dataBytes" to data, "cacheBytes" to cache)) {
            StorageStats::class.java.getDeclaredField(name).apply { isAccessible = true }.setLong(stats, value)
        }
        parcel.recycle()
        shadowOf(context.getSystemService(StorageStatsManager::class.java))
            .addStorageStats(StorageManager.UUID_DEFAULT, pkg, Process.myUserHandle(), stats)
    }

    @Test
    fun `without usage access nothing about any app is read`() {
        install("a.b", daysAgo = 400)
        sizes("a.b", 1, 2, 3)
        for (mode in listOf(AppOpsManager.MODE_IGNORED, AppOpsManager.MODE_ERRORED, AppOpsManager.MODE_DEFAULT)) {
            access(mode)
            assertNull(AppsSource(context).load(now))
        }
    }

    @Test
    fun `an app Android has no record of has no last use, and one that can't be measured isn't guessed`() {
        access(AppOpsManager.MODE_ALLOWED)
        install("known.app", daysAgo = 400)
        install("unknown.app", daysAgo = 400)
        install("unmeasured.app", daysAgo = 400)
        sizes("known.app", 10, 20, 5)
        sizes("unknown.app", 1, 2, 1)
        shadowOf(context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager).addUsageStats(
            UsageStatsManager.INTERVAL_BEST,
            UsageStatsBuilder.newBuilder().setPackageName("known.app").setFirstTimeStamp(now - 50 * day)
                .setLastTimeStamp(now).setLastTimeUsed(now - 40 * day).build(),
        )
        val apps = AppsSource(context).load(now)!!.associateBy { it.pkg }
        assertEquals(setOf("known.app", "unknown.app"), apps.keys)
        assertEquals(now - 40 * day, apps.getValue("known.app").lastUsedMillis)
        assertNull(apps.getValue("unknown.app").lastUsedMillis)
        assertEquals(30L, apps.getValue("known.app").totalBytes)
    }

    @Test
    fun `a screen the phone doesn't have is said, and the next one is tried first`() {
        shadowOf(context).checkActivities(true)
        val context = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).get()
        assertFalse(SystemScreens.open(context, SystemScreens.usageAccess()))
        assertFalse(SystemScreens.open(context, SystemScreens.appInfo("a.b")))
        assertFalse(SystemScreens.open(context, SystemScreens.uninstall("a.b")))
        assertFalse("an app that was just removed", SystemScreens.open(context, SystemScreens.app(context, "a.b")))
        assertFalse(SystemScreens.open(context, SystemScreens.storage()))
        assertFalse(SystemScreens.open(context, SystemScreens.downloads()))

        // A phone with only the second of Android's two storage screens.
        val pm = shadowOf(context.packageManager)
        val screen = ComponentName("com.android.settings", "com.android.settings.Storage")
        pm.addActivityIfNotPresent(screen)
        pm.addIntentFilterForActivity(
            screen,
            IntentFilter(StorageManager.ACTION_MANAGE_STORAGE).apply { addCategory(Intent.CATEGORY_DEFAULT) },
        )
        assertTrue(SystemScreens.open(context, SystemScreens.storage()))
        assertEquals(StorageManager.ACTION_MANAGE_STORAGE, shadowOf(context).nextStartedActivity.action)
        assertEquals(Settings.ACTION_INTERNAL_STORAGE_SETTINGS, SystemScreens.storage().first().action)
    }

    @Test
    fun `a screen the phone's maker keeps to itself is a missing one`() {
        val refuses = object : android.content.ContextWrapper(context) {
            override fun startActivity(intent: Intent) = throw SecurityException("not exported")
        }
        assertFalse(SystemScreens.open(refuses, SystemScreens.storage()))
    }

    // ------------------------------------------------------------------ the screen

    private val apps = listOf(
        AppInfo("old.game", "Old game", 2_000_000_000, 0, 0, now - 270 * day, now - 900 * day),
        AppInfo("quiet.app", "Quiet", 100_000_000, 50_000_000, 0, null, now - 900 * day),
        AppInfo("org.telegram.messenger", "Telegram", 90_000_000, 5_000_000_000, 1_500_000_000, now, now - 900 * day),
    )
    private val did = mutableListOf<String>()
    private val actions = AppsActions(
        onUninstall = { did += "uninstall $it" },
        onOpenAppInfo = { did += "info $it" },
        onOpenApp = { did += "open $it" },
        onOpenStorage = { did += "storage" },
        onMissingSeen = { did += "seen" },
    )

    private fun press(tag: String) = compose.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick)

    @Test
    fun `an app without a record is never called unused and never offered for removal`() {
        compose.setContent { KeepClearTheme { AppsScreen(apps, now, actions) } }
        compose.onNodeWithTag("unusedTotal").assertTextContains("1 app", substring = true)
        compose.onNodeWithTag("unknownUse").assertIsDisplayed()
        compose.onNodeWithTag("unused_old.game").assertIsDisplayed()
        compose.onAllNodesWithTag("unused_quiet.app").assertCountEquals(0)
        compose.onAllNodesWithTag("uninstall_quiet.app").assertCountEquals(0)
        compose.onAllNodesWithTag("app_quiet.app").assertCountEquals(1)
        press("app_quiet.app")
        press("guideAppInfo")
        compose.onNodeWithTag("apps").performScrollToNode(hasTestTag("openStorage"))
        press("openStorage")
        assertEquals(listOf("info quiet.app", "storage"), did)
    }

    @Test
    fun `the guide names the largest part first, warns about the app's data and removes nothing`() {
        assertEquals(
            listOf(AppPart.DATA to 3_500_000_000L, AppPart.CACHE to 1_500_000_000L, AppPart.APP to 90_000_000L),
            appParts(apps[2]),
        )
        assertEquals(listOf(AppPart.APP), appParts(apps[0]).map { it.first })
        compose.setContent { KeepClearTheme(reducedMotion = true) { AppsScreen(apps, now, actions) } }
        press("app_org.telegram.messenger")
        compose.onNodeWithTag("part_DATA").assertTextContains("3.5 GB", substring = true)
        compose.onNodeWithTag("part_DATA").assertTextContains("In Telegram: Settings", substring = true)
        compose.onNodeWithTag("part_DATA").assertTextContains("for good", substring = true)
        press("guideOpenApp")
        compose.waitForIdle()
        compose.onAllNodesWithTag("appGuide").assertCountEquals(0)
        press("app_org.telegram.messenger")
        press("guideAppInfo")
        assertEquals(listOf("open org.telegram.messenger", "info org.telegram.messenger"), did)
    }

    @Test
    fun `a missing screen is said where the user is, until it was read`() {
        var state by mutableStateOf(OwnerPhone.home.copy(screens = listOf(Screen.Apps), screenMissing = true))
        compose.setContent {
            KeepClearTheme(reducedMotion = true) {
                AppScreens(state, onOpen = {}, onBack = {}, home = {}, appsActions = actions)
            }
        }
        compose.onNodeWithTag("screenMissing").assertIsDisplayed()
        state = state.copy(screenMissing = false)
        compose.onAllNodesWithTag("screenMissing").assertCountEquals(0)
    }
}
