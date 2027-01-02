// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import android.app.Notification
import android.app.Service
import android.content.Intent
import android.os.Looper
import io.github.tomerar.keepclear.engine.move.JobState
import io.github.tomerar.keepclear.engine.move.MoveJob
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowService
import org.robolectric.util.ReflectionHelpers
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Android's calls of the service, in order; its "not in the foreground any more" can be held in the middle. */
@Implements(Service::class)
class WatchedService : ShadowService() {
    companion object {
        val calls = CopyOnWriteArrayList<String>()

        @Volatile var inStop: () -> Unit = {}
    }

    @Implementation
    override fun startForeground(id: Int, notification: Notification, foregroundServiceType: Int) {
        super.startForeground(id, notification, foregroundServiceType)
        calls += "foreground"
    }

    @Implementation
    override fun stopForeground(notificationBehavior: Int) {
        super.stopForeground(notificationBehavior)
        calls += "background"
        inStop()
    }

    @Implementation
    override fun stopSelf(startId: Int) {
        super.stopSelf(startId)
        calls += "stop $startId"
    }
}

/**
 * S9 (E2, MOVE-12): work that ends on a thread of its own must not stop the service under a backup that Android starts
 * at the same moment. `stopSelf(id)` ends the service when that id is the newest, and everything in it with it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], shadows = [WatchedService::class])
class MaintenanceS9ServiceStopTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var t: TestApp
    private lateinit var service: MoveService
    private val goOn = CompletableDeferred<Unit>()
    private val stopping = CountDownLatch(1)
    private val delivered = CountDownLatch(1)

    private val controller get() = t.app.moveController

    @Before
    fun setUp() {
        t = TestApp(tmp.newFolder("phone"))
        WatchedService.calls.clear()
        // The first stop stands still in the middle, as a call to Android may, until the next start was delivered.
        WatchedService.inStop = {
            if (stopping.count > 0 && Looper.myLooper() != Looper.getMainLooper()) {
                stopping.countDown()
                delivered.await(10, TimeUnit.SECONDS)
            }
        }
        // "first" ends at once, "next" runs until the test lets it end.
        t.app.targetOpener = { ref, _ ->
            if (ref == "next") goOn.await()
            OpenedTarget.Unavailable
        }
        runBlocking {
            for (id in listOf("first", "next")) {
                controller.store.putJob(MoveJob(id, "drive", "Drive", "KeepClear", 1, targetRef = id))
            }
        }
        val built = Robolectric.buildService(MoveService::class.java)
        service = built.get()
        ReflectionHelpers.setField(Service::class.java, service, "mApplication", t.app)
        built.create()
    }

    @After
    fun tearDown() {
        WatchedService.inStop = {}
        delivered.countDown()
        goOn.complete(Unit)
        t.close()
    }

    private fun copy(id: String) = Intent().putExtra(MoveService.EXTRA_JOB, id)

    /** The work that ran is stopping the service: on its own thread, or waiting for its turn on the main thread. */
    private fun awaitStopping() {
        val end = System.currentTimeMillis() + 10_000
        while (stopping.count > 0 && shadowOf(Looper.getMainLooper()).isIdle) {
            check(System.currentTimeMillis() < end) { "the service was never stopped: ${WatchedService.calls}" }
            Thread.sleep(5)
        }
    }

    /** Android delivers the next start, and the backup runs on in a service that nobody stopped. */
    private fun continueAndCheck() {
        // Seen from the main thread, the start is there once its first lines ran.
        val before = WatchedService.calls.size
        Thread {
            while (WatchedService.calls.drop(before).none { it == "foreground" }) Thread.sleep(1)
            delivered.countDown()
        }.apply { isDaemon = true }.start()
        service.onStartCommand(copy("next"), 0, 2)
        TestApp.awaitMain("the next backup runs") { controller.running.value == "next" }
        TestApp.settle(50)
        assertEquals("the service is in the foreground", "foreground", WatchedService.calls.last())
        assertEquals("nobody stopped it", emptyList<String>(), WatchedService.calls.filter { it == "stop 2" })

        // When that one ends, nothing is left and the service goes.
        goOn.complete(Unit)
        TestApp.awaitMain("the service ends") { WatchedService.calls.last() == "stop 2" }
        assertEquals("background", WatchedService.calls.dropLast(1).last())
        assertEquals(JobState.PAUSED, runBlocking { controller.store.job("next") }!!.state)
    }

    @Test
    fun `a backup continued while the last run stops the service keeps running`() {
        service.onStartCommand(copy("first"), 0, 1)
        awaitStopping()
        continueAndCheck()
    }

    @Test
    fun `a check that ended before Android delivered its start leaves no service behind`() {
        fun check() = Intent().putExtra(MoveService.EXTRA_TASK, TaskKind.CHECK.name)
        WatchedService.inStop = {}
        service.onStartCommand(check(), 0, 1)
        TestApp.awaitMain("the first one ends") { WatchedService.calls.last() == "stop 1" }
        // The next check is over too, and the service still lives: Android had its start before the first stop.
        service.onStartCommand(check(), 0, 2)
        TestApp.awaitMain("the service ends", 5_000) { WatchedService.calls.last() == "stop 2" }
    }

    @Test
    fun `a backup started while a check or restore stops the service keeps running`() {
        val taskEnds = CompletableDeferred<Unit>()
        controller.runTask(t.app, TaskKind.CHECK) { taskEnds.await() }
        service.onStartCommand(Intent().putExtra(MoveService.EXTRA_TASK, TaskKind.CHECK.name), 0, 1)
        taskEnds.complete(Unit)
        awaitStopping()
        continueAndCheck()
    }
}
