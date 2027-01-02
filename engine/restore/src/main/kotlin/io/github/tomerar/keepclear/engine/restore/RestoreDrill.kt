// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.engine.restore

import io.github.tomerar.keepclear.backup.BackupTarget
import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.core.storage.StorageException
import io.github.tomerar.keepclear.core.storage.StorageGateway
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.toList
import java.util.UUID
import kotlin.random.Random

/**
 * What a trial restore found (maintenance S8a, MOVE-26). It is true for the [tried] files and says nothing about the
 * others, and it never counts as a check of the backup: freeing originals asks for its own proof (SAFETY-5).
 */
data class DrillReport(
    /** Files the trial chose. Fewer are counted below when it was [interrupted]. */
    val tried: Int = 0,
    val fine: Int = 0,
    /** Missing on the place, or not the same bytes as when they were backed up. */
    val damaged: Int = 0,
    /** The phone couldn't write or read its own copy: nothing is known about the backup. */
    val failed: Int = 0,
    val bytes: Long = 0,
    /** The place went away: what was tried before is counted, the rest isn't known. */
    val interrupted: Boolean = false,
    /** No readable list of files, or nothing in it that could be restored. */
    val noBackup: Boolean = false,
    /** The smallest choice doesn't fit with the reserve left free (or free space couldn't be measured). */
    val notEnoughRoom: Boolean = false,
) {
    /** Every chosen file came back exactly as it was. */
    val passed: Boolean get() = tried > 0 && fine == tried && !interrupted
}

/**
 * Restores a few files of a backup into [scratch], KeepClear's own folder, with the same reading, limits and two
 * checks as a real restore ([fetchVerified]), and removes these copies again. No file of the user is read, written or
 * replaced, so it needs no access to the phone's files and runs in test mode and in the `play` build too.
 */
class RestoreDrill(
    private val target: BackupTarget,
    private val phone: StorageGateway,
    private val scratch: KPath.Local,
    private val space: SpaceProbe,
    private val random: Random = Random.Default,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    suspend fun run(
        entries: List<BackupEntry>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): DrillReport {
        val chosen = choose(entries, random)
        if (chosen.isEmpty()) return DrillReport(noBackup = true)
        // First, so the room a practice was ended in is there again for this one.
        removeLeftovers()
        val room = runCatching { space.measure() }.getOrNull()?.room
        // One copy at a time is on the phone, so the largest one has to fit.
        if (room == null || chosen.maxOf { it.line.size } > room) return DrillReport(notEnoughRoom = true)
        var report = DrillReport(tried = chosen.size)
        for ((index, entry) in chosen.withIndex()) {
            onProgress(index, chosen.size)
            report = try {
                if (tryOne(entry)) {
                    report.copy(fine = report.fine + 1, bytes = report.bytes + entry.line.size)
                } else {
                    report.copy(damaged = report.damaged + 1)
                }
            } catch (e: StorageException.Disconnected) {
                return report.copy(interrupted = true)
            } catch (e: java.io.IOException) {
                report.copy(failed = report.failed + 1)
            }
        }
        // A stopped trial has no result.
        currentCoroutineContext().ensureActive()
        onProgress(chosen.size, chosen.size)
        return report
    }

    /** A trial the phone ended in the middle can leave one copy behind. */
    private suspend fun removeLeftovers() {
        runCatching { phone.list(scratch).toList() }.getOrDefault(emptyList())
            .mapNotNull { it.path as? KPath.Local }
            .filter { it.name.startsWith(TEMP_PREFIX) }
            .forEach { removeTemp(phone, it) }
    }

    private suspend fun tryOne(entry: BackupEntry): Boolean {
        // The name on the phone is KeepClear's own; nothing of the (untrusted) list becomes part of a path here.
        val tempPath = scratch.child("$TEMP_PREFIX${newId()}")
        val same = isWhole(target, entry) && fetchVerified(target, phone, entry, tempPath)
        if (same) removeTemp(phone, tempPath)
        return same
    }

    companion object {
        const val FILES = 3

        /** A trial is meant to take a minute over Wi-Fi: the chosen files together stay below this. */
        const val BUDGET = 200_000_000L

        /**
         * Up to [FILES] files a restore would bring back, by chance, so the next trial tries others: first from
         * different folders and kinds, together within [BUDGET]. If every file is larger, the smallest one.
         */
        fun choose(entries: List<BackupEntry>, random: Random): List<BackupEntry> {
            // A copy that was damaged and made again is listed twice, and the later line is the one that counts.
            val possible = entries.filter { it.line.size > 0 && RestoreNames.skipReason(it.name) == null }
                .asReversed().distinctBy { it.line.sha256 }
            val mixed = possible.filter { it.line.size <= BUDGET }.shuffled(random)
            if (mixed.isEmpty()) return listOfNotNull(possible.minByOrNull { it.line.size })
            val different = mixed.distinctBy { it.group to RestoreNames.extension(it.name) }
            val chosen = mutableListOf<BackupEntry>()
            for (entry in different + (mixed - different.toSet())) {
                if (chosen.size == FILES) break
                if (chosen.sumOf { it.line.size } + entry.line.size <= BUDGET) chosen += entry
            }
            return chosen
        }
    }
}
