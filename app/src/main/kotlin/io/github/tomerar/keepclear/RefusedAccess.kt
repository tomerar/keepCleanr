// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import android.Manifest
import android.os.Build
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import io.github.tomerar.keepclear.core.designsystem.component.InfoSheet
import io.github.tomerar.keepclear.core.designsystem.component.KcButton
import io.github.tomerar.keepclear.core.i18n.R

/**
 * S11c (ONB-3): what Android refused without offering to ask again. After two refusals Android answers "no" by itself
 * and shows nothing, so the button that asks would seem broken; the way left is Android's own settings.
 */
enum class RefusedAccess {
    PHOTOS,
    NOTIFICATIONS,
    ;

    companion object {
        /**
         * Whether [answer] (permission to granted) leaves only Android's settings: everything was refused, and Android
         * wouldn't explain and ask again ([canAskAgain]). An empty answer is a question that was interrupted.
         */
        fun onlyInSettings(answer: Map<String, Boolean>, canAskAgain: (String) -> Boolean): Boolean =
            answer.isNotEmpty() && answer.values.none { it } && answer.keys.none(canAskAgain)

        /**
         * The same for photos and videos, asked together with music: music that is allowed doesn't bring the question
         * about photos back.
         */
        fun photosOnlyInSettings(answer: Map<String, Boolean>, canAskAgain: (String) -> Boolean): Boolean =
            onlyInSettings(
                // Before Android 13 one permission covers everything, and nothing is asked separately.
                if (Build.VERSION.SDK_INT >= 33) answer - Manifest.permission.READ_MEDIA_AUDIO else answer,
                canAskAgain,
            )
    }
}

/** Says what is missing and what still works, and opens Android's settings only when the user taps. */
@Composable
internal fun RefusedAccessSheet(refused: RefusedAccess, onOpenSettings: () -> Unit, onDismiss: () -> Unit) {
    val (title, body) = when (refused) {
        RefusedAccess.PHOTOS -> R.string.refused_photos_title to R.string.refused_photos_body
        RefusedAccess.NOTIFICATIONS -> R.string.refused_notifications_title to R.string.refused_notifications_body
    }
    InfoSheet(
        title = stringResource(title),
        dismissText = stringResource(R.string.explainer_not_now),
        onDismiss = onDismiss,
        modifier = Modifier.testTag("refused_$refused"),
        primaryButton = {
            KcButton(
                stringResource(R.string.restore_open_settings),
                onClick = {
                    onDismiss()
                    onOpenSettings()
                },
                modifier = Modifier.fillMaxWidth().testTag("refusedSettings"),
            )
        },
    ) {
        Text(stringResource(body), style = MaterialTheme.typography.bodyMedium)
    }
}
