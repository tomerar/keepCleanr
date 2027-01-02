// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.tomerar.keepclear.backup.saf.SafTargets
import io.github.tomerar.keepclear.core.hash.Sha256
import io.github.tomerar.keepclear.engine.classify.FileType
import io.github.tomerar.keepclear.engine.classify.Total
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream

/** REV-16 (S13a): one file the user picked in Android's own file picker, as its provider describes it. */
data class ChosenFile(
    val uri: String,
    val name: String,
    /** Null: the provider doesn't say. */
    val size: Long?,
    val modifiedAt: Long?,
    /** A path-like place to say in words, when it is known. */
    val place: String?,
    /** False: held by another app, and may be in a cloud. Its content is never read. */
    val onPhone: Boolean,
) {
    val type: FileType get() = FileType.of(name)

    /** The part of Android or the app that showed it. */
    internal val shownBy: String get() = uri.substringAfter("://").substringBefore('/')
}

/** What KeepClear may do with picked files: ask about them, and read one. There is no way to change any. */
interface ChosenSource {
    /** Null: gone, or KeepClear may not see it any more. */
    fun look(uri: String): ChosenFile?

    fun open(uri: String): InputStream
}

/** Files with the same content. [maybeOne]: some of them may be one file that Android shows in two places. */
data class SameFiles(val files: List<ChosenFile>, val maybeOne: Boolean)

enum class ChosenPhase { NONE, LOOKING, READY, COMPARING, STOPPED, DONE }

data class ChosenUi(
    val phase: ChosenPhase = ChosenPhase.NONE,
    /** The largest first; those without a known size last. */
    val files: List<ChosenFile> = emptyList(),
    /** Files that were on the list and that KeepClear can't see any more. */
    val gone: Int = 0,
    val same: List<SameFiles> = emptyList(),
    /** Compared so far, of [toCompare]. */
    val compared: Int = 0,
    val toCompare: Int = 0,
    /** Changed, disappeared or couldn't be read while they were compared. */
    val skipped: Int = 0,
) {
    val total: Total get() = Total(files.size, files.sumOf { it.size ?: 0 })
    val unknownSizes: Int get() = files.count { it.size == null }
    val elsewhere: Int get() = files.count { !it.onPhone }
    val comparable: Int get() = candidates(files).sumOf { it.size }

    companion object {
        /** Only files on the phone that have the size of another one are ever read. */
        internal fun candidates(files: List<ChosenFile>): List<List<ChosenFile>> =
            files.filter { it.onPhone && (it.size ?: 0) > 0 }.groupBy { it.size }.values.filter { it.size > 1 }

        internal fun sorted(files: Collection<ChosenFile>): List<ChosenFile> =
            files.sortedWith(compareByDescending<ChosenFile> { it.size ?: -1L }.thenBy { it.name }.thenBy { it.uri })

        /**
         * Android shows one file in several places of its picker ("Downloads", "Images", the phone's folders), each
         * with an address, a name and a date of its own. Only two known places that differ, or two addresses from the
         * same one, are surely two files. Otherwise deleting "one of them" could delete the only one.
         */
        internal fun same(files: List<ChosenFile>): SameFiles = SameFiles(
            files,
            maybeOne = files.any { a ->
                files.any { b -> a.shownBy != b.shownBy && (a.place == null || b.place == null) }
            },
        )
    }
}

class ChosenActions(
    val onPick: () -> Unit = {},
    val onCompare: () -> Unit = {},
    val onStop: () -> Unit = {},
    val onLeave: () -> Unit = {},
    val onOpenSystemDownloads: () -> Unit = {},
)

class ChosenHost(
    val flow: StateFlow<ChosenUi>? = null,
    val value: ChosenUi = ChosenUi(),
    val actions: ChosenActions = ChosenActions(),
)

/**
 * REV-16 (S13a): files the user picked one by one, for what KeepClear can't see by itself. It lists them, and reads
 * their content only after a tap. Nothing is kept: no address, no name and no access outlives the screen. It deletes
 * nothing, because a file picked this way can't be moved to a trash it could come back from.
 */
class ChosenFilesController(
    private val source: ChosenSource,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val _state = MutableStateFlow(ChosenUi())
    val state: StateFlow<ChosenUi> = _state
    private var job: Job? = null

    /** Every address on the list, or about to be. */
    private var asked = emptySet<String>()

    /** What was on the screen before the files were looked at again. */
    private var before = ChosenUi()

    /** The answer of Android's picker; empty when the user left it. The new files join the ones on the list. */
    fun add(uris: List<String>) {
        if (uris.isNotEmpty()) look(asked + uris)
    }

    /** KeepClear is in front again: files may be gone or changed, and access may have ended meanwhile. */
    fun recheck() {
        if (asked.isNotEmpty() && _state.value.phase != ChosenPhase.LOOKING) look(asked)
    }

    private fun look(uris: Set<String>) {
        stop()
        job?.cancel()
        asked = uris
        if (_state.value.phase != ChosenPhase.LOOKING) before = _state.value
        _state.update { it.copy(phase = ChosenPhase.LOOKING) }
        start {
            val seen = withContext(io) {
                uris.mapNotNull { uri ->
                    ensureActive()
                    lookAt(uri)
                }
            }
            // Two addresses of one place are one file ("Documents" is a shortcut of Android's picker).
            val files = ChosenUi.sorted(seen.distinctBy { it.place ?: it.uri })
            val gone = uris.size - seen.size
            asked = files.mapTo(LinkedHashSet()) { it.uri }
            _state.value = when {
                files.isEmpty() -> ChosenUi(gone = gone)

                // The same files, none of them changed: what was found still holds.
                files == before.files -> if (gone > 0) before.copy(gone = gone) else before

                else -> ChosenUi(ChosenPhase.READY, files, gone = gone)
            }
        }
    }

    fun compare() {
        val from = _state.value
        if (from.phase == ChosenPhase.COMPARING || from.phase == ChosenPhase.LOOKING || from.comparable == 0) return
        job?.cancel()
        _state.value = from.copy(
            phase = ChosenPhase.COMPARING,
            same = emptyList(),
            compared = 0,
            toCompare = from.comparable,
            skipped = 0,
        )
        start {
            for (group in ChosenUi.candidates(from.files)) {
                val bySum = LinkedHashMap<String, MutableList<ChosenFile>>()
                for (file in group) {
                    val (sum, now) = withContext(io) { sum(file) to lookAt(file.uri) }
                    val compared = sum != null && now == file
                    if (compared) bySum.getOrPut(sum) { mutableListOf() } += file
                    _state.update { it.with(file, now, compared) }
                }
                val found = bySum.values.filter { it.size > 1 }.map(ChosenUi::same)
                _state.update { it.copy(same = it.same + found) }
            }
            _state.update { it.copy(phase = ChosenPhase.DONE) }
        }
    }

    /** The job is known before its first step runs, so a stop always finds it. */
    private fun start(work: suspend CoroutineScope.() -> Unit) {
        val next = scope.launch(start = CoroutineStart.LAZY, block = work)
        job = next
        next.start()
    }

    /** One more file was read, and this is what it is [now]: gone ones leave the list at once. */
    private fun ChosenUi.with(file: ChosenFile, now: ChosenFile?, read: Boolean): ChosenUi {
        if (now == null) asked = asked - file.uri
        val others = files.filter { it.uri != file.uri }
        return copy(
            files = ChosenUi.sorted(others + listOfNotNull(now)),
            gone = gone + if (now == null) 1 else 0,
            compared = compared + 1,
            skipped = skipped + if (read || now == null) 0 else 1,
        )
    }

    fun stop() {
        if (_state.value.phase != ChosenPhase.COMPARING) return
        job?.cancel()
        _state.update { it.copy(phase = ChosenPhase.STOPPED) }
    }

    /** The user left the screen: the list is forgotten, and so is everything that was kept to compare it with. */
    fun forget() {
        job?.cancel()
        job = null
        asked = emptySet()
        before = ChosenUi()
        _state.value = ChosenUi()
    }

    private fun lookAt(uri: String): ChosenFile? = try {
        source.look(uri)
    } catch (e: CancellationException) {
        throw e
    } catch (e: RuntimeException) {
        // A provider can fail in any way, also with another app's own exception.
        null
    }

    /** The SHA-256 of the whole [file], or null when it can't be read. */
    private suspend fun sum(file: ChosenFile): String? {
        val context = currentCoroutineContext()
        return try {
            source.open(file.uri).use { Sha256.of(it, file.size ?: 0) { context.ensureActive() } }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            null
        } catch (e: RuntimeException) {
            null
        }
    }
}

/** Asks Android for the picked files. The access is for this visit only; KeepClear never asks to keep it. */
class AndroidChosenSource(private val context: Context) : ChosenSource {
    override fun look(uri: String): ChosenFile? {
        val address = uri.toUri()
        return context.contentResolver.query(address, COLUMNS, null, null, null)?.use { c ->
            if (!c.moveToFirst()) return null

            fun <T> value(column: String, read: (Int) -> T): T? =
                c.getColumnIndex(column).takeIf { it >= 0 && !c.isNull(it) }?.let(read)
            val flags = value(Document.COLUMN_FLAGS, c::getInt) ?: 0
            ChosenFile(
                uri = uri,
                name = value(Document.COLUMN_DISPLAY_NAME, c::getString)?.takeIf { it.isNotBlank() } ?: "?",
                size = value(Document.COLUMN_SIZE, c::getLong)?.takeIf { it >= 0 },
                modifiedAt = value(Document.COLUMN_LAST_MODIFIED, c::getLong)?.takeIf { it > 0 },
                place = place(address),
                onPhone = address.authority in ON_PHONE && flags and Document.FLAG_VIRTUAL_DOCUMENT == 0,
            )
        }
    }

    override fun open(uri: String): InputStream =
        context.contentResolver.openInputStream(uri.toUri()) ?: throw IOException("nothing to read")

    /** Where the file is, when Android's own storage, or its Downloads, names it by that. */
    private fun place(uri: Uri): String? {
        val id = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull() ?: return null
        val rest = id.substringAfter(':', "")
        return when (uri.authority to id.substringBefore(':')) {
            SafTargets.EXTERNAL_STORAGE to "primary" -> "$PHONE/$rest"
            SafTargets.EXTERNAL_STORAGE to "home" -> "$PHONE/Documents/$rest"
            DOWNLOADS to "raw" -> rest.takeIf { it.startsWith('/') }
            else -> null
        }
    }

    companion object {
        private const val PHONE = "/storage/emulated/0"
        private const val DOWNLOADS = "com.android.providers.downloads.documents"
        private val COLUMNS = arrayOf(
            Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_SIZE,
            Document.COLUMN_LAST_MODIFIED,
            Document.COLUMN_FLAGS,
        )

        /** Android's own providers for what is on the phone or a card. Any other may fetch a file when it is read. */
        private val ON_PHONE = setOf(
            SafTargets.EXTERNAL_STORAGE,
            DOWNLOADS,
            "com.android.providers.media.documents",
        )
    }
}

/** Android's file picker for several files of any kind that are on the phone, opened at Downloads. */
class PickFiles : ActivityResultContracts.OpenMultipleDocuments() {
    override fun createIntent(context: Context, input: Array<String>): Intent = super.createIntent(context, input)
        .addCategory(Intent.CATEGORY_OPENABLE)
        .putExtra(Intent.EXTRA_LOCAL_ONLY, true)
        .putExtra(
            DocumentsContract.EXTRA_INITIAL_URI,
            DocumentsContract.buildDocumentUri(SafTargets.EXTERNAL_STORAGE, "primary:Download"),
        )

    companion object {
        val ANY = arrayOf("*/*")
    }
}

class ChosenFilesViewModel(application: Application) : AndroidViewModel(application) {
    val controller = ChosenFilesController(AndroidChosenSource(application), viewModelScope)
}
