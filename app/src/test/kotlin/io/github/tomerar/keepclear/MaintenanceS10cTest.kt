// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import io.github.tomerar.keepclear.core.model.Category
import io.github.tomerar.keepclear.core.storage.FakeStorageGateway
import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.engine.classify.ClassificationSummary
import io.github.tomerar.keepclear.engine.classify.Classifier
import io.github.tomerar.keepclear.engine.classify.Total
import io.github.tomerar.keepclear.engine.enrich.Stays
import io.github.tomerar.keepclear.engine.scan.ScanItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** S10c: the search for exact copies inside the app: when it reads, when it ends, and what it may still show. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], shadows = [AllFilesSwitch::class])
class MaintenanceS10cTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val root = "/storage/emulated/0"
    private val now = 1_790_000_000_000L
    private val old = now - 90L * 86_400_000
    private val files = FakeStorageGateway(clock = { now })
    private val opened = AtomicInteger()

    /** One thing at a time, like the main thread the app's controller runs on. */
    private val work = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))

    private fun act(block: () -> Unit) = runBlocking(work.coroutineContext.minusKey(Job)) { block() }

    @Volatile private var busy = false
    private val controller = CopiesController({ files }, MemoryHashCache(), work, fileActionActive = { busy })

    @After
    fun end() = work.cancel()

    private val a = "$root/Download/report.pdf"
    private val b = "$root/Documents/report copy.pdf"
    private val c = "$root/Movies/clip.mp4"
    private val d = "$root/Download/clip.mp4"

    private fun phone() {
        files.addFile(a, 3_000_000, old, 1)
        files.addFile(b, 3_000_000, old, 1)
        files.addFile(c, 9_000_000, old, 2)
        files.addFile(d, 9_000_000, old, 2)
        files.beforeOp = { op, _ -> if (op == FakeStorageGateway.Op.OPEN_READ) opened.incrementAndGet() }
    }

    private fun summary(vararg paths: String, kept: List<String> = emptyList()) = runBlocking {
        val classifier = Classifier(keptByUser = kept)
        ClassificationSummary.of(
            paths.map { path ->
                val stat = files.stat(KPath.Local(path))!!
                classifier.classify(
                    ScanItem(stat.path, path, stat.size, stat.mtimeMillis, stat.identity),
                    now = now,
                )
            },
        )
    }

    private fun until(what: String, predicate: (CopiesUi) -> Boolean): CopiesUi {
        val end = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < end) {
            controller.state.value.takeIf(predicate)?.let { return it }
            Thread.sleep(5)
        }
        throw AssertionError("$what: timed out; last state ${controller.state.value}")
    }

    private fun names(ui: CopiesUi) = ui.groups.map { g -> g.copies.map { it.path }.toSet() }

    private fun searched(): CopiesUi {
        act { controller.show(summary(a, b, c, d)) }
        act(controller::open)
        until("known") { it.toCompare != null }
        act(controller::start)
        return until("done") { it.phase == CopiesPhase.DONE }
    }

    /** Waits inside the first read of [path] until [go] is counted down. */
    private fun holdAt(path: String, reached: CountDownLatch, go: CountDownLatch) {
        files.onReadProgress = { at, read ->
            if (at.toString() == path && read > 1_500_000 && reached.count > 0) {
                reached.countDown()
                go.await(10, TimeUnit.SECONDS)
            }
        }
    }

    @Test
    fun `nothing is worked out before the screen is open, and nothing is read before the tap`() {
        phone()
        act { controller.show(summary(a, b, c, d)) }
        act {}
        assertNull(controller.state.value.toCompare)
        act(controller::open)
        assertEquals(Total(4, 24_000_000), until("known") { it.toCompare != null }.toCompare)
        assertEquals(0, opened.get())
        act(controller::start)
        val done = until("done") { it.phase == CopiesPhase.DONE }
        assertEquals(listOf(setOf(c, d), setOf(a, b)), names(done))
        // One of each pair, never both.
        assertEquals(Total(2, 12_000_000), done.extra)
        assertTrue(opened.get() > 0)
    }

    @Test
    fun `Stop ends it inside a file, nothing late changes the screen, and Continue finds the rest`() {
        phone()
        act { controller.show(summary(a, b, c, d)) }
        act(controller::open)
        until("known") { it.toCompare != null }
        val reached = CountDownLatch(1)
        val go = CountDownLatch(1)
        holdAt(a, reached, go)
        act(controller::start)
        assertTrue(reached.await(10, TimeUnit.SECONDS))
        val found = controller.state.value.groups
        assertEquals(1, found.size)
        act(controller::stop)
        val stopped = controller.state.value
        assertEquals(CopiesPhase.STOPPED, stopped.phase)
        assertFalse(stopped.waits)
        go.countDown()
        Thread.sleep(100)
        act {}
        assertEquals(stopped, controller.state.value)
        act(controller::start)
        assertEquals(2, until("done") { it.phase == CopiesPhase.DONE }.groups.size)
    }

    @Test
    fun `a clean or a backup goes first, whether it started before or after the search`() {
        phone()
        act { controller.show(summary(a, b, c, d)) }
        act(controller::open)
        until("known") { it.toCompare != null }
        busy = true
        act(controller::start)
        assertTrue(controller.state.value.waits)
        assertEquals(0, opened.get())
        busy = false
        val reached = CountDownLatch(1)
        val go = CountDownLatch(1)
        holdAt(a, reached, go)
        act(controller::start)
        assertTrue(reached.await(10, TimeUnit.SECONDS))
        busy = true
        go.countDown()
        val waits = until("waits") { it.phase == CopiesPhase.STOPPED }
        assertTrue(waits.waits)
        // What was compared to the end before that stays.
        assertEquals(1, waits.groups.size)
    }

    @Test
    fun `when access shrinks everything found is gone, also from a search that is still running (P09)`() {
        phone()
        val all = summary(a, b, c, d)
        act { controller.show(all) }
        act(controller::open)
        until("known") { it.toCompare != null }
        val reached = CountDownLatch(1)
        val go = CountDownLatch(1)
        holdAt(a, reached, go)
        act(controller::start)
        assertTrue(reached.await(10, TimeUnit.SECONDS))
        act { controller.show(null) }
        go.countDown()
        Thread.sleep(100)
        act {}
        val hidden = controller.state.value
        assertEquals(CopiesUi(run = hidden.run), hidden)
        // The next scan sees only two files. What the first one found never comes back by itself.
        act { controller.show(summary(a, b)) }
        assertEquals(Total(2, 6_000_000), until("known again") { it.toCompare != null }.toCompare)
        assertEquals(emptyList<Any>(), controller.state.value.groups)
    }

    @Test
    fun `what was found follows every scan - changed, kept and removed files leave, and a restored one is back`() {
        phone()
        assertEquals(2, searched().groups.size)

        fun after(latest: ClassificationSummary): CopiesUi {
            val before = controller.state.value
            act { controller.show(latest) }
            return until("followed") { it != before }
        }
        // Kept from its own screen: it isn't offered anywhere, and its pair is no pair any more.
        assertEquals(listOf(setOf(a, b)), names(after(summary(a, b, c, d, kept = listOf(d)))))
        // Removed, and then put back with Undo.
        assertEquals(emptyList<Any>(), after(summary(a, c)).groups)
        assertEquals(2, after(summary(a, b, c, d)).groups.size)
        // Written over since: what was proved was about another content.
        files.modify(d, FakeStorageGateway.Content.Virtual(7, 9_000_000), mtime = old + 1_000)
        assertEquals(1, after(summary(a, b, c, d)).groups.size)
    }

    @Test
    fun `the screen isn't left standing when access is taken back`() {
        val state = HomeUiState(screens = listOf(Screen.Home, Screen.CategoryList(Category.REVIEW), Screen.Copies))
        assertEquals(listOf<Screen>(Screen.Home), AccessChange.hideResults(state).screens)
        val direct = HomeUiState(screens = listOf(Screen.Home, Screen.Space, Screen.Copies))
        assertEquals(listOf(Screen.Home, Screen.Space), AccessChange.hideResults(direct).screens)
    }

    @Test
    fun `through the whole app - the chosen copy goes to the trash, one that changed stays, test mode moves nothing`() {
        val p = MaintenancePhone(tmp.newFolder("phone"))
        try {
            assumeTrue(p.walks)
            val one = "${MaintenancePhone.ROOT}/Download/report.pdf"
            val two = "${MaintenancePhone.ROOT}/Documents/report.pdf"
            val content = ByteArray(300_000) { (it % 101).toByte() }
            for (path in listOf(one, two)) {
                p.add(path, size = 300_000, mime = "application/pdf")
                p.files.modify(path, FakeStorageGateway.Content.Bytes(content), MaintenancePhone.OLD)
            }
            val vm = p.home()
            vm.refresh()
            p.awaitShown(vm)
            val copies = CopiesController({ p.app.actionGateway }, p.app.hashCache, work, fileActionActive = { false })
            act { copies.show(vm.state.value.summary) }
            act(copies::open)
            TestApp.awaitMain("known") { copies.state.value.toCompare != null }
            act(copies::start)
            TestApp.awaitMain("compared") { copies.state.value.phase == CopiesPhase.DONE }
            val group = copies.state.value.groups.single()
            assertEquals(listOf<Stays?>(null, null), group.copies.map { it.stays })
            val chosen = group.copies.single { it.path == one }.item

            fun remove() {
                vm.clean(listOf(chosen), userConfirmed(listOf(one)), copies.state.value.evidence(setOf(one)))
                TestApp.awaitMain("cleaned") { vm.state.value.cleanResult != null && !vm.state.value.busy }
            }
            // P15: test mode is on in this build. It says what would happen, and nothing does.
            assertTrue(p.app.testMode.isOn)
            remove()
            assertTrue(vm.state.value.cleanResult!!.simulated)
            assertTrue(p.files.exists(one))
            p.app.testMode.turnOff()

            // P02: the copy that should stay was written over in place, with the same size and date.
            val changed = content.copyOf().also { it[150_000] = 127 }
            p.files.modify(two, FakeStorageGateway.Content.Bytes(changed), MaintenancePhone.OLD)
            remove()
            assertEquals(1, vm.state.value.cleanResult!!.skipped)
            assertTrue(p.files.exists(one))
            assertTrue(p.files.exists(two))

            // E-CP-10: nothing is known about a second copy any more. What was confirmed doesn't go without one.
            vm.clean(listOf(chosen), userConfirmed(listOf(one)), emptyMap())
            TestApp.awaitMain("nothing to rely on") { vm.state.value.cleanResult != null && !vm.state.value.busy }
            assertEquals(1, vm.state.value.cleanResult!!.skipped)
            assertTrue(p.files.exists(one))

            p.files.modify(two, FakeStorageGateway.Content.Bytes(content), MaintenancePhone.OLD)
            remove()
            assertEquals(1, vm.state.value.cleanResult!!.done.files)
            assertEquals(listOf(one), vm.state.value.cleanResult!!.trashedPaths)
            assertFalse(p.files.exists(one))
            assertTrue(p.files.readAllBytes(two).contentEquals(content))
        } finally {
            p.close()
        }
    }
}
