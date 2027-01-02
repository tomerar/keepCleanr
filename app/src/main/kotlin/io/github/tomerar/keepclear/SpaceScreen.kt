// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.tomerar.keepclear.core.common.Bidi
import io.github.tomerar.keepclear.core.designsystem.KcIcons
import io.github.tomerar.keepclear.core.designsystem.KeepClearTheme
import io.github.tomerar.keepclear.core.designsystem.component.ConfirmSheet
import io.github.tomerar.keepclear.core.designsystem.component.DayLine
import io.github.tomerar.keepclear.core.designsystem.component.DayPoint
import io.github.tomerar.keepclear.core.designsystem.component.InfoSheet
import io.github.tomerar.keepclear.core.designsystem.component.KcButton
import io.github.tomerar.keepclear.core.designsystem.component.KcButtonStyle
import io.github.tomerar.keepclear.core.designsystem.component.KcCard
import io.github.tomerar.keepclear.core.i18n.R
import io.github.tomerar.keepclear.engine.classify.ClassificationSummary
import io.github.tomerar.keepclear.engine.classify.SpaceGoal
import io.github.tomerar.keepclear.engine.classify.SpaceHistory
import io.github.tomerar.keepclear.engine.classify.SpaceSample
import io.github.tomerar.keepclear.engine.classify.SpaceTrend
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** What is missing to the goal, in one line: on Home's storage summary and on the goal's own screen. */
@Composable
internal fun goalLine(state: HomeUiState): String {
    val goal = state.space?.goal ?: return stringResource(R.string.space_home_none)
    val gap = state.goalGap
    return when {
        gap == null -> stringResource(R.string.space_not_measured)
        gap > 0 -> stringResource(R.string.space_goal_missing, sizeText(gap), sizeText(goal))
        else -> stringResource(R.string.space_goal_reached, sizeText(goal))
    }
}

/**
 * Maintenance S6, S12: the goal, the suggestions, what changed by kind and the free space of the last 30 days. It only
 * shows: every way out of here is an existing screen with its own confirmation.
 */
@Composable
internal fun SpaceScreen(state: HomeUiState, actions: SpaceActions, onOpen: (Screen) -> Unit, onBack: () -> Unit) {
    val space = state.space ?: SpaceUi()
    var askGoal by rememberSaveable { mutableStateOf(false) }
    var askClear by rememberSaveable { mutableStateOf(false) }
    val reached = state.goalGap?.let { it <= 0 } == true
    Scaffold(topBar = { SubScreenTopBar(stringResource(R.string.space_title), onBack) }) { padding ->
        LazyColumn(
            modifier = Modifier.padding(padding).fillMaxSize().testTag("space"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item { Goal(state, space, onAsk = { askGoal = true }, onRemove = { actions.onGoal(null) }) }
            if (state.totalBytes > 0) item { Where(state) }
            item { SuggestionsSection(state, actions, onOpen) }
            // With the goal reached nothing more is pushed (S8d); both stay where files are chosen.
            if (state.summary != null && !reached) item { Compare(state.summary, onOpen) }
            if (state.summary != null && state.kindChange != null) item { WhatChanged(state.kindChange) }
            item { Days(space, onClear = { askClear = true }) }
            item {
                KcButton(
                    stringResource(R.string.history_title),
                    onClick = { onOpen(Screen.History) },
                    style = KcButtonStyle.Text,
                    icon = KcIcons.History,
                    modifier = Modifier.testTag("spaceHistory"),
                )
            }
        }
    }
    if (askGoal) {
        GoalSheet(space.goal, state.totalBytes, onDismiss = { askGoal = false }) {
            askGoal = false
            actions.onGoal(it)
        }
    }
    if (askClear) {
        ConfirmSheet(
            title = stringResource(R.string.space_clear_question),
            dismissText = stringResource(R.string.move_cancel),
            onDismiss = { askClear = false },
            confirmButton = {
                SafeConfirmButton(
                    stringResource(R.string.space_clear),
                    onClick = {
                        askClear = false
                        actions.onClear()
                    },
                    modifier = Modifier.fillMaxWidth().testTag("confirmClearSpace"),
                    permanent = true,
                )
            },
            note = stringResource(R.string.space_clear_note),
            permanent = true,
            modifier = Modifier.testTag("clearSpaceSheet"),
        )
    }
}

@Composable
private fun Goal(state: HomeUiState, space: SpaceUi, onAsk: () -> Unit, onRemove: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(goalLine(state), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.testTag("goalLine"))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            KcButton(
                stringResource(if (space.goal == null) R.string.space_goal_set else R.string.space_goal_change),
                onClick = onAsk,
                style = KcButtonStyle.Tonal,
                // Without the phone's size there is nothing to check a goal against.
                enabled = state.totalBytes >= SpaceGoal.GB,
                modifier = Modifier.testTag("setGoal"),
            )
            if (space.goal != null) {
                KcButton(
                    stringResource(R.string.space_goal_remove),
                    onClick = onRemove,
                    style = KcButtonStyle.Text,
                    modifier = Modifier.testTag("removeGoal"),
                )
            }
        }
    }
}

/** S11a: what takes the phone's space, by the names of the lanes; on Home the strip and the lanes' rows show it. */
@Composable
private fun Where(state: HomeUiState) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(R.string.space_where_title),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.semantics { heading() },
        )
        SpaceBreakdown(state)
    }
}

/** S10c, S8d: no size here. Only a comparison can tell what is the same, and only the user what would go. */
@Composable
private fun Compare(summary: ClassificationSummary, onOpen: (Screen) -> Unit) {
    val compare = remember(summary) { summary.hasPhotosToCompare() }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        CopiesEntryCard { onOpen(Screen.Copies) }
        if (compare) GalleryEntryCard { onOpen(Screen.Gallery) }
    }
}

@Composable
internal fun shortDay(day: Long): String = Bidi.isolate(
    LocalDate.ofEpochDay(day)
        .format(
            DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(LocalConfiguration.current.locales[0]),
        ),
)

/** The days: the line, its numbers in words, the direction if there is one, and every day under "See details". */
@Composable
private fun Days(space: SpaceUi, onClear: () -> Unit) {
    var details by rememberSaveable { mutableStateOf(false) }
    val from = space.today - SpaceHistory.KEEP_DAYS + 1
    val shown = space.samples.filter { it.day in from..space.today }
    KcCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.space_days_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            if (shown.size < 2) {
                Text(
                    stringResource(if (shown.isEmpty()) R.string.space_not_measured else R.string.space_days_first),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.testTag("spaceFirstDay"),
                )
            } else {
                val low = sizeText(shown.minOf { it.free })
                val high = sizeText(shown.maxOf { it.free })
                DayLine(
                    points = shown.map { DayPoint((it.day - from).toInt(), it.free, it.series) },
                    days = SpaceHistory.KEEP_DAYS.toInt(),
                    goal = space.goal,
                    description = stringResource(
                        R.string.space_days_spoken,
                        shortDay(shown.first().day),
                        shortDay(shown.last().day),
                        low,
                        high,
                        sizeText(shown.last().free),
                    ),
                    modifier = Modifier.testTag("spaceLineChart"),
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(stringResource(R.string.space_days_start), style = MaterialTheme.typography.labelSmall)
                    Text(stringResource(R.string.space_days_end), style = MaterialTheme.typography.labelSmall)
                }
                Text(stringResource(R.string.space_days_range, low, high), style = KeepClearTheme.type.number)
                if (space.goal != null) {
                    Text(
                        stringResource(R.string.space_days_goal, sizeText(space.goal)),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Text(
                    trendText(space.trend),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.testTag("spaceTrend"),
                )
            }
            Text(
                stringResource(R.string.space_days_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (shown.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    KcButton(
                        stringResource(R.string.home_see_details),
                        onClick = { details = true },
                        style = KcButtonStyle.Text,
                        modifier = Modifier.testTag("spaceDetails"),
                    )
                    KcButton(
                        stringResource(R.string.space_clear),
                        onClick = onClear,
                        style = KcButtonStyle.Text,
                        modifier = Modifier.testTag("clearSpace"),
                    )
                }
            }
        }
    }
    if (details) DaysSheet(shown) { details = false }
}

@Composable
private fun DaysSheet(shown: List<SpaceSample>, onDismiss: () -> Unit) {
    InfoSheet(
        title = stringResource(R.string.space_days_title),
        dismissText = stringResource(R.string.home_notice_dismiss),
        onDismiss = onDismiss,
        modifier = Modifier.testTag("spaceDaysSheet"),
    ) {
        val days = shown.asReversed()
        days.forEachIndexed { i, sample ->
            // S11c: a gap is said, not left for the reader to work out from the dates.
            val missing = if (i == 0) 0 else (days[i - 1].day - sample.day - 1).toInt()
            if (missing > 0) {
                Text(
                    countSentence(R.plurals.space_days_missing, missing),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(
                Modifier.fillMaxWidth().semantics(mergeDescendants = true) { },
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(shortDay(sample.day), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Text(sizeText(sample.free), style = KeepClearTheme.type.number)
            }
        }
    }
}

/** The direction in words, always as an estimate, or why there is none. */
@Composable
internal fun trendText(trend: SpaceTrend): String = when (trend) {
    is SpaceTrend.TooFewDays -> {
        stringResource(R.string.space_trend_few, countText(trend.have), countText(trend.need))
    }

    SpaceTrend.Steady -> {
        stringResource(R.string.space_trend_steady)
    }

    SpaceTrend.Mixed -> {
        stringResource(R.string.space_trend_mixed)
    }

    is SpaceTrend.GoingDown -> {
        val down = stringResource(R.string.space_trend_down, sizeText(trend.perDay), countText(trend.periodDays))
        val days = trend.daysToGoal
        when {
            days == null -> {
                down
            }

            days.first == days.last -> {
                "$down " + countSentence(R.plurals.space_trend_goal, days.last)
            }

            else -> {
                "$down " +
                    stringResource(R.string.space_trend_goal_range, countText(days.first), countText(days.last))
            }
        }
    }
}

/** The goal as a whole number of GB, checked against the phone's own size. */
@Composable
private fun GoalSheet(goal: Long?, capacity: Long, onDismiss: () -> Unit, onSave: (Long) -> Unit) {
    var text by rememberSaveable { mutableStateOf(goal?.let { (it / SpaceGoal.GB).toString() }.orEmpty()) }
    val parsed = SpaceGoal.parse(text, capacity)
    val wrong = text.isNotBlank() && parsed == null
    InfoSheet(
        title = stringResource(R.string.space_goal_question),
        dismissText = stringResource(R.string.move_cancel),
        onDismiss = onDismiss,
        modifier = Modifier.testTag("goalSheet"),
        primaryButton = {
            KcButton(
                stringResource(R.string.space_goal_save),
                onClick = { parsed?.let(onSave) },
                enabled = parsed != null,
                modifier = Modifier.fillMaxWidth().testTag("saveGoal"),
            )
        },
    ) {
        Text(stringResource(R.string.space_goal_note), style = MaterialTheme.typography.bodyMedium)
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            label = { Text(stringResource(R.string.space_goal_field)) },
            singleLine = true,
            isError = wrong,
            supportingText = {
                if (wrong) {
                    Text(
                        stringResource(R.string.space_goal_invalid, countText((capacity / SpaceGoal.GB).toInt())),
                        modifier = Modifier.testTag("goalInvalid"),
                    )
                }
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth().testTag("goalField"),
        )
    }
}
