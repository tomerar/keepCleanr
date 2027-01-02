// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import io.github.tomerar.keepclear.core.common.Bidi
import io.github.tomerar.keepclear.core.common.ByteSize
import io.github.tomerar.keepclear.core.designsystem.KcIcons
import io.github.tomerar.keepclear.core.designsystem.KeepClearTheme
import io.github.tomerar.keepclear.core.designsystem.component.KcButton
import io.github.tomerar.keepclear.core.designsystem.component.KcButtonStyle
import io.github.tomerar.keepclear.core.designsystem.component.KcCard
import io.github.tomerar.keepclear.core.i18n.R
import io.github.tomerar.keepclear.engine.classify.AppInfo
import io.github.tomerar.keepclear.engine.classify.AppsReport

class AppsActions(
    val onAllowUsageAccess: () -> Unit = {},
    val onUninstall: (String) -> Unit = {},
    val onOpenAppInfo: (String) -> Unit = {},
    val onOpenApp: (String) -> Unit = {},
    /** The notice that a screen couldn't be opened was read. */
    val onMissingSeen: () -> Unit = {},
    /** Android's own storage screen. */
    val onOpenStorage: () -> Unit = {},
    /** SAFETY-9: in trial mode Uninstall explains instead of opening Android's uninstall window. */
    val testModeOn: Boolean = false,
    /** Owner brief H4 item 8: Android 15+ and the app's store can bring it back ([AppArchive]). */
    val canArchive: (String) -> Boolean = { false },
    /** Asks Android to archive the app; Android confirms. Never in trial mode (like Uninstall). */
    val onArchive: (String) -> Unit = {},
)

/** Owner brief H4 item 8: the app itself, its data without the temporary files, and the temporary files. */
data class AppSizes(val app: Long, val data: Long, val cache: Long) {
    companion object {
        /** Android's data size includes the temporary files; they are shown apart. */
        fun of(info: AppInfo) = AppSizes(
            app = info.appBytes.coerceAtLeast(0),
            data = (info.dataBytes - info.cacheBytes).coerceAtLeast(0),
            cache = info.cacheBytes.coerceAtLeast(0),
        )
    }
}

/**
 * M13 (ux-flows §7): apps by size, last opened, and the "not opened in about 6 months" bucket with Android's own
 * uninstall dialog. Without usage access it explains why it's needed first (ONB-7). Nothing is removed by KeepClear.
 */
@Composable
fun AppsScreen(
    apps: List<AppInfo>?,
    now: Long,
    actions: AppsActions,
    /** null on the Apps tab (its root: no back arrow). */
    onBack: (() -> Unit)? = null,
    /** F1b: the tab's other parts (one app at a time, apps' own folders, the cloned-apps note). */
    links: AppsTabLinks? = null,
    /** F2: the list is still being read; [apps] == null then doesn't mean "no usage access". */
    loading: Boolean = false,
) {
    val locale = LocalConfiguration.current.locales[0]

    fun size(b: Long) = Bidi.isolate(ByteSize.format(b, locale))
    Scaffold(topBar = { if (onBack != null) SubScreenTopBar(stringResource(R.string.apps_title), onBack) }) { padding ->
        LazyColumn(
            modifier = Modifier.padding(padding).fillMaxSize().testTag("apps"),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (onBack == null) item { SectionHeading(stringResource(R.string.apps_title)) }
            links?.let { l -> item { AppsLinks(l) } }
            if (apps == null && loading) {
                item {
                    Column(
                        Modifier.fillMaxWidth().testTag("appsLoading"),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(stringResource(R.string.apps_loading), style = MaterialTheme.typography.bodyMedium)
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                }
                return@LazyColumn
            }
            if (apps == null) {
                item {
                    KcCard(Modifier.testTag("usageAccess")) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                stringResource(R.string.apps_access_title),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(stringResource(R.string.apps_access_body), style = MaterialTheme.typography.bodyMedium)
                            KcButton(
                                stringResource(R.string.apps_access_button),
                                onClick = actions.onAllowUsageAccess,
                                modifier = Modifier.testTag("allowUsage"),
                            )
                        }
                    }
                }
                return@LazyColumn
            }
            item {
                Text(
                    stringResource(R.string.apps_total, size(apps.sumOf { it.totalBytes })),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.testTag("appsTotal"),
                )
            }
            val unused = AppsReport.unused(apps, now)
            if (unused.isNotEmpty()) {
                item {
                    SectionHeading(stringResource(R.string.apps_unused_title))
                    Text(
                        countAndSize(
                            countSentence(R.plurals.app_count, unused.size),
                            ByteSize.format(unused.sumOf { it.totalBytes }, locale),
                        ),
                        modifier = Modifier.testTag("unusedTotal"),
                    )
                    Text(stringResource(R.string.apps_unused_body), style = MaterialTheme.typography.bodySmall)
                    if (unused.any { actions.canArchive(it.pkg) }) {
                        Text(
                            stringResource(R.string.apps_archive_note),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.testTag("archiveNote"),
                        )
                    }
                }
                items(unused, key = { "unused_${it.pkg}" }) { app -> AppRow(app, now, actions, uninstall = true) }
            }
            // S8c: no record is no proof, so nothing suggests removing these.
            val unknown = AppsReport.unknownUse(apps, now)
            if (unknown.isNotEmpty()) {
                item {
                    SectionHeading(stringResource(R.string.apps_never_used))
                    Text(
                        stringResource(R.string.apps_no_record_body),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.testTag("unknownUse"),
                    )
                }
                items(unknown, key = { "unknown_${it.pkg}" }) { app -> AppRow(app, now, actions, uninstall = false) }
            }
            // F2: an app is listed once: the unused ones above, every other app here.
            val above = (unused + unknown).mapTo(HashSet()) { it.pkg }
            val others = AppsReport.bySize(apps).filter { it.pkg !in above }
            if (others.isNotEmpty()) {
                item {
                    SectionHeading(stringResource(if (above.isEmpty()) R.string.apps_all else R.string.apps_others))
                }
                items(others, key = { it.pkg }) { app -> AppRow(app, now, actions, uninstall = false) }
            }
            item { StorageLink(actions) }
        }
    }
}

@Composable
private fun StorageLink(actions: AppsActions) = KcButton(
    stringResource(R.string.apps_storage_button),
    onClick = actions.onOpenStorage,
    style = KcButtonStyle.Text,
    modifier = Modifier.testTag("openStorage"),
)

/** F1b: what else the Apps tab holds besides the list of apps. */
class AppsTabLinks(
    /** SAFE-10: clear one app's temporary files at a time. */
    val onOneByOne: () -> Unit = {},
    /** SAFE-9: other apps' own folders; null when the scan found none. */
    val onAppContent: (() -> Unit)? = null,
    /** MSG-3: cloned apps' storage exists but KeepClear can't see it. */
    val clonedHidden: Boolean = false,
    /** Owner brief H2 item 4 (SAFE-5): "Clear apps' temporary files" moved here from Home; null hides it. */
    val onTrim: (() -> Unit)? = null,
    /** The last trim's measured result, shown here when it was started here. */
    val trimResult: Long? = null,
    val busy: Boolean = false,
)

@Composable
private fun AppsLinks(links: AppsTabLinks) {
    var confirmTrim by rememberSaveable { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        links.onTrim?.let { trim ->
            Text(stringResource(R.string.trim_body), style = MaterialTheme.typography.bodyMedium)
            KcButton(
                stringResource(R.string.trim_button),
                onClick = { confirmTrim = true },
                enabled = !links.busy,
                style = KcButtonStyle.Tonal,
                modifier = Modifier.testTag("appsTrim"),
            )
            links.trimResult?.let { result ->
                val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
                Text(
                    when {
                        result == TestMode.TRIM_SKIPPED -> stringResource(R.string.test_mode_caches_not_cleared)

                        result <= 0L -> stringResource(R.string.trim_result_zero)

                        else -> stringResource(
                            R.string.trim_result,
                            io.github.tomerar.keepclear.core.common.Bidi.isolate(
                                io.github.tomerar.keepclear.core.common.ByteSize.format(result, locale),
                            ),
                        )
                    },
                    modifier = Modifier.testTag("appsTrimResult"),
                )
            }
            if (confirmTrim) {
                TrimConfirmSheet(
                    onTrim = {
                        confirmTrim = false
                        trim()
                    },
                    onDismiss = { confirmTrim = false },
                    tag = "confirmAppsTrim",
                    bodyTag = "appsTrimLabel",
                )
            }
        }
        KcButton(
            stringResource(R.string.one_by_one_button),
            onClick = links.onOneByOne,
            style = KcButtonStyle.Tonal,
            modifier = Modifier.testTag("appsOneByOne"),
        )
        links.onAppContent?.let { open ->
            KcButton(
                stringResource(R.string.apps_open_app_content),
                onClick = open,
                style = KcButtonStyle.Text,
                modifier = Modifier.testTag("appsAppContent"),
            )
        }
        if (links.clonedHidden) {
            Text(
                stringResource(R.string.cloned_hidden_body),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag("appsClonedNote"),
            )
        }
    }
}

@Composable
private fun AppRow(app: AppInfo, now: Long, actions: AppsActions, uninstall: Boolean) {
    var blocked by rememberSaveable { mutableStateOf(false) }
    var guide by rememberSaveable { mutableStateOf(false) }
    // One column: a lazy item with two root composables would draw them on top of each other.
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        AppRowContent(app, now, actions, uninstall, blocked, { guide = true }) { blocked = true }
    }
    if (guide) AppGuideSheet(app, actions) { guide = false }
}

@Composable
private fun AppRowContent(
    app: AppInfo,
    now: Long,
    actions: AppsActions,
    uninstall: Boolean,
    blocked: Boolean,
    onGuide: () -> Unit,
    onBlocked: () -> Unit,
) {
    val locale = LocalConfiguration.current.locales[0]
    if (blocked) {
        Text(
            stringResource(R.string.test_mode_uninstall_blocked),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onTertiaryContainer,
            modifier = Modifier.fillMaxWidth()
                .background(MaterialTheme.colorScheme.tertiaryContainer)
                .padding(8.dp)
                .testTag("uninstallTrial_${app.pkg}"),
        )
    }
    // S11c: the whole row opens what the app keeps and where each part is cleared, with the button to Android's page in
    // there, so the text has the full width. Owner brief H4 item 6: TalkBack reads name, size and last use as one item.
    Row(
        Modifier.fillMaxWidth()
            .clickable(onClickLabel = stringResource(R.string.home_see_details), onClick = onGuide)
            .heightIn(min = 56.dp)
            .testTag(if (uninstall) "unused_${app.pkg}" else "app_${app.pkg}")
            .semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // F2: the app's own icon (decorative: its name is next to it).
        AppIcon(app.pkg)
        Column(Modifier.weight(1f)) {
            Text(Bidi.isolate(app.label), style = MaterialTheme.typography.titleSmall)
            Text(Bidi.isolate(ByteSize.format(app.totalBytes, locale)), style = KeepClearTheme.type.number)
            if (uninstall) {
                // REV-6: what would go with the app, where removing it is offered.
                val sizes = AppSizes.of(app)
                Text(
                    stringResource(
                        // S11c: temporary files only when there are any, never "0B".
                        if (sizes.cache > 0) R.string.apps_split else R.string.apps_split_no_cache,
                        Bidi.isolate(ByteSize.format(sizes.app, locale)),
                        Bidi.isolate(ByteSize.format(sizes.data, locale)),
                        Bidi.isolate(ByteSize.format(sizes.cache, locale)),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.testTag("split_${app.pkg}"),
                )
            }
            Text(lastUsedText(app, now), style = MaterialTheme.typography.bodySmall)
        }
        Icon(KcIcons.Chevron, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (uninstall) {
        val archive = androidx.compose.runtime.remember(app.pkg) { actions.canArchive(app.pkg) }
        FlowRow(
            Modifier.padding(start = 52.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (archive) {
                // Owner brief H4 item 8: archiving keeps the data; Android asks first.
                KcButton(
                    stringResource(R.string.apps_archive),
                    onClick = { if (actions.testModeOn) onBlocked() else actions.onArchive(app.pkg) },
                    style = KcButtonStyle.Tonal,
                    modifier = Modifier.testTag("archive_${app.pkg}"),
                )
            }
            KcButton(
                stringResource(R.string.apps_uninstall),
                onClick = {
                    // SAFETY-9: removing an app deletes its data; trial mode never hands that to Android.
                    if (actions.testModeOn) onBlocked() else actions.onUninstall(app.pkg)
                },
                style = if (archive) KcButtonStyle.Text else KcButtonStyle.Tonal,
                modifier = Modifier.testTag("uninstall_${app.pkg}"),
            )
        }
    }
}

/** F2: loads app icons off the main thread; null in tests and previews (no icon is drawn then). */
class AppIconLoader(private val pm: android.content.pm.PackageManager) {
    private val cache = android.util.LruCache<String, androidx.compose.ui.graphics.ImageBitmap>(64)

    suspend fun load(pkg: String, sizePx: Int): androidx.compose.ui.graphics.ImageBitmap? {
        cache.get(pkg)?.let { return it }
        val bitmap = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                pm.getApplicationIcon(pkg).toBitmap(sizePx, sizePx).asImageBitmap()
            }.getOrNull()
        }
        bitmap?.let { cache.put(pkg, it) }
        return bitmap
    }
}

val LocalAppIcons = androidx.compose.runtime.staticCompositionLocalOf<AppIconLoader?> { null }

@Composable
internal fun AppIcon(pkg: String, sizeDp: Int = 40) {
    val loader = LocalAppIcons.current
    val px = with(androidx.compose.ui.platform.LocalDensity.current) { sizeDp.dp.roundToPx() }
    val icon by androidx.compose.runtime.produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, pkg, loader) {
        value = loader?.load(pkg, px)
    }
    androidx.compose.foundation.layout.Box(Modifier.size(sizeDp.dp)) {
        icon?.let {
            androidx.compose.foundation.Image(it, contentDescription = null, modifier = Modifier.size(sizeDp.dp))
        }
    }
}

@Composable
private fun lastUsedText(app: AppInfo, now: Long): String {
    val last = app.lastUsedMillis ?: return stringResource(R.string.apps_never_used)
    val months = AppsReport.monthsSince(last, now).toInt()
    return if (months ==
        0
    ) {
        stringResource(R.string.apps_used_this_month)
    } else {
        countSentence(R.plurals.apps_last_used, months)
    }
}
