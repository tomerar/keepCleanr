// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.engine.scan.inventory

import io.github.tomerar.keepclear.engine.scan.MediaRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Receives how a volume differs from what was published, while it is read: a first reading is as big as the library,
 * and nobody has to hold it as a list of differences too.
 */
interface MediaChanges {
    /** [new] of the rows in [delta] weren't known. */
    suspend fun add(delta: SourceDelta, new: Int)

    /** The reading starts from the beginning again: everything that was added so far is void. */
    suspend fun startOver()

    /** For a reading that only compares and saves nothing. */
    object Ignored : MediaChanges {
        override suspend fun add(delta: SourceDelta, new: Int) = Unit

        override suspend fun startOver() = Unit
    }
}

/** One volume after a refresh. */
sealed interface MediaReading {
    val volume: String

    /**
     * Everything the volume holds ([rows], in ascending id order). [mark] was taken before the first row was read:
     * changes after it belong to the next refresh.
     */
    data class Read(
        override val volume: String,
        val rows: List<MediaRow>,
        val mark: MediaMark,
        /** Null when only the changes were read. */
        val full: FullReason?,
        /** Complete rows that crossed the provider boundary. */
        val rowsRead: Int,
        /** Ids read to learn what still exists. */
        val membersRead: Int,
    ) : MediaReading

    /** No trustworthy answer: nothing is known about this volume, and nothing of it may be dropped. */
    data class Failed(override val volume: String, val reason: String) : MediaReading
}

/**
 * Reads one MediaStore volume, incrementally when the published checkpoint can be trusted (ADR 0016).
 *
 * 1. The mark (version V, generation H) is taken before anything is read.
 * 2. A trusted checkpoint L ≤ H reads the rows with L < generation ≤ H, and then only the ids of what exists:
 *    MediaStore has no record of a deletion, so absence is learned from the ids, never from the change list.
 * 3. An id that is neither known nor in the changes, or a known row whose generation moved without appearing in
 *    them, means the change list can't be trusted: the volume is read in full in the same refresh.
 * 4. The version is read again at the end. A volume that was rebuilt meanwhile is read once more, then given up.
 *
 * Pages must move strictly forward. A provider that ignores the order or the bounds is reported as failed.
 *
 * Ids ascend in every list, so what was published and what is there now are compared side by side, like a zip (S9):
 * the rows themselves are the only thing as big as the library, and a row that didn't change is held once.
 */
class MediaReader(private val catalog: MediaCatalog, private val pageSize: Int = PAGE) {
    /** [known] is what was published, in ascending id order. After [MediaReading.Failed] what went to [changes] is void. */
    suspend fun read(
        volume: String,
        state: SourceState?,
        scope: AccessScope,
        known: List<MediaRow>,
        changes: MediaChanges,
    ): MediaReading = try {
        readOnce(volume, state, scope, known, changes)
            ?: readOnce(volume, null, scope, known, changes, FullReason.VERSION_CHANGED)
            ?: MediaReading.Failed(volume, "changed while it was read")
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // Only the kind of failure: a provider's message can name a file.
        MediaReading.Failed(volume, e.javaClass.simpleName)
    }

    /** Null when the volume was rebuilt while it was read. */
    private suspend fun readOnce(
        volume: String,
        state: SourceState?,
        scope: AccessScope,
        known: List<MediaRow>,
        changes: MediaChanges,
        forced: FullReason? = null,
    ): MediaReading.Read? {
        val mark = catalog.mark(volume)
        val reason = forced ?: fullReason(state, scope, mark)
        val read = if (reason == null) {
            changed(volume, checkNotNull(state?.generation), mark, known, changes)
                ?: all(volume, mark, known, changes, FullReason.INCONSISTENT)
        } else {
            all(volume, mark, known, changes, reason)
        }
        if (catalog.mark(volume).version == mark.version) return read
        changes.startOver()
        return null
    }

    private fun fullReason(state: SourceState?, scope: AccessScope, mark: MediaMark): FullReason? = when {
        scope.media == AccessScope.Media.SELECTED -> FullReason.SELECTED_ACCESS
        state?.lastFullAt == null || state.generation == null -> FullReason.FIRST_TIME
        state.scope != scope.tag -> FullReason.SCOPE_CHANGED
        state.version != mark.version -> FullReason.VERSION_CHANGED
        mark.generation < state.generation -> FullReason.GENERATION_WENT_BACK
        else -> null
    }

    /** Walks along the published rows while ids arrive in ascending order, and collects what differs. */
    private class Comparison(private val known: List<MediaRow>) {
        private var next = 0
        private val upserts = ArrayList<InventoryRow>()
        private val removed = ArrayList<String>()
        private var new = 0

        /** The published row with [id]. The ones it passes on the way don't exist any more. */
        fun known(id: Long): MediaRow? {
            while (next < known.size && known[next].id < id) removed += known[next++].id.toString()
            return if (next < known.size && known[next].id == id) known[next++] else null
        }

        /** What is there now under the id of [was]; the published object itself when nothing changed. */
        fun current(row: MediaRow, was: MediaRow?): MediaRow {
            if (row == was) return was
            upserts += InventoryRow.of(row)
            if (was == null) new++
            return row
        }

        fun finish() {
            while (next < known.size) removed += known[next++].id.toString()
        }

        suspend fun moveTo(changes: MediaChanges) {
            if (upserts.isEmpty() && removed.isEmpty()) return
            changes.add(SourceDelta(upserts.toList(), removed.toList()), new)
            upserts.clear()
            removed.clear()
            new = 0
        }
    }

    private suspend fun all(
        volume: String,
        mark: MediaMark,
        known: List<MediaRow>,
        changes: MediaChanges,
        reason: FullReason,
    ): MediaReading.Read {
        val rows = ArrayList<MediaRow>(known.size)
        val comparison = Comparison(known)
        var after = Long.MIN_VALUE
        while (true) {
            currentCoroutineContext().ensureActive()
            val page = catalog.rows(volume, after, pageSize)
            if (page.isEmpty()) break
            for (row in page) {
                if (row.id <= after) throw CatalogOrderException()
                after = row.id
                rows += comparison.current(row, comparison.known(row.id))
            }
            comparison.moveTo(changes)
        }
        comparison.finish()
        comparison.moveTo(changes)
        return MediaReading.Read(volume, rows, mark, reason, rows.size, 0)
    }

    /** Null when the change list and the ids don't add up; nothing has gone to [changes] then. */
    private suspend fun changed(
        volume: String,
        from: Long,
        mark: MediaMark,
        known: List<MediaRow>,
        changes: MediaChanges,
    ): MediaReading.Read? {
        val changed = HashMap<Long, MediaRow>()
        var rowsRead = 0
        var after = ChangeKey.after(from)
        while (from < mark.generation) {
            currentCoroutineContext().ensureActive()
            val page = catalog.changes(volume, after, mark.generation, pageSize)
            if (page.isEmpty()) break
            rowsRead += page.size
            for (row in page) {
                val key = ChangeKey(row.generation, row.id)
                if (key <= after || row.generation > mark.generation) throw CatalogOrderException()
                after = key
                changed[row.id] = row
            }
        }

        val rows = ArrayList<MediaRow>(known.size)
        val comparison = Comparison(known)
        var membersRead = 0
        var afterId = Long.MIN_VALUE
        while (true) {
            currentCoroutineContext().ensureActive()
            val page = catalog.members(volume, afterId, pageSize * MEMBERS_PER_ROW)
            if (page.isEmpty()) break
            membersRead += page.size
            for (member in page) {
                if (member.id <= afterId) throw CatalogOrderException()
                afterId = member.id
                val was = comparison.known(member.id)
                val row = changed[member.id] ?: was
                when {
                    // Newer than the mark: an unknown row belongs to the next refresh, a known one is shown as it
                    // was last read until then.
                    member.generation > mark.generation -> if (row == null) continue

                    row == null || row.generation != member.generation -> return null
                }
                rows += comparison.current(checkNotNull(row), was)
            }
        }
        comparison.finish()
        comparison.moveTo(changes)
        return MediaReading.Read(volume, rows, mark, null, rowsRead, membersRead)
    }

    /**
     * True when [volume] still holds exactly [rows] (ascending ids, as read) by id: "Selected photos" gives no other
     * sign of a change.
     */
    suspend fun sameMembers(volume: String, rows: List<MediaRow>): Boolean = try {
        var same = 0
        var after = Long.MIN_VALUE
        while (true) {
            val page = catalog.members(volume, after, pageSize * MEMBERS_PER_ROW)
            if (page.isEmpty()) break
            for (member in page) {
                if (same == rows.size || rows[same].id != member.id) return false
                same++
            }
            after = page.last().id
        }
        same == rows.size
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }

    /** The provider didn't keep the order or the bounds it was asked for. */
    private class CatalogOrderException : IllegalStateException("catalog order")

    companion object {
        const val PAGE = 1_000

        /** An id and a generation are far smaller than a row, so their pages are longer. */
        private const val MEMBERS_PER_ROW = 8
    }
}
