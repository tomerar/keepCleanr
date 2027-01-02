// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.tomerar.keepclear.core.common.Bidi
import io.github.tomerar.keepclear.core.designsystem.KcIcons
import io.github.tomerar.keepclear.core.designsystem.KeepClearTheme
import io.github.tomerar.keepclear.core.designsystem.component.InfoSheet
import io.github.tomerar.keepclear.core.designsystem.component.KcButton
import io.github.tomerar.keepclear.core.designsystem.component.KcButtonStyle
import io.github.tomerar.keepclear.core.designsystem.component.KcCard
import io.github.tomerar.keepclear.core.designsystem.component.NoticeBar
import io.github.tomerar.keepclear.core.i18n.R
import io.github.tomerar.keepclear.engine.classify.DownloadKind
import io.github.tomerar.keepclear.engine.classify.DownloadsReview
import io.github.tomerar.keepclear.engine.classify.GroupSummary
import io.github.tomerar.keepclear.engine.classify.Total
import io.github.tomerar.keepclear.engine.scan.inventory.Arrival
import io.github.tomerar.keepclear.engine.scan.inventory.ReviewEntry
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** One file that waits in Downloads, for its own screen: what scans saw of it, and what can be decided. */
class DownloadsItem(val entry: ReviewEntry, val actions: DownloadsActions)

/** A day such as "Jan 8, 2027", isolated, in the phone's own time zone. */
@Composable
internal fun dayText(millis: Long): String = Bidi.isolate(
    Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
        .format(
            DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(LocalConfiguration.current.locales[0]),
        ),
)

/** "3 files · 120 MB are waiting": the sentence agrees with the number of files. */
@Composable
private fun totalSentence(id: Int, total: Total, vararg more: Any): String =
    pluralStringResource(id, total.files, Bidi.isolate(totalText(total)), *more)

/** The one Home entry (U1, U3): a fact and a way in. Nothing is shown before the first scan. */
@Composable
internal fun DownloadsCard(state: HomeUiState, onOpen: () -> Unit) {
    val ui = state.downloads ?: return
    val review = ui.review
    val existing = review.existing
    KcCard(onClick = onOpen, modifier = Modifier.testTag("openDownloads")) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.downloads_title), style = MaterialTheme.typography.titleMedium)
                Text(
                    when {
                        review.pending.files > 0 -> totalSentence(R.plurals.downloads_home_ready, review.pending)
                        !ui.upToDate -> stringResource(R.string.downloads_not_up_to_date)
                        ui.firstLook -> stringResource(R.string.downloads_first_look)
                        existing != null -> stringResource(R.string.downloads_home_existing, totalText(existing.total))
                        else -> stringResource(R.string.downloads_nothing_new)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("downloadsLine"),
                )
            }
            Icon(KcIcons.Chevron, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** U1: what is shown may be older than today; a full scan that just ended says so itself. */
@Composable
internal fun LastChecked(state: HomeUiState) {
    val at = state.lastCheckedAt ?: return
    if ((state.scan as? ScanState.Done)?.complete == true) return
    Text(
        stringResource(R.string.downloads_checked, dayText(at)),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.testTag("lastChecked"),
    )
}

/** "What's new in Downloads": short lists that open in the usual review screen. Nothing is selected here. */
@Composable
internal fun DownloadsScreen(
    state: HomeUiState,
    actions: DownloadsActions,
    onOpenGroup: (String) -> Unit,
    onBack: () -> Unit,
) {
    val ui = state.downloads ?: DownloadsUi(DownloadsReview(), upToDate = false)
    val review = ui.review
    Scaffold(topBar = { SubScreenTopBar(stringResource(R.string.downloads_title), onBack) }) { padding ->
        LazyColumn(
            modifier = Modifier.padding(padding).fillMaxSize().testTag("downloads"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { Status(ui, state, actions) }
            groups(review.groups, onOpenGroup)
            review.existing?.let { existing ->
                item {
                    Text(
                        stringResource(R.string.downloads_existing_header),
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(top = 8.dp).semantics { heading() },
                    )
                }
                groups(listOf(existing), onOpenGroup)
            }
            item { Footer(ui, state) }
        }
    }
}

@Composable
private fun Status(ui: DownloadsUi, state: HomeUiState, actions: DownloadsActions) {
    val pending = ui.review.pending
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (state.scan is ScanState.Running) BusyLine()
        when {
            pending.files > 0 -> {
                Text(
                    totalText(pending),
                    style = KeepClearTheme.type.number,
                    modifier = Modifier.testTag("downloadsTotal"),
                )
                Text(stringResource(R.string.downloads_intro), style = MaterialTheme.typography.bodyMedium)
            }

            ui.firstLook -> {
                Text(
                    stringResource(R.string.downloads_first_look),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.testTag("downloadsFirstLook"),
                )
            }

            ui.upToDate -> {
                Text(
                    stringResource(R.string.downloads_nothing_new),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.testTag("downloadsEmpty"),
                )
            }
        }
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
                style = KcButtonStyle.Tonal,
            )
        }
    }
}

private fun LazyListScope.groups(groups: List<GroupSummary>, onOpen: (String) -> Unit) {
    items(groups.size, key = { groups[it].ruleId }) { i ->
        val group = groups[i]
        val text = RuleText.of(group.ruleId)
        KcCard(onClick = { onOpen(group.ruleId) }, modifier = Modifier.testTag("group_${group.ruleId}")) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(iconOf(group.ruleId), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(text.group), style = MaterialTheme.typography.titleMedium)
                    Text(totalText(group.total), style = KeepClearTheme.type.number)
                }
                Icon(KcIcons.Chevron, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun iconOf(groupId: String): ImageVector = when (groupId) {
    DownloadKind.INSTALLERS.groupId -> KcIcons.Apps
    DownloadKind.ARCHIVES.groupId -> KcIcons.Move
    DownloadKind.DOCUMENTS.groupId -> KcIcons.Document
    else -> KcIcons.File
}

@Composable
private fun Footer(ui: DownloadsUi, state: HomeUiState) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(top = 8.dp)) {
        val later = ui.review.later
        val due = ui.review.nextDueAt
        if (later.files > 0 && due != null) {
            Text(
                totalSentence(R.plurals.downloads_later, later, dayText(due)),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag("downloadsLater"),
            )
        }
        state.lastCheckedAt?.let {
            Text(
                stringResource(R.string.downloads_checked, dayText(it)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("downloadsChecked"),
            )
        }
    }
}

/** "Keep this version" and "Remind me later" for the files at [paths]; [onDone] runs once one was chosen. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DecisionButtons(paths: Set<String>, actions: DownloadsActions, onDone: () -> Unit = {}) {
    var asking by rememberSaveable { mutableStateOf(false) }
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        KcButton(
            stringResource(R.string.downloads_keep),
            onClick = {
                actions.onKeep(paths)
                onDone()
            },
            style = KcButtonStyle.Text,
            modifier = Modifier.testTag("keepVersion"),
        )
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
            KcButton(
                stringResource(
                    when (choice) {
                        LaterChoice.TOMORROW -> R.string.downloads_later_tomorrow
                        LaterChoice.WEEK -> R.string.downloads_later_week
                        LaterChoice.MONTH -> R.string.downloads_later_month
                    },
                ),
                onClick = { onChoose(choice.dueAt(clock(), ZoneId.systemDefault())) },
                style = KcButtonStyle.Tonal,
                modifier = Modifier.fillMaxWidth().testTag("later_$choice"),
            )
        }
    }
}

/** U4: when the file was first seen or changed, what moving it to the trash does, and the two decisions. */
@Composable
internal fun DownloadsItemFacts(path: String, item: DownloadsItem, onBack: () -> Unit) {
    val entry = item.entry
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(
                when (entry.arrival) {
                    Arrival.BASELINE -> R.string.downloads_seen_before
                    Arrival.NEW -> R.string.downloads_seen_new
                    Arrival.CHANGED -> R.string.downloads_seen_changed
                },
                dayText(if (entry.arrival == Arrival.CHANGED) entry.versionSeenAt else entry.firstSeenAt),
            ),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.testTag("downloadsSeen"),
        )
        Text(stringResource(R.string.downloads_trash_note), style = MaterialTheme.typography.bodyMedium)
        DecisionButtons(setOf(path), item.actions, onDone = onBack)
        Text(
            stringResource(R.string.downloads_keep_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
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
