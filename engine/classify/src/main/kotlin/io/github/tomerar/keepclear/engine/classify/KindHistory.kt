// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.engine.classify

import java.security.MessageDigest
import kotlin.math.abs

/**
 * What the files KeepClear could see took on one day, by kind (maintenance S12b): the last complete scan of that day.
 * Only numbers about the phone as a whole, never a file, a name or a folder. [access] stands for what KeepClear was
 * allowed to see; two days seen with another access say nothing about each other. [series] grows when the clock went
 * back, as in [SpaceSample].
 */
data class KindSample(
    val day: Long,
    val at: Long,
    val access: String,
    val bytes: Map<FileType, Long>,
    val series: Int = 0,
)

/** What changed by kind, or why nothing can be said. Files that are only out of sight are never called removed. */
sealed interface KindChange {
    /** No day to compare with yet: [KindHistory.MIN_DAYS] days have to lie between two. */
    data object TooEarly : KindChange

    /** There are older days, but KeepClear saw the phone with another access then. */
    data object OtherAccess : KindChange

    /** Only photos the user chose can be seen: the choice can change without a sign, so no two days compare. */
    data object OnlyChosen : KindChange

    /**
     * From the end of day [from] to day [to]. [changes] has the kinds that changed by [KindHistory.NOTICEABLE] bytes or
     * more: what grew first, the most first. Empty: hardly anything changed.
     */
    data class Between(val from: Long, val to: Long, val changes: List<Pair<FileType, Long>>) : KindChange {
        fun grewBy(vararg types: FileType): Long = changes.filter { it.first in types }.sumOf { it.second }
    }
}

/** One sample a day for [SpaceHistory.KEEP_DAYS] days, only from complete scans, on the phone only. */
object KindHistory {
    /** Two days closer than this are compared with no one: a week has the same days of use in it. */
    const val MIN_DAYS = 7L

    /** A smaller change of a kind is not worth a line. */
    const val NOTICEABLE = 50_000_000L

    /**
     * What the files of [summary] on the phone's own storage take, by kind. A file with two names counts once, and what
     * waits in Android's own trash isn't counted.
     */
    fun totals(summary: ClassificationSummary): Map<FileType, Long> {
        val seen = HashSet<Any>()
        val bytes = LongArray(FileType.entries.size)
        for (group in summary.groups) {
            if (group.ruleId == AppContent.RULE_ID) continue
            for (item in group.items) {
                val file = item.item
                if (file.isTrashed || !PhoneStorage.contains(file.path)) continue
                if (!seen.add(file.identity ?: file.path)) continue
                bytes[FileType.of(file.path).ordinal] += file.size
            }
        }
        return FileType.entries.associateWith { bytes[it.ordinal] }
    }

    /** What KeepClear was allowed to see, as a short sign of it: the access itself can name folders. */
    fun sign(scope: String): String = MessageDigest.getInstance("SHA-256").digest(scope.toByteArray())
        .take(SIGN_BYTES).joinToString("") { "%02x".format(it) }

    /** [samples] (oldest first) with what a complete scan saw at [at], on the local [day]. */
    fun add(
        samples: List<KindSample>,
        day: Long,
        at: Long,
        access: String,
        bytes: Map<FileType, Long>,
    ): List<KindSample> {
        if (bytes.values.any { it < 0 }) return samples
        val last = samples.lastOrNull() ?: return listOf(KindSample(day, at, access, bytes))
        val clockWentBack = day < last.day && at < last.at
        // As in SpaceHistory: a flight west is still the same day, a clock that went back starts over.
        val onDay = if (clockWentBack) day else maxOf(day, last.day)
        val series = if (clockWentBack) last.series + 1 else last.series
        return samples.filter { it.day < onDay && it.day > onDay - SpaceHistory.KEEP_DAYS } +
            KindSample(onDay, at, access, bytes, series)
    }

    /**
     * The newest day against the closest one at least a week before it. Only days of one series, seen with [access],
     * what KeepClear may see now, are compared; a missing day is stepped over, and the answer names the two days it
     * really used.
     */
    fun change(samples: List<KindSample>, access: String): KindChange {
        val last = samples.lastOrNull() ?: return KindChange.TooEarly
        if (last.access != access) return KindChange.OtherAccess
        val before = samples.filter { it.series == last.series && it.day <= last.day - MIN_DAYS }
        val from = before.lastOrNull { it.access == last.access }
            ?: return if (before.isEmpty()) KindChange.TooEarly else KindChange.OtherAccess
        val changes = FileType.entries.map { it to (last.bytes[it] ?: 0) - (from.bytes[it] ?: 0) }
            .filter { abs(it.second) >= NOTICEABLE }.sortedByDescending { it.second }
        return KindChange.Between(from.day, last.day, changes)
    }

    private const val SIGN_BYTES = 8
}

/**
 * The format of the file, version 1 (MIG-3). A file with another header is an empty history; a line that doesn't parse
 * is left out. Kinds are stored by name (MIG-2).
 * ```
 * keepclear-kinds v=1
 * <day>|<at>|<series>|<access>|PHOTOS=<bytes>,VIDEOS=<bytes>,…
 * ```
 */
object KindHistoryFormat {
    const val HEADER = "keepclear-kinds v=1"
    private val ACCESS = Regex("[0-9a-f]{1,64}")

    fun write(samples: List<KindSample>): String = buildString {
        append(HEADER).append('\n')
        for (s in samples) {
            append(s.day).append('|').append(s.at).append('|').append(s.series).append('|').append(s.access).append('|')
            append(s.bytes.entries.joinToString(",") { "${it.key.name}=${it.value}" }).append('\n')
        }
    }

    fun read(text: String?): List<KindSample> {
        val lines = text?.lines().orEmpty()
        if (lines.firstOrNull() != HEADER) return emptyList()
        return lines.drop(1).mapNotNull(::sample).sortedBy { it.day }.distinctBy { it.day }
    }

    private fun sample(line: String): KindSample? {
        val parts = line.split('|')
        if (parts.size != 5 || !ACCESS.matches(parts[3])) return null
        val day = parts[0].toLongOrNull() ?: return null
        val at = parts[1].toLongOrNull() ?: return null
        val series = parts[2].toIntOrNull()?.takeIf { it >= 0 } ?: return null
        val bytes = mutableMapOf<FileType, Long>()
        for (pair in parts[4].split(',')) {
            val type = FileType.entries.firstOrNull { it.name == pair.substringBefore('=') } ?: return null
            bytes[type] = pair.substringAfter('=', "").toLongOrNull()?.takeIf { it >= 0 } ?: return null
        }
        return KindSample(day, at, parts[3], bytes, series)
    }
}
