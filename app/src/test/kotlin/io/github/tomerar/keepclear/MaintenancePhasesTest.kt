// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import android.app.Application
import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.provider.MediaStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.tomerar.keepclear.core.database.KeepClearDatabase
import io.github.tomerar.keepclear.core.database.RoomInventoryStore
import io.github.tomerar.keepclear.core.database.ScanIndex
import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.core.storage.file.FileGateway
import io.github.tomerar.keepclear.core.storage.media.MediaStoreCatalog
import io.github.tomerar.keepclear.core.storage.media.MediaStoreSource
import io.github.tomerar.keepclear.engine.classify.Classifier
import io.github.tomerar.keepclear.engine.scan.CountingGateway
import io.github.tomerar.keepclear.engine.scan.ScanEvent
import io.github.tomerar.keepclear.engine.scan.ScanItem
import io.github.tomerar.keepclear.engine.scan.Scanner
import io.github.tomerar.keepclear.engine.scan.inventory.AccessScope
import io.github.tomerar.keepclear.engine.scan.inventory.ChangeKey
import io.github.tomerar.keepclear.engine.scan.inventory.InventoryRefresher
import io.github.tomerar.keepclear.engine.scan.inventory.InventoryRun
import io.github.tomerar.keepclear.engine.scan.inventory.InventoryStore
import io.github.tomerar.keepclear.engine.scan.inventory.LedgerDelta
import io.github.tomerar.keepclear.engine.scan.inventory.MediaCatalog
import io.github.tomerar.keepclear.engine.scan.inventory.MediaMark
import io.github.tomerar.keepclear.engine.scan.inventory.RefreshReport
import io.github.tomerar.keepclear.engine.scan.inventory.SourceDelta
import io.github.tomerar.keepclear.engine.scan.inventory.SourceId
import io.github.tomerar.keepclear.engine.scan.inventory.SourceState
import io.github.tomerar.keepclear.engine.scan.inventory.rows
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import java.io.File
import java.lang.management.ManagementFactory

/**
 * S9, by hand only (`KEEPCLEAR_PHASES=100000`): what each part of a refresh costs on its own, with KeepClear's real
 * MediaStore reader over a real SQLite provider (so every row crosses a cursor, as on a phone), real empty files and a
 * real database file. Numbers of this computer, never a claim about a phone. `KEEPCLEAR_PHASES_MODE=play` leaves the
 * folders out. docs/maintenance/PERFORMANCE_REPORT.md has the results and how they were made.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MaintenancePhasesTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val count = System.getenv("KEEPCLEAR_PHASES")?.toIntOrNull() ?: 0
    private val walks = System.getenv("KEEPCLEAR_PHASES_MODE") != "play"
    private val rounds = System.getenv("KEEPCLEAR_PHASES_ROUNDS")?.toIntOrNull() ?: 3

    /** `all`, or `whole` for refreshes only (many rounds), or `counts` (how much, not how long), or `archives`. */
    private val part = System.getenv("KEEPCLEAR_PHASES_PART") ?: "all"
    private val volume = "external_primary"

    private class Provider(file: File) : ContentProvider() {
        val db: SQLiteDatabase = SQLiteDatabase.openOrCreateDatabase(file, null).apply {
            execSQL(
                "CREATE TABLE files (_id INTEGER PRIMARY KEY, volume_name TEXT, _data TEXT, _size INTEGER, " +
                    "date_modified INTEGER, mime_type TEXT, is_favorite INTEGER, is_trashed INTEGER, " +
                    "generation_modified INTEGER)",
            )
        }

        override fun onCreate() = true

        override fun query(u: Uri, p: Array<out String>?, a: Bundle?, s: CancellationSignal?): Cursor = db.query(
            "files",
            p,
            a!!.getString(ContentResolver.QUERY_ARG_SQL_SELECTION),
            a.getStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS),
            null,
            null,
            a.getString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER),
            a.getString(ContentResolver.QUERY_ARG_SQL_LIMIT),
        )

        override fun query(u: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? =
            error("KeepClear asks with a Bundle")

        override fun getType(uri: Uri): String? = null

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0

        override fun update(uri: Uri, values: ContentValues?, s: String?, a: Array<out String>?) = 0
    }

    /** MediaStore's version and generation, which Robolectric has no answer for; counts what it was asked for. */
    private class Marked(private val inner: MediaCatalog, private val name: String) : MediaCatalog by inner {
        var generation = 0L
        var rows = 0
        var ids = 0

        override suspend fun rows(volume: String, afterId: Long, limit: Int) =
            inner.rows(volume, afterId, limit).also { rows += it.size }

        override suspend fun changes(volume: String, after: ChangeKey, through: Long, limit: Int) =
            inner.changes(volume, after, through, limit).also { rows += it.size }

        override suspend fun members(volume: String, afterId: Long, limit: Int) =
            inner.members(volume, afterId, limit).also { ids += it.size }

        override suspend fun volumes() = listOf(name)

        override suspend fun mark(volume: String) = MediaMark("v1", generation)
    }

    // ------------------------------------------------------------------------------------ measuring

    private val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
    private val system = ManagementFactory.getOperatingSystemMXBean() as com.sun.management.OperatingSystemMXBean
    private val collectors = ManagementFactory.getGarbageCollectorMXBeans()

    private class Cost(val millis: Long, val cpu: Long, val allocated: Long, val collections: Long, val paused: Long)

    private fun cost(block: suspend () -> Unit): Cost {
        System.gc()
        val gc = collectors.sumOf { it.collectionCount } to collectors.sumOf { it.collectionTime }
        val cpu = system.processCpuTime
        val allocated = threads.totalThreadAllocatedBytes
        val start = System.nanoTime()
        runBlocking { block() }
        return Cost(
            (System.nanoTime() - start) / 1_000_000,
            (system.processCpuTime - cpu) / 1_000_000,
            (threads.totalThreadAllocatedBytes - allocated) / 1_000_000,
            collectors.sumOf { it.collectionCount } - gc.first,
            collectors.sumOf { it.collectionTime } - gc.second,
        )
    }

    private val seen = LinkedHashMap<String, MutableList<Cost>>()

    private fun phase(name: String, block: suspend () -> Unit) {
        seen.getOrPut(name) { mutableListOf() } += cost(block)
    }

    private val mode = if (walks) "all files" else "media only"

    /** The median of every phase, and every single sample for whoever wants to check it. */
    private fun print() {
        seen.forEach { (name, costs) ->
            val c = costs.sortedBy { it.millis }[costs.size / 2]
            println(
                "PHASE|$count|$mode|$name|${c.millis}|${c.cpu}|${c.allocated}|${c.collections}|${c.paused}|${costs.size}",
            )
            costs.forEach { println("SAMPLE|$count|$mode|$name|${it.millis}|${it.cpu}|${it.allocated}") }
        }
        seen.clear()
    }

    private fun live(): Long {
        repeat(2) { System.gc() }
        return Runtime.getRuntime().run { totalMemory() - freeMemory() }
    }

    /** Memory really in use, looked at after every [every]th step; what the caller of a step got is then still held. */
    private inner class Peak(private val every: Int) {
        private val before = live()
        private var steps = 0
        var most = 0L
            private set
        var where = ""
            private set

        fun at(what: String) {
            if (steps++ % every == 0) force(what)
        }

        fun force(what: String) {
            val now = live() - before
            if (now > most) {
                most = now
                where = what
            }
        }
    }

    private class Watched(private val s: InventoryStore, private val peak: () -> Peak?) : InventoryStore {
        private fun <T> T.seen(what: String): T = also { peak()?.at(what) }

        override suspend fun begin() = s.begin().seen("begin")

        override suspend fun states() = s.states()

        override suspend fun rows(source: SourceId, after: String?, limit: Int) = s.rows(source, after, limit)
            .seen("known rows")

        override suspend fun rows(source: SourceId, keys: List<String>) = s.rows(source, keys).seen("known page")

        override suspend fun keys(source: SourceId, after: String?, limit: Int) = s.keys(source, after, limit)
            .seen("reconcile")

        override suspend fun ledger() = s.ledger().seen("ledger")

        override suspend fun stage(run: InventoryRun, source: SourceId, delta: SourceDelta) =
            s.stage(run, source, delta).seen("stage")

        override suspend fun unstage(run: InventoryRun, source: SourceId) = s.unstage(run, source)

        override suspend fun count(source: SourceId) = s.count(source)

        override suspend fun publish(run: InventoryRun, states: List<SourceState>, ledger: LedgerDelta) =
            s.publish(run, states, ledger).also { peak()?.force("publish") }

        override suspend fun discard(run: InventoryRun) = s.discard(run)
    }

    private fun memory(name: String, every: Int, keep: Boolean, events: (Peak) -> Flow<ScanEvent>) {
        val peak = Peak(every)
        current = peak
        val items = ArrayList<ScanItem>()
        runBlocking {
            events(peak).collect { event ->
                if (event is ScanEvent.Batch) {
                    if (keep) items += event.items
                    peak.at("reading files")
                }
                if (event is ScanEvent.Done) peak.force("done")
            }
        }
        current = null
        println(
            "MEMORY|$count|$mode|$name|${peak.most / 1_000_000}|${peak.where}|" +
                "${items.size}",
        )
    }

    private var current: Peak? = null

    // --------------------------------------------------------------------------------------- phases

    @Test
    fun `what every part of a refresh costs`() {
        assumeTrue(count > 0 && part != "archives")
        val root = tmp.newFolder("phone").absolutePath
        val provider = Provider(File(tmp.root, "media.db"))
        ShadowContentResolver.registerProviderInternal("media", provider)
        val context = ApplicationProvider.getApplicationContext<Application>()
        val catalog = Marked(MediaStoreCatalog(context), volume)
        provider.db.beginTransaction()
        val insert = provider.db.compileStatement("INSERT INTO files VALUES (?, '$volume', ?, 0, ?, ?, 0, 0, ?)")
        repeat(count) { i ->
            val path = when {
                // One folder holds half of everything (100k-entry directories are a target of their own).
                i % 2 == 0 -> "$root/DCIM/Camera/IMG_20240101_$i.jpg"

                i % 50 == 1 -> "$root/Download/document-$i.pdf"

                else -> "$root/Pictures/album ${i / 400}/IMG_20240101_$i.jpg"
            }
            if (walks) {
                File(path).run {
                    if (i < 4 || i % 400 < 4) parentFile!!.mkdirs()
                    createNewFile()
                    setLastModified(1_700_000_000_000)
                }
            }
            insert.bindLong(1, i + 1L)
            insert.bindString(2, path)
            insert.bindLong(3, 1_700_000_000)
            insert.bindString(4, if (path.endsWith(".pdf")) "application/pdf" else "image/jpeg")
            insert.bindLong(5, i + 1L)
            insert.executeInsert()
        }
        provider.db.setTransactionSuccessful()
        provider.db.endTransaction()
        catalog.generation = count.toLong()

        val roots = if (walks) listOf(KPath.Local(root)) else emptyList()
        val trusted = MediaStoreSource(context.contentResolver)
        val access = AccessScope(if (walks) "all-files" else "media", AccessScope.Media.ALL)
        val scanner = { m: io.github.tomerar.keepclear.engine.scan.MediaSource? -> Scanner(FileGateway(), m) }
        var databases = 0

        fun database() = Room.databaseBuilder(context, KeepClearDatabase::class.java, "phases${databases++}.db")
            .allowMainThreadQueries().build()

        fun refresher(store: InventoryStore?) = InventoryRefresher(store, catalog, trusted, scanner, { access })

        fun change(files: Int) {
            repeat(files) {
                provider.db.execSQL(
                    "UPDATE files SET is_favorite = 1 - is_favorite, generation_modified = ? WHERE _id = ?",
                    arrayOf<Any>(++catalog.generation, it * 7L + 1),
                )
            }
        }

        /** One file in a hundred, others every time: [sql] tells MediaStore, [disk] does it to the file. */
        var turn = 0

        fun onePercent(sql: String, disk: (File) -> Unit) {
            turn++
            provider.db.beginTransaction()
            for (id in (turn + 1L)..count step 100L) {
                val path = provider.db.rawQuery("SELECT _data FROM files WHERE _id = ?", arrayOf("$id")).use {
                    if (it.moveToFirst()) it.getString(0) else null
                } ?: continue
                if (walks) disk(File(path))
                provider.db.execSQL(sql.replace(":generation", "${++catalog.generation}") + " WHERE _id = $id")
            }
            provider.db.setTransactionSuccessful()
            provider.db.endTransaction()
        }

        suspend fun published(store: InventoryStore?, rows: Int? = null) {
            val report = refresher(store).refresh(roots).toList().filterIsInstance<ScanEvent.Refreshed>().single()
            assertEquals(RefreshReport.Outcome.PUBLISHED, report.report.outcome)
            if (rows != null) assertEquals(rows, report.report.rowsWritten)
        }

        val db = database()
        val store = RoomInventoryStore(db)
        runBlocking { published(store, count * (if (walks) 2 else 1)) }
        val media = SourceId.media(volume)
        val walk = SourceId.walk(root)

        /** What one refresh reads and writes: numbers that don't depend on the computer. */
        fun counted(name: String, db: KeepClearDatabase) {
            val gateway = CountingGateway(FileGateway())
            val disk = listOf("", "-wal").map { File(db.openHelper.writableDatabase.path!! + it) }
            var most = 0L

            // In a transaction, because every connection has a number of its own and only one of them writes.
            fun changes(): Long = db.openHelper.writableDatabase.run {
                beginTransaction()
                try {
                    query("SELECT total_changes()").use {
                        it.moveToFirst()
                        it.getLong(0)
                    }
                } finally {
                    endTransaction()
                }
            }
            val before = changes()
            catalog.rows = 0
            catalog.ids = 0
            val report = runBlocking {
                InventoryRefresher(RoomInventoryStore(db), catalog, trusted, { Scanner(gateway, it) }, { access })
                    .refresh(roots).toList().also { most = disk.sumOf { it.length() } }
            }.filterIsInstance<ScanEvent.Refreshed>().single().report
            assertEquals(RefreshReport.Outcome.PUBLISHED, report.outcome)
            println(
                "COUNT|$count|$mode|$name|${catalog.rows}|${catalog.ids}|${gateway.foldersListed}|" +
                    "${gateway.entriesEnumerated}|${gateway.bodiesOpened}|${report.rowsWritten}|" +
                    "${changes() - before}|${most / 1_000_000}",
            )
        }
        if (part == "counts") {
            val fresh = database()
            counted("first refresh", fresh)
            fresh.close()
            counted("unchanged refresh", db)
            change(100)
            counted("100 files changed", db)
            onePercent("UPDATE files SET date_modified = date_modified + 60, generation_modified = :generation") {
                it.setLastModified(it.lastModified() + 60_000)
            }
            counted("1% edited", db)
            onePercent("UPDATE files SET _data = _data || '.new', generation_modified = :generation") {
                check(it.renameTo(File(it.path + ".new")))
            }
            counted("1% renamed", db)
            onePercent("DELETE FROM files") { check(it.delete()) }
            counted("1% deleted", db)
            db.close()
            return
        }

        if (part == "all") {
            repeat(rounds) {
                phase("media: volumes and marks") { catalog.volumes().forEach { catalog.mark(it) } }
                phase("media: full rows, in pages") {
                    var after = Long.MIN_VALUE
                    while (true) after = catalog.rows(volume, after, 1_000).lastOrNull()?.id ?: break
                }
                phase("media: full rows, one query (before S4)") { trusted.query(null) }
                phase("media: ids and generations") {
                    var after = Long.MIN_VALUE
                    while (true) after = catalog.members(volume, after, 8_000).lastOrNull()?.id ?: break
                }
                phase("media: changes, none") {
                    catalog.changes(volume, ChangeKey.after(catalog.generation), catalog.generation, 1_000)
                }
                if (walks) phase("folders: walk") { scanner(null).scan(roots).collect {} }
                phase("database: read known media rows") { store.rows(media) }
                if (walks) {
                    phase("database: read known walked rows by key") {
                        var after: String? = null
                        while (true) {
                            val keys = store.keys(walk, after, 500)
                            after = keys.lastOrNull() ?: break
                            store.rows(walk, keys)
                        }
                    }
                }
                phase("database: read the review ledger") { store.ledger() }
                val fresh = database()
                val target = RoomInventoryStore(fresh)
                val rows = runBlocking { store.rows(media) }.values.toList()
                lateinit var run: InventoryRun
                phase("database: prepare a first media reading") {
                    run = target.begin()
                    target.stage(run, media, SourceDelta(rows, emptyList()))
                }
                phase("database: publish it") {
                    target.publish(run, listOf(SourceState(media, "x", "v1", 1, 1)), LedgerDelta())
                }
                fresh.close()
            }
        }
        if (part == "all") {
            val items = ArrayList<ScanItem>()
            runBlocking {
                refresher(null).refresh(roots).collect { if (it is ScanEvent.Batch) items += it.items }
            }
            assertEquals(count, items.size)
            val classifier = Classifier()
            repeat(rounds) {
                phase("rules: classify everything") { items.forEach { classifier.classify(it, now = 1) } }
            }
        }

        repeat(rounds) {
            phase("whole: reading only, nothing saved") { refresher(null).refresh(roots).collect {} }
            val fresh = database()
            phase("whole: first refresh") { published(RoomInventoryStore(fresh)) }
            fresh.close()
            phase("whole: unchanged refresh") { published(store, 0) }
            change(100)
            phase("whole: 100 files changed") { published(store, (if (walks) 200 else 100).takeIf { turn == 0 }) }
            onePercent("UPDATE files SET date_modified = date_modified + 60, generation_modified = :generation") {
                it.setLastModified(it.lastModified() + 60_000)
            }
            phase("whole: 1% edited") { published(store) }
            onePercent("UPDATE files SET _data = _data || '.new', generation_modified = :generation") {
                check(it.renameTo(File(it.path + ".new")))
            }
            phase("whole: 1% renamed") { published(store) }
            onePercent("DELETE FROM files") { check(it.delete()) }
            phase("whole: 1% deleted") { published(store) }
            if (part == "all") {
                val before = database()
                val index = ScanIndex(before)
                val old: suspend () -> Unit = {
                    val id = index.startRun()
                    scanner(trusted).scan(roots).collect { event ->
                        if (event is ScanEvent.Batch) index.write(id, event.items)
                        if (event is ScanEvent.Done) {
                            index.finish(id, event.complete, event.files, event.bytes, event.maxGeneration)
                        }
                    }
                }
                phase("whole: first scan before S4", old)
                phase("whole: unchanged scan before S4", old)
                before.close()
            }
            stopped(refresher(Watched(store) { null }), roots)
        }
        print()
        // After all those changes: exactly what an independent reading of everything says.
        val truth = HashSet<Pair<String, Long>>()
        val shown = HashSet<Pair<String, Long>>()
        runBlocking {
            scanner(trusted).scan(roots).collect { e ->
                if (e is ScanEvent.Batch) e.items.forEach { truth += it.path to it.mtimeMillis }
            }
            refresher(store).refresh(roots).collect { e ->
                if (e is ScanEvent.Batch) e.items.forEach { shown += it.path to it.mtimeMillis }
            }
        }
        assertEquals(truth.size, shown.size)
        assertEquals(truth, shown)
        truth.clear()
        shown.clear()

        val every = maxOf(1, count / 10_000)
        if (part == "all") {
            for (keep in listOf(true, false)) {
                val who = if (keep) "Home (keeps the items)" else "daily look"
                memory("$who, scan before S4", every, keep) { scanner(trusted).scan(roots) }
                val fresh = database()
                memory("$who, first refresh", every, keep) {
                    refresher(Watched(RoomInventoryStore(fresh)) { current }).refresh(roots)
                }
                fresh.close()
                memory("$who, unchanged refresh", every, keep) { refresher(Watched(store) { current }).refresh(roots) }
            }
        }
        println("DATABASE|$count|${File(db.openHelper.writableDatabase.path!!).length() / 1_000_000} MB")
        db.close()
    }

    /** The user leaves while it is read: how long until it has really stopped. */
    private fun stopped(refresher: InventoryRefresher, roots: List<KPath.Local>) {
        var asked = 0L
        runBlocking {
            launch(Dispatchers.Default) {
                val own = coroutineContext[Job]!!
                refresher.refresh(roots).collect { e ->
                    if (e is ScanEvent.Batch && asked == 0L) {
                        asked = System.nanoTime()
                        own.cancel()
                    }
                }
            }.join()
        }
        seen.getOrPut("stopped after the first files") { mutableListOf() } +=
            Cost((System.nanoTime() - asked) / 1_000_000, 0, 0, 0, 0)
    }

    /**
     * 200 archives with an extracted folder beside them (20 files of 100 kB each, all the same size), 200 without, and
     * messenger copies of 200 photos: what the second pass of the classification reads, the first time and again.
     */
    @Test
    fun `what archives and copies cost to look at`() {
        assumeTrue(count > 0 && part == "archives")
        val files = io.github.tomerar.keepclear.core.storage.FakeStorageGateway()
        val root = "/storage/emulated/0"
        val body = ByteArray(100_000) { (it % 251).toByte() }

        fun zip(n: Int) = java.io.ByteArrayOutputStream().also { out ->
            java.util.zip.ZipOutputStream(out).use { z ->
                repeat(20) { f ->
                    z.putNextEntry(java.util.zip.ZipEntry("part-$f.bin"))
                    z.write(body.copyOf().also { it[0] = n.toByte() })
                    z.closeEntry()
                }
            }
        }.toByteArray()
        repeat(200) { n ->
            files.addFile("$root/Download/a$n.zip", zip(n), MaintenancePhone.OLD)
            repeat(20) { f ->
                files.addFile(
                    "$root/Download/a$n/part-$f.bin",
                    body.copyOf().also {
                        it[0] = n.toByte()
                    },
                    MaintenancePhone.OLD,
                )
            }
            files.addFile("$root/Download/only$n.zip", zip(n), MaintenancePhone.OLD)
            val photo = body.copyOf().also { it[1] = n.toByte() }
            files.addFile("$root/DCIM/Camera/$n.jpg", photo, MaintenancePhone.OLD)
            val sent = "$root/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/Sent/$n.jpg"
            files.addFile(sent, photo, MaintenancePhone.OLD)
        }
        val opened = HashMap<String, Int>()
        var bytes = 0L
        val gateway = object : io.github.tomerar.keepclear.core.storage.StorageGateway by files {
            override suspend fun openRead(path: KPath): java.io.InputStream {
                opened.merge((path as KPath.Local).absolute.substringAfterLast('.'), 1, Int::plus)
                val input = files.openRead(path)
                return object : java.io.FilterInputStream(input) {
                    override fun read(b: ByteArray, off: Int, len: Int): Int {
                        val n = super.read(b, off, len)
                        bytes += maxOf(n, 0)
                        return n
                    }
                }
            }
        }
        val items = runBlocking { Scanner(files).scan(listOf(KPath.Local(root))).toList() }
            .filterIsInstance<ScanEvent.Batch>().flatMap { it.items }
        val cache = MemoryHashCache()
        for (time in listOf("the first time", "again")) {
            repeat(if (time == "again") rounds else 1) {
                opened.clear()
                bytes = 0
                phase("archives and copies: $time") { classifyRun(gateway, Classifier(), items, 1, cache) }
            }
            println("OPENED|$time|${opened.toSortedMap()}|${bytes / 1_000_000} MB")
        }
        print()
    }
}
