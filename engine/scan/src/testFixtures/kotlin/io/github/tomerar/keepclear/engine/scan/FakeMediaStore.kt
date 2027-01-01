// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.engine.scan

/**
 * An in-memory MediaStore with Android's documented rules (API 30+): ids are unique only inside one volume, every
 * insert or update takes the next generation of its own volume, a deletion leaves no trace, and a rebuilt volume gets
 * a new version and starts its generations again.
 *
 * It is also the independent oracle of the refresh tests (maintenance plan, "Oracle"): [truth] comes only from the
 * explicit operations below, never from KeepClear's own diff or merge code. Every row handed to a reader is counted.
 */
class FakeMediaStore(vararg names: String = arrayOf("external_primary")) : MediaSource {
    class Volume(val name: String) {
        var version = "v1"
        var generation = 0L
        val rows = sortedMapOf<Long, MediaRow>()
    }

    private val volumes = names.associateWith { Volume(it) }.toMutableMap()

    /** Rows handed to a reader since the last [resetCounters]. */
    var rowsRead = 0
        private set

    /** Queries answered (or refused) since the last [resetCounters]. */
    var queries = 0
        private set

    /** Makes the next query throw, as a null cursor, a dead provider or a taken-back permission does. */
    var failure: (() -> Exception)? = null

    fun volume(name: String = "external_primary"): Volume = volumes.getValue(name)

    fun resetCounters() {
        rowsRead = 0
        queries = 0
    }

    fun put(
        id: Long,
        path: String,
        size: Long = id,
        mtime: Long = 1_000,
        volume: String = "external_primary",
        favorite: Boolean = false,
        trashed: Boolean = false,
        mime: String? = null,
    ): MediaRow {
        val v = volume(volume)
        val row = MediaRow(id, volume, path, size, mtime, mime, favorite, trashed, ++v.generation)
        v.rows[id] = row
        return row
    }

    /** Changes a row in place; Android gives it the volume's next generation. */
    fun update(id: Long, volume: String = "external_primary", change: (MediaRow) -> MediaRow): MediaRow {
        val v = volume(volume)
        val row = change(v.rows.getValue(id)).copy(id = id, volume = volume, generation = ++v.generation)
        v.rows[id] = row
        return row
    }

    /** Deletes a row: no generation, no tombstone. */
    fun delete(id: Long, volume: String = "external_primary") {
        checkNotNull(volume(volume).rows.remove(id))
    }

    /** Android rebuilt its index of [volume]: a new version, and generations that start again at [generation]. */
    fun rebuild(volume: String, generation: Long = 1) {
        val v = volume(volume)
        v.version += "+"
        v.generation = generation
        v.rows.replaceAll { _, row -> row.copy(generation = generation) }
    }

    /** What really is in the store now. */
    fun truth(): List<MediaRow> = volumes.values.flatMap { it.rows.values }

    override suspend fun query(sinceGeneration: Long?): List<MediaRow> {
        queries++
        failure?.let { throw it() }
        return truth().filter { sinceGeneration == null || it.generation > sinceGeneration }
            .also { rowsRead += it.size }
    }
}
