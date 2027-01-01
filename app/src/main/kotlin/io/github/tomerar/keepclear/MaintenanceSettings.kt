// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.tomerar.keepclear.core.designsystem.component.KcCard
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
    SwitchCard(
        stringResource(R.string.look_setting),
        stringResource(R.string.look_setting_body),
        "lookSwitch",
        settings.lookOn,
        settings.onLook,
    )
    val body = stringResource(R.string.summary_setting_body)
    SwitchCard(
        stringResource(R.string.summary_title),
        if (denied && onAsk != null) "$body " + stringResource(R.string.summary_setting_denied) else body,
        "summarySwitch",
        settings.summaryOn,
    ) { on ->
        if (on && onAsk != null) {
            // Asked in context: Android's question comes only when this is turned on, and it stays off without a yes.
            onAsk { granted ->
                denied = !granted
                if (granted) settings.onSummary(true)
            }
        } else {
            settings.onSummary(on)
        }
    }
}

@Composable
private fun SwitchCard(title: String, body: String, tag: String, on: Boolean, onChange: (Boolean) -> Unit) {
    KcCard {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(body, style = MaterialTheme.typography.bodySmall)
            }
            Switch(
                checked = on,
                onCheckedChange = onChange,
                modifier = Modifier.testTag(tag).semantics { contentDescription = title },
            )
        }
    }
}
