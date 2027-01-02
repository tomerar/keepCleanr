// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.engine.restore

import io.github.tomerar.keepclear.backup.BackupTarget
import io.github.tomerar.keepclear.core.hash.Sha256
import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.core.storage.StorageException
import io.github.tomerar.keepclear.core.storage.StorageGateway
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.security.MessageDigest

/** KeepClear's own unfinished copies on the phone start with this. */
internal const val TEMP_PREFIX = ".kc-restore-"

private const val BUFFER = 256 * 1024

/** D1: the place sent more bytes than the manifest says the file has. */
private class TooLong : Exception()

/** Whether the place still has [entry]'s file, with the size the manifest gives. */
internal suspend fun isWhole(target: BackupTarget, entry: BackupEntry): Boolean =
    target.stat(entry.targetRel)?.let { it.isFile && it.size == entry.line.size } == true

/**
 * The one way a file comes back from a backup, for a restore and for a trial: [entry] is read from [target] into
 * [tempPath], KeepClear's own new file. True only when the bytes read and the file on the phone, read again, both have
 * the manifest's SHA-256; false when the backup's copy is another one, and an error when the phone failed. In all these
 * cases, and when it is stopped, [tempPath] is gone afterwards.
 */
internal suspend fun fetchVerified(
    target: BackupTarget,
    phone: StorageGateway,
    entry: BackupEntry,
    tempPath: KPath.Local,
): Boolean {
    val digest = MessageDigest.getInstance("SHA-256")
    val same = try {
        phone.create(tempPath.parent!!, tempPath.name).use { out ->
            target.openRead(entry.targetRel).use { input ->
                val buf = ByteArray(BUFFER)
                var total = 0L
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    // D1: never write past the size the manifest gives (a hostile server can stream forever).
                    if (total > entry.line.size) throw TooLong()
                    digest.update(buf, 0, n)
                    out.write(buf, 0, n)
                }
            }
        }
        // What the place sent must match the manifest, and the file on the phone must match again. If only the second
        // one differs, the phone failed, not the backup.
        val sent = digest.digest().joinToString("") { "%02x".format(it) } == entry.line.sha256
        if (sent && phone.openRead(tempPath).use { Sha256.of(it) } != entry.line.sha256) {
            throw StorageException.Io(tempPath, message = "the phone reads back something else")
        }
        sent
    } catch (e: TooLong) {
        false
    } catch (e: IOException) {
        // Includes raw stream failures (a full phone): never leave a partial temporary file behind.
        removeTemp(phone, tempPath)
        throw e
    } catch (e: CancellationException) {
        removeTemp(phone, tempPath)
        throw e
    }
    if (!same) removeTemp(phone, tempPath)
    return same
}

/** Also after a stop: the phone's storage refuses every call of a cancelled coroutine, and the file would stay. */
internal suspend fun removeTemp(phone: StorageGateway, tempPath: KPath.Local) {
    withContext(NonCancellable) { runCatching { phone.delete(tempPath) } }
}
