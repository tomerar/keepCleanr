// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.core.storage.media

import android.content.ContentResolver
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.OperationCanceledException
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns
import io.github.tomerar.keepclear.engine.scan.MediaRow
import io.github.tomerar.keepclear.engine.scan.MediaUnavailableException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What every MediaStore reading has in common, so both readers see the same rows and read them the same way. */
internal object MediaQueries {
    val ROW = arrayOf(
        MediaColumns._ID,
        MediaColumns.VOLUME_NAME,
        MediaColumns.DATA,
        MediaColumns.SIZE,
        MediaColumns.DATE_MODIFIED,
        MediaColumns.MIME_TYPE,
        MediaColumns.IS_FAVORITE,
        MediaColumns.IS_TRASHED,
        MediaColumns.GENERATION_MODIFIED,
    )

    /** Rows in another app's "Recently deleted" are read too (SAFE-8); files still being written are not. */
    fun args(
        selection: String? = null,
        selectionArgs: Array<String>? = null,
        order: String? = null,
        limit: Int? = null,
    ) =
        Bundle().apply {
            putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
            putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_EXCLUDE)
            selection?.let { putString(ContentResolver.QUERY_ARG_SQL_SELECTION, it) }
            selectionArgs?.let { putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, it) }
            order?.let { putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, it) }
            limit?.let { putString(ContentResolver.QUERY_ARG_SQL_LIMIT, it.toString()) }
        }

    /**
     * Runs one query off the main thread and reads every row with [read]. Cancelling the coroutine also stops a
     * provider that is still working on its answer. No cursor is a failure, never an empty answer.
     */
    suspend fun <T : Any> list(
        resolver: ContentResolver,
        uri: Uri,
        projection: Array<String>,
        args: Bundle,
        read: (Cursor) -> ((Cursor) -> T?),
    ): List<T> = withContext(Dispatchers.IO) {
        val signal = CancellationSignal()
        val stop = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                signal.cancel()
            }
        }
        try {
            val cursor = resolver.query(uri, projection, args, signal)
                ?: throw MediaUnavailableException("MediaStore returned no cursor")
            cursor.use { c ->
                val row = read(c)
                buildList {
                    while (c.moveToNext()) {
                        ensureActive()
                        row(c)?.let { add(it) }
                    }
                }
            }
        } catch (e: OperationCanceledException) {
            ensureActive()
            throw MediaUnavailableException("MediaStore gave up", e)
        } finally {
            stop.cancel()
        }
    }

    /** Reads a [MediaRow]; null for a row without a path. */
    fun rows(c: Cursor): (Cursor) -> MediaRow? {
        val id = c.getColumnIndexOrThrow(MediaColumns._ID)
        val volume = c.getColumnIndexOrThrow(MediaColumns.VOLUME_NAME)
        val data = c.getColumnIndexOrThrow(MediaColumns.DATA)
        val size = c.getColumnIndexOrThrow(MediaColumns.SIZE)
        val modified = c.getColumnIndexOrThrow(MediaColumns.DATE_MODIFIED)
        val mime = c.getColumnIndexOrThrow(MediaColumns.MIME_TYPE)
        val favorite = c.getColumnIndexOrThrow(MediaColumns.IS_FAVORITE)
        val trashed = c.getColumnIndexOrThrow(MediaColumns.IS_TRASHED)
        val generation = c.getColumnIndexOrThrow(MediaColumns.GENERATION_MODIFIED)
        // A cursor makes a new text for every cell; these two are the same few words in every row.
        val words = HashMap<String, String>()

        fun shared(word: String?) = word?.let { words.getOrPut(it) { it } }
        return { row ->
            row.getString(data)?.let { path ->
                MediaRow(
                    id = row.getLong(id),
                    volume = shared(row.getString(volume)) ?: MediaStore.VOLUME_EXTERNAL_PRIMARY,
                    path = path,
                    size = row.getLong(size),
                    mtimeMillis = row.getLong(modified) * 1000,
                    mime = shared(row.getString(mime)),
                    isFavorite = row.getInt(favorite) == 1,
                    isTrashed = row.getInt(trashed) == 1,
                    generation = row.getLong(generation),
                )
            }
        }
    }
}
