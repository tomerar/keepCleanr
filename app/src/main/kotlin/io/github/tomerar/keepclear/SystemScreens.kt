// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.storage.StorageManager
import android.provider.Settings
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import io.github.tomerar.keepclear.core.designsystem.component.NoticeBar
import io.github.tomerar.keepclear.core.i18n.R

/** Android's own screens, and other apps (maintenance S8c). KeepClear opens them; what happens there is the user's. */
object SystemScreens {
    /** Opens the first of [screens] this phone has. False: none of them, which has to be said, never passed over. */
    fun open(context: Context, screens: List<Intent>): Boolean = screens.any { screen ->
        try {
            context.startActivity(screen)
            true
        } catch (e: ActivityNotFoundException) {
            false
        } catch (e: SecurityException) {
            // The phone's maker has the screen, but not for other apps.
            false
        }
    }

    fun appInfo(pkg: String) =
        listOf(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:$pkg".toUri()))

    /** S11c: All files access for [pkg]; the general list, then the app's page, where a phone has no such screen. */
    fun allFiles(pkg: String) = listOf(
        Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, "package:$pkg".toUri()),
        Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
    ) + appInfo(pkg)

    /** S11c: where what Android refused can still be allowed. */
    fun refused(pkg: String, what: RefusedAccess) = when (what) {
        RefusedAccess.PHOTOS -> {
            emptyList()
        }

        RefusedAccess.NOTIFICATIONS -> {
            listOf(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, pkg))
        }
    } + appInfo(pkg)

    fun uninstall(pkg: String) = listOf(Intent(Intent.ACTION_DELETE, "package:$pkg".toUri()))

    fun usageAccess() = listOf(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))

    fun storage() =
        listOf(Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS), Intent(StorageManager.ACTION_MANAGE_STORAGE))

    /** S9: Android's own list of downloads, for what KeepClear can't see without All files access. */
    fun downloads() = listOf(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS))

    /** Empty when the app has no screen of its own or was just removed. */
    fun app(context: Context, pkg: String) = listOfNotNull(context.packageManager.getLaunchIntentForPackage(pkg))
}

/** Said when a screen of Android or another app couldn't be opened. */
@Composable
internal fun MissingScreenNotice(onDismiss: () -> Unit) {
    Box(Modifier.fillMaxSize().navigationBarsPadding(), contentAlignment = Alignment.BottomCenter) {
        Box(Modifier.widthIn(max = 560.dp).padding(16.dp)) {
            NoticeBar(
                message = stringResource(R.string.screen_missing),
                actionText = stringResource(R.string.home_notice_dismiss),
                onAction = onDismiss,
                onDismiss = onDismiss,
                modifier = Modifier.testTag("screenMissing"),
            )
        }
    }
}
