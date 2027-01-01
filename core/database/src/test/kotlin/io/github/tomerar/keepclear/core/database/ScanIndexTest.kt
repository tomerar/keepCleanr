// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.core.database

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.engine.scan.ScanItem
import io.github.tomerar.keepclear.engine.scan.Source
import io.github.tomerar.keepclear.engine.scan.inventory.ContentVersion
import io.github.tomerar.keepclear.engine.scan.inventory.ReviewDecision
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ScanIndexTest {
    private val db = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext(),
        KeepClearDatabase::class.java,
    )
        .allowMainThreadQueries()
        .build()
    private val index = ScanIndex(db) { 1000L }

    @After
    fun close() = db.close()

    private fun item(path: String, size: Long = 1) = ScanItem(KPath.Local(path), path, size, 5, "i")

    @Test
    fun `round-trips local, media and saf refs`(): Unit = runBlocking {
        val run = index.startRun()
        val items = listOf(
            item("/storage/emulated/0/DCIM/תמונה.jpg"),
            ScanItem(
                KPath.Media("external_primary", 42),
                "/storage/emulated/0/DCIM/b.jpg",
                2,
                3,
                mediaId = 42,
                source = Source.MEDIA_STORE,
            ),
            ScanItem(KPath.Saf("content://tree/x", "primary:a:b"), "/storage/emulated/0/a/b", 3, 4),
        )
        index.write(run, items)
        index.finish(run, complete = true, files = 3, bytes = 6, generation = 9)
        index.previous().values.sortedBy { it.path } shouldBe items.sortedBy { it.path }
        index.lastGeneration() shouldBe 9
    }

    @Test
    fun `complete scan removes vanished items, incomplete scan keeps them`(): Unit = runBlocking {
        val first = index.startRun()
        index.write(first, listOf(item("/a"), item("/b")))
        index.finish(first, true, 2, 2, null)

        val partial = index.startRun()
        index.write(partial, listOf(item("/a", size = 9)))
        index.finish(partial, complete = false, files = 1, bytes = 9, generation = null)
        index.previous().keys shouldBe setOf("/a", "/b")

        val full = index.startRun()
        index.write(full, listOf(item("/a")))
        index.finish(full, complete = true, files = 1, bytes = 1, generation = null)
        index.previous().keys shouldBe setOf("/a")
    }

    @Test
    fun `favourites answer per path, in chunks, and leave out paths the scan doesn't know (P2)`(): Unit = runBlocking {
        val run = index.startRun()
        val items = (0 until 1_200).map { i ->
            val path = "/storage/emulated/0/DCIM/$i.jpg"
            ScanItem(KPath.Local(path), path, 1, 5, isFavorite = i % 7 == 0)
        }
        index.write(run, items)
        val asked = items.map { it.path } + "/storage/emulated/0/DCIM/unknown.jpg"
        val answer = index.favourites(asked)
        answer.size shouldBe 1_200
        answer.filterValues { it }.size shouldBe items.count { it.isFavorite }
        answer.containsKey("/storage/emulated/0/DCIM/unknown.jpg") shouldBe false
        answer["/storage/emulated/0/DCIM/7.jpg"] shouldBe true
        answer["/storage/emulated/0/DCIM/8.jpg"] shouldBe false
    }

    @Test
    fun `retiring the old index empties it and nothing else, and can be repeated (ADR 0016)`(): Unit = runBlocking {
        val run = index.startRun()
        index.write(run, listOf(item("/a"), item("/b").copy(isFavorite = true)))
        index.finish(run, true, 2, 2, 7)
        val decision = ReviewDecision("/a", ContentVersion(1, 1), ReviewDecision.Kind.KEEP, 100)
        ReviewDecisions(db).put(listOf(decision))
        repeat(2) {
            index.retire()
            index.previous() shouldBe emptyMap()
            index.lastGeneration() shouldBe null
            index.favourites(listOf("/a", "/b")) shouldBe emptyMap()
        }
        ReviewDecisions(db).all() shouldBe mapOf("/a" to decision)
    }
}
