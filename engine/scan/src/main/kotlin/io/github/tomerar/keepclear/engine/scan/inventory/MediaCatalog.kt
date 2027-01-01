// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.engine.scan.inventory

import io.github.tomerar.keepclear.engine.scan.MediaRow

/**
 * MediaStore as the incremental engine needs it (port; `core:storage-media` implements it). Every list is one page in
 * the order that is documented on it. A call that got no answer throws; it never returns an empty page instead.
 */
interface MediaCatalog {
    /** The mounted volumes by their concrete names, never the merged "external" view. */
    suspend fun volumes(): List<String>

    suspend fun mark(volume: String): MediaMark

    /** Up to [limit] rows with id > [afterId], in id order. */
    suspend fun rows(volume: String, afterId: Long, limit: Int): List<MediaRow>

    /** Up to [limit] rows after [after] with generation ≤ [through], ordered by generation and then id. */
    suspend fun changes(volume: String, after: ChangeKey, through: Long, limit: Int): List<MediaRow>

    /** Up to [limit] ids (with their generation) after [afterId], in id order: what exists, and nothing else. */
    suspend fun members(volume: String, afterId: Long, limit: Int): List<MediaMember>
}

/** MediaStore's version and newest generation of one volume at one moment. */
data class MediaMark(val version: String, val generation: Long)

/** A position in the change list: rows of one generation are told apart by id. */
data class ChangeKey(val generation: Long, val id: Long) : Comparable<ChangeKey> {
    override fun compareTo(other: ChangeKey): Int = compareValuesBy(this, other, { it.generation }, { it.id })

    companion object {
        /** Before the first row of the generation after [generation]. */
        fun after(generation: Long) = ChangeKey(generation, Long.MAX_VALUE)
    }
}

data class MediaMember(val id: Long, val generation: Long)
