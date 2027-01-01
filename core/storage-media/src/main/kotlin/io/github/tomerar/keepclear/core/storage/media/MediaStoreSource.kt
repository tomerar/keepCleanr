// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.core.storage.media

import android.content.ContentResolver
import android.provider.MediaStore
import io.github.tomerar.keepclear.engine.scan.MediaRow
import io.github.tomerar.keepclear.engine.scan.MediaSource

/**
 * Reads MediaStore's Files collection on every external volume in one query, including rows already in a
 * MediaStore trash (another app's "Recently deleted", SAFE-8). Read-only. No cursor is a failure, never an empty
 * library. Home reads through [MediaStoreCatalog]; this is the reader it falls back to, and the independent one the
 * device check compares it with (ADR 0016).
 */
class MediaStoreSource(private val resolver: ContentResolver) : MediaSource {
    override suspend fun query(sinceGeneration: Long?): List<MediaRow> = MediaQueries.list(
        resolver,
        MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL),
        MediaQueries.ROW,
        if (sinceGeneration == null) {
            MediaQueries.args()
        } else {
            MediaQueries.args("${MediaStore.MediaColumns.GENERATION_MODIFIED} > ?", arrayOf("$sinceGeneration"))
        },
        MediaQueries::rows,
    )
}
