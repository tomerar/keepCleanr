// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.tomerar.keepclear.core.common.Bidi
import io.github.tomerar.keepclear.core.designsystem.KcIcons
import io.github.tomerar.keepclear.core.designsystem.KcSpacing
import io.github.tomerar.keepclear.core.designsystem.component.KcButton
import io.github.tomerar.keepclear.core.designsystem.component.KcButtonStyle
import io.github.tomerar.keepclear.core.designsystem.component.KcCard
import io.github.tomerar.keepclear.core.designsystem.component.ThumbStrip
import io.github.tomerar.keepclear.core.i18n.R
import io.github.tomerar.keepclear.core.model.Category

/** About the height of a suggestion, so the rows below stay where they are when the first scan ends. */
private val STEP_HEIGHT = 168.dp

private class StepButton(
    val text: String,
    val tag: String,
    val onClick: () -> Unit,
    val icon: ImageVector? = null,
    val enabled: Boolean = true,
)

/**
 * S11a: the one next step, with the screen's only filled button. It says what was found and leads to where it is
 * decided; nothing is selected and nothing is called freed. [onClean] opens the usual confirmation.
 */
@Composable
internal fun NextStepCard(
    step: NextStep,
    state: HomeUiState,
    actions: HomeActions,
    onClean: () -> Unit,
    onExplain: (Explainer) -> Unit,
) {
    when (step) {
        NextStep.Starting -> {
            StepCard("starting", "", "", quiet = true)
        }

        NextStep.BackupStopped -> {
            StepCard(
                "backupStopped",
                stringResource(R.string.step_backup_title),
                stringResource(R.string.step_backup_body),
                StepButton(stringResource(R.string.step_backup_button), "openStoppedBackup", actions.onOpenBackup),
            )
        }

        NextStep.Access -> {
            StepCard(
                "access",
                stringResource(R.string.access_card_title),
                stringResource(R.string.access_card_body),
                StepButton(stringResource(R.string.access_allow), "allowAccess", { onExplain(Explainer.MEDIA) }),
                // Review of PR #56 (play, ADR 0005): the same one card also lets someone who doesn't want to give the
                // gallery choose WhatsApp's folder alone; no scan starts without one of the two.
                secondary = if (state.allFiles == null) {
                    StepButton(
                        stringResource(R.string.access_folder_only),
                        "accessFolderOnly",
                        { onExplain(Explainer.WHATSAPP) },
                    )
                } else {
                    null
                },
            )
        }

        NextStep.FirstScan -> {
            StepCard(
                "firstScan",
                stringResource(R.string.step_scan_title),
                stringResource(R.string.step_scan_body),
                StepButton(stringResource(R.string.step_scan_button), "scanNow", actions.onScanAgain),
            )
        }

        NextStep.Scanning -> {
            StepCard(
                "scanning",
                stringResource(R.string.step_scanning_title),
                stringResource(R.string.step_scanning_body),
                quiet = true,
            )
        }

        is NextStep.ScanStopped -> {
            StepCard(
                "scanStopped",
                stringResource(R.string.step_stopped_title),
                stringResource(if (step.earlier) R.string.step_stopped_body else R.string.step_scan_body),
                StepButton(stringResource(R.string.scan_again), "scanNow", actions.onScanAgain),
            )
        }

        is NextStep.Downloads -> {
            val id = if (step.allNew) R.plurals.step_downloads_new else R.plurals.step_downloads_review
            StepCard(
                "downloads",
                countSentence(id, step.total.files),
                stringResource(R.string.step_downloads_body, sizeText(step.total.bytes)),
                StepButton(
                    stringResource(R.string.step_downloads_button),
                    "reviewDownloads",
                    actions.onOpenDownloads,
                ),
            )
        }

        is NextStep.Clean -> {
            val count = pluralStringResource(R.plurals.file_count, step.total.files, countText(step.total.files))
            StepCard(
                "clean",
                stringResource(R.string.home_hero_safe, sizeText(step.total.bytes)),
                stringResource(R.string.step_safe_body, Bidi.isolate(count)),
                StepButton(
                    stringResource(R.string.home_clean_button, sizeText(step.total.bytes)),
                    "open_SAFE",
                    onClean,
                    KcIcons.Safe,
                    enabled = !state.busy,
                ),
                secondary = StepButton(
                    stringResource(R.string.home_see_details),
                    "seeDetails",
                    { actions.onOpenCategory(Category.SAFE) },
                ),
            )
        }

        is NextStep.BackUp -> {
            StepCard(
                "backUp",
                nothingToClean(state),
                stringResource(R.string.home_big_win_backup, sizeText(step.bytes)),
                StepButton(
                    stringResource(R.string.home_big_win_backup_button),
                    "bigWinButton",
                    actions.onOpenBackup,
                    KcIcons.Move,
                ),
                bodyTag = "bigWin",
                lane = Category.MOVE,
                state = state,
            )
        }

        is NextStep.Choose -> {
            StepCard(
                "choose",
                nothingToClean(state),
                stringResource(R.string.home_big_win_review, sizeText(step.bytes)),
                StepButton(
                    stringResource(R.string.home_card_review_title),
                    "bigWinButton",
                    { actions.onOpenCategory(Category.REVIEW) },
                    KcIcons.Review,
                ),
                bodyTag = "bigWin",
                lane = Category.REVIEW,
                state = state,
            )
        }

        is NextStep.Quiet -> {
            StepCard(
                "quiet",
                if (step.goalReached) stringResource(R.string.step_goal_title) else nothingToClean(state),
                stringResource(if (step.goalReached) R.string.step_goal_body else R.string.step_quiet_body),
                quiet = true,
            )
        }
    }
}

/** "All clean" only after a scan that saw everything it may see. */
@Composable
private fun nothingToClean(state: HomeUiState): String = stringResource(
    if ((state.scan as? ScanState.Done)?.complete == false) R.string.step_checked_clean else R.string.home_all_clean,
)

/** [quiet]: nothing to do here, so plain paper without the ink tint. [lane]: a few of its pictures (F3). */
@Composable
private fun StepCard(
    tag: String,
    title: String,
    body: String,
    button: StepButton? = null,
    secondary: StepButton? = null,
    quiet: Boolean = false,
    bodyTag: String = "stepBody",
    lane: Category? = null,
    state: HomeUiState? = null,
) {
    val colors = MaterialTheme.colorScheme
    val text = if (quiet) colors.onSurface else colors.onPrimaryContainer
    KcCard(
        Modifier.testTag("step_$tag"),
        containerColor = if (quiet) colors.surfaceContainer else colors.primaryContainer,
    ) {
        Column(
            Modifier.heightIn(min = if (tag == "starting" || tag == "scanning") STEP_HEIGHT - 40.dp else 0.dp),
            verticalArrangement = Arrangement.spacedBy(KcSpacing.s),
        ) {
            if (title.isEmpty()) return@Column
            Text(
                title,
                style = MaterialTheme.typography.titleLarge,
                color = text,
                modifier = Modifier.semantics { heading() }.testTag("stepTitle"),
            )
            Text(
                body,
                style = MaterialTheme.typography.bodyMedium,
                color = text,
                modifier = Modifier.testTag(bodyTag),
            )
            val summary = state?.summary
            if (lane != null && summary != null) {
                val sample = remember(summary, lane) { laneThumbItems(summary, lane) }
                val thumbs = rememberThumbPainters(sample)
                if (thumbs.isNotEmpty()) ThumbStrip(thumbs, total = summary.phoneTotal(lane).files)
            }
            button?.let { Button(it, KcButtonStyle.Primary) }
            secondary?.let { Button(it, KcButtonStyle.Text) }
        }
    }
}

@Composable
private fun Button(button: StepButton, style: KcButtonStyle) = KcButton(
    button.text,
    onClick = button.onClick,
    modifier = Modifier.fillMaxWidth().testTag(button.tag),
    style = style,
    enabled = button.enabled,
    icon = button.icon,
)
