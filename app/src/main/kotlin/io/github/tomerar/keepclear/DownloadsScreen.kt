// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import android.text.format.DateFormat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.tomerar.keepclear.core.common.Bidi
import io.github.tomerar.keepclear.core.designsystem.KcIcons
import io.github.tomerar.keepclear.core.designsystem.KcShapes
import io.github.tomerar.keepclear.core.designsystem.KcSpacing
import io.github.tomerar.keepclear.core.designsystem.KeepClearTheme
import io.github.tomerar.keepclear.core.designsystem.component.InfoSheet
import io.github.tomerar.keepclear.core.designsystem.component.KcButton
import io.github.tomerar.keepclear.core.designsystem.component.KcButtonStyle
import io.github.tomerar.keepclear.core.designsystem.component.KcChoiceChip
import io.github.tomerar.keepclear.core.designsystem.component.KcListRow
import io.github.tomerar.keepclear.core.designsystem.component.KcSearchField
import io.github.tomerar.keepclear.core.designsystem.component.NoticeBar
import io.github.tomerar.keepclear.core.designsystem.component.RowBadge
import io.github.tomerar.keepclear.core.i18n.R
import io.github.tomerar.keepclear.core.model.Category
import io.github.tomerar.keepclear.core.safety.Confirmation
import io.github.tomerar.keepclear.engine.classify.ClassifiedItem
import io.github.tomerar.keepclear.engine.classify.Download
import io.github.tomerar.keepclear.engine.classify.DownloadState
import io.github.tomerar.keepclear.engine.classify.DownloadsReview
import io.github.tomerar.keepclear.engine.classify.FileType
import io.github.tomerar.keepclear.engine.classify.Total
import io.github.tomerar.keepclear.engine.scan.inventory.Arrival
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** One file of the Downloads list, for its own screen: what scans saw of it, and what can be decided. */
class DownloadsItem(
    val download: Download,
    val actions: DownloadsActions,
    /** Whether it is selected in the list, and the way to select it there (never to delete it from here). */
    val selected: Boolean = false,
    val onSelect: () -> Unit = {},
)

/** A day such as "Jan 8, 2027", isolated, in the phone's own time zone. */
@Composable
internal fun dayText(millis: Long): String = Bidi.isolate(
    Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
        .format(
            DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(LocalConfiguration.current.locales[0]),
        ),
)

/** A day of a list, such as "Dec 30" or, of another year, "Dec 30, 2025". */
@Composable
internal fun listDay(millis: Long): String {
    val zone = ZoneId.systemDefault()
    val day = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
    if (day.year != Instant.ofEpochMilli(LocalClock.current()).atZone(zone).year) return dayText(millis)
    val locale = LocalConfiguration.current.locales[0]
    val pattern = DateFormat.getBestDateTimePattern(locale, "dMMM")
    return Bidi.isolate(day.format(DateTimeFormatter.ofPattern(pattern, locale)))
}

/** "3 files · 120 MB are waiting": the sentence agrees with the number of files. */
@Composable
private fun totalSentence(id: Int, total: Total, vararg more: Any): String =
    pluralStringResource(id, total.files, Bidi.isolate(totalText(total)), *more)

/** Downloads on Home (U1, U3): always in the same place, with a fact and a way in. Nothing before the first scan. */
@Composable
internal fun DownloadsRow(ui: DownloadsUi, onOpen: () -> Unit) {
    val review = ui.review
    val existing = review.existing
    KcListRow(
        title = stringResource(R.string.downloads_title),
        modifier = Modifier.testTag("openDownloads"),
        supporting = when {
            review.pending.files > 0 -> totalSentence(R.plurals.downloads_home_ready, review.pending)
            !ui.upToDate -> stringResource(R.string.downloads_not_up_to_date)
            ui.firstLook -> stringResource(R.string.downloads_first_look)
            existing.files > 0 -> stringResource(R.string.downloads_home_existing, totalText(existing))
            else -> stringResource(R.string.downloads_nothing_new)
        },
        supportingModifier = Modifier.testTag("downloadsLine"),
        onClick = onOpen,
        badge = { RowBadge(KcIcons.File) },
    )
}

/**
 * S11b: the download folders in one list. It opens on what is new; older files and what was put off are one tap away,
 * under their own counts. Nothing is selected until the user selects it, and only what is on the screen can be: a
 * filter, a search or another view takes what it hides out of the selection.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DownloadsScreen(
    state: HomeUiState,
    actions: DownloadsActions,
    onOpenFile: (Download) -> Unit,
    onBack: () -> Unit,
    onDelete: (List<ClassifiedItem>, Confirmation) -> Unit = { _, _ -> },
    result: CleanResult? = null,
    onUndo: (CleanResult, Confirmation) -> Unit = { _, _ -> },
    onOpenTrash: () -> Unit = {},
    /** E4: held by the ViewModel; null keeps it here (tests). */
    selection: GroupSelection? = null,
) {
    val ui = state.downloads ?: DownloadsUi(DownloadsReview(), upToDate = false)
    val all = ui.review.all
    var filter by rememberSaveable(stateSaver = DownloadsFilter.saver) { mutableStateOf(DownloadsFilter()) }
    val shown = remember(all, filter) { filter.apply(all) }
    val types = remember(all, filter) { DownloadsFilter.types(all, filter) }
    val pool = remember(shown) { shown.filter { it.selectable }.map { it.item } }

    var localSelected by remember { mutableStateOf(setOf<String>()) }
    var localSwipe by remember { mutableStateOf<List<SwipeDecision>?>(null) }
    val session = selection ?: GroupSelection(
        selected = localSelected,
        onSelect = { localSelected = it },
        swipe = localSwipe,
        onSwipe = { localSwipe = it },
    )
    // Only what is shown counts as selected, whatever happened to the list since.
    val chosen = remember(pool, session.selected) { pool.filter { it.item.path in session.selected } }
    val chosenPaths = remember(chosen) { chosen.mapTo(LinkedHashSet()) { it.item.path } }
    // How many files a filter took out of the selection, to say so; 0 again with the next choice.
    var dropped by rememberSaveable { mutableStateOf(0) }
    val select: (Set<String>) -> Unit = {
        dropped = 0
        session.onSelect(it)
    }
    val show: (DownloadsFilter) -> Unit = { next ->
        filter = next
        val left = next.apply(all).mapTo(HashSet()) { it.path }
        val rest = chosenPaths.filterTo(LinkedHashSet()) { it in left }
        dropped += chosenPaths.size - rest.size
        if (rest != session.selected) session.onSelect(rest)
    }
    // What left the list in another way (decided, kept, changed) doesn't come back selected either.
    LaunchedEffect(session.selected, chosenPaths) {
        if (session.selected.size != chosenPaths.size) session.onSelect(chosenPaths)
    }
    val oneByOne = rememberOneByOne(pool, session)
    var confirming by remember { mutableStateOf<List<ClassifiedItem>?>(null) }
    val list = rememberLazyListState()
    // What just happened is the first thing in the list.
    LaunchedEffect(result) { if (result != null) list.scrollToItem(0) }
    PredictiveBackHandler(enabled = chosen.isNotEmpty() && !oneByOne.open) { progress ->
        // A cancelled gesture ends the collection with a CancellationException: the selection stays.
        progress.collect { }
        select(emptySet())
    }
    Scaffold(
        topBar = { SubScreenTopBar(stringResource(R.string.downloads_screen_title), onBack) },
        bottomBar = {
            if (chosen.isNotEmpty()) {
                SelectionBottomBar(
                    total = chosen.fold(Total()) { t, i -> t + i },
                    hidden = 0,
                    onClear = { select(emptySet()) },
                    onDelete = { confirming = chosen },
                ) {
                    // A decision is about a version a finished scan has on record; of the others nothing is known yet.
                    if (shown.none { it.path in chosenPaths && it.entry == null }) {
                        DecisionButtons(chosenPaths, actions)
                    }
                }
            }
        },
    ) { padding ->
        LazyColumn(
            state = list,
            modifier = Modifier.padding(padding).fillMaxSize().testTag("downloads"),
            contentPadding = PaddingValues(vertical = KcSpacing.s),
        ) {
            result?.let { r ->
                item(key = "result") {
                    CleanResultBanner(
                        r,
                        onUndo,
                        onOpenTrash = onOpenTrash,
                        modifier = Modifier.padding(horizontal = KcSpacing.m, vertical = KcSpacing.s)
                            .testTag("deleteResult"),
                    )
                }
            }
            item(key = "tools") { Tools(ui.review, filter, types, show) }
            item(key = "status") {
                Status(
                    ui = ui,
                    state = state,
                    actions = actions,
                    filter = filter,
                    shown = shown,
                    dropped = dropped,
                    onFilter = show,
                )
            }
            if (pool.size > 1) {
                item(key = "actions") {
                    val everything = chosen.size == pool.size
                    FlowRow(
                        modifier = Modifier.padding(horizontal = KcSpacing.xs),
                    ) {
                        KcButton(
                            stringResource(R.string.swipe_start),
                            onClick = oneByOne::start,
                            style = KcButtonStyle.Text,
                            modifier = Modifier.testTag("startSwipe"),
                        )
                        KcButton(
                            stringResource(
                                if (everything) R.string.review_unselect_all else R.string.group_select_shown,
                            ),
                            onClick = {
                                select(if (everything) emptySet() else pool.mapTo(LinkedHashSet()) { it.item.path })
                            },
                            style = KcButtonStyle.Text,
                            modifier = Modifier.testTag("selectAll"),
                        )
                    }
                }
            }
            items(shown, key = { it.path }) { download ->
                DownloadRow(
                    download,
                    selected = download.path in chosenPaths,
                    inNew = filter.view == DownloadsView.NEW,
                    onSelect = { on -> select(if (on) chosenPaths + download.path else chosenPaths - download.path) },
                    onOpen = { onOpenFile(download) },
                )
            }
        }
    }
    OneByOneReview(oneByOne) { marked ->
        select(marked.mapTo(LinkedHashSet()) { it.item.path })
        if (marked.isNotEmpty()) confirming = marked
    }
    confirming?.let { items ->
        EditableConfirm(
            items = items,
            onRemove = { removed ->
                confirming = (items - removed).ifEmpty { null }
                select(chosenPaths - removed.item.path)
            },
            onConfirm = {
                confirming = null
                select(emptySet())
                onDelete(items, userConfirmed(items.map { it.item.path }))
            },
            onDismiss = { confirming = null },
        )
    }
}

/** The search, the three views with their own counts, and the types there are files of. */
@Composable
private fun Tools(
    review: DownloadsReview,
    filter: DownloadsFilter,
    types: List<FileType>,
    onFilter: (DownloadsFilter) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(KcSpacing.xs)) {
        KcSearchField(
            filter.query,
            { onFilter(filter.copy(query = it)) },
            placeholder = stringResource(R.string.downloads_search),
            clearLabel = stringResource(R.string.grid_search_clear),
            modifier = Modifier.padding(horizontal = KcSpacing.m).testTag("downloadsSearch"),
        )
        Chips {
            for ((view, count) in listOf(
                DownloadsView.NEW to review.pending.files,
                DownloadsView.ALL to review.all.size,
                DownloadsView.LATER to review.later.files,
            )) {
                KcChoiceChip(
                    stringResource(viewName(view), countText(count)),
                    selected = filter.view == view,
                    onClick = { onFilter(DownloadsFilter(view = view, sort = filter.sort, query = filter.query)) },
                    modifier = Modifier.testTag("view_$view"),
                )
            }
        }
        Chips {
            KcChoiceChip(
                stringResource(R.string.downloads_large_only),
                selected = filter.large,
                onClick = { onFilter(filter.copy(large = !filter.large)) },
                modifier = Modifier.testTag("largeOnly"),
            )
            for (type in types) {
                KcChoiceChip(
                    stringResource(typeName(type)),
                    selected = filter.type == type,
                    onClick = { onFilter(filter.copy(type = if (filter.type == type) null else type)) },
                    modifier = Modifier.testTag("type_$type"),
                )
            }
        }
    }
}

/** One line of chips that scrolls sideways when it doesn't fit. */
@Composable
private fun Chips(content: @Composable () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = KcSpacing.m),
        horizontalArrangement = Arrangement.spacedBy(KcSpacing.s),
    ) { content() }
}

private fun viewName(view: DownloadsView): Int = when (view) {
    DownloadsView.NEW -> R.string.downloads_view_new
    DownloadsView.ALL -> R.string.downloads_view_all
    DownloadsView.LATER -> R.string.downloads_view_later
}

/** How much is shown and in which order, what KeepClear could see there and when, and what is missing. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Status(
    ui: DownloadsUi,
    state: HomeUiState,
    actions: DownloadsActions,
    filter: DownloadsFilter,
    shown: List<Download>,
    dropped: Int,
    onFilter: (DownloadsFilter) -> Unit,
) {
    Column(
        Modifier.padding(horizontal = KcSpacing.m, vertical = KcSpacing.s),
        verticalArrangement = Arrangement.spacedBy(KcSpacing.s),
    ) {
        if (state.scan is ScanState.Running) BusyLine()
        if (shown.isNotEmpty()) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    totalText(shown.fold(Total()) { t, d -> t + d.item }),
                    style = KeepClearTheme.type.number,
                    modifier = Modifier.align(Alignment.CenterVertically).testTag("downloadsTotal"),
                )
                if (shown.size > 1) SortChip(filter, onFilter)
            }
        }
        if (dropped > 0) {
            Text(
                pluralStringResource(
                    R.plurals.downloads_unselected,
                    dropped,
                    Bidi.isolate(pluralStringResource(R.plurals.file_count, dropped, countText(dropped))),
                ),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("downloadsUnselected"),
            )
        }
        if (shown.isEmpty()) Nothing(ui, filter, onFilter)
        if (!ui.upToDate && state.scan !is ScanState.Running) {
            Text(
                stringResource(R.string.downloads_not_up_to_date),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag("downloadsStale"),
            )
            KcButton(
                stringResource(R.string.scan_again),
                actions.onScanAgain,
                Modifier.testTag("downloadsScan"),
                style = KcButtonStyle.Tonal,
            )
        }
        val quiet = MaterialTheme.typography.bodySmall
        val quietColor = MaterialTheme.colorScheme.onSurfaceVariant
        if (state.allFiles != true) {
            Text(
                stringResource(R.string.downloads_media_only),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag("downloadsMediaOnly"),
            )
            KcButton(
                stringResource(R.string.downloads_open_system),
                actions.onOpenSystemDownloads,
                Modifier.testTag("downloadsOpenSystem"),
                style = KcButtonStyle.Text,
            )
            KcButton(
                stringResource(R.string.chosen_entry),
                actions.onChooseFiles,
                Modifier.testTag("downloadsChooseFiles"),
                style = KcButtonStyle.Text,
            )
        } else {
            Text(
                stringResource(R.string.downloads_scope_all),
                style = quiet,
                color = quietColor,
                modifier = Modifier.testTag("downloadsScope"),
            )
        }
        state.lastCheckedAt?.let {
            Text(
                stringResource(R.string.downloads_checked, momentText(it)),
                style = quiet,
                color = quietColor,
                modifier = Modifier.testTag("downloadsChecked"),
            )
        }
    }
}

/** The order the list is in; a tap offers the other one. */
@Composable
private fun SortChip(filter: DownloadsFilter, onFilter: (DownloadsFilter) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val names = mapOf(
        DownloadsSort.NEWEST to stringResource(R.string.group_sort_newest),
        DownloadsSort.LARGEST to stringResource(R.string.group_sort_largest),
    )
    Box {
        FilterChip(
            selected = false,
            onClick = { open = true },
            label = { Text(names.getValue(filter.sort)) },
            trailingIcon = { Icon(KcIcons.ExpandMore, contentDescription = null, Modifier.size(18.dp)) },
            modifier = Modifier.semantics { role = Role.DropdownList }.testTag("downloadsSort"),
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (sort in DownloadsSort.entries) {
                DropdownMenuItem(
                    text = { Text(names.getValue(sort)) },
                    onClick = {
                        open = false
                        onFilter(filter.copy(sort = sort))
                    },
                    trailingIcon = if (sort == filter.sort) {
                        { Icon(KcIcons.Selected, contentDescription = null, Modifier.size(20.dp)) }
                    } else {
                        null
                    },
                    modifier = Modifier.semantics { selected = sort == filter.sort }.testTag("sort_$sort"),
                )
            }
        }
    }
}

/** Why the list is empty, and the one way on from there. */
@Composable
private fun Nothing(ui: DownloadsUi, filter: DownloadsFilter, onFilter: (DownloadsFilter) -> Unit) {
    val review = ui.review
    val (text, tag) = when {
        filter.narrowed -> R.string.downloads_no_match to "downloadsNoMatch"
        filter.view == DownloadsView.LATER -> R.string.downloads_empty_later to "downloadsEmpty"
        filter.view == DownloadsView.ALL -> R.string.downloads_empty_all to "downloadsEmpty"
        ui.firstLook -> R.string.downloads_first_look to "downloadsFirstLook"
        else -> R.string.downloads_empty_new to "downloadsEmpty"
    }
    // Of a scan that didn't finish nobody can say that nothing is new; the sentence about it says so instead.
    if (ui.upToDate || filter.narrowed || filter.view == DownloadsView.LATER) {
        Text(stringResource(text), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.testTag(tag))
    }
    when {
        filter.narrowed -> KcButton(
            stringResource(R.string.group_clear_filter),
            { onFilter(filter.widened()) },
            Modifier.testTag("downloadsClearFilter"),
            style = KcButtonStyle.Tonal,
        )

        filter.view == DownloadsView.ALL -> Unit

        review.existing.files > 0 && filter.view == DownloadsView.NEW -> KcButton(
            stringResource(R.string.downloads_show_large),
            { onFilter(DownloadsFilter(DownloadsView.ALL, large = true, sort = DownloadsSort.LARGEST)) },
            Modifier.testTag("downloadsShowLarge"),
            style = KcButtonStyle.Tonal,
        )

        review.all.isNotEmpty() -> KcButton(
            stringResource(R.string.downloads_show_all),
            { onFilter(DownloadsFilter(DownloadsView.ALL, sort = filter.sort)) },
            Modifier.testTag("downloadsShowAll"),
            style = KcButtonStyle.Tonal,
        )
    }
}

/**
 * One file: what it is, its name with its ending, its size and date, and where it stands. A tap shows it; only the
 * box selects it. Nothing here opens or installs the file.
 */
@Composable
private fun DownloadRow(
    download: Download,
    selected: Boolean,
    inNew: Boolean,
    onSelect: (Boolean) -> Unit,
    onOpen: () -> Unit,
) {
    val name = download.path.substringAfterLast('/')
    val spoken = Bidi.strip(name)
    val select = stringResource(R.string.downloads_select, Bidi.isolate(spoken))
    Row(
        modifier = Modifier.fillMaxWidth()
            .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .clickable(onClickLabel = stringResource(R.string.home_see_details), role = Role.Button, onClick = onOpen)
            .heightIn(min = 64.dp).padding(start = KcSpacing.m, end = KcSpacing.xs)
            .testTag("download_$name"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KcSpacing.m),
    ) {
        FilePicture(download.item, download.type)
        Column(Modifier.weight(1f).padding(vertical = KcSpacing.s)) {
            Text(
                ShortName.display(name),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.semantics { contentDescription = spoken }.testTag("downloadName"),
            )
            Text(
                listOf(
                    stringResource(typeNoun(download.type)),
                    sizeText(download.item.item.size),
                    listDay(download.item.item.mtimeMillis),
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // In the list of what is new that word says nothing; what changed or came back still says so.
            if (!inNew || download.state != DownloadState.NEW) standing(download)?.let { StateTag(it, "downloadState") }
        }
        if (download.selectable) {
            Checkbox(
                checked = selected,
                onCheckedChange = onSelect,
                modifier = Modifier.size(48.dp).semantics { contentDescription = select }.testTag("select_$name"),
            )
        }
    }
}

/** A picture or a video shows itself; everything else the sign of its kind, never the icon of an app. */
@Composable
internal fun FilePicture(item: ClassifiedItem, type: FileType) {
    Box(contentAlignment = Alignment.Center) {
        RowBadge(typeIcon(type))
        if (type == FileType.PHOTOS || type == FileType.VIDEOS) {
            Box(Modifier.size(40.dp).clip(KcShapes.thumbnail)) { Thumb(item, 40, showName = false) }
        }
    }
}

@Composable
internal fun typeIcon(type: FileType): ImageVector = when (type) {
    FileType.INSTALLERS -> KcIcons.Installer
    FileType.ARCHIVES -> KcIcons.Move
    FileType.DOCUMENTS -> KcIcons.Document
    FileType.PHOTOS -> KcIcons.Image
    FileType.VIDEOS -> KcIcons.Video
    FileType.AUDIO -> KcIcons.Audio
    FileType.OTHER -> KcIcons.File
}

private fun typeNoun(type: FileType): Int = when (type) {
    FileType.INSTALLERS -> R.string.downloads_noun_installer
    FileType.ARCHIVES -> R.string.downloads_noun_archive
    FileType.DOCUMENTS -> R.string.downloads_noun_document
    FileType.PHOTOS -> R.string.downloads_noun_photo
    FileType.VIDEOS -> R.string.downloads_noun_video
    FileType.AUDIO -> R.string.downloads_noun_audio
    FileType.OTHER -> R.string.downloads_noun_file
}

/** In words, never by colour: new, changed, back after a reminder, put off, kept, or which list has it. */
@Composable
private fun standing(download: Download): String? = when (download.state) {
    DownloadState.NEW -> stringResource(R.string.downloads_state_new)

    DownloadState.CHANGED -> stringResource(R.string.downloads_state_changed)

    DownloadState.DUE -> stringResource(R.string.downloads_state_due)

    DownloadState.LATER -> stringResource(R.string.downloads_state_later, dayText(download.dueAt ?: 0))

    DownloadState.KEPT -> stringResource(R.string.downloads_state_kept)

    DownloadState.BEFORE, DownloadState.UNKNOWN -> null

    DownloadState.NOT_REVIEWED -> stringResource(
        when (download.item.category) {
            Category.SAFE -> R.string.downloads_state_safe
            Category.MOVE -> R.string.downloads_state_move
            else -> R.string.downloads_state_protected
        },
    )
}

/** A short fact about a file in a list, in words. */
@Composable
internal fun StateTag(text: String, tag: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(top = KcSpacing.xs).clip(KcShapes.chip)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .padding(horizontal = KcSpacing.s, vertical = 2.dp).testTag(tag),
    )
}

/** "Keep this version" and "Remind me later" for the files at [paths]; [onDone] runs once one was chosen. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DecisionButtons(
    paths: Set<String>,
    actions: DownloadsActions,
    onDone: () -> Unit = {},
    keep: Boolean = true,
) {
    var asking by rememberSaveable { mutableStateOf(false) }
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (keep) {
            KcButton(
                stringResource(R.string.downloads_keep),
                onClick = {
                    actions.onKeep(paths)
                    onDone()
                },
                style = KcButtonStyle.Text,
                modifier = Modifier.testTag("keepVersion"),
            )
        }
        KcButton(
            stringResource(R.string.downloads_later_button),
            onClick = { asking = true },
            style = KcButtonStyle.Text,
            modifier = Modifier.testTag("remindLater"),
        )
    }
    if (asking) {
        LaterSheet(onDismiss = { asking = false }) { dueAt ->
            asking = false
            actions.onLater(paths, dueAt)
            onDone()
        }
    }
}

/** When "Remind me later" brings a file back: three plain choices, each the start of a day. */
@Composable
internal fun LaterSheet(onDismiss: () -> Unit, onChoose: (dueAt: Long) -> Unit) {
    val clock = LocalClock.current
    InfoSheet(
        title = stringResource(R.string.downloads_later_title),
        dismissText = stringResource(R.string.home_notice_dismiss),
        onDismiss = onDismiss,
        modifier = Modifier.testTag("laterSheet"),
    ) {
        Text(stringResource(R.string.downloads_later_note), style = MaterialTheme.typography.bodyMedium)
        for (choice in LaterChoice.entries) {
            val dueAt = choice.dueAt(clock(), ZoneId.systemDefault())
            val label = when (choice) {
                LaterChoice.TOMORROW -> R.string.downloads_later_tomorrow
                LaterChoice.WEEK -> R.string.downloads_later_week
                LaterChoice.MONTH -> R.string.downloads_later_month
            }
            KcButton(
                // S11b: the day itself, before anything is saved.
                stringResource(R.string.downloads_later_day, stringResource(label), dayText(dueAt)),
                onClick = { onChoose(dueAt) },
                style = KcButtonStyle.Tonal,
                modifier = Modifier.fillMaxWidth().testTag("later_$choice"),
            )
        }
    }
}

/** U4: when the file was first seen or changed, what moving it to the trash does, and what can be decided about it. */
@Composable
internal fun DownloadsItemFacts(path: String, item: DownloadsItem, onBack: () -> Unit) {
    val download = item.download
    if (!download.selectable) return
    val entry = download.entry
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            when {
                entry == null -> {
                    stringResource(R.string.downloads_seen_unknown)
                }

                download.state == DownloadState.LATER -> {
                    stringResource(R.string.downloads_seen_later, dayText(download.dueAt ?: 0))
                }

                download.state == DownloadState.KEPT -> {
                    stringResource(R.string.downloads_seen_kept)
                }

                else -> {
                    stringResource(
                        when (entry.arrival) {
                            Arrival.BASELINE -> R.string.downloads_seen_before
                            Arrival.NEW -> R.string.downloads_seen_new
                            Arrival.CHANGED -> R.string.downloads_seen_changed
                        },
                        dayText(if (entry.arrival == Arrival.CHANGED) entry.versionSeenAt else entry.firstSeenAt),
                    )
                }
            },
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.testTag("downloadsSeen"),
        )
        Text(stringResource(R.string.downloads_trash_note), style = MaterialTheme.typography.bodyMedium)
        if (!item.selected) {
            KcButton(
                stringResource(R.string.downloads_select_in_list),
                onClick = {
                    item.onSelect()
                    onBack()
                },
                style = KcButtonStyle.Tonal,
                modifier = Modifier.fillMaxWidth().testTag("selectInList"),
            )
        }
        if (entry == null) return@Column
        DecisionButtons(setOf(path), item.actions, onDone = onBack, keep = download.state != DownloadState.KEPT)
        if (download.state == DownloadState.KEPT || download.state == DownloadState.LATER) {
            KcButton(
                stringResource(
                    if (download.state == DownloadState.LATER) {
                        R.string.groups_forget_reminder
                    } else {
                        R.string.downloads_forget
                    },
                ),
                onClick = {
                    item.actions.onForget(path)
                    onBack()
                },
                style = KcButtonStyle.Text,
                modifier = Modifier.testTag("forgetDecision"),
            )
        } else {
            Text(
                stringResource(R.string.downloads_keep_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** The short notice after a decision, with „חזרה”; a failed save says so and has nothing to undo. */
@Composable
internal fun DownloadsNoticeBar(notice: DownloadsNotice, actions: DownloadsActions) {
    val failed = notice.kind == DownloadsNotice.Kind.NOT_SAVED
    val count = notice.before.size
    val files = Bidi.isolate(pluralStringResource(R.plurals.file_count, count, countText(count)))
    val message = when (notice.kind) {
        DownloadsNotice.Kind.KEPT -> {
            pluralStringResource(R.plurals.downloads_notice_kept, count, files)
        }

        DownloadsNotice.Kind.LATER -> {
            pluralStringResource(R.plurals.downloads_notice_later, count, files, dayText(notice.dueAt ?: 0))
        }

        DownloadsNotice.Kind.NO_REMINDER -> {
            stringResource(R.string.groups_notice_no_reminder)
        }

        DownloadsNotice.Kind.NO_DECISION -> {
            stringResource(R.string.downloads_notice_no_decision)
        }

        DownloadsNotice.Kind.NOT_SAVED -> {
            stringResource(R.string.downloads_notice_not_saved)
        }
    }
    Box(Modifier.fillMaxSize().navigationBarsPadding().imePadding(), contentAlignment = Alignment.BottomCenter) {
        Box(Modifier.widthIn(max = 560.dp).padding(16.dp)) {
            // Two decisions in a row may read the same; each one gets its own full time on the screen.
            key(notice) {
                NoticeBar(
                    message = message,
                    actionText = stringResource(if (failed) R.string.home_notice_dismiss else R.string.notice_undo),
                    onAction = { if (failed) actions.onNoticeDone() else actions.onUndo(notice) },
                    onDismiss = actions.onNoticeDone,
                    modifier = Modifier.testTag("downloadsNotice"),
                    actionModifier = Modifier.testTag("downloadsNoticeUndo"),
                )
            }
        }
    }
}
