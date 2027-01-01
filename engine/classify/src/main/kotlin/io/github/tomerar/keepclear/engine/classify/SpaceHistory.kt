// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.engine.classify

/**
 * The phone's free space on one day (SCAN-7): the last measurement of that day. [series] grows when the days before
 * can't be compared with this one: the clock went back, or the storage itself has another size.
 */
data class SpaceSample(val day: Long, val at: Long, val free: Long, val total: Long, val series: Int = 0)

/** One sample per day for 30 days, on the phone only. Numbers about the phone as a whole: never a file or a name. */
object SpaceHistory {
    const val KEEP_DAYS = 30L

    /** [samples] (oldest first) with a measurement taken at [at], on the local [day]. An impossible one is ignored. */
    fun add(samples: List<SpaceSample>, day: Long, at: Long, free: Long, total: Long): List<SpaceSample> {
        if (total <= 0 || free !in 0..total) return samples
        val last = samples.lastOrNull() ?: return listOf(SpaceSample(day, at, free, total))
        val clockWentBack = day < last.day && at < last.at
        // A flight west can begin the day before again while time goes on: that is still one day, not a new series.
        val onDay = if (clockWentBack) day else maxOf(day, last.day)
        val series = if (clockWentBack || total != last.total) last.series + 1 else last.series
        val sample = SpaceSample(onDay, at, free, total, series)
        // After the clock went back, the days "ahead" of it were never days at all.
        return samples.filter { it.day < onDay && it.day > onDay - KEEP_DAYS } + sample
    }
}

/**
 * The format of the history file, version 1 (MIG-3). A file with another header is an empty history; a line that
 * doesn't parse is left out.
 * ```
 * keepclear-space v=1
 * <day>|<at>|<free>|<total>|<series>
 * ```
 */
object SpaceHistoryFormat {
    const val HEADER = "keepclear-space v=1"

    fun write(samples: List<SpaceSample>): String = buildString {
        append(HEADER).append('\n')
        for (s in samples) {
            append(s.day).append('|').append(s.at).append('|').append(s.free).append('|').append(s.total)
                .append('|').append(s.series).append('\n')
        }
    }

    fun read(text: String?): List<SpaceSample> {
        val lines = text?.lines().orEmpty()
        if (lines.firstOrNull() != HEADER) return emptyList()
        return lines.drop(1).mapNotNull { line ->
            val n = line.split('|').map { it.toLongOrNull() ?: return@mapNotNull null }
            if (n.size != 5 || n[3] <= 0 || n[2] !in 0..n[3] || n[4] !in 0..Int.MAX_VALUE) return@mapNotNull null
            SpaceSample(n[0], n[1], n[2], n[3], n[4].toInt())
        }.sortedBy { it.day }.distinctBy { it.day }
    }
}
