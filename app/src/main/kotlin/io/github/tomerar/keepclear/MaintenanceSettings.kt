// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import io.github.tomerar.keepclear.core.designsystem.component.KcSwitchCard
import io.github.tomerar.keepclear.core.i18n.R

/** Settings of maintenance S7: two switches that don't depend on each other, both off until they are turned on. */
class MaintenanceSettings(
    val lookOn: Boolean = false,
    val onLook: (Boolean) -> Unit = {},
    val summaryOn: Boolean = false,
    val onSummary: (Boolean) -> Unit = {},
)

/** [onAsk] asks Android for notifications when the summary needs them (Android 13+); null when they are allowed. */
@Composable
internal fun MaintenanceCards(settings: MaintenanceSettings, onAsk: (((Boolean) -> Unit) -> Unit)?) {
    var denied by rememberSaveable { mutableStateOf(false) }
    KcSwitchCard(
        stringResource(R.string.look_setting),
        stringResource(R.string.look_setting_body),
        checked = settings.lookOn,
        onCheckedChange = settings.onLook,
        tag = "lookSwitch",
    )
    val body = stringResource(R.string.summary_setting_body)
    KcSwitchCard(
        stringResource(R.string.summary_title),
        if (denied && onAsk != null) "$body " + stringResource(R.string.summary_setting_denied) else body,
        checked = settings.summaryOn,
        onCheckedChange = { on ->
            if (on && onAsk != null) {
                // Asked in context: Android's question comes only when this is turned on; it stays off without a yes.
                onAsk { granted ->
                    denied = !granted
                    if (granted) settings.onSummary(true)
                }
            } else {
                settings.onSummary(on)
            }
        },
        tag = "summarySwitch",
    )
}
