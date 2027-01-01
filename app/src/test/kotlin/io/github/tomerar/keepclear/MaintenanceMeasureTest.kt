// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.tomerar.keepclear.core.database.KeepClearDatabase
import io.github.tomerar.keepclear.core.database.RoomInventoryStore
import io.github.tomerar.keepclear.core.database.ScanIndex
import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.core.storage.file.FileGateway
import io.github.tomerar.keepclear.engine.scan.FakeMediaStore
import io.github.tomerar.keepclear.engine.scan.ScanEvent
import io.github.tomerar.keepclear.engine.scan.ScanItem
import io.github.tomerar.keepclear.engine.scan.Scanner
import io.github.tomerar.keepclear.engine.scan.inventory.AccessScope
import io.github.tomerar.keepclear.engine.scan.inventory.FakeMediaCatalog
import io.github.tomerar.keepclear.engine.scan.inventory.InventoryRefresher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * T14, by hand only (`KEEPCLEAR_MEASURE=100000`): the scan of before maintenance S4 against the refresh that replaced
 * it, with real (empty) files and a real database file. The times are this computer's, never a claim about a phone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MaintenanceMeasureTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val count = System.getenv("KEEPCLEAR_MEASURE")?.toIntOrNull() ?: 0

    private fun live(): Long {
        repeat(2) { System.gc() }
        return Runtime.getRuntime().run { totalMemory() - freeMemory() } / 1_000_000
    }

    /** Memory really in use at every twentieth batch and at the end, with the items kept as Home keeps them. */
    private fun memory(what: String, events: Flow<ScanEvent>) = runBlocking {
        val before = live()
        val items = ArrayList<ScanItem>()
        var most = 0L
        var batches = 0
        events.collect { event ->
            if (event is ScanEvent.Batch) items += event.items
            val look = event is ScanEvent.Done || (event is ScanEvent.Batch && batches++ % 20 == 0)
            if (look) most = maxOf(most, live())
        }
        println("MEASURE $what: at most ${most - before} MB in use, ${items.size} items")
    }

    private fun <T> timed(what: String, block: suspend () -> T): T {
        val start = System.nanoTime()
        val result = runBlocking { block() }
        val millis = (System.nanoTime() - start) / 1_000_000
        println("MEASURE $what: $millis ms")
        return result
    }

    @Test
    fun `a hundred thousand files, before and after`() {
        assumeTrue(count > 0)
        val root = tmp.newFolder("phone").absolutePath
        val media = FakeMediaStore("external_primary")
        repeat(count) { i ->
            // One folder holds half of everything (100k-entry directories are a target of their own).
            val path = if (i % 2 == 0) "$root/big/$i.jpg" else "$root/many/${i / 400}/$i.jpg"
            File(path).run {
                parentFile!!.mkdirs()
                createNewFile()
            }
            media.put(i + 1L, path, 0, File(path).lastModified() / 1000 * 1000, mime = "image/jpeg")
        }
        val db = Room.databaseBuilder(
            ApplicationProvider.getApplicationContext(),
            KeepClearDatabase::class.java,
            "m.db",
        )
            .allowMainThreadQueries().build()
        val roots = listOf(KPath.Local(root))
        val index = ScanIndex(db)

        suspend fun old(): Int {
            val run = index.startRun()
            var files = 0
            Scanner(FileGateway(), media).scan(roots).collect { event ->
                if (event is ScanEvent.Batch) {
                    index.write(run, event.items)
                    files += event.items.size
                }
                if (event is ScanEvent.Done) {
                    index.finish(
                        run,
                        event.complete,
                        event.files,
                        event.bytes,
                        event.maxGeneration,
                    )
                }
            }
            return files
        }
        val catalog = FakeMediaCatalog(media) { listOf("external_primary") }
        val refresher = InventoryRefresher(
            RoomInventoryStore(db),
            catalog,
            media,
            { Scanner(FileGateway(), it) },
            { AccessScope("all-files", AccessScope.Media.ALL) },
        )

        suspend fun new() = refresher.refresh(roots).toList()

        suspend fun walkOnly() = Scanner(FileGateway(), media).scan(roots).toList().size

        timed("reading only, warm-up") { walkOnly() }
        timed("reading only, nothing saved") { walkOnly() }
        timed("before S4, first scan") { old() }
        timed("before S4, unchanged scan") { old() }
        runBlocking { index.retire() }
        timed("S4, first refresh") { new() }
        catalog.reset()
        val events = timed("S4, unchanged refresh") { new() }
        println("MEASURE rows read ${catalog.rowsRead}, ids read ${catalog.membersRead}")
        assertEquals(count, events.filterIsInstance<ScanEvent.Batch>().sumOf { it.items.size })
        assertEquals(0, events.filterIsInstance<ScanEvent.Refreshed>().single().report.rowsWritten)
        (1L..100).forEach { id -> media.update(id) { it.copy(isFavorite = true) } }
        timed("S4, 100 files changed") { new() }
        memory("memory, full scan", Scanner(FileGateway(), media).scan(roots))
        memory("memory, unchanged refresh", refresher.refresh(roots))
        println(
            "MEASURE database ${File(db.openHelper.writableDatabase.path!!).length() / 1_000_000} MB for $count files",
        )
        db.close()
    }
}
