// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import io.github.tomerar.keepclear.core.gallery.GalleryExclusions
import io.github.tomerar.keepclear.core.model.Category
import io.github.tomerar.keepclear.core.safety.ProtectedPaths
import io.github.tomerar.keepclear.engine.classify.ClassifiedItem
import io.github.tomerar.keepclear.engine.gallery.GalleryScope
import io.github.tomerar.keepclear.engine.gallery.KeeperReason
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * G4a: the read-only gallery comparison wired into the app (GAL-2/4/6/10/21, AC-G1/3/5, E-G20). A real coordinator
 * over fakes ([GalleryFakes]); the app's controller maps its progress to what the screens show.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class G4aGalleryTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val fakes = GalleryFakes()

    /** One thing at a time, like the main thread the app's controller runs on. */
    private val work = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))

    /** What the user does, on that same thread: nothing of the controller's own runs in the middle of it. */
    private fun act(block: () -> Unit) = runBlocking(work.coroutineContext.minusKey(Job)) { block() }

    private var created = 0
    private val controller = GalleryController(
        coordinator = lazyCoordinator(),
        liveScope = { fakes.scope },
        exclusions = { { live } },
        scope = work,
        fileActionActive = { busy },
    )

    /** E-G20: a file action is running (the app's gate). */
    @Volatile private var busy = false

    /** The live exclusions the controller reads (kept roots change between steps of a test). */
    @Volatile private var live = GalleryExclusions(ProtectedPaths())

    private fun lazyCoordinator(): () -> io.github.tomerar.keepclear.core.gallery.GalleryCoordinator {
        val c by lazy {
            created++
            fakes.coordinator()
        }
        return { c }
    }

    @After
    fun end() = work.cancel()

    /** The [n]th decode waits for [gate] (a stop or pause cancels the wait; the photo stays not reached). */
    private fun blockRead(n: Int, gate: CompletableDeferred<Unit>, fakes: GalleryFakes = this.fakes) {
        val reads = java.util.concurrent.atomic.AtomicInteger()
        fakes.beforeRead = { if (reads.incrementAndGet() == n) gate.await() }
    }

    /** Polls (a state equal to the last one is not emitted again, and [created] is not part of it). */
    private fun until(predicate: (GalleryUi) -> Boolean): GalleryUi {
        val end = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < end) {
            controller.state.value.takeIf(predicate)?.let { return it }
            Thread.sleep(5)
        }
        throw AssertionError("timed out; last state: ${controller.state.value}")
    }

    /** Two look-alike pairs (one with a clear keeper, one tied) and three unrelated photos. */
    private fun library(memories: Boolean = false, fakes: GalleryFakes = this.fakes): List<ClassifiedItem> {
        val a = GalleryFakes.photo(1, if (memories) Category.MOVE else Category.REVIEW)
        val b = GalleryFakes.photo(2, Category.REVIEW)
        val c = GalleryFakes.photo(3)
        val d = GalleryFakes.photo(4)
        fakes.family[a.item.path] = 0
        fakes.family[b.item.path] = 0
        fakes.pixels[a.item.path] = 4_000_000L // four times the pixels: a clear keeper
        fakes.family[c.item.path] = 1
        fakes.family[d.item.path] = 1 // equal quality: no clear recommendation
        return listOf(a, b, c, d) + (5..7).map { GalleryFakes.photo(it) }
    }

    @Test
    fun `a complete run over all photos shows groups, a reasoned keeper and an abstention, nothing chosen`() {
        val items = library()
        val summary = GalleryFakes.summary(items)
        val before = summary.total(Category.REVIEW)
        act { controller.start(summary, scanComplete = true) }
        val done = until { it.phase == GalleryPhase.DONE }
        assertEquals(GalleryScope.FULL_IMAGES, done.scope)
        assertEquals(7, done.total)
        assertEquals(7, done.compared)
        assertEquals(0, done.skipped)
        assertTrue("only a whole, unskipped run may say all photos", done.complete)
        assertEquals(2, done.groups.size)
        val clear = done.groups.single { it.members.any { m -> m.item.item.path.endsWith("IMG_1.jpg") } }
        assertEquals(listOf(KeeperReason.HIGHER_USABLE_RESOLUTION), clear.reasons)
        assertEquals(items[0], clear.suggested!!.item)
        assertEquals(1, clear.members.count { it.suggested })
        val tied = done.groups.single { it != clear }
        assertTrue("abstention: no reasons", tied.reasons.isEmpty())
        assertNull("abstention: no marker", tied.suggested)
        // GAL-21: virtual groups change no lane total; the scan's summary is only read.
        assertEquals(before, summary.total(Category.REVIEW))
    }

    @Test
    fun `selected photos or a skipped photo never read as all photos`() {
        fakes.scope.scope = GalleryScope.SELECTED
        act { controller.start(GalleryFakes.summary(library()), scanComplete = true) }
        val selected = until { it.phase == GalleryPhase.DONE }
        assertEquals(GalleryScope.SELECTED, selected.scope)
        assertFalse(selected.complete)

        fakes.scope.scope = GalleryScope.FULL_IMAGES
        val items = library()
        fakes.unsupported += items.last().item.path
        act { controller.start(GalleryFakes.summary(items), scanComplete = true) }
        val skipped = until { it.phase == GalleryPhase.DONE && it.scope == GalleryScope.FULL_IMAGES }
        assertEquals(1, skipped.skipped)
        assertEquals(6, skipped.compared)
        assertFalse("an unsupported photo is not compared, so this is not every photo", skipped.complete)

        fakes.unsupported.clear()
        act { controller.start(GalleryFakes.summary(library()), scanComplete = false) }
        assertFalse("an incomplete scan", until { it.phase == GalleryPhase.DONE && it.skipped == 0 }.complete)
    }

    @Test
    fun `no access reads nothing and shows no groups`() {
        fakes.scope.scope = GalleryScope.NONE
        act { controller.checkScope() }
        assertEquals(GalleryPhase.NO_ACCESS, until { it.scope == GalleryScope.NONE }.phase)
        act { controller.start(GalleryFakes.summary(library()), scanComplete = true) }
        val ui = until { it.phase == GalleryPhase.NO_ACCESS && created == 1 }
        assertTrue(ui.groups.isEmpty())
        assertEquals(0, fakes.decoded.get())
    }

    @Test
    fun `nothing is created before the user starts, and no scan means nothing to compare`() {
        act { controller.checkScope() }
        until { it.scope == GalleryScope.FULL_IMAGES }
        assertEquals("checking the scope creates no coordinator", 0, created)
        act { controller.start(null, scanComplete = false) }
        assertEquals(GalleryPhase.NO_SCAN, until { it.phase == GalleryPhase.NO_SCAN }.phase)
        assertEquals(0, created)
    }

    @Test
    fun `stop leaves an honest partial result and Continue finishes the same run`() {
        val gate = CompletableDeferred<Unit>()
        val items = library()
        blockRead(4, gate)
        act { controller.start(GalleryFakes.summary(items), scanComplete = true) }
        until { it.running && it.done == 3 }
        act { controller.stop() }
        val stopped = until { it.phase == GalleryPhase.STOPPED }
        assertFalse(stopped.complete)
        assertEquals(3, stopped.compared)
        assertEquals(4, stopped.details.notReached)
        assertTrue(stopped.resumable)
        fakes.beforeRead = {}
        act { controller.continueRun() }
        val done = until { it.phase == GalleryPhase.DONE }
        assertEquals(7, done.compared)
        assertEquals(2, done.groups.size)
    }

    @Test
    fun `keep this time hides a group for this session only, and the next comparison offers it again`() {
        val items = library()
        act { controller.start(GalleryFakes.summary(items), scanComplete = true) }
        val done = until { it.phase == GalleryPhase.DONE }
        val id = done.groups.first().id
        act { controller.keepThisTime(id) }
        val after = until { it.groups.size == 1 }
        assertTrue(after.groups.none { it.id == id })
        act { controller.start(GalleryFakes.summary(items), scanComplete = true) }
        assertTrue(until { it.phase == GalleryPhase.DONE && it.groups.size == 2 }.groups.any { it.id == id })
    }

    @Test
    fun `don't suggest this again takes the photo out of its group at once`() {
        val items = library()
        act { controller.start(GalleryFakes.summary(items), scanComplete = true) }
        until { it.phase == GalleryPhase.DONE }
        act { controller.dontOffer(items[0].item.path) }
        // A pair with one photo left is no group.
        val after = until { it.groups.size == 1 }
        assertTrue(after.groups.single().members.none { it.item == items[0] })
    }

    @Test
    fun `back on the gallery, photos the latest scan dropped or the user kept leave their groups (C235)`() {
        val items = library()
        act { controller.start(GalleryFakes.summary(items), scanComplete = true) }
        assertEquals(2, until { it.phase == GalleryPhase.DONE }.groups.size)
        // Nothing changed: the same groups.
        act { controller.refresh(GalleryFakes.summary(items)) }
        assertEquals(2, controller.state.value.groups.size)
        // The tied pair's photo 3 was cleaned since: the latest scan has no such item, so that pair is no group.
        act { controller.refresh(GalleryFakes.summary(items.filterNot { it == items[2] })) }
        val cleaned = until { it.groups.size == 1 }
        assertTrue(cleaned.groups.single().members.none { it.item == items[2] })
        // Photo 1 was kept from the photo preview ("Don't suggest this again"): its pair goes too.
        live = GalleryExclusions(ProtectedPaths(), setOf("/storage/emulated/0/Pictures/Saved/IMG_1.jpg"))
        act { controller.refresh(GalleryFakes.summary(items.filterNot { it == items[2] })) }
        assertTrue(until { it.groups.isEmpty() }.groups.isEmpty())
    }

    @Test
    fun `back on the gallery, a changed lane shows, an edited photo or a new favourite leaves`() {
        val items = library()
        act { controller.start(GalleryFakes.summary(items), scanComplete = true) }
        until { it.phase == GalleryPhase.DONE }
        val moved = items[1].copy(category = Category.MOVE)
        act { controller.refresh(GalleryFakes.summary(items.map { if (it == items[1]) moved else it })) }
        val shown = until { s -> s.groups.any { g -> g.members.any { it.item == moved } } }
        assertTrue(shown.groups.single { g -> g.members.any { it.item == moved } }.hasMemories)
        // Photo 3 edited in place (same row and path, a new time): its old measurements no longer describe it.
        val edited = items[2].copy(item = items[2].item.copy(mtimeMillis = items[2].item.mtimeMillis + 1))
        act {
            controller.refresh(
                GalleryFakes.summary(
                    items.map {
                        if (it == items[1]) {
                            moved
                        } else if (it == items[2]) {
                            edited
                        } else {
                            it
                        }
                    },
                ),
            )
        }
        val after = until { it.groups.size == 1 }
        assertTrue(after.groups.single().members.none { it.item.item.path == edited.item.path })
        // Photo 1 made a favourite in another gallery app (unchanged path, size and time): a run would not compare
        // it any more, so its pair goes too.
        val favourite = items[0].copy(item = items[0].item.copy(isFavorite = true))
        act { controller.refresh(GalleryFakes.summary(listOf(favourite, moved, edited) + items.drop(3))) }
        assertTrue(until { it.groups.isEmpty() }.groups.isEmpty())
    }

    @Test
    fun `memories are flagged for backup and keep their lane`() {
        val items = library(memories = true)
        act { controller.start(GalleryFakes.summary(items), scanComplete = true) }
        val done = until { it.phase == GalleryPhase.DONE }
        val mixed = done.groups.single { it.hasMemories }
        assertEquals(Category.MOVE, mixed.members.single { it.item == items[0] }.item.category)
        assertEquals(Category.REVIEW, mixed.members.single { it.item == items[1] }.item.category)
        assertFalse(done.groups.single { it != mixed }.hasMemories)
    }

    @Test
    fun `an access change after the run hides the groups (AC-G1, E-G02)`() {
        act { controller.start(GalleryFakes.summary(library()), scanComplete = true) }
        until { it.phase == GalleryPhase.DONE && it.groups.isNotEmpty() }
        fakes.scope.scope = GalleryScope.SELECTED
        act { controller.checkScope() }
        val changed = until { it.phase == GalleryPhase.ACCESS_CHANGED }
        assertTrue(changed.groups.isEmpty())
        assertEquals(GalleryScope.SELECTED, changed.scope)
        // C238: a refresh with a new scan, or "Keep this time", never brings back the old access's groups.
        val items = library()
        act { controller.refresh(GalleryFakes.summary(items.filterNot { it == items[6] })) }
        act { controller.keepThisTime("none") }
        Thread.sleep(200)
        assertEquals(GalleryPhase.ACCESS_CHANGED, controller.state.value.phase)
        assertTrue(controller.state.value.groups.isEmpty())
        // A new run starts afresh.
        act { controller.start(GalleryFakes.summary(items), scanComplete = true) }
        assertEquals(GalleryPhase.DONE, until { it.phase == GalleryPhase.DONE }.phase)
    }

    @Test
    fun `start and Continue wait while a file action runs (C237)`() {
        busy = true
        val items = library()
        act { controller.start(GalleryFakes.summary(items), scanComplete = true) }
        assertEquals(GalleryPhase.PAUSED_FOR_FILE_ACTION, controller.state.value.phase)
        assertEquals(0, created)
        act { controller.continueRun() }
        Thread.sleep(100)
        assertEquals(GalleryPhase.PAUSED_FOR_FILE_ACTION, controller.state.value.phase)
        assertEquals(0, created)
        busy = false
        act { controller.continueRun() }
        assertEquals(2, until { it.phase == GalleryPhase.DONE }.groups.size)
    }

    @Test
    fun `the end of a stopped run never replaces that Continue waits for a file action (C237)`() {
        // The controller's own thread, moved on by hand: the run's result arrives after the user tapped Continue.
        val queue = java.util.concurrent.LinkedBlockingQueue<Runnable>()
        val byHand = object : kotlinx.coroutines.CoroutineDispatcher() {
            override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) = queue.put(block)
        }
        val scope = CoroutineScope(SupervisorJob() + byHand)
        val c = GalleryController(lazyCoordinator(), { fakes.scope }, { { live } }, scope, fileActionActive = { busy })

        fun step() = checkNotNull(queue.poll(10, java.util.concurrent.TimeUnit.SECONDS)) { "nothing to do" }.run()
        blockRead(3, CompletableDeferred())
        c.start(GalleryFakes.summary(library()), scanComplete = true)
        while (!(c.state.value.running && c.state.value.done >= 2)) step()
        c.stop()
        while (c.state.value.phase != GalleryPhase.STOPPED) step()
        busy = true
        c.continueRun()
        step()
        assertEquals(GalleryPhase.PAUSED_FOR_FILE_ACTION, c.state.value.phase)
        scope.cancel()
    }

    @Test
    fun `a stopped comparison doesn't continue while a file action runs (C237)`() {
        val gate = CompletableDeferred<Unit>()
        blockRead(3, gate)
        act { controller.start(GalleryFakes.summary(library()), scanComplete = true) }
        until { it.running && it.done >= 2 }
        act { controller.stop() }
        until { it.phase == GalleryPhase.STOPPED }
        gate.complete(Unit)
        busy = true
        act { controller.continueRun() }
        Thread.sleep(100)
        assertEquals(GalleryPhase.PAUSED_FOR_FILE_ACTION, controller.state.value.phase)
        busy = false
        act { controller.continueRun() }
        assertEquals(GalleryPhase.DONE, until { it.phase == GalleryPhase.DONE }.phase)
    }

    @Test
    fun `the app's file-action gate follows a backup, a task and Home's clean (C237)`() {
        val test = TestApp(tmp.newFolder())
        assertFalse(test.app.fileActionActive())
        test.app.moveController.setRunning("job")
        assertTrue(test.app.fileActionActive())
        test.app.moveController.setRunning(null)
        assertFalse(test.app.fileActionActive())
        val gate = CompletableDeferred<Unit>()
        test.app.moveController.runTask(test.app, TaskKind.CHECK) { gate.await() }
        assertTrue(test.app.fileActionActive())
        gate.complete(Unit)
        runBlocking { withTimeout(10_000) { test.app.moveController.task.first { it == null } } }
        assertFalse(test.app.fileActionActive())
        test.app.homeFileAction = true
        assertTrue(test.app.fileActionActive())
    }

    // ------------------------------------------------------------------ E-G20: file actions take priority

    private fun runningOnApp(test: TestApp): CompletableDeferred<Unit> {
        // Its own fakes: a cache shared with an earlier run would answer without reads.
        val own = GalleryFakes()
        val gate = CompletableDeferred<Unit>()
        val items = library(fakes = own)
        blockRead(3, gate, own)
        test.app.galleryFactory = { own.coordinator() }
        val c =
            GalleryController({ test.app.gallery }, { own.scope }, { { GalleryExclusions(ProtectedPaths()) } }, work)
        c.start(GalleryFakes.summary(items), scanComplete = true)
        runBlocking { withTimeout(10_000) { c.state.first { it.running && it.done >= 2 } } }
        return gate
    }

    @Test
    fun `the clean and trash executor pauses a running comparison`() {
        val test = TestApp(tmp.newFolder())
        runningOnApp(test)
        runBlocking { test.app.executor() }
        val paused = runBlocking {
            withTimeout(10_000) { test.app.gallery.progress.first { !it.state.running() } }
        }
        assertEquals(io.github.tomerar.keepclear.core.gallery.GalleryRunState.PAUSED_FOR_FILE_ACTION, paused.state)
        assertTrue(paused.partial)
    }

    @Test
    fun `a backup start and a free, check or restore task pause a running comparison`() {
        for (action in listOf("backup", "task")) {
            val test = TestApp(tmp.newFolder())
            test.app.moveController.startJobService = { _, _ -> }
            runningOnApp(test)
            when (action) {
                "backup" -> test.app.moveController.start(test.app, "job")
                else -> test.app.moveController.runTask(test.app, TaskKind.CHECK) { }
            }
            val paused = runBlocking {
                withTimeout(10_000) { test.app.gallery.progress.first { !it.state.running() } }
            }
            assertEquals(
                action,
                io.github.tomerar.keepclear.core.gallery.GalleryRunState.PAUSED_FOR_FILE_ACTION,
                paused.state,
            )
        }
    }

    @Test
    fun `the clean flow pauses the comparison before it plans, and the hook never creates the coordinator`() {
        val idle = TestApp(tmp.newFolder())
        var made = 0
        idle.app.galleryFactory = {
            made++
            fakes.coordinator()
        }
        runBlocking { idle.app.executor() }
        idle.app.pauseGalleryForFileAction()
        assertEquals(0, made)

        val test = TestApp(tmp.newFolder())
        runningOnApp(test)
        val home = test.viewModel(HomeViewModel::class.java)
        home.clean(emptyList(), io.github.tomerar.keepclear.core.safety.Confirmation.of(emptyList(), 1L))
        val paused = runBlocking {
            withTimeout(10_000) { test.app.gallery.progress.first { !it.state.running() } }
        }
        assertEquals(io.github.tomerar.keepclear.core.gallery.GalleryRunState.PAUSED_FOR_FILE_ACTION, paused.state)
    }

    @Test
    fun `leaving the app stops a running comparison and only Continue resumes it (C236)`() {
        val idle = TestApp(tmp.newFolder())
        var made = 0
        idle.app.galleryFactory = {
            made++
            fakes.coordinator()
        }
        idle.app.stopGalleryInBackground()
        assertEquals(0, made)

        val test = TestApp(tmp.newFolder())
        val gate = runningOnApp(test)
        test.app.stopGalleryInBackground()
        val stopped = runBlocking {
            withTimeout(10_000) { test.app.gallery.progress.first { !it.state.running() } }
        }
        assertEquals(io.github.tomerar.keepclear.core.gallery.GalleryRunState.STOPPED, stopped.state)
        assertTrue(stopped.partial)
        gate.complete(Unit)
        // A later background transition leaves the stopped (or a finished) run as it is.
        test.app.stopGalleryInBackground()
        assertEquals(stopped.state, test.app.gallery.progress.value.state)
    }

    @Test
    fun `the ViewModel creates nothing until a run starts`() {
        val test = TestApp(tmp.newFolder())
        var made = 0
        test.app.galleryFactory = {
            made++
            fakes.coordinator()
        }
        test.viewModel(GalleryViewModel::class.java)
        assertEquals(0, made)
    }

    private fun io.github.tomerar.keepclear.core.gallery.GalleryRunState.running() =
        this == io.github.tomerar.keepclear.core.gallery.GalleryRunState.RUNNING ||
            this == io.github.tomerar.keepclear.core.gallery.GalleryRunState.IDLE
}
