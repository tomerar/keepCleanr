// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.tomerar.keepclear.engine.classify.ClassificationSummary
import io.github.tomerar.keepclear.engine.classify.FileGroup
import io.github.tomerar.keepclear.engine.classify.FileGroups
import io.github.tomerar.keepclear.engine.classify.GroupRule
import io.github.tomerar.keepclear.engine.classify.GroupRulesFormat
import io.github.tomerar.keepclear.engine.classify.Total
import io.github.tomerar.keepclear.engine.scan.inventory.ReviewDecision
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID

/** Maintenance S8b: the user's own groups, as they are right now. */
data class FileGroupsUi(
    val groups: List<FileGroup> = emptyList(),
    /** Every file once, however many groups it is in. */
    val together: Total = Total(),
    /** Files whose reminder has come. */
    val due: Int = 0,
    /** When each reminder that is still ahead comes, by path. */
    val dueAt: Map<String, Long> = emptyMap(),
    /** False until the groups were read once. */
    val loaded: Boolean = false,
    /** False without a scan to look at: then empty groups say nothing. */
    val scanned: Boolean = false,
    /** The saved groups can't be read. Nothing is written over them until the user starts over. */
    val unreadable: Boolean = false,
    /** The last change couldn't be saved. */
    val notSaved: Boolean = false,
    /** What the group in the form would show. */
    val preview: FileGroup? = null,
)

/** What the group screens can do. Nothing here touches a file. */
class FileGroupsActions(
    val onSave: (GroupRule) -> Unit = {},
    val onSwitch: (id: String, on: Boolean) -> Unit = { _, _ -> },
    val onRemove: (id: String) -> Unit = {},
    val onExclude: (id: String, path: String) -> Unit = { _, _ -> },
    val onInclude: (id: String, path: String) -> Unit = { _, _ -> },
    /** Every file that was taken out of the group is in it again. */
    val onReset: (id: String) -> Unit = {},
    val onPreview: (GroupRule?) -> Unit = {},
    val onStartOver: () -> Unit = {},
    val onRemind: (path: String, dueAt: Long) -> Unit = { _, _ -> },
    val onForgetReminder: (path: String) -> Unit = {},
)

/** The groups and what they can do, for the screens. */
class FileGroupsHost(
    val ui: FileGroupsUi = FileGroupsUi(),
    val actions: FileGroupsActions = FileGroupsActions(),
)

/**
 * The rules in one small file of KeepClear's private storage (`allowBackup=false`, so never in a cloud backup). Call
 * it off the main thread.
 */
class FileGroupsStore(private val backend: ActivityHistory.Backend) {
    fun load(): GroupRulesFormat.Read = runCatching { GroupRulesFormat.read(backend.read()) }
        .getOrDefault(GroupRulesFormat.Read.Unreadable)

    /** False when it couldn't be saved; what was saved before is then still there. */
    fun save(rules: List<GroupRule>): Boolean = runCatching { backend.write(GroupRulesFormat.write(rules)) }
        .onFailure { android.util.Log.w("KeepClear-Groups", "not saved: ${it.javaClass.simpleName}") }.isSuccess
}

/** Works the groups out from the latest scan, in the background. Which files matched is never stored. */
class FileGroupsViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as KeepClearApplication
    private val _state = MutableStateFlow(FileGroupsUi())
    val state: StateFlow<FileGroupsUi> = _state.asStateFlow()

    /** Changes and their results one after the other, so a slow look never covers a newer change. */
    private val turn = Mutex()
    private var shown: ClassificationSummary? = null

    /** What the open form asks for; null when it is closed. */
    private var form: GroupRule? = null
    private var previewing: Job? = null

    fun actions(remind: (path: String, dueAt: Long) -> Unit, forget: (path: String) -> Unit) = FileGroupsActions(
        onSave = ::save,
        onSwitch = ::switch,
        onRemove = ::remove,
        onExclude = ::exclude,
        onInclude = ::include,
        onReset = ::reset,
        onPreview = ::preview,
        onStartOver = ::startOver,
        onRemind = remind,
        onForgetReminder = forget,
    )

    /** The scan to look at; null when there is none, or when access was taken back: then no file stays on screen. */
    fun show(summary: ClassificationSummary?) {
        shown = summary
        preview(form)
        if (summary == null) {
            _state.update { FileGroupsUi(it.groups.map { g -> FileGroup(g.rule) }, loaded = it.loaded) }
        }
        look()
    }

    /** Looks again: a reminder's day may have come. */
    fun look() {
        viewModelScope.launch { turn.withLock { publish(read()) } }
    }

    fun save(rule: GroupRule) {
        val named = rule.copy(
            id = rule.id.ifEmpty { UUID.randomUUID().toString() },
            name = rule.name.trim(),
            nameHas = rule.nameHas.trim(),
        )
        change { rules ->
            when {
                rules.any { it.id == named.id } -> rules.map { if (it.id == named.id) named else it }
                rules.size < GroupRule.MAX_RULES -> rules + named
                else -> rules
            }
        }
    }

    fun switch(id: String, on: Boolean) = edit(id) { it.copy(enabled = on) }

    fun remove(id: String) = change { rules -> rules.filter { it.id != id } }

    fun exclude(id: String, path: String) = edit(id) { it.copy(excluded = it.excluded + path) }

    fun include(id: String, path: String) = edit(id) { it.copy(excluded = it.excluded - path) }

    fun reset(id: String) = edit(id) { it.copy(excluded = emptySet()) }

    /** Only when the saved groups can't be read, and only on the user's tap. */
    fun startOver() {
        viewModelScope.launch {
            turn.withLock { if (read() == GroupRulesFormat.Read.Unreadable) write(emptyList()) }
        }
    }

    /** What [rule] would show now, and after every later scan until the form is closed (null). */
    fun preview(rule: GroupRule?) {
        form = rule
        previewing?.cancel()
        val summary = shown
        if (rule == null || summary == null) {
            _state.update { it.copy(preview = null) }
            return
        }
        previewing = viewModelScope.launch {
            val preview = withContext(Dispatchers.Default) {
                FileGroups.preview(rule, summary, System.currentTimeMillis())
            }
            _state.update { it.copy(preview = preview) }
        }
    }

    private fun edit(id: String, block: (GroupRule) -> GroupRule) =
        change { rules -> rules.map { if (it.id == id) block(it) else it } }

    private fun change(block: (List<GroupRule>) -> List<GroupRule>) {
        viewModelScope.launch {
            turn.withLock {
                val before = (read() as? GroupRulesFormat.Read.Ok)?.rules ?: return@withLock
                val after = block(before)
                // A rule the next start couldn't read back is never written.
                if (after != before && after.all { it.isValid }) write(after)
            }
        }
    }

    private suspend fun read(): GroupRulesFormat.Read = withContext(Dispatchers.IO) { app.fileGroups.load() }

    private suspend fun write(rules: List<GroupRule>) {
        val saved = withContext(Dispatchers.IO) { app.fileGroups.save(rules) }
        publish(read(), notSaved = !saved)
    }

    private suspend fun publish(stored: GroupRulesFormat.Read, notSaved: Boolean = false) {
        val summary = shown
        val rules = (stored as? GroupRulesFormat.Read.Ok)?.rules.orEmpty()
        val now = System.currentTimeMillis()
        val decisions = if (summary == null || rules.none { it.enabled }) emptyMap() else decisions()
        val ui = withContext(Dispatchers.Default) {
            val groups = if (summary == null) {
                rules.map { FileGroup(it) }
            } else {
                FileGroups.of(rules, summary, decisions, now)
            }
            FileGroupsUi(
                groups,
                FileGroups.together(groups),
                FileGroups.due(groups).size,
                groups.flatMap { it.later }.distinct().mapNotNull { p -> decisions[p]?.dueAt?.let { p to it } }.toMap(),
                loaded = true,
                scanned = summary != null,
                unreadable = stored == GroupRulesFormat.Read.Unreadable,
                notSaved = notSaved,
            )
        }
        // A newer scan, or access taken back, came meanwhile: its own look follows.
        if (summary === shown) _state.update { ui.copy(preview = it.preview) }
    }

    private suspend fun decisions(): Map<String, ReviewDecision> = try {
        withContext(Dispatchers.IO) { app.reviewDecisions.all() }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        android.util.Log.w("KeepClear-Groups", "reminders not read: ${e.javaClass.simpleName}")
        emptyMap()
    }
}
