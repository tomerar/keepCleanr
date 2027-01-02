// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.tomerar.keepclear.core.common.Bidi
import io.github.tomerar.keepclear.core.designsystem.KcIcons
import io.github.tomerar.keepclear.core.designsystem.KcLane
import io.github.tomerar.keepclear.core.designsystem.KeepClearTheme
import io.github.tomerar.keepclear.core.designsystem.component.InfoSheet
import io.github.tomerar.keepclear.core.designsystem.component.KcButton
import io.github.tomerar.keepclear.core.designsystem.component.KcCard
import io.github.tomerar.keepclear.core.designsystem.component.KcListCard
import io.github.tomerar.keepclear.core.designsystem.component.KcListRow
import io.github.tomerar.keepclear.core.designsystem.component.LaneBadge
import io.github.tomerar.keepclear.core.designsystem.component.RowBadge
import io.github.tomerar.keepclear.core.i18n.R
import io.github.tomerar.keepclear.core.model.Category
import io.github.tomerar.keepclear.engine.classify.DownloadsReview
import io.github.tomerar.keepclear.engine.classify.GoalCover
import io.github.tomerar.keepclear.engine.classify.KindChange
import io.github.tomerar.keepclear.engine.classify.PhoneStorage
import io.github.tomerar.keepclear.engine.classify.Suggestion
import io.github.tomerar.keepclear.engine.classify.SuggestionKind
import io.github.tomerar.keepclear.engine.classify.Suggestions
import io.github.tomerar.keepclear.engine.classify.Total
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs

/** The suggestions for what [HomeUiState] shows now (maintenance S12a); null before a scan. */
internal fun HomeUiState.suggestions(now: Long): Suggestions? {
    val summary = summary ?: return null
    // A card's trash sits on the card: emptying it frees nothing on the phone.
    val trash = trash.entries.filter { PhoneStorage.contains(it.trashedPath) }
        .fold(Total()) { t, e -> Total(t.files + 1, t.bytes + e.size) }
    val facts = Suggestions.Facts(
        downloads = downloads?.review ?: DownloadsReview(),
        decisions = downloads?.decisions.orEmpty(),
        copies = copyGroups,
        trash = trash,
        gap = goalGap,
        change = kindChange ?: KindChange.TooEarly,
    )
    return Suggestions.of(summary, facts, now)
}

private val Suggestion.key: String get() = ruleId ?: kind.name

/**
 * Maintenance S12a: what could be done next, each with its reason. A row opens its explanation, and from there the
 * screen where it is decided. Nothing is selected, cleaned or counted as free because of it.
 */
@Composable
internal fun SuggestionsSection(state: HomeUiState, actions: SpaceActions, onOpen: (Screen) -> Unit) {
    val found = suggestionsOf(state)
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(R.string.suggest_title),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.semantics { heading() },
        )
        if (found == null) {
            val text = if (state.summary == null) R.string.suggest_after_scan else R.string.suggest_working
            Text(
                stringResource(text),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag("suggestAfterScan"),
            )
            return@Column
        }
        if ((state.scan as? ScanState.Done)?.complete == false || state.scanStopped) {
            Text(
                stringResource(R.string.scan_incomplete),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag("suggestIncomplete"),
            )
        }
        if (found.quiet) {
            Text(
                stringResource(if (state.goalGap == 0L) R.string.suggest_goal_reached else R.string.suggest_none),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag("suggestNone"),
            )
        }
        KcListCard(
            found.list.map { s ->
                {
                    KcListRow(
                        title = suggestionTitle(s),
                        numbers = totalText(s.files),
                        supporting = stringResource(
                            if (s.kind == SuggestionKind.CLEAN) R.string.suggest_clean_short else reason(s),
                        ),
                        badge = { SuggestionBadge(s.kind) },
                        onClick = { open = s.key },
                        modifier = Modifier.testTag("suggest_${s.key}"),
                    )
                }
            },
        )
        found.goal?.let { CoverText(it) }
        if (found.list.any { it.upTo != null }) {
            Text(
                stringResource(R.string.space_help_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    val shown = found?.list?.firstOrNull { it.key == open } ?: return
    SuggestionSheet(shown, state.kindChange, onDismiss = { open = null }) {
        open = null
        when (shown.kind) {
            SuggestionKind.DUE, SuggestionKind.DOWNLOADS, SuggestionKind.OLDER_DOWNLOADS -> onOpen(Screen.Downloads)
            SuggestionKind.CLEAN -> onOpen(Screen.CategoryList(Category.SAFE))
            SuggestionKind.GROUP -> shown.ruleId?.let { onOpen(Screen.Group(it, Category.REVIEW)) }
            SuggestionKind.REPEATED -> onOpen(Screen.Copies)
            SuggestionKind.TRASH -> actions.onOpenTrash()
            SuggestionKind.BACK_UP -> actions.onOpenBackup()
        }
    }
}

/**
 * The suggestions for [state], again when something they are worked out from changes. With many files that is done off
 * the main thread, and the earlier list stays until the new one is there; null when there is none yet.
 */
@Composable
private fun suggestionsOf(state: HomeUiState): Suggestions? {
    val from = listOf(
        state.summary,
        state.downloads,
        state.copyGroups,
        state.trash.entries,
        state.goalGap,
        state.kindChange,
    )
    val files = state.summary?.totals?.values?.sumOf { it.files } ?: 0
    if (files <= AT_ONCE) return remember(from) { state.suggestions(System.currentTimeMillis()) }
    val found by produceState<Suggestions?>(null, from) {
        value = withContext(Dispatchers.Default) { state.suggestions(System.currentTimeMillis()) }
    }
    return found
}

/** So few files are looked through within one frame. */
private const val AT_ONCE = 2_000

/** The goal against all of it together: what would still be missing, and where the rest is. */
@Composable
private fun CoverText(goal: GoalCover) {
    val lines = buildList {
        if (goal.covered > 0) add(stringResource(R.string.suggest_cover, sizeText(goal.covered)))
        add(
            if (goal.missing > 0) {
                stringResource(R.string.suggest_missing, sizeText(goal.missing))
            } else {
                stringResource(R.string.suggest_enough)
            },
        )
    }
    Text(
        lines.joinToString(" "),
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.testTag("suggestCover"),
    )
}

@Composable
private fun SuggestionBadge(kind: SuggestionKind) = when (kind) {
    SuggestionKind.CLEAN -> LaneBadge(KcLane.SAFE)
    SuggestionKind.GROUP -> LaneBadge(KcLane.REVIEW)
    SuggestionKind.BACK_UP -> LaneBadge(KcLane.MOVE)
    SuggestionKind.TRASH -> RowBadge(KcIcons.Trash)
    SuggestionKind.DUE -> RowBadge(KcIcons.Schedule)
    SuggestionKind.DOWNLOADS, SuggestionKind.OLDER_DOWNLOADS, SuggestionKind.REPEATED -> RowBadge(KcIcons.Document)
}

@Composable
private fun suggestionTitle(s: Suggestion): String = when (s.kind) {
    SuggestionKind.DUE -> stringResource(R.string.suggest_due)
    SuggestionKind.DOWNLOADS -> stringResource(R.string.suggest_downloads)
    SuggestionKind.CLEAN -> categoryTitle(Category.SAFE)
    SuggestionKind.TRASH -> stringResource(R.string.space_help_trash)
    SuggestionKind.OLDER_DOWNLOADS -> stringResource(R.string.suggest_older)
    SuggestionKind.GROUP -> stringResource(RuleText.of(s.ruleId.orEmpty()).group)
    SuggestionKind.REPEATED -> stringResource(R.string.suggest_repeated)
    SuggestionKind.BACK_UP -> categoryTitle(Category.MOVE)
}

private fun reason(s: Suggestion): Int = when (s.kind) {
    SuggestionKind.DUE -> R.string.suggest_due_why
    SuggestionKind.DOWNLOADS -> R.string.suggest_downloads_why
    SuggestionKind.CLEAN -> R.string.suggest_clean_why
    SuggestionKind.TRASH -> R.string.suggest_trash_why
    SuggestionKind.OLDER_DOWNLOADS -> R.string.suggest_older_why
    SuggestionKind.GROUP -> RuleText.of(s.ruleId.orEmpty()).why
    SuggestionKind.REPEATED -> R.string.suggest_repeated_why
    SuggestionKind.BACK_UP -> R.string.suggest_backup_why
}

/** What is uncertain about it, or what it costs. */
private fun limit(s: Suggestion): Int = when (s.kind) {
    SuggestionKind.DUE, SuggestionKind.DOWNLOADS, SuggestionKind.OLDER_DOWNLOADS -> R.string.suggest_downloads_limit
    SuggestionKind.CLEAN -> R.string.suggest_clean_limit
    SuggestionKind.TRASH -> R.string.suggest_trash_limit
    SuggestionKind.GROUP -> RuleText.of(s.ruleId.orEmpty()).ifDeleted
    SuggestionKind.REPEATED -> R.string.suggest_repeated_limit
    SuggestionKind.BACK_UP -> R.string.suggest_backup_limit
}

private fun openLabel(kind: SuggestionKind): Int = when (kind) {
    SuggestionKind.DUE, SuggestionKind.DOWNLOADS, SuggestionKind.OLDER_DOWNLOADS -> R.string.suggest_open_downloads
    SuggestionKind.CLEAN, SuggestionKind.GROUP -> R.string.suggest_open_files
    SuggestionKind.TRASH -> R.string.manage_space_open_trash
    SuggestionKind.REPEATED -> R.string.copies_entry_title
    SuggestionKind.BACK_UP -> R.string.home_big_win_backup_button
}

/** One suggestion explained: why, which files, what to know and how much, each under its own heading. */
@Composable
private fun SuggestionSheet(s: Suggestion, change: KindChange?, onDismiss: () -> Unit, onGo: () -> Unit) {
    InfoSheet(
        title = suggestionTitle(s),
        dismissText = stringResource(R.string.home_notice_dismiss),
        onDismiss = onDismiss,
        modifier = Modifier.testTag("suggestSheet"),
        primaryButton = {
            KcButton(
                stringResource(openLabel(s.kind)),
                onClick = onGo,
                modifier = Modifier.fillMaxWidth().testTag("suggestOpen"),
            )
        },
    ) {
        Part(R.string.label_why) {
            Text(stringResource(reason(s)), style = MaterialTheme.typography.bodyMedium)
            val grew = s.grewBy
            if (grew != null && change is KindChange.Between) {
                Text(
                    stringResource(
                        R.string.suggest_backup_grew,
                        sizeText(grew),
                        shortDay(change.from),
                        shortDay(change.to),
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.testTag("suggestGrew"),
                )
            }
        }
        Part(R.string.suggest_which) {
            Text(totalText(s.files), style = KeepClearTheme.type.number)
            if (s.largest.size > 1) {
                Text(stringResource(R.string.suggest_largest), style = MaterialTheme.typography.bodyMedium)
            }
            for (item in s.largest) {
                Text(
                    countAndSize(Bidi.fileName(item.item.path.substringAfterLast('/')), sizeText(item.item.size)),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (s.elsewhere.files > 0) {
                Text(
                    countSentence(R.plurals.suggest_elsewhere, s.elsewhere.files, sizeText(s.elsewhere.bytes)),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.testTag("suggestElsewhere"),
                )
            }
        }
        Part(
            if (s.kind ==
                SuggestionKind.GROUP
            ) {
                R.string.label_if_deleted
            } else {
                R.string.suggest_know
            },
        ) { Text(stringResource(limit(s)), style = MaterialTheme.typography.bodyMedium) }
        Part(R.string.suggest_effect) {
            val upTo = s.upTo
            Text(
                when {
                    upTo != null -> stringResource(R.string.suggest_effect_up_to, sizeText(upTo))
                    s.kind == SuggestionKind.BACK_UP -> stringResource(R.string.suggest_effect_backup)
                    else -> stringResource(R.string.suggest_effect_unknown)
                },
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag("suggestEffect"),
            )
            if (upTo != null && upTo < s.files.bytes) {
                Text(stringResource(R.string.suggest_effect_copies), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun Part(title: Int, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            stringResource(title),
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.semantics { heading() },
        )
        content()
    }
}

/** Maintenance S12b: what grew and what shrank by kind between two days, or why that can't be said. */
@Composable
internal fun WhatChanged(change: KindChange) {
    KcCard(modifier = Modifier.testTag("whatChanged")) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.changed_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            when (change) {
                KindChange.TooEarly -> Text(stringResource(R.string.changed_early))
                KindChange.OtherAccess -> Text(stringResource(R.string.changed_access))
                KindChange.OnlyChosen -> Text(stringResource(R.string.changed_chosen))
                is KindChange.Between -> Changes(change)
            }
        }
    }
}

@Composable
private fun Changes(change: KindChange.Between) {
    Text(
        stringResource(R.string.changed_between, shortDay(change.from), shortDay(change.to)),
        style = MaterialTheme.typography.bodyMedium,
    )
    if (change.changes.isEmpty()) {
        Text(stringResource(R.string.changed_little), style = MaterialTheme.typography.bodyMedium)
    }
    for ((type, bytes) in change.changes) {
        Row(
            Modifier.fillMaxWidth().semantics(mergeDescendants = true) { }.testTag("changed_${type.name}"),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                stringResource(typeName(type)),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            Text(
                stringResource(if (bytes > 0) R.string.changed_more else R.string.changed_less, sizeText(abs(bytes))),
                style = KeepClearTheme.type.number,
            )
        }
    }
    Text(
        stringResource(R.string.changed_note),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
