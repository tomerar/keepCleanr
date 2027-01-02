// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.tomerar.keepclear.core.safety.Confirmation
import io.github.tomerar.keepclear.core.storage.StorageGateway
import io.github.tomerar.keepclear.engine.classify.ClassificationSummary
import io.github.tomerar.keepclear.engine.classify.ClassifiedItem
import io.github.tomerar.keepclear.engine.classify.Total
import io.github.tomerar.keepclear.engine.enrich.CopyCandidates
import io.github.tomerar.keepclear.engine.enrich.CopyGroup
import io.github.tomerar.keepclear.engine.enrich.CopySearch
import io.github.tomerar.keepclear.engine.enrich.Evidence
import io.github.tomerar.keepclear.engine.enrich.ExactCopy
import io.github.tomerar.keepclear.engine.enrich.ExactCopySearch
import io.github.tomerar.keepclear.engine.enrich.HashCache
import io.github.tomerar.keepclear.engine.enrich.Stays
import io.github.tomerar.keepclear.engine.scan.ScanItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class CopiesPhase { READY, RUNNING, STOPPED, DONE }

/** S10c: what the "Exact copies" screen shows. */
data class CopiesUi(
    val phase: CopiesPhase = CopiesPhase.READY,
    /** Files that have the size of another one: all a search can read. Null while that isn't known. */
    val toCompare: Total? = null,
    val search: CopySearch? = null,
    /** What was found, as far as the latest scan still has it, unchanged. */
    val groups: List<CopyGroup> = emptyList(),
    /** It stopped, or didn't start, because KeepClear is moving or backing up files. */
    val waits: Boolean = false,
    internal val run: Int = 0,
) {
    /** Every copy but one of each group that can go. A possibility, not space that is free. */
    val extra: Total
        get() = groups.fold(Total()) { t, g -> Total(t.files + g.extra.files, t.bytes + g.extra.bytes) }

    /** What the plan needs to know about the [chosen] copies (SAFETY-8). */
    fun evidence(chosen: Set<String>): Map<String, Evidence> =
        groups.fold(emptyMap()) { all, group -> all + group.evidence(chosen) }
}

class CopiesActions(
    /** The screen is shown: only now is worked out what there is to compare. */
    val onOpen: () -> Unit = {},
    val onStart: () -> Unit = {},
    val onStop: () -> Unit = {},
    val onRemove: (List<ClassifiedItem>, Confirmation, Map<String, Evidence>) -> Unit = { _, _, _ -> },
)

/** The screen's state as a flow (read only by its own screen) and its actions, for [AppScreens]. */
class CopiesHost(
    val flow: StateFlow<CopiesUi>? = null,
    val value: CopiesUi = CopiesUi(),
    val actions: CopiesActions = CopiesActions(),
) {
    companion object {
        /** E4: where the ViewModel keeps what is selected on this screen. */
        const val SELECTION = "copies"
    }
}

/**
 * S10c: the app side of a search for exact copies. It reads files only after a tap, only while the app is in front, and
 * never next to a clean or a backup. It selects and deletes nothing; what it found follows every new scan, and is gone
 * at once when KeepClear may see less than before (U7).
 */
class CopiesController(
    private val gateway: () -> StorageGateway,
    private val cache: HashCache?,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val work: CoroutineDispatcher = Dispatchers.Default,
    private val fileActionActive: () -> Boolean = { false },
) {
    private val _state = MutableStateFlow(CopiesUi())
    val state: StateFlow<CopiesUi> = _state

    /** The latest scan: the files a search may look at, by path, and those worth comparing. */
    private class Files(val index: Map<String, ClassifiedItem>, val candidates: CopyCandidates)

    private var summary: ClassificationSummary? = null
    private var opened = false
    private var job: Job? = null

    @Volatile private var files: Files? = null

    /** The latest scan's result, or null when there is none to show. Called on the main thread. */
    fun show(latest: ClassificationSummary?) {
        if (latest === summary) return
        summary = latest
        if (latest == null) {
            job?.cancel()
            files = null
            _state.update { CopiesUi(run = it.run + 1) }
        } else if (opened) {
            read(latest)
        }
    }

    fun open() {
        opened = true
        if (files == null) summary?.let(::read)
    }

    private fun read(latest: ClassificationSummary) {
        scope.launch {
            val read = withContext(work) {
                val items = latest.groups.flatMap { it.items }.filter(ExactCopySearch::compared)
                Files(items.associateBy { it.item.path }, ExactCopySearch.candidates(items))
            }
            // A newer scan, or access taken back, while this was worked out.
            if (summary !== latest) return@launch
            files = read
            _state.update {
                it.copy(toCompare = read.candidates.total, groups = visible(it.search?.groups.orEmpty(), read.index))
            }
        }
    }

    /** The user's tap. Continuing is starting again: what was read in full is remembered. */
    fun start() {
        val from = files?.candidates ?: return
        if (_state.value.phase == CopiesPhase.RUNNING) return
        if (fileActionActive()) {
            _state.update { it.copy(phase = CopiesPhase.STOPPED, waits = true) }
            return
        }
        val run = _state.value.run + 1
        _state.update {
            it.copy(
                phase = CopiesPhase.RUNNING,
                search = CopySearch(from.total),
                groups = emptyList(),
                waits = false,
                run = run,
            )
        }
        job = scope.launch {
            val end = withContext(io) { search(from, run) }
            change(run) { it.copy(phase = end, waits = end == CopiesPhase.STOPPED) }
        }
    }

    /** How it ended by itself; a stop by the user cancels it instead. */
    private suspend fun search(from: CopyCandidates, run: Int): CopiesPhase {
        val context = kotlinx.coroutines.currentCoroutineContext()
        return try {
            ExactCopySearch(gateway(), cache).search(
                from,
                onProgress = { now -> change(run) { it.with(now) } },
                checkCancelled = {
                    context.ensureActive()
                    if (fileActionActive()) throw FilesInUse()
                },
            )
            CopiesPhase.DONE
        } catch (e: FilesInUse) {
            CopiesPhase.STOPPED
        }
    }

    private fun CopiesUi.with(now: CopySearch): CopiesUi = copy(
        search = now,
        groups = if (now.groups.size == search?.groups?.size) {
            groups
        } else {
            visible(now.groups, files?.index.orEmpty())
        },
    )

    /** Nothing late changes what belongs to another search, or brings back what was taken away. */
    private fun change(run: Int, next: (CopiesUi) -> CopiesUi) = _state.update { if (it.run == run) next(it) else it }

    fun stop() {
        if (_state.value.phase != CopiesPhase.RUNNING) return
        job?.cancel()
        _state.update { it.copy(phase = CopiesPhase.STOPPED, run = it.run + 1) }
    }

    /** A clean or a backup needs the phone; the search ends before its next read. */
    private class FilesInUse : CancellationException("files in use")

    private companion object {
        /** [groups] with only the files [now] still has as they were, each where it stands now. */
        fun visible(groups: List<CopyGroup>, now: Map<String, ClassifiedItem>): List<CopyGroup> =
            groups.mapNotNull { group ->
                val left = group.copies.mapNotNull { copy ->
                    now[copy.path]?.takeIf { same(it.item, copy.item.item) }?.let {
                        ExactCopy(
                            it,
                            ExactCopySearch.staysBecause(it) ?: copy.stays.takeIf { s ->
                                s == Stays.NOT_SURE
                            },
                        )
                    }
                }
                group.copy(copies = left).takeIf { left.size > 1 }
            }

        fun same(a: ScanItem, b: ScanItem) = a.size == b.size && a.mtimeMillis == b.mtimeMillis &&
            (a.identity == null || b.identity == null || a.identity == b.identity)
    }
}

class CopiesViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as KeepClearApplication
    val controller = CopiesController(
        gateway = { app.actionGateway },
        cache = app.hashCache,
        scope = viewModelScope,
        fileActionActive = app::fileActionActive,
    )
}
