// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.core.database

import android.content.Context
import android.database.sqlite.SQLiteException
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import io.github.tomerar.keepclear.engine.scan.inventory.Arrival
import io.github.tomerar.keepclear.engine.scan.inventory.ContentVersion
import io.github.tomerar.keepclear.engine.scan.inventory.InventoryRow
import io.github.tomerar.keepclear.engine.scan.inventory.InventoryRun
import io.github.tomerar.keepclear.engine.scan.inventory.InventoryStore
import io.github.tomerar.keepclear.engine.scan.inventory.LedgerDelta
import io.github.tomerar.keepclear.engine.scan.inventory.MemoryInventoryStore
import io.github.tomerar.keepclear.engine.scan.inventory.Publication
import io.github.tomerar.keepclear.engine.scan.inventory.ReviewDecision
import io.github.tomerar.keepclear.engine.scan.inventory.ReviewEntry
import io.github.tomerar.keepclear.engine.scan.inventory.SourceDelta
import io.github.tomerar.keepclear.engine.scan.inventory.SourceId
import io.github.tomerar.keepclear.engine.scan.inventory.SourceState
import io.github.tomerar.keepclear.engine.scan.inventory.rows
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.random.Random

/** ADR 0016 on a real database file: staging is invisible, and a publication is all or nothing. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class InventoryStoreTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private var db = open("inventory.db")
    private val media = SourceId.media("external_primary")
    private val walk = SourceId.walk("/storage/emulated/0")
    private val store get() = RoomInventoryStore(db)

    private fun open(name: String) =
        Room.databaseBuilder(context, KeepClearDatabase::class.java, name).allowMainThreadQueries().build()

    @After
    fun close() = db.close()

    private fun file(n: Int, size: Long = n.toLong()) =
        "/storage/emulated/0/Download/קובץ $n.zip".let { InventoryRow(it, it, size, 1_000L * n, "dev=1,ino=$n") }

    private fun row(n: Int, favourite: Boolean = false) = InventoryRow(
        "$n",
        "/storage/emulated/0/DCIM/$n.jpg",
        n.toLong(),
        5,
        null,
        "image/jpeg",
        favourite,
        false,
        n.toLong(),
    )

    private fun state(source: SourceId, at: Long = 1) = SourceState(source, "all", "v", 7, at)

    private fun entry(n: Int) =
        ReviewEntry(file(n).path, walk.key, ContentVersion(n.toLong(), n.toLong(), n.toLong()), Arrival.NEW, 1, 1)

    private suspend fun InventoryStore.publishAll(
        states: List<SourceState>,
        ledger: LedgerDelta = LedgerDelta(),
        vararg deltas: Pair<SourceId, SourceDelta>,
    ): Publication {
        val run = begin()
        deltas.forEach { (source, delta) -> stage(run, source, delta) }
        return publish(run, states, ledger)
    }

    private data class View(
        val states: List<SourceState>,
        val rows: Map<String, Map<String, InventoryRow>>,
        val ledger: Map<String, ReviewEntry>,
    )

    private suspend fun InventoryStore.view(sources: List<SourceId> = listOf(media, walk)) =
        View(states().sortedBy { it.source.key }, sources.associate { it.key to rows(it) }, ledger())

    @Test
    fun `everything comes back as it was published, and staging is invisible before that`(): Unit = runBlocking {
        val states = listOf(
            state(media),
            SourceState(
                walk,
                "all",
                null,
                null,
                9,
                false,
                11,
                listOf("/storage/emulated/0/a\nb", "/storage/emulated/0/c"),
            ),
        )
        val empty = store.view()
        val run = store.begin()
        store.stage(run, media, SourceDelta(listOf(row(1, favourite = true), row(2)), emptyList()))
        store.stage(run, walk, SourceDelta((1..1_200).map { file(it) }, emptyList()))
        store.view() shouldBe empty
        store.publish(run, states, LedgerDelta(listOf(entry(1), entry(2)))) shouldBe Publication.Published(1)
        db.close()
        db = open("inventory.db")
        val view = store.view()
        view.states shouldBe states
        view.rows.getValue(media.key) shouldBe mapOf("1" to row(1, favourite = true), "2" to row(2))
        (view.rows.getValue(walk.key) == (1..1_200).map { file(it) }.associateBy { it.key }) shouldBe true
        view.ledger shouldBe listOf(entry(1), entry(2)).associateBy { it.path }
        store.rows(walk, listOf(file(3).key, "nothing")) shouldBe mapOf(file(3).key to file(3))
        db.inventoryDao().stagedRows() shouldBe 0
    }

    @Test
    fun `keys come in pages that miss and repeat nothing`(): Unit = runBlocking {
        val rows = (1..250).map { file(it) } + InventoryRow("/storage/emulated/0/😀", "/storage/emulated/0/😀", 1, 1)
        store.publishAll(listOf(state(walk)), LedgerDelta(), walk to SourceDelta(rows, emptyList()))
        val seen = mutableListOf<String>()
        var after: String? = null
        while (true) {
            val page = store.keys(walk, after, 40)
            if (page.isEmpty()) break
            seen += page
            after = page.last()
        }
        seen.size shouldBe rows.size
        seen.toSet() shouldBe rows.map { it.key }.toSet()
    }

    @Test
    fun `T08 a run that started before another publication writes nothing`(): Unit = runBlocking {
        store.publishAll(listOf(state(walk)), LedgerDelta(), walk to SourceDelta(listOf(file(1)), emptyList()))
        val late = store.begin()
        store.stage(late, walk, SourceDelta(listOf(file(1, size = 99)), emptyList()))
        // Another run takes over; the late one's rows went with it.
        store.publishAll(listOf(state(walk, 2)), LedgerDelta(), walk to SourceDelta(listOf(file(2)), emptyList()))
        val published = store.view()
        store.stage(late, walk, SourceDelta(emptyList(), listOf(file(2).key)))
        store.publish(late, listOf(state(walk, 3)), LedgerDelta(listOf(entry(5)))) shouldBe Publication.Superseded
        store.view() shouldBe published
        db.inventoryDao().stagedRows() shouldBe 0
    }

    @Test
    fun `T07 a failure at any statement of a publication leaves the last one whole`(): Unit = runBlocking {
        store.publishAll(
            listOf(state(media), state(walk)),
            LedgerDelta(listOf(entry(1), entry(2))),
            media to SourceDelta(listOf(row(1)), emptyList()),
            walk to SourceDelta(listOf(file(1), file(2)), emptyList()),
        )
        val before = store.view()
        val moments = listOf(
            "UPDATE ON inventory_meta",
            "INSERT ON inventory_row",
            "DELETE ON inventory_row",
            "UPDATE ON inventory_source",
            "INSERT ON review_item",
            "DELETE ON review_item",
            "DELETE ON inventory_stage",
            "DELETE ON inventory_run",
        )
        for (moment in moments) {
            val run = store.begin()
            store.stage(run, walk, SourceDelta(listOf(file(3)), listOf(file(1).key)))
            val sql = db.openHelper.writableDatabase
            sql.execSQL("CREATE TRIGGER boom BEFORE $moment BEGIN SELECT RAISE(ABORT, 'disk full'); END")
            shouldThrow<SQLiteException> {
                store.publish(run, listOf(state(walk, 2)), LedgerDelta(listOf(entry(3)), listOf(entry(1).path)))
            }
            sql.execSQL("DROP TRIGGER boom")
            store.view() shouldBe before
        }
        db.inventoryDao().revision() shouldBe 1
    }

    @Test
    fun `T07 a process that dies while staging or just before the commit loses only that run`(): Unit = runBlocking {
        store.publishAll(listOf(state(walk)), LedgerDelta(), walk to SourceDelta(listOf(file(1)), emptyList()))
        val before = store.view()
        val run = store.begin()
        store.stage(run, walk, SourceDelta((2..900).map { file(it) }, listOf(file(1).key)))
        copyOfFiles("staging.db")
        db.withTransaction {
            store.publish(run, listOf(state(walk, 2)), LedgerDelta(listOf(entry(3)))) shouldBe Publication.Published(2)
            copyOfFiles("committing.db")
        }
        copyOfFiles("committed.db")
        db.close()
        for (name in listOf("staging.db", "committing.db")) {
            db = open(name)
            store.view() shouldBe before
            // The next run cleans up what the dead one left and works normally.
            store.begin()
            db.inventoryDao().stagedRows() shouldBe 0
            db.close()
        }
        db = open("committed.db")
        store.rows(walk).size shouldBe 899
    }

    @Test
    fun `S9 a first reading waits in place, and is as invisible and as easily undone as a staged one`(): Unit =
        runBlocking {
            val dao = db.inventoryDao()
            store.publishAll(listOf(state(walk)), LedgerDelta(), walk to SourceDelta(listOf(file(1)), emptyList()))
            val before = store.view()

            suspend fun first(): InventoryRun = store.begin().also {
                store.stage(it, media, SourceDelta((1..900).map { n -> row(n) }, emptyList()))
                store.stage(it, walk, SourceDelta(listOf(file(2)), emptyList()))
            }

            suspend fun nothingOfIt() {
                store.view() shouldBe before
                store.keys(media, null, 5) shouldBe emptyList()
                store.rows(media, listOf("1")) shouldBe emptyMap()
                store.count(media) shouldBe 0
                store.favourites(listOf(row(1).path)) shouldBe emptyMap()
            }
            // Dropped by its own hand, by a later run, and by the death of the process (the next run clears up).
            val own = first()
            dao.waitingRows() shouldBe 901
            dao.stagedRows() shouldBe 1
            nothingOfIt()
            store.discard(own)
            dao.waitingRows() shouldBe 0
            val late = first()
            copyOfFiles("first.db")
            val next = store.begin()
            dao.waitingRows() shouldBe 0
            // What the late run still does can't touch the rows of the run there is now.
            store.stage(next, media, SourceDelta(listOf(row(7)), emptyList()))
            store.stage(late, media, SourceDelta(listOf(row(8)), listOf("7")))
            store.unstage(late, media)
            store.discard(late)
            store.publish(late, listOf(state(media)), LedgerDelta()) shouldBe Publication.Superseded
            dao.waitingRows() shouldBe 1
            nothingOfIt()
            store.publish(next, listOf(state(walk), state(media)), LedgerDelta()) shouldBe Publication.Published(2)
            store.rows(media) shouldBe mapOf("7" to row(7))
            db.close()
            db = open("first.db")
            nothingOfIt()
            store.begin()
            db.inventoryDao().waitingRows() shouldBe 0
            store.view() shouldBe before
        }

    @Test
    fun `S9 a source that has to start over leaves the others of its run alone`(): Unit = runBlocking {
        val card = SourceId.media("1234-abcd")
        store.publishAll(
            listOf(state(walk), state(card)),
            LedgerDelta(),
            walk to SourceDelta(listOf(file(1)), emptyList()),
            card to SourceDelta(listOf(row(1)), emptyList()),
        )
        val run = store.begin()
        store.stage(run, media, SourceDelta(listOf(row(1), row(2)), emptyList()))
        store.stage(run, card, SourceDelta(listOf(row(2)), listOf("1")))
        store.stage(run, walk, SourceDelta(listOf(file(2)), emptyList()))
        store.unstage(run, media)
        store.unstage(run, card)
        store.stage(run, media, SourceDelta(listOf(row(3)), emptyList()))
        store.publish(run, listOf(state(walk), state(card), state(media)), LedgerDelta())
        store.rows(media).keys shouldBe setOf("3")
        store.rows(card).keys shouldBe setOf("1")
        store.rows(walk).keys shouldBe setOf(file(1).key, file(2).key)
        store.count(walk) shouldBe 2
    }

    @Test
    fun `S9 rows are found by key, whatever the number and the text of the keys`(): Unit = runBlocking {
        val odd = listOf("it's.jpg", "a\"b.jpg", "?.jpg", "תמונה.jpg", "%_.jpg", "a,b) OR (1=1.jpg")
            .map { file(1).let { f -> f.copy(key = "/storage/emulated/0/$it", path = "/storage/emulated/0/$it") } }
        val all = (1..1_203).map { file(it) } + odd
        store.publishAll(listOf(state(walk), state(media)), LedgerDelta(), walk to SourceDelta(all, emptyList()))
        for (n in listOf(0, 1, 499, 500, 501, 999, 1_203)) {
            val some = all.takeLast(n)
            store.rows(walk, some.map { it.key } + "/not/there") shouldBe some.associateBy { it.key }
        }
        store.rows(media, all.map { it.key }) shouldBe emptyMap()
        store.count(walk) shouldBe all.size
    }

    /** The database as another process would find it if this one died now: the file and its write-ahead log. */
    private fun copyOfFiles(name: String) = listOf("", "-wal").forEach { suffix ->
        val from = context.getDatabasePath("inventory.db$suffix")
        if (from.exists()) from.copyTo(File(from.parentFile, "$name$suffix"), overwrite = true)
    }

    @Test
    fun `a source that is no longer named is forgotten with its rows`(): Unit = runBlocking {
        store.publishAll(
            listOf(state(media), state(walk)),
            LedgerDelta(),
            media to SourceDelta(listOf(row(1)), emptyList()),
            walk to SourceDelta(listOf(file(1)), emptyList()),
        )
        store.publishAll(listOf(state(media, 2)))
        store.rows(walk) shouldBe emptyMap()
        db.inventoryDao().countRows() shouldBe 1
        store.states() shouldBe listOf(state(media, 2))
    }

    @Test
    fun `any sequence of runs leaves the same inventory as the contract in memory`(): Unit = runBlocking {
        val sources = listOf(media, walk, SourceId.media("1234-abcd"))
        repeat(12) { seed ->
            db.clearAllTables()
            val random = Random(seed)
            val memory = MemoryInventoryStore()
            val room = store
            repeat(25) { step ->
                val named = sources.filter { random.nextInt(6) > 0 }
                val states = named.map { SourceState(it, "s${random.nextInt(2)}", "v", step.toLong(), 1) }
                val deltas = named.map { source ->
                    val upserts = List(random.nextInt(8)) { random.nextInt(30) }.distinct().map {
                        if (source == walk) file(it, random.nextLong(99)) else row(it, random.nextBoolean())
                    }
                    val taken = upserts.mapTo(HashSet()) { it.key }
                    source to SourceDelta(
                        upserts,
                        memory.keys(source, null, 50).filter {
                            it !in taken && random.nextInt(4) == 0
                        },
                    )
                }
                val entries = List(random.nextInt(4)) { entry(random.nextInt(20)) }.distinctBy { it.path }
                val gone = memory.ledger().keys.filter { path ->
                    entries.none { it.path == path } && random.nextInt(5) == 0
                }
                val abandoned = random.nextBoolean()
                when (random.nextInt(5)) {
                    0 -> listOf(memory, room).forEach { s ->
                        val run = s.begin()
                        deltas.forEach { (source, delta) -> s.stage(run, source, delta) }
                        if (!abandoned) s.discard(run)
                    }

                    1 -> listOf(memory, room).forEach { s ->
                        val run = s.begin()
                        deltas.forEach { (source, delta) -> s.stage(run, source, delta) }
                        // Every source but the first starts over, and is then read completely.
                        deltas.drop(1).forEach { (source, _) -> s.unstage(run, source) }
                        deltas.drop(1).forEach { (source, delta) -> s.stage(run, source, delta) }
                        s.publish(run, states, LedgerDelta(entries, gone))
                    }

                    else -> memory.publishAll(states, LedgerDelta(entries, gone), *deltas.toTypedArray())
                        .let { it is Publication.Published } shouldBe
                        room.publishAll(states, LedgerDelta(entries, gone), *deltas.toTypedArray())
                            .let { it is Publication.Published }
                }
                room.view(sources) shouldBe memory.view(sources)
            }
        }
    }

    @Test
    fun `T08 a run another one cleared away can't publish, even while nobody else has`(): Unit = runBlocking {
        store.publishAll(listOf(state(walk)), LedgerDelta(), walk to SourceDelta(listOf(file(1)), emptyList()))
        val before = store.view()
        val late = store.begin()
        store.stage(late, walk, SourceDelta(listOf(file(2)), emptyList()))
        val next = store.begin()
        // Half of the late run is gone: publishing the rest would be wrong although the revision is still the same.
        store.stage(late, walk, SourceDelta(listOf(file(3)), emptyList()))
        store.publish(late, listOf(state(walk, 2)), LedgerDelta()) shouldBe Publication.Superseded
        store.view() shouldBe before
        store.publish(next, listOf(state(walk, 3)), LedgerDelta()) shouldBe Publication.Published(2)
    }

    @Test
    fun `P2 a favourite flag is only answered by a source that can be read, and a yes wins`(): Unit = runBlocking {
        val card = SourceId.media("1234-abcd")
        val onCard = row(7).copy(path = "/storage/1234-ABCD/DCIM/7.jpg")
        val unknown = file(2).copy(isFavorite = null)
        val both = row(1, favourite = true).copy(path = file(3).path)
        val asked = listOf(file(1).path, unknown.path, file(3).path, row(5).path, onCard.path, "/storage/never-seen")
        store.favourites(asked) shouldBe emptyMap()
        store.publishAll(
            listOf(state(media), state(card), state(walk)),
            LedgerDelta(),
            media to SourceDelta(listOf(row(5), both), emptyList()),
            card to SourceDelta(listOf(onCard), emptyList()),
            walk to SourceDelta(listOf(file(1), unknown, file(3)), emptyList()),
        )
        val known = mapOf(file(1).path to false, file(3).path to true, row(5).path to false)
        store.favourites(asked) shouldBe known + (onCard.path to false)
        store.publishAll(listOf(state(media), state(card).copy(available = false), state(walk)))
        store.favourites(asked) shouldBe known
        store.favourites((1..600).map { file(it).path }).size shouldBe 2
    }

    @Test
    fun `P2 a folder nobody can read any more answers nothing, unless another source sees it (PR 82)`(): Unit =
        runBlocking {
            val both = row(1).copy(path = file(2).path)
            store.publishAll(
                listOf(state(media), state(walk)),
                LedgerDelta(),
                media to SourceDelta(listOf(both), emptyList()),
                walk to SourceDelta(listOf(file(1), file(2)), emptyList()),
            )
            val asked = listOf(file(1).path, file(2).path)
            store.favourites(asked).keys shouldBe asked.toSet()
            val hole = file(1).path.substringBeforeLast('/')
            store.publishAll(listOf(state(media), state(walk).copy(holes = listOf(hole))))
            store.favourites(asked) shouldBe mapOf(file(2).path to false)
        }

    @Test
    fun `decisions belong to the user and survive every publication`(): Unit = runBlocking {
        val decisions = ReviewDecisions(db)
        val keep = ReviewDecision(file(1).path, ContentVersion(1, 1, 1), ReviewDecision.Kind.KEEP, 100)
        val later = ReviewDecision(file(2).path, ContentVersion(2, 2), ReviewDecision.Kind.LATER, 100, 200)
        decisions.put(listOf(keep, later))
        store.publishAll(listOf(state(walk)), LedgerDelta(listOf(entry(1))))
        store.publishAll(listOf(state(walk)), LedgerDelta(removed = listOf(entry(1).path)))
        decisions.all() shouldBe mapOf(keep.path to keep, later.path to later)
        store.publishAll(listOf(state(walk)), LedgerDelta(listOf(entry(1))))
        decisions.forgetOld(before = 101)
        decisions.all() shouldBe mapOf(keep.path to keep)
        decisions.remove(listOf(keep.path))
        decisions.all() shouldBe emptyMap()
    }

    @Test
    fun `a reminder is kept as long as any source still knows its file`(): Unit = runBlocking {
        val decisions = ReviewDecisions(db)

        fun later(path: String) = ReviewDecision(path, ContentVersion(1, 1), ReviewDecision.Kind.LATER, 100, 200)
        val photo = later(row(1).path)
        val walked = later(file(2).path)
        val gone = later("/storage/emulated/0/DCIM/gone.jpg")
        decisions.put(listOf(photo, walked, gone))
        store.publishAll(
            listOf(state(media), state(walk)),
            LedgerDelta(),
            media to SourceDelta(listOf(row(1)), emptyList()),
            walk to SourceDelta(listOf(file(2)), emptyList()),
        )
        decisions.forgetOld(before = 100)
        decisions.all().size shouldBe 3
        decisions.forgetOld(before = 101)
        decisions.all().keys shouldBe setOf(photo.path, walked.path)
        store.publishAll(
            listOf(state(media), state(walk)),
            LedgerDelta(),
            media to SourceDelta(emptyList(), listOf("1")),
        )
        decisions.forgetOld(before = 101)
        decisions.all().keys shouldBe setOf(walked.path)
    }
}
