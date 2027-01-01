// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.core.storage.media

import android.app.Application
import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.OperationCanceledException
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import io.github.tomerar.keepclear.engine.scan.MediaUnavailableException
import io.github.tomerar.keepclear.engine.scan.inventory.ChangeKey
import io.github.tomerar.keepclear.engine.scan.inventory.MediaMember
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** ADR 0016: the SQL KeepClear sends, run by a real SQLite table behind a provider that keeps MediaStore's contract. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30, 36])
class MediaStoreCatalogTest {
    private class Provider : ContentProvider() {
        val db: SQLiteDatabase = SQLiteDatabase.create(null).apply {
            execSQL(
                "CREATE TABLE files (_id INTEGER PRIMARY KEY, volume_name TEXT, _data TEXT, _size INTEGER, " +
                    "date_modified INTEGER, mime_type TEXT, is_favorite INTEGER, is_trashed INTEGER, " +
                    "generation_modified INTEGER)",
            )
        }
        val asked = mutableListOf<Pair<Uri, Bundle>>()
        var hang: CountDownLatch? = null
        val cancelled = CountDownLatch(1)

        fun put(id: Long, generation: Long, path: String? = "/storage/emulated/0/$id.jpg") = db.execSQL(
            "INSERT INTO files VALUES (?, 'external_primary', ?, ?, 7, 'image/jpeg', ?, 0, ?)",
            arrayOf<Any?>(id, path, id * 10, id % 2, generation),
        )

        override fun onCreate() = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            queryArgs: Bundle?,
            cancellationSignal: CancellationSignal?,
        ): Cursor? {
            val args = queryArgs!!
            asked += uri to args
            hang?.let { started ->
                cancellationSignal!!.setOnCancelListener { cancelled.countDown() }
                started.countDown()
                check(cancelled.await(20, TimeUnit.SECONDS)) { "never cancelled" }
                throw OperationCanceledException()
            }
            return db.query(
                "files",
                projection,
                args.getString(ContentResolver.QUERY_ARG_SQL_SELECTION),
                args.getStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS),
                null,
                null,
                args.getString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER),
                args.getString(ContentResolver.QUERY_ARG_SQL_LIMIT),
            )
        }

        override fun query(u: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? =
            error("KeepClear asks with a Bundle")

        override fun getType(uri: Uri): String? = null

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0

        override fun update(uri: Uri, values: ContentValues?, s: String?, a: Array<out String>?) = 0
    }

    private val provider = Provider().also { ShadowContentResolver.registerProviderInternal("media", it) }
    private val catalog = MediaStoreCatalog(ApplicationProvider.getApplicationContext<Application>())
    private val volume = "external_primary"

    @Test
    fun `rows come in id order, page by page, from the concrete volume`(): Unit = runBlocking {
        listOf(5L, 1L, 9L, 3L).forEach { provider.put(it, generation = 10 - it) }
        provider.put(4, 1, path = null)
        val first = catalog.rows(volume, Long.MIN_VALUE, 2)
        assertEquals(listOf(1L, 3L), first.map { it.id })
        assertEquals(listOf(5L, 9L), catalog.rows(volume, 3, 2).map { it.id })
        assertEquals(emptyList<Any>(), catalog.rows(volume, 9, 2))
        first[0].run {
            assertEquals(
                listOf<Any?>("/storage/emulated/0/1.jpg", 10L, 7_000L, "image/jpeg", true, 9L),
                listOf(
                    path,
                    size,
                    mtimeMillis,
                    mime,
                    isFavorite,
                    generation,
                ),
            )
        }
        val (uri, args) = provider.asked.first()
        assertEquals("content://media/external_primary/file", uri.toString())
        assertEquals(MediaStore.MATCH_INCLUDE, args.getInt(MediaStore.QUERY_ARG_MATCH_TRASHED))
        assertEquals(MediaStore.MATCH_EXCLUDE, args.getInt(MediaStore.QUERY_ARG_MATCH_PENDING))
    }

    @Test
    fun `T12 changes of one generation are split between pages without a gap or a repeat`(): Unit = runBlocking {
        (1L..9).forEach { provider.put(it, generation = if (it <= 2) 4 else 5) }
        provider.put(20, 6)
        provider.put(21, 7)
        val seen = mutableListOf<Long>()
        var after = ChangeKey.after(4)
        while (true) {
            val page = catalog.changes(volume, after, through = 6, limit = 3)
            if (page.isEmpty()) break
            seen += page.map { it.id }
            after = page.last().let { ChangeKey(it.generation, it.id) }
        }
        assertEquals((3L..9).toList() + 20L, seen)
    }

    @Test
    fun `members are ids and generations only, without rows nobody can show`(): Unit = runBlocking {
        provider.put(1, 3)
        provider.put(2, 4, path = null)
        provider.put(3, 5)
        assertEquals(listOf(MediaMember(1, 3), MediaMember(3, 5)), catalog.members(volume, Long.MIN_VALUE, 10))
    }

    @Test
    fun `T13 cancelling stops a provider that is still working`(): Unit = runBlocking {
        val started = CountDownLatch(1)
        provider.hang = started
        val job = launch(Dispatchers.Default) { catalog.rows(volume, 0, 10) }
        assertTrue(started.await(20, TimeUnit.SECONDS))
        job.cancelAndJoin()
        assertEquals(0, provider.cancelled.count)
    }

    @Test
    fun `a provider that gives up by itself is a failure, not an empty page`() {
        provider.hang = CountDownLatch(1)
        provider.cancelled.countDown()
        assertThrows(MediaUnavailableException::class.java) { runBlocking { catalog.rows(volume, 0, 10) } }
    }
}
