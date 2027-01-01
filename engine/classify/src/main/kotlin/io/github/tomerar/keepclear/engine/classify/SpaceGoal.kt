// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.engine.classify

import io.github.tomerar.keepclear.core.model.Category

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

    /**
     * What could close [gap], in the order it is shown. Every file counts once. What waits in KeepClear's trash comes
     * first (the user already decided about it), then "Clean now", then the review groups from the largest down,
     * only as many as are needed. Files to back up are never counted: a copy frees nothing. Of each group in
     * [copies] (paths holding the same content) one is never counted, because one always stays (SAFETY-8).
     */
    fun options(
        summary: ClassificationSummary,
        trashBytes: Long,
        gap: Long,
        copies: Collection<Set<String>> = emptyList(),
    ): GoalOptions {
        val seen = HashSet<Any>()
        val others = copies.map { it.size - 1 }.toIntArray()
        val groupsOf = HashMap<String, MutableList<Int>>()
        copies.forEachIndexed { i, paths -> paths.forEach { groupsOf.getOrPut(it) { mutableListOf() } += i } }

        fun isLastCopy(path: String): Boolean {
            val groups = groupsOf[path] ?: return false
            if (groups.any { others[it] == 0 }) return true
            groups.forEach { others[it]-- }
            return false
        }

        fun once(items: List<ClassifiedItem>): Total = items.filter {
            PhoneStorage.contains(it.item.path) && seen.add(it.item.identity ?: it.item.path) &&
                !isLastCopy(it.item.path)
        }.fold(Total()) { t, i -> t + i }

        var left = (gap - trashBytes.coerceAtLeast(0)).coerceAtLeast(0)
        val safe = once(summary.groups(Category.SAFE).flatMap { it.items })
        left = (left - safe.bytes).coerceAtLeast(0)
        val groups = mutableListOf<Pair<String, Total>>()
        for (group in summary.groups(Category.REVIEW).filter { it.ruleId != AppContent.RULE_ID }) {
            if (left == 0L) break
            val total = once(group.items)
            if (total.bytes == 0L) continue
            groups += group.ruleId to total
            left = (left - total.bytes).coerceAtLeast(0)
        }
        return GoalOptions(trashBytes.coerceAtLeast(0), safe, groups, uncovered = left)
    }

    private const val MAX_DIGITS = 6
}

/** See [SpaceGoal.options]; [uncovered] is what would still be missing if all of it were cleared. */
data class GoalOptions(
    val trash: Long,
    val safe: Total,
    val groups: List<Pair<String, Total>>,
    val uncovered: Long,
)
