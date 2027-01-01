// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.engine.classify

import kotlin.math.abs
import kotlin.math.floor

/** What the last two weeks of free space say, or why they say nothing. Everything here is an estimate. */
sealed interface SpaceTrend {
    /** Not enough days yet: [have] of [need]. */
    data class TooFewDays(val have: Int, val need: Int) : SpaceTrend

    /** Free space didn't go down, or hardly changed. */
    data object Steady : SpaceTrend

    /** It went down and up; no single direction describes it. */
    data object Mixed : SpaceTrend

    /**
     * Going down by about [perDay] bytes a day, over [periodDays] days. [daysToGoal] is the range of days until free
     * space reaches the goal; null when there is no goal, it is reached already, it isn't near, or the phone's own
     * last days wouldn't have confirmed such an estimate.
     */
    data class GoingDown(val perDay: Long, val periodDays: Int, val daysToGoal: IntRange? = null) : SpaceTrend

    companion object {
        const val WINDOW_DAYS = 14L

        /** Different days, so they always span six days or more. */
        const val MIN_DAYS = 7

        /** An estimate further ahead than this says more than two weeks of samples can carry. */
        const val FURTHEST_DAYS = 30

        /** Less than 1% of the phone in two weeks is no direction. */
        private const val FLAT_SHARE = 0.01

        /** The last days that are held back to check an estimate, and how far off it may have been. */
        private const val CHECK_DAYS = 3L
        private const val CHECK_SHARE = 0.02

        /** The trend of [samples] (oldest first) as of [today], towards [goal] free bytes. */
        fun of(samples: List<SpaceSample>, today: Long, goal: Long?): SpaceTrend {
            val last = samples.lastOrNull() ?: return TooFewDays(0, MIN_DAYS)
            val used = window(samples, today)
            if (used.size < MIN_DAYS) return TooFewDays(used.size, MIN_DAYS)
            val slopes = slopes(used)
            val slope = quantile(slopes, 0.5)
            val flat = last.total * FLAT_SHARE / WINDOW_DAYS
            if (slope > -flat) return Steady
            // A quarter of the days pointing up, or the last days doing so, means there is no one direction.
            val slow = quantile(slopes, 0.75)
            if (slow >= 0 || quantile(slopes(used.takeLast(RECENT)), 0.5) >= 0 || isNoisy(used, slope)) return Mixed
            val fast = quantile(slopes, 0.25)
            val days = goal?.takeIf { last.free > it && confirmed(samples, today) }?.let { g ->
                val gap = (last.free - g).toDouble()
                floor(gap / -fast).toInt()..floor(gap / -slow).toInt().coerceAtMost(Int.MAX_VALUE)
            }?.takeIf { it.last <= FURTHEST_DAYS }
            return GoingDown(
                perDay = -slope.toLong(),
                periodDays = (used.last().day - used.first().day + 1).toInt(),
                daysToGoal = days,
            )
        }

        /**
         * Held-out days: would the days before the last three have foretold today's free space, give or take 2% of the
         * phone? Until they would, no number of days is shown.
         */
        fun confirmed(samples: List<SpaceSample>, today: Long): Boolean {
            val last = samples.lastOrNull() ?: return false
            return checkError(samples, today)?.let { it <= last.total * CHECK_SHARE } == true
        }

        /** How far off that estimate was, in bytes; null when there weren't enough days to make one. */
        fun checkError(samples: List<SpaceSample>, today: Long): Double? {
            val last = samples.lastOrNull() ?: return null
            val earlier = window(samples, today - CHECK_DAYS)
            if (earlier.size < MIN_DAYS) return null
            val from = earlier.last()
            return abs(from.free + quantile(slopes(earlier), 0.5) * (last.day - from.day) - last.free)
        }

        private const val RECENT = 4

        /** The days lie further from the line than the line itself falls: it describes nothing. */
        private fun isNoisy(s: List<SpaceSample>, slope: Double): Boolean {
            val first = s.first().day
            val levels = s.map { it.free - slope * (it.day - first) }
            val level = quantile(levels.sorted(), 0.5)
            val off = quantile(levels.map { abs(it - level) }.sorted(), 0.5)
            return off > abs(slope) * (s.last().day - first)
        }

        private fun window(samples: List<SpaceSample>, today: Long): List<SpaceSample> {
            val series = samples.lastOrNull()?.series
            return samples.filter { it.series == series && it.day <= today && it.day > today - WINDOW_DAYS }
        }

        /** The change per day between every two days: one odd day moves few of them (Theil–Sen). */
        private fun slopes(s: List<SpaceSample>): List<Double> = s.indices.flatMap { i ->
            (i + 1 until s.size).map { j -> (s[j].free - s[i].free).toDouble() / (s[j].day - s[i].day) }
        }.sorted()

        private fun quantile(sorted: List<Double>, q: Double): Double {
            val at = q * (sorted.size - 1)
            val low = floor(at).toInt()
            val high = (low + 1).coerceAtMost(sorted.size - 1)
            return sorted[low] + (sorted[high] - sorted[low]) * (at - low)
        }
    }
}
