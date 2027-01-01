// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.core.storage.media

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns
import io.github.tomerar.keepclear.engine.scan.MediaRow
import io.github.tomerar.keepclear.engine.scan.inventory.ChangeKey
import io.github.tomerar.keepclear.engine.scan.inventory.MediaCatalog
import io.github.tomerar.keepclear.engine.scan.inventory.MediaMark
import io.github.tomerar.keepclear.engine.scan.inventory.MediaMember
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * MediaStore one concrete volume at a time (ADR 0016). Read-only. Pages are bounded by values (keyset), never by an
 * offset, so rows that come and go between two pages can't shift the next one. Rows without a path are left out of
 * every list alike: they have nothing KeepClear could show or check.
 */
class MediaStoreCatalog(private val context: Context) : MediaCatalog {
    private val resolver = context.contentResolver

    override suspend fun volumes(): List<String> = withContext(Dispatchers.IO) {
        MediaStore.getExternalVolumeNames(context).sorted()
    }

    override suspend fun mark(volume: String): MediaMark = withContext(Dispatchers.IO) {
        MediaMark(MediaStore.getVersion(context, volume), MediaStore.getGeneration(context, volume))
    }

    override suspend fun rows(volume: String, afterId: Long, limit: Int): List<MediaRow> =
        rows(volume, "$ID > ? AND $HAS_PATH", arrayOf("$afterId"), ID, limit)

    override suspend fun changes(volume: String, after: ChangeKey, through: Long, limit: Int): List<MediaRow> = rows(
        volume,
        "$GENERATION <= ? AND ($GENERATION > ? OR ($GENERATION = ? AND $ID > ?)) AND $HAS_PATH",
        arrayOf("$through", "${after.generation}", "${after.generation}", "${after.id}"),
        "$GENERATION, $ID",
        limit,
    )

    override suspend fun members(volume: String, afterId: Long, limit: Int): List<MediaMember> = MediaQueries.list(
        resolver,
        files(volume),
        arrayOf(ID, GENERATION),
        MediaQueries.args("$ID > ? AND $HAS_PATH", arrayOf("$afterId"), ID, limit),
    ) { c ->
        val id = c.getColumnIndexOrThrow(ID)
        val generation = c.getColumnIndexOrThrow(GENERATION)
        ({ MediaMember(it.getLong(id), it.getLong(generation)) })
    }

    private suspend fun rows(volume: String, where: String, args: Array<String>, order: String, limit: Int) =
        MediaQueries.list(
            resolver,
            files(volume),
            MediaQueries.ROW,
            MediaQueries.args(where, args, order, limit),
            MediaQueries::rows,
        )

    private fun files(volume: String): Uri = MediaStore.Files.getContentUri(volume)

    private companion object {
        const val ID = MediaColumns._ID
        const val GENERATION = MediaColumns.GENERATION_MODIFIED
        const val HAS_PATH = "${MediaColumns.DATA} IS NOT NULL"
    }
}
