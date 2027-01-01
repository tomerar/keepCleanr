// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import android.Manifest
import io.github.tomerar.keepclear.MaintenancePhone.Companion.ROOT
import io.github.tomerar.keepclear.MaintenancePhone.Companion.lines
import io.github.tomerar.keepclear.core.database.ScanIndex
import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.core.storage.media.MediaAccess
import io.github.tomerar.keepclear.engine.scan.MediaUnavailableException
import io.github.tomerar.keepclear.engine.scan.ScanEvent
import io.github.tomerar.keepclear.engine.scan.ScanItem
import io.github.tomerar.keepclear.engine.scan.inventory.AccessScope
import io.github.tomerar.keepclear.engine.scan.inventory.FakeMediaCatalog.Call
import io.github.tomerar.keepclear.engine.scan.inventory.RefreshReport
import io.github.tomerar.keepclear.engine.scan.inventory.SourceId
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.random.Random

/** Maintenance S4 on Home's real ViewModel, in both flavors: whatever a refresh reuses, Home shows the whole truth. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], shadows = [AllFilesSwitch::class])
class MaintenanceS4Test {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var p: MaintenancePhone
    private val shots = "$ROOT/Pictures/Screenshots"
    private val download = "$ROOT/Download"

    @Before
    fun setUp() {
        p = MaintenancePhone(tmp.newFolder("phone"))
    }

    @After
    fun tearDown() = p.close()

    private fun HomeViewModel.shown() = state.value.summary?.lines().orEmpty()

    private fun HomeViewModel.names() = state.value.summary?.groups?.flatMap {
        it.items
    }?.map { it.item.path }.orEmpty()

    private fun HomeViewModel.complete() = (state.value.scan as? ScanState.Done)?.complete

    private fun fill() {
        (1..30).forEach { p.add("$shots/$it.png", mime = "image/png", favorite = it == 5) }
        (1..10).forEach { p.add("$download/$it.zip", size = 2_000L + it) }
        (1..10).forEach { p.add("$ROOT/DCIM/Camera/$it.jpg", mime = "image/jpeg") }
        (1..5).forEach { p.add("$ROOT/Android/media/cache-$it.tmp") }
    }

    private fun first(): HomeViewModel {
        fill()
        return p.home().also {
            it.refresh()
            p.awaitShown(it)
        }
    }

    @Test
    fun `T01 T02 T03 Home shows what an independent full scan shows after every kind of change`() {
        val vm = first()
        assertEquals(p.truth(), vm.shown())
        assertEquals(true, vm.complete())
        val random = Random(4)
        repeat(12) { round ->
            repeat(1 + random.nextInt(5)) { n ->
                val row = p.media.truth().random(random)
                when (random.nextInt(6)) {
                    0 -> p.add("$download/new-$round-$n.apk")
                    1 -> p.add("$shots/new-$round-$n.png", mime = "image/png")
                    2 -> p.remove(row.path)
                    3 -> p.media.update(row.id) { it.copy(isFavorite = !it.isFavorite) }
                    4 -> p.replace(row.path, row.size + 7, row.mtimeMillis + 60_000)
                    else -> if (random.nextInt(3) == 0) p.media.rebuild(MaintenancePhone.PRIMARY)
                }
            }
            p.scan(vm)
            assertEquals("round $round", p.truth(), vm.shown())
            assertEquals(true, vm.complete())
        }
    }

    @Test
    fun `SCAN-5 an unchanged phone is read by its ids only, and nothing is written or opened`() {
        // Archives are looked into by the second pass (M7), as in every scan; here only the reading is measured.
        val vm = first()
        val before = vm.shown()
        val revision = runBlocking { p.app.database.inventoryDao().revision() }
        p.media.resetCounters()
        p.catalog.reset()
        p.counted.reset()
        val roots = if (p.walks) listOf(KPath.Local(ROOT)) else emptyList()
        val report = runBlocking {
            homeRefresher(p.app, emptyList(), save = true).refresh(roots).toList()
                .filterIsInstance<ScanEvent.Refreshed>().single().report
        }
        assertEquals(RefreshReport.Outcome.PUBLISHED, report.outcome)
        assertEquals(0, report.rowsWritten)
        assertEquals(0, p.catalog.rowsRead)
        assertEquals(p.media.truth().size, p.catalog.membersRead)
        assertEquals("the one-query reader isn't used", 0, p.media.queries)
        assertEquals(0, p.counted.bodiesOpened)
        assertEquals(if (p.walks) 1 else 0, p.counted.foldersListed.coerceAtMost(1))
        runBlocking {
            // A new checkpoint, and not one changed row.
            assertEquals(revision!! + 1, p.app.database.inventoryDao().revision())
            assertEquals(0, p.app.database.inventoryDao().stagedRows())
        }
        p.scan(vm)
        assertEquals(before, vm.shown())
        assertEquals(0, p.catalog.rowsRead)
    }

    @Test
    fun `T05 access taken back while it is read shows nothing of what was read`() {
        fill()
        val vm = p.home()
        p.catalog.before = { call ->
            if (call == Call.ROWS) {
                p.deny(*MaintenancePhone.MEDIA)
                p.allFiles(false)
            }
        }
        vm.refresh()
        TestApp.awaitMain("the change is noticed") { vm.state.value.mediaAccess == MediaAccess.NONE }
        TestApp.settle(300)
        assertNull(vm.state.value.summary)
        assertEquals(emptyList<String>(), vm.names())
        assertEquals(ScanState.Idle, vm.state.value.scan)
        assertEquals(emptyList<Any>(), runBlocking { p.app.inventory.states() })
    }

    @Test
    fun `T05 access that never stops changing ends the restarts`() {
        fill()
        val vm = p.home()
        var reads = 0
        p.catalog.before = { call ->
            if (call == Call.MARK) {
                reads++
                val video = Manifest.permission.READ_MEDIA_VIDEO
                if (p.walks) {
                    p.allFiles(reads % 2 == 0)
                } else if (reads % 2 == 0) {
                    p.grant(video)
                } else {
                    p.deny(video)
                }
            }
        }
        vm.refresh()
        TestApp.settle(1_500)
        val settled = reads
        TestApp.settle(500)
        assertEquals("nothing goes on reading", settled, reads)
        assertTrue("$reads", reads in 1..12)
    }

    @Test
    fun `T05 U7 a photo taken out of the selection leaves the screen, with no permission changed`() {
        if (p.walks) p.allFiles(false)
        p.deny(*MaintenancePhone.MEDIA)
        p.grant(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        fill()
        val vm = p.home()
        vm.refresh()
        p.awaitShown(vm)
        assertEquals(MediaAccess.PARTIAL, vm.state.value.mediaAccess)
        assertTrue("$shots/7.png" in vm.names())
        // An ordinary return to KeepClear scans nothing again.
        p.catalog.reset()
        vm.refresh()
        TestApp.settle(200)
        assertFalse(Call.ROWS in p.catalog.calls)
        // The user takes one photo out in Android's settings and comes back.
        p.media.delete(p.media.truth().single { it.path == "$shots/7.png" }.id)
        vm.refresh()
        TestApp.awaitMain("read again") { vm.state.value.summary != null && "$shots/7.png" !in vm.names() }
        p.awaitShown(vm)
        assertEquals(p.media.truth().size, vm.names().size)
    }

    @Test
    fun `T05 U7 the same holds while MediaStore answers only the old way (PR 81 review)`() {
        if (p.walks) p.allFiles(false)
        p.deny(*MaintenancePhone.MEDIA)
        p.grant(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        fill()
        p.catalog.before = { throw MediaUnavailableException("no catalog") }
        val vm = p.home()
        vm.refresh()
        p.awaitShown(vm)
        assertTrue("$shots/7.png" in vm.names())
        p.media.delete(p.media.truth().single { it.path == "$shots/7.png" }.id)
        vm.refresh()
        TestApp.awaitMain("read again") { vm.state.value.summary != null && "$shots/7.png" !in vm.names() }
    }

    @Test
    fun `LOW-1 T09 a nearly full phone is scanned and nothing is saved`() {
        p.free(blocks = 50_000) // 200 MB
        val vm = first()
        assertEquals(p.truth(), vm.shown())
        assertEquals(true, vm.complete())
        assertEquals(emptyList<Any>(), runBlocking { p.app.inventory.states() })
    }

    @Test
    fun `T09 a disk that fills up while saving changes nothing that is shown`() {
        val vm = first()
        val states = runBlocking { p.app.inventory.states() }
        runBlocking {
            p.app.database.openHelper.writableDatabase.execSQL(
                "CREATE TRIGGER full BEFORE INSERT ON inventory_stage BEGIN SELECT RAISE(ABORT, 'disk full'); END",
            )
        }
        p.add("$download/late.apk")
        p.scan(vm)
        assertEquals(p.truth(), vm.shown())
        assertEquals("shown as incomplete (LOW-4)", false, vm.complete())
        assertEquals(states, runBlocking { p.app.inventory.states() })
    }

    @Test
    fun `T04 a MediaStore that answers only the old way still shows everything`() {
        p.catalog.before = { throw MediaUnavailableException("no catalog") }
        val vm = first()
        assertEquals(p.truth(), vm.shown())
        assertEquals(true, vm.complete())
        // No volume at all is no answer either.
        p.catalog.before = null
        p.add("$download/late.apk")
        p.scan(vm)
        assertEquals(p.truth(), vm.shown())
    }

    @Test
    fun `P2 favourites stay known through the update, then come from the inventory`(): Unit = runBlocking {
        val five = "$shots/5.png"
        val six = "$shots/6.png"
        // What the version before the update had saved.
        val old = ScanIndex(p.app.database)
        val run = old.startRun()
        old.write(run, listOf(five, six).map { ScanItem(KPath.Local(it), it, 1, 1, isFavorite = it == five) })
        old.finish(run, true, 2, 2, 1)
        assertEquals(mapOf(five to true, six to false), p.app.favourites(listOf(five, six)))
        val vm = first()
        assertEquals(mapOf(five to true, six to false), p.app.favourites(listOf(five, six)))
        assertEquals(emptyMap<String, Boolean>(), p.app.favourites(listOf("$ROOT/never-seen.jpg")))
        TestApp.awaitMain("the old index is emptied") { runBlocking { old.previous().isEmpty() } }
        p.media.update(p.media.truth().single { it.path == six }.id) { it.copy(isFavorite = true) }
        p.scan(vm)
        assertEquals(mapOf(five to true, six to true), p.app.favourites(listOf(five, six)))
    }

    @Test
    fun `each access has its own checkpoint name`() {
        assertEquals(AccessScope("all-files", AccessScope.Media.ALL), InventoryAccess.of(MediaAccess.NONE, true))
        assertEquals(AccessScope("media", AccessScope.Media.ALL), InventoryAccess.of(MediaAccess.FULL, false))
        assertEquals(
            AccessScope("selected", AccessScope.Media.SELECTED),
            InventoryAccess.of(MediaAccess.PARTIAL, false),
        )
        assertEquals(AccessScope("none", AccessScope.Media.NONE), InventoryAccess.of(MediaAccess.NONE, false))
    }

    @Test
    fun `foss keeps the walk and the media index apart, play has only the media index`() {
        first()
        val sources = runBlocking { p.app.inventory.states() }.map { it.source }.toSet()
        val media = SourceId.media(MaintenancePhone.PRIMARY)
        assertEquals(if (p.walks) setOf(media, SourceId.walk(ROOT)) else setOf(media), sources)
    }
}
