// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.engine.scan

import java.security.SecureRandom
import java.util.BitSet

/*
 * S9: a scan keeps a path for every file on the phone. In the standard collections each entry is an object of its own
 * (a node of 32 to 48 bytes, or twice that in a map and a set). These two keep the same answers in plain arrays.
 */

/** MediaStore's [rows] by path, and which of them the walk has met. Of several rows with one path the last counts. */
internal class RowsByPath(private val rows: List<MediaRow>) {
    /** Positions in [rows] plus one; 0 is free. Never more than half full. */
    private val slots = IntArray(tableSize(rows.size))
    private val met = BitSet(rows.size)

    /** A row whose path a later row has too, and that later row; hardly ever anything. */
    private val doubles = HashMap<Int, Int>()

    init {
        for (i in rows.indices) {
            val slot = slotOf(rows[i].path)
            if (slots[slot] != 0) doubles[slots[slot] - 1] = i
            slots[slot] = i + 1
        }
    }

    private fun slotOf(path: String): Int {
        var slot = firstSlot(path, slots.size)
        while (slots[slot] != 0 && rows[slots[slot] - 1].path != path) slot = (slot + 1) and (slots.size - 1)
        return slot
    }

    /** The row of a file the walk found, if MediaStore knows it. */
    fun meet(path: String): MediaRow? {
        val row = slots[slotOf(path)] - 1
        if (row < 0) return null
        met.set(row)
        return rows[row]
    }

    /** Whether the walk met the file of the row at [index]. */
    fun wasMet(index: Int): Boolean {
        var row = index
        while (!met[row]) row = doubles[row] ?: return false
        return true
    }
}

/** A set of paths that only grows. */
internal class PathSet {
    private var slots = arrayOfNulls<String>(tableSize(0))
    var size = 0
        private set

    private fun slotOf(path: String, table: Array<String?>): Int {
        var slot = firstSlot(path, table.size)
        while (table[slot] != null && table[slot] != path) slot = (slot + 1) and (table.size - 1)
        return slot
    }

    /** False when it was there already. */
    fun add(path: String): Boolean {
        val slot = slotOf(path, slots)
        if (slots[slot] != null) return false
        slots[slot] = path
        if (++size * 2 > slots.size) {
            val larger = arrayOfNulls<String>(slots.size * 2)
            for (p in slots) if (p != null) larger[slotOf(p, larger)] = p
            slots = larger
        }
        return true
    }

    operator fun contains(path: String): Boolean = slots[slotOf(path, slots)] != null
}

/** A power of two with room for [entries] and as many free places. */
private fun tableSize(entries: Int): Int = (Integer.highestOneBit(maxOf(entries, 8)) * 4).coerceAtLeast(16)

/**
 * Another number in every process, always odd. Java's own hash of a text is known to everyone: an app could fill a
 * folder with names that all share one, and every look-up here would have to pass all of them.
 */
private val multiplier = SecureRandom().nextInt() or 1

private fun firstSlot(path: String, size: Int): Int {
    var hash = path.length
    for (c in path) hash = (hash xor c.code) * multiplier
    return (hash xor (hash ushr 15)) * -0x61c88647 ushr (Integer.numberOfLeadingZeros(size) + 1)
}
