// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import io.github.tomerar.keepclear.core.gallery.GalleryExclusions
import io.github.tomerar.keepclear.core.gallery.galleryCompares
import io.github.tomerar.keepclear.core.safety.ProtectedPaths
import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.engine.classify.ClassificationSummary
import io.github.tomerar.keepclear.engine.classify.FileType
import io.github.tomerar.keepclear.engine.classify.KindHistory
import io.github.tomerar.keepclear.engine.classify.KindHistoryFormat
import io.github.tomerar.keepclear.engine.classify.KindSample
import io.github.tomerar.keepclear.engine.classify.SpaceGoal
import io.github.tomerar.keepclear.engine.classify.SpaceHistory
import io.github.tomerar.keepclear.engine.classify.SpaceHistoryFormat
import io.github.tomerar.keepclear.engine.classify.SpaceSample
import io.github.tomerar.keepclear.engine.classify.SpaceTrend
import java.time.Instant
import java.time.ZoneId

/** Maintenance S6: the phone's free space over time and the user's optional goal. All of it stays on the phone. */
data class SpaceUi(
    val samples: List<SpaceSample> = emptyList(),
    /** The local day (days since 1970) the numbers are for. */
    val today: Long = 0,
    val goal: Long? = null,
    val trend: SpaceTrend = SpaceTrend.TooFewDays(0, SpaceTrend.MIN_DAYS),
) {
    companion object {
        fun of(samples: List<SpaceSample>, goal: Long?, now: Long, zone: ZoneId): SpaceUi {
            val today = dayOf(now, zone)
            return SpaceUi(samples, today, goal, SpaceTrend.of(samples, today, goal))
        }

        fun dayOf(now: Long, zone: ZoneId): Long = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().toEpochDay()
    }
}

/** What the free-space screen can do. Nothing here touches a file or starts a clean. */
class SpaceActions(
    val onGoal: (Long?) -> Unit = {},
    val onClear: () -> Unit = {},
    val onOpenTrash: () -> Unit = {},
    val onOpenBackup: () -> Unit = {},
)

/**
 * The daily measurements: one small text file in KeepClear's private storage (`allowBackup=false`, so never in a
 * cloud backup), at most [SpaceHistory.KEEP_DAYS] lines of numbers about the phone as a whole. Call it off the main
 * thread. A full disk costs the measurement, never the screen: the numbers are then right until the app closes.
 */
class SpaceStore(private val backend: ActivityHistory.Backend) {
    private val lock = Any()
    private var samples: List<SpaceSample>? = null

    fun load(): List<SpaceSample> = synchronized(lock) {
        samples ?: runCatching { SpaceHistoryFormat.read(backend.read()) }.getOrDefault(emptyList())
            .also { samples = it }
    }

    fun record(free: Long, total: Long, now: Long, zone: ZoneId): List<SpaceSample> = synchronized(lock) {
        val before = load()
        val after = SpaceHistory.add(before, SpaceUi.dayOf(now, zone), now, free, total)
        if (after != before) save(after)
        after
    }

    /** The user's own "clear the measurements". */
    fun clear() = synchronized(lock) { save(emptyList()) }

    private fun save(next: List<SpaceSample>) {
        samples = next
        runCatching { backend.write(SpaceHistoryFormat.write(next)) }
            .onFailure { android.util.Log.w("KeepClear-Space", "not saved: ${it.javaClass.simpleName}") }
    }
}

/**
 * Maintenance S12b: what the files took by kind, once a day and only after a scan that read everything. Kept like
 * [SpaceStore], for as long, and cleared with it.
 */
class KindStore(private val backend: ActivityHistory.Backend) {
    private val lock = Any()
    private var samples: List<KindSample>? = null

    fun load(): List<KindSample> = synchronized(lock) {
        samples ?: runCatching { KindHistoryFormat.read(backend.read()) }.getOrDefault(emptyList())
            .also { samples = it }
    }

    fun record(bytes: Map<FileType, Long>, access: String, now: Long, zone: ZoneId): List<KindSample> =
        synchronized(lock) {
            KindHistory.add(load(), SpaceUi.dayOf(now, zone), now, access, bytes).also(::save)
        }

    fun clear() = synchronized(lock) { save(emptyList()) }

    private fun save(next: List<KindSample>) {
        samples = next
        runCatching { backend.write(KindHistoryFormat.write(next)) }
            .onFailure { android.util.Log.w("KeepClear-Space", "kinds not saved: ${it.javaClass.simpleName}") }
    }
}

/** What is missing to the goal as Home shows it; null without a goal or a measurement. */
internal val HomeUiState.goalGap: Long?
    get() = space?.goal?.let { SpaceGoal.gap(it, freeBytes, totalBytes) }

/**
 * Maintenance S8d: the latest scan has at least two photos a comparison could open, so a link to it leads somewhere.
 * Photos found by walking folders have no guarded reader yet.
 */
internal fun ClassificationSummary.hasPhotosToCompare(): Boolean {
    val exclusions = GalleryExclusions(ProtectedPaths())
    return groups.asSequence().flatMap { it.items }
        .filter { it.item.ref is KPath.Media && galleryCompares(it, exclusions) }
        .take(2).count() == 2
}
