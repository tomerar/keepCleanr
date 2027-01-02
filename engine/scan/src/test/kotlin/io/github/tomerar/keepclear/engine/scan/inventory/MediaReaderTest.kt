// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.engine.scan.inventory

import io.github.tomerar.keepclear.engine.scan.FakeMediaStore
import io.github.tomerar.keepclear.engine.scan.MediaUnavailableException
import io.github.tomerar.keepclear.engine.scan.inventory.FakeMediaCatalog.Call
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import kotlin.random.Random

/** ADR 0016, one volume: compared with [FakeMediaStore.truth], which knows nothing about readers or checkpoints. */
class MediaReaderTest {
    private val primary = "external_primary"
    private val all = AccessScope("all", AccessScope.Media.ALL)
    private val download = "/storage/emulated/0/Download"

    /** What a store keeps between refreshes, for one volume, applied the plain way. */
    private class Volume(val store: FakeMediaStore, val catalog: FakeMediaCatalog, page: Int = 128) {
        val reader = MediaReader(catalog, page)
        var known = emptyMap<String, InventoryRow>()
        var state: SourceState? = null

        /** What the last refresh handed on as different. */
        var delta = SourceDelta(emptyList(), emptyList())

        suspend fun refresh(scope: AccessScope, name: String = "external_primary"): MediaReading {
            val changes = Collected(known)
            val reading = reader.read(
                name,
                state,
                scope,
                known.values.map {
                    it.toMedia(name)
                }.sortedBy { it.id },
                changes,
            )
            delta = changes.delta
            if (reading is MediaReading.Read) {
                known = known - delta.removed.toSet() + delta.upserts.associateBy { it.key }
                // What is stored and what is shown must be the same rows.
                (known.values.map { it.toMedia(name) }.toSet() == reading.rows.toSet()) shouldBe true
                state = SourceState(SourceId.media(name), scope.tag, reading.mark.version, reading.mark.generation, 1)
            }
            return reading
        }
    }

    /** Puts the parts together again and checks that "new" is counted right. */
    private class Collected(private val known: Map<String, InventoryRow>) : MediaChanges {
        var delta = SourceDelta(emptyList(), emptyList())

        override suspend fun add(delta: SourceDelta, new: Int) {
            delta.isEmpty shouldBe false
            new shouldBe delta.upserts.count { it.key !in known }
            this.delta = SourceDelta(this.delta.upserts + delta.upserts, this.delta.removed + delta.removed)
        }

        override suspend fun startOver() {
            delta = SourceDelta(emptyList(), emptyList())
        }
    }

    private fun volume(page: Int = 128, fill: FakeMediaStore.() -> Unit = {}): Volume {
        val store = FakeMediaStore().apply(fill)
        return Volume(store, FakeMediaCatalog(store) { listOf(primary) }, page)
    }

    private fun FakeMediaStore.fill(ids: LongRange) = ids.forEach { put(it, "$download/$it.zip") }

    private fun MediaReading.read() = this.shouldBeInstanceOf<MediaReading.Read>()

    private fun shouldBeTruth(reading: MediaReading, store: FakeMediaStore) {
        val rows = reading.read().rows.toSet()
        val truth = store.truth().toSet()
        (rows - truth).take(3).shouldBeEmpty()
        (truth - rows).take(3).shouldBeEmpty()
    }

    @Test
    fun `T01 reading the same change twice keeps every row once`(): Unit = runBlocking {
        val v = volume { fill(1L..100) }
        v.refresh(all).read().full shouldBe FullReason.FIRST_TIME
        v.store.put(101, "$download/101.zip")
        val before = v.state
        v.refresh(all).read()
        v.delta.upserts.map { it.key } shouldBe listOf("101")
        v.state = before // the same checkpoint again, as after a crash before the next one was saved
        v.refresh(all).read()
        v.delta.isEmpty shouldBe true
        v.known.size shouldBe 101
        shouldBeTruth(v.refresh(all), v.store)
    }

    @Test
    fun `T02 arrivals, edits and a deletion cost their own rows plus the ids`(): Unit = runBlocking {
        val v = volume { fill(1L..10_000) }
        v.refresh(all)
        v.store.fill(10_001L..10_005)
        listOf(11L, 12L).forEach { id -> v.store.update(id) { it.copy(size = 77) } }
        v.store.delete(13)
        v.catalog.reset()
        val r = v.refresh(all).read()
        r.full shouldBe null
        v.delta.upserts.map { it.key }.toSet() shouldBe setOf("10001", "10002", "10003", "10004", "10005", "11", "12")
        v.delta.removed shouldBe listOf("13")
        r.rows.size shouldBe 10_004
        shouldBeTruth(r, v.store)
        v.catalog.rowsRead shouldBe 7
        v.catalog.membersRead shouldBe 10_004
    }

    @Test
    fun `T03 a rebuilt volume is read in full, and generations of volumes are never compared`(): Unit = runBlocking {
        val store = FakeMediaStore(primary, "1234-abcd")
        store.put(7, "$download/a.zip")
        store.volume().generation = 950
        store.update(7) { it.copy(size = 8) }
        store.put(7, "/storage/1234-ABCD/b.zip", volume = "1234-abcd")
        val catalog = FakeMediaCatalog(store) { listOf(primary, "1234-abcd") }
        val phone = Volume(store, catalog)
        val card = Volume(store, catalog)
        phone.refresh(all)
        card.refresh(all, "1234-abcd")
        store.update(7) { it.copy(size = 9) }
        store.update(7, "1234-abcd") { it.copy(size = 10) }
        phone.refresh(all).read().run {
            full shouldBe null
            rows.single().size shouldBe 9
        }
        card.refresh(all, "1234-abcd").read().run {
            full shouldBe null
            rows.single().size shouldBe 10
        }
        // The card's index was rebuilt: new version, generations from 1. Only the card starts over.
        store.rebuild("1234-abcd")
        card.refresh(all, "1234-abcd").read().full shouldBe FullReason.VERSION_CHANGED
        phone.refresh(all).read().full shouldBe null
        // Generations that went back without a new version are not trusted either.
        store.volume().generation = 5
        phone.refresh(all).read().full shouldBe FullReason.GENERATION_WENT_BACK
    }

    @Test
    fun `T05 no answer at any moment is a failure that drops nothing`(): Unit = runBlocking {
        for (failing in listOf(Call.MARK, Call.CHANGES, Call.MEMBERS)) {
            val v = volume { fill(1L..50) }
            v.refresh(all)
            v.store.put(51, "$download/51.zip")
            val before = v.known
            v.catalog.before = { if (it == failing) throw MediaUnavailableException("no cursor") }
            v.refresh(all).shouldBeInstanceOf<MediaReading.Failed>()
            v.known shouldBe before
            v.catalog.before = null
            shouldBeTruth(v.refresh(all), v.store)
        }
        val fresh = volume { fill(1L..50) }
        fresh.catalog.before = { if (it == Call.ROWS) throw SecurityException("/storage/emulated/0/secret.pdf") }
        // The reason names the kind of failure, never what the provider said (it can name a file).
        fresh.refresh(all) shouldBe MediaReading.Failed(primary, "SecurityException")
    }

    @Test
    fun `T05 selected photos are always read again, whatever the checkpoint says`(): Unit = runBlocking {
        val selected = AccessScope("selected", AccessScope.Media.SELECTED)
        val v = volume { fill(1L..5) }
        v.refresh(selected)
        v.store.delete(2) // the user took one photo out of the selection: no generation moves
        val r = v.refresh(selected).read()
        r.full shouldBe FullReason.SELECTED_ACCESS
        v.delta.removed shouldBe listOf("2")
        v.reader.sameMembers(primary, r.rows) shouldBe true
        v.store.delete(3)
        v.reader.sameMembers(primary, r.rows) shouldBe false
        // Also when it is the last one that left, or one that came behind it.
        v.reader.sameMembers(primary, r.rows.filter { it.id in listOf(1L, 4L) }) shouldBe false
        v.reader.sameMembers(primary, r.rows.filter { it.id != 3L }) shouldBe true
        v.store.delete(5)
        v.reader.sameMembers(primary, r.rows.filter { it.id != 3L }) shouldBe false
        v.catalog.before = { throw SecurityException() }
        v.reader.sameMembers(primary, r.rows) shouldBe false
    }

    @Test
    fun `T05 another access starts over`(): Unit = runBlocking {
        val v = volume { fill(1L..5) }
        v.refresh(all)
        v.refresh(AccessScope("files", AccessScope.Media.ALL)).read().full shouldBe FullReason.SCOPE_CHANGED
    }

    @Test
    fun `T06 favourite and trash flags of an unchanged file are changes`(): Unit = runBlocking {
        val v = volume { fill(1L..5) }
        v.refresh(all)
        v.store.update(2) { it.copy(isFavorite = true) }
        v.store.update(3) { it.copy(isTrashed = true) }
        val r = v.refresh(all).read()
        v.delta.upserts.map { it.key } shouldBe listOf("2", "3")
        r.rows.filter { it.isFavorite }.map { it.id } shouldBe listOf(2L)
        r.rows.filter { it.isTrashed }.map { it.id } shouldBe listOf(3L)
    }

    @Test
    fun `T07 513 rows of one generation cross page borders without a loss or a double`(): Unit = runBlocking {
        val v = volume(page = 128) { fill(1L..10) }
        v.refresh(all)
        val g = v.store.volume().generation + 1
        (1_000L..1_512).forEach { id ->
            v.store.put(id, "$download/$id.zip")
            v.store.volume().rows.compute(id) { _, row -> row!!.copy(generation = g) }
        }
        v.store.volume().generation = g
        var changed = false
        v.catalog.before = { call ->
            // While the third page is read, a row of the last page changes: now above the mark.
            if (call == Call.CHANGES && v.catalog.calls.count { it == Call.CHANGES } == 2 && !changed) {
                changed = true
                v.store.update(1_500) { it.copy(size = 9) }
            }
        }
        v.catalog.reset()
        val r = v.refresh(all).read()
        r.full shouldBe null
        r.rowsRead shouldBe 512
        r.rows.map { it.id }.toSet() shouldBe (1L..10).toSet() + (1_000L..1_512).toSet() - 1_500L
        v.catalog.before = null
        val next = v.refresh(all).read()
        v.delta.upserts.map { it.key to it.size } shouldBe listOf("1500" to 9L)
        shouldBeTruth(next, v.store)
    }

    @Test
    fun `a change list that doesn't add up with the ids is not believed`(): Unit = runBlocking {
        val v = volume { fill(1L..20) }
        v.refresh(all)
        // A provider that wrote a row without moving its generation past the checkpoint.
        v.store.put(21, "$download/21.zip")
        v.store.volume().rows.compute(21) { _, row -> row!!.copy(generation = 3) }
        val r = v.refresh(all).read()
        r.full shouldBe FullReason.INCONSISTENT
        shouldBeTruth(r, v.store)
    }

    @Test
    fun `a provider that ignores the bounds fails instead of being guessed at`(): Unit = runBlocking {
        val v = volume { fill(1L..300) }
        v.refresh(all)
        v.store.put(301, "$download/301.zip")
        v.catalog.ignoresBounds = true
        v.refresh(all).shouldBeInstanceOf<MediaReading.Failed>()
    }

    @Test
    fun `a volume rebuilt while it is read is read once more, then given up`(): Unit = runBlocking {
        val v = volume { fill(1L..30) }
        v.refresh(all)
        v.store.put(31, "$download/31.zip")
        var times = 1
        v.catalog.before = { if (it == Call.MEMBERS && times-- > 0) v.store.rebuild(primary) }
        val r = v.refresh(all).read()
        r.full shouldBe FullReason.VERSION_CHANGED
        shouldBeTruth(r, v.store)
        v.catalog.before = { if (it == Call.ROWS || it == Call.MEMBERS) v.store.rebuild(primary) }
        v.refresh(all).shouldBeInstanceOf<MediaReading.Failed>()
    }

    @Test
    fun `cancelling passes through as a cancellation`() {
        val v = volume { fill(1L..30) }
        v.catalog.before = { if (it == Call.ROWS) throw CancellationException("left") }
        assertThrows<CancellationException> { runBlocking { v.refresh(all) } }
    }

    @Test
    fun `any order of changes, races and lost checkpoints ends at what is really there`(): Unit = runBlocking {
        for (seed in 1..150) {
            val random = Random(seed)
            val v = volume(page = random.nextInt(1, 9))
            var nextId = 1L

            fun mutate() {
                val ids = v.store.volume().rows.keys.toList()
                when (random.nextInt(6)) {
                    0, 1 -> v.store.put(nextId, "$download/${nextId++}.zip", size = random.nextLong(9))

                    2 -> ids.randomOrNull(random)?.let { id -> v.store.update(id) { it.copy(size = it.size + 1) } }

                    3 -> ids.randomOrNull(random)?.let { id ->
                        v.store.update(id) { it.copy(isFavorite = !it.isFavorite) }
                    }

                    4 -> ids.randomOrNull(random)?.let { v.store.delete(it) }

                    5 -> if (random.nextInt(8) == 0) v.store.rebuild(primary)
                }
            }
            repeat(12) {
                repeat(random.nextInt(8)) { mutate() }
                // Sometimes the phone changes while it is read, and sometimes reading fails.
                v.catalog.before = { _ ->
                    if (random.nextInt(6) == 0) mutate()
                    if (random.nextInt(25) == 0) throw MediaUnavailableException("gone")
                }
                v.refresh(all)
                v.catalog.before = null
                if (random.nextInt(5) == 0) v.state = null
            }
            // Once the phone is still, one refresh is enough to show exactly what is there.
            shouldBeTruth(v.refresh(all), v.store)
        }
    }
}
