// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.engine.scan.inventory

import io.github.tomerar.keepclear.engine.scan.MediaRow

/**
 * One place rows are read from (ADR 0016). Each has its own checkpoint, and only a complete reading of a source may
 * say that something in that source is gone. The same file can be a member of several sources.
 */
data class SourceId(val kind: Kind, val name: String) {
    /** Stored by [tag] (MIG-2): never rename one. */
    enum class Kind(val tag: String) {
        /** One concrete MediaStore volume. */
        MEDIA("media"),

        /** One folder tree read by path. */
        WALK("walk"),
    }

    val key: String get() = "${kind.tag}:$name"

    companion object {
        fun media(volume: String) = SourceId(Kind.MEDIA, volume)

        fun walk(root: String) = SourceId(Kind.WALK, root)

        fun parse(key: String): SourceId? {
            val kind = Kind.entries.firstOrNull { key.startsWith("${it.tag}:") } ?: return null
            return SourceId(kind, key.substring(kind.tag.length + 1))
        }
    }
}

/**
 * One member of a source: what was last observed there. [key] is the MediaStore id or the path; never a fact about
 * any other source. A walk can't see MediaStore's flags: a walked row carries what the same refresh learned about its
 * path from MediaStore, and [isFavorite] is null while nobody could say (owner decision P2: unknown is not "no").
 */
data class InventoryRow(
    val key: String,
    val path: String,
    val size: Long,
    val mtimeMillis: Long,
    val identity: String? = null,
    val mime: String? = null,
    val isFavorite: Boolean? = false,
    val isTrashed: Boolean = false,
    val generation: Long? = null,
) {
    fun toMedia(volume: String) =
        MediaRow(key.toLong(), volume, path, size, mtimeMillis, mime, isFavorite == true, isTrashed, generation ?: 0)

    companion object {
        fun of(row: MediaRow) = InventoryRow(
            key = row.id.toString(),
            path = row.path,
            size = row.size,
            mtimeMillis = row.mtimeMillis,
            mime = row.mime,
            isFavorite = row.isFavorite,
            isTrashed = row.isTrashed,
            generation = row.generation,
        )
    }
}

/**
 * The published checkpoint of one source. [scope] names the access it was read with and is only a hint for throwing
 * the checkpoint away: it never proves that access still exists. A source that isn't [available] keeps its rows, and
 * nobody sees them.
 */
data class SourceState(
    val source: SourceId,
    val scope: String,
    /** MediaStore's version of the volume; null for a walk. */
    val version: String? = null,
    /** Every change up to this generation has been read; null for a walk. */
    val generation: Long? = null,
    /** When the whole source was last read, except its [holes]; null until that happened once in this [scope]. */
    val lastFullAt: Long? = null,
    val available: Boolean = true,
    /** When the source stopped being available; null while it is. */
    val unavailableSince: Long? = null,
    /** Folders of a walk nobody could read this time: rows under them are kept, and hidden. */
    val holes: List<String> = emptyList(),
) {
    /** True when [path] of this source may be shown. */
    fun shows(path: String): Boolean = available && holes.none { path == it || path.startsWith("$it/") }
}

/** What KeepClear may read right now. [tag] changes whenever the answer changes. */
data class AccessScope(
    val tag: String,
    val media: Media,
) {
    enum class Media {
        NONE,

        /** Android 14+ "Selected photos": the selection can change without any other sign, so nothing is reused. */
        SELECTED,
        ALL,
    }
}

/** Why a source was read in full instead of only its changes. Stored nowhere; for reports and tests. */
enum class FullReason {
    FIRST_TIME,
    SCOPE_CHANGED,
    VERSION_CHANGED,
    GENERATION_WENT_BACK,
    SELECTED_ACCESS,

    /** The changes and the members disagreed, so the change list can't be trusted this time. */
    INCONSISTENT,
}

/** The result of comparing one source with what was published: only this is written. */
data class SourceDelta(val upserts: List<InventoryRow>, val removed: List<String>) {
    val isEmpty: Boolean get() = upserts.isEmpty() && removed.isEmpty()

    companion object {
        /** [current] is everything the source holds now (a complete reading). */
        fun between(known: Map<String, InventoryRow>, current: Map<String, InventoryRow>) = SourceDelta(
            upserts = current.values.filter { known[it.key] != it },
            removed = known.keys.filter { it !in current },
        )
    }
}
