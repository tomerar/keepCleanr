// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.tomerar.keepclear.core.common.Bidi
import io.github.tomerar.keepclear.core.designsystem.KcIcons
import io.github.tomerar.keepclear.core.designsystem.KeepClearTheme
import io.github.tomerar.keepclear.core.designsystem.component.ConfirmSheet
import io.github.tomerar.keepclear.core.designsystem.component.InfoSheet
import io.github.tomerar.keepclear.core.designsystem.component.KcButton
import io.github.tomerar.keepclear.core.designsystem.component.KcButtonStyle
import io.github.tomerar.keepclear.core.designsystem.component.KcCard
import io.github.tomerar.keepclear.core.i18n.R
import io.github.tomerar.keepclear.engine.classify.ClassifiedItem
import io.github.tomerar.keepclear.engine.classify.FileGroup
import io.github.tomerar.keepclear.engine.classify.FilePlace
import io.github.tomerar.keepclear.engine.classify.FileType
import io.github.tomerar.keepclear.engine.classify.GroupRule

private const val MB = 1_000_000L
private val SIZES = listOf(0L, 10 * MB, 100 * MB, 1_000 * MB)
private val AGES = listOf(
    0 to R.string.groups_age_any,
    30 to R.string.groups_age_month,
    90 to R.string.groups_age_quarter,
    180 to R.string.groups_age_half,
    365 to R.string.groups_age_year,
)

/** The Home entry: what the user made, and how many files asked to be looked at again. Nothing before a scan. */
@Composable
internal fun FileGroupsCard(ui: FileGroupsUi, onOpen: () -> Unit) {
    if (!ui.loaded || !ui.scanned) return
    KcCard(onClick = onOpen, modifier = Modifier.testTag("openGroups")) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.groups_title), style = MaterialTheme.typography.titleMedium)
                Text(
                    when {
                        ui.due > 0 -> countSentence(R.plurals.groups_due, ui.due)
                        ui.groups.isEmpty() -> stringResource(R.string.groups_home_none)
                        else -> countSentence(R.plurals.groups_count, ui.groups.size)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("groupsLine"),
                )
            }
            Icon(KcIcons.Chevron, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** All the groups: what each shows now, a switch, and a way to make another one. */
@Composable
internal fun FileGroupsScreen(host: FileGroupsHost, onOpen: (Screen) -> Unit, onBack: () -> Unit) {
    val ui = host.ui
    Scaffold(topBar = { SubScreenTopBar(stringResource(R.string.groups_title), onBack) }) { padding ->
        LazyColumn(
            modifier = Modifier.padding(padding).fillMaxSize().testTag("fileGroups"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { Text(stringResource(R.string.groups_intro), style = MaterialTheme.typography.bodyMedium) }
            if (ui.notSaved) item { Plain(R.string.downloads_notice_not_saved, "groupsNotSaved") }
            if (ui.unreadable) {
                item { Unreadable(host.actions.onStartOver) }
            } else {
                if (ui.loaded && !ui.scanned && ui.groups.isNotEmpty()) {
                    item { Plain(R.string.groups_no_scan, "groupsNoScan") }
                }
                items(ui.groups, key = { it.rule.id }) { group ->
                    GroupCard(group, ui.scanned, host.actions) { onOpen(Screen.FileGroup(group.rule.id)) }
                }
                if (ui.groups.sumOf { it.total.files } > ui.together.files) {
                    item {
                        Text(
                            stringResource(R.string.groups_together, totalText(ui.together)),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.testTag("groupsTogether"),
                        )
                    }
                }
                item {
                    if (ui.groups.size >= GroupRule.MAX_RULES) {
                        Plain(R.string.groups_limit, "groupsLimit")
                    } else {
                        KcButton(
                            stringResource(R.string.groups_new),
                            onClick = { onOpen(Screen.FileGroupForm(null)) },
                            enabled = ui.loaded,
                            style = KcButtonStyle.Tonal,
                            modifier = Modifier.fillMaxWidth().testTag("newGroup"),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Plain(text: Int, tag: String) {
    Text(
        stringResource(text),
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.testTag(tag).semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
private fun Unreadable(onStartOver: () -> Unit) {
    KcCard {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Plain(R.string.groups_unreadable, "groupsUnreadable")
            KcButton(
                stringResource(R.string.groups_start_over),
                onStartOver,
                Modifier.testTag("groupsStartOver"),
                style = KcButtonStyle.Tonal,
            )
        }
    }
}

@Composable
private fun GroupCard(group: FileGroup, scanned: Boolean, actions: FileGroupsActions, onOpen: () -> Unit) {
    val rule = group.rule
    KcCard(onClick = onOpen, modifier = Modifier.testTag("fileGroup_${rule.id}")) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(Bidi.name(rule.name), style = MaterialTheme.typography.titleMedium)
                Text(
                    ruleText(rule),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                when {
                    !rule.enabled -> {
                        Text(stringResource(R.string.groups_off), style = MaterialTheme.typography.bodyMedium)
                    }

                    !scanned -> {}

                    group.items.isEmpty() -> {
                        Text(
                            stringResource(R.string.groups_empty),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }

                    else -> {
                        Text(totalText(group.total), style = KeepClearTheme.type.number)
                    }
                }
                if (group.due.isNotEmpty()) {
                    Text(
                        countSentence(R.plurals.groups_due, group.due.size),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.testTag("groupDue_${rule.id}"),
                    )
                }
            }
            val label = stringResource(R.string.groups_switch, Bidi.name(rule.name))
            Switch(
                checked = rule.enabled,
                onCheckedChange = { actions.onSwitch(rule.id, it) },
                modifier = Modifier.testTag("groupSwitch_${rule.id}").semantics { contentDescription = label },
            )
        }
    }
}

/** The rule in a few words: "Documents · Downloads · not changed for a year". */
@Composable
internal fun ruleText(rule: GroupRule): String {
    val parts = FileType.entries.filter { it in rule.types }.map { stringResource(typeName(it)) }.toMutableList()
    if (rule.place != FilePlace.ANYWHERE) parts += stringResource(placeName(rule.place))
    AGES.lastOrNull { (days, _) -> days > 0 && days <= rule.olderThanDays }?.let { (_, text) ->
        parts += stringResource(R.string.groups_rule_age, stringResource(text))
    }
    if (rule.minBytes > 0) parts += stringResource(R.string.groups_rule_size, sizeText(rule.minBytes))
    if (rule.nameHas.isNotBlank()) parts += stringResource(R.string.groups_rule_name, Bidi.name(rule.nameHas))
    return parts.joinToString(" · ")
}

private fun typeName(type: FileType): Int = when (type) {
    FileType.PHOTOS -> R.string.groups_type_photos
    FileType.VIDEOS -> R.string.groups_type_videos
    FileType.AUDIO -> R.string.groups_type_audio
    FileType.DOCUMENTS -> R.string.groups_type_documents
    FileType.ARCHIVES -> R.string.groups_type_archives
    FileType.INSTALLERS -> R.string.groups_type_installers
    FileType.OTHER -> R.string.groups_type_other
}

private fun placeName(place: FilePlace): Int = when (place) {
    FilePlace.ANYWHERE -> R.string.groups_place_any
    FilePlace.DOWNLOADS -> R.string.groups_place_downloads
    FilePlace.CAMERA -> R.string.groups_place_camera
    FilePlace.SCREENSHOTS -> R.string.groups_place_screenshots
    FilePlace.WHATSAPP -> R.string.groups_place_whatsapp
    FilePlace.TELEGRAM -> R.string.groups_place_telegram
}

/** One group: its files, largest first, and the ones the user took out. Read-only: a file is handled in its own list. */
@Composable
internal fun FileGroupScreen(group: FileGroup, host: FileGroupsHost, onOpen: (Screen) -> Unit, onBack: () -> Unit) {
    val rule = group.rule
    var path by rememberSaveable { mutableStateOf<String?>(null) }
    var removing by rememberSaveable { mutableStateOf(false) }
    Scaffold(topBar = { SubScreenTopBar(Bidi.name(rule.name), onBack) }) { padding ->
        LazyColumn(
            modifier = Modifier.padding(padding).fillMaxSize().testTag("fileGroup"),
            contentPadding = PaddingValues(16.dp),
        ) {
            item { GroupHead(group, host, { onOpen(Screen.FileGroupForm(rule.id)) }, { removing = true }) }
            items(group.items, key = { it.item.path }) { item ->
                FileRow(item, group, host.ui) { path = item.item.path }
            }
            if (group.excluded.isNotEmpty()) {
                item { ExcludedHead(group.excluded.size) { host.actions.onReset(rule.id) } }
                items(group.excluded, key = { "out:" + it.item.path }) { item ->
                    ExcludedRow(item) { host.actions.onInclude(rule.id, item.item.path) }
                }
            }
        }
    }
    val item = group.items.firstOrNull { it.item.path == path }
    if (item != null) {
        FileSheet(
            item,
            reminded = item.item.path in group.due || item.item.path in group.later,
            canExclude = rule.excluded.size < GroupRule.MAX_EXCLUDED,
            onDismiss = { path = null },
            onDetails = {
                path = null
                onOpen(Screen.Preview(item.item.path, item.ruleId, item.category))
            },
            onRemind = { at ->
                path = null
                host.actions.onRemind(item.item.path, at)
            },
            onForget = {
                path = null
                host.actions.onForgetReminder(item.item.path)
            },
            onExclude = {
                path = null
                host.actions.onExclude(rule.id, item.item.path)
            },
        )
    }
    if (removing) {
        ConfirmSheet(
            title = stringResource(R.string.groups_remove_title, Bidi.name(rule.name)),
            dismissText = stringResource(R.string.move_cancel),
            onDismiss = { removing = false },
            note = stringResource(R.string.groups_remove_body),
            modifier = Modifier.testTag("removeGroupSheet"),
            confirmButton = {
                KcButton(
                    stringResource(R.string.groups_remove),
                    onClick = {
                        removing = false
                        host.actions.onRemove(rule.id)
                        onBack()
                    },
                    modifier = Modifier.fillMaxWidth().testTag("confirmRemoveGroup"),
                )
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GroupHead(group: FileGroup, host: FileGroupsHost, onEdit: () -> Unit, onRemove: () -> Unit) {
    val rule = group.rule
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 8.dp)) {
        when {
            !rule.enabled -> Plain(R.string.groups_off, "groupOff")

            !host.ui.scanned -> Plain(R.string.groups_no_scan, "groupNoScan")

            group.items.isEmpty() -> Plain(R.string.groups_empty, "groupEmpty")

            else -> Text(
                totalText(group.total),
                style = KeepClearTheme.type.number,
                modifier = Modifier.testTag("groupTotal"),
            )
        }
        Text(ruleText(rule), style = MaterialTheme.typography.bodyMedium)
        Text(
            stringResource(R.string.groups_view_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (host.ui.notSaved) Plain(R.string.downloads_notice_not_saved, "groupsNotSaved")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KcButton(
                stringResource(R.string.groups_edit),
                onEdit,
                Modifier.testTag("editGroup"),
                style = KcButtonStyle.Tonal,
            )
            KcButton(
                stringResource(R.string.groups_remove),
                onRemove,
                Modifier.testTag("removeGroup"),
                style = KcButtonStyle.Text,
            )
        }
    }
}

@Composable
private fun placeText(path: String): String = Bidi.isolate(
    HumanLocation.phoneFolder(
        path,
        stringResource(R.string.location_phone),
        stringResource(R.string.location_memory_card),
    ),
)

@Composable
private fun FileRow(item: ClassifiedItem, group: FileGroup, ui: FileGroupsUi, onClick: () -> Unit) {
    val path = item.item.path
    Column(
        verticalArrangement = Arrangement.Center,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 64.dp).padding(vertical = 8.dp)
            .testTag("groupFile"),
    ) {
        Text(Bidi.name(path.substringAfterLast('/')), style = MaterialTheme.typography.bodyLarge)
        Text(
            countAndSize(placeText(path), sizeText(item.item.size)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val reminder = when {
            path in group.due -> stringResource(R.string.groups_due_now)
            else -> ui.dueAt[path]?.let { stringResource(R.string.groups_reminder, dayText(it)) }
        }
        if (reminder != null) {
            Text(reminder, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("fileReminder"))
        }
    }
}

@Composable
private fun ExcludedHead(count: Int, onReset: () -> Unit) {
    Column(modifier = Modifier.padding(top = 16.dp)) {
        Text(
            countSentence(R.plurals.groups_excluded, count),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.testTag("excludedCount").semantics { heading() },
        )
        KcButton(
            stringResource(R.string.groups_reset),
            onReset,
            Modifier.testTag("includeAll"),
            style = KcButtonStyle.Text,
        )
    }
}

@Composable
private fun ExcludedRow(item: ClassifiedItem, onInclude: () -> Unit) {
    val name = Bidi.name(item.item.path.substringAfterLast('/'))
    val label = stringResource(R.string.groups_include_file, name)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
    ) {
        Text(name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        KcButton(
            stringResource(R.string.groups_include),
            onInclude,
            Modifier.testTag("includeFile").semantics { contentDescription = label },
            style = KcButtonStyle.Text,
        )
    }
}

/** What can be done with one file here: see it in its own list, be reminded, or take it out of this group. */
@Composable
private fun FileSheet(
    item: ClassifiedItem,
    reminded: Boolean,
    canExclude: Boolean,
    onDismiss: () -> Unit,
    onDetails: () -> Unit,
    onRemind: (Long) -> Unit,
    onForget: () -> Unit,
    onExclude: () -> Unit,
) {
    var asking by rememberSaveable { mutableStateOf(false) }
    if (asking) {
        LaterSheet(onDismiss = { asking = false }, onChoose = onRemind)
        return
    }
    InfoSheet(
        title = Bidi.name(item.item.path.substringAfterLast('/')),
        dismissText = stringResource(R.string.home_notice_dismiss),
        onDismiss = onDismiss,
        modifier = Modifier.testTag("fileSheet"),
    ) {
        Text(
            countAndSize(placeText(item.item.path), sizeText(item.item.size)),
            style = MaterialTheme.typography.bodyMedium,
        )
        if (item.item.mtimeMillis > 0) {
            Text(
                stringResource(R.string.groups_changed, dayText(item.item.mtimeMillis)),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        val wide = Modifier.fillMaxWidth()
        KcButton(
            stringResource(R.string.home_see_details),
            onDetails,
            wide.testTag("fileDetails"),
            style = KcButtonStyle.Tonal,
        )
        KcButton(
            stringResource(R.string.downloads_later_button),
            { asking = true },
            wide.testTag("fileRemind"),
            style = KcButtonStyle.Tonal,
        )
        if (reminded) {
            KcButton(
                stringResource(R.string.groups_forget_reminder),
                onForget,
                wide.testTag("fileForget"),
                style = KcButtonStyle.Tonal,
            )
        }
        if (canExclude) {
            KcButton(
                stringResource(R.string.groups_exclude),
                onExclude,
                wide.testTag("fileExclude"),
                style = KcButtonStyle.Tonal,
            )
        } else {
            Text(stringResource(R.string.groups_exclude_full), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** The form of a new or an existing group, with what it would show right now. Saved only on the user's tap. */
@Composable
internal fun FileGroupFormScreen(rule: GroupRule?, host: FileGroupsHost, onBack: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(rule?.name.orEmpty()) }
    var types by rememberSaveable { mutableStateOf(rule?.types.orEmpty().map { it.name }) }
    var place by rememberSaveable { mutableStateOf((rule?.place ?: FilePlace.ANYWHERE).name) }
    var age by rememberSaveable { mutableStateOf(rule?.olderThanDays ?: 0) }
    var size by rememberSaveable { mutableStateOf(rule?.minBytes ?: 0L) }
    var words by rememberSaveable { mutableStateOf(rule?.nameHas.orEmpty()) }
    val edited = (rule ?: GroupRule("", "")).copy(
        name = name,
        types = types.mapTo(LinkedHashSet()) { FileType.valueOf(it) },
        place = FilePlace.valueOf(place),
        olderThanDays = age,
        minBytes = size,
        nameHas = words,
    )
    LaunchedEffect(edited.copy(name = ""), host.ui.scanned) { host.actions.onPreview(edited) }
    DisposableEffect(Unit) { onDispose { host.actions.onPreview(null) } }
    Scaffold(
        topBar = {
            SubScreenTopBar(
                stringResource(if (rule == null) R.string.groups_form_new else R.string.groups_form_edit),
                onBack,
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.padding(padding).imePadding().fillMaxSize().testTag("groupForm"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(GroupRule.MAX_NAME) },
                    label = { Text(stringResource(R.string.groups_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("groupName"),
                )
            }
            item {
                Chips(R.string.groups_types, FileType.entries, { it.name in types }, { stringResource(typeName(it)) }) {
                    types = if (it.name in types) types - it.name else types + it.name
                }
            }
            item {
                Chips(R.string.groups_place, FilePlace.entries, {
                    it.name == place
                }, { stringResource(placeName(it)) }) {
                    place = it.name
                }
            }
            item {
                Chips(R.string.groups_age, AGES, { it.first == age }, { stringResource(it.second) }) { age = it.first }
            }
            item {
                Chips(
                    R.string.groups_size,
                    SIZES,
                    { it == size },
                    { if (it == 0L) stringResource(R.string.groups_size_any) else sizeText(it) },
                ) { size = it }
            }
            item {
                OutlinedTextField(
                    value = words,
                    onValueChange = { words = it.take(GroupRule.MAX_NAME) },
                    label = { Text(stringResource(R.string.groups_name_has)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("groupWords"),
                )
            }
            item { Preview(edited, host.ui) }
            item {
                KcButton(
                    stringResource(R.string.groups_save),
                    onClick = {
                        host.actions.onSave(edited)
                        onBack()
                    },
                    enabled = edited.isValid,
                    modifier = Modifier.fillMaxWidth().testTag("saveGroup"),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Chips(
    title: Int,
    options: List<T>,
    isOn: (T) -> Boolean,
    label: @Composable (T) -> String,
    onTap: (T) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            stringResource(title),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.semantics { heading() },
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (option in options) {
                FilterChip(
                    selected = isOn(option),
                    onClick = { onTap(option) },
                    label = { Text(label(option)) },
                    modifier = Modifier.testTag("chip_${if (option is Pair<*, *>) option.first else option}"),
                )
            }
        }
    }
}

/** What the rules match right now: a count and the largest files, before anything is saved. */
@Composable
private fun Preview(edited: GroupRule, ui: FileGroupsUi) {
    val preview = ui.preview
    KcCard(Modifier.testTag("groupPreview")) {
        Column(
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        ) {
            when {
                !edited.hasCondition -> {
                    Text(stringResource(R.string.groups_preview_none), style = MaterialTheme.typography.bodyMedium)
                }

                !ui.scanned -> {
                    Text(stringResource(R.string.groups_no_scan), style = MaterialTheme.typography.bodyMedium)
                }

                preview != null -> {
                    Text(stringResource(R.string.groups_preview), style = MaterialTheme.typography.bodyMedium)
                    Text(
                        if (preview.items.isEmpty()) {
                            stringResource(
                                R.string.groups_empty,
                            )
                        } else {
                            totalText(preview.total)
                        },
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.testTag("previewTotal"),
                    )
                    for (item in preview.items.take(PREVIEW_FILES)) {
                        Text(
                            countAndSize(
                                Bidi.name(item.item.path.substringAfterLast('/')),
                                sizeText(item.item.size),
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

private const val PREVIEW_FILES = 3
