// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import io.github.tomerar.keepclear.core.storage.media.MediaAccess
import io.github.tomerar.keepclear.engine.scan.inventory.AccessScope
import io.github.tomerar.keepclear.engine.scan.inventory.InventoryRefresher
import io.github.tomerar.keepclear.engine.scan.inventory.MediaCatalog
import io.github.tomerar.keepclear.engine.scan.inventory.RefreshReport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What KeepClear may read right now, as the inventory names it (ADR 0016). Tags are stored: never rename one. */
internal object InventoryAccess {
    suspend fun current(app: KeepClearApplication): AccessScope = withContext(Dispatchers.IO) {
        of(MediaAccess.current(app), BuildConfig.FLAVOR == "foss" && MediaAccess.hasAllFiles())
    }

    fun of(media: MediaAccess, allFiles: Boolean): AccessScope = when {
        allFiles -> AccessScope("all-files", AccessScope.Media.ALL)
        media == MediaAccess.FULL -> AccessScope("media", AccessScope.Media.ALL)
        media == MediaAccess.PARTIAL -> AccessScope("selected", AccessScope.Media.SELECTED)
        else -> AccessScope("none", AccessScope.Media.NONE)
    }
}

/**
 * Home's refresh (maintenance S4): the same scanner, roots and exclusions as a full scan, with only the changes read
 * from MediaStore when the last checkpoint can be trusted. [save] is false when the phone is nearly full (LOW-1).
 * [allowed] is asked again right before anything is saved: a background look the user turned off ends there (S7).
 */
internal fun homeRefresher(
    app: KeepClearApplication,
    excluded: List<String>,
    save: Boolean,
    allowed: () -> Boolean = { true },
) = InventoryRefresher(
    store = if (save) app.inventory else null,
    catalog = app.mediaCatalog,
    trusted = app.mediaSource,
    scanner = { media -> backupAwareScanner(app, excluded, media) },
    access = {
        if (!allowed()) throw CancellationException("turned off")
        InventoryAccess.current(app)
    },
)

/**
 * Android 14+ "Selected photos": the user can take single photos back in Android's settings, and no permission
 * changes when they do. What may be shown is therefore compared item by item when KeepClear comes back (U7).
 */
internal object SelectedPhotos {
    private const val PAGE = 8_000

    /** The ids KeepClear may see now, by volume; null when MediaStore didn't answer. */
    suspend fun visible(catalog: MediaCatalog): Map<String, Set<Long>>? = try {
        catalog.volumes().associateWith { volume ->
            val ids = HashSet<Long>()
            var after = Long.MIN_VALUE
            while (true) {
                val page = catalog.members(volume, after, PAGE)
                // A provider that ignores the order can't be followed page by page.
                if (page.isEmpty() || page.last().id <= after) break
                after = page.last().id
                page.mapTo(ids) { it.id }
            }
            ids
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }
}

/** One log line per refresh: what it cost and what became of it. Counts only, never a path, a name or a volume id. */
internal object RefreshLog {
    fun line(report: RefreshReport, millis: Long): String {
        val full = report.volumes.mapNotNull { it.full?.name }
        return "refresh ${report.outcome} in ${millis}ms: volumes=${report.volumes.size} full=$full " +
            "fallback=${report.fallback} rows=${report.volumes.sumOf { it.rowsRead }} " +
            "ids=${report.volumes.sumOf { it.membersRead }} added=${report.added} changed=${report.changed} " +
            "removed=${report.removed}"
    }
}
