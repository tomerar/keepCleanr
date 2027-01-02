// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import android.content.SharedPreferences
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import io.github.tomerar.keepclear.core.common.Bidi
import io.github.tomerar.keepclear.core.designsystem.KcIcons
import io.github.tomerar.keepclear.core.designsystem.component.KcButton
import io.github.tomerar.keepclear.core.designsystem.component.KcButtonStyle
import io.github.tomerar.keepclear.core.designsystem.component.KcCard
import io.github.tomerar.keepclear.core.i18n.R
import io.github.tomerar.keepclear.engine.classify.Total
import io.github.tomerar.keepclear.engine.move.CheckResult
import io.github.tomerar.keepclear.engine.move.MoveJob
import io.github.tomerar.keepclear.engine.restore.DrillReport
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Maintenance S8a: the steps of a backup one can rely on, in the order they make sense. */
enum class GuideStep { PLACE, COPY, CHECK, TRIAL }

enum class StepState {
    DONE,

    /** The one thing to do now. */
    NEXT,
    LATER,

    /** It went wrong; what to do is said next to it. */
    PROBLEM,

    /** This place can't do it. Never shown as done. */
    CANT,
}

/** The last trial that came to an end, and for which backup it speaks. */
data class TrialRecord(val at: Long, val targetId: String, val rootRel: String, val tried: Int, val damaged: Int) {
    val passed: Boolean get() = tried > 0 && damaged == 0

    fun isOf(job: MoveJob): Boolean = targetId == job.targetId && rootRel == job.rootRel
}

/** A trial that is running or just ended, as the screen shows it. */
sealed interface TrialUi {
    val jobId: String

    data class Running(override val jobId: String) : TrialUi

    /** The place didn't answer, or another one answered in its stead: nothing was tried. */
    data class NotThere(override val jobId: String) : TrialUi

    data class Done(override val jobId: String, val report: DrillReport) : TrialUi
}

/**
 * What the guide says about the latest backup. Only facts KeepClear established itself count: an app that is installed,
 * an account, a name or a finished transfer never make a step "done".
 */
data class BackupGuide(val steps: Map<GuideStep, StepState>, val job: JobView? = null, val trial: TrialRecord? = null) {
    val next: GuideStep? get() = steps.entries.firstOrNull { it.value == StepState.NEXT }?.key

    companion object {
        fun of(job: JobView?, placeSetUp: Boolean, last: TrialRecord?): BackupGuide {
            if (job == null) {
                return BackupGuide(
                    mapOf(
                        GuideStep.PLACE to if (placeSetUp) StepState.DONE else StepState.NEXT,
                        GuideStep.COPY to if (placeSetUp) StepState.NEXT else StepState.LATER,
                        GuideStep.CHECK to StepState.LATER,
                        GuideStep.TRIAL to StepState.LATER,
                    ),
                )
            }
            val r = job.receipt
            val whole = r.complete && r.failed.isEmpty() && r.changed == 0
            val copied = r.complete && r.verified + r.unverified > 0
            val copy = when {
                copied && whole -> StepState.DONE
                copied -> StepState.PROBLEM
                else -> StepState.NEXT
            }
            val checked = job.canReadBack && !job.copyOnly && copied && r.confirmed > 0 && r.confirmed == r.verified
            val check = when {
                !job.canReadBack || job.copyOnly -> StepState.CANT
                checked -> StepState.DONE
                copied -> StepState.NEXT
                else -> StepState.LATER
            }
            // A trial older than the backup says nothing about what was added since.
            val trial = last?.takeIf { it.isOf(job.job) && it.at >= job.job.createdAt }
            // A place that isn't read back may answer from the phone itself, so a trial there would prove nothing. A
            // drive can do that too, until the second check has made it forget (MOVE-15).
            val canTry = job.canReadBack && copied && (checked || job.copyOnly)
            return BackupGuide(
                mapOf(
                    GuideStep.PLACE to StepState.DONE,
                    GuideStep.COPY to copy,
                    GuideStep.CHECK to check,
                    GuideStep.TRIAL to when {
                        !job.canReadBack -> StepState.CANT
                        trial != null && !trial.passed -> StepState.PROBLEM
                        trial != null -> StepState.DONE
                        canTry -> StepState.NEXT
                        else -> StepState.LATER
                    },
                ),
                job,
                trial,
            )
        }
    }
}

/** The last trial, on this phone only: a date, two counts and which backup. No file name. */
class TrialStore(private val prefs: SharedPreferences) {
    fun load(): TrialRecord? {
        val at = prefs.getLong(AT, 0).takeIf { it > 0 } ?: return null
        return TrialRecord(
            at,
            prefs.getString(TARGET, null) ?: return null,
            prefs.getString(ROOT, null) ?: return null,
            prefs.getInt(TRIED, 0),
            prefs.getInt(DAMAGED, 0),
        )
    }

    /** Only a trial that read every file it chose says something about the backup. */
    fun save(job: MoveJob, report: DrillReport, now: Long) {
        if (report.tried == 0 || report.fine + report.damaged != report.tried) return
        prefs.edit(commit = true) {
            putLong(AT, now)
            putString(TARGET, job.targetId)
            putString(ROOT, job.rootRel)
            putInt(TRIED, report.tried)
            putInt(DAMAGED, report.damaged)
        }
    }

    /**
     * A second check of every copy found them all right, so an earlier practice with damage says nothing about now.
     * Another practice doesn't clear it: that one reads other files.
     */
    fun checkedAgain(job: MoveJob, result: CheckResult) {
        val whole = result.ok > 0 && result.damaged + result.missing + result.unproven == 0 && !result.interrupted
        if (whole && load()?.let { it.isOf(job) && !it.passed } == true) prefs.edit(commit = true) { clear() }
    }

    private companion object {
        const val AT = "at"
        const val TARGET = "target"
        const val ROOT = "root"
        const val TRIED = "tried"
        const val DAMAGED = "damaged"
    }
}

class GuideActions(
    val onSetUp: () -> Unit = {},
    val onCheck: (String) -> Unit = {},
    val onTry: (String) -> Unit = {},
    val onStopTrial: () -> Unit = {},
)

/** The guide on the Backup tab: four facts about the latest backup, and one button for the next one. */
@Composable
internal fun BackupGuideCard(guide: BackupGuide, running: TrialUi?, busy: Boolean, actions: GuideActions) {
    KcCard(Modifier.testTag("backupGuide")) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                stringResource(R.string.guide_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            for ((step, state) in guide.steps) StepRow(guide, step, state)
            TrialLine(running?.takeIf { it.jobId == guide.job?.job?.id })
            Next(guide, running, busy, actions)
        }
    }
}

@Composable
private fun StepRow(guide: BackupGuide, step: GuideStep, state: StepState) {
    Row(
        Modifier.fillMaxWidth().testTag("guide_$step").semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            when (state) {
                StepState.DONE -> KcIcons.Verified
                StepState.PROBLEM, StepState.CANT -> KcIcons.Info
                StepState.NEXT -> KcIcons.Chevron
                StepState.LATER -> KcIcons.Schedule
            },
            contentDescription = stringResource(
                when (state) {
                    StepState.DONE -> R.string.guide_done
                    StepState.PROBLEM -> R.string.guide_problem
                    StepState.CANT -> R.string.guide_cant
                    StepState.NEXT -> R.string.guide_next
                    StepState.LATER -> R.string.guide_later
                },
            ),
            tint = if (state == StepState.DONE || state == StepState.NEXT) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.size(24.dp),
        )
        Column {
            Text(
                stringResource(
                    when (step) {
                        GuideStep.PLACE -> R.string.guide_place
                        GuideStep.COPY -> R.string.guide_copy
                        GuideStep.CHECK -> R.string.guide_check
                        GuideStep.TRIAL -> R.string.guide_trial
                    },
                ),
                style = MaterialTheme.typography.titleSmall,
            )
            stepText(guide, step, state)?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
private fun stepText(guide: BackupGuide, step: GuideStep, state: StepState): String? {
    val job = guide.job
    return when (step) {
        GuideStep.PLACE -> {
            if (job != null) Bidi.name(job.job.targetLabel) else stringResource(R.string.guide_place_how)
        }

        GuideStep.COPY -> {
            when {
                job == null -> {
                    stringResource(R.string.guide_copy_how)
                }

                state == StepState.PROBLEM -> {
                    stringResource(R.string.guide_copy_partial)
                }

                state == StepState.NEXT -> {
                    stringResource(R.string.guide_copy_stopped)
                }

                job.receipt.unverified > 0 -> {
                    countSentence(R.plurals.file_count, job.receipt.verified + job.receipt.unverified)
                }

                else -> {
                    totalText(Total(job.receipt.verified, job.receipt.verifiedBytes))
                }
            }
        }

        GuideStep.CHECK -> {
            when {
                state == StepState.CANT && job?.copyOnly == true -> stringResource(R.string.guide_check_guest)
                state == StepState.CANT -> stringResource(R.string.guide_check_cant)
                state == StepState.DONE -> null
                else -> stringResource(R.string.guide_check_how)
            }
        }

        GuideStep.TRIAL -> {
            val trial = guide.trial
            when {
                state == StepState.CANT -> stringResource(R.string.guide_trial_cant)
                trial == null -> stringResource(R.string.guide_trial_how)
                trial.passed -> stringResource(R.string.guide_trial_passed, countText(trial.tried), dayText(trial.at))
                else -> stringResource(R.string.guide_trial_failed, countText(trial.damaged), countText(trial.tried))
            }
        }
    }
}

/** A trial that couldn't say anything: why, and that nothing was changed. */
@Composable
private fun TrialLine(running: TrialUi?) {
    val text = when (running) {
        null -> null

        is TrialUi.Running -> R.string.guide_trial_running

        is TrialUi.NotThere -> R.string.guide_trial_not_there

        is TrialUi.Done -> with(running.report) {
            when {
                interrupted -> R.string.guide_trial_interrupted
                noBackup -> R.string.guide_trial_no_backup
                notEnoughRoom -> R.string.guide_trial_no_room
                failed > 0 -> R.string.guide_trial_phone
                else -> null
            }
        }
    } ?: return
    Text(
        stringResource(text),
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.testTag("trialLine").semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
private fun Next(guide: BackupGuide, running: TrialUi?, busy: Boolean, actions: GuideActions) {
    val id = guide.job?.job?.id
    val failed = guide.steps[GuideStep.TRIAL] == StepState.PROBLEM
    when {
        running is TrialUi.Running -> {
            GuideButton(R.string.guide_stop, "stopTrial", true, actions.onStopTrial)
        }

        guide.next == GuideStep.PLACE -> {
            GuideButton(R.string.guide_set_up, "guideSetUp", !busy, actions.onSetUp)
        }

        id == null -> {}

        // After a file that didn't come back, the whole backup is looked at, not a few files again.
        (guide.next == GuideStep.CHECK || failed) && guide.steps[GuideStep.CHECK] != StepState.CANT -> {
            GuideButton(R.string.guide_check_now, "guideCheck", !busy) { actions.onCheck(id) }
        }

        guide.next == GuideStep.TRIAL || guide.trial != null -> {
            GuideButton(
                if (guide.trial == null) R.string.guide_try else R.string.guide_try_again,
                "guideTry",
                !busy,
            ) { actions.onTry(id) }
        }
    }
}

@Composable
private fun GuideButton(text: Int, tag: String, enabled: Boolean, onClick: () -> Unit) = KcButton(
    stringResource(text),
    onClick = onClick,
    enabled = enabled,
    style = KcButtonStyle.Tonal,
    modifier = Modifier.fillMaxWidth().testTag(tag),
)
