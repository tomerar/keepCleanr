// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.engine.classify

/**
 * The user's own free-space goal (maintenance S6, D4): optional, never suggested as a quota, and only a sum. It
 * changes no lane, selects nothing and allows nothing.
 */
object SpaceGoal {
    /** Goals are whole gigabytes, as the phone's own sizes are shown (decimal). */
    const val GB = 1_000_000_000L

    /** A goal in bytes from what was typed (whole GB, any digits), or null when it can't be one for this phone. */
    fun parse(text: String, capacity: Long): Long? {
        val digits = text.trim().map { Character.digit(it, 10) }
        if (digits.isEmpty() || digits.size > MAX_DIGITS || digits.any { it < 0 }) return null
        return (digits.fold(0L) { n, d -> n * 10 + d } * GB).takeIf { isValid(it, capacity) }
    }

    fun isValid(goal: Long, capacity: Long): Boolean = goal in 1..capacity

    /** What is missing to [goal]; null when the free space wasn't measured. */
    fun gap(goal: Long, free: Long, capacity: Long): Long? =
        if (capacity <= 0 || free !in 0..capacity) null else (goal - free).coerceAtLeast(0)

    private const val MAX_DIGITS = 6
}
