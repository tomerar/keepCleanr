// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.tomerar.keepclear.core.common.Bidi
import io.github.tomerar.keepclear.core.designsystem.KcSpacing
import io.github.tomerar.keepclear.core.designsystem.KeepClearTheme
import io.github.tomerar.keepclear.core.designsystem.component.KcButton
import io.github.tomerar.keepclear.core.designsystem.component.KcButtonStyle
import io.github.tomerar.keepclear.core.designsystem.component.KcCard
import io.github.tomerar.keepclear.core.designsystem.component.RowBadge
import io.github.tomerar.keepclear.core.i18n.R
import java.text.NumberFormat

/**
 * REV-16 (S13a): files the user picked in Android's own picker: how large they are, and which have the same content.
 * There is nothing to select and nothing to delete here; the note at the end says where that is done and why.
 */
@Composable
internal fun ChosenFilesScreen(ui: ChosenUi, actions: ChosenActions, onBack: () -> Unit) {
    // Leaving the screen forgets the files. Turning the phone isn't leaving, and neither is Android's picker.
    val activity = LocalActivity.current
    val leave by rememberUpdatedState(actions.onLeave)
    DisposableEffect(activity) {
        onDispose { if (activity?.isChangingConfigurations != true) leave() }
    }
    Scaffold(topBar = { SubScreenTopBar(stringResource(R.string.chosen_title), onBack) }) { padding ->
        LazyColumn(
            modifier = Modifier.padding(padding).fillMaxSize().testTag("chosen"),
            contentPadding = PaddingValues(KcSpacing.m),
            verticalArrangement = Arrangement.spacedBy(KcSpacing.m),
        ) {
            item(key = "status") { Status(ui, actions) }
            items(ui.same, key = { "same:" + it.files.first().uri }) { SameCard(it) }
            if (ui.files.isNotEmpty()) {
                item(key = "list") {
                    Text(
                        stringResource(R.string.chosen_list),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.semantics { heading() },
                    )
                }
                items(ui.files, key = { it.uri }) { FileLine(it, withSize = true) }
                item(key = "delete") { HowToDelete(actions) }
            }
        }
    }
}

@Composable
private fun Status(ui: ChosenUi, actions: ChosenActions) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant

    @Composable
    fun small(text: String, tag: String) = Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = quiet,
        modifier = Modifier.testTag(tag),
    )

    Column(verticalArrangement = Arrangement.spacedBy(KcSpacing.s)) {
        if (ui.files.isEmpty()) {
            Text(stringResource(R.string.chosen_intro), style = MaterialTheme.typography.bodyLarge)
        } else {
            Text(
                totalText(ui.total),
                style = KeepClearTheme.type.number,
                modifier = Modifier.testTag("chosenTotal").semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        small(stringResource(R.string.chosen_forgets), "chosenForgets")
        if (ui.phase == ChosenPhase.LOOKING) {
            Text(
                stringResource(R.string.chosen_looking),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.testTag("chosenLooking").semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        if (ui.gone > 0) {
            Text(
                countSentence(R.plurals.chosen_gone, ui.gone),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.testTag("chosenGone").semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        if (ui.unknownSizes > 0) small(countSentence(R.plurals.chosen_no_size, ui.unknownSizes), "chosenNoSize")
        if (ui.elsewhere > 0) small(countSentence(R.plurals.chosen_elsewhere, ui.elsewhere), "chosenElsewhere")
        Comparing(ui, actions)
        KcButton(
            stringResource(if (ui.files.isEmpty()) R.string.chosen_pick else R.string.chosen_pick_more),
            onClick = actions.onPick,
            style = if (ui.files.isEmpty()) KcButtonStyle.Primary else KcButtonStyle.Tonal,
            enabled = ui.phase != ChosenPhase.LOOKING,
            modifier = Modifier.fillMaxWidth().testTag("chosenPick"),
        )
    }
}

/** Nothing is read before the tap, and only files on the phone that have the size of another one. */
@Composable
private fun Comparing(ui: ChosenUi, actions: ChosenActions) {
    val number = NumberFormat.getIntegerInstance(LocalConfiguration.current.locales[0])

    fun n(value: Int) = Bidi.isolate(number.format(value))

    @Composable
    fun line(text: String) = Text(
        text,
        style = MaterialTheme.typography.bodyLarge,
        modifier = Modifier.testTag("chosenResult").semantics { liveRegion = LiveRegionMode.Polite },
    )

    @Composable
    fun start(text: Int, style: KcButtonStyle) = KcButton(
        stringResource(text),
        onClick = actions.onCompare,
        style = style,
        modifier = Modifier.fillMaxWidth().testTag("chosenCompare"),
    )
    when (ui.phase) {
        ChosenPhase.NONE, ChosenPhase.LOOKING -> {
            // Nothing to compare yet.
        }

        ChosenPhase.READY -> {
            if (ui.comparable == 0) {
                if (ui.files.size > 1) line(stringResource(R.string.copies_nothing_to_compare))
            } else {
                start(R.string.copies_start, KcButtonStyle.Primary)
            }
        }

        ChosenPhase.COMPARING -> {
            Text(stringResource(R.string.copies_running), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(R.string.copies_progress, n(ui.compared), n(ui.toCompare)),
                style = KeepClearTheme.type.number,
                modifier = Modifier.testTag("chosenProgress"),
            )
            ProgressAnnouncer(ui.compared.toLong(), ui.toCompare.toLong())
            LinearProgressIndicator(
                progress = { if (ui.toCompare == 0) 0f else ui.compared.toFloat() / ui.toCompare },
                modifier = Modifier.fillMaxWidth(),
            )
            KcButton(
                stringResource(R.string.gallery_stop),
                onClick = actions.onStop,
                style = KcButtonStyle.Tonal,
                modifier = Modifier.fillMaxWidth().testTag("chosenStop"),
            )
        }

        ChosenPhase.STOPPED -> {
            line(stringResource(R.string.copies_stopped, n(ui.compared), n(ui.toCompare)))
            start(R.string.copies_start_again, KcButtonStyle.Primary)
        }

        ChosenPhase.DONE -> {
            if (ui.same.isEmpty()) line(stringResource(R.string.copies_done_none, n(ui.compared - ui.skipped)))
            if (ui.skipped > 0) {
                Text(
                    countSentence(R.plurals.copies_skipped, ui.skipped),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("chosenSkipped"),
                )
            }
        }
    }
}

@Composable
private fun SameCard(same: SameFiles) {
    KcCard(modifier = Modifier.testTag("chosenSame")) {
        Column(verticalArrangement = Arrangement.spacedBy(KcSpacing.xs)) {
            Text(
                countSentence(R.plurals.chosen_same, same.files.size),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                stringResource(R.string.copies_each, sizeText(same.files.first().size ?: 0)),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            for (file in same.files) FileLine(file, withSize = false)
            if (same.maybeOne) {
                Text(
                    stringResource(R.string.chosen_maybe_one),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.testTag("chosenMaybeOne"),
                )
            }
        }
    }
}

/** One file: the sign of its kind, its name, its size, and where and when as far as Android says. */
@Composable
private fun FileLine(file: ChosenFile, withSize: Boolean) {
    val spoken = Bidi.strip(file.name)
    val facts = listOfNotNull(
        file.size?.takeIf { withSize }?.let { sizeText(it) },
        file.place?.let { placeText(it) },
        file.modifiedAt?.let { listDay(it) },
    )
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).semantics(mergeDescendants = true) { }
            .testTag("chosenFile"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KcSpacing.m),
    ) {
        RowBadge(typeIcon(file.type))
        Column(Modifier.weight(1f)) {
            Text(
                ShortName.display(file.name),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.semantics { contentDescription = spoken },
            )
            if (facts.isNotEmpty()) {
                Text(
                    facts.joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun HowToDelete(actions: ChosenActions) {
    Column(verticalArrangement = Arrangement.spacedBy(KcSpacing.s)) {
        Text(
            stringResource(R.string.chosen_delete_note),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.testTag("chosenDeleteNote"),
        )
        KcButton(
            stringResource(R.string.downloads_open_system),
            onClick = actions.onOpenSystemDownloads,
            style = KcButtonStyle.Text,
            modifier = Modifier.testTag("chosenOpenSystem"),
        )
    }
}
