// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import io.github.tomerar.keepclear.core.storage.Stat
import io.github.tomerar.keepclear.engine.enrich.ArchiveListing
import io.github.tomerar.keepclear.engine.enrich.Checksums
import io.github.tomerar.keepclear.engine.enrich.HashCache
import io.github.tomerar.keepclear.engine.scan.ScanItem

/**
 * E13: what the classification already read (WhatsApp "Sent" copies and their originals; S9: archives and the files
 * that came out of them), so the next scan doesn't read gigabytes again. It counts only for the same path, size, date
 * and file identity; anything else is read again. In memory only (LOW-1), at most [max] files and [maxNames] names
 * inside archives. The executor still re-checks the copy that stays, by its content, before anything is deleted (D6),
 * so a hash from here never deletes on its own.
 */
class MemoryHashCache(private val max: Int = 50_000, private val maxNames: Int = 50_000) : HashCache {
    private data class Key(val path: String, val size: Long, val mtime: Long, val identity: String?)

    private val hashes = object : LinkedHashMap<Key, String>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, String>?) = size > max
    }
    private val extracted = object : LinkedHashMap<Key, Checksums>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, Checksums>?) = size > max
    }
    private val listings = LinkedHashMap<Key, ArchiveListing>(16, 0.75f, true)
    private var names = 0

    private fun key(item: ScanItem) = Key(item.path, item.size, item.mtimeMillis, item.identity)

    private fun key(file: Stat) = Key(file.path.toString(), file.size, file.mtimeMillis, file.identity)

    override suspend fun get(item: ScanItem): String? = synchronized(hashes) { hashes[key(item)] }

    override suspend fun put(item: ScanItem, sha256: String) {
        synchronized(hashes) { hashes[key(item)] = sha256 }
    }

    override suspend fun extracted(file: Stat): Checksums? = synchronized(hashes) { extracted[key(file)] }

    override suspend fun putExtracted(file: Stat, sums: Checksums) {
        synchronized(hashes) { extracted[key(file)] = sums }
    }

    override suspend fun listing(zip: ScanItem): ArchiveListing? = synchronized(hashes) { listings[key(zip)] }

    override suspend fun putListing(zip: ScanItem, listing: ArchiveListing): Unit = synchronized(hashes) {
        listings.put(key(zip), listing)?.let { names -= it.weight }
        names += listing.weight
        val eldest = listings.entries.iterator()
        while (names > maxNames && eldest.hasNext()) {
            names -= eldest.next().value.weight
            eldest.remove()
        }
    }

    /** An archive without files takes room too. */
    private val ArchiveListing.weight get() = files.size + 1
}
