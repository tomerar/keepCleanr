// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.tomerar.keepclear.devcheck.DeviceCheckScreen
import io.github.tomerar.keepclear.devcheck.DeviceCheckUi

/** Test mode (SAFETY-9) for [AppScreens]: the banner on every screen and the Settings switch. */
class TestModeUi(val on: Boolean = false, val turnOn: () -> Unit = {}, val turnOff: () -> Unit = {})

/**
 * Every screen, with the always-visible test-mode banner on top while test mode is on. F1b: a tab's root shows in the
 * main frame (top app bar with the Trash chip and Settings, and the tabs, [MainTabs]); a sub-screen has its own top
 * app bar with a back arrow.
 */
@Composable
fun AppScreens(
    state: HomeUiState,
    onOpen: (Screen) -> Unit,
    onBack: () -> Unit,
    home: @Composable () -> Unit,
    onRestore: (
        List<io.github.tomerar.keepclear.engine.trash.TrashEntry>,
        io.github.tomerar.keepclear.core.safety.Confirmation,
    ) -> Unit = { _, _ -> },
    onPurge: (
        List<io.github.tomerar.keepclear.engine.trash.TrashEntry>,
        io.github.tomerar.keepclear.core.safety.Confirmation,
    ) -> Unit = { _, _ -> },
    safeActions: SafeActions = SafeActions(),
    move: MoveUiState = MoveUiState(),
    moveActions: MoveActions = MoveActions(),
    notificationsOff: Boolean = false,
    testMode: TestModeUi = TestModeUi(),
    settingsActions: SettingsActions = SettingsActions(),
    appActions: AppActions = AppActions(),
    appsActions: AppsActions = AppsActions(),
    previewActions: PreviewActions = PreviewActions(),
    deviceCheck: DeviceCheckUi = DeviceCheckUi(),
    nextcloud: NextcloudUi = NextcloudUi(),
    /** E4: group selections kept by the ViewModel; null keeps them in each group screen (tests). */
    selectionActions: SelectionActions? = null,
    /** E7: the MOVE state as a flow, read only by the MOVE screen (not by every screen on each copied file). */
    moveFlow: kotlinx.coroutines.flow.StateFlow<MoveUiState>? = null,
    /** F1b: the tabs, the Trash chip and the Settings gear. */
    tabs: TabsUi = TabsUi(),
    /** PR H3: Help, history and About. */
    info: InfoUi = InfoUi(),
    /** G4a: the read-only gallery comparison. */
    gallery: GalleryHost = GalleryHost(),
    /** Maintenance S5: the decisions about downloads. */
    downloadsActions: DownloadsActions = DownloadsActions(),
    /** Maintenance S6: the free-space goal and its history. */
    spaceActions: SpaceActions = SpaceActions(),
    /** Maintenance S8b: the user's own groups. */
    fileGroups: FileGroupsHost = FileGroupsHost(),
    /** S10c: the search for exact copies. */
    copies: CopiesHost = CopiesHost(),
    /** S13a: files the user picked. */
    chosen: ChosenHost = ChosenHost(),
) {
    // F1b: system Back pops the shown tab's stack, then goes to the first tab; there it closes the app.
    BackHandler(enabled = Nav.handlesBack(state), onBack = onBack)
    // E4: each screen in every tab's stack keeps its own saved UI state (scroll position, open sections, choices)
    // while another screen or tab is shown, and loses it when it is popped. The holder sits above the frame, so a
    // screen keeps its state whether it shows inside the tabs' frame or not.
    val holder = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    val keys = state.allScreenKeys().toSet()
    val seen = androidx.compose.runtime.remember { mutableSetOf<String>() }
    androidx.compose.runtime.SideEffect {
        (seen - keys).forEach { holder.removeState(it) }
        seen.retainAll(keys)
        seen += keys
    }
    val current = state.screens.last()
    val content: @Composable () -> Unit = {
        ReadableWidth {
            holder.SaveableStateProvider(screenKey(state.tab, state.screens.lastIndex, current)) {
                CurrentScreen(
                    state,
                    onOpen,
                    onBack,
                    home,
                    onRestore,
                    onPurge,
                    safeActions,
                    move,
                    moveActions,
                    notificationsOff,
                    testMode,
                    settingsActions,
                    appActions,
                    appsActions,
                    previewActions,
                    deviceCheck,
                    nextcloud,
                    selectionActions,
                    moveFlow,
                    tabs,
                    info,
                    gallery,
                    downloadsActions,
                    spaceActions,
                    fileGroups,
                    copies,
                    chosen,
                )
            }
        }
    }
    Box {
        Column {
            if (testMode.on) TestModeBanner()
            // The banner already pads for the status bar; the screens below must not pad for it again.
            Box(if (testMode.on) Modifier.consumeWindowInsets(WindowInsets.statusBars) else Modifier) {
                if (state.screens.size == 1 && Tab.rootOf(current) != null) {
                    MainTabs(state.tab, state.trash, tabs, content)
                } else {
                    SubScreenFrame(content)
                }
            }
        }
        state.keepNotice?.let { path -> KeepNotice(path, previewActions) }
        if (state.screenMissing) MissingScreenNotice(appsActions.onMissingSeen)
        state.downloadsNotice?.let { DownloadsNoticeBar(it, downloadsActions) }
    }
    state.lastCopy?.let { ops ->
        LastCopyDialog(ops, onConfirm = safeActions.onConfirmLastCopy, onDismiss = safeActions.onDismissLastCopy)
    }
}

/**
 * UI-2: on a tablet, an unfolded foldable or in landscape, the screens keep a readable width in the middle instead
 * of stretching edge to edge. Phones are unchanged.
 */
@Composable
fun ReadableWidth(content: @Composable () -> Unit) {
    Box(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.TopCenter,
    ) {
        Box(Modifier.widthIn(max = MAX_CONTENT_WIDTH).fillMaxWidth()) { content() }
    }
}

/** Owner brief H2 item 12: the main top bar at the same readable width as the content below it, centred. */
@Composable
fun ReadableWidthBar(content: @Composable () -> Unit) {
    Box(
        modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.TopCenter,
    ) {
        Box(Modifier.widthIn(max = MAX_CONTENT_WIDTH).fillMaxWidth()) { content() }
    }
}

/** UI-2: wider than this, content is centered (Material's "medium" width class ends at 840dp). */
val MAX_CONTENT_WIDTH = 840.dp

/**
 * E4: the saved-state key of the screen at [index] in [tab]'s stack (the same screen twice gets two keys; the same
 * screen in two tabs too).
 */
internal fun screenKey(tab: Tab, index: Int, screen: Screen): String = "${tab.name}:$index:$screen"

/** F1b: the Backup tab (MOVE-1…18): the MOVE screen, also without a scan, with the backup places. */
@Composable
private fun BackupTab(
    state: HomeUiState,
    moveFlow: kotlinx.coroutines.flow.StateFlow<MoveUiState>?,
    moveValue: MoveUiState,
    notificationsOff: Boolean,
    moveActions: MoveActions,
    settingsActions: SettingsActions,
    onOpen: (Screen) -> Unit,
    onBack: (() -> Unit)?,
) {
    val pending = when {
        state.summary != null -> {
            null
        }

        state.mediaAccess == io.github.tomerar.keepclear.core.storage.media.MediaAccess.NONE -> {
            androidx.compose.ui.res.stringResource(
                io.github.tomerar.keepclear.core.i18n.R.string.home_card_needs_access,
            )
        }

        else -> {
            androidx.compose.ui.res.stringResource(io.github.tomerar.keepclear.core.i18n.R.string.home_card_counting)
        }
    }
    MoveScreen(
        summary = state.summary,
        // E7: only this screen reads the MOVE state, so progress doesn't recompose the others.
        state = moveFlow?.let { flow -> flow.collectAsStateWithLifecycle().value } ?: moveValue,
        now = LocalClock.current(),
        notificationsOff = notificationsOff,
        // Every action is forwarded (a field-by-field copy once dropped "Check backup").
        actions = moveActions.withOpenGroup(
            open = { onOpen(Screen.Group(it, io.github.tomerar.keepclear.core.model.Category.MOVE)) },
            openFreeTab = { onOpen(Screen.Home) },
        ),
        onBack = onBack,
        pending = pending,
        places = BackupPlaces(
            networkHost = settingsActions.networkHost,
            nextcloudHost = settingsActions.nextcloudHost,
            onSetUp = { onOpen(Screen.Settings) },
        ),
    )
}

/** E4: the ViewModel's group selections, for [GroupScreen]. */
class SelectionActions(
    val onSelect: (key: String, paths: Set<String>) -> Unit = { _, _ -> },
    val onSwipe: (key: String, decisions: List<SwipeDecision>?) -> Unit = { _, _ -> },
    /** PR H2b: the group's one-by-one session ended; forget the saved one. */
    val onSwipeEnd: (key: String) -> Unit = {},
)

@Composable
private fun CurrentScreen(
    state: HomeUiState,
    onOpen: (Screen) -> Unit,
    onBack: () -> Unit,
    home: @Composable () -> Unit,
    onRestore: (
        List<io.github.tomerar.keepclear.engine.trash.TrashEntry>,
        io.github.tomerar.keepclear.core.safety.Confirmation,
    ) -> Unit,
    onPurge: (
        List<io.github.tomerar.keepclear.engine.trash.TrashEntry>,
        io.github.tomerar.keepclear.core.safety.Confirmation,
    ) -> Unit,
    safeActions: SafeActions,
    moveValue: MoveUiState,
    moveActions: MoveActions,
    notificationsOff: Boolean,
    testMode: TestModeUi,
    settingsActions: SettingsActions,
    appActions: AppActions,
    appsActions: AppsActions,
    previewActions: PreviewActions,
    deviceCheck: DeviceCheckUi,
    nextcloud: NextcloudUi,
    selectionActions: SelectionActions?,
    moveFlow: kotlinx.coroutines.flow.StateFlow<MoveUiState>?,
    tabs: TabsUi,
    info: InfoUi,
    gallery: GalleryHost,
    downloadsActions: DownloadsActions,
    spaceActions: SpaceActions,
    fileGroups: FileGroupsHost,
    copies: CopiesHost,
    chosen: ChosenHost,
) {
    val summary = state.summary
    // PR H3: Help's and Settings' links open screens only; "Restore from a backup" is the Backup tab's own flow.
    val restoreFromBackup = {
        tabs.onSelectTab(Tab.BACKUP)
        moveActions.restore.onStart()
    }
    val current = state.screens.last()
    // Review PR C: a result belongs to the screen it came from (no stale Undo elsewhere).
    val result = state.cleanResult?.takeIf { it.origin == null || it.origin == current }
    when (val screen = current) {
        Screen.Home -> {
            home()
        }

        Screen.Backup -> {
            BackupTab(state, moveFlow, moveValue, notificationsOff, moveActions, settingsActions, onOpen, onBack = null)
        }

        is Screen.CategoryList -> {
            when {
                // F1b: the MOVE lane is the Backup tab; [Nav.open] goes there, this only keeps an old stack working.
                screen.category == io.github.tomerar.keepclear.core.model.Category.MOVE -> BackupTab(
                    state,
                    moveFlow,
                    moveValue,
                    notificationsOff,
                    moveActions,
                    settingsActions,
                    onOpen,
                    onBack = onBack,
                )

                summary == null -> home()

                screen.category == io.github.tomerar.keepclear.core.model.Category.SAFE -> SafeScreen(
                    summary = summary,
                    result = result,
                    trimResult = state.trimResult,
                    showExternalCacheClear = state.allFiles == true,
                    onClean = safeActions.onClean,
                    onUndo = safeActions.onUndo,
                    onTrim = safeActions.onTrim,
                    onClearExternalCaches = safeActions.onClearExternalCaches,
                    onOpenGroup = { onOpen(Screen.Group(it, screen.category)) },
                    onOpenTrash = safeActions.onOpenTrash,
                    onBack = onBack,
                    busy = state.busy,
                    onOneByOne = safeActions.onOneByOne,
                )

                else -> CategoryListScreen(
                    summary,
                    screen.category,
                    onOpenGroup = { ruleId ->
                        // SAFE-9: other apps' folders open the per-app screen, never a deletable grid.
                        onOpen(
                            if (ruleId == io.github.tomerar.keepclear.engine.classify.AppContent.RULE_ID) {
                                Screen.AppContent
                            } else {
                                Screen.Group(ruleId, screen.category)
                            },
                        )
                    },
                    onBack = onBack,
                    onBackUp = { onOpen(Screen.Backup) },
                    // G4a: the review lane's "Find similar photos" (user-started, read-only).
                    onFindSimilar = { onOpen(Screen.Gallery) }.takeIf {
                        screen.category == io.github.tomerar.keepclear.core.model.Category.REVIEW
                    },
                    onFindCopies = { onOpen(Screen.Copies) }.takeIf {
                        screen.category == io.github.tomerar.keepclear.core.model.Category.REVIEW
                    },
                )
            }
        }

        Screen.Space -> {
            SpaceScreen(state, spaceActions, onOpen, onBack)
        }

        // S8b: a group that was removed is never shown from an old state: the list is.
        Screen.FileGroups -> {
            FileGroupsScreen(fileGroups, onOpen, onBack)
        }

        is Screen.FileGroup -> {
            val group = fileGroups.ui.groups.firstOrNull { it.rule.id == screen.id }
            if (group == null) {
                FileGroupsScreen(fileGroups, onOpen, onBack)
            } else {
                FileGroupScreen(group, fileGroups, onOpen, onBack)
            }
        }

        is Screen.FileGroupForm -> {
            val rule = fileGroups.ui.groups.firstOrNull { it.rule.id == screen.id }?.rule
            // Never the empty form of a new group in place of one that isn't there.
            if (screen.id != null && rule == null) {
                FileGroupsScreen(fileGroups, onOpen, onBack)
            } else {
                FileGroupFormScreen(rule, fileGroups, onBack)
            }
        }

        Screen.Downloads -> {
            DownloadsScreen(
                state = state,
                actions = downloadsActions,
                selection = groupSelection(state, selectionActions, Downloads.key),
                onOpenFile = { onOpen(Screen.Preview(it.path, Downloads.LIST, it.item.category)) },
                onDelete = safeActions.onClean,
                onUndo = safeActions.onUndo,
                onOpenTrash = safeActions.onOpenTrash,
                result = result,
                onBack = onBack,
            )
        }

        Screen.ChosenFiles -> {
            ChosenFilesScreen(
                chosen.flow?.collectAsStateWithLifecycle()?.value ?: chosen.value,
                chosen.actions,
                onBack,
            )
        }

        Screen.Copies -> {
            CopiesScreen(
                ui = copies.flow?.collectAsStateWithLifecycle()?.value ?: copies.value,
                state = state,
                actions = copies.actions,
                onOpenFile = { onOpen(Screen.Preview(it.item.path, it.ruleId, it.category)) },
                onBack = onBack,
                onBackUp = { onOpen(Screen.Backup) },
                result = result,
                onUndo = safeActions.onUndo,
                onOpenTrash = safeActions.onOpenTrash,
                selection = groupSelection(state, selectionActions, CopiesHost.SELECTION),
            )
        }

        Screen.Gallery -> {
            val ui = gallery.flow?.collectAsStateWithLifecycle()?.value ?: gallery.value
            GalleryScreen(ui, galleryActions(gallery, onOpen), onOpenGroup = {
                onOpen(Screen.GalleryGroup(it))
            }, onBack)
        }

        is Screen.GalleryGroup -> {
            val ui = gallery.flow?.collectAsStateWithLifecycle()?.value ?: gallery.value
            // A group that is gone (kept this time, its photos no longer offered, or access changed) is never shown
            // from an old state: the list is.
            val group = ui.groups.firstOrNull { it.id == screen.id }
            val actions = galleryActions(gallery, onOpen)
            if (group == null) {
                GalleryScreen(ui, actions, onOpenGroup = { onOpen(Screen.GalleryGroup(it)) }, onBack)
            } else {
                GalleryGroupScreen(group, actions, onBack)
            }
        }

        is Screen.Group -> {
            // After deleting a whole group the rescan drops it; keep showing it (empty) while the result and its
            // Undo are there.
            val group = summary?.group(screen.ruleId, screen.category)
                ?: result?.let {
                    io.github.tomerar.keepclear.engine.classify.GroupSummary(
                        screen.ruleId,
                        screen.category,
                        io.github.tomerar.keepclear.engine.classify.Total(),
                        emptyList(),
                    )
                }
            if (group == null) {
                home()
            } else {
                val key = GroupKey.of(screen.ruleId, screen.category)
                GroupScreen(
                    group,
                    onOpenItem = { onOpen(Screen.Preview(it.item.path, screen.ruleId, screen.category)) },
                    onBack = onBack,
                    onDelete = safeActions.onClean,
                    result = result,
                    onUndo = safeActions.onUndo,
                    onOpenTrash = safeActions.onOpenTrash,
                    selection = groupSelection(state, selectionActions, key),
                )
            }
        }

        Screen.AppContent -> {
            val apps = summary?.groups(io.github.tomerar.keepclear.core.model.Category.REVIEW)
                ?.firstOrNull { it.ruleId == io.github.tomerar.keepclear.engine.classify.AppContent.RULE_ID }
                ?.items.orEmpty()
            AppContentScreen(io.github.tomerar.keepclear.engine.classify.AppContent.byApp(apps), appActions, onBack)
        }

        Screen.OneAppAtATime -> {
            OneAppAtATimeScreen(state.apps, state.perAppFreed, appActions, onBack)
        }

        Screen.Apps -> {
            AppsScreen(
                state.appsInfo,
                LocalClock.current(),
                appsActions,
                loading = !state.appsLoaded,
                onBack = onBack.takeIf { state.screens.size > 1 },
                links = AppsTabLinks(
                    onOneByOne = safeActions.onOneByOne,
                    // SAFE-9: other apps' own folders, when the scan found any.
                    onAppContent = summary?.groups(io.github.tomerar.keepclear.core.model.Category.REVIEW)
                        ?.any { it.ruleId == io.github.tomerar.keepclear.engine.classify.AppContent.RULE_ID }
                        ?.takeIf { it }
                        ?.let { { onOpen(Screen.AppContent) } },
                    clonedHidden = state.cloned.hidden,
                    onTrim = safeActions.onTrim,
                    trimResult = state.trimResult,
                    busy = state.busy,
                ),
            )
        }

        Screen.DeviceCheck -> {
            // Test builds only: a release build never shows it, even if asked to open it.
            if (deviceCheck.enabled) {
                DeviceCheckScreen(deviceCheck, onBack)
            } else {
                home()
            }
        }

        Screen.Nextcloud -> {
            NextcloudScreen(nextcloud, onBack)
        }

        Screen.Settings -> {
            SettingsScreen(
                testMode.on,
                testMode.turnOn,
                testMode.turnOff,
                onBack,
                settingsActions,
                nav = SettingsNav(
                    onHelp = { onOpen(Screen.Help) },
                    onHistory = { onOpen(Screen.History) },
                    onAbout = { onOpen(Screen.About) },
                    onTrash = tabs.onOpenTrash,
                    onRestoreFromBackup = restoreFromBackup,
                ),
            )
        }

        Screen.Help -> {
            HelpScreen(HelpTopics.all(info.foss), onOpenTopic = { onOpen(Screen.HelpTopic(it)) }, onBack = onBack)
        }

        is Screen.HelpTopic -> {
            val topic = HelpTopics.byId(screen.id, info.foss)
            if (topic == null) {
                HelpScreen(HelpTopics.all(info.foss), onOpenTopic = { onOpen(Screen.HelpTopic(it)) }, onBack = onBack)
            } else {
                HelpTopicScreen(
                    topic,
                    onLink = { link ->
                        when (link) {
                            HelpLink.TRASH -> tabs.onOpenTrash()
                            HelpLink.RESTORE_FROM_BACKUP -> restoreFromBackup()
                        }
                    },
                    onBack = onBack,
                    battery = moveActions.battery,
                )
            }
        }

        Screen.History -> {
            HistoryScreen(info.history, onBack)
        }

        Screen.About -> {
            AboutScreen(info.about, onBack)
        }

        Screen.Trash -> {
            val context = androidx.compose.ui.platform.LocalContext.current
            // F2: read once per visit; the note stays for this visit and is gone on the next one.
            val noteSeen = androidx.compose.runtime.remember { TrashNotes.uninstallNoteSeen(context) }
            TrashScreen(
                state.trash,
                onRestore,
                onPurge,
                onBack,
                onRestoreChanged = safeActions.onRestoreChanged,
                measured = state.measured?.takeIf { it.origin == Screen.Trash },
                busy = state.busy,
                onAndroidTrash = safeActions.onAndroidTrash,
                onRelease = safeActions.onRelease ?: onPurge,
                showUninstallNote = !noteSeen,
                onUninstallNoteShown = { TrashNotes.setUninstallNoteSeen(context) },
                // H1c: the empty trash's next step: an older photo may be in a backup.
                onRestoreFromBackup = {
                    onBack()
                    tabs.onSelectTab(Tab.BACKUP)
                    moveActions.restore.onStart()
                },
            )
        }

        is Screen.Preview -> {
            val item = state.previewed(screen)
            if (item == null) {
                home()
            } else {
                PreviewScreen(
                    item,
                    onBack,
                    previewActions,
                    downloads = state.downloads?.review?.find(screen.path)
                        ?.takeIf { screen.ruleId == Downloads.LIST }
                        ?.let { download ->
                            val selected = state.selections[Downloads.key].orEmpty()
                            DownloadsItem(
                                download,
                                downloadsActions,
                                selected = screen.path in selected,
                                onSelect = { selectionActions?.onSelect(Downloads.key, selected + screen.path) },
                            )
                        },
                )
            }
        }
    }
}

/** E4: the selection [key] as the ViewModel keeps it; null without one (tests keep it on the screen). */
private fun groupSelection(state: HomeUiState, actions: SelectionActions?, key: String): GroupSelection? =
    actions?.let { a ->
        GroupSelection(
            selected = state.selections[key].orEmpty(),
            onSelect = { a.onSelect(key, it) },
            swipe = state.swipes[key],
            onSwipe = { a.onSwipe(key, it) },
            saved = state.savedSwipes[key],
            onSwipeEnd = { a.onSwipeEnd(key) },
        )
    }

/** G4a: the gallery's actions, with a photo opening the existing preview and Back up opening the Backup tab. */
private fun galleryActions(gallery: GalleryHost, onOpen: (Screen) -> Unit): GalleryActions {
    val a = gallery.actions
    return GalleryActions(
        onStart = a.onStart,
        onStop = a.onStop,
        onContinue = a.onContinue,
        onAllowAccess = a.onAllowAccess,
        onCheckAccess = a.onCheckAccess,
        onKeepThisTime = a.onKeepThisTime,
        onDontOffer = a.onDontOffer,
        onBackUp = {
            a.onBackUp()
            onOpen(Screen.Backup)
        },
        onOpenPhoto = { item -> onOpen(Screen.Preview(item.item.path, item.ruleId, item.category)) },
    )
}

/** PR H3: what Help, "What KeepClear did" and About show. */
class InfoUi(
    val history: HistoryState = HistoryState(),
    val about: AboutUi = AboutUi(),
    /** The `play` build has no All files access; Help's access topic says what it asks for instead. */
    val foss: Boolean = BuildConfig.FLAVOR == "foss",
)

class SafeActions(
    val onClean: (
        List<io.github.tomerar.keepclear.engine.classify.ClassifiedItem>,
        io.github.tomerar.keepclear.core.safety.Confirmation,
    ) -> Unit = { _, _ -> },
    val onUndo: (CleanResult, io.github.tomerar.keepclear.core.safety.Confirmation) -> Unit = { _, _ -> },
    val onTrim: () -> Unit = {},
    val onClearExternalCaches: () -> Unit = {},
    val onOpenTrash: () -> Unit = {},
    /** Owner decision 1.2: put a changed trashed item into a separate folder, after a confirm. */
    val onRestoreChanged: (
        io.github.tomerar.keepclear.engine.trash.TrashEntry,
        io.github.tomerar.keepclear.core.safety.Confirmation,
    ) -> Unit = { _, _ -> },
    /** Owner decision 1.3: the user confirmed "this is the last copy" for the held-back items. */
    val onConfirmLastCopy: (io.github.tomerar.keepclear.core.safety.Confirmation) -> Unit = {},
    val onOneByOne: () -> Unit = {},
    /** M12: restore (true) or delete now (false) items in Android's trash. */
    val onAndroidTrash: (
        List<io.github.tomerar.keepclear.engine.scan.ScanItem>,
        Boolean,
        io.github.tomerar.keepclear.core.safety.Confirmation,
    ) -> Unit = { _, _, _ -> },
    val onDismissLastCopy: () -> Unit = {},
    /**
     * D6: "Release now/all": the backup copies are re-checked (size and SHA-256) right before the permanent delete;
     * null = plain purge (tests).
     */
    val onRelease: (
        (
            List<io.github.tomerar.keepclear.engine.trash.TrashEntry>,
            io.github.tomerar.keepclear.core.safety.Confirmation,
        ) -> Unit
    )? = null,
)

/**
 * Owner brief H4 item 3: a sub-screen (Settings, the Trash's search, the network forms …) moves up above the
 * keyboard. Edge-to-edge windows don't resize for it by themselves; the system bars' padding inside is then not
 * added again (the keyboard's inset covers the navigation bar's).
 */
@Composable
internal fun SubScreenFrame(content: @Composable () -> Unit) {
    androidx.compose.foundation.layout.Box(
        Modifier.fillMaxSize().imePadding().testTag(SUB_SCREEN_FRAME_TAG),
    ) { content() }
}

internal const val SUB_SCREEN_FRAME_TAG = "subScreenFrame"

/**
 * PR H5: after „לא להציע את זה שוב”, a short notice at the bottom says KeepClear won't suggest the file again, with
 * „חזרה” (cancels that rule only). It stays for the accessibility-recommended time ([NoticeBar]).
 */
@Composable
private fun KeepNotice(path: String, actions: PreviewActions) {
    Box(Modifier.fillMaxSize().navigationBarsPadding().imePadding(), contentAlignment = Alignment.BottomCenter) {
        Box(Modifier.widthIn(max = 560.dp).padding(16.dp)) {
            io.github.tomerar.keepclear.core.designsystem.component.NoticeBar(
                message = androidx.compose.ui.res.stringResource(
                    io.github.tomerar.keepclear.core.i18n.R.string.keep_notice,
                    io.github.tomerar.keepclear.core.common.Bidi.isolate(path.substringAfterLast('/')),
                ),
                actionText = androidx.compose.ui.res.stringResource(
                    io.github.tomerar.keepclear.core.i18n.R.string.notice_undo,
                ),
                onAction = { actions.onUndoKeep(path) },
                onDismiss = actions.onKeepNoticeDone,
                modifier = Modifier.testTag("keepNotice"),
                actionModifier = Modifier.testTag("keepNoticeUndo"),
            )
        }
    }
}
