// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.engine.scan

import io.github.tomerar.keepclear.core.storage.FakeStorageGateway
import io.github.tomerar.keepclear.core.storage.FakeStorageGateway.Op
import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.core.storage.StorageException
import io.github.tomerar.keepclear.testing.fixtures.OwnerDevice
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/**
 * Maintenance plan S1: what a refresh does today, measured against [FakeMediaStore.truth] and explicit operations,
 * never against KeepClear's own diff. Cases named T.. are from docs/maintenance/05-verification.md.
 */
class RefreshBaselineTest {
    private val download = "/storage/emulated/0/Download"

    private suspend fun Scanner.run(vararg roots: String) = scan(roots.map { KPath.Local(it) }).toList()

    private fun List<ScanEvent>.items() = filterIsInstance<ScanEvent.Batch>().flatMap { it.items }

    private fun List<ScanEvent>.done() = last() as ScanEvent.Done

    /** Compares a media-only scan with the store, item by item; shows only what differs (10,000 rows stay fast). */
    private fun shouldShowExactly(events: List<ScanEvent>, store: FakeMediaStore) {
        val observed = events.items().map {
            val ref = it.ref as KPath.Media
            listOf(ref.volume, ref.id, it.path, it.size, it.isFavorite, it.isTrashed)
        }.toSet()
        val expected = store.truth()
            .map { listOf(it.volume, it.id, it.path, it.size, it.isFavorite, it.isTrashed) }.toSet()
        (observed - expected).take(5).shouldBeEmpty()
        (expected - observed).take(5).shouldBeEmpty()
    }

    // ------------------------------------------------------------------------------------------ T02, T03

    @Test
    fun `T02 a full refresh shows exactly what is there after arrivals, edits and a deletion`(): Unit = runBlocking {
        val store = FakeMediaStore()
        (1L..10_000).forEach { store.put(it, "$download/$it.zip") }
        val first = Scanner(FakeStorageGateway(), store).run()
        shouldShowExactly(first, store)
        (10_001L..10_005).forEach { store.put(it, "$download/$it.zip") }
        listOf(11L, 12L).forEach { id -> store.update(id) { it.copy(size = 77) } }
        store.delete(13)
        store.resetCounters()
        val second = Scanner(FakeStorageGateway(), store).run()
        shouldShowExactly(second, store)
        second.items().size shouldBe 10_004
        // The cost the incremental engine is measured against: every row is read again for seven changes.
        store.rowsRead shouldBe 10_004
        val diff = ScanDiff.compute(first.items().associateBy { it.path }, second.items())
        diff.added shouldHaveSize 5
        diff.changed.map { it.path } shouldBe listOf("$download/11.zip", "$download/12.zip")
        diff.removed shouldBe listOf("$download/13.zip")
    }

    @Test
    fun `T02 a change list alone never shows a deletion`(): Unit = runBlocking {
        val store = FakeMediaStore()
        (1L..20).forEach { store.put(it, "$download/$it.zip") }
        val seen = store.volume().generation
        store.delete(13)
        store.put(21, "$download/21.zip")
        // MediaStore has no tombstones: after the change list, row 13 is unconfirmed, not known to be there or gone.
        store.query(seen).map { it.id } shouldBe listOf(21L)
    }

    @Test
    fun `T03 one generation for all volumes misses changes, so it can't be a checkpoint`(): Unit = runBlocking {
        val store = FakeMediaStore("external_primary", "1234-abcd")
        store.put(7, "$download/a.zip")
        store.volume().generation = 950
        store.update(7) { it.copy(size = 8) }
        store.put(7, "/storage/1234-ABCD/b.zip", volume = "1234-abcd")
        store.volume("1234-abcd").generation = 3
        val merged = Scanner(FakeStorageGateway(), store).run().done().maxGeneration
        merged shouldBe 951
        store.update(7, "1234-abcd") { it.copy(size = 9) }
        // Generation 4 of the card is below 951 of the phone: today's single watermark never sees the change. The
        // app therefore always reads everything; the incremental engine keeps one checkpoint per volume (ADR 0016).
        store.query(merged).shouldBeEmpty()
    }

    // ---------------------------------------------------------------------------------------- T05: no answer

    @Test
    fun `T05 a MediaStore that can't answer makes the scan incomplete, never an empty library`(): Unit = runBlocking {
        val store = FakeMediaStore().apply { failure = { MediaUnavailableException("no cursor") } }
        val events = Scanner(FakeStorageGateway(), store).run()
        events.filterIsInstance<ScanEvent.MediaUnavailable>() shouldHaveSize 1
        events.done().complete shouldBe false
        events.done().maxGeneration shouldBe null
    }

    @Test
    fun `T05 the walk goes on without MediaStore and says that favourites are unknown`(): Unit = runBlocking {
        val f = OwnerDevice.build()
        val store = FakeMediaStore().apply { failure = { SecurityException("taken back") } }
        val events = Scanner(f.gateway, store).run(OwnerDevice.ROOT)
        events.items().map { it.path }.sorted() shouldBe f.gateway.files(OwnerDevice.ROOT)
        events.items().none { it.flagsKnown } shouldBe true
        events.done().complete shouldBe false
        // With an answer, an item without a row is known not to be a favourite.
        Scanner(f.gateway, FakeMediaStore()).run(OwnerDevice.ROOT).items().all { it.flagsKnown } shouldBe true
    }

    @Test
    fun `T05 cancelling while MediaStore is read stays a cancellation`() {
        val store = FakeMediaStore().apply { failure = { CancellationException("left") } }
        assertThrows<CancellationException> { runBlocking { Scanner(FakeStorageGateway(), store).run() } }
    }

    @Test
    fun `T05 a folder that fails to list is unknown, a folder deleted meanwhile is gone`(): Unit = runBlocking {
        fun scan(error: (KPath) -> StorageException): ScanEvent.Done = runBlocking {
            val f = OwnerDevice.build()
            f.gateway.fail(Op.LIST, matches = { it.toString().endsWith("/MIUI/ShareMe") }, error = error)
            Scanner(f.gateway).run(OwnerDevice.ROOT).done()
        }
        scan { StorageException.Io(it) }.complete shouldBe false
        scan { StorageException.NotFound(it) }.complete shouldBe true
    }

    @Test
    fun `T05 a root that isn't there is never a complete, empty result`(): Unit = runBlocking {
        val events = Scanner(FakeStorageGateway()).run("/storage/9999-0000")
        events.items().shouldBeEmpty()
        events.done().complete shouldBe false
    }

    // --------------------------------------------------------------------------------- T06, T12 and counters

    @Test
    fun `T06 a replaced file and a changed flag are both visible in the next scan`(): Unit = runBlocking {
        val g = FakeStorageGateway()
        val path = "$download/a.zip"
        g.addFile(path, size = 10, mtime = 5)
        val store = FakeMediaStore().apply { put(1, path, size = 10, mtime = 5) }
        val before = Scanner(g, store).run("/storage/emulated/0").items().single()
        // Same path, size and time, another file: only the identity tells them apart.
        g.delete(KPath.Local(path))
        g.addFile(path, size = 10, mtime = 5)
        store.update(1) { it.copy(isFavorite = true) }
        val after = Scanner(g, store).run("/storage/emulated/0").items().single()
        (after.size to after.mtimeMillis) shouldBe (before.size to before.mtimeMillis)
        (after.identity == before.identity) shouldBe false
        ScanDiff.compute(mapOf(path to before), listOf(after)).changed.map { it.path } shouldBe listOf(path)
        after.isFavorite shouldBe true
    }

    @Test
    fun `T12 scanning opens no file, however often it runs`(): Unit = runBlocking {
        val f = OwnerDevice.build()
        val counted = CountingGateway(f.gateway)
        repeat(2) { Scanner(counted, FakeMediaStore()).run(OwnerDevice.ROOT) }
        counted.bodiesOpened shouldBe 0
        counted.bytesRead shouldBe 0
        // The walk itself is the cost: every folder and entry is enumerated on every refresh.
        counted.entriesEnumerated shouldBeGreaterThan 2 * f.gateway.files(OwnerDevice.ROOT).size
    }

    @Test
    fun `T12 the counters see bodies and bytes when something does open a file`(): Unit = runBlocking {
        val g = FakeStorageGateway().apply { addFile("$download/a.bin", ByteArray(300)) }
        val counted = CountingGateway(g)
        counted.openRead(KPath.Local("$download/a.bin")).use { it.readBytes() }
        counted.bodiesOpened shouldBe 1
        counted.bytesRead shouldBe 300
        counted.reset()
        counted.bytesRead shouldBe 0
    }

    // ------------------------------------------------------------------------------------------------- T11

    @Test
    fun `T11 names that only look alike stay different files`(): Unit = runBlocking {
        val g = FakeStorageGateway()
        val names = listOf(
            "caf\u00e9.pdf",
            "cafe\u0301.pdf", // the same word in decomposed form
            "קבלה.pdf",
            "קבלה\u200f.pdf", // with a right-to-left mark
            "📄.pdf",
            "invoice\u202efdp.apk", // shown as "invoicekpa.pdf"
        )
        names.forEachIndexed { i, n -> g.addFile("$download/$n", size = 10L + i) }
        val items = Scanner(g).run("/storage/emulated/0").items()
        items.map { it.path }.toSet() shouldBe names.map { "$download/$it" }.toSet()
        items.map { it.identity }.toSet() shouldHaveSize names.size
    }

    @Test
    fun `T11 a file under hundreds of nested folders is found once`(): Unit = runBlocking {
        val g = FakeStorageGateway()
        val deep = download + "/a".repeat(800) + "/last.pdf"
        g.addFile(deep, size = 7)
        g.addFile("$download/first.pdf", size = 8)
        Scanner(g).run("/storage/emulated/0").items().map { it.path }.sorted() shouldBe
            listOf(deep, "$download/first.pdf").sorted()
    }
}
