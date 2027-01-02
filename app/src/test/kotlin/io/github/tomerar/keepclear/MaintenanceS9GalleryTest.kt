// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import io.github.tomerar.keepclear.MaintenancePhone.Companion.MEDIA
import io.github.tomerar.keepclear.MaintenancePhone.Companion.OLD
import io.github.tomerar.keepclear.MaintenancePhone.Companion.ROOT
import io.github.tomerar.keepclear.core.gallery.GalleryExclusions
import io.github.tomerar.keepclear.core.model.Category
import io.github.tomerar.keepclear.core.safety.ProtectedPaths
import io.github.tomerar.keepclear.engine.classify.SpaceGoal
import io.github.tomerar.keepclear.engine.classify.Total
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

/**
 * S9.4, in both flavors: choices in a similar-photos group (G4b) together with the incremental inventory (S4) and the
 * daily look (S7). The inventory decides what is read again; it must never keep a choice alive on old facts, nor drop
 * one because nothing was read.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], shadows = [AllFilesSwitch::class])
class MaintenanceS9GalleryTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var p: MaintenancePhone
    private val fakes = GalleryFakes()

    /** One thing at a time, like the main thread the app's controller runs on. */
    private val work = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))

    private fun act(block: () -> Unit) = runBlocking(work.coroutineContext.minusKey(Job)) { block() }

    private val memory = "$ROOT/DCIM/Camera/beach.jpg"
    private val saved = "$ROOT/Download/beach.jpg"
    private val again = "$ROOT/Download/beach (1).jpg"

    @Before
    fun setUp() {
        p = MaintenancePhone(tmp.newFolder("phone"))
        // Photos found by walking folders can't be chosen yet (S10b; docs/maintenance/GALLERY_INTEGRATION.md, steps 4–5).
        if (p.walks) p.allFiles(false)
        p.app.galleryFactory = { fakes.coordinator() }
        p.add(memory, 9_000_000, mime = "image/jpeg")
        p.add(saved, 3_000_000, mime = "image/jpeg")
        p.add(again, 3_000_000, OLD + 60_000, mime = "image/jpeg")
        listOf(memory, saved, again).forEach { fakes.family[it] = 0 }
    }

    @After
    fun tearDown() {
        work.cancel()
        p.close()
    }

    private fun gallery() = p.viewModel(GalleryViewModel::class.java)

    private fun GalleryViewModel.group() = state.value.groups.singleOrNull()

    private fun GalleryViewModel.chosen() = group()?.chosen.orEmpty()

    /** Compared, with [saved] chosen for the trash. */
    private fun chosen(): Pair<HomeViewModel, GalleryViewModel> {
        val home = p.home()
        home.refresh()
        p.awaitShown(home)
        val gallery = gallery()
        gallery.controller.start(home.state.value.summary, scanComplete = true)
        TestApp.settle(20)
        TestApp.awaitMain("compared") { gallery.state.value.phase == GalleryPhase.DONE }
        val group = gallery.group()!!
        assertEquals("only what isn't a memory", setOf(saved, again), group.choosable)
        gallery.controller.toggleChoice(group.id, saved)
        assertEquals(setOf(saved), gallery.chosen())
        return home to gallery
    }

    /** As MainActivity does after every scan. */
    private fun rescanned(home: HomeViewModel, gallery: GalleryViewModel) {
        p.scan(home)
        gallery.controller.sync(home.state.value.summary)
        TestApp.settle(200)
    }

    private fun GalleryViewModel.kept() = controller.disposal(group()!!.id)!!.groups.single().members
        .map { it.item.item.path }.filter { it !in chosen() }

    @Test
    fun `a refresh that found nothing new keeps the choice and its evidence`() {
        val (home, gallery) = chosen()
        rescanned(home, gallery)
        assertEquals(setOf(saved), gallery.chosen())
        assertEquals(listOf(memory, again).sorted(), gallery.kept().sorted())
        assertNotNull(GalleryReview.plan("p", gallery.controller.disposal(gallery.group()!!.id)!!))
        assertEquals("no photo was opened again", 3, fakes.decoded.get())
    }

    @Test
    fun `the daily look changes neither the comparison nor the choice`() {
        val (home, gallery) = chosen()
        p.app.maintenance.lookInBackground = true
        p.app.backgroundLook.onScreen = { false }
        val shown = gallery.state.value
        val summary = home.state.value.summary
        assertEquals(BackgroundLook.Outcome.DONE, runBlocking(Dispatchers.IO) { p.app.backgroundLook.run() })
        TestApp.settle(200)
        assertEquals(shown, gallery.state.value)
        assertTrue("the lists are the scan's own", summary === home.state.value.summary)
    }

    @Test
    fun `a chosen photo changed elsewhere is no longer chosen after the next refresh`() {
        val (home, gallery) = chosen()
        p.replace(saved, 3_000_000, OLD + 5_000)
        rescanned(home, gallery)
        assertEquals(emptySet<String>(), gallery.chosen())
        assertEquals(listOf(memory, again).sorted(), gallery.group()!!.members.map { it.item.item.path }.sorted())
    }

    @Test
    fun `a kept photo that is gone is no evidence after the next refresh`() {
        val (home, gallery) = chosen()
        p.remove(again)
        rescanned(home, gallery)
        assertEquals(setOf(saved), gallery.chosen())
        assertEquals("the memory alone stays", listOf(memory), gallery.kept())
        p.remove(memory)
        rescanned(home, gallery)
        assertNull("one photo is no group, and nothing of it is chosen", gallery.group())
    }

    @Test
    fun `choosing changes no total and no free-space goal`() {
        val (home, gallery) = chosen()
        val summary = home.state.value.summary!!
        assertEquals(Total(2, 6_000_000), summary.total(Category.REVIEW))
        assertEquals(Total(), SpaceGoal.options(summary, 0, 50_000_000, home.state.value.copyGroups).safe)
        assertEquals(setOf(saved), gallery.chosen())
    }

    @Test
    fun `T05 access taken back leaves no choice and nothing to hand over`() {
        val (home, gallery) = chosen()
        val id = gallery.group()!!.id
        p.deny(*MEDIA)
        home.refresh()
        TestApp.awaitMain("nothing is shown") { home.state.value.summary == null }
        gallery.controller.sync(home.state.value.summary)
        TestApp.awaitMain("no photo is named") { gallery.state.value.groups.isEmpty() }
        assertNull(gallery.controller.disposal(id))
    }

    @Test
    fun `an update that was overtaken never brings an older scan back`() {
        val (home, _) = chosen()
        val old = home.state.value.summary
        val first = CompletableDeferred<Unit>()
        val calls = AtomicInteger()
        val controller = GalleryController(
            coordinator = { fakes.coordinator() },
            liveScope = { fakes.scope },
            exclusions = {
                // The second question for the exclusions (the older update) is answered last.
                if (calls.incrementAndGet() == 2) first.await()
                val live: () -> GalleryExclusions = { GalleryExclusions(ProtectedPaths()) }
                live
            },
            scope = work,
        )
        act { controller.start(old, scanComplete = true) }
        TestApp.awaitMain("compared") { controller.state.value.phase == GalleryPhase.DONE }
        act { controller.sync(old) }
        TestApp.awaitMain("the older one waits") { calls.get() == 2 }
        act { controller.sync(null) }
        TestApp.awaitMain("the newer one is shown") { controller.state.value.groups.isEmpty() }
        first.complete(Unit)
        TestApp.settle(200)
        assertEquals(emptyList<GalleryGroupUi>(), controller.state.value.groups)
    }

    @Test
    fun `a comparison that began before a scan ended doesn't bring its photos back`() {
        val (home, _) = chosen()
        val old = home.state.value.summary
        val first = CompletableDeferred<Unit>()
        val calls = AtomicInteger()
        val controller = GalleryController(
            coordinator = { fakes.coordinator() },
            liveScope = { fakes.scope },
            exclusions = {
                if (calls.incrementAndGet() == 1) first.await()
                val live: () -> GalleryExclusions = { GalleryExclusions(ProtectedPaths()) }
                live
            },
            scope = work,
        )
        act { controller.start(old, scanComplete = true) }
        TestApp.awaitMain("the comparison waits") { calls.get() == 1 }
        act { controller.sync(null) }
        TestApp.awaitMain("the newer scan was asked") { calls.get() == 2 }
        TestApp.settle(200)
        first.complete(Unit)
        TestApp.awaitMain("compared") { controller.state.value.phase == GalleryPhase.DONE }
        assertEquals(emptyList<GalleryGroupUi>(), controller.state.value.groups)
    }
}
