// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.engine.restore

import io.github.tomerar.keepclear.backup.BackupTarget
import io.github.tomerar.keepclear.core.hash.Sha256
import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.core.storage.StorageException
import io.github.tomerar.keepclear.core.storage.StorageGateway
import io.github.tomerar.keepclear.engine.move.Manifest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** S13b: the folder the user chose can't be used any more: taken back, unplugged or removed. */
class RestoreFolderGone : java.io.IOException("the chosen folder is gone")

/** What a backup holds, by its own (untrusted) list. Needs no place to restore to. */
class BackupReader(private val target: BackupTarget) {
    /**
     * Device folders on the target that hold a manifest (a drive may hold several phones' backups), in its KeepClear
     * folder; or right there, when the user picked the KeepClear folder itself.
     */
    suspend fun backups(): List<String> =
        manifestsIn(RestoreEngine.ROOT).ifEmpty { manifestsIn("") }

    private suspend fun manifestsIn(dir: String): List<String> = runCatching { target.list(dir) }
        .getOrDefault(emptyList())
        .filter { it.isDirectory }
        .map { if (dir.isEmpty()) it.name else "$dir/${it.name}" }
        .filter { runCatching { target.stat("$it/${Manifest.JSONL}") }.getOrNull()?.isFile == true }
        .sorted()

    /** The valid entries of one backup's manifest; lines that fail the strict parse are dropped (E-SEC-5). */
    suspend fun catalog(rootRel: String): List<BackupEntry>? {
        val lines = runCatching { target.openRead("$rootRel/${Manifest.JSONL}").use { Manifest.readLines(it) } }
            .getOrNull() ?: return null
        return lines.drop(1).mapNotNull { raw -> Manifest.parseLine(raw, rootRel)?.let { BackupEntry(rootRel, it) } }
            .distinctBy { it.line.rel }
    }
}

/**
 * What every restore has in common, wherever the files go: asking for room before anything starts and before each
 * file, test mode, one file after the other with its result, and a stop that keeps what is done. Where a file goes
 * and how it gets its name is [resolve] and [write].
 */
abstract class Restorer(
    protected val target: BackupTarget,
    /** Where files are written: the phone by path, or a folder the user chose. */
    protected val phone: StorageGateway,
    private val space: SpaceProbe,
    private val isDryRun: () -> Boolean,
    private val newId: () -> String,
) {
    /** Where [entry] goes, or that it is there already or never goes. Nothing is written. */
    abstract suspend fun resolve(entry: BackupEntry): Placement

    /** Something is about to be written: not in test mode, and not when it doesn't fit. */
    protected open suspend fun beforeWriting() = Unit

    /** Brings one file back to [placement], checked; its final place, or null when the backup's copy is damaged. */
    protected abstract suspend fun write(placement: Placement): String?

    /** [BackupReader.backups] */
    suspend fun backups(): List<String> = BackupReader(target).backups()

    /** [BackupReader.catalog] */
    suspend fun catalog(rootRel: String): List<BackupEntry>? = BackupReader(target).catalog(rootRel)

    /** Where every entry would go, for the catalog (D2), including what is already on the phone. */
    open suspend fun plan(entries: List<BackupEntry>): List<Placement> = entries.map { resolve(it) }

    /**
     * D1: whether [placements] fit with the reserve left free. Skipped files and files already on the phone
     * (proven by [resolve]'s size and SHA-256 check) need no room.
     */
    suspend fun roomCheck(placements: List<Placement>): RoomCheck = RoomCheck(
        needed = placements.filter { it.writes }.sumOf { it.entry.line.size },
        space = runCatching { space.measure() }.getOrNull(),
    )

    /** D1 test mode: what [restore] would do, without writing anything. */
    suspend fun preview(entries: List<BackupEntry>): RestorePreview = preview(plan(entries))

    private fun preview(placements: List<Placement>) = RestorePreview(
        toOriginal = placements.count { it.where == Where.ORIGINAL },
        toRestoreFolder = placements.count { it.where == Where.RESTORE_FOLDER },
        skipped = placements.count { it.where == Where.SKIPPED },
        bytes = placements.filter { it.writes }.sumOf { it.entry.line.size },
        alreadyThere = placements.count { it.where == Where.ALREADY_THERE },
    )

    suspend fun restore(entries: List<BackupEntry>, onProgress: (Int) -> Unit = {}): RestoreReport {
        val placements = try {
            plan(entries)
        } catch (e: RestoreFolderGone) {
            return RestoreReport(folderGone = true)
        }
        if (isDryRun()) return RestoreReport(simulated = preview(placements))
        val room = roomCheck(placements)
        if (!room.fits) return RestoreReport(notEnoughRoom = room)
        beforeWriting()
        val restored = mutableListOf<String>()
        var restoredBytes = 0L
        var already = 0
        var damaged = 0
        var redirected = 0
        var failed = 0
        var skipped = 0

        fun report(
            interrupted: Boolean = false,
            lowSpace: Boolean = false,
            folderGone: Boolean = false,
        ) = RestoreReport(
            restored,
            already,
            damaged,
            redirected,
            failed,
            interrupted = interrupted,
            skipped = skipped,
            stoppedLowSpace = lowSpace,
            folderGone = folderGone,
            restoredBytes = restoredBytes,
        )
        for ((index, entry) in entries.withIndex()) {
            currentCoroutineContext().ensureActive()
            try {
                when (val outcome = restoreOne(entry)) {
                    is Outcome.Restored -> {
                        restored += outcome.path
                        restoredBytes += entry.line.size
                        if (outcome.redirected) redirected++
                    }

                    Outcome.AlreadyThere -> {
                        already++
                    }

                    Outcome.Damaged -> {
                        damaged++
                    }

                    Outcome.Skipped -> {
                        skipped++
                    }
                }
            } catch (e: StorageException.Disconnected) {
                return report(interrupted = true)
            } catch (e: OutOfRoom) {
                return report(lowSpace = true)
            } catch (e: RestoreFolderGone) {
                return report(folderGone = true)
            } catch (e: java.io.IOException) {
                // Any other storage or stream failure (e.g. the phone is full): this file failed, go on (PR #26).
                failed++
            }
            onProgress(index + 1)
        }
        return report()
    }

    private sealed interface Outcome {
        data class Restored(val path: String, val redirected: Boolean) : Outcome

        data object AlreadyThere : Outcome

        data object Damaged : Outcome

        data object Skipped : Outcome
    }

    /** D1: free space reached the reserve; the restore stops before this file. */
    private class OutOfRoom : Exception()

    private suspend fun restoreOne(entry: BackupEntry): Outcome {
        // Resolved again right before acting (SAFETY-6): the phone may have changed since the plan.
        val placement = resolve(entry)
        when (placement.where) {
            Where.SKIPPED -> return Outcome.Skipped
            Where.ALREADY_THERE -> return Outcome.AlreadyThere
            Where.ORIGINAL, Where.RESTORE_FOLDER -> Unit
        }
        if (!isWhole(target, entry)) return Outcome.Damaged
        val path = write(placement) ?: return Outcome.Damaged
        return Outcome.Restored(path, placement.where == Where.RESTORE_FOLDER)
    }

    /** D1: measured again right before writing; stop cleanly instead of eating into the reserve. */
    protected suspend fun requireRoom(entry: BackupEntry) {
        val now = runCatching { space.measure() }.getOrNull()
        currentCoroutineContext().ensureActive()
        if (now == null || entry.line.size > now.room) throw OutOfRoom()
    }

    /** Runs the last step of a copy; when it fails or is stopped, the unfinished file [temp] goes. */
    protected suspend fun <T> undoTemp(temp: KPath, step: suspend () -> T): T = try {
        step()
    } catch (e: java.io.IOException) {
        removeTemp(phone, temp)
        throw e
    } catch (e: kotlinx.coroutines.CancellationException) {
        removeTemp(phone, temp)
        throw e
    }

    /** A backup's source folder as a folder name; it can't make the folder hidden. */
    protected fun groupFolder(entry: BackupEntry): String = entry.group.trimStart('.').ifEmpty { "Other" }

    protected fun tempName(): String = "$TEMP_PREFIX${newId()}"

    protected suspend fun hashOnPhone(path: KPath): String? =
        runCatching { phone.openRead(path).use { Sha256.of(it) } }.getOrNull()

    companion object {
        /** The folder restored files go to when they don't go back where they were. */
        const val FOLDER_NAME = "KeepClear Restored"
        internal const val MAX_NAME_TRIES = 100

        internal fun numbered(name: String, n: Int): String {
            val dot = name.lastIndexOf('.').takeIf { it > 0 }
            return if (dot == null) "$name ($n)" else "${name.substring(0, dot)} ($n)${name.substring(dot)}"
        }
    }
}
