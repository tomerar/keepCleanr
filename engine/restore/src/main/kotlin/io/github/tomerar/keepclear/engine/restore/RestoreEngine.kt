// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.engine.restore

import io.github.tomerar.keepclear.backup.BackupTarget
import io.github.tomerar.keepclear.core.hash.Sha256
import io.github.tomerar.keepclear.core.safety.ProtectedPaths
import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.core.storage.StorageException
import io.github.tomerar.keepclear.core.storage.StorageGateway
import io.github.tomerar.keepclear.engine.move.Manifest
import io.github.tomerar.keepclear.engine.trash.RestorePathValidator
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

/** One file listed in a backup's manifest (MOVE-17). Everything in it is untrusted until checked. */
data class BackupEntry(
    /** The device folder on the target, e.g. `KeepClear/OnePlus 10T`. */
    val rootRel: String,
    val line: Manifest.Line,
) {
    val targetRel: String get() = "$rootRel/${line.rel}"

    /** The source group folder the backup used (`Camera`, `WhatsApp Images`, …): first segment of [Manifest.Line.rel]. */
    val group: String get() = line.rel.substringBefore('/')

    /** Year-month of the original file, for grouping (UTC). */
    val month: String get() = Instant.ofEpochMilli(line.mtime).atOffset(ZoneOffset.UTC).let {
        "%04d-%02d".format(it.year, it.monthValue)
    }

    val name: String get() = line.rel.substringAfterLast('/')
}

/** Result of restoring a selection (MOVE-17). */
data class RestoreReport(
    /** Absolute paths written on the phone (for MediaStore re-indexing). */
    val restored: List<String> = emptyList(),
    /** Already on the phone with the same content: nothing written. */
    val alreadyThere: Int = 0,
    /** The copy on the drive doesn't match the manifest (or is missing, or is longer than it says): nothing written. */
    val damaged: Int = 0,
    /** Put into the restore folder instead of the original place (unsafe, unknown, taken or on another volume). */
    val redirected: Int = 0,
    val failed: Int = 0,
    /** The drive went away mid-restore: what is done stays done, the rest can be restored again. */
    val interrupted: Boolean = false,
    /** D2: hidden files and programs in the manifest, never written anywhere. */
    val skipped: Int = 0,
    /** D1: the selection didn't fit before starting (or free space couldn't be measured): nothing was written. */
    val notEnoughRoom: RoomCheck? = null,
    /** D1: free space fell to the reserve mid-restore: what is done stays done, the rest was not started. */
    val stoppedLowSpace: Boolean = false,
    /** S13b: the folder the user chose can't be used any more (taken back, unplugged, removed). The same applies. */
    val folderGone: Boolean = false,
    /** D1, SAFETY-9: test mode. Nothing was written; this is what would have happened. */
    val simulated: RestorePreview? = null,
    /** Owner brief H3 item 4: the size of the files in [restored] (the activity history shows it). */
    val restoredBytes: Long = 0,
)

/** Free space on the phone's shared storage (D1). Measured by the app (`StorageManager.getAllocatableBytes`). */
data class Space(val allocatable: Long, val total: Long) {
    /** D1: what restoring always leaves free, so the phone keeps working: 5% of the storage, at least 1 GB. */
    val reserve: Long get() = maxOf(total / 20, MIN_RESERVE)

    /** How much may be restored now without eating into [reserve]. */
    val room: Long get() = (allocatable - reserve).coerceAtLeast(0)

    companion object {
        /** Decimal, like Android's Settings (1 GB = 1000³ bytes). */
        const val MIN_RESERVE = 1_000_000_000L
    }
}

/** Port: measures [Space]; keeps the engine pure JVM (D1). Null when it can't be measured. */
fun interface SpaceProbe {
    suspend fun measure(): Space?
}

/**
 * D2 port: whether KeepClear on **this phone** moved a file away from [src] whose content had this [sha256] (a
 * MoveJob/MoveFile record). Only then is the manifest's `src` used as the place to put the file back.
 */
fun interface MoveRecords {
    suspend fun movedFrom(src: String, sha256: String): Boolean

    companion object {
        /** No records: every file goes to the restore folder. */
        val NONE = MoveRecords { _, _ -> false }
    }
}

/** D1: needed bytes against the room there is. [space] null = couldn't measure, which never fits. */
data class RoomCheck(val needed: Long, val space: Space?) {
    val fits: Boolean get() = space != null && needed <= space.room
}

/**
 * D1 test mode: what restoring would do. [bytes] counts only the files that would be written; files already on
 * the phone with the same content ([alreadyThere]) and skipped ones are not.
 */
data class RestorePreview(
    val toOriginal: Int,
    val toRestoreFolder: Int,
    val skipped: Int,
    val bytes: Long,
    val alreadyThere: Int = 0,
) {
    val files: Int get() = toOriginal + toRestoreFolder
}

/** Where one backed-up file would go (D2). */
enum class Where {
    ORIGINAL,
    RESTORE_FOLDER,

    /** Already on the phone with the same content (same size and SHA-256): nothing is written. */
    ALREADY_THERE,
    SKIPPED,
}

/** Why a file from a backup is never written to the phone (D2). */
enum class RestoreSkip {
    /** A name that starts with a dot (`.nomedia` would hide a whole folder from the gallery). */
    HIDDEN_FILE,

    /** An app or program (`.apk`, `.sh`, `.exe`, …). */
    PROGRAM,
}

data class Placement(val entry: BackupEntry, val where: Where, val path: String?, val skip: RestoreSkip? = null) {
    /** Whether restoring writes this file (and so needs room for it). */
    val writes: Boolean get() = where == Where.ORIGINAL || where == Where.RESTORE_FOLDER
}

/**
 * D2: which names a backup may put back. Pure and table-driven. Hidden files and programs are never written;
 * anything that isn't a known photo, video, audio or document type goes only to the restore folder.
 */
object RestoreNames {
    private val MEDIA_AND_DOCUMENTS = setOf(
        // Photos
        "jpg",
        "jpeg",
        "png",
        "gif",
        "webp",
        "heic",
        "heif",
        "avif",
        "bmp",
        "dng",
        "tif",
        "tiff",
        "cr2",
        "cr3",
        "nef",
        "arw",
        "orf",
        "rw2",
        "raf",
        // Videos
        "mp4",
        "m4v",
        "mov",
        "3gp",
        "3g2",
        "mkv",
        "webm",
        "avi",
        "mts",
        "m2ts",
        // Audio and voice notes
        "mp3",
        "m4a",
        "aac",
        "ogg",
        "oga",
        "opus",
        "wav",
        "flac",
        "amr",
        "awb",
        "mid",
        "midi",
        // Documents
        "pdf",
        "txt",
        "doc",
        "docx",
        "xls",
        "xlsx",
        "ppt",
        "pptx",
        "odt",
        "ods",
        "odp",
        "rtf",
        "csv",
        "epub",
        "vcf",
    )
    private val PROGRAMS = setOf(
        "apk",
        "apks",
        "apkm",
        "xapk",
        "aab",
        "dex",
        "odex",
        "oat",
        "jar",
        "so",
        "elf",
        "bin",
        "sh",
        "bash",
        "zsh",
        "py",
        "pl",
        "rb",
        "js",
        "mjs",
        "jsx",
        "vbs",
        "ps1",
        "bat",
        "cmd",
        "com",
        "exe",
        "msi",
        "scr",
        "dll",
        "app",
        "dmg",
        "pkg",
        "deb",
        "rpm",
        "run",
        "desktop",
        "lnk",
    )

    /** Lower-case extension, ignoring trailing dots and spaces ("x.apk." is an `apk`). */
    fun extension(name: String): String = name.trimEnd('.', ' ').substringAfterLast('.', "").lowercase()

    fun skipReason(name: String): RestoreSkip? = when {
        name.startsWith('.') -> RestoreSkip.HIDDEN_FILE
        extension(name) in PROGRAMS -> RestoreSkip.PROGRAM
        else -> null
    }

    fun isKnownMediaType(name: String): Boolean = skipReason(name) == null && extension(name) in MEDIA_AND_DOCUMENTS
}

/**
 * MOVE-17: lists a backup from its manifest and copies selected files back to where they were ([Restorer]).
 *
 * - The manifest is untrusted (SEC-3, E-SEC-5): only lines that parse strictly are offered.
 * - D2: the manifest's `src` is used only when KeepClear on this phone moved a file with the same SHA-256 away
 *   from there ([records]), its name equals the backed-up name, it is a photo/video/audio/document type and
 *   [RestorePathValidator] accepts it (inside [volumeRoot], not PROTECTED, not the trash, real folders);
 *   otherwise the file goes to [restoreDirRel] (`Pictures/KeepClear Restored`). Hidden files and programs are
 *   skipped ([RestoreNames]).
 * - D1: never fills the phone. The selection must fit with [Space.reserve] left over before anything starts,
 *   free space is measured again before each file (stop cleanly at the reserve), and a read from the drive
 *   never goes past the manifest's size for that file (a hostile server could stream forever).
 * - D1, SAFETY-9: in test mode ([isDryRun]) nothing is written; the report says what would have been.
 * - **Never overwrites:** a taken name gets a free one in the restore folder; a file already there with the same
 *   content is left alone.
 * - Each copy is checked twice: the bytes read from the drive must match the manifest's SHA-256 while copying,
 *   and the file on the phone is read back and must match again before it is given its final name.
 * - Nothing on the phone is deleted, except KeepClear's own temporary file of a failed copy.
 */
class RestoreEngine(
    target: BackupTarget,
    phone: StorageGateway,
    private val protectedPaths: ProtectedPaths,
    /** The phone's shared storage, e.g. `/storage/emulated/0`. */
    private val volumeRoot: String,
    /** D1: free space on [volumeRoot]. */
    space: SpaceProbe,
    /** D2: what KeepClear moved off this phone. */
    private val records: MoveRecords = MoveRecords.NONE,
    /** D1, SAFETY-9: test mode, read at the start of every [restore]. */
    isDryRun: () -> Boolean = { false },
    private val restoreDirRel: String = RESTORE_DIR,
    newId: () -> String = { UUID.randomUUID().toString() },
) : Restorer(target, phone, space, isDryRun, newId) {
    private val validator = RestorePathValidator(protectedPaths)

    /** D2: where [entry] would go: its original path only when every check passes, else the restore folder. */
    suspend fun placement(entry: BackupEntry): Placement {
        RestoreNames.skipReason(entry.name)?.let { return Placement(entry, Where.SKIPPED, null, it) }
        val original = entry.line.src
        val honoured = original.startsWith("$volumeRoot/") &&
            original.substringAfterLast('/') == entry.name &&
            RestoreNames.isKnownMediaType(entry.name) &&
            validator.check(original, volumeRoot, phone) == null &&
            records.movedFrom(original, entry.line.sha256)
        return if (honoured) {
            Placement(entry, Where.ORIGINAL, original)
        } else {
            Placement(entry, Where.RESTORE_FOLDER, restoreFolderPath(entry))
        }
    }

    /**
     * The one decision the catalog, test mode, the room check and [restore] share (PR #42 review): [placement],
     * then what is already on the phone. An original place taken by another file sends the file to the restore
     * folder; the same content (size and SHA-256) at the destination, or at one of its numbered names in the
     * restore folder, is [Where.ALREADY_THERE] and needs neither writing nor room.
     */
    override suspend fun resolve(entry: BackupEntry): Placement {
        val placement = placement(entry)
        if (placement.where == Where.SKIPPED) return placement
        var destination = placement.path!!
        var where = placement.where
        val existing = phone.stat(KPath.Local(destination))
        if (existing != null) {
            if (existing.isFile && existing.size == entry.line.size &&
                hashOnPhone(KPath.Local(destination)) == entry.line.sha256
            ) {
                return Placement(entry, Where.ALREADY_THERE, destination)
            }
            // Taken by something else: never overwrite, use the restore folder instead.
            destination = restoreFolderPath(entry)
            where = Where.RESTORE_FOLDER
        }
        // Restored there before (an earlier or interrupted run)? Then it is already there, not copied again.
        if (where == Where.RESTORE_FOLDER) {
            sameInRestoreFolder(destination, entry)?.let { return Placement(entry, Where.ALREADY_THERE, it) }
        }
        return Placement(entry, where, destination)
    }

    override suspend fun write(placement: Placement): String? {
        val destination = placement.path!!
        if (placement.where == Where.RESTORE_FOLDER) {
            val reason = validator.check(destination, volumeRoot, phone)
            if (reason != null) throw StorageException.Unsupported(KPath.Local(destination), reason)
        }
        requireRoom(placement.entry)
        val dest = KPath.Local(destination)
        val dir = mkdirs(dest.parent!!)
        val temp = fetchVerified(target, phone, placement.entry, dir, tempName()) ?: return null
        return undoTemp(temp) { rename(temp as KPath.Local, dir, dest.name) }
    }

    /** `Pictures/KeepClear Restored/<group>/<name>`. */
    private fun restoreFolderPath(entry: BackupEntry): String =
        "$volumeRoot/$restoreDirRel/${groupFolder(entry)}/${entry.name}"

    /** [destination] or one of its numbered names ("x (2).jpg") if it already holds this exact file, else null. */
    private suspend fun sameInRestoreFolder(destination: String, entry: BackupEntry): String? {
        val dest = KPath.Local(destination)
        val dir = dest.parent ?: return null
        for (attempt in 1..MAX_NAME_TRIES) {
            val candidate = dir.child(if (attempt == 1) dest.name else numbered(dest.name, attempt))
            val stat = phone.stat(candidate) ?: return null
            if (stat.isFile && stat.size == entry.line.size && hashOnPhone(candidate) == entry.line.sha256) {
                return candidate.absolute
            }
        }
        return null
    }

    /** Gives the temp file its final name, or the next free one ("name (2).jpg"); never overwrites. */
    private suspend fun rename(temp: KPath.Local, dir: KPath.Local, name: String): String {
        for (attempt in 1..MAX_NAME_TRIES) {
            val candidate = if (attempt == 1) name else numbered(name, attempt)
            try {
                return (phone.rename(temp, dir, candidate) as KPath.Local).absolute
            } catch (_: StorageException.AlreadyExists) {
                continue
            }
        }
        throw StorageException.AlreadyExists(dir.child(name))
    }

    private suspend fun mkdirs(dir: KPath.Local): KPath.Local {
        val root = KPath.Local(volumeRoot)
        if (!dir.isInside(root)) throw StorageException.Unsupported(dir, "outside the phone's storage")
        var current = root
        for (segment in dir.absolute.removePrefix("$volumeRoot/").split('/')) {
            val next = current.child(segment)
            val stat = phone.stat(next)
            when {
                stat == null -> phone.mkdir(current, segment)
                !stat.isDirectory -> throw StorageException.NotADirectory(next)
            }
            current = next
        }
        return current
    }

    companion object {
        const val ROOT = "KeepClear"
        const val RESTORE_DIR = "Pictures/$FOLDER_NAME"
    }
}
