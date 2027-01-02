// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

/**
 * Maintenance plan U7: what KeepClear may read can shrink while it is in the background. Everything found with the
 * wider access (names, previews, selections) leaves the screen at once; a new scan then shows what is still allowed.
 */
internal object AccessChange {
    /** True when [after] can read less than [before]: a permission, a granted folder or a cloned space is gone. */
    fun reduced(before: HomeUiState, after: HomeUiState): Boolean = after.mediaAccess < before.mediaAccess ||
        !after.mediaGrants.containsAll(before.mediaGrants) ||
        (before.allFiles == true && after.allFiles != true) ||
        !after.grantedFolders.containsAll(before.grantedFolders) ||
        !after.cloned.readable.containsAll(before.cloned.readable)

    /** [state] without anything that came from a scan. Saved decisions stay stored; only what is shown goes. */
    fun hideResults(state: HomeUiState): HomeUiState = state.copy(
        scan = ScanState.Idle,
        scanStopped = false,
        summary = null,
        copyGroups = emptyList(),
        selections = emptyMap(),
        swipes = emptyMap(),
        keepNotice = null,
        downloads = null,
        kindChange = null,
        downloadsNotice = null,
        lastCopy = null,
        trash = state.trash.copy(android = emptyList()),
        screens = withoutResultScreens(state.screens),
        tabStacks = state.tabStacks.mapValues { withoutResultScreens(it.value) },
    )

    private fun withoutResultScreens(screens: List<Screen>): List<Screen> =
        screens.takeWhile {
            it !is Screen.CategoryList && it !is Screen.Group && it !is Screen.Preview && it != Screen.Downloads &&
                it != Screen.Copies
        }
}
