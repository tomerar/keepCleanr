// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import androidx.work.ListenableWorker
import io.github.tomerar.keepclear.MaintenancePhone.Companion.ROOT
import io.github.tomerar.keepclear.engine.classify.SpaceGoal
import io.github.tomerar.keepclear.engine.scan.inventory.FakeMediaCatalog.Call
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDateTime
import java.time.ZoneId

/** Maintenance S7 (T16) in both flavors: opt-in, reads only names and dates, and off means off at once. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], shadows = [AllFilesSwitch::class])
class MaintenanceS7Test {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var p: MaintenancePhone
    private val download = "$ROOT/Download"
    private val zone = ZoneId.systemDefault()
    private val day = 86_400_000L
    private val noon = LocalDateTime.now().withHour(12).atZone(zone).toInstant().toEpochMilli()
    private val look get() = p.app.backgroundLook
    private val switches get() = p.app.maintenance

    @Before
    fun setUp() {
        p = MaintenancePhone(tmp.newFolder("phone"))
        p.grant(Manifest.permission.POST_NOTIFICATIONS)
        look.onScreen = { false }
        p.add("$download/old.pdf")
        p.add("$ROOT/DCIM/Camera/1.jpg", mime = "image/jpeg")
    }

    @After
    fun tearDown() = p.close()

    private fun run() = runBlocking(Dispatchers.IO) { look.run() }

    private fun states() = runBlocking { p.app.inventory.states() }

    private fun shown(): List<Notification> =
        shadowOf(p.app.getSystemService(NotificationManager::class.java)).allNotifications

    private fun summary(at: Long) = runBlocking { WeeklySummary.check(p.app, at, zone) }

    @Test
    fun `both are off by default, and then nothing is read or shown`() {
        assertFalse(switches.lookInBackground || switches.weeklySummary)
        assertEquals(BackgroundLook.Outcome.SKIPPED, run())
        assertEquals(emptyList<Any>(), states())
        assertEquals(0, p.counted.foldersListed)
        assertEquals(emptyList<Call>(), p.catalog.calls)
        switches.waiting = WaitingFacts(3, 5, noon, "x", noon)
        summary(noon)
        assertEquals(emptyList<Notification>(), shown())
    }

    @Test
    fun `a look finds what arrived, opens no file and touches none, and Home goes on from it`() {
        switches.lookInBackground = true
        assertEquals(BackgroundLook.Outcome.DONE, run())
        assertEquals("what was there is never new", 0, switches.waiting!!.files)
        assertNotNull(p.app.maintenancePrefs.lastCheckedAt)
        assertEquals(1, p.app.spaceStore.load().size)

        p.add("$download/app.apk", size = 5_000, mtime = System.currentTimeMillis() - 1_000)
        val before = p.media.truth()
        p.counted.reset()
        assertEquals(BackgroundLook.Outcome.DONE, run())
        assertEquals(1 to 5_000L, switches.waiting!!.let { it.files to it.bytes })
        assertEquals(0, p.counted.bodiesOpened)
        assertEquals(before, p.media.truth())

        val vm = p.home()
        vm.refresh()
        p.awaitShown(vm)
        val pending = vm.state.value.downloads!!.review.groups.flatMap { it.items }.map { it.item.path }
        assertEquals(listOf("$download/app.apk"), pending)
        assertEquals("a look selects nothing", emptyMap<String, Set<String>>(), vm.state.value.selections)
    }

    @Test
    fun `T16 turned off in the middle of reading, nothing of it is saved or counted`() {
        switches.lookInBackground = true
        run()
        val saved = states()
        val checked = p.app.maintenancePrefs.lastCheckedAt
        p.add("$download/app.apk", size = 5_000)
        p.catalog.before = { if (it == Call.MARK) switches.lookInBackground = false }
        assertEquals(BackgroundLook.Outcome.STOPPED, run())
        assertEquals(saved, states())
        assertEquals(checked, p.app.maintenancePrefs.lastCheckedAt)
        assertEquals(0, switches.waiting!!.files)
        // Asking by hand still works.
        p.catalog.before = {}
        val vm = p.home()
        vm.refresh()
        p.awaitShown(vm)
        assertEquals(1, vm.state.value.downloads!!.review.pending.files)
    }

    @Test
    fun `T16 the switch and the user's own scan both stop a look that is running`() {
        for (stop in listOf<(HomeViewModel) -> Unit>({ p.app.setBackgroundLook(false) }, { p.scan(it) })) {
            p.app.schedule = { _, _ -> }
            switches.lookInBackground = true
            val vm = p.home()
            val reading = java.util.concurrent.CountDownLatch(1)
            val goOn = java.util.concurrent.CountDownLatch(1)
            val together = java.util.concurrent.atomic.AtomicBoolean()
            val name = Thread.currentThread().name
            p.catalog.before = {
                // Anything read while the look still stands at its first question is the user's scan next to it.
                if (reading.count == 0L && goOn.count > 0) together.set(true)
                if (reading.count > 0 && Thread.currentThread().name != name) {
                    reading.countDown()
                    goOn.await(5, java.util.concurrent.TimeUnit.SECONDS)
                }
            }
            val outcome = java.util.concurrent.atomic.AtomicReference<BackgroundLook.Outcome>()
            val job = p.app.moveController.scope.launch(Dispatchers.IO) { outcome.set(look.run()) }
            assertTrue(reading.await(5, java.util.concurrent.TimeUnit.SECONDS))
            Thread {
                Thread.sleep(200)
                goOn.countDown()
            }.start()
            stop(vm)
            runBlocking { job.join() }
            assertEquals(BackgroundLook.Outcome.STOPPED, outcome.get())
            assertFalse("the look ends before the user's scan reads anything", together.get())
            p.catalog.before = {}
        }
    }

    @Test
    fun `nothing is read while the app is on screen, without access or with little space`() {
        switches.lookInBackground = true
        look.onScreen = { true }
        assertEquals(BackgroundLook.Outcome.SKIPPED, run())
        look.onScreen = { false }
        p.free(blocks = 50_000)
        assertEquals(BackgroundLook.Outcome.SKIPPED, run())
        p.free(blocks = 4_000_000)
        switches.waiting = WaitingFacts(3, 5, 1, "all-files", noon)
        p.allFiles(false)
        p.deny(*MaintenancePhone.MEDIA)
        assertEquals(BackgroundLook.Outcome.SKIPPED, run())
        assertNull("a count of files that may not be read any more", switches.waiting)
        assertEquals(emptyList<Call>(), p.catalog.calls)
        assertEquals(0, p.counted.foldersListed)
    }

    @Test
    fun `T16 an error is tried again twice, then tomorrow, and the last full look stays`() {
        switches.lookInBackground = true
        run()
        val checked = p.app.maintenancePrefs.lastCheckedAt
        p.add("$download/app.apk", size = 5_000, mtime = System.currentTimeMillis() - 1_000)
        run()
        val waiting = switches.waiting!!
        assertEquals(1, waiting.files)
        val checkedAgain = p.app.maintenancePrefs.lastCheckedAt
        assertTrue(checkedAgain!! >= checked!!)
        p.remove("$download/app.apk")
        p.catalog.before = { error("MediaStore is away") }
        p.media.failure = { IllegalStateException("away") }
        assertEquals(BackgroundLook.Outcome.INCOMPLETE, run())
        assertEquals(checkedAgain, p.app.maintenancePrefs.lastCheckedAt)
        assertEquals("half a look doesn't replace what a whole one counted", waiting, switches.waiting)
        val retry = ListenableWorker.Result.retry()
        val done = ListenableWorker.Result.success()
        val incomplete = BackgroundLook.Outcome.INCOMPLETE
        assertEquals(listOf(retry, retry, done), (0..2).map { MaintenanceWork.result(incomplete, it) })
        for (other in BackgroundLook.Outcome.entries - incomplete) assertEquals(done, MaintenanceWork.result(other, 0))
    }

    @Test
    fun `T16 one summary for one set, in the day, and none that repeats itself`() {
        switches.weeklySummary = true
        val scope = runBlocking { InventoryAccess.current(p.app) }.tag
        p.app.maintenancePrefs.goalBytes = 30 * SpaceGoal.GB

        fun waiting(files: Int, newest: Long, at: Long) {
            switches.waiting = WaitingFacts(files, 1_300_000_000, newest, scope, at)
        }
        waiting(6, newest = noon - day, at = noon)
        summary(noon + 11 * 3_600_000) // eleven at night
        assertEquals(0, shown().size)
        summary(noon)
        val n = shown().single()
        val text = n.extras.getCharSequence(Notification.EXTRA_TEXT).toString()
        assertTrue(text, text.startsWith("6 new downloads wait for you") && "missing to your goal" in text)
        assertEquals(NotificationChannels.SUMMARY, n.channelId)
        // A locked phone shows the title only.
        assertEquals(Notification.VISIBILITY_PRIVATE, n.visibility)
        assertNull(n.publicVersion.extras.getCharSequence(Notification.EXTRA_TEXT))

        fun again(at: Long): Int {
            p.app.getSystemService(NotificationManager::class.java).cancelAll()
            summary(at)
            return shown().size
        }
        waiting(6, newest = noon - day, at = noon + 8 * day)
        assertEquals("the same files", 0, again(noon + 8 * day))
        waiting(7, newest = noon + day, at = noon + 2 * day)
        assertEquals("less than a week", 0, again(noon + 2 * day))
        assertEquals("a week later, with a new file", 1, again(noon + 7 * day))
    }

    @Test
    fun `T16 what the user saw in the app isn't summarised, and a moved clock doesn't silence it for ever`() {
        switches.weeklySummary = true
        val scope = runBlocking { InventoryAccess.current(p.app) }.tag
        // "Seen" is written with the real clock, which can be before or after this test's noon.
        switches.waiting = WaitingFacts(2, 5, minOf(noon, System.currentTimeMillis()) - 1_000, scope, noon)
        val vm = p.home()
        vm.openDownloads()
        assertEquals(Screen.Downloads, vm.state.value.screens.last())
        TestApp.awaitMain("noted") { switches.seenAt > 0 }
        summary(noon)
        assertEquals(0, shown().size)

        switches.summaryShownAt = noon + 900 * day
        switches.seenAt = noon + 900 * day
        summary(noon)
        assertEquals("from now on again", noon, switches.seenAt)
        switches.waiting = WaitingFacts(3, 5, noon + day, scope, noon + 8 * day)
        summary(noon + 8 * day)
        assertEquals(1, shown().size)
    }

    @Test
    fun `T16 without permission or with other access nothing shows, and nothing is marked as shown`() {
        switches.weeklySummary = true
        switches.waiting = WaitingFacts(2, 5, noon - 1_000, "another access", noon)
        summary(noon)
        val scope = runBlocking { InventoryAccess.current(p.app) }.tag
        switches.waiting = WaitingFacts(2, 5, noon - 1_000, scope, noon)
        p.deny(Manifest.permission.POST_NOTIFICATIONS)
        summary(noon)
        assertEquals(0, shown().size)
        assertEquals(0L, switches.summaryShownAt)
        assertEquals("what is older than two weeks says nothing", false, policy(at = noon - 15 * day))
        assertTrue(policy(at = noon - 13 * day))
    }

    @Test
    fun `T16 turned off in Android's settings, nothing is marked as shown, and it shows once it is allowed`() {
        switches.weeklySummary = true
        val scope = runBlocking { InventoryAccess.current(p.app) }.tag
        switches.waiting = WaitingFacts(2, 5, noon - 1_000, scope, noon)
        val manager = p.app.getSystemService(NotificationManager::class.java)

        fun channel(importance: Int) = manager.createNotificationChannel(
            android.app.NotificationChannel(NotificationChannels.SUMMARY, "x", importance),
        )
        channel(NotificationManager.IMPORTANCE_NONE)
        summary(noon)
        manager.deleteNotificationChannel(NotificationChannels.SUMMARY)
        shadowOf(manager).setNotificationsEnabled(false)
        summary(noon)
        assertEquals(0, shown().size)
        assertEquals(0L to 0L, switches.summaryShownAt to switches.seenAt)
        shadowOf(manager).setNotificationsEnabled(true)
        summary(noon)
        assertEquals(1, shown().size)
    }

    private fun policy(at: Long) =
        SummaryPolicy.shouldShow(true, WaitingFacts(2, 5, at, "s", at), "s", 0, 0, noon, zone)

    @Test
    fun `quiet hours are from ten in the evening to nine in the morning, everywhere`() {
        for (z in listOf("Asia/Jerusalem", "America/Los_Angeles", "Asia/Kolkata").map(ZoneId::of)) {
            val loud = (0..23).filterNot {
                SummaryPolicy.isQuiet(LocalDateTime.of(2027, 1, 1, it, 30).atZone(z).toInstant().toEpochMilli(), z)
            }
            assertEquals((9..21).toList(), loud)
        }
    }
}
