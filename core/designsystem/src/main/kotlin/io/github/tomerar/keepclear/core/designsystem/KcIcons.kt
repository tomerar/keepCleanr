// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.core.designsystem

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource

/**
 * Material Symbols Rounded (Apache-2.0, THIRD_PARTY.md), only those used (design-system.md §5). [Back], [Chevron] and
 * [Undo] are auto-mirrored in right-to-left layouts.
 */
object KcIcons {
    val Safe: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.kc_ic_eco)
    val Review: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.kc_ic_photo_library)
    val Move: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.kc_ic_inventory_2)
    val Trash: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.kc_ic_auto_delete)
    val Verified: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.kc_ic_task_alt)
    val Settings: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.kc_ic_settings)
    val Apps: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.kc_ic_apps)
    val Back: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.kc_ic_arrow_back)
    val Chevron: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.kc_ic_chevron_right)
    val Undo: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.kc_ic_undo)
    val Selected: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.kc_ic_check_circle)
    val Info: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.kc_ic_info)
    val Schedule: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.kc_ic_schedule)
    val Close: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.kc_ic_close)
    val ExpandMore: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.kc_ic_expand_more)

    // H1c: type icons for a grid tile without a picture, and the grid's own controls.
    val Image: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.kc_ic_image)
    val Video: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.kc_ic_movie)
    val Audio: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.kc_ic_music_note)
    val Document: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.kc_ic_description)
    val File: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.kc_ic_draft)
    val Search: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.kc_ic_search)
    val Grid: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.kc_ic_grid_view)
    val List: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.kc_ic_view_list)

    // PR H3: the top bar's Help ("?") and the activity history.
    val Help: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.kc_ic_help)
    val History: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.kc_ic_history)

    // S11c: a chosen chip, and an install file (an app to add, not the Apps tab).
    val Check: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.kc_ic_check)
    val Installer: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.kc_ic_installer)

    /** The lane's icon (SAFE leaf, REVIEW photos, MOVE box). */
    @Composable
    fun lane(lane: KcLane): ImageVector = when (lane) {
        KcLane.SAFE -> Safe
        KcLane.REVIEW -> Review
        KcLane.MOVE -> Move
    }
}
