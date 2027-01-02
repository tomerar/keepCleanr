// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.engine.scan

import io.github.tomerar.keepclear.core.storage.KPath

/** Where an item was seen. Stored by name (MIG-2). */
enum class Source { FILE_WALK, MEDIA_STORE }

/** One file seen by a scan (design.md §3.2). Directories are not items; they're implied by paths. */
data class ScanItem(
    val ref: KPath,
    /** Absolute path for display and rule matching. */
    val path: String,
    val size: Long,
    val mtimeMillis: Long,
    val identity: String? = null,
    val mime: String? = null,
    val mediaId: Long? = null,
    val isFavorite: Boolean = false,
    /** Already in a MediaStore trash (another app's "Recently deleted"). */
    val isTrashed: Boolean = false,
    val source: Source = Source.FILE_WALK,
    /**
     * False when MediaStore couldn't answer in this scan, so nobody knows whether the file is a favourite. The
     * classifier then treats it like one (never ready to clean), instead of trusting a flag that was never read.
     */
    val flagsKnown: Boolean = true,
    /** The volume of the MediaStore row [mediaId]; a row's number alone doesn't say which storage it is on. */
    val mediaVolume: String? = null,
) {
    /**
     * This file's MediaStore row, however the file was found; null when MediaStore doesn't know it. For a walked file
     * it is another way to read and look at it, never what an action works on: that is [ref].
     */
    val mediaRef: KPath.Media?
        get() = ref as? KPath.Media ?: mediaVolume?.let { volume -> mediaId?.let { KPath.Media(volume, it) } }
}

/** A MediaStore row (port implemented by `core:storage-media` on Android). */
data class MediaRow(
    val id: Long,
    val volume: String,
    val path: String,
    val size: Long,
    val mtimeMillis: Long,
    val mime: String?,
    val isFavorite: Boolean,
    val isTrashed: Boolean,
    val generation: Long,
)

/**
 * Reads MediaStore. [sinceGeneration] enables incremental queries (SCAN-5). An empty list means "nothing there"; a
 * source that couldn't be read throws ([MediaUnavailableException]) and never answers with an empty list.
 */
fun interface MediaSource {
    suspend fun query(sinceGeneration: Long?): List<MediaRow>
}

/** MediaStore gave no answer (no cursor, a dead provider, access taken back). Says nothing about what is stored. */
class MediaUnavailableException(message: String, cause: Throwable? = null) : Exception(message, cause)

sealed interface ScanEvent {
    data class Batch(val items: List<ScanItem>) : ScanEvent

    data class Progress(val directories: Int, val files: Int, val bytes: Long) : ScanEvent

    /**
     * A directory or file that couldn't be read; never classified (E-STO-6). [gone] when it was deleted since its
     * parent was listed: then nothing is unknown about it.
     */
    data class Unreadable(val path: String, val reason: String, val gone: Boolean = false) : ScanEvent

    /**
     * The walk of [root] reached its end: every file under it was in a batch, except below folders reported as
     * [Unreadable]. A root that was lost or given up never gets this, so nothing may be concluded from its silence.
     */
    data class RootWalked(val root: String) : ScanEvent

    /**
     * MediaStore couldn't be read: its rows are missing from this scan and walked files have no favourite or trash
     * flags ([ScanItem.flagsKnown]). [reason] names the failure, never a file.
     */
    data class MediaUnavailable(val reason: String) : ScanEvent

    /** Volume went away mid-scan (E-STO-1): its items are missing from this scan. */
    data class VolumeLost(val root: String) : ScanEvent

    /** The refresh was compared with and saved to the inventory (ADR 0016); comes right before [Done]. */
    data class Refreshed(val report: io.github.tomerar.keepclear.engine.scan.inventory.RefreshReport) : ScanEvent

    /**
     * Terminal event. [complete] is false when access was lost (E-PERM-1); results so far must be
     * shown as incomplete.
     */
    data class Done(
        val complete: Boolean,
        val files: Int,
        val bytes: Long,
        val skippedSymlinks: Int,
        val skippedRestricted: List<String>,
        val maxGeneration: Long?,
    ) : ScanEvent
}
