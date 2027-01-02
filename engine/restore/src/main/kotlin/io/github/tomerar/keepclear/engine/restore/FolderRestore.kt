// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.engine.restore

import io.github.tomerar.keepclear.backup.BackupTarget
import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.core.storage.Stat
import io.github.tomerar.keepclear.core.storage.StorageException
import io.github.tomerar.keepclear.core.storage.StorageGateway
import kotlinx.coroutines.flow.toList
import java.util.UUID

/**
 * MOVE-27 (S13b): restores into one folder the user picked in Android's own picker, for a build or a phone where
 * KeepClear can't write anywhere else. Every file goes to `KeepClear Restored/<source folder>/<name>` in it, the same
 * names the restore folder has in the other build, so a later restore there finds what is back already.
 *
 * - Only that folder is read and written. Where a file was before is not used, and nothing is claimed about it.
 * - The same checks as every restore ([Restorer], [fetchVerified]): the bytes that arrive and the file read back.
 * - Nothing is replaced: a taken name gets a number, and the same content that is there already isn't written again.
 * - The only files it deletes are its own unfinished ones, also those a phone that turned off left behind here.
 * - When the folder can't be used any more, the restore ends and says so; what is done stays done.
 */
class FolderRestore(
    target: BackupTarget,
    phone: StorageGateway,
    private val folder: KPath,
    /** The folder's own name: one that is called "KeepClear Restored" already doesn't get another one inside. */
    private val folderName: String,
    /** D1: free space where [folder] is. */
    space: SpaceProbe,
    isDryRun: () -> Boolean = { false },
    newId: () -> String = { UUID.randomUUID().toString() },
) : Restorer(target, phone, space, isDryRun, newId) {
    /** What is in one of our folders. [dir] is null while it doesn't exist. Names as Android compares them. */
    private class Shelf(var dir: KPath?, val names: MutableMap<String, Stat>)

    /** Listed once for each restore; every file is looked at again before anything is said or done about it. */
    private val shelves = HashMap<String, Shelf>()
    private var base: KPath? = null

    override suspend fun plan(entries: List<BackupEntry>): List<Placement> {
        shelves.clear()
        base = null
        return super.plan(entries)
    }

    override suspend fun resolve(entry: BackupEntry): Placement {
        RestoreNames.skipReason(entry.name)?.let { return Placement(entry, Where.SKIPPED, null, it) }
        val group = groupFolder(entry)
        val name = safeName(entry.name)
        return inFolder {
            val shelf = try {
                shelf(group)
            } catch (_: StorageException.NotADirectory) {
                // A file has the folder's name. It stays, and each file that would go there fails by itself.
                return@inFolder Placement(entry, Where.RESTORE_FOLDER, "$group/$name")
            }
            for (attempt in 1..MAX_NAME_TRIES) {
                val candidate = numbered(name, attempt)
                val known = shelf.names[key(candidate)] ?: break
                val now = phone.stat(known.path)
                if (now == null) shelf.names.remove(key(candidate))
                if (now == null) break
                if (now.isFile && now.size == entry.line.size && hashOnPhone(now.path) == entry.line.sha256) {
                    return@inFolder Placement(entry, Where.ALREADY_THERE, "$group/$candidate")
                }
            }
            Placement(entry, Where.RESTORE_FOLDER, "$group/$name")
        }
    }

    override suspend fun beforeWriting() = inFolder {
        for (shelf in shelves.values) {
            val own = shelf.names.values.filter { it.isFile && it.name.startsWith(TEMP_PREFIX) }
            for (left in own) {
                removeTemp(phone, left.path)
                shelf.names.remove(key(left.name))
            }
        }
    }

    override suspend fun write(placement: Placement): String? {
        val entry = placement.entry
        requireRoom(entry)
        val group = groupFolder(entry)
        val name = safeName(entry.name)
        return inFolder {
            val shelf = shelf(group)
            val dir = shelf.dir ?: folderIn(base ?: baseFolder(), group).also { shelf.dir = it }
            val temp = fetchVerified(target, phone, entry, dir, tempName()) ?: return@inFolder null
            val done = undoTemp(temp) { nameIt(temp, dir, name, shelf) }
            shelf.names[key(done.name)] = done
            "$group/${done.name}"
        }
    }

    /** Gives the checked copy the first free name; the folder itself refuses one that was taken meanwhile. */
    private suspend fun nameIt(temp: KPath, dir: KPath, name: String, shelf: Shelf): Stat {
        for (attempt in 1..MAX_NAME_TRIES) {
            val candidate = numbered(name, attempt)
            if (key(candidate) in shelf.names) continue
            try {
                val path = phone.rename(temp, dir, candidate)
                return phone.stat(path) ?: throw StorageException.NotFound(path)
            } catch (_: StorageException.AlreadyExists) {
                continue
            }
        }
        throw StorageException.AlreadyExists(dir)
    }

    private suspend fun shelf(group: String): Shelf = shelves.getOrPut(key(group)) {
        val parent = base ?: existingBase()
        val dir = parent?.let { childFolder(it, group) }
        val names = dir?.let { phone.list(it).toList() }.orEmpty()
        Shelf(dir, names.associateByTo(HashMap()) { key(it.name) })
    }

    private suspend fun existingBase(): KPath? =
        (if (key(folderName) == key(FOLDER_NAME)) folder else childFolder(folder, FOLDER_NAME)).also { base = it }

    private suspend fun baseFolder(): KPath = (existingBase() ?: folderIn(folder, FOLDER_NAME)).also { base = it }

    /** The folder called [name] in [parent]. Android's storage doesn't tell "Camera" from "camera". */
    private suspend fun childFolder(parent: KPath, name: String): KPath? =
        phone.list(parent).toList().firstOrNull { key(it.name) == key(name) }?.let {
            if (it.isDirectory) it.path else throw StorageException.NotADirectory(it.path)
        }

    private suspend fun folderIn(parent: KPath, name: String): KPath =
        childFolder(parent, name) ?: phone.mkdir(parent, name)

    /**
     * A failure while the folder is fine belongs to one file, or to the backup's place. When the folder itself can't
     * be looked at any more, no other file can go there either.
     */
    private suspend fun <T> inFolder(block: suspend () -> T): T = try {
        block()
    } catch (e: StorageException) {
        if (runCatching { phone.stat(folder) }.getOrNull()?.isDirectory == true) throw e
        throw RestoreFolderGone()
    }

    companion object {
        /** What Android's own storage doesn't allow in a name; it would change it by itself, to another one. */
        private val NOT_ALLOWED = Regex("[\"*/:<>?\\\\|\\x00-\\x1F\\x7F]")

        private fun key(name: String) = name.lowercase()

        private fun numbered(name: String, attempt: Int) = if (attempt == 1) name else Restorer.numbered(name, attempt)

        /** [name] as the folder can hold it, with room for a number. */
        internal fun safeName(name: String): String {
            val clean = name.replace(NOT_ALLOWED, "_").trimEnd('.', ' ').ifEmpty { "_" }
            if (clean.toByteArray().size <= MAX_BYTES) return clean
            val dot = clean.lastIndexOf('.').takeIf { it > 0 && clean.length - it <= MAX_EXTENSION }
            val end = dot?.let { clean.substring(it) }.orEmpty()
            val start = clean.removeSuffix(end)
            var length = start.length
            while (start.substring(0, length).toByteArray().size + end.toByteArray().size > MAX_BYTES) length--
            // Never half of a character that takes two places.
            if (length > 0 && start[length - 1].isHighSurrogate()) length--
            return start.substring(0, length).trimEnd('.', ' ').ifEmpty { "_" } + end
        }

        /** 255 is the limit of the storage; " (100)" has to fit. */
        private const val MAX_BYTES = 240
        private const val MAX_EXTENSION = 10
    }
}
