// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.tomerar.keepclear.core.common.Bidi
import io.github.tomerar.keepclear.core.common.ByteSize
import io.github.tomerar.keepclear.core.designsystem.KcIcons
import io.github.tomerar.keepclear.core.designsystem.KcLane
import io.github.tomerar.keepclear.core.designsystem.component.HeroNumber
import io.github.tomerar.keepclear.core.designsystem.component.InfoSheet
import io.github.tomerar.keepclear.core.designsystem.component.KcButton
import io.github.tomerar.keepclear.core.designsystem.component.KcButtonStyle
import io.github.tomerar.keepclear.core.designsystem.component.KcCard
import io.github.tomerar.keepclear.core.designsystem.component.KcListCard
import io.github.tomerar.keepclear.core.designsystem.component.LaneCard
import io.github.tomerar.keepclear.core.designsystem.component.LaneRow
import io.github.tomerar.keepclear.core.designsystem.component.StorageLegend
import io.github.tomerar.keepclear.core.designsystem.component.StorageStrip
import io.github.tomerar.keepclear.core.designsystem.component.StorageUsage
import io.github.tomerar.keepclear.core.designsystem.component.StripSegment
import io.github.tomerar.keepclear.core.i18n.R
import io.github.tomerar.keepclear.core.model.Category
import io.github.tomerar.keepclear.core.safety.Confirmation
import io.github.tomerar.keepclear.core.storage.media.MediaAccess
import io.github.tomerar.keepclear.engine.classify.ClassificationSummary
import io.github.tomerar.keepclear.engine.classify.ClassifiedItem
import io.github.tomerar.keepclear.engine.classify.PhoneStorage
import io.github.tomerar.keepclear.engine.classify.Total
import io.github.tomerar.keepclear.engine.scan.SpaceMode
import java.text.NumberFormat

/** What the explainer sheet is about (ONB-2). */
enum class Explainer { MEDIA, ALL_FILES, WHATSAPP }

class HomeActions(
    val onOpenTrash: () -> Unit = {},
    val onOpenCategory: (Category) -> Unit = {},
    val onRequestMedia: () -> Unit = {},
    val onRequestAllFiles: () -> Unit = {},
    val onScanAgain: () -> Unit = {},
    val onCancelScan: () -> Unit = {},
    val onTrim: () -> Unit = {},
    /** SAFE-10: the guided per-app list. */
    val onOneByOne: () -> Unit = {},
    /** M12b, ONB-6: open the system folder picker at WhatsApp's folder. */
    val onPickWhatsApp: () -> Unit = {},
    val onDismissWrongFolder: () -> Unit = {},
    /** F1b: the MOVE card jumps to the Backup tab. */
    val onOpenBackup: () -> Unit = {},
    /** Maintenance S5: what is new in Downloads. */
    val onOpenDownloads: () -> Unit = {},
    /** Maintenance S6: the free-space goal and the last 30 days. */
    val onOpenSpace: () -> Unit = {},
    /** Maintenance S8b: the user's own groups. */
    val onOpenGroups: () -> Unit = {},
    /** F1b: the main button cleans the SAFE items on the phone, after the usual confirmation (SAFE-1). */
    val onClean: (List<ClassifiedItem>, Confirmation) -> Unit = { _, _ -> },
    val onUndo: (CleanResult, Confirmation) -> Unit = { _, _ -> },
)

/**
 * The "Free up space" tab (S11a, design-system.md §12), in this order: what just happened and what can't wait; the
 * free space with the strip and the goal ([StorageSummary]); what was looked at and when ([ScanStatus]); the one next
 * step ([NextStep]) with the only filled button; the three lanes, a row each; Downloads and the user's groups; and
 * the dismissible notices. Explainers open as sheets from what was tapped (ONB-2). The top app bar (wordmark, Trash
 * chip, Settings) and the tabs are [MainTabs].
 */
@Composable
fun HomeScreen(
    state: HomeUiState,
    showDebugTools: Boolean,
    modifier: Modifier = Modifier,
    actions: HomeActions = HomeActions(),
    /** PR H3: a one-time notice at the top (the crash card after an unexpected exit). */
    topNotice: (@Composable () -> Unit)? = null,
    /** Maintenance S8b: the user's own groups. */
    fileGroups: FileGroupsUi = FileGroupsUi(),
    /** S11a: the latest backup stopped and waits for the user ([stoppedUnasked]). */
    backupStopped: Boolean = false,
) {
    var forceFlip by rememberSaveable { mutableStateOf(false) }
    var explainer by rememberSaveable { mutableStateOf<Explainer?>(null) }
    val systemDirection = LocalLayoutDirection.current
    val direction = when {
        !forceFlip -> systemDirection
        systemDirection == LayoutDirection.Ltr -> LayoutDirection.Rtl
        else -> LayoutDirection.Ltr
    }
    val locale = LocalConfiguration.current.locales[0]

    fun size(bytes: Long) = ByteSize.format(bytes, locale)

    CompositionLocalProvider(LocalLayoutDirection provides direction) {
        Scaffold(modifier = modifier.fillMaxSize()) { padding ->
            Column(
                modifier = Modifier
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .testTag("homeScreen"),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                val summary = state.summary
                topNotice?.invoke()
                // F2: the measured result of the last action, on top, where the eye is after tapping.
                state.measured?.takeIf { it.origin == Screen.Home }?.let { MeasuredBanner(it) }
                state.cleanResult?.takeIf { it.origin == Screen.Home }?.let { r ->
                    CleanResultBanner(r, actions.onUndo, actions.onOpenTrash)
                }
                // F2: a running action shows progress, not just disabled buttons.
                if (state.busy) BusyLine()
                var confirmTrim by rememberSaveable { mutableStateOf(false) }
                when (state.spaceMode) {
                    SpaceMode.LIGHT -> Banner(stringResource(R.string.low_space_light))

                    // Owner brief H2 items 4 and 11: the trim moved off Home, so the nearly-full banner carries it as
                    // its next step.
                    SpaceMode.MINIMAL -> Banner(
                        stringResource(R.string.low_space_minimal),
                        stringResource(R.string.trim_button).takeIf { !state.busy },
                    ) { confirmTrim = true }

                    SpaceMode.NORMAL -> Unit
                }
                state.trimResult?.takeIf { state.screens.last() == Screen.Home }?.let { TrimResultLine(it) }
                if (confirmTrim) {
                    TrimConfirmSheet(
                        onTrim = {
                            confirmTrim = false
                            actions.onTrim()
                        },
                        onDismiss = { confirmTrim = false },
                        tag = "confirmHomeTrim",
                        bodyTag = "homeTrimLabel",
                    )
                }
                val step = remember(state, backupStopped) { NextStep.of(state, backupStopped) }
                StorageSummary(state, actions.onOpenSpace)
                ScanStatus(state, step, actions, onExplain = { explainer = it })
                // M12b, ONB-6: the folder picked wasn't WhatsApp's (feedback on what was just tapped).
                if (state.wrongFolder) {
                    Banner(
                        stringResource(R.string.whatsapp_wrong_folder),
                        stringResource(R.string.whatsapp_try_again),
                    ) {
                        actions.onDismissWrongFolder()
                        actions.onPickWhatsApp()
                    }
                }
                // The main button cleans SAFE on the phone's own storage (D5, C74), after its confirmation.
                var confirmClean by rememberSaveable { mutableStateOf(false) }
                NextStepCard(
                    step,
                    state,
                    actions,
                    onClean = { confirmClean = true },
                    onExplain = { explainer = it },
                )
                if (confirmClean) {
                    val safeItems = remember(summary) {
                        summary?.groups(Category.SAFE)?.flatMap { it.items }
                            ?.filter { PhoneStorage.contains(it.item.path) }.orEmpty()
                    }
                    if (safeItems.isNotEmpty()) {
                        CleanConfirmDialog(
                            safeItems,
                            onClean = actions.onClean,
                            onDismiss = { confirmClean = false },
                        )
                    }
                }
                if (state.canScan) {
                    // Only WhatsApp's folder was chosen: photos and videos are still a choice, not a need.
                    if (state.mediaAccess == MediaAccess.NONE) MediaOffer { explainer = Explainer.MEDIA }
                    // Owner brief H2 item 2: after the first scan, the next step for WhatsApp's files, in context.
                    MoreFilesOffer(state, onExplain = { explainer = it })
                }
                Lanes(state, actions)
                KcListCard(
                    rows = buildList {
                        state.downloads?.let { add { DownloadsRow(it, actions.onOpenDownloads) } }
                        if (fileGroups.loaded && fileGroups.scanned) {
                            add { FileGroupsRow(fileGroups, actions.onOpenGroups) }
                        }
                    },
                    modifier = Modifier.testTag("more"),
                )
                // Owner brief H2 item 4: one clean button on Home; apps' temporary files and "one app at a time" are
                // under "See details" (Clean now) and on the Apps tab.
                // Notices at the bottom; closing one hides it for this visit (C75).
                var clonedDismissed by rememberSaveable { mutableStateOf(false) }
                if (state.cloned.hidden && !clonedDismissed) {
                    val context = androidx.compose.ui.platform.LocalContext.current
                    Notice(
                        title = stringResource(R.string.cloned_hidden_title),
                        body = stringResource(R.string.cloned_hidden_body),
                        button = stringResource(R.string.cloned_hidden_button),
                        tag = "clonedHidden",
                        onClick = {
                            runCatching {
                                context.startActivity(android.content.Intent(android.provider.Settings.ACTION_SETTINGS))
                            }
                        },
                        onDismiss = { clonedDismissed = true },
                    )
                }
                if (showDebugTools) {
                    KcButton(
                        stringResource(R.string.debug_toggle_rtl),
                        onClick = { forceFlip = !forceFlip },
                        style = KcButtonStyle.Text,
                    )
                }
                Spacer(Modifier.heightIn(min = 8.dp))
            }
        }
        explainer?.let { which ->
            ExplainerSheet(
                explainer = which,
                onContinue = {
                    explainer = null
                    when (which) {
                        Explainer.MEDIA -> actions.onRequestMedia()
                        Explainer.ALL_FILES -> actions.onRequestAllFiles()
                        Explainer.WHATSAPP -> actions.onPickWhatsApp()
                    }
                },
                onDismiss = { explainer = null },
            )
        }
    }
}

/**
 * SCAN-2, S11a: the three lanes, one compact row each, in the strip's order. A row opens its list (MOVE: the Backup
 * tab); before a scan it says why it is empty ("Counting…", "Shows after you allow access"). Never counts PROTECTED.
 */
@Composable
private fun Lanes(state: HomeUiState, actions: HomeActions) {
    KcListCard(
        rows = listOf(Category.SAFE, Category.REVIEW, Category.MOVE).map { category ->
            {
                LaneTotal(category, state) {
                    if (category == Category.MOVE) actions.onOpenBackup() else actions.onOpenCategory(category)
                }
            }
        },
        modifier = Modifier.testTag("lanes"),
    )
}

@Composable
private fun LaneTotal(category: Category, state: HomeUiState, onOpen: () -> Unit) {
    val lane = when (category) {
        Category.SAFE -> KcLane.SAFE
        Category.MOVE -> KcLane.MOVE
        else -> KcLane.REVIEW
    }
    val title = categoryTitle(category)
    val summary = state.summary
    val total = summary?.phoneTotal(category)
    // "open_SAFE" is the main button; this row opens the list.
    val open = if (category == Category.SAFE) "list_SAFE" else "open_$category"
    Box(Modifier.testTag(if (summary == null) "pending_$category" else "total_$category")) {
        when {
            total == null -> {
                val why = when {
                    !state.canScan -> R.string.home_card_needs_access
                    state.scan == ScanState.Idle -> R.string.home_card_after_scan
                    else -> R.string.home_card_counting
                }
                LaneRow(lane, title, supporting = if (state.starting) null else stringResource(why))
            }

            total.files == 0 -> {
                // Owner brief H2 items 6 and 11: an empty lane says so in words, never "0 files · 0B". Review of
                // PR #56: items only on an SD card (D5 counts the phone alone) keep the lane open, with a line that
                // says where.
                val elsewhere = summary.groups(category).isNotEmpty()
                LaneRow(
                    lane,
                    title,
                    Modifier.testTag(if (elsewhere) open else "empty_$category"),
                    supporting = stringResource(
                        if (elsewhere) R.string.home_lane_elsewhere else R.string.home_lane_empty,
                    ),
                    onClick = if (elsewhere) onOpen else null,
                )
            }

            else -> {
                LaneRow(
                    lane,
                    title,
                    Modifier.testTag(open),
                    numbers = totalText(total),
                    // Owner brief H2 item 7: this lane deletes, so it says that nothing goes by itself.
                    supporting = if (category == Category.REVIEW) {
                        stringResource(R.string.home_total_review_body)
                    } else {
                        null
                    },
                    onClick = onOpen,
                )
            }
        }
    }
}

/**
 * F3: the items Home's next step shows as its ThumbStrip: the newest few of the lane's largest groups on the phone
 * (D5), taken in turn from each group so the strip shows the lane's mix (screenshots, AI images, big videos…). Reads
 * only the first items of each group's newest bucket: no extra scan, no walk over thousands of files.
 */
internal fun laneThumbItems(summary: ClassificationSummary, category: Category, max: Int = 8): List<ClassifiedItem> {
    val perGroup = summary.groups(category).take(THUMB_GROUPS).map { group ->
        group.buckets.asSequence().flatMap { it.second.asSequence() }
            .filter { PhoneStorage.contains(it.item.path) }
            .take(max)
            .toList()
    }
    val picked = mutableListOf<ClassifiedItem>()
    var i = 0
    while (picked.size < max && perGroup.any { i < it.size }) {
        perGroup.forEach { items -> if (i < items.size && picked.size < max) picked += items[i] }
        i++
    }
    return picked
}

private const val THUMB_GROUPS = 4

/**
 * Owner brief H2 item 2: after the first scan, ONE card offers the step for WhatsApp's files where it matters (no
 * longer hidden in a collapsed card at the bottom). `foss`: All files access, explained first (ONB-2). `play` (no All
 * files access there, ADR 0005): says what is possible without it, choosing WhatsApp's own folder. "Not now" hides it
 * for this visit.
 */
@Composable
private fun MoreFilesOffer(state: HomeUiState, onExplain: (Explainer) -> Unit) {
    if (state.scan !is ScanState.Done) return
    val allFiles = state.allFiles == false
    // M12b, ONB-6 (play): WhatsApp's folder through the system picker.
    val folder = state.allFiles == null && !state.wrongFolder && state.grantedFolders.isEmpty()
    if (!allFiles && !folder) return
    var dismissed by rememberSaveable { mutableStateOf(false) }
    if (dismissed) return
    KcCard(Modifier.testTag("moreFilesOffer")) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.whatsapp_offer_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                stringResource(
                    if (allFiles) R.string.whatsapp_offer_body_allfiles else R.string.whatsapp_offer_body_folder,
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (allFiles) {
                    KcButton(
                        stringResource(R.string.allfiles_card_button),
                        { onExplain(Explainer.ALL_FILES) },
                        Modifier.testTag("allowAllFiles"),
                        style = KcButtonStyle.Tonal,
                    )
                } else {
                    KcButton(
                        stringResource(R.string.whatsapp_card_button),
                        { onExplain(Explainer.WHATSAPP) },
                        Modifier.testTag("pickWhatsApp"),
                        style = KcButtonStyle.Tonal,
                    )
                }
                KcButton(
                    stringResource(R.string.explainer_not_now),
                    { dismissed = true },
                    Modifier.testTag("moreFilesNotNow"),
                    style = KcButtonStyle.Text,
                )
            }
        }
    }
}

/** Photos and videos, when only WhatsApp's folder was chosen so far. */
@Composable
private fun MediaOffer(onAllow: () -> Unit) {
    KcCard(Modifier.testTag("mediaOffer")) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.access_card_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            Text(stringResource(R.string.access_card_body), style = MaterialTheme.typography.bodyMedium)
            KcButton(
                stringResource(R.string.access_allow),
                onAllow,
                Modifier.testTag("allowAccess"),
                style = KcButtonStyle.Tonal,
            )
        }
    }
}

/** A notice at the bottom of the tab, with a close button. */
@Composable
private fun Notice(
    title: String,
    body: String,
    button: String,
    tag: String,
    onClick: () -> Unit,
    onDismiss: () -> Unit,
) {
    KcCard(Modifier.testTag("notice_$tag")) {
        Row(verticalAlignment = androidx.compose.ui.Alignment.Top) {
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            IconButton(onClick = onDismiss, modifier = Modifier.testTag("dismiss_$tag")) {
                Icon(KcIcons.Close, contentDescription = stringResource(R.string.home_notice_dismiss))
            }
        }
        Text(body, style = MaterialTheme.typography.bodyMedium)
        KcButton(button, onClick, Modifier.padding(top = 8.dp).testTag(tag), style = KcButtonStyle.Tonal)
    }
}

/** ONB-2: why a permission is needed, what KeepClear never does, and what happens without it; then Android asks. */
@Composable
private fun ExplainerSheet(explainer: Explainer, onContinue: () -> Unit, onDismiss: () -> Unit) {
    val (title, why, never, without) = when (explainer) {
        Explainer.MEDIA -> listOf(
            R.string.explainer_media_title,
            R.string.explainer_media_why,
            R.string.explainer_media_never,
            R.string.explainer_media_without,
        )

        Explainer.ALL_FILES -> listOf(
            R.string.explainer_allfiles_title,
            R.string.explainer_allfiles_why,
            R.string.explainer_allfiles_never,
            R.string.explainer_allfiles_without,
        )

        Explainer.WHATSAPP -> listOf(
            R.string.explainer_whatsapp_title,
            R.string.explainer_whatsapp_why,
            R.string.explainer_whatsapp_never,
            R.string.explainer_whatsapp_steps,
        )
    }
    val lastLabel = if (explainer == Explainer.WHATSAPP) {
        R.string.explainer_label_steps
    } else {
        R.string.explainer_label_without
    }
    InfoSheet(
        title = stringResource(title),
        dismissText = stringResource(R.string.explainer_not_now),
        onDismiss = onDismiss,
        modifier = Modifier.testTag("explainer"),
        primaryButton = {
            KcButton(
                stringResource(R.string.explainer_continue),
                onClick = onContinue,
                modifier = Modifier.fillMaxWidth().testTag("explainerContinue"),
            )
        },
    ) {
        Labeled(R.string.explainer_label_why, why)
        Labeled(R.string.explainer_label_never, never)
        Labeled(lastLabel, without)
    }
}

/** F2: a running action shows progress (an indeterminate bar and a plain line), not only disabled buttons. */
@Composable
internal fun BusyLine(modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().semantics(mergeDescendants = true) { }.testTag("busy"),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(stringResource(R.string.home_busy), style = MaterialTheme.typography.bodyMedium)
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
    }
}

/** The measured result of the last trim (SAFE-5), started from the nearly-full banner. */
@Composable
private fun TrimResultLine(result: Long) {
    val locale = LocalConfiguration.current.locales[0]
    Text(
        when {
            result == TestMode.TRIM_SKIPPED -> stringResource(R.string.test_mode_caches_not_cleared)
            result <= 0L -> stringResource(R.string.trim_result_zero)
            else -> stringResource(R.string.trim_result, Bidi.isolate(ByteSize.format(result, locale)))
        },
        modifier = Modifier.testTag("homeTrimResult"),
    )
}

@Composable
private fun Labeled(label: Int, text: Int) {
    Column {
        Text(stringResource(label), style = MaterialTheme.typography.labelLarge)
        Text(stringResource(text), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Banner(text: String, action: String? = null, onAction: () -> Unit = {}) {
    KcCard(Modifier.testTag("banner"), containerColor = MaterialTheme.colorScheme.secondaryContainer) {
        Text(text, style = MaterialTheme.typography.bodyMedium)
        if (action != null) {
            KcButton(action, onAction, Modifier.testTag("bannerAction"), style = KcButtonStyle.Text)
        }
    }
}
