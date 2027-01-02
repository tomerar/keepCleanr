// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import androidx.activity.compose.LocalActivity
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.tomerar.keepclear.core.common.Bidi
import io.github.tomerar.keepclear.core.designsystem.KcShapes
import io.github.tomerar.keepclear.core.designsystem.KcSpacing
import io.github.tomerar.keepclear.core.designsystem.KeepClearTheme
import io.github.tomerar.keepclear.core.designsystem.component.KcButton
import io.github.tomerar.keepclear.core.designsystem.component.KcButtonStyle
import io.github.tomerar.keepclear.core.designsystem.component.KcCard
import io.github.tomerar.keepclear.core.i18n.R
import io.github.tomerar.keepclear.core.safety.Confirmation
import io.github.tomerar.keepclear.core.storage.media.MediaAccess
import io.github.tomerar.keepclear.engine.classify.ClassifiedItem
import io.github.tomerar.keepclear.engine.classify.FileType
import io.github.tomerar.keepclear.engine.classify.Total
import io.github.tomerar.keepclear.engine.enrich.CopyGroup
import io.github.tomerar.keepclear.engine.enrich.ExactCopy
import io.github.tomerar.keepclear.engine.enrich.ExactCopySearch
import io.github.tomerar.keepclear.engine.enrich.Stays
import java.text.NumberFormat

/** S10c: the way in, from the review lane. It makes no promise about how much there is. */
@Composable
internal fun CopiesEntryCard(onClick: () -> Unit) {
    KcCard(onClick = onClick, modifier = Modifier.testTag("copiesEntry")) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.copies_entry_title), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(R.string.copies_entry_body),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * S10c: files with exactly the same content, whatever they are called and wherever they are. Nothing is read before
 * the user asks, nothing is selected for them, and one copy of each group can't be selected at all.
 */
@Composable
internal fun CopiesScreen(
    ui: CopiesUi,
    state: HomeUiState,
    actions: CopiesActions,
    onOpenFile: (ClassifiedItem) -> Unit,
    onBack: () -> Unit,
    onBackUp: () -> Unit = {},
    result: CleanResult? = null,
    onUndo: (CleanResult, Confirmation) -> Unit = { _, _ -> },
    onOpenTrash: () -> Unit = {},
    /** E4: held by the ViewModel; null keeps it here (tests). */
    selection: GroupSelection? = null,
) {
    LaunchedEffect(Unit) { actions.onOpen() }
    // REV-15, E-CP-7: leaving the screen ends the comparison. Turning the phone isn't leaving.
    val activity = LocalActivity.current
    val stop by rememberUpdatedState(actions.onStop)
    DisposableEffect(activity) {
        onDispose { if (activity?.isChangingConfigurations != true) stop() }
    }
    var localSelected by remember { mutableStateOf(setOf<String>()) }
    val selected = selection?.selected ?: localSelected
    val select: (Set<String>) -> Unit = selection?.onSelect ?: { localSelected = it }
    val running = ui.phase == CopiesPhase.RUNNING
    // Only what is shown, and only while another copy of it is left; while files are still read nothing is chosen.
    val chosen = remember(ui.groups, selected, running) {
        if (running) emptyList() else ui.groups.flatMap { chosenOf(it, selected) }
    }
    val chosenPaths = remember(chosen) { chosen.mapTo(LinkedHashSet()) { it.item.path } }
    // Said when a choice ended because the phone changed, not because of the user.
    var changed by remember { mutableStateOf(false) }
    val choose: (Set<String>) -> Unit = {
        changed = false
        select(it)
    }
    LaunchedEffect(selected, chosenPaths) {
        if (selected.size != chosenPaths.size) {
            changed = !running
            select(chosenPaths)
        }
    }
    // The sheet always shows what can go by the latest scan (E-CP-10), and closes when nothing of it can.
    var confirm by remember { mutableStateOf(false) }
    LaunchedEffect(chosen.isEmpty()) { if (chosen.isEmpty()) confirm = false }
    val list = rememberLazyListState()
    LaunchedEffect(result) { if (result != null) list.scrollToItem(0) }
    PredictiveBackHandler(enabled = chosen.isNotEmpty()) { progress ->
        // A cancelled gesture ends the collection with a CancellationException: the selection stays.
        progress.collect { }
        choose(emptySet())
    }
    Scaffold(
        topBar = { SubScreenTopBar(stringResource(R.string.copies_title), onBack) },
        bottomBar = {
            if (chosen.isNotEmpty()) {
                SelectionBottomBar(
                    total = chosen.fold(Total()) { t, i -> t + i },
                    hidden = 0,
                    onClear = { choose(emptySet()) },
                    onDelete = { confirm = true },
                )
            }
        },
    ) { padding ->
        LazyColumn(
            state = list,
            modifier = Modifier.padding(padding).fillMaxSize().testTag("copies"),
            contentPadding = PaddingValues(KcSpacing.m),
            verticalArrangement = Arrangement.spacedBy(KcSpacing.m),
        ) {
            result?.let { r ->
                item(key = "result") {
                    CleanResultBanner(
                        r,
                        onUndo,
                        onOpenTrash = onOpenTrash,
                        modifier = Modifier.testTag("deleteResult"),
                    )
                }
            }
            item(key = "status") { Status(ui, state, actions, onBackUp) }
            if (changed) {
                item(key = "changed") {
                    Text(
                        stringResource(R.string.copies_changed),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.testTag("copiesChanged")
                            .semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
            items(ui.groups, key = { it.sha256 }) { group ->
                GroupCard(
                    group,
                    chosen = chosenPaths,
                    // Null while files are still read.
                    onSelect = if (running) {
                        null
                    } else {
                        { path, on -> choose(if (on) chosenPaths + path else chosenPaths - path) }
                    },
                    onOpen = onOpenFile,
                )
            }
        }
    }
    if (confirm && chosen.isNotEmpty()) {
        EditableConfirm(
            items = chosen,
            onRemove = { removed -> choose(chosenPaths - removed.item.path) },
            onConfirm = {
                confirm = false
                actions.onRemove(chosen, userConfirmed(chosenPaths.toList()), ui.evidence(chosenPaths))
                choose(emptySet())
            },
            onDismiss = { confirm = false },
            more = stringResource(R.string.copies_confirm_note),
        )
    }
}

/** What of [selected] is chosen in [group]: never one that stays, and never all of them. */
private fun chosenOf(group: CopyGroup, selected: Set<String>): List<ClassifiedItem> {
    val able = group.copies.filter { it.stays == null && it.path in selected }
    return able.takeIf { it.size < group.copies.size }.orEmpty().map { it.item }
}

/** What is compared, how far it is, and what came out of it, in that order. */
@Composable
private fun Status(ui: CopiesUi, state: HomeUiState, actions: CopiesActions, onBackUp: () -> Unit) {
    val number = NumberFormat.getIntegerInstance(LocalConfiguration.current.locales[0])

    fun n(value: Int) = Bidi.isolate(number.format(value))

    @Composable
    fun line(text: String, tag: String) = Text(
        text,
        style = MaterialTheme.typography.bodyLarge,
        modifier = Modifier.testTag(tag).semantics { liveRegion = LiveRegionMode.Polite },
    )

    @Composable
    fun small(text: String, tag: String) = Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.testTag(tag),
    )

    @Composable
    fun button(text: Int, tag: String, style: KcButtonStyle, onClick: () -> Unit) = KcButton(
        stringResource(text),
        onClick = onClick,
        style = style,
        modifier = Modifier.fillMaxWidth().testTag(tag),
    )

    val found = ui.search
    val searched = ui.phase == CopiesPhase.STOPPED || ui.phase == CopiesPhase.DONE
    Column(verticalArrangement = Arrangement.spacedBy(KcSpacing.s)) {
        if (!searched || ui.groups.isEmpty()) {
            Text(stringResource(R.string.copies_intro), style = MaterialTheme.typography.bodyLarge)
            small(stringResource(R.string.copies_limits, sizeText(ExactCopySearch.MIN_BYTES)), "copiesLimits")
        }
        if (state.allFiles != true) {
            small(
                stringResource(
                    if (state.mediaAccess == MediaAccess.PARTIAL) {
                        R.string.copies_scope_selected
                    } else {
                        R.string.copies_scope_media
                    },
                ),
                "copiesScope",
            )
        }
        when (ui.phase) {
            CopiesPhase.READY -> {
                val total = ui.toCompare
                when {
                    total == null -> {
                        line(stringResource(R.string.copies_preparing), "copiesPreparing")
                    }

                    total.files == 0 -> {
                        line(stringResource(R.string.copies_nothing_to_compare), "copiesResult")
                    }

                    else -> {
                        line(stringResource(R.string.copies_to_compare, totalText(total)), "copiesToCompare")
                        button(R.string.copies_start, "copiesStart", KcButtonStyle.Primary, actions.onStart)
                    }
                }
            }

            CopiesPhase.RUNNING -> {
                val total = found?.total ?: Total()
                Text(stringResource(R.string.copies_running), style = MaterialTheme.typography.titleMedium)
                Text(
                    stringResource(R.string.copies_progress, n(found?.checked ?: 0), n(total.files)),
                    style = KeepClearTheme.type.number,
                    modifier = Modifier.testTag("copiesProgress"),
                )
                ProgressAnnouncer(found?.checkedBytes ?: 0, total.bytes)
                LinearProgressIndicator(
                    progress = {
                        if (total.bytes == 0L) 0f else ((found?.checkedBytes ?: 0).toFloat() / total.bytes)
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                button(R.string.gallery_stop, "copiesStop", KcButtonStyle.Tonal, actions.onStop)
                small(stringResource(R.string.copies_running_note), "copiesRunningNote")
            }

            CopiesPhase.STOPPED -> {
                line(
                    if (ui.waits) {
                        stringResource(R.string.copies_waits)
                    } else {
                        stringResource(R.string.copies_stopped, n(found?.checked ?: 0), n(found?.total?.files ?: 0))
                    },
                    "copiesResult",
                )
                button(R.string.gallery_continue, "copiesStart", KcButtonStyle.Primary, actions.onStart)
            }

            CopiesPhase.DONE -> {
                if (ui.groups.isEmpty()) {
                    line(stringResource(R.string.copies_done_none, n(found?.checked ?: 0)), "copiesResult")
                }
            }
        }
        if (searched && ui.groups.isNotEmpty()) Extra(ui.extra, onBackUp)
        val skipped = found?.skipped ?: 0
        if (searched && skipped > 0) small(countSentence(R.plurals.copies_skipped, skipped), "copiesSkipped")
        if (ui.phase == CopiesPhase.DONE) {
            KcButton(
                stringResource(R.string.copies_start_again),
                onClick = actions.onStart,
                style = KcButtonStyle.Text,
                modifier = Modifier.testTag("copiesStart"),
            )
        }
    }
}

/** What could go with one copy left everywhere, and why that isn't free space yet. */
@Composable
private fun Extra(extra: Total, onBackUp: () -> Unit) {
    if (extra.files == 0) {
        Text(
            stringResource(R.string.copies_none_offered),
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.testTag("copiesResult"),
        )
        KcButton(
            stringResource(R.string.home_big_win_backup_button),
            onClick = onBackUp,
            style = KcButtonStyle.Tonal,
            modifier = Modifier.fillMaxWidth().testTag("copiesBackUp"),
        )
        return
    }
    Text(
        stringResource(R.string.copies_extra_title),
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.semantics { heading() },
    )
    Text(totalText(extra), style = KeepClearTheme.type.number, modifier = Modifier.testTag("copiesExtra"))
    Text(
        stringResource(R.string.copies_extra_note),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun GroupCard(
    group: CopyGroup,
    chosen: Set<String>,
    onSelect: ((String, Boolean) -> Unit)?,
    onOpen: (ClassifiedItem) -> Unit,
) {
    KcCard(modifier = Modifier.testTag("copyGroup_${group.sha256.take(8)}")) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(KcSpacing.m),
        ) {
            val first = group.copies.first()
            FilePicture(first.item, FileType.of(first.path))
            Column(Modifier.weight(1f)) {
                Text(
                    countSentence(R.plurals.copies_group_title, group.copies.size),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    stringResource(R.string.copies_each, sizeText(group.size)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        for (copy in group.copies) {
            val on = copy.path in chosen
            CopyRow(
                copy,
                selected = on,
                // The last one that isn't chosen is the copy that stays.
                last = !on && copy.stays == null && onSelect != null && !group.canChoose(copy.path, chosen),
                onSelect = onSelect?.takeIf { copy.stays == null }?.let { s -> { value -> s(copy.path, value) } },
                onOpen = { onOpen(copy.item) },
            )
        }
    }
}

/** One copy: its name, where it is, its date, and why it stays if it does. A tap shows it; only the box selects it. */
@Composable
private fun CopyRow(
    copy: ExactCopy,
    selected: Boolean,
    last: Boolean,
    onSelect: ((Boolean) -> Unit)?,
    onOpen: () -> Unit,
) {
    val name = copy.path.substringAfterLast('/')
    val spoken = Bidi.strip(name)
    val select = stringResource(R.string.downloads_select, Bidi.isolate(spoken))
    Row(
        modifier = Modifier.fillMaxWidth().clip(KcShapes.chip)
            .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .clickable(onClickLabel = stringResource(R.string.home_see_details), role = Role.Button, onClick = onOpen)
            .heightIn(min = 64.dp).padding(start = KcSpacing.s).testTag("copy_$name"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(vertical = KcSpacing.s)) {
            Text(
                ShortName.display(name),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.semantics { contentDescription = spoken },
            )
            Text(
                listOf(
                    placeText(copy.path),
                    listDay(copy.item.item.mtimeMillis),
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val stays = when (copy.stays) {
                Stays.MEMORY -> R.string.copies_stays_memory
                Stays.FAVOURITE -> R.string.copies_stays_favourite
                Stays.NOT_SURE -> R.string.copies_stays_not_sure
                null -> R.string.copies_stays_last.takeIf { last }
            }
            if (stays != null) StateTag(stringResource(stays), "copyStays")
        }
        if (onSelect != null) {
            Checkbox(
                checked = selected,
                onCheckedChange = onSelect,
                enabled = !last,
                modifier = Modifier.size(48.dp).semantics { contentDescription = select }.testTag("select_$name"),
            )
        }
    }
}
