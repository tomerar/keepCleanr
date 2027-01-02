// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.tomerar.keepclear.core.common.Bidi
import io.github.tomerar.keepclear.core.designsystem.component.InfoSheet
import io.github.tomerar.keepclear.core.designsystem.component.KcButton
import io.github.tomerar.keepclear.core.designsystem.component.KcButtonStyle
import io.github.tomerar.keepclear.core.i18n.R
import io.github.tomerar.keepclear.engine.classify.AppInfo

/** What an app's space is made of; each part comes back in another place. */
enum class AppPart { DATA, CACHE, APP }

/** The parts of [info] that take space, the largest first. */
internal fun appParts(info: AppInfo): List<Pair<AppPart, Long>> = AppSizes.of(info).let {
    listOf(AppPart.DATA to it.data, AppPart.CACHE to it.cache, AppPart.APP to it.app)
}.filter { it.second > 0 }.sortedByDescending { it.second }

/**
 * Maintenance S8c: what takes the space in one app, and where the user can clear it. KeepClear can't look inside an
 * app and clears nothing here; it never says that an app's data is safe to remove.
 */
@Composable
internal fun AppGuideSheet(app: AppInfo, actions: AppsActions, onDismiss: () -> Unit) {
    InfoSheet(
        title = Bidi.isolate(app.label),
        dismissText = stringResource(R.string.home_notice_dismiss),
        onDismiss = onDismiss,
        modifier = Modifier.testTag("appGuide"),
    ) {
        for ((part, bytes) in appParts(app)) {
            Column(
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.testTag("part_$part").semantics(mergeDescendants = true) {},
            ) {
                val (name, body) = when (part) {
                    AppPart.DATA -> R.string.apps_part_data to R.string.apps_part_data_body
                    AppPart.CACHE -> R.string.apps_part_cache to R.string.apps_part_cache_body
                    AppPart.APP -> R.string.apps_part_app to R.string.apps_part_app_body
                }
                Text(
                    stringResource(R.string.apps_part, stringResource(name), sizeText(bytes)),
                    style = MaterialTheme.typography.titleSmall,
                )
                if (part == AppPart.DATA) {
                    Text(stringResource(appHint(app.pkg)), style = MaterialTheme.typography.bodyMedium)
                }
                Text(stringResource(body), style = MaterialTheme.typography.bodyMedium)
            }
        }
        KcButton(
            stringResource(R.string.app_open),
            onClick = {
                onDismiss()
                actions.onOpenApp(app.pkg)
            },
            style = KcButtonStyle.Tonal,
            modifier = Modifier.fillMaxWidth().testTag("guideOpenApp"),
        )
        KcButton(
            stringResource(R.string.app_info),
            onClick = {
                onDismiss()
                actions.onOpenAppInfo(app.pkg)
            },
            style = KcButtonStyle.Tonal,
            modifier = Modifier.fillMaxWidth().testTag("guideAppInfo"),
        )
    }
}
