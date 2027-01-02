// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import io.github.tomerar.keepclear.core.storage.Stat
import io.github.tomerar.keepclear.engine.enrich.Checksums
import io.github.tomerar.keepclear.engine.enrich.HashCache
import io.github.tomerar.keepclear.engine.scan.ScanItem

/**
 * E13: what the classification already read (WhatsApp "Sent" copies and their originals; S9: files that came out of an
 * archive), so the next scan doesn't read gigabytes again. It counts only for the same path, size, date and file
 * identity; anything else is read again. In memory only (LOW-1), at most [max] files of each kind. The executor still
 * reads the duplicate and the copy that stays before anything is deleted (D6), so a hash from here never deletes on its
 * own.
 */
class MemoryHashCache(private val max: Int = 50_000) : HashCache {
    private data class Key(val path: String, val size: Long, val mtime: Long, val identity: String?)

    private val hashes = object : LinkedHashMap<Key, String>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, String>?) = size > max
    }
    private val extracted = object : LinkedHashMap<Key, Checksums>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, Checksums>?) = size > max
    }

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
}
