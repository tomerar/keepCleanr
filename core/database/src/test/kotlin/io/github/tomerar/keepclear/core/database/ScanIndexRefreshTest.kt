// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.core.database

import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.engine.scan.ScanItem
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** SCAN-3/5 baseline. Only a full inventory may finish as complete. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ScanIndexRefreshTest {
    private val db = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext(),
        KeepClearDatabase::class.java,
    )
        .allowMainThreadQueries()
        .build()
    private val index = ScanIndex(db) { 1000L }
    private val baseline = (1..100).map { item(it) }

    @After
    fun close() = db.close()

    private fun item(id: Int): ScanItem {
        val path = "/storage/emulated/0/Download/$id.zip"
        return ScanItem(KPath.Local(path), path, id.toLong(), 5L, "file-$id")
    }

    private suspend fun full(items: List<ScanItem>, generation: Long) {
        val run = index.startRun()
        index.write(run, items)
        index.finish(run, true, items.size, items.sumOf { it.size }, generation)
    }

    @Test
    fun `one new row preserves a hundred existing rows across retry and full reconciliation`(): Unit = runBlocking {
        full(baseline, 10L)
        val extra = item(101)
        val expected = (baseline + extra).associateBy { it.path }
        repeat(2) {
            val run = index.startRun()
            index.write(run, listOf(extra))
            index.finish(run, false, 1, extra.size, 11L)
            index.previous() shouldBe expected
            index.lastGeneration() shouldBe 10L
        }
        full(baseline + extra, 11L)
        index.previous() shouldBe expected
        index.lastGeneration() shouldBe 11L
    }

    @Test
    fun `access loss keeps unseen rows and only a later full inventory reconciles absence`(): Unit = runBlocking {
        full(baseline, 10L)
        val changed = baseline.first().copy(identity = "replacement", isFavorite = true)
        val run = index.startRun()
        index.write(run, listOf(changed))
        index.finish(run, false, 1, changed.size, 12L)
        val retained = listOf(changed) + baseline.drop(1)
        index.previous() shouldBe retained.associateBy { it.path }
        index.lastGeneration() shouldBe 10L

        val reconciled = retained.dropLast(1)
        full(reconciled, 13L)
        index.previous() shouldBe reconciled.associateBy { it.path }
        index.lastGeneration() shouldBe 13L
    }

    @Test
    fun `cancelling an outer transaction rolls back both the staged rows and checkpoint`(): Unit = runBlocking {
        full(baseline, 10L)
        // Exercise the proposed atomic boundary explicitly. Standalone writes commit per batch.
        val failure = runCatching<Unit> {
            db.withTransaction<Unit> {
                full(listOf(item(101)), 11L)
                index.lastGeneration() shouldBe 11L
                throw CancellationException("interrupted before commit")
            }
        }.exceptionOrNull()
        (failure is CancellationException) shouldBe true
        index.previous() shouldBe baseline.associateBy { it.path }
        index.lastGeneration() shouldBe 10L
    }
}
