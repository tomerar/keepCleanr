// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.engine.scan

import io.github.tomerar.keepclear.core.safety.CanonicalPath
import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.core.storage.StorageException
import io.github.tomerar.keepclear.core.storage.StorageGateway
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList

/**
 * Walks storage roots and/or MediaStore and streams [ScanEvent]s (design.md §4 step 1).
 *
 * - Read-only: the scanner never writes; cancelling the flow leaves no state (SCAN-3).
 * - Iterative walk with an explicit stack, no recursion, never follows symlinks (SCAN-6, SEC-6).
 * - Memory is bounded by the directory stack and one batch, not by the number of files (NFR-2).
 * - `Android/data` and `Android/obb` are skipped unless [readRestrictedAppDirs] (Shizuku, v1).
 * - MediaStore rows enrich walked files (favourite, trashed, media id); in MediaStore-only mode
 *   (no file roots) rows become items themselves.
 * - D5: backups are never scanned. Paths in [excluded] (KeepClear's backup folders and the drives they are on)
 *   are skipped, walked or from MediaStore, and so is any folder that holds a file named [skipFoldersWith]
 *   (the marker KeepClear writes into every backup place), with everything inside it.
 */
class Scanner(
    private val gateway: StorageGateway,
    private val mediaSource: MediaSource? = null,
    private val batchSize: Int = 500,
    private val readRestrictedAppDirs: Boolean = false,
    excluded: Collection<String> = emptyList(),
    private val skipFoldersWith: String? = null,
) {
    private val excludedRoots = excluded.mapNotNull { CanonicalPath.of(it) }.distinct()

    /** True when [path] is an excluded folder or inside one (canonical, so case and dots can't sneak past). */
    fun isExcluded(path: String): Boolean {
        if (excludedRoots.isEmpty()) return false
        val canonical = CanonicalPath.of(path) ?: return false
        return excludedRoots.any { canonical == it || canonical.startsWith("$it/") }
    }

    fun scan(roots: List<KPath.Local>, sinceGeneration: Long? = null): Flow<ScanEvent> = flow {
        var incomplete = false
        // A MediaStore that can't answer is not an empty one: the walk goes on without its rows, never as complete.
        val media = try {
            mediaSource?.query(sinceGeneration).orEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            incomplete = true
            emit(ScanEvent.MediaUnavailable(e.javaClass.simpleName))
            emptyList()
        }
        val flagsKnown = !incomplete
        val rows = RowsByPath(media)
        val maxGeneration = media.maxOfOrNull { it.generation }

        var files = 0
        var dirs = 0
        var bytes = 0L
        var symlinks = 0
        val restricted = mutableListOf<String>()
        val batch = ArrayList<ScanItem>(batchSize)

        suspend fun flush() {
            if (batch.isNotEmpty()) {
                emit(ScanEvent.Batch(batch.toList()))
                batch.clear()
                emit(ScanEvent.Progress(dirs, files, bytes))
            }
        }

        for (root in roots) {
            if (isExcluded(root.absolute)) continue
            val stack = ArrayDeque<KPath.Local>().apply { add(root) }
            var lost = false
            while (stack.isNotEmpty() && !lost) {
                currentCoroutineContext().ensureActive()
                val dir = stack.removeLast()
                if (!readRestrictedAppDirs && isRestrictedAppDir(root, dir)) {
                    restricted += dir.absolute
                    continue
                }
                dirs++
                val children = try {
                    gateway.list(dir).toList()
                } catch (e: StorageException.PermissionDenied) {
                    // E10: an unreadable folder (a whole root, or one folder inside it) is skipped and the walk goes
                    // on; the scan is never called complete, so the index keeps what it knew about that folder.
                    flush()
                    emit(ScanEvent.Unreadable(dir.absolute, "permission denied"))
                    incomplete = true
                    // E-PERM-1: if the root can't be read any more either, access was taken back: stop cleanly.
                    if (dir != root && !canList(root)) {
                        emit(ScanEvent.Done(false, files, bytes, symlinks, restricted, maxGeneration))
                        return@flow
                    }
                    continue
                } catch (e: StorageException.Disconnected) {
                    // E10: the drive went away mid-scan (unplugged, card out). Never complete: a complete scan drops
                    // the rows it didn't see, and this drive's rows must stay.
                    flush()
                    emit(ScanEvent.VolumeLost(root.absolute))
                    incomplete = true
                    lost = true
                    continue
                } catch (e: StorageException) {
                    flush()
                    // A folder deleted since its parent was listed is simply gone. Any other failure leaves files
                    // nobody has seen, so the scan isn't complete and the index keeps what it knew (E-STO-6).
                    val gone = e is StorageException.NotFound && dir != root
                    emit(ScanEvent.Unreadable(dir.absolute, e.javaClass.simpleName, gone))
                    if (!gone) incomplete = true
                    continue
                }
                // D5: a backup place (it holds KeepClear's marker): nothing in it is the phone's to clean.
                if (skipFoldersWith != null && children.any { it.isFile && it.name == skipFoldersWith }) continue
                for (child in children) {
                    val childPath = child.path as? KPath.Local ?: continue
                    when {
                        child.isSymlink -> {
                            symlinks++
                        }

                        child.isDirectory -> {
                            if (!isExcluded(childPath.absolute)) stack += childPath
                        }

                        else -> {
                            val row = rows.meet(childPath.absolute)
                            // The same text MediaStore gave, as the same object: one copy of every path is enough.
                            val ref = if (row == null) childPath else KPath.Local(row.path)
                            batch += ScanItem(
                                ref = ref,
                                path = ref.absolute,
                                size = child.size,
                                mtimeMillis = child.mtimeMillis,
                                identity = child.identity,
                                mime = row?.mime,
                                mediaId = row?.id,
                                mediaVolume = row?.volume,
                                isFavorite = row?.isFavorite ?: false,
                                isTrashed = row?.isTrashed ?: false,
                                source = Source.FILE_WALK,
                                flagsKnown = flagsKnown,
                            )
                            files++
                            bytes += child.size
                            if (batch.size >= batchSize) flush()
                        }
                    }
                }
            }
            if (!lost) {
                flush()
                emit(ScanEvent.RootWalked(root.absolute))
            }
        }

        // MediaStore rows not seen by the walk (no file roots, or outside them).
        val walked = roots.map { it.absolute + "/" }
        for (i in media.indices) {
            currentCoroutineContext().ensureActive()
            val row = media[i]
            if (rows.wasMet(i)) continue
            if (isExcluded(row.path)) continue // D5: a backup drive's photos are indexed by MediaStore too
            if (walked.any { row.path.startsWith(it) }) continue // walked root, file gone
            batch += ScanItem(
                ref = KPath.Media(row.volume, row.id),
                path = row.path,
                size = row.size,
                mtimeMillis = row.mtimeMillis,
                mime = row.mime,
                mediaId = row.id,
                isFavorite = row.isFavorite,
                isTrashed = row.isTrashed,
                source = Source.MEDIA_STORE,
            )
            files++
            bytes += row.size
            if (batch.size >= batchSize) flush()
        }
        flush()
        emit(ScanEvent.Done(!incomplete, files, bytes, symlinks, restricted, maxGeneration))
    }

    private suspend fun canList(dir: KPath.Local): Boolean = try {
        gateway.list(dir).take(1).toList()
        true
    } catch (e: StorageException) {
        false
    }

    private fun isRestrictedAppDir(root: KPath.Local, dir: KPath.Local): Boolean {
        val rel = dir.absolute.removePrefix(root.absolute).trimStart('/').lowercase()
        return rel == "android/data" || rel == "android/obb"
    }
}
