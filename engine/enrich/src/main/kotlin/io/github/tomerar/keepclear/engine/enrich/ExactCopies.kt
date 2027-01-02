// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.engine.enrich

import io.github.tomerar.keepclear.core.hash.Sha256
import io.github.tomerar.keepclear.core.model.Category
import io.github.tomerar.keepclear.core.safety.CanonicalPath
import io.github.tomerar.keepclear.core.safety.Witness
import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.core.storage.StorageGateway
import io.github.tomerar.keepclear.core.storage.Streams.readUpTo
import io.github.tomerar.keepclear.core.storage.Streams.skipFully
import io.github.tomerar.keepclear.engine.classify.AppContent
import io.github.tomerar.keepclear.engine.classify.ClassifiedItem
import io.github.tomerar.keepclear.engine.classify.FileType
import io.github.tomerar.keepclear.engine.classify.Total
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.CancellationException

/** Why a copy is never offered for removal. It can still be the one that stays. */
enum class Stays {
    /** A memory (MOVE): it leaves the phone only after a checked backup. */
    MEMORY,
    FAVOURITE,

    /** Nobody knows whether it is a favourite, or the file has a second name and removing one frees nothing. */
    NOT_SURE,
}

/** One file with the same content as others. */
data class ExactCopy(val item: ClassifiedItem, val stays: Stays? = null) {
    val path: String get() = item.item.path
}

/** Files that were read to their end and hold the same bytes. */
data class CopyGroup(val sha256: String, val size: Long, val copies: List<ExactCopy>) {
    /**
     * What removing every copy that can go would take away, with one left: three files of 500 MB are at most 1 GB. A
     * possibility, never space that was freed.
     */
    val extra: Total
        get() {
            val files = minOf(copies.count { it.stays == null }, copies.size - 1)
            return Total(files, files * size)
        }

    /** Whether [path] can join [chosen]: it isn't one that stays, and another copy is left. */
    fun canChoose(path: String, chosen: Set<String>): Boolean {
        val copy = copies.firstOrNull { it.path == path } ?: return false
        return copy.stays == null && copies.any { it.path != path && it.path !in chosen }
    }

    /**
     * For the plan (SAFETY-8): what each of the [chosen] relies on, the one copy that isn't chosen, first of all one
     * that stays anyway. When every copy is chosen they can only name each other, and the guard refuses such a plan.
     */
    fun evidence(chosen: Set<String>): Map<String, Evidence> {
        val (going, left) = copies.partition { it.path in chosen }
        val keeper = left.firstOrNull { it.stays != null } ?: left.firstOrNull()
        return going.associate { copy ->
            val witness = keeper ?: going.first { it.path != copy.path }
            val file = witness.item.item
            val proof = Witness(file.ref, file.path, file.size, file.mtimeMillis, sha256)
            copy.path to Evidence("dup:$sha256", listOf(proof), sha256)
        }
    }
}

/** What a search would read: files that share their size with another one, the biggest gain first. */
class CopyCandidates internal constructor(internal val sets: List<List<ExactCopy>>) {
    /** An upper limit: files whose beginning or end already differs aren't read to their end. */
    val total: Total = sets.flatten().fold(Total()) { t, c -> Total(t.files + 1, t.bytes + c.item.item.size) }
}

data class CopySearch(
    val total: Total,
    /** Files that are settled, and their bytes (with what was read of the file being read now). */
    val checked: Int = 0,
    val checkedBytes: Long = 0,
    val groups: List<CopyGroup> = emptyList(),
    /** Couldn't be read, or changed since the scan: nothing is said about them. */
    val skipped: Int = 0,
    val finished: Boolean = false,
)

/**
 * S10c: exact copies anywhere on the phone, whatever their names, folders and dates. Read-only; what it finds is
 * shown, never selected, and a copy goes only through the plan, whose executor reads it and the one that stays again.
 *
 * Same size → same beginning and end → same content to the last byte. The first two only rule files out: two files
 * are copies because both were read in full and have the same SHA-256, never because of a part, a name or a date.
 *
 * Idea of the order (size, a part of the file, everything) as in Czkawka (MIT, duplicate finder); no code from it.
 */
class ExactCopySearch(
    private val gateway: StorageGateway,
    /** Saves reading a big file again. It is used only with a fresh look at the file's beginning and end. */
    private val cache: HashCache? = null,
    /** Bytes looked at on each end before a file is read in full; 0 reads every candidate in full. */
    private val sampleBytes: Int = SAMPLE_BYTES,
) {
    /**
     * Reads the [candidates]. [onProgress] gets every step; [checkCancelled] runs before every buffer and may throw to
     * stop, so a stop never waits for the end of a long video. A set of equal size is reported when it is complete.
     */
    suspend fun search(
        candidates: CopyCandidates,
        onProgress: (CopySearch) -> Unit = {},
        checkCancelled: () -> Unit = {},
    ): CopySearch {
        val run = Run(candidates.total, onProgress, checkCancelled)
        onProgress(run.now)
        for (set in candidates.sets) run.compare(set)
        return run.now.copy(finished = true).also(onProgress)
    }

    private inner class Run(
        total: Total,
        private val onProgress: (CopySearch) -> Unit,
        private val checkCancelled: () -> Unit,
    ) {
        var now = CopySearch(total)
            private set

        private fun settle(files: Int, size: Long, skipped: Int = 0, found: List<CopyGroup> = emptyList()) {
            now = now.copy(
                checked = now.checked + files,
                checkedBytes = now.checkedBytes + files * size,
                skipped = now.skipped + skipped,
                groups = now.groups + found,
            )
            onProgress(now)
        }

        suspend fun compare(set: List<ExactCopy>) {
            val size = set.first().item.item.size
            val alike = if (sampleBytes == 0) {
                listOf(set)
            } else {
                val (read, unread) = set.map { it to sample(it) }.partition { it.second != null }
                if (unread.isNotEmpty()) settle(unread.size, size, skipped = unread.size)
                val (pairs, single) = read.groupBy({ it.second }, { it.first }).values.partition { it.size > 1 }
                if (single.isNotEmpty()) settle(single.size, size)
                pairs
            }
            for (files in alike) {
                val hashed = files.mapNotNull { copy ->
                    val hash = fullHash(copy)
                    settle(1, size, skipped = if (hash == null) 1 else 0)
                    hash?.let { it to copy }
                }
                val groups = hashed.groupBy({ it.first }, { it.second }).filterValues { it.size > 1 }
                for ((hash, copies) in groups) {
                    // What was read belongs to the files as they are now; one that changed meanwhile says nothing.
                    val same = copies.filter { unchanged(it) }
                    val found = if (same.size >
                        1
                    ) {
                        listOf(CopyGroup(hash, size, same.sortedWith(ORDER)))
                    } else {
                        emptyList()
                    }
                    settle(0, size, skipped = copies.size - same.size, found = found)
                }
            }
        }

        private suspend fun sample(copy: ExactCopy): String? = read(copy) { input ->
            val size = copy.item.item.size
            val digest = MessageDigest.getInstance("SHA-256")
            val head = input.readUpTo(sampleBytes)
            digest.update(head)
            // Never the same bytes twice: a short file has no end of its own.
            val left = size - head.size
            if (left > sampleBytes) input.skipFully(left - sampleBytes)
            digest.update(input.readUpTo(sampleBytes))
            digest.digest().joinToString("") { "%02x".format(it) }
        }

        private suspend fun fullHash(copy: ExactCopy): String? {
            val item = copy.item.item
            if (sampleBytes > 0) cache?.get(item)?.let { return it }
            var done = 0L
            val hash = read(copy) { input ->
                Sha256.of(Counting(input) { done += it }, item.size) {
                    checkCancelled()
                    if (done > 0) onProgress(now.copy(checkedBytes = now.checkedBytes + minOf(done, item.size)))
                }
            }?.takeIf { done == item.size } ?: return null
            cache?.put(item, hash)
            return hash
        }

        private suspend fun <T> read(copy: ExactCopy, block: (InputStream) -> T): T? {
            checkCancelled()
            return orNull { gateway.openRead(copy.item.item.ref).use(block) }
        }

        /** One file that can't be read, or may not be any more, is skipped; it never ends the search. */
        private suspend fun <T> orNull(block: suspend () -> T): T? = try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            null
        } catch (e: RuntimeException) {
            null
        }

        private suspend fun unchanged(copy: ExactCopy): Boolean {
            val item = copy.item.item
            val stat = orNull { gateway.stat(item.ref) } ?: return false
            return stat.isFile && stat.size == item.size && stat.mtimeMillis == item.mtimeMillis &&
                (item.identity == null || stat.identity == null || stat.identity == item.identity)
        }
    }

    private class Counting(input: InputStream, private val onRead: (Int) -> Unit) : java.io.FilterInputStream(input) {
        override fun read(): Int = super.read().also { if (it >= 0) onRead(1) }

        override fun read(b: ByteArray, off: Int, len: Int): Int =
            super.read(b, off, len).also { if (it > 0) onRead(it) }
    }

    companion object {
        const val SAMPLE_BYTES = 4096

        /** What stays anyway first, then the oldest: always the same order, and no advice which one to keep. */
        private val ORDER = compareBy<ExactCopy>({ it.stays == null }, { it.item.item.mtimeMillis }, { it.path })

        /** Smaller files aren't compared: there are many, and together they free next to nothing. */
        const val MIN_BYTES = 100_000L

        /**
         * The files of [items] worth comparing. Nothing is read. Left out: what isn't a photo, a video, a sound, a
         * document, an archive or an installer; other apps' own folders; PROTECTED files and what the user kept; files
         * that are SAFE already ("Clean now" has them) or in a bin; and everything that isn't on the phone itself or
         * belongs to KeepClear (H2: neither a card nor a backup can be the copy that stays).
         */
        fun candidates(items: Collection<ClassifiedItem>): CopyCandidates {
            val files = items.filter(::compared)
            // Sizes that occur once need no more work, so nothing else is worked out for them.
            val sizes = files.groupingBy { it.item.size }.eachCount()
            val sets = files.filter { sizes.getValue(it.item.size) > 1 }
                .groupBy { it.item.size }.values.map(::physicalFiles).filter { it.size > 1 }
            return CopyCandidates(sets.sortedByDescending { it.first().item.item.size * (it.size - 1) })
        }

        /** Whether [item] is a file this search may read and show. */
        fun compared(item: ClassifiedItem): Boolean {
            val file = item.item
            return file.size >= MIN_BYTES && !file.isTrashed &&
                (item.category == Category.REVIEW || item.category == Category.MOVE) &&
                item.ruleId != AppContent.RULE_ID && FileType.of(file.path) != FileType.OTHER &&
                (file.ref is KPath.Local || file.ref is KPath.Media) && OnPhone.stays(file.path)
        }

        /** One entry per physical file (P02): two names of one file are one copy, and none of them is ever offered. */
        private fun physicalFiles(items: List<ClassifiedItem>): List<ExactCopy> {
            val names = items.groupBy { CanonicalPath.of(it.item.path) ?: it.item.path }.values
            // Only a path has the identity of the file itself; a MediaStore row has the identity of a version.
            return names.groupBy { same ->
                same.firstNotNullOfOrNull { it.item.identity.takeIf { _ -> it.item.ref is KPath.Local } }
                    ?: same.first().item.path
            }.values.map { files ->
                val all = files.flatten().map { ExactCopy(it, staysBecause(it)) }
                val shown = all.firstOrNull { it.stays != null } ?: all.first()
                if (all.size > 1 && shown.stays == null) shown.copy(stays = Stays.NOT_SURE) else shown
            }
        }

        /** Why [item] is never offered here, or null. */
        fun staysBecause(item: ClassifiedItem): Stays? = when {
            item.category == Category.MOVE -> Stays.MEMORY
            item.item.isFavorite -> Stays.FAVOURITE
            !item.item.flagsKnown -> Stays.NOT_SURE
            else -> null
        }
    }
}

/**
 * H2: a place a copy can stay in: the phone's own storage, and neither KeepClear's trash (it will be emptied) nor a
 * KeepClear backup folder. A removable drive can be unplugged.
 */
internal object OnPhone {
    private const val TRASH_DIR = ".KeepClearTrash"

    /** Top-level folder KeepClear writes backups to (MOVE). */
    private const val BACKUP_DIR = "KeepClear"

    fun stays(path: String): Boolean {
        val segments = path.split('/').filter { it.isNotEmpty() }
        return segments.size >= 4 && segments[0] == "storage" && segments[1] == "emulated" &&
            segments.none { it.equals(TRASH_DIR, ignoreCase = true) } &&
            !segments[3].equals(BACKUP_DIR, ignoreCase = true)
    }
}
