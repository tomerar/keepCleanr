// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.engine.enrich

import io.github.tomerar.keepclear.core.hash.Sha256
import io.github.tomerar.keepclear.core.model.Category
import io.github.tomerar.keepclear.core.safety.Witness
import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.core.storage.Stat
import io.github.tomerar.keepclear.core.storage.StorageException
import io.github.tomerar.keepclear.core.storage.StorageGateway
import io.github.tomerar.keepclear.core.storage.Streams.readUpTo
import io.github.tomerar.keepclear.core.storage.Streams.skipFully
import io.github.tomerar.keepclear.engine.classify.Classifier
import io.github.tomerar.keepclear.engine.classify.Fact
import io.github.tomerar.keepclear.engine.classify.Rules
import io.github.tomerar.keepclear.engine.scan.ScanItem
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream

/**
 * Optional cache for what files were found to hold, keyed by path and invalidated by size/mtime/identity (design.md
 * §4). It only saves reading: whatever is deleted because of it is read again by the executor first (D6).
 */
interface HashCache {
    suspend fun get(item: ScanItem): String?

    suspend fun put(item: ScanItem, sha256: String)

    /** S9: the same for a file that came out of an archive, with the checksum zip files use. */
    suspend fun extracted(file: Stat): Checksums? = null

    suspend fun putExtracted(file: Stat, sums: Checksums) = Unit

    /** S9: what an archive says it holds. */
    suspend fun listing(zip: ScanItem): ArchiveListing? = null

    suspend fun putListing(zip: ScanItem, listing: ArchiveListing) = Unit
}

/** One reading of a file. */
data class Checksums(val crc32: Long, val sha256: String)

/** The files of a zip by their path in the sibling folder; empty when nothing can be proved about it (SEC-2). */
data class ArchiveListing(val files: List<File>) {
    data class File(val path: String, val size: Long, val crc32: Long)
}

/** Why an item is redundant (H2): its duplicate group and the files that must stay for that to hold. */
data class Evidence(val group: String, val witnesses: List<Witness>)

data class Enrichment(val facts: Map<String, Set<Fact>>, val evidence: Map<String, Evidence>)

/**
 * Second-pass enrichers (design.md §4 step 2), run only on candidate subsets:
 * - **Twins** (SAFE-4): a messenger `Sent/` file is redundant only if a byte-identical copy (size →
 *   head/tail prehash → full SHA-256, never partial hashes for the decision) exists **outside** every
 *   messenger folder, in a place that is not itself SAFE to clean. Empty files are ignored.
 * - **Archives** (SAFE-3, SEC-2): a `.zip` is fully extracted when every file entry exists in the sibling
 *   folder (same relative path, size and CRC-32); partial when only some do. Unsafe names → no fact.
 *
 * Read-only; unreadable files simply produce no fact.
 */
class FactEnricher(
    private val gateway: StorageGateway,
    private val hashCache: HashCache? = null,
    private val now: Long = System.currentTimeMillis(),
    private val classifier: Classifier = Classifier(),
) {
    suspend fun facts(items: Collection<ScanItem>): Map<String, Set<Fact>> = enrich(items).facts

    suspend fun enrich(items: Collection<ScanItem>): Enrichment {
        val result = HashMap<String, MutableSet<Fact>>()
        val evidence = HashMap<String, Evidence>()
        for ((path, ev) in twins(items)) {
            result.getOrPut(path) { mutableSetOf() } += Fact.HAS_TWIN_OUTSIDE_MESSENGER
            evidence[path] = ev
        }
        for (item in items) {
            if (!item.path.lowercase().endsWith(".zip") || item.ref !is KPath.Local) continue
            val (fact, extracted) = archiveFact(item) ?: continue
            result.getOrPut(item.path) { mutableSetOf() } += fact
            if (fact == Fact.ARCHIVE_FULLY_EXTRACTED) evidence[item.path] = Evidence("zip:${item.path}", extracted)
        }
        return Enrichment(result, evidence)
    }

    // ------------------------------------------------------------------------------------- twins

    private fun isMessenger(path: String): Boolean {
        val rel = Rules.relativeSegments(path)?.second ?: return true
        return rel.any { it == "whatsapp" || it == "whatsapp business" || it == "telegram" }
    }

    private fun isSentCopy(path: String): Boolean {
        val rel = Rules.relativeSegments(path)?.second ?: return false
        val root = rel.indexOfFirst { it == "whatsapp" || it == "whatsapp business" }
        return root >= 0 && rel.getOrNull(root + 1) == "media" && rel.dropLast(1).drop(root + 2).contains("sent")
    }

    /**
     * A witness must be a copy that stays on this phone (H2): never in KeepClear's own trash (it will be purged),
     * never on a removable volume (it can be unplugged), never in a KeepClear backup folder, and never something
     * that is itself SAFE to clean.
     */
    private fun isRetained(item: ScanItem): Boolean {
        val segs = item.path.split('/').filter { it.isNotEmpty() }
        if (segs.size < 4 || segs[0] != "storage" || segs[1] != "emulated") return false
        if (segs.any { it.equals(TRASH_DIR, ignoreCase = true) }) return false
        if (segs[3].equals(BACKUP_DIR, ignoreCase = true)) return false
        return classifier.classify(item, now = now).category != Category.SAFE
    }

    private suspend fun twins(items: Collection<ScanItem>): Map<String, Evidence> {
        val candidates = items.filter { it.size > 0 && !it.isTrashed && isSentCopy(it.path) }
        if (candidates.isEmpty()) return emptyMap()
        val sizes = candidates.map { it.size }.toSet()
        // A witness must be a copy that stays: never one that is itself SAFE to clean (another app's recycle
        // bin, junk, thumbnails), or "Clean now" could trash every copy at once (SAFETY-8).
        val originalsBySize = items.filter {
            it.size in sizes && !it.isTrashed && !isMessenger(it.path) && isRetained(it)
        }.groupBy { it.size }
        val found = HashMap<String, Evidence>()
        for (candidate in candidates) {
            val originals = originalsBySize[candidate.size] ?: continue
            for (original in originals) {
                // Two files whose full hashes are known need no look at their first and last bytes.
                if (hashCache?.get(candidate) == null || hashCache.get(original) == null) {
                    val candidatePre = prehash(candidate) ?: break
                    if (prehash(original) != candidatePre) continue
                }
                val a = fullHash(candidate) ?: break
                val b = fullHash(original) ?: continue
                if (a == b) {
                    found[candidate.path] =
                        Evidence(
                            "dup:$a",
                            // D6: the executor re-checks size, date and content of the copy that stays.
                            listOf(Witness(original.ref, original.path, original.size, original.mtimeMillis, b)),
                        )
                    break
                }
            }
        }
        return found
    }

    private val prehashes = HashMap<String, String?>()

    /** First and last 4 KiB (czkawka-style pre-filter); never used alone for a decision. */
    private suspend fun prehash(item: ScanItem): String? = prehashes.getOrPut(item.path) {
        read(item) { input ->
            val digest = MessageDigest.getInstance("SHA-256")
            val head = input.readUpTo(4096)
            digest.update(head)
            if (item.size > 8192) {
                input.skipFully(item.size - 4096 - head.size)
                digest.update(input.readUpTo(4096))
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        }
    }

    private suspend fun fullHash(item: ScanItem): String? {
        hashCache?.get(item)?.let { return it }
        val hash = read(item) { Sha256.of(it, item.size) } ?: return null
        hashCache?.put(item, hash)
        return hash
    }

    private suspend fun <T> read(item: ScanItem, block: (InputStream) -> T): T? = try {
        gateway.openRead(item.ref).use(block)
    } catch (e: StorageException) {
        null
    } catch (e: java.io.EOFException) {
        null
    }

    // ---------------------------------------------------------------------------------- archives

    private suspend fun archiveFact(zip: ScanItem): Pair<Fact, List<Witness>>? {
        // First the folder: without one there is nothing to compare, and the archive isn't opened at all.
        val folder = KPath.Local(zip.path.dropLast(4)) // ".zip"
        if (gateway.stat(folder)?.isDirectory != true) return null
        val files = (hashCache?.listing(zip) ?: readListing(zip) ?: return null).files
        if (files.isEmpty()) return null
        val matched = mutableListOf<Witness>()
        for (file in files) {
            val target = KPath.Local("${folder.absolute}/${file.path}")
            val stat = gateway.stat(target) ?: continue
            if (!stat.isFile || stat.size != file.size) continue
            val sums = hashCache?.extracted(stat) ?: readSums(stat) ?: continue
            // D6: the executor reads the content again before the archive goes, not only the size and the date.
            if (sums.crc32 == file.crc32) {
                matched += Witness(target, target.absolute, stat.size, stat.mtimeMillis, sums.sha256)
            }
        }
        return when (matched.size) {
            files.size -> Fact.ARCHIVE_FULLY_EXTRACTED to matched
            0 -> null
            else -> Fact.ARCHIVE_PARTIALLY_EXTRACTED to matched
        }
    }

    /** Null = it couldn't be read, which may be different next time; an archive that proves nothing is empty. */
    private suspend fun readListing(zip: ScanItem): ArchiveListing? {
        val entries = try {
            ZipCentralDirectory.read(gateway, zip.ref, zip.size)
        } catch (e: StorageException) {
            return null
        }.orEmpty().filterNot { it.isDirectory }
        val files = entries.mapNotNull { entry ->
            ZipCentralDirectory.safeRelativePath(entry.name)?.let { ArchiveListing.File(it, entry.size, entry.crc32) }
        }
        // One unsafe name is enough to trust none of them.
        return ArchiveListing(if (files.size == entries.size) files else emptyList())
            .also { hashCache?.putListing(zip, it) }
    }

    private suspend fun readSums(file: Stat): Checksums? = try {
        gateway.openRead(file.path).use { input ->
            val crc = CRC32()
            Checksums(0, Sha256.of(CheckedInputStream(input, crc), file.size)).copy(crc32 = crc.value)
        }.also { hashCache?.putExtracted(file, it) }
    } catch (e: StorageException) {
        null
    }

    private companion object {
        const val TRASH_DIR = ".KeepClearTrash"

        /** Top-level folder KeepClear writes backups to (MOVE). */
        const val BACKUP_DIR = "KeepClear"
    }
}
