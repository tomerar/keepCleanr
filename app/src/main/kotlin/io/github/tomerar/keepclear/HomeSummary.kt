// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import android.text.format.DateFormat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.tomerar.keepclear.core.common.Bidi
import io.github.tomerar.keepclear.core.designsystem.KcIcons
import io.github.tomerar.keepclear.core.designsystem.KcShapes
import io.github.tomerar.keepclear.core.designsystem.KcSpacing
import io.github.tomerar.keepclear.core.designsystem.component.HeroNumber
import io.github.tomerar.keepclear.core.designsystem.component.KcButton
import io.github.tomerar.keepclear.core.designsystem.component.KcButtonStyle
import io.github.tomerar.keepclear.core.designsystem.component.KcCard
import io.github.tomerar.keepclear.core.designsystem.component.StorageLegend
import io.github.tomerar.keepclear.core.designsystem.component.StorageStrip
import io.github.tomerar.keepclear.core.designsystem.component.StorageUsage
import io.github.tomerar.keepclear.core.designsystem.component.StripSegment
import io.github.tomerar.keepclear.core.designsystem.component.rememberByteFormatter
import io.github.tomerar.keepclear.core.i18n.R
import io.github.tomerar.keepclear.core.model.Category
import io.github.tomerar.keepclear.core.storage.media.MediaAccess
import io.github.tomerar.keepclear.engine.classify.ClassificationSummary
import java.time.Instant
import java.time.ZoneId
import java.util.Date

/** About the height of the summary, so what is below it stays where it is once the phone was measured. */
private val SUMMARY_HEIGHT = 208.dp

private const val STACK_FONT_SCALE = 1.3f

/**
 * S11a: how much is free out of how much, the strip, and what is missing to the user's goal. The last line opens the
 * goal and the last 30 days. It needs no permission.
 */
@Composable
internal fun StorageSummary(state: HomeUiState, onOpenSpace: () -> Unit) {
    if (state.totalBytes <= 0) {
        if (state.starting) {
            Surface(
                Modifier.fillMaxWidth().height(SUMMARY_HEIGHT),
                shape = KcShapes.hero,
                color = MaterialTheme.colorScheme.surface,
            ) { }
        } else {
            KcCard(Modifier.testTag("notMeasured")) {
                Text(stringResource(R.string.space_not_measured), style = MaterialTheme.typography.bodyLarge)
            }
        }
        return
    }
    HeroNumber(
        bytes = state.freeBytes,
        label = stringResource(R.string.home_free_of, sizeText(state.totalBytes)),
        strip = {
            StorageStrip(
                usage = usageOf(state),
                description = stripDescription(state),
                modifier = Modifier.testTag("storage"),
            )
            if (state.space != null) GoalRow(state, onOpenSpace)
        },
        modifier = Modifier.testTag("hero"),
    )
}

@Composable
private fun GoalRow(state: HomeUiState, onOpen: () -> Unit) {
    val none = state.space?.goal == null
    Row(
        modifier = Modifier.padding(top = KcSpacing.s).fillMaxWidth().clip(KcShapes.chip)
            .clickable(role = Role.Button, onClick = onOpen).heightIn(min = 48.dp).testTag("openSpace"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KcSpacing.s),
    ) {
        Text(
            if (none) stringResource(R.string.home_goal_none) else goalLine(state),
            style = MaterialTheme.typography.bodyLarge,
            color = if (none) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f).testTag("spaceLine"),
        )
        Icon(KcIcons.Chevron, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

internal fun usageOf(state: HomeUiState): StorageUsage {
    fun lane(category: Category) = state.summary?.phoneTotal(category)?.bytes ?: 0
    return StorageUsage(
        total = state.totalBytes,
        free = state.freeBytes,
        safe = lane(Category.SAFE),
        review = lane(Category.REVIEW),
        move = lane(Category.MOVE),
    )
}

/**
 * The strip's segments in words, on the goal's screen (design QA item 2): the names in the strip's order, each with a
 * colour dot and its size. On Home the lanes' own rows say the same.
 */
@Composable
internal fun SpaceBreakdown(state: HomeUiState) {
    if (state.totalBytes <= 0) return
    val format = rememberByteFormatter()
    Column(verticalArrangement = Arrangement.spacedBy(KcSpacing.s)) {
        StorageStrip(usage = usageOf(state), description = stripDescription(state))
        StorageLegend(
            usage = usageOf(state),
            labels = stripLabels(state.summary),
            sizeText = { Bidi.isolate(format(it)) },
            modifier = Modifier.testTag("areas"),
        )
    }
}

/**
 * Design QA item 2, owner brief H2 item 4: the legend's names are nouns, „קבצים מיותרים · לבחירה · לגיבוי · אחר ·
 * פנוי”; the lanes only after a scan.
 */
@Composable
private fun stripLabels(summary: ClassificationSummary?): Map<StripSegment, String> = buildMap {
    // Owner brief H2 item 6: an empty lane isn't listed (never "0B").
    val lanes = listOf(
        Triple(StripSegment.SAFE, Category.SAFE, stringResource(R.string.strip_legend_safe)),
        Triple(StripSegment.REVIEW, Category.REVIEW, stringResource(R.string.strip_legend_review)),
        Triple(StripSegment.MOVE, Category.MOVE, stringResource(R.string.strip_legend_move)),
    )
    for ((segment, category, label) in lanes) {
        if (summary != null && summary.phoneTotal(category).bytes > 0) put(segment, label)
    }
    put(StripSegment.OTHER, stringResource(R.string.strip_legend_other))
    put(StripSegment.FREE, stringResource(R.string.strip_legend_free))
}

/** The strip's spoken description: used and free, then what each lane holds (D5: phone storage only). */
@Composable
private fun stripDescription(state: HomeUiState): String {
    val parts = mutableListOf(
        stringResource(
            R.string.home_storage_line,
            sizeText(state.totalBytes - state.freeBytes),
            sizeText(state.freeBytes),
        ),
    )
    for (category in listOf(Category.SAFE, Category.REVIEW, Category.MOVE)) {
        val bytes = state.summary?.phoneTotal(category)?.bytes ?: 0
        if (bytes > 0) parts += stringResource(R.string.area_value, categoryTitle(category), sizeText(bytes))
    }
    return parts.joinToString(" · ")
}

/** "today, 14:05", "yesterday, 21:10" or a day such as "Jan 8, 2027", in the phone's own zone and clock format. */
@Composable
internal fun momentText(millis: Long): String {
    val zone = ZoneId.systemDefault()
    val day = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
    val today = Instant.ofEpochMilli(LocalClock.current()).atZone(zone).toLocalDate()
    val word = when (day) {
        today -> R.string.when_today
        today.minusDays(1) -> R.string.when_yesterday
        else -> return dayText(millis)
    }
    val time = DateFormat.getTimeFormat(LocalContext.current).format(Date(millis))
    return stringResource(word, Bidi.isolate(time))
}

/**
 * S11a: what was looked at, when, and what KeepClear may see; next to the numbers it is about. A scan shows its
 * progress in the same place, with a way to stop it. Scanning again is offered here unless the next step says it.
 */
@Composable
internal fun ScanStatus(state: HomeUiState, step: NextStep, actions: HomeActions, onExplain: (Explainer) -> Unit) {
    val last = state.lastCheckedAt
    if (!state.canScan && last == null) return
    val scan = state.scan
    val running = scan is ScanState.Running
    val button: (@Composable () -> Unit)? = when {
        running -> {
            { ScanButton(R.string.scan_cancel, "cancelScan", actions.onCancelScan) }
        }

        state.canScan && step !is NextStep.ScanStopped && step != NextStep.FirstScan -> {
            { ScanButton(R.string.scan_again, "scanAgain", actions.onScanAgain) }
        }

        else -> {
            null
        }
    }
    // With large text the button goes below the words instead of squeezing them.
    val stacked = LocalDensity.current.fontScale > STACK_FONT_SCALE
    Column(Modifier.fillMaxWidth().testTag("scanLine")) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ScanFacts(state, Modifier.weight(1f))
            if (!stacked) button?.invoke()
        }
        if (state.canScan) Scope(state)
        if (stacked) button?.invoke()
        // Always there, so nothing below moves when a scan starts or ends.
        Box(Modifier.fillMaxWidth().padding(top = KcSpacing.xs).height(4.dp)) {
            if (running) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        if (state.mediaAccess == MediaAccess.PARTIAL && state.allFiles != true) {
            KcButton(
                stringResource(R.string.partial_change),
                { onExplain(Explainer.MEDIA) },
                Modifier.testTag("changeAccess"),
                style = KcButtonStyle.Text,
            )
        }
    }
}

@Composable
private fun ScanButton(text: Int, tag: String, onClick: () -> Unit) =
    KcButton(stringResource(text), onClick, Modifier.testTag(tag), style = KcButtonStyle.Text)

/** Two lines in every state, so nothing moves: what happens now, and what is known from before. */
@Composable
private fun ScanFacts(state: HomeUiState, modifier: Modifier) {
    val scan = state.scan
    val last = state.lastCheckedAt
    val lastFull = last?.let { stringResource(R.string.downloads_checked, momentText(it)) }
    val (now, before) = when {
        scan is ScanState.Running -> {
            stringResource(R.string.scan_status_running, filesText(scan.files)) to lastFull
        }

        scan is ScanState.Done && scan.complete -> {
            val at = scan.at ?: last
            val files = filesText(scan.files)
            if (at == null) {
                stringResource(R.string.scan_checked, files) to null
            } else {
                stringResource(R.string.scan_checked, momentText(at)) to files
            }
        }

        scan is ScanState.Done -> {
            stringResource(R.string.scan_incomplete) to lastFull
        }

        else -> {
            null to lastFull
        }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (now != null) {
            Text(
                now,
                style = MaterialTheme.typography.bodyMedium,
                // The end of a scan is read out; the running count isn't.
                modifier = if (scan is ScanState.Done) {
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                } else {
                    Modifier
                },
            )
        }
        if (before != null) {
            Text(
                before,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag(if (before == lastFull) "lastChecked" else "filesChecked"),
            )
        }
    }
}

@Composable
private fun filesText(files: Int): String =
    Bidi.isolate(pluralStringResource(R.plurals.file_count, files, countText(files)))

/** ONB-4: what the numbers are about. Never "everything" when something can't be seen. */
@Composable
private fun Scope(state: HomeUiState) {
    val folder = state.grantedFolders.isNotEmpty()
    Text(
        stringResource(
            when {
                state.allFiles == true -> R.string.scope_all
                state.mediaAccess == MediaAccess.PARTIAL -> R.string.partial_banner
                state.mediaAccess == MediaAccess.NONE -> R.string.scope_folder
                folder -> R.string.scope_media_folder
                else -> R.string.media_only_note
            },
        ),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.testTag("scope"),
    )
}
