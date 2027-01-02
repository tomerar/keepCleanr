// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.engine.scan.inventory

import io.github.tomerar.keepclear.core.storage.FakeStorageGateway
import io.github.tomerar.keepclear.core.storage.FakeStorageGateway.Op
import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.core.storage.StorageException
import io.github.tomerar.keepclear.core.storage.StorageGateway
import io.github.tomerar.keepclear.engine.scan.CountingGateway
import io.github.tomerar.keepclear.engine.scan.FakeMediaStore
import io.github.tomerar.keepclear.engine.scan.MediaUnavailableException
import io.github.tomerar.keepclear.engine.scan.ScanEvent
import io.github.tomerar.keepclear.engine.scan.ScanItem
import io.github.tomerar.keepclear.engine.scan.Scanner
import io.github.tomerar.keepclear.engine.scan.inventory.MemoryInventoryStore.Call
import io.github.tomerar.keepclear.engine.scan.inventory.RefreshReport.Outcome
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import kotlin.random.Random

/**
 * ADR 0016, the whole refresh. The oracle is an ordinary, independent full [Scanner] run on the same phone at the
 * same moment: whatever was reused, the user must see exactly those items.
 */
class InventoryRefresherTest {
    private val root = "/storage/emulated/0"
    private val download = "$root/Download"
    private val primary = "external_primary"

    private inner class Phone(val walks: Boolean = true) {
        val files = FakeStorageGateway()
        val gateway = CountingGateway(files)
        val media = FakeMediaStore(primary)
        val catalog = FakeMediaCatalog(media) { listOf(primary) }
        val store = MemoryInventoryStore()
        var scope = AccessScope("all", AccessScope.Media.ALL)
        var now = 1_000L
        var roots = if (walks) listOf(root) else emptyList()
        private var nextId = 1L

        init {
            files.mkdirs(root)
        }

        fun add(path: String, size: Long = 10, mtime: Long = 5_000, indexed: Boolean = true): Long {
            if (walks) files.addFile(path, size, mtime)
            if (indexed) media.put(nextId, path, size, mtime)
            return nextId++
        }

        fun remove(path: String) {
            if (walks) runBlocking { files.delete(KPath.Local(path)) }
            media.truth().filter { it.path == path }.forEach { media.delete(it.id) }
        }

        fun refresher(store: InventoryStore? = this.store) = InventoryRefresher(
            store,
            catalog,
            media,
            { Scanner(gateway, it, batchSize = 7) },
            { scope },
            { now },
            MediaReader(catalog, 5),
        )

        suspend fun refresh(store: InventoryStore? = this.store) =
            refresher(store).refresh(roots.map { KPath.Local(it) }).toList()

        /** What a plain full scan shows right now. */
        suspend fun truth() = Scanner(files, media).scan(roots.map { KPath.Local(it) }).toList().items()
    }

    private fun List<ScanEvent>.items() =
        filterIsInstance<ScanEvent.Batch>().flatMap { it.items }.associateBy { it.path }

    private fun List<ScanEvent>.report() = filterIsInstance<ScanEvent.Refreshed>().single().report

    private fun List<ScanEvent>.done() = last() as ScanEvent.Done

    private fun shouldShow(events: List<ScanEvent>, truth: Map<String, ScanItem>) {
        events.items().filter { truth[it.key] != it.value }.entries.take(3).shouldBeEmpty()
        (truth.keys - events.items().keys).take(3).shouldBeEmpty()
    }

    private fun MemoryInventoryStore.entry(path: String) = published().third[path]

    // ------------------------------------------------------------------------------------ the same result

    @Test
    fun `both kinds of access show what a full scan shows, and an unchanged refresh writes nothing`(): Unit =
        runBlocking {
            for (walks in listOf(true, false)) {
                val p = Phone(walks)
                (1..40).forEach { p.add("$root/DCIM/Camera/$it.jpg") }
                (1..20).forEach { p.add("$download/$it.zip") }
                if (walks) (1..9).forEach { p.add("$root/Music/.nomedia-$it", indexed = false) }
                val first = p.refresh()
                shouldShow(first, p.truth())
                first.report().run {
                    outcome shouldBe Outcome.PUBLISHED
                    startedBaseline shouldBe true
                    volumes.single().full shouldBe FullReason.FIRST_TIME
                }
                p.store.written = 0
                p.catalog.reset()
                p.gateway.reset()
                val second = p.refresh()
                shouldShow(second, p.truth())
                second.done().complete shouldBe true
                // T12: nothing changed, so no row is read or written again, and no file is ever opened.
                p.store.written shouldBe 0
                p.catalog.rowsRead shouldBe 0
                p.gateway.bodiesOpened shouldBe 0
                second.report().rowsWritten shouldBe 0
            }
        }

    @Test
    fun `any sequence of changes, failures and lost races shows what a full scan shows`(): Unit = runBlocking {
        for (seed in 1..120) {
            val random = Random(seed)
            val p = Phone(walks = seed % 2 == 0)
            var n = 0

            fun mutate() {
                val paths = p.media.truth().map { it.path }
                when (random.nextInt(5)) {
                    0, 1 -> p.add(listOf(download, "$root/DCIM", "$root/a/b").random(random) + "/${n++}.bin")

                    2 -> paths.randomOrNull(random)?.let { p.remove(it) }

                    3 -> paths.randomOrNull(random)?.let { path ->
                        // Replaced by another file of another size.
                        p.remove(path)
                        p.add(path, size = random.nextLong(1, 99), mtime = 5_000L + 1_000 * n++)
                    }

                    4 -> p.media.truth().randomOrNull(random)?.let { row ->
                        p.media.update(row.id) { it.copy(isFavorite = !it.isFavorite) }
                    }
                }
            }
            repeat(10) {
                repeat(random.nextInt(5)) { mutate() }
                when (random.nextInt(5)) {
                    0 -> p.store.before = { if (random.nextInt(4) == 0) throw java.io.IOException("disk full") }
                    1 -> p.catalog.before = { if (random.nextInt(4) == 0) throw MediaUnavailableException("gone") }
                    2 -> if (random.nextBoolean()) p.media.rebuild(primary)
                }
                // The phone stands still during a refresh, so whatever failed, the full truth must be shown.
                val truth = p.truth()
                shouldShow(p.refresh(), truth)
                p.store.before = null
                p.catalog.before = null
            }
            p.refresh().report().outcome shouldBe Outcome.PUBLISHED
            // And what is stored is exactly what is there, per source.
            val (rows, states, ledger) = p.store.published()
            rows[SourceId.media(primary)].orEmpty().values.map { it.toMedia(primary) }.toSet() shouldBe
                p.media.truth().toSet()
            if (p.walks) rows[SourceId.walk(root)].orEmpty().keys shouldBe p.files.files().toSet()
            states.all { it.available } shouldBe true
            ledger.keys shouldBe p.truth().keys.filter { it.startsWith("$download/") }.toSet()
            p.store.openRuns shouldBe 0
        }
    }

    // ------------------------------------------------------------------------------------ T04, T08: all or nothing

    @Test
    fun `S9 a file met twice doesn't hide that another one is gone`(): Unit = runBlocking {
        // A root inside another one: the walk comes by its files twice, and they belong to the inner root.
        val camera = "$root/DCIM"
        val p = Phone().apply { roots = listOf(root, camera) }
        (1..2).forEach { p.add("$camera/$it.jpg") }
        p.add("$download/a.zip")
        p.refresh()
        p.store.published().first[SourceId.walk(camera)]!!.size shouldBe 2
        p.remove("$camera/1.jpg")
        p.refresh().report().removed shouldBe 2 // the row of the folder and the row of MediaStore
        p.store.published().first[SourceId.walk(camera)]!!.keys shouldBe setOf("$camera/2.jpg")
        shouldShow(p.refresh(), p.truth())
    }

    @Test
    fun `S9 the published files are gone through only when one is missing`(): Unit = runBlocking {
        val p = Phone()
        (1..9).forEach { p.add("$root/DCIM/$it.jpg") }
        p.refresh()
        var listed = 0
        p.store.before = { if (it == MemoryInventoryStore.Call.KEYS) listed++ }
        p.refresh()
        p.add("$root/DCIM/10.jpg")
        p.refresh()
        listed shouldBe 0
        // As many files as before, and still not the same ones.
        p.remove("$root/DCIM/3.jpg")
        p.add("$root/DCIM/11.jpg")
        p.refresh()
        (listed > 0) shouldBe true
        p.store.published().first[SourceId.walk(root)]!!.keys shouldBe p.truth().keys
    }

    @Test
    fun `T04 stopped at any moment, rows, checkpoint and ledger stay the old ones together`(): Unit = runBlocking {
        fun phone() = Phone().apply {
            (1..12).forEach { add("$download/$it.zip") }
            runBlocking { refresh() }
            add("$download/new.zip")
            remove("$download/3.zip")
            media.update(5) { it.copy(isFavorite = true) }
        }
        var steps = 0
        phone().run {
            store.before = { steps++ }
            refresh()
        }
        for (kill in listOf(CancellationException("left"), java.io.IOException("disk full"))) {
            for (at in 1..steps) {
                val p = phone()
                val before = p.store.published()
                val revision = p.store.revision
                var n = 0
                p.store.before = { if (++n == at) throw kill }
                val events = runCatching { p.refresh() }
                p.store.before = null
                events.exceptionOrNull()?.let { (it is CancellationException) shouldBe true }
                if (p.store.revision == revision) {
                    p.store.published() shouldBe before
                } else {
                    at shouldBe steps // only after everything was already published
                }
                if (kill !is CancellationException) {
                    shouldShow(events.getOrThrow(), p.truth())
                    events.getOrThrow().done().complete shouldBe (p.store.revision != revision)
                }
                // The next refresh starts from a whole state and ends at the truth.
                p.refresh().report().outcome shouldBe Outcome.PUBLISHED
                p.store.published().first.getValue(SourceId.walk(root)).keys shouldBe p.files.files().toSet()
                p.store.openRuns shouldBe 0
            }
        }
    }

    @Test
    fun `T04 leaving in the middle of a walk publishes nothing`(): Unit = runBlocking {
        val p = Phone()
        (1..50).forEach { p.add("$download/$it.zip") }
        p.refresher().refresh(listOf(KPath.Local(root))).take(3).toList()
        p.store.revision shouldBe 0
        p.store.openRuns shouldBe 0
        p.store.published().first.values.shouldBeEmpty()
    }

    @Test
    fun `T08 of two refreshes only the first to publish wins, and both show the truth`(): Unit = runBlocking {
        val p = Phone()
        (1..10).forEach { p.add("$download/$it.zip") }
        p.refresh()
        p.add("$download/11.zip")
        var inner: List<ScanEvent>? = null
        p.store.before = { call ->
            // The slow refresh is about to publish; another one starts and finishes first.
            if (call == Call.PUBLISH && inner == null) {
                inner = emptyList()
                p.add("$download/12.zip")
                inner = runBlocking { p.refresh() }
            }
        }
        val slow = p.refresh()
        inner!!.report().outcome shouldBe Outcome.PUBLISHED
        slow.report().outcome shouldBe Outcome.SUPERSEDED
        slow.done().complete shouldBe true
        p.store.published().first.getValue(SourceId.walk(root)).keys shouldBe p.files.files().toSet()
    }

    @Test
    fun `T08 a refresh whose staging was dropped by a newer one can't publish half of it`(): Unit = runBlocking {
        val p = Phone()
        (1..10).forEach { p.add("$download/$it.zip") }
        var other = false
        p.store.before = { call ->
            // The newer one starts (dropping what is staged) and is then left without publishing.
            if (call == Call.PUBLISH && !other) {
                other = true
                runBlocking { p.store.discard(p.store.begin()) }
            }
        }
        p.refresh().report().outcome shouldBe Outcome.SUPERSEDED
        p.store.revision shouldBe 0
        p.refresh().report().outcome shouldBe Outcome.PUBLISHED
    }

    // ------------------------------------------------------------------------------------ T05: access and coverage

    @Test
    fun `T05 what couldn't be read is hidden and kept, and everything else is reconciled`(): Unit = runBlocking {
        val p = Phone()
        p.add("$download/a.zip")
        p.add("$download/b.zip")
        p.add("$root/Private/secret.pdf", indexed = false)
        p.refresh()
        p.remove("$download/b.zip")
        p.files.fail(Op.LIST, matches = { it.toString() == "$root/Private" }) { StorageException.Io(it) }
        val events = p.refresh()
        events.done().complete shouldBe false
        val (rows, states, _) = p.store.published()
        val walk = SourceId.walk(root)
        rows.getValue(walk).keys shouldBe setOf("$download/a.zip", "$root/Private/secret.pdf")
        states.single { it.source == walk }.run {
            holes shouldBe listOf("$root/Private")
            shows("$root/Private/secret.pdf") shouldBe false
            shows("$download/a.zip") shouldBe true
        }
        p.refresh().done().complete shouldBe true
        p.store.published().second.single { it.source == walk }.holes.shouldBeEmpty()
    }

    @Test
    fun `T05 a lost drive and a walk that gave up drop nothing`(): Unit = runBlocking {
        val p = Phone()
        (1..5).forEach { p.add("$root/Folder$it/a.zip", indexed = false) }
        p.refresh()
        val before = p.store.published().first
        p.files.disconnect(root)
        p.refresh()
        p.store.published().first shouldBe before
        p.store.published().second.single { it.source == SourceId.walk(root) }.available shouldBe false
        p.files.reconnect(root)
        // All access taken back in the middle: one folder fails, then the root as well.
        p.files.fail(Op.LIST, times = 9, matches = { it.toString() != root }) { StorageException.PermissionDenied(it) }
        var listed = 0
        p.files.beforeOp = { op, path ->
            if (op == Op.LIST && path.toString() == root && ++listed == 2) throw StorageException.PermissionDenied(path)
        }
        p.refresh()
        p.files.beforeOp = null
        p.files.clearFaults()
        p.store.published().first shouldBe before
        p.now = 9_000
        p.refresh()
        p.store.published().second.single { it.source == SourceId.walk(root) }.run {
            available shouldBe true
            unavailableSince shouldBe null
        }
    }

    @Test
    fun `T05 access that changes meanwhile stores nothing and says so`(): Unit = runBlocking {
        val p = Phone(walks = false)
        (1..8).forEach { p.add("$download/$it.jpg") }
        p.refresh()
        p.add("$download/9.jpg")
        val revision = p.store.revision
        val none = AccessScope("none", AccessScope.Media.NONE)
        p.catalog.before = { if (it == FakeMediaCatalog.Call.MEMBERS) p.scope = none }
        val events = p.refresh()
        events.report().outcome shouldBe Outcome.ACCESS_CHANGED
        events.done().complete shouldBe false
        p.store.revision shouldBe revision
    }

    @Test
    fun `T05 a selection that changes meanwhile stores nothing, though the permission is the same`(): Unit =
        runBlocking {
            val p = Phone(walks = false)
            p.scope = AccessScope("selected", AccessScope.Media.SELECTED)
            (1..8).forEach { p.add("$download/$it.jpg") }
            p.catalog.before = { call ->
                val fourth = p.media.truth().firstOrNull { it.id == 4L }
                if (call == FakeMediaCatalog.Call.MEMBERS && fourth != null) p.media.delete(4)
            }
            p.refresh().report().outcome shouldBe Outcome.ACCESS_CHANGED
            p.store.revision shouldBe 0
        }

    @Test
    fun `T05 a MediaStore nobody can read keeps its rows, and the walk is still reconciled`(): Unit = runBlocking {
        val p = Phone()
        p.add("$download/a.zip")
        p.add("$download/b.zip")
        p.refresh()
        p.remove("$download/b.zip")
        p.catalog.before = { throw MediaUnavailableException("gone") }
        p.media.failure = { MediaUnavailableException("gone") }
        val events = p.refresh()
        events.report().fallback shouldBe "MediaUnavailableException"
        events.done().complete shouldBe false
        val (rows, states, ledger) = p.store.published()
        rows.getValue(SourceId.media(primary)).size shouldBe 2
        states.single { it.source == SourceId.media(primary) }.available shouldBe false
        rows.getValue(SourceId.walk(root)).keys shouldBe setOf("$download/a.zip")
        ledger.keys shouldBe setOf("$download/a.zip")
    }

    @Test
    fun `T05 no volume at all is no answer, not an empty phone`(): Unit = runBlocking {
        val store = MemoryInventoryStore()
        val media = FakeMediaStore(primary)
        var volumes = listOf(primary)

        suspend fun refresh() = InventoryRefresher(
            store,
            FakeMediaCatalog(media) { volumes },
            media,
            { Scanner(FakeStorageGateway(), it) },
            { AccessScope("all", AccessScope.Media.ALL) },
        ).refresh(emptyList()).toList()
        media.put(1, "$download/a.jpg")
        refresh()
        volumes = emptyList()
        refresh().run {
            report().fallback shouldBe "no volumes"
            items().keys shouldBe setOf("$download/a.jpg")
        }
        store.published().run {
            first.getValue(SourceId.media(primary)).size shouldBe 1
            third.keys shouldBe setOf("$download/a.jpg")
        }
    }

    @Test
    fun `T05 when one volume can't answer, nothing of the others is saved without its checkpoint`(): Unit =
        runBlocking {
            val store = MemoryInventoryStore()
            val media = FakeMediaStore(primary, "card")
            var broken = false
            val catalog = FakeMediaCatalog(media) { listOf(primary, "card") }

            suspend fun refresh() = InventoryRefresher(
                store,
                object : MediaCatalog by catalog {
                    override suspend fun mark(volume: String) =
                        if (broken &&
                            volume == "card"
                        ) {
                            throw MediaUnavailableException("busy")
                        } else {
                            catalog.mark(volume)
                        }
                },
                media,
                { Scanner(FakeStorageGateway(), it) },
                { AccessScope("all", AccessScope.Media.ALL) },
            ).refresh(emptyList()).toList()
            media.put(1, "$download/a.jpg")
            media.put(2, "$download/b.jpg")
            media.put(1, "/storage/card/Download/c.jpg", volume = "card")
            refresh()
            val rows = store.published().first
            media.delete(1)
            media.put(3, "$download/d.jpg")
            broken = true
            refresh().run {
                items().keys shouldBe setOf("$download/b.jpg", "$download/d.jpg", "/storage/card/Download/c.jpg")
                report().rowsWritten shouldBe 0
            }
            store.published().first shouldBe rows
            broken = false
            refresh().report().run {
                added shouldBe 1
                removed shouldBe 1
            }
        }

    @Test
    fun `T05 a selection that changes while the fallback reads is noticed too`(): Unit = runBlocking {
        val p = Phone()
        p.scope = AccessScope("selected", AccessScope.Media.SELECTED)
        (1..3).forEach { p.media.put(it.toLong(), "$root/Pictures/$it.jpg") }
        // As on a real phone with this access: only one granted folder is walked, the photos come from MediaStore.
        p.files.mkdirs("$root/Chats")
        p.roots = listOf("$root/Chats")
        p.catalog.before = { throw MediaUnavailableException("gone") }
        p.refresh().run {
            report().outcome shouldBe Outcome.PUBLISHED
            items().size shouldBe 3
        }
        // Android shows the three photos, and the user takes one back while the folders are walked.
        p.files.beforeOp = { op, _ -> if (op == Op.LIST && p.media.truth().size == 3) p.media.delete(2) }
        p.refresh().report().outcome shouldBe Outcome.ACCESS_CHANGED
        // Nobody can say whether the selection is still the same: then it isn't shown either.
        p.files.beforeOp = { op, _ -> if (op == Op.LIST) p.media.failure = { MediaUnavailableException("gone") } }
        p.refresh().report().outcome shouldBe Outcome.ACCESS_CHANGED
    }

    @Test
    fun `without a store the same items are shown and nothing is kept`(): Unit = runBlocking {
        val p = Phone()
        (1..9).forEach { p.add("$download/$it.zip") }
        val events = p.refresh(store = null)
        shouldShow(events, p.truth())
        events.report().outcome shouldBe Outcome.NOT_SAVED
        events.done().complete shouldBe true
        p.store.revision shouldBe 0
    }

    // ------------------------------------------------------------------------------------ T10, U2: the review

    @Test
    fun `U2 the first look announces nothing, later arrivals are new until decided`(): Unit = runBlocking {
        val p = Phone()
        (1..30).forEach { p.add("$download/old$it.zip") }
        p.refresh()
        p.store.published().third.values.all { it.arrival == Arrival.BASELINE } shouldBe true
        p.now = 2_000
        p.add("$download/new.zip")
        p.add("$root/DCIM/new.jpg") // outside the review area
        p.add("$download/.pending-1-half.zip", indexed = false)
        p.refresh().report().startedBaseline shouldBe false
        val new = p.store.entry("$download/new.zip")!!
        new.arrival shouldBe Arrival.NEW
        new.firstSeenAt shouldBe 2_000
        p.store.published().third.keys.filter { "DCIM" in it || "pending" in it }.shouldBeEmpty()
        p.now = 3_000
        repeat(2) { p.refresh() }
        p.store.entry("$download/new.zip") shouldBe new
        // Replaced: another version, to be asked about again.
        p.remove("$download/old3.zip")
        p.add("$download/old3.zip", size = 99)
        p.refresh()
        p.store.entry("$download/old3.zip")!!.run {
            arrival shouldBe Arrival.CHANGED
            firstSeenAt shouldBe 1_000
            versionSeenAt shouldBe 3_000
        }
    }

    @Test
    fun `U2 files in a folder that couldn't be read the first time are old, not new`(): Unit = runBlocking {
        for (closed in listOf(root, download)) {
            val p = Phone()
            (1..5).forEach { p.add("$download/old$it.zip", indexed = false) }
            p.files.fail(Op.LIST, times = 9, matches = { it.toString() == closed }) { StorageException.Io(it) }
            p.refresh().done().complete shouldBe false
            p.files.clearFaults()
            p.refresh()
            p.store.published().third.run {
                size shouldBe 5
                values.all { it.arrival == Arrival.BASELINE } shouldBe true
            }
            p.add("$download/new.zip", indexed = false)
            p.refresh()
            p.store.entry("$download/new.zip")!!.arrival shouldBe Arrival.NEW
        }
    }

    @Test
    fun `T10 one file in two sources is one entry, and losing one source is not losing the file`(): Unit = runBlocking {
        val p = Phone()
        p.add("$download/a.jpg")
        p.refresh()
        p.add("$download/b.jpg")
        val events = p.refresh()
        events.items().keys shouldBe setOf("$download/a.jpg", "$download/b.jpg")
        events.done().bytes shouldBe 20
        p.store.published().third.keys shouldBe setOf("$download/a.jpg", "$download/b.jpg")
        // All files access is gone: only MediaStore shows the files now. Nothing is new, nothing is lost.
        p.roots = emptyList()
        p.scope = AccessScope("media", AccessScope.Media.ALL)
        p.refresh()
        p.store.published().third.mapValues { it.value.arrival } shouldBe
            mapOf("$download/a.jpg" to Arrival.BASELINE, "$download/b.jpg" to Arrival.NEW)
        p.store.published().second.single { it.source == SourceId.walk(root) }.available shouldBe false
        // And then a file really goes away, seen by the source that showed it last.
        p.media.truth().single { it.path.endsWith("a.jpg") }.let { p.media.delete(it.id) }
        p.refresh()
        p.store.published().third.keys shouldBe setOf("$download/b.jpg")
    }

    @Test
    fun `a wider permission makes old files visible, not new`(): Unit = runBlocking {
        val p = Phone(walks = false)
        p.scope = AccessScope("selected", AccessScope.Media.SELECTED)
        p.add("$download/a.jpg")
        p.refresh()
        p.add("$download/b.jpg") // added to the selection
        p.refresh()
        p.scope = AccessScope("all", AccessScope.Media.ALL)
        p.add("$download/c.jpg") // visible only with full access
        p.refresh()
        p.store.published().third.values.all { it.arrival == Arrival.BASELINE } shouldBe true
        p.add("$download/d.jpg")
        p.refresh()
        p.store.published().third.filterValues { it.arrival == Arrival.NEW }.keys shouldBe setOf("$download/d.jpg")
    }

    @Test
    fun `a card that never comes back is forgotten in the end, and only then`(): Unit = runBlocking {
        val card = "/storage/1234-ABCD"
        val p = Phone()
        p.files.mkdirs(card)
        p.roots = listOf(root, card)
        p.files.addFile("$card/Download/a.zip", 10)
        p.refresh()
        p.roots = listOf(root)
        p.refresh()
        p.now += InventoryRefresher.FORGET_AFTER
        p.refresh()
        p.store.published().first.getValue(SourceId.walk(card)).size shouldBe 1
        p.store.published().third.keys shouldBe setOf("$card/Download/a.zip")
        p.now += 1
        p.refresh()
        p.store.published().first[SourceId.walk(card)] shouldBe null
        p.store.published().second.map { it.source.name }.toSet() shouldBe setOf(root, primary)
        p.store.published().third.keys.shouldBeEmpty()
    }

    @Test
    fun `P2 a walked file's favourite flag is stored as known only when MediaStore could say`(): Unit = runBlocking {
        val p = Phone()
        val a = p.add("$download/a.jpg")
        p.refresh()

        fun flag(path: String) = p.store.published().first.getValue(SourceId.walk(root)).getValue(path).isFavorite
        flag("$download/a.jpg") shouldBe false
        // No catalog, but the older reader answers: the flag is as good as ever.
        p.catalog.before = { throw MediaUnavailableException("gone") }
        p.media.update(a) { it.copy(isFavorite = true) }
        p.refresh().report().fallback shouldBe "MediaUnavailableException"
        flag("$download/a.jpg") shouldBe true
        // Nobody answers: what was known stays, and a new file is unknown, not "no".
        p.media.failure = { MediaUnavailableException("gone") }
        p.add("$download/b.jpg")
        p.refresh()
        flag("$download/a.jpg") shouldBe true
        flag("$download/b.jpg") shouldBe null
        // "Selected photos": a file MediaStore doesn't show could still be a favourite.
        p.catalog.before = null
        p.media.failure = null
        p.scope = AccessScope("some", AccessScope.Media.SELECTED)
        p.files.addFile("$download/c.jpg", 5)
        p.refresh()
        flag("$download/c.jpg") shouldBe null
    }

    @Test
    fun `a restart that renumbers the storage device rewrites nothing, another inode does`(): Unit = runBlocking {
        val p = Phone()
        (1..20).forEach { p.add("$download/$it.zip") }
        var device = 1
        val inodes = HashMap<String, Int>()
        val numbered = object : StorageGateway by p.files {
            override fun list(dir: KPath) = p.files.list(dir).map {
                val path = (it.path as KPath.Local).absolute
                it.copy(identity = "(dev=$device,ino=${inodes.getOrPut(path) { inodes.size }})")
            }
        }

        suspend fun refresh() = InventoryRefresher(p.store, p.catalog, p.media, { Scanner(numbered, it) }, { p.scope })
            .refresh(listOf(KPath.Local(root))).toList().report()
        refresh().rowsWritten shouldBe 40
        device = 2
        refresh().rowsWritten shouldBe 0
        inodes["$download/4.zip"] = 99
        refresh().rowsWritten shouldBe 1
    }
}
