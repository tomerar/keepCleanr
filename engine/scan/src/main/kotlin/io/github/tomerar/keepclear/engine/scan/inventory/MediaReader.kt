// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.engine.scan.inventory

import io.github.tomerar.keepclear.engine.scan.MediaRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** One volume after a refresh. */
sealed interface MediaReading {
    val volume: String

    /**
     * Everything the volume holds ([rows]) and how that differs from what was published ([delta]). [mark] was taken
     * before the first row was read: changes after it belong to the next refresh.
     */
    data class Read(
        override val volume: String,
        val rows: List<MediaRow>,
        val delta: SourceDelta,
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
 */
class MediaReader(private val catalog: MediaCatalog, private val pageSize: Int = PAGE) {
    suspend fun read(volume: String, state: SourceState?, scope: AccessScope, known: Map<String, InventoryRow>) = try {
        readOnce(volume, state, scope, known)
            ?: readOnce(volume, null, scope, known, FullReason.VERSION_CHANGED)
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
        known: Map<String, InventoryRow>,
        forced: FullReason? = null,
    ): MediaReading.Read? {
        val mark = catalog.mark(volume)
        val reason = forced ?: fullReason(state, scope, mark)
        val read = if (reason == null) {
            changes(volume, checkNotNull(state?.generation), mark, known)
                ?: all(volume, mark, known, FullReason.INCONSISTENT)
        } else {
            all(volume, mark, known, reason)
        }
        return read.takeIf { catalog.mark(volume).version == mark.version }
    }

    private fun fullReason(state: SourceState?, scope: AccessScope, mark: MediaMark): FullReason? = when {
        scope.media == AccessScope.Media.SELECTED -> FullReason.SELECTED_ACCESS
        state?.lastFullAt == null || state.generation == null -> FullReason.FIRST_TIME
        state.scope != scope.tag -> FullReason.SCOPE_CHANGED
        state.version != mark.version -> FullReason.VERSION_CHANGED
        mark.generation < state.generation -> FullReason.GENERATION_WENT_BACK
        else -> null
    }

    private suspend fun all(
        volume: String,
        mark: MediaMark,
        known: Map<String, InventoryRow>,
        reason: FullReason,
    ): MediaReading.Read {
        val rows = ArrayList<MediaRow>()
        var after = Long.MIN_VALUE
        while (true) {
            currentCoroutineContext().ensureActive()
            val page = catalog.rows(volume, after, pageSize)
            if (page.isEmpty()) break
            for (row in page) {
                if (row.id <= after) throw CatalogOrderException()
                after = row.id
                rows += row
            }
        }
        val current = rows.associate { it.id.toString() to InventoryRow.of(it) }
        return MediaReading.Read(volume, rows, SourceDelta.between(known, current), mark, reason, rows.size, 0)
    }

    /** Null when the change list and the ids don't add up. */
    private suspend fun changes(
        volume: String,
        from: Long,
        mark: MediaMark,
        known: Map<String, InventoryRow>,
    ): MediaReading.Read? {
        val changed = HashMap<String, InventoryRow>()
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
                changed[row.id.toString()] = InventoryRow.of(row)
            }
        }

        val rows = ArrayList<MediaRow>(known.size)
        val present = HashSet<String>(known.size)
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
                val key = member.id.toString()
                val row = changed[key] ?: known[key]
                when {
                    // Newer than the mark: an unknown row belongs to the next refresh, a known one is shown as it
                    // was last read until then.
                    member.generation > mark.generation -> if (row == null) continue

                    row == null || row.generation != member.generation -> return null
                }
                present += key
                rows += checkNotNull(row).toMedia(volume)
            }
        }
        val delta = SourceDelta(
            upserts = changed.values.filter { it.key in present && known[it.key] != it },
            removed = known.keys.filter { it !in present },
        )
        return MediaReading.Read(volume, rows, delta, mark, null, rowsRead, membersRead)
    }

    /** True when [volume] still holds exactly [rows] by id ("Selected photos" gives no other sign of a change). */
    suspend fun sameMembers(volume: String, rows: List<MediaRow>): Boolean = try {
        val now = HashSet<Long>(rows.size)
        var after = Long.MIN_VALUE
        while (true) {
            val page = catalog.members(volume, after, pageSize * MEMBERS_PER_ROW)
            if (page.isEmpty()) break
            if (page.last().id <= after) throw CatalogOrderException()
            after = page.last().id
            page.mapTo(now) { it.id }
        }
        now.size == rows.size && rows.all { it.id in now }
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
