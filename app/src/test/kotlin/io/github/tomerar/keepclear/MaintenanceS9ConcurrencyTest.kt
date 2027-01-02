// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import io.github.tomerar.keepclear.MaintenancePhone.Companion.ROOT
import io.github.tomerar.keepclear.core.database.KeepClearDatabase
import io.github.tomerar.keepclear.engine.scan.inventory.FakeMediaCatalog.Call
import io.github.tomerar.keepclear.engine.scan.inventory.InventoryRow
import io.github.tomerar.keepclear.engine.scan.inventory.SourceDelta
import io.github.tomerar.keepclear.engine.scan.inventory.SourceId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Maintenance S9: who may read and save at the same moment. Every meeting of two readers is forced with gates inside
 * the fake MediaStore, never with a pause that hopes for the right moment.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], shadows = [AllFilesSwitch::class])
class MaintenanceS9ConcurrencyTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var p: MaintenancePhone
    private val look get() = p.app.backgroundLook
    private val switches get() = p.app.maintenance
    private val scope get() = p.app.moveController.scope

    @Before
    fun setUp() {
        p = MaintenancePhone(tmp.newFolder("phone"))
        p.app.schedule = { _, _ -> }
        look.onScreen = { false }
        switches.lookInBackground = true
        p.add("$ROOT/Download/old.pdf")
        p.add("$ROOT/DCIM/Camera/1.jpg", mime = "image/jpeg")
    }

    @After
    fun tearDown() {
        p.catalog.before = null
        p.close()
    }

    /** Holds the first reader of MediaStore that comes by until [open]; others pass. */
    private inner class Gate {
        private val reached = CountDownLatch(1)
        private val go = CountDownLatch(1)
        private val first = AtomicInteger()

        init {
            p.catalog.before = { if (it == Call.MARK && first.getAndIncrement() == 0) hold() }
        }

        private fun hold() {
            reached.countDown()
            check(go.await(20, TimeUnit.SECONDS)) { "nobody opened the gate" }
        }

        val isReached get() = reached.count == 0L

        fun awaitReader() = check(reached.await(20, TimeUnit.SECONDS)) { "nobody came to read" }

        fun open() = go.countDown()
    }

    private fun Thread.isWaiting() = state == Thread.State.WAITING || state == Thread.State.TIMED_WAITING

    private fun start(): Deferred<BackgroundLook.Outcome> = scope.async(Dispatchers.IO) { look.run() }

    private fun <T> Deferred<T>.result(): T = runBlocking { await() }

    private fun revision() = runBlocking { p.app.database.inventoryDao().revision() }

    /** Everything that is prepared and not shown, in both places where it waits. */
    private fun staged() = runBlocking { p.app.database.inventoryDao().waitingRows() }

    private fun states() = runBlocking { p.app.inventory.states() }

    @Test
    fun `a second look never begins to read, and the first one is saved`() {
        val gate = Gate()
        val first = start()
        gate.awaitReader()
        val asked = AtomicInteger()
        look.onScreen = {
            asked.incrementAndGet()
            false
        }
        // The second request runs its first steps at once: nothing may depend on a slow start.
        look.dispatcher = Dispatchers.Unconfined
        assertEquals(BackgroundLook.Outcome.SKIPPED, runBlocking { look.run() })
        assertEquals("the second look did nothing at all", 0, asked.get())
        gate.open()
        assertEquals(BackgroundLook.Outcome.DONE, first.result())
        assertEquals(1L, revision())
    }

    @Test
    fun `of many looks asked for together exactly one reads`() {
        val gate = Gate()
        val readers = AtomicInteger()
        look.onScreen = {
            readers.incrementAndGet()
            false
        }
        val all = List(8) { start() }
        gate.awaitReader()
        // All the others end while the one that reads is still held.
        val others = runBlocking {
            val ended = ArrayList<BackgroundLook.Outcome>()
            while (ended.size < 7) {
                ended.clear()
                all.filter { it.isCompleted }.mapTo(ended) { it.await() }
                kotlinx.coroutines.yield()
            }
            ended
        }
        assertEquals(List(7) { BackgroundLook.Outcome.SKIPPED }, others)
        gate.open()
        assertEquals(1, all.map { it.result() }.count { it == BackgroundLook.Outcome.DONE })
        assertEquals("looks that took a step", 1, readers.get())
        assertEquals("saved", 1L, revision())
    }

    @Test
    fun `a look that is stopped at its very first step has nothing left to save`() {
        look.dispatcher = Dispatchers.Unconfined
        var stopper: Thread? = null
        look.onScreen = {
            if (stopper == null) {
                // It must wait for this look. If it believes that nothing is running, it is back at once.
                stopper = Thread { runBlocking { look.stop() } }.apply {
                    start()
                    while (state != Thread.State.TERMINATED && !isWaiting()) Thread.onSpinWait()
                }
            }
            false
        }
        assertEquals(BackgroundLook.Outcome.STOPPED, runBlocking { look.run() })
        stopper!!.join()
        assertEquals(emptyList<Any>(), states())
        assertEquals(0, staged())
    }

    @Test
    fun `a look that comes while the user's own scan reads leaves it alone`() {
        val vm = p.home()
        val gate = Gate()
        vm.refresh()
        TestApp.awaitMain("the user's scan reads") { gate.isReached }
        // The user went to another app; the phone is charging and Android starts the daily look.
        assertEquals(BackgroundLook.Outcome.SKIPPED, start().result())
        gate.open()
        p.awaitShown(vm)
        assertEquals("the user's scan is the one that is saved", 1L, revision())
        assertTrue(vm.state.value.downloads!!.upToDate)
        // And afterwards a look is welcome again.
        assertEquals(BackgroundLook.Outcome.DONE, start().result())
    }

    @Test
    fun `the user's scan ends a look first, and only the scan is saved`() {
        val gate = Gate()
        val running = start()
        gate.awaitReader()
        val vm = p.home()
        vm.scan()
        TestApp.settle(20)
        gate.open()
        p.awaitShown(vm)
        assertEquals(BackgroundLook.Outcome.STOPPED, running.result())
        assertEquals(1L, revision())
        assertEquals(0, staged())
    }

    @Test
    fun `turned off at any step, nothing of the look is saved or counted`() {
        // Every step at which the look asks MediaStore something, one after the other.
        val steps = AtomicInteger()
        p.catalog.before = { steps.incrementAndGet() }
        assertEquals(BackgroundLook.Outcome.DONE, start().result())
        assertTrue("there are steps to stop at", steps.get() >= 4)
        for (step in 1..steps.get()) {
            val before = states()
            val checked = p.app.maintenancePrefs.lastCheckedAt
            val waiting = switches.waiting
            p.add("$ROOT/Download/new$step.apk", size = 5_000)
            val at = AtomicInteger()
            p.catalog.before = { if (at.incrementAndGet() == step) p.app.setBackgroundLook(false) }
            assertEquals("step $step", BackgroundLook.Outcome.STOPPED, start().result())
            assertEquals("step $step", before, states())
            assertEquals("step $step", waiting, switches.waiting)
            assertEquals("step $step", checked, p.app.maintenancePrefs.lastCheckedAt)
            p.app.setBackgroundLook(true)
        }
        p.catalog.before = null
        assertEquals(BackgroundLook.Outcome.DONE, start().result())
        assertTrue(switches.waiting!!.files > 0)
    }

    @Test
    fun `when Android ends the job nothing is saved, and the next day's look works`() {
        val gate = Gate()
        val job = scope.launch(Dispatchers.IO) { look.run() }
        gate.awaitReader()
        job.cancel()
        gate.open()
        runBlocking { job.join() }
        assertEquals(emptyList<Any>(), states())
        assertEquals(0, staged())
        assertEquals(BackgroundLook.Outcome.DONE, start().result())
        assertEquals(1L, revision())
    }

    @Test
    fun `after a provider or a database that failed the next look has its turn and is saved`() {
        val failures = listOf<Pair<String, () -> Unit>>(
            "MediaStore" to {
                p.catalog.before = { throw IllegalStateException("away") }
                p.media.failure = { IllegalStateException("away") }
            },
            "the database" to {
                p.app.database.openHelper.writableDatabase.execSQL(
                    "CREATE TRIGGER full BEFORE INSERT ON inventory_run BEGIN SELECT RAISE(ABORT, 'disk full'); END",
                )
            },
        )
        for ((who, fail) in failures) {
            val before = states()
            val revision = revision()
            fail()
            assertEquals(who, BackgroundLook.Outcome.INCOMPLETE, start().result())
            if (who == "the database") assertEquals(before to revision, states() to revision())
            p.catalog.before = null
            p.media.failure = null
            p.app.database.openHelper.writableDatabase.execSQL("DROP TRIGGER IF EXISTS full")
            assertEquals("$who is back", BackgroundLook.Outcome.DONE, start().result())
            assertEquals(0, staged())
        }
    }

    @Test
    fun `ended at the moment of saving, either all of it is saved or nothing`() {
        lateinit var running: Deferred<BackgroundLook.Outcome>
        val known = CountDownLatch(1)
        atPublication {
            known.await(20, TimeUnit.SECONDS)
            running.cancel()
        }
        running = start()
        known.countDown()
        runBlocking { running.join() }
        val saved = runBlocking { p.app.inventory.ledger().keys }
        when (revision()) {
            1L -> assertEquals(
                setOf("$ROOT/Download/old.pdf") to 1,
                saved to states().count { it.source.name == ROOT || !p.walks },
            )

            else -> assertEquals(emptySet<String>() to emptyList<Any>(), saved to states())
        }
        assertEquals(0, staged())
        assertEquals("nothing is counted for a look that was ended", null, switches.waiting)
        assertEquals(BackgroundLook.Outcome.DONE, start().result())
        assertEquals(setOf("$ROOT/Download/old.pdf"), runBlocking { p.app.inventory.ledger().keys })
    }

    @Test
    fun `what a killed process had prepared is never shown and doesn't stop the next look`() {
        assertEquals(BackgroundLook.Outcome.DONE, start().result())
        val saved = states()
        runBlocking {
            val dead = p.app.inventory.begin()
            val source = saved.first().source
            val ghost = InventoryRow("$ROOT/Download/ghost.pdf", "$ROOT/Download/ghost.pdf", 1, 1)
            p.app.inventory.stage(dead, source, SourceDelta(listOf(ghost), emptyList()))
            p.app.inventory.stage(dead, SourceId.walk("/storage/GONE"), SourceDelta(listOf(ghost), emptyList()))
        }
        assertEquals(2, staged())
        assertEquals(saved, states())
        assertEquals(BackgroundLook.Outcome.DONE, start().result())
        assertEquals(0, staged())
        assertFalse(runBlocking { "$ROOT/Download/ghost.pdf" in p.app.inventory.ledger() })
        assertEquals(2L, revision())
    }

    /** Calls [then] once, when the next revision is being written: after the last question about access. */
    private fun atPublication(then: () -> Unit) {
        val once = AtomicInteger()
        p.app.databaseFactory = { context ->
            androidx.room.Room.inMemoryDatabaseBuilder(context, KeepClearDatabase::class.java)
                .setQueryCallback({ sql, _ ->
                    if (sql.startsWith("UPDATE inventory_meta") && once.getAndIncrement() == 0) then()
                }, Runnable::run)
                .build()
        }
    }

    @Test
    fun `T16 files that may not be read any more are never summarised, however late access goes`() {
        p.grant(Manifest.permission.POST_NOTIFICATIONS)
        switches.weeklySummary = true
        atPublication {
            p.allFiles(false)
            p.deny(*MaintenancePhone.MEDIA)
        }
        assertEquals(BackgroundLook.Outcome.DONE, start().result())
        val counted = switches.waiting!!
        // What was there at the first look is never new; the count is made up, its scope is what this is about.
        switches.waiting = counted.copy(files = 6, newestAt = noon - 1_000, at = noon)
        runBlocking { WeeklySummary.check(p.app, noon, zone) }
        assertEquals("counted with all files, but there is no access now", 0, shown().size)
    }

    @Test
    fun `turned off while it is being saved, the look counts nothing`() {
        atPublication { p.app.setBackgroundLook(false) }
        assertCountsNothing()
    }

    @Test
    fun `the switch alone is enough, before anyone has come to stop the look`() {
        atPublication { switches.lookInBackground = false }
        assertCountsNothing()
    }

    private fun assertCountsNothing() {
        assertEquals(BackgroundLook.Outcome.STOPPED, start().result())
        assertEquals(null, switches.waiting)
        assertEquals(null, p.app.maintenancePrefs.lastCheckedAt)
    }

    private val zone = ZoneId.systemDefault()
    private val noon = LocalDateTime.now().withHour(12).atZone(zone).toInstant().toEpochMilli()
    private val manager get() = p.app.getSystemService(NotificationManager::class.java)

    private fun shown(): List<Notification> = shadowOf(manager).allNotifications

    private fun waiting() {
        p.grant(Manifest.permission.POST_NOTIFICATIONS)
        switches.weeklySummary = true
        val tag = runBlocking { InventoryAccess.current(p.app) }.tag
        switches.waiting = WaitingFacts(6, 5_000, noon - 1_000, tag, noon)
    }

    @Test
    fun `a summary that is no longer true leaves the screen`() {
        val vm = p.home()
        val ends = mapOf<String, () -> Unit>(
            "the user turned summaries off" to { p.app.setWeeklySummary(false) },
            "the user sees the downloads" to { vm.openDownloads() },
            "access was taken back" to {
                p.allFiles(false)
                p.deny(*MaintenancePhone.MEDIA)
                vm.refresh()
            },
        )
        vm.refresh()
        p.awaitShown(vm)
        for ((why, end) in ends) {
            waiting()
            switches.summaryShownAt = 0
            switches.seenAt = 0
            runBlocking { WeeklySummary.check(p.app, noon, zone) }
            assertEquals(why, 1, shown().size)
            end()
            TestApp.awaitMain(why) { shown().isEmpty() }
        }
    }

    @Test
    fun `two checks at the same moment show one summary`() {
        waiting()
        val count = CompletableDeferred<Unit>()
        val checks = List(6) {
            scope.async(Dispatchers.IO) {
                count.await()
                WeeklySummary.check(p.app, noon, zone)
            }
        }
        count.complete(Unit)
        assertEquals(1, checks.map { it.result() }.count { it })
        assertEquals(1, shown().size)
    }
}
