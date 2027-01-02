// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.engine.scan.inventory

import io.github.tomerar.keepclear.engine.scan.ScanItem
import java.util.Locale

/**
 * Which content a path held when it was observed. A decision belongs to one version: when the file is replaced, the
 * user is asked again. MediaStore knows times in whole seconds and no inode, a walk knows both, so two observations
 * are the same version when size and second match and the inodes don't contradict each other.
 */
data class ContentVersion(val size: Long, val mtimeSeconds: Long, val inode: Long? = null) {
    fun sameAs(other: ContentVersion): Boolean = size == other.size && mtimeSeconds == other.mtimeSeconds &&
        (inode == null || other.inode == null || inode == other.inode)

    /** The same version with every detail either side knows. */
    fun mergedWith(other: ContentVersion): ContentVersion = copy(inode = other.inode ?: inode)

    companion object {
        private val INODE = Regex("""ino=(\d+)""")

        fun of(item: ScanItem) = ContentVersion(
            size = item.size,
            mtimeSeconds = Math.floorDiv(item.mtimeMillis, 1_000L),
            inode = if (stableInodes(item.path)) inode(item.identity) else null,
        )

        /**
         * The device number in an identity can change at every restart, so only the inode is kept. Memory cards and
         * USB drives (FAT, exFAT) make inodes up at every mount: there, size and time are all there is.
         */
        private fun stableInodes(path: String) = path.startsWith("/storage/emulated/")

        private fun inode(identity: String?): Long? =
            identity?.let { INODE.find(it)?.groupValues?.get(1)?.toLongOrNull() }
    }
}

/** How a file came to the review. Stored by name (MIG-2). */
enum class Arrival {
    /** It was there when KeepClear first looked at its folder: browsable, never announced as new. */
    BASELINE,

    /** First seen by a later refresh. */
    NEW,

    /** Its content was replaced since it was first seen. */
    CHANGED,
}

/** What scans know about one file in the review area. Written only by a published refresh. */
data class ReviewEntry(
    val path: String,
    /** [SourceId.key] of the source that showed it last; only that source can say it is gone. */
    val source: String,
    val version: ContentVersion,
    val arrival: Arrival,
    val firstSeenAt: Long,
    val versionSeenAt: Long,
)

/**
 * What the user decided about one version of a file. Written only by the user's own tap, in its own table, so a
 * refresh can never overwrite it. It never protects a folder and never allows an action.
 */
data class ReviewDecision(
    val path: String,
    val version: ContentVersion,
    val kind: Kind,
    val decidedAt: Long,
    /** [Kind.LATER]: when the file comes back to the review. */
    val dueAt: Long? = null,
) {
    /** Stored by name (MIG-2). */
    enum class Kind { KEEP, LATER }
}

/** What one refresh changes in the ledger; published together with the rows and the checkpoint. */
data class LedgerDelta(val upserts: List<ReviewEntry> = emptyList(), val removed: List<String> = emptyList())

/** One file of the review area in this refresh. */
data class ReviewSighting(
    val path: String,
    val source: String,
    val version: ContentVersion,
    /** Its source was never read to the end before with this access, so "new" can't be claimed. */
    val baseline: Boolean,
)

/** The review clock (ADR 0016): scans only add evidence, and only a decision resolves a version. */
object ReviewLedger {
    /** [readToTheEnd] says whether a source could confirm in this refresh that a path is gone. */
    fun fold(
        known: Map<String, ReviewEntry>,
        seen: Collection<ReviewSighting>,
        readToTheEnd: (source: String, path: String) -> Boolean,
        now: Long,
    ): LedgerDelta {
        val upserts = mutableListOf<ReviewEntry>()
        val paths = HashSet<String>(seen.size)
        for (s in seen) {
            if (!paths.add(s.path)) continue
            val old = known[s.path]
            val next = when {
                old == null -> {
                    ReviewEntry(
                        s.path,
                        s.source,
                        s.version,
                        if (s.baseline) Arrival.BASELINE else Arrival.NEW,
                        now,
                        now,
                    )
                }

                old.version.sameAs(s.version) -> {
                    old.copy(source = s.source, version = old.version.mergedWith(s.version))
                }

                else -> {
                    old.copy(
                        source = s.source,
                        version = s.version,
                        arrival = Arrival.CHANGED,
                        versionSeenAt = now,
                    )
                }
            }
            if (next != old) upserts += next
        }
        val removed = known.values.filter { it.path !in paths && readToTheEnd(it.source, it.path) }.map { it.path }
        return LedgerDelta(upserts, removed)
    }

    /**
     * Whether [entry] waits for the user. Closing a screen or refreshing never resolves anything. A reminder whose
     * date was set by a clock that has since moved back is due now, never lost.
     */
    fun isPending(entry: ReviewEntry, decision: ReviewDecision?, now: Long): Boolean {
        val d = decision?.takeIf { it.version.sameAs(entry.version) }
            ?: return entry.arrival != Arrival.BASELINE
        return when (d.kind) {
            ReviewDecision.Kind.KEEP -> false
            ReviewDecision.Kind.LATER -> now >= (d.dueAt ?: 0) || now < d.decidedAt
        }
    }
}

/** The folders the review covers: Download on the phone and on cards. */
object ReviewArea {
    private val FOLDER = Regex("""^/storage/(emulated/\d+|[^/]+)/downloads?/.+""")

    /** Browsers and Android write a download under a temporary name first; it isn't a file to decide about yet. */
    private val UNFINISHED = listOf(".crdownload", ".part", ".partial", ".download", ".opdownload", ".tmp")

    private val NAMES = listOf("download/", "downloads/")

    fun contains(path: String): Boolean {
        if (!mayContain(path)) return false
        val lower = path.lowercase(Locale.ROOT)
        val name = lower.substringAfterLast('/')
        return FOLDER.matches(lower) && !name.startsWith(".pending-") && !name.startsWith(".trashed-") &&
            UNFINISHED.none { name.endsWith(it) }
    }

    /** Most files are elsewhere, and that can be told without making another text of every path on the phone (S9). */
    private fun mayContain(path: String): Boolean {
        if (!path.startsWith("/storage/", ignoreCase = true)) return false
        val folder = path.indexOf('/', "/storage/".length) + 1
        if (folder == 0) return false
        // Below "emulated" comes the user's number first.
        return downloadAt(path, folder) || downloadAt(path, path.indexOf('/', folder) + 1)
    }

    private fun downloadAt(path: String, at: Int) = NAMES.any { path.startsWith(it, at, ignoreCase = true) }
}
