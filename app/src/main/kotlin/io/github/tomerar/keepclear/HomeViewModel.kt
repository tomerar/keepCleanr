// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import android.app.Application
import android.os.StatFs
import android.os.storage.StorageManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.tomerar.keepclear.core.model.Category
import io.github.tomerar.keepclear.core.safety.ActionPlan
import io.github.tomerar.keepclear.core.safety.Confirmation
import io.github.tomerar.keepclear.core.safety.ExecutionReport
import io.github.tomerar.keepclear.core.safety.OpKind
import io.github.tomerar.keepclear.core.safety.OpResult
import io.github.tomerar.keepclear.core.safety.PlannedOp
import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.core.storage.media.MediaAccess
import io.github.tomerar.keepclear.core.storage.media.MediaBatch
import io.github.tomerar.keepclear.engine.classify.ClassificationSummary
import io.github.tomerar.keepclear.engine.classify.ClassifiedItem
import io.github.tomerar.keepclear.engine.classify.Classifier
import io.github.tomerar.keepclear.engine.classify.DownloadsReview
import io.github.tomerar.keepclear.engine.classify.KindChange
import io.github.tomerar.keepclear.engine.classify.KindHistory
import io.github.tomerar.keepclear.engine.classify.PhoneStorage
import io.github.tomerar.keepclear.engine.classify.SpaceGoal
import io.github.tomerar.keepclear.engine.classify.Total
import io.github.tomerar.keepclear.engine.enrich.CleanPlanner
import io.github.tomerar.keepclear.engine.enrich.Enrichment
import io.github.tomerar.keepclear.engine.enrich.Evidence
import io.github.tomerar.keepclear.engine.enrich.FactEnricher
import io.github.tomerar.keepclear.engine.scan.ScanEvent
import io.github.tomerar.keepclear.engine.scan.ScanItem
import io.github.tomerar.keepclear.engine.scan.Scanner
import io.github.tomerar.keepclear.engine.scan.SpaceMode
import io.github.tomerar.keepclear.engine.scan.inventory.RefreshReport
import io.github.tomerar.keepclear.engine.scan.inventory.ReviewDecision
import io.github.tomerar.keepclear.engine.trash.TrashEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/** Scan state shown on Home (SCAN-1/3, ONB-3/4, LOW-1/2). */
sealed interface ScanState {
    data object Idle : ScanState

    data class Running(val files: Int, val bytes: Long) : ScanState

    /** [at]: when it ended; null when that isn't known. */
    data class Done(val files: Int, val bytes: Long, val complete: Boolean, val at: Long? = null) : ScanState
}

data class HomeUiState(
    val totalBytes: Long = 0,
    val freeBytes: Long = 0,
    val mediaAccess: MediaAccess = MediaAccess.NONE,
    /** U7: the single media permissions behind [mediaAccess]; "partial" before and after can still be less. */
    val mediaGrants: Set<String> = emptySet(),
    /** null in the `play` flavor (no all-files access there, ADR 0005). */
    val allFiles: Boolean? = null,
    /** MSG-3: cloned-app storage that can be scanned, or that exists but is hidden from KeepClear. */
    val cloned: ClonedStorage = ClonedStorage(),
    /** M12b, ONB-6: granted WhatsApp folders (their real paths), scanned while All files access is off. */
    val grantedFolders: List<String> = emptyList(),
    /** ONB-6: the picked folder wasn't WhatsApp's; the guide offers to try again. */
    val wrongFolder: Boolean = false,
    val spaceMode: SpaceMode = SpaceMode.NORMAL,
    val scan: ScanState = ScanState.Idle,
    /** S11a: the user stopped the latest scan, so what is shown may miss files until another one ends. */
    val scanStopped: Boolean = false,
    /** S11a: nothing was measured or asked of Android yet; what is missing here isn't known to be missing. */
    val starting: Boolean = false,
    /** Classification of the last scan (M5: read-only browsing). */
    val summary: ClassificationSummary? = null,
    val trash: TrashUi = TrashUi(),
    val cleanResult: CleanResult? = null,
    /** Owner decision 1.3: items held back because they are the last copy of something in the trash. */
    val lastCopy: List<io.github.tomerar.keepclear.core.safety.PlannedOp>? = null,
    /** Bytes Android freed in the last cache trim (measured, SAFE-5). */
    val trimResult: Long? = null,
    /** Navigation stack of the shown [tab]; last is visible. */
    val screens: List<Screen> = listOf(Screen.Home),
    /** F1b: the main tab shown ([Nav]). */
    val tab: Tab = Tab.FREE,
    /** F1b: the stacks of the other tabs, as they were left (each tab keeps its own place). */
    val tabStacks: Map<Tab, List<Screen>> = emptyMap(),
    /** An action is running; buttons that start another one are disabled (review PR C). */
    val busy: Boolean = false,
    /** Free space measured before and after the last action that frees space (review PR C). */
    val measured: Measured? = null,
    /** M12: Android's own confirmation dialogs still to show, for items going to Android's trash. */
    val consent: MediaConsent? = null,
    /** SAFE-10: launchable apps, and the space measured after the user cleared one in Android's screen. */
    val apps: List<AppEntry> = emptyList(),
    val perAppFreed: Map<String, Long> = emptyMap(),
    /** M13: apps with sizes and last use; null without usage access (ONB-7). */
    val appsInfo: List<io.github.tomerar.keepclear.engine.classify.AppInfo>? = null,
    /** F2: false until the first load of [appsInfo] has finished, so "loading" is never shown as "no access". */
    val appsLoaded: Boolean = false,
    /**
     * E4: what the user selected in each group (by [GroupKey]), kept here and not in the screen's saved state: a
     * 10,000-path set in saved state crashes Android (TransactionTooLarge). A group's selection ends when its
     * screen is left with Back.
     */
    val selections: Map<String, Set<String>> = emptyMap(),
    /** E4, E11: the one-by-one review's decisions per group, by path; null while not reviewing one by one. */
    val swipes: Map<String, List<SwipeDecision>> = emptyMap(),
    /**
     * PR H2b: one-by-one sessions left before (also in an earlier run of the app), per group, as saved; the group
     * offers „להמשיך מאיפה שעצרתם” and drops decisions whose file changed ([SwipeSession.resume]).
     */
    val savedSwipes: Map<String, List<SwipeDecision>> = emptyMap(),
    /** PR H5: the file just kept with „לא להציע את זה שוב”, for the short notice with „חזרה”; null when none. */
    val keepNotice: String? = null,
    /** Maintenance S5: the downloads waiting for the user; null before a scan. */
    val downloads: DownloadsUi? = null,
    /** S12b: what changed by kind since an earlier scan; null before a scan. */
    val kindChange: KindChange? = null,
    val downloadsNotice: DownloadsNotice? = null,
    /** S8c: a screen of Android or another app couldn't be opened. */
    val screenMissing: Boolean = false,
    /** S8b: goes up when a reminder was set or taken back, so the groups look again. */
    val decisionsVersion: Int = 0,
    /** U1: when the phone was last read to the end, also in an earlier run of the app; null when never. */
    val lastCheckedAt: Long? = null,
    /** Maintenance S6: free space over time and the optional goal; null until it was read. */
    val space: SpaceUi? = null,
    /** Paths of the last scan that hold the same content; one of each group always stays (SAFETY-8). */
    val copyGroups: List<Set<String>> = emptyList(),
)

/** E4: the key of a group's selection. */
object GroupKey {
    fun of(ruleId: String, category: Category) = "$ruleId|${category.name}"
}

/**
 * M12: what Android must confirm, one dialog per [requests] entry, launched one at a time by the activity. Only
 * the ops of requests the user approved count as done.
 */
data class MediaConsent(
    val requests: List<io.github.tomerar.keepclear.core.safety.ConsentRequest>,
    val origin: Screen,
    val approved: List<PlannedOp> = emptyList(),
    val declined: Int = 0,
    val failed: Int = 0,
    /** E12: the id of the first request; each answered request moves it on, so every dialog has its own id. */
    val headId: Int = 0,
    /** E12: the id of the dialog Android shows right now; it is not shown again (rotation, theme, language). */
    val launchedId: Int? = null,
) {
    /** E12: the first request still has to be shown. */
    val needsLaunch: Boolean get() = requests.isNotEmpty() && launchedId != headId

    /** The user answered the first request (or it could not be shown: [couldNotShow]). */
    fun answer(approved: Boolean, couldNotShow: Boolean = false): MediaConsent {
        val head = requests.firstOrNull() ?: return this
        return copy(
            headId = headId + 1,
            launchedId = null,
            requests = requests.drop(1),
            approved = if (approved) this.approved + head.ops else this.approved,
            declined = declined + if (!approved && !couldNotShow) head.ops.size else 0,
            failed = failed + if (couldNotShow) head.ops.size else 0,
        )
    }

    fun result(): CleanResult {
        // Owner decision 2026-11-02: rows already in Android's trash were deleted for good, not moved to it.
        val forGood = approved.filter { it.kind == OpKind.DELETE_FOR_GOOD }
        return CleanResult(
            done = Total(approved.size, approved.sumOf { it.expectedSize }),
            skipped = declined,
            failed = failed,
            trashedPaths = emptyList(),
            origin = origin,
            androidTrash = approved.size > forGood.size,
            declined = approved.isEmpty() && failed == 0,
            deletedForGood = Total(forGood.size, forGood.sumOf { it.expectedSize }),
        )
    }
}

/**
 * Owner brief H2 item 6: Home right after a clean (optimistic update): the [result] on top, the [cleaned] items out
 * of every total at once (the next scan confirms it), and the hero's free space as just measured ([nowFree], StatFs).
 * In test mode nothing was cleaned, so nothing leaves the totals.
 */
internal fun HomeUiState.afterClean(result: CleanResult, cleaned: Set<String>, nowFree: Long?): HomeUiState = copy(
    cleanResult = result,
    summary = if (result.simulated) summary else summary?.without(cleaned),
    downloads = downloads?.let { d -> if (result.simulated) d else d.copy(review = d.review.without(cleaned)) },
    freeBytes = nowFree?.takeIf { it > 0 } ?: freeBytes,
    busy = false,
)

/** "Freed 7.9 GB · now 24.7 GB free (was 16.8 GB)", shown on the screen the action came from. */
data class Measured(val freed: Long, val nowFree: Long, val wasFree: Long, val origin: Screen)

/**
 * The phone's free space now, as the clean result measures it (StatFs on KeepClear's own folder, review PR C). Also
 * the free result after a backup (owner brief H1 item 7). Reads storage: never on the main thread.
 */
internal fun phoneFreeBytes(
    context: android.content.Context,
): Long = StatFs(context.filesDir.absolutePath).availableBytes

/** Simple in-memory navigation (no navigation library needed yet). */
sealed interface Screen {
    /** The "Free up space" tab. */
    data object Home : Screen

    /** F1b: the "Backup" tab: move memories, restore (also without a scan), backup places, history. */
    data object Backup : Screen

    data class CategoryList(val category: Category) : Screen

    /** Maintenance S6: free space over time, and the goal. */
    data object Space : Screen

    /** Maintenance S8b: the user's own groups, one of them, and the form (null: a new one). */
    data object FileGroups : Screen

    data class FileGroup(val id: String) : Screen

    data class FileGroupForm(val id: String?) : Screen

    /** Maintenance S5, S11b: the download folders in one list: what is new, everything, and what was put off. */
    data object Downloads : Screen

    /** S13a: files the user picks in Android's own picker. */
    data object ChosenFiles : Screen

    data class Group(val ruleId: String, val category: Category) : Screen

    data class Preview(val path: String, val ruleId: String, val category: Category) : Screen

    data object Trash : Screen

    data object Settings : Screen

    /** SAFE-9: other apps' own folders, per app. */
    data object AppContent : Screen

    /** SAFE-10: clear one app at a time. */
    data object OneAppAtATime : Screen

    /** M13: apps by size and last use; the "Apps" tab. */
    data object Apps : Screen

    /** Test builds only: Settings › Advanced › Device check (read-only). */
    data object DeviceCheck : Screen

    /** M17b: Settings › Advanced › Back up to Nextcloud. */
    data object Nextcloud : Screen

    /** PR H3: the offline Help (from Settings and the top bar's "?"). */
    data object Help : Screen

    /** PR H3: one Help topic ([HelpTopics]). */
    data class HelpTopic(val id: String) : Screen

    /** PR H3: "What KeepClear did". */
    data object History : Screen

    /** PR H3: About (version, source, privacy, translations, licences). */
    data object About : Screen

    /** G4a: "Find similar photos" (opened from the review lane; read-only). */
    data object Gallery : Screen

    /** S10c: "Find exact copies" (opened from the review lane). */
    data object Copies : Screen

    /** G4a: one similar group side by side ([GalleryGroupUi.id]). */
    data class GalleryGroup(val id: String) : Screen
}

class HomeViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as KeepClearApplication
    private val _state = MutableStateFlow(HomeUiState(starting = true))
    val state: StateFlow<HomeUiState> = _state
    internal var scanJob: Job? = null
        private set

    /** E13: the user cancelled the scan; it stays cancelled (also on resume) until they start one again. */
    private var scanCancelled = false

    init {
        // E-G20 (C237): while a clean, trash, restore or empty runs here, a gallery comparison can't start or continue.
        viewModelScope.launch {
            _state.map { it.busy }.distinctUntilChanged().collect { app.homeFileAction = it }
        }
        // E3: a free, check or restore ended in the foreground service: free space, trash and scan are new.
        viewModelScope.launch {
            app.moveController.finished.drop(1).collect {
                refreshNow()
                loadTrash()
                scan()
            }
        }
    }

    /** CLS-7: the user's kept and always-junk choices apply to every classification. */
    private suspend fun classifier(): Classifier = homeClassifier(app)

    /** The last scan's items, so a choice can be applied without scanning again. */
    private var lastItems: List<ScanItem> = emptyList()

    /** CLS-7 "This is important to me". */
    fun keep(path: String) {
        if (app.userChoices.keep(path)) {
            // PR H5: a short notice says it was done, with „חזרה” (only the rule changes, never a file).
            _state.update { it.copy(keepNotice = path) }
            reclassify()
        }
    }

    /** PR H5: „חזרה” on the keep notice: the rule just made is cancelled again; no file is touched. */
    fun undoKeep(path: String) {
        _state.update { it.copy(keepNotice = null) }
        removeKept(path)
    }

    /** PR H5: the keep notice timed out or was closed. */
    fun dismissKeepNotice() {
        _state.update { it.copy(keepNotice = null) }
    }

    /** CLS-7 "Always treat this folder as junk". */
    fun alwaysJunk(folder: String) {
        if (app.userChoices.alwaysJunk(folder)) reclassify()
    }

    fun removeKept(path: String) {
        app.userChoices.removeKept(path)
        reclassify()
    }

    fun removeJunk(folder: String) {
        app.userChoices.removeJunk(folder)
        reclassify()
    }

    private fun reclassify() {
        val items = lastItems
        if (items.isNotEmpty()) viewModelScope.launch { classify(items) }
    }

    /** SAFE-10: the app whose info screen the user opened, and the free space just before. */
    private var appInfoOpened: Pair<String, Long>? = null

    /** SAFE-10: the user is about to open Android's app-info screen for [pkg]. */
    fun openingAppInfo(pkg: String) {
        measuring = viewModelScope.launch { appInfoOpened = pkg to freeNow() }
    }

    private var measuring: Job? = null

    /** S8c: Android's screen didn't open, so what becomes free later has nothing to do with that app. */
    fun appInfoNotOpened() {
        measuring?.cancel()
        appInfoOpened = null
    }

    fun setApps(apps: List<AppEntry>) = _state.update { it.copy(apps = apps) }

    fun setAppsInfo(apps: List<io.github.tomerar.keepclear.engine.classify.AppInfo>?) =
        _state.update { it.copy(appsInfo = apps, appsLoaded = true) }

    /** Called on every resume: permissions and free space can change outside the app. */
    fun refresh() {
        viewModelScope.launch { refreshNow() }
    }

    /** What [refresh] measures; read off the main thread (E1: it reads storage). */
    private class Probe(
        val total: Long,
        val free: Long,
        val media: MediaAccess,
        val grants: Set<String>,
        val allFiles: Boolean?,
        val granted: List<String>,
        val cloned: ClonedStorage,
        val lastChecked: Long?,
        val space: SpaceUi,
    )

    private suspend fun probe(): Probe = withContext(Dispatchers.IO) {
        val stat = StatFs(app.filesDir.absolutePath)
        app.refreshGrantedFolders()
        val allFiles = if (BuildConfig.FLAVOR == "foss") MediaAccess.hasAllFiles() else null
        val now = System.currentTimeMillis()
        val zone = java.time.ZoneId.systemDefault()
        Probe(
            total = stat.totalBytes,
            free = stat.availableBytes,
            media = MediaAccess.current(app),
            grants = MediaAccess.granted(app),
            allFiles = allFiles,
            granted = app.grantedFolders.keys.sorted(),
            cloned = ClonedApps.probe(
                allFiles = allFiles == true,
                exists = { java.io.File(it).exists() },
                canList = { java.io.File(it).list() != null },
            ),
            lastChecked = app.maintenancePrefs.lastCheckedAt,
            space = SpaceUi.of(
                app.spaceStore.record(stat.availableBytes, stat.totalBytes, now, zone),
                app.maintenancePrefs.goalBytes,
                now,
                zone,
            ),
        )
    }

    private suspend fun refreshNow() {
        val p = probe()
        appInfoOpened?.let { (pkg, before) ->
            // Measured, never estimated (SAFE-10).
            _state.update { it.copy(perAppFreed = it.perAppFreed + (pkg to (p.free - before).coerceAtLeast(0))) }
            appInfoOpened = null
        }
        val before = _state.value
        _state.update {
            it.copy(
                grantedFolders = p.granted,
                totalBytes = p.total,
                freeBytes = p.free,
                mediaAccess = p.media,
                mediaGrants = p.grants,
                allFiles = p.allFiles,
                spaceMode = SpaceMode.of(p.free),
                cloned = p.cloned,
                lastCheckedAt = p.lastChecked,
                space = p.space,
                starting = false,
            )
        }
        // U7: names and selections found with wider access are never shown after it is taken back.
        if (AccessChange.reduced(before, _state.value) || selectionChanged()) hideResults()
        // A reminder that is due comes back without a scan.
        if (Downloads.isDue(_state.value.downloads, System.currentTimeMillis())) recomputeDownloads()
        val after = _state.value
        val gainedAccess = before.mediaAccess != after.mediaAccess || before.allFiles != after.allFiles ||
            before.mediaGrants != after.mediaGrants ||
            before.cloned.readable != after.cloned.readable ||
            before.grantedFolders != after.grantedFolders
        // E13: a scan the user cancelled is not started again by coming back to KeepClear.
        if (after.canScan && !scanCancelled && (after.scan == ScanState.Idle || gainedAccess)) scan()
        if (after.allFiles == true || after.grantedFolders.isNotEmpty()) loadTrash()
    }

    /**
     * "Selected photos": the user changed the selection since the shown result was made (no permission changes). When
     * it can't be compared, because MediaStore didn't answer then or now, the phone is read again to be sure.
     */
    private suspend fun selectionChanged(): Boolean {
        val s = _state.value
        if (!onlySelected(s) || s.scan !is ScanState.Done) return false
        val now = SelectedPhotos.visible(app.mediaCatalog)
        return now == null || now != selectedShown
    }

    /** U7: forgets everything the last scan found; a scan or classification still running can't bring it back. */
    private fun hideResults() {
        scanJob?.cancel()
        classifyRuns.start()
        lastItems = emptyList()
        evidence = emptyMap()
        lastRefresh = null
        _state.update { AccessChange.hideResults(it) }
        viewModelScope.launch(Dispatchers.IO) { runCatching { WeeklySummary.forget(app) } }
    }

    /**
     * How the refresh behind the shown result ended, whether it read everything, and when. Sorting its files again
     * later, after a decision, is not another look at the phone: what is measured or counted keeps this time.
     */
    private data class LastLook(val report: RefreshReport?, val complete: Boolean, val at: Long)

    private var lastRefresh: LastLook? = null

    fun scan() {
        scanCancelled = false
        scanJob?.cancel()
        // S11a: it says so at once, also while it waits for a background look to end.
        _state.update { it.copy(scan = ScanState.Running(0, 0), scanStopped = false) }
        val s = _state.value
        // M12b: without All files access, granted folders (WhatsApp's) are walked at their real paths.
        val persist = s.spaceMode.persistScanResults
        scanJob = viewModelScope.launch {
            // S7, S9: the user's own scan goes first. A background look ends here, saving nothing, and none starts
            // before this is over.
            app.refreshTurn.scan { scanNow(s, persist) }
        }
    }

    private suspend fun scanNow(s: HomeUiState, persist: Boolean) {
        // D5: never the backup drives or KeepClear's backup folders.
        val excluded = backupScanExclusions(app)
        val roots =
            ScanRoots.of(s.allFiles == true, app.volumeRoots(), s.cloned.readable, s.grantedFolders, excluded)
        val selected = if (onlySelected(s)) SelectedPhotos.visible(app.mediaCatalog) else null
        // LOW-3/LOW-4: a database write failure (e.g. disk full) never stops the refresh; it goes on in memory and
        // the result is shown as incomplete. What is shown always comes from what was read, never from the store.
        val runItems = mutableListOf<ScanItem>()
        var report: RefreshReport? = null
        val started = android.os.SystemClock.elapsedRealtime()
        // E1: the reading itself runs off the main thread; only its events arrive here.
        homeRefresher(app, excluded, persist).refresh(roots).flowOn(Dispatchers.IO).collect { event ->
            when (event) {
                is ScanEvent.Batch -> {
                    runItems += event.items
                }

                is ScanEvent.Progress -> {
                    _state.update { it.copy(scan = ScanState.Running(event.files, event.bytes)) }
                }

                is ScanEvent.Refreshed -> {
                    report = event.report
                    val millis = android.os.SystemClock.elapsedRealtime() - started
                    android.util.Log.i("KeepClear-Refresh", RefreshLog.line(event.report, millis))
                }

                is ScanEvent.Done -> {
                    // E13: a cancelled scan never reports itself as done.
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    if (report?.outcome == RefreshReport.Outcome.ACCESS_CHANGED) {
                        startOver()
                    } else {
                        accessRestarts = 0
                        selectedShown = selected
                        val at = System.currentTimeMillis()
                        _state.update { it.copy(scan = ScanState.Done(event.files, event.bytes, event.complete, at)) }
                        lastRefresh = LastLook(report, event.complete, at)
                        if (report?.outcome == RefreshReport.Outcome.PUBLISHED) published(event.complete)
                        classify(runItems)
                    }
                }

                is ScanEvent.MediaUnavailable, is ScanEvent.Unreadable, is ScanEvent.VolumeLost,
                is ScanEvent.RootWalked,
                -> {
                    // Listed per directory from M5 on; the summary only needs counts, and Done says "incomplete".
                }
            }
        }
    }

    /** A refresh was saved: what the old index knew is in the inventory now, and the phone is known as of today. */
    private suspend fun published(complete: Boolean) {
        val now = System.currentTimeMillis()
        withContext(Dispatchers.IO) {
            runCatching { app.retireScanIndex() }
            runCatching { app.reviewDecisions.forgetOld(now - DECISIONS_KEPT) }
            if (complete) runCatching { app.maintenancePrefs.lastCheckedAt = now }
        }
        if (complete) _state.update { it.copy(lastCheckedAt = now) }
    }

    /** Android 14+ "Selected photos", without All files access (which shows everything anyway). */
    private fun onlySelected(s: HomeUiState) = s.mediaAccess == MediaAccess.PARTIAL && s.allFiles != true

    /** The photos KeepClear was allowed to see when the shown result was made; null when that isn't known. */
    private var selectedShown: Map<String, Set<Long>>? = null

    /** Refreshes in a row that ended because access changed meanwhile. */
    private var accessRestarts = 0

    /**
     * What KeepClear may read changed while it was reading (T05): nothing of it may be shown. Look again with the
     * access there is now, but not for ever when it keeps changing; the next return to KeepClear looks again anyway.
     */
    private fun startOver() {
        classifyRuns.start()
        lastItems = emptyList()
        evidence = emptyMap()
        lastRefresh = null
        _state.update { AccessChange.hideResults(it) }
        if (accessRestarts++ < MAX_ACCESS_RESTARTS) refresh()
    }

    /** Why each redundant item is redundant (H2); goes into the plan so the executor can re-check it. */
    private var evidence: Map<String, Evidence> = emptyMap()

    /** PR #27 review: a classification started earlier must never overwrite a newer one's result. */
    private val classifyRuns = LatestRun()

    private suspend fun classify(items: List<ScanItem>) {
        lastItems = items
        val run = classifyRuns.start()
        val classifier = classifier()
        val (summary, ev) = withContext(Dispatchers.Default) {
            classifyRun(app.localGateway, classifier, items, System.currentTimeMillis(), app.hashCache)
        }
        val downloads = downloadsOf(summary)
        val change = kindChangeOf(summary)
        if (!classifyRuns.isLatest(run)) return
        // U7: nothing may suspend between this check and showing the result, or access taken back meanwhile is missed.
        evidence = ev
        // M12: what is in Android's own trash right now (MediaStore IS_TRASHED), for the Trash screen.
        val androidTrash = items.filter { it.isTrashed && it.ref is KPath.Media }
        _state.update {
            val next = it.copy(
                summary = summary,
                copyGroups = CleanPlanner.copies(ev).values.toList(),
                trash = it.trash.copy(android = androidTrash),
                downloads = downloads,
                kindChange = change,
                selections = SelectionVersions.stillSame(it.selections, it.summary, summary),
            )
            Downloads.closeGoneFile(next)
        }
        // SET-3: the reminder can say how much is ready to clean without scanning in the background.
        withContext(Dispatchers.IO) {
            runCatching { app.reminderPrefs.lastJunkBytes = summary.phoneTotal(Category.SAFE).bytes }
        }
        rememberWaiting(downloads)
    }

    /** S5: what of [summary] waits in Downloads. Without the saved evidence nothing is called new. */
    private suspend fun downloadsOf(summary: ClassificationSummary): DownloadsUi = withContext(Dispatchers.IO) {
        val saved = savedOrNull { app.inventory.ledger() to app.reviewDecisions.all() }
        val report = lastRefresh?.report
        val complete = lastRefresh?.complete == true
        DownloadsUi(
            DownloadsReview.of(
                summary,
                saved?.first.orEmpty(),
                saved?.second.orEmpty(),
                System.currentTimeMillis(),
            ),
            upToDate = saved != null && Downloads.upToDate(report?.outcome, complete),
            firstLook = report?.startedBaseline == true,
            decisions = saved?.second.orEmpty(),
        )
    }

    /**
     * S12b: what the shown files take by kind against an earlier day. Only a scan that read everything is kept as a
     * day's number, and with "Selected photos" none is: the selection can change without a sign.
     */
    private suspend fun kindChangeOf(summary: ClassificationSummary): KindChange? {
        val (report, complete, at) = lastRefresh ?: return null
        val scope = report?.scope ?: return null
        if (scope == InventoryAccess.of(MediaAccess.PARTIAL, allFiles = false).tag) return KindChange.OnlyChosen
        val s = _state.value
        return withContext(Dispatchers.Default) {
            val seen = s.cloned.readable + s.grantedFolders + backupScanExclusions(app).filter(PhoneStorage::contains)
            val access = KindHistory.sign((listOf(scope) + seen.sorted()).joinToString("\n"))
            val days = if (complete) {
                app.kindStore.record(KindHistory.totals(summary), access, at, java.time.ZoneId.systemDefault())
            } else {
                app.kindStore.load()
            }
            KindHistory.change(days, access)
        }
    }

    /** S7: counts for the weekly summary; of a scan that didn't finish there is nothing to say. */
    private suspend fun rememberWaiting(downloads: DownloadsUi) {
        if (!downloads.upToDate) return
        // The access it was read with, not the one there is by now.
        val look = lastRefresh ?: return
        val scope = look.report?.scope ?: return
        withContext(Dispatchers.IO) {
            runCatching { WeeklySummary.remember(app, WaitingFacts.of(downloads.review, scope, look.at)) }
        }
    }

    /** Works the download lists out again for the summary shown at the end, not for one replaced meanwhile. */
    private suspend fun recomputeDownloads() {
        while (true) {
            val summary = _state.value.summary ?: return
            val downloads = downloadsOf(summary)
            if (_state.value.summary !== summary) continue
            _state.update {
                Downloads.closeGoneFile(
                    it.copy(downloads = downloads, decisionsVersion = it.decisionsVersion + 1),
                )
            }
            rememberWaiting(downloads)
            return
        }
    }

    /** LOW-4: a full disk makes Room throw; null then, never a crash. */
    private suspend fun <T> savedOrNull(block: suspend () -> T): T? = try {
        withContext(Dispatchers.IO) { block() }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        android.util.Log.w("KeepClear-Downloads", "not saved or read: ${e.javaClass.simpleName}")
        null
    }

    /** S6: the user's goal in bytes, or none. Only what Home says changes; nothing is selected or cleaned for it. */
    fun setGoal(bytes: Long?) {
        if (bytes != null && !SpaceGoal.isValid(bytes, _state.value.totalBytes)) return
        viewModelScope.launch {
            withContext(Dispatchers.IO) { runCatching { app.maintenancePrefs.goalBytes = bytes } }
            showSpace()
        }
    }

    /** S6: forgets the daily measurements (not the goal, and not what KeepClear did), and starts again from today. */
    fun clearSpaceHistory() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                app.spaceStore.clear()
                app.kindStore.clear()
            }
            refreshNow()
            _state.value.summary?.let { summary ->
                val change = kindChangeOf(summary)
                _state.update { if (it.summary === summary) it.copy(kindChange = change) else it }
            }
        }
    }

    private suspend fun showSpace() {
        val space = withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            SpaceUi.of(app.spaceStore.load(), app.maintenancePrefs.goalBytes, now, java.time.ZoneId.systemDefault())
        }
        _state.update { it.copy(space = space) }
    }

    /** S5: "Keep this version" of the downloads at [paths]. A note of KeepClear's own; no file is touched. */
    fun keepDownloads(paths: Set<String>) = decide(paths, ReviewDecision.Kind.KEEP, null)

    /** S5: "Remind me later": the downloads at [paths] come back to the list at [dueAt]. */
    fun laterDownloads(paths: Set<String>, dueAt: Long) = decide(paths, ReviewDecision.Kind.LATER, dueAt)

    private fun decide(paths: Set<String>, kind: ReviewDecision.Kind, dueAt: Long?) {
        // For the version on the screen: if the file was replaced meanwhile, the decision doesn't cover the new one.
        val all = _state.value.downloads?.review?.all ?: return
        decide(all.filter { it.selectable && it.entry != null }.map { it.item }, paths, kind, dueAt)
    }

    /** S8b: "Remind me later" for a file of one of the user's groups: the same note as in Downloads. */
    fun remindLater(path: String, dueAt: Long) {
        val items = _state.value.summary?.groups.orEmpty().flatMap { it.items }
        decide(items, setOf(path), ReviewDecision.Kind.LATER, dueAt)
    }

    /** S8b: "Remove the reminder". What the file had before comes back with „חזרה”. */
    fun forgetReminder(path: String) = forget(path, setOf(ReviewDecision.Kind.LATER))

    /** S11b: takes back whatever was decided about the download at [path]; also with „חזרה”. */
    fun forgetDecision(path: String) = forget(path, ReviewDecision.Kind.entries.toSet())

    private fun forget(path: String, kinds: Set<ReviewDecision.Kind>) {
        viewModelScope.launch {
            val before = savedOrNull {
                val had = app.reviewDecisions.all()[path]?.takeIf { it.kind in kinds }
                if (had != null) app.reviewDecisions.remove(listOf(path))
                mapOf(path to had)
            }
            val kind = when {
                before == null -> DownloadsNotice.Kind.NOT_SAVED
                before[path]?.kind == ReviewDecision.Kind.KEEP -> DownloadsNotice.Kind.NO_DECISION
                else -> DownloadsNotice.Kind.NO_REMINDER
            }
            _state.update { it.copy(downloadsNotice = DownloadsNotice(kind, before.orEmpty())) }
            recomputeDownloads()
        }
    }

    private fun decide(shown: List<ClassifiedItem>, paths: Set<String>, kind: ReviewDecision.Kind, dueAt: Long?) {
        val items = shown.filter { it.item.path in paths }
        val decisions = Downloads.decisions(items, kind, System.currentTimeMillis(), dueAt)
        if (decisions.isEmpty()) return
        viewModelScope.launch {
            val before = savedOrNull {
                val all = app.reviewDecisions.all()
                app.reviewDecisions.put(decisions)
                decisions.associate { it.path to all[it.path] }
            }
            if (before == null) {
                _state.update { it.copy(downloadsNotice = DownloadsNotice(DownloadsNotice.Kind.NOT_SAVED)) }
                return@launch
            }
            val noticeKind = when (kind) {
                ReviewDecision.Kind.KEEP -> DownloadsNotice.Kind.KEPT
                ReviewDecision.Kind.LATER -> DownloadsNotice.Kind.LATER
            }
            _state.update { s ->
                s.copy(
                    downloadsNotice = DownloadsNotice(noticeKind, before, dueAt),
                    selections = s.selections.mapValues { it.value - before.keys }.filterValues { it.isNotEmpty() },
                )
            }
            recomputeDownloads()
        }
    }

    /** „חזרה” on the notice: every file gets back the decision it had before, or none. */
    fun undoDownloads(notice: DownloadsNotice) {
        _state.update { it.copy(downloadsNotice = null) }
        viewModelScope.launch {
            val done = savedOrNull { app.reviewDecisions.restore(notice.before) }
            if (done == null) {
                _state.update { it.copy(downloadsNotice = DownloadsNotice(DownloadsNotice.Kind.NOT_SAVED)) }
            }
            recomputeDownloads()
        }
    }

    /** S8c: [opened] is false when the phone doesn't have the screen that was asked for. */
    fun screenOpened(opened: Boolean) = _state.update { it.copy(screenMissing = !opened) }

    fun dismissDownloadsNotice() = _state.update { it.copy(downloadsNotice = null) }

    @Volatile private var trashRecovered = false

    /** E5: the newest trash load; a newer one replaces it (latest wins). */
    private var trashLoad: Job? = null

    /**
     * E5: what each trash entry needs a file check for (where it would go back, whether it changed in the trash),
     * worked out once per entry and kept until the next trash action, so coming back to KeepClear doesn't check
     * thousands of files again. Restoring re-checks every item anyway (content check, executor).
     */
    private val trashDetails = java.util.concurrent.ConcurrentHashMap<String, TrashDetail>()

    private class TrashDetail(val restoreTo: String?, val changed: Boolean)

    /**
     * Loads the trash; on the first call per process also recovers it (E-DEL-8/9). E5: off the main thread, one load
     * at a time (a newer call replaces an older one), no file check of entries already known.
     */
    fun loadTrash() {
        trashLoad?.cancel()
        trashLoad = viewModelScope.launch {
            // D6: a full disk makes Room throw (SQLiteFullException). The Trash then keeps what it showed; never a crash.
            try {
                val loaded = withContext(Dispatchers.IO) { loadTrashNow() }
                _state.update {
                    it.copy(
                        trash = loaded.copy(android = it.trash.android, releaseHeldBack = it.trash.releaseHeldBack),
                    )
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("KeepClear-Trash", "trash not loaded: ${e.javaClass.simpleName}")
            }
        }
    }

    private suspend fun loadTrashNow(): TrashUi {
        val manager = app.trashManager
        if (!trashRecovered) {
            manager.recover()
            app.purgeExpiredAndRecord()
            trashRecovered = true
        }
        val entries = manager.entries().sortedByDescending { it.deletedAt }
        val details = HashMap<String, TrashDetail>(entries.size * 2)
        for (e in entries) {
            details[e.id] = trashDetails.getOrPut(e.id) {
                val dest = manager.restoreDestination(e)
                TrashDetail(dest.takeIf { it != e.originalPath }, manager.isChanged(e))
            }
        }
        trashDetails.keys.retainAll(details.keys)
        val destinations = details.mapNotNull { (id, d) -> d.restoreTo?.let { id to it } }.toMap()
        // H1: "Release now" only where the MOVE record says the copy passed the second, uncached check.
        val confirmed = app.moveController.store.let { store ->
            store.jobs().flatMap { store.files(it.id) }
                .filter { it.state == io.github.tomerar.keepclear.engine.move.MoveFileState.VERIFIED }
                .filter { it.confirmedAt != null }
                .map { it.sourcePath }
                .toSet()
        }
        val releasable = entries.filter { it.verifiedCopy != null && it.originalPath in confirmed }.map { it.id }
        // Owner decision 1.2: a size check here (cheap); the content check runs when restoring.
        val changed = details.filterValues { it.changed }.keys + changedFound
        return TrashUi(entries, destinations, releasable.toSet(), changed)
    }

    /**
     * Restore or permanently delete trash entries through the executor. [confirmation] is the user's tap in the
     * Trash UI, made from the entries' original paths (review PR B).
     */
    fun restore(entries: List<TrashEntry>, confirmation: Confirmation) {
        if (_state.value.busy) return
        val origin = currentScreen()
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            // Owner decision 1.2: a changed item is never put back in place; it is marked and offered separately.
            // E1: the content check reads whole files, never on the main thread.
            val changed = withContext(Dispatchers.IO) {
                entries.filter { app.trashManager.isChanged(it, fullCheck = true) }
            }
            changedFound += changed.map { it.id }
            val changedIds = changed.map { it.id }.toSet()
            runTrashPlanNow(entries.filter { it.id !in changedIds }, OpKind.RESTORE, confirmation, origin)
        }
    }

    /** Ids found changed while restoring (content check), kept so the Trash keeps showing them. */
    private val changedFound = mutableSetOf<String>()

    /** M12: put items back from Android's trash, or delete them now; Android confirms each request. */
    fun androidTrash(items: List<ScanItem>, restore: Boolean, confirmation: Confirmation) {
        if (items.isEmpty() || _state.value.busy) return
        val origin = currentScreen()
        val kind = if (restore) OpKind.RESTORE else OpKind.PURGE
        viewModelScope.launch {
            val ops = items.map {
                PlannedOp(it.ref, it.path, kind, false, it.size, it.mtimeMillis, null, shownAs = it.path)
            }
            val plan = ActionPlan(UUID.randomUUID().toString(), ops, kind.name).confirm(confirmation, app.sessionId)
            val report = withContext(Dispatchers.IO) { app.executor().run(plan) } as? ExecutionReport.Ran
                ?: return@launch
            if (report.consent.isNotEmpty()) {
                _state.update { it.copy(consent = MediaConsent(report.consent, origin)) }
            }
        }
    }

    /** Owner decision 1.2: restore a changed item into `KeepClear/Restored-changed/` (user confirmed). */
    fun restoreChanged(entry: TrashEntry, confirmation: Confirmation) =
        runTrashPlan(listOf(entry), OpKind.RESTORE_CHANGED, confirmation)

    /** Duplicate-group sizes of the plan the held-back items came from (SAFETY-8 still applies to them). */
    private var lastCopyGroupSizes: Map<String, Int> = emptyMap()

    /** Owner decision 1.3: the user confirmed these are the last copies; trash them. */
    fun confirmLastCopies(confirmation: Confirmation) {
        val ops = _state.value.lastCopy ?: return
        _state.update { it.copy(lastCopy = null) }
        viewModelScope.launch {
            val plan = lastCopyPlan(UUID.randomUUID().toString(), ops, lastCopyGroupSizes)
                .confirm(confirmation, app.sessionId)
            val report = withContext(Dispatchers.IO) { app.executor().run(plan) }
            (report as? ExecutionReport.Ran)?.let { ran ->
                app.recordHistory(HistoryEvents.fromOps(ran.done.map { it.op }, System.currentTimeMillis()))
            }
            if (report is ExecutionReport.Rejected) {
                _state.update {
                    it.copy(
                        cleanResult = CleanResult(Total(), skipped = 0, failed = ops.size, trashedPaths = emptyList()),
                    )
                }
            }
            trashDetails.clear()
            loadTrash()
            scan()
        }
    }

    fun dismissLastCopies() = _state.update { it.copy(lastCopy = null) }

    fun purge(entries: List<TrashEntry>, confirmation: Confirmation) = runTrashPlan(entries, OpKind.PURGE, confirmation)

    /**
     * D6: "Release now/all". Right before the permanent delete, every backup copy is re-checked on its backup place
     * (size and SHA-256 read back now, C52). Only originals whose copy is intact are purged; the others stay in the
     * trash and the Trash says how many.
     */
    fun release(entries: List<TrashEntry>, confirmation: Confirmation) {
        if (entries.isEmpty() || _state.value.busy) return
        _state.update { it.copy(busy = true, trash = it.trash.copy(releaseHeldBack = 0)) }
        viewModelScope.launch {
            val intact = try {
                withContext(Dispatchers.IO) { intactCopies(entries.filter { it.verifiedCopy != null }) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("KeepClear-Trash", "release check failed: ${e.javaClass.simpleName}")
                emptySet()
            }
            // PR #43 review: the check is keyed by the trashed content itself; no recorded SHA-256 → not released.
            val (go, keep) = entries.partition { e -> releaseKey(e)?.let { it in intact } == true }
            _state.update { it.copy(busy = false, trash = it.trash.copy(releaseHeldBack = keep.size)) }
            if (go.isNotEmpty()) runTrashPlan(go, OpKind.PURGE, confirmation)
        }
    }

    private fun releaseKey(e: TrashEntry) = e.sha256?.takeIf { e.verifiedCopy != null }?.let {
        io.github.tomerar.keepclear.engine.move.ReleaseKey(e.originalPath, e.size, it)
    }

    private suspend fun intactCopies(
        entries: List<TrashEntry>,
    ): Set<io.github.tomerar.keepclear.engine.move.ReleaseKey> {
        if (entries.isEmpty()) return emptySet()
        val store = app.moveController.store
        val check = io.github.tomerar.keepclear.engine.move.ReleaseCheck(store, store.jobs()) { job ->
            val ref = job.targetRef ?: return@ReleaseCheck null
            (app.openTargetRef(ref, job.targetLabel) as? OpenedTarget.Ok)?.target
        }
        return check.intact(entries.mapNotNull { releaseKey(it) })
    }

    private fun runTrashPlan(entries: List<TrashEntry>, kind: OpKind, confirmation: Confirmation) {
        if (entries.isEmpty()) {
            loadTrash()
            return
        }
        if (_state.value.busy) return
        val origin = currentScreen()
        _state.update { it.copy(busy = true) }
        viewModelScope.launch { runTrashPlanNow(entries, kind, confirmation, origin) }
    }

    /** Runs a trash plan; the caller has set [HomeUiState.busy]. E1: every file access off the main thread. */
    private suspend fun runTrashPlanNow(
        entries: List<TrashEntry>,
        kind: OpKind,
        confirmation: Confirmation,
        origin: Screen,
    ) {
        val before = freeNow()
        withContext(Dispatchers.IO) {
            // Entries whose file vanished are removed from the list rather than silently skipped (TRASH-6). A database
            // error here (D6, disk full) only means they stay listed; the executor re-checks each one anyway.
            try {
                app.trashManager.forgetMissing(entries)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("KeepClear-Trash", "missing entries not dropped: ${e.javaClass.simpleName}")
            }
            val ops = entries.mapNotNull { e ->
                val stat = app.localGateway.stat(KPath.Local(e.trashedPath)) ?: return@mapNotNull null
                PlannedOp(
                    stat.path,
                    e.trashedPath,
                    kind,
                    stat.isDirectory,
                    stat.size,
                    stat.mtimeMillis,
                    stat.identity,
                    // The Trash shows (and the user confirms) items by their original path.
                    shownAs = e.originalPath,
                )
            }
            if (ops.isNotEmpty()) {
                val plan = ActionPlan(UUID.randomUUID().toString(), ops, kind.name).confirm(confirmation, app.sessionId)
                val report = app.executor().run(plan)
                // Owner brief H3 item 4: emptied (space really back) or restored; nothing in test mode.
                (report as? ExecutionReport.Ran)?.let { ran ->
                    app.recordHistory(HistoryEvents.fromOps(ran.done.map { it.op }, System.currentTimeMillis()))
                }
            }
        }
        val after = freeNow()
        trashDetails.clear()
        _state.update {
            it.copy(
                busy = false,
                // Review PR C: a measured result after emptying, on the screen it came from.
                measured = if (kind == OpKind.PURGE) {
                    Measured((after - before).coerceAtLeast(0), after, before, origin)
                } else {
                    it.measured
                },
            )
        }
        refreshNow()
        loadTrash()
        if (kind == OpKind.RESTORE || kind == OpKind.RESTORE_CHANGED) scan()
    }

    /**
     * SAFE-1 / REV-3: move the confirmed items to the trash through the executor. [copies]: what each of them relies on
     * when they were chosen among exact copies (S10c), in place of what the scan itself found.
     */
    fun clean(
        items: List<ClassifiedItem>,
        confirmation: Confirmation,
        copies: Map<String, Evidence>? = null,
    ) {
        if (_state.value.busy) return
        // E-G20 (C221): cleaning takes priority over a running gallery comparison, before anything is planned.
        app.pauseGalleryForFileAction()
        val origin = currentScreen()
        _state.update { it.copy(busy = true, cleanResult = null) }
        viewModelScope.launch {
            // Files KeepClear can reach by path go to its folder trash (ADR 0010); MediaStore-only items (`play`, or
            // no All files access) go to Android's own trash after Android's confirmation (M12). SAF items: later.
            // Owner decision 2026-11-02: a row already in Android's trash is deleted for good, with Android's consent.
            val proof = copies ?: evidence
            // SAFETY-6/8: confirmed from an earlier scan, and the copy it relied on is no longer known. It stays.
            val unproven = CleanPlanner.withoutProof(items, proof, copies != null).toSet()
            val (local, unsupported) = (items - unproven)
                .partition { it.item.ref is KPath.Local || it.item.ref is KPath.Media }
            // SAFETY-6/8, H2: built from the scan snapshot with duplicate groups and witnesses (CleanPlanner).
            val unconfirmed = CleanPlanner.plan(UUID.randomUUID().toString(), local, proof, "clean")
            val ops = unconfirmed.ops
            var done = emptyList<PlannedOp>()
            var forGood = emptyList<PlannedOp>()
            var simulated = false
            var wouldDelete = emptyList<WouldDelete>()
            // Owner decision 2026-11-02: what is deleted for good is measured (StatFs before and after, off the main
            // thread); what goes to the trash frees nothing until the trash is emptied.
            val before = freeNow()
            var skipped = unsupported.size + unproven.size
            var protectedSkipped = 0
            var failed = 0
            var trashedIds = emptySet<String>()
            if (ops.isNotEmpty()) {
                val plan = unconfirmed.confirm(confirmation, app.sessionId)
                // E13: the trash entries this clean adds are told apart from older ones, so Undo restores only them.
                val earlier = trashIds()
                // E1: the executor re-checks and may hash (witnesses); never on the main thread.
                when (val report = withContext(Dispatchers.IO) { app.executor().run(plan) }) {
                    is ExecutionReport.Ran -> {
                        // Owner brief H3 item 4: only what was really done (never a test-mode result).
                        app.recordHistory(HistoryEvents.fromOps(report.done.map { it.op }, System.currentTimeMillis()))
                        val wouldHave = report.results.filterIsInstance<OpResult.Simulated>().map { it.op }
                        simulated = wouldHave.isNotEmpty()
                        // PR H5: kept for „לייצא את הרשימה” (test mode only; the banner offers it, never automatic).
                        wouldDelete = TestExport.rows(wouldHave)
                        done = report.done.map { it.op } + wouldHave
                        forGood = done.filter { op -> op.kind == OpKind.DELETE_FOR_GOOD }
                        // M12: Android asks the user itself; the result comes back in consentResult().
                        if (report.consent.isNotEmpty()) {
                            _state.update { it.copy(consent = MediaConsent(report.consent, origin)) }
                        }
                        val lastCopies = report.skipped.filter {
                            it.reason == io.github.tomerar.keepclear.core.safety.SkipReason.LAST_COPY
                        }.map { it.op }
                        if (lastCopies.isNotEmpty()) {
                            lastCopyGroupSizes = plan.duplicateGroupSizes
                            _state.update { it.copy(lastCopy = lastCopies) }
                        }
                        // D5: a PROTECTED item is left alone with its own reason; the rest of the plan ran.
                        protectedSkipped = report.skipped.count {
                            it.reason == io.github.tomerar.keepclear.core.safety.SkipReason.PROTECTED
                        }
                        skipped += report.skipped.size - lastCopies.size - protectedSkipped
                        failed = report.failed.size
                        if (!simulated && earlier != null) {
                            val paths = report.done.filter { it.op.kind != OpKind.DELETE_FOR_GOOD }
                                .map { it.op.displayPath }.toSet()
                            trashedIds = withContext(Dispatchers.IO) {
                                runCatching {
                                    app.trashManager.entries()
                                        .filter { it.id !in earlier && it.originalPath in paths }
                                        .map { it.id }
                                        .toSet()
                                }.getOrDefault(emptySet())
                            }
                        }
                    }

                    is ExecutionReport.Rejected -> {
                        failed = ops.size
                    }
                }
            }
            val after = freeNow()
            trashDetails.clear()
            // Owner brief H2 item 6: what was cleaned leaves Home's totals now, not after the next scan.
            val cleaned = if (simulated) emptySet() else done.map { op -> op.displayPath }.toSet()
            _state.update {
                it.afterClean(
                    CleanResult(
                        done = Total(done.size, done.sumOf { op -> op.expectedSize }),
                        skipped = skipped,
                        failed = failed,
                        // Nothing to undo in test mode (nothing was moved), nor for what was deleted for good.
                        trashedPaths = if (simulated) {
                            emptyList()
                        } else {
                            done.filter { op -> op.kind != OpKind.DELETE_FOR_GOOD }.map { op -> op.displayPath }
                        },
                        deletedForGood = Total(forGood.size, forGood.sumOf { op -> op.expectedSize }),
                        measured = Measured((after - before).coerceAtLeast(0), after, before, origin)
                            .takeIf { forGood.isNotEmpty() && !simulated },
                        protectedSkipped = protectedSkipped,
                        simulated = simulated,
                        origin = origin,
                        trashedIds = trashedIds,
                        wouldDelete = wouldDelete,
                    ),
                    cleaned = cleaned,
                    nowFree = after,
                )
            }
            refreshNow()
            loadTrash()
            scan()
        }
    }

    /** Ids in KeepClear's trash right now; null when the index can't be read (then Undo offers nothing). */
    private suspend fun trashIds(): Set<String>? = withContext(Dispatchers.IO) {
        runCatching { app.trashManager.entries().map { it.id }.toSet() }.getOrNull()
    }

    /**
     * M12: builds Android's request for the next dialog right before it shows (building a second request of the same
     * kind earlier would cancel the first). Null when it can't be built; that batch is then reported as failed.
     */
    suspend fun nextConsentRequest(): Any? {
        val head = _state.value.consent?.requests?.firstOrNull() as? MediaBatch ?: return null
        return try {
            app.mediaRequests.build(head)
        } catch (e: io.github.tomerar.keepclear.core.storage.StorageException) {
            android.util.Log.w("KeepClear", "consent request not built: ${e.javaClass.simpleName}")
            consentResult(approved = false, couldNotShow = true)
            null
        } catch (e: IllegalArgumentException) {
            // Android rejects rows it can't put in its trash; never let that crash the app.
            android.util.Log.w("KeepClear", "consent request rejected by Android: ${e.javaClass.simpleName}")
            consentResult(approved = false, couldNotShow = true)
            null
        }
    }

    /** E12: Android shows the dialog of request [id] now; it is not launched again after a configuration change. */
    fun consentLaunched(id: Int) = _state.update { s ->
        val c = s.consent
        if (c != null && c.headId == id) s.copy(consent = c.copy(launchedId = id)) else s
    }

    /**
     * M12: the user answered Android's dialog for the first pending request. When the last one is answered, the
     * result counts only the approved dialogs' items; a rescan then shows what really changed. E12: an answer counts
     * only while that request's dialog is showing; a late or repeated result is ignored.
     */
    fun consentResult(approved: Boolean, couldNotShow: Boolean = false) {
        val c = _state.value.consent ?: return
        if (!couldNotShow && c.launchedId != c.headId) return
        val next = c.answer(approved, couldNotShow)
        if (next.requests.isNotEmpty()) {
            _state.update { it.copy(consent = next) }
            return
        }
        // Owner brief H3 item 4: what Android's own dialogs carried out (cleaned, emptied or restored).
        app.recordHistory(HistoryEvents.fromOps(next.approved, System.currentTimeMillis()))
        _state.update { it.copy(consent = null, cleanResult = next.result()) }
        refresh()
        scan()
    }

    /**
     * ONB-6: the user picked a folder in the system picker. Only WhatsApp's own folder (with `Media/` inside) is
     * kept; anything else is let go again and the guide offers to retry (never a silent failure).
     */
    fun whatsAppFolderPicked(uri: android.net.Uri?) {
        if (uri == null) return
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) { isWhatsAppFolder(uri) }
            val flags = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            if (ok) {
                runCatching { app.contentResolver.takePersistableUriPermission(uri, flags) }
            }
            _state.update { it.copy(wrongFolder = !ok) }
            refreshNow()
        }
    }

    fun dismissWrongFolder() = _state.update { it.copy(wrongFolder = false) }

    private suspend fun isWhatsAppFolder(uri: android.net.Uri): Boolean {
        if (!android.provider.DocumentsContract.isTreeUri(uri)) return false
        val id = android.provider.DocumentsContract.getTreeDocumentId(uri)
        if (!io.github.tomerar.keepclear.core.storage.saf.GrantedFolders.isWhatsAppFolder(id)) return false
        if (io.github.tomerar.keepclear.core.storage.saf.GrantedFolders.mountPoint(uri.authority.orEmpty(), id) ==
            null
        ) {
            return false
        }
        val root = KPath.Saf(uri.toString(), id)
        return runCatching {
            app.safGateway.list(root).toList().any { it.isDirectory && it.name == "Media" }
        }.getOrDefault(false)
    }

    /**
     * E-DEL-15: Undo restores what the last clean moved to the trash. E13: only that: the entries it added
     * ([CleanResult.trashedIds]), never an older entry from the same place.
     */
    fun undo(result: CleanResult, confirmation: Confirmation) {
        if (_state.value.busy) return
        viewModelScope.launch {
            val ids = result.trashedIds
            val entries = withContext(Dispatchers.IO) { app.trashManager.entries() }.filter { it.id in ids }
            _state.update { it.copy(cleanResult = null) }
            restore(entries, confirmation)
        }
    }

    /** SAFE-5: ask Android to trim other apps' caches; report the measured difference only. */
    fun trimCaches() {
        if (app.testMode.isOn) {
            android.util.Log.i(TestMode.TAG, "would ask Android to clear app caches")
            _state.update { it.copy(trimResult = TestMode.TRIM_SKIPPED) }
            return
        }
        if (_state.value.busy) return
        val origin = currentScreen()
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            val before = freeNow()
            withContext(Dispatchers.IO) {
                val sm = app.getSystemService(StorageManager::class.java)
                runCatching {
                    sm.allocateBytes(StorageManager.UUID_DEFAULT, sm.getAllocatableBytes(StorageManager.UUID_DEFAULT))
                }
            }
            val after = freeNow()
            val freed = (after - before).coerceAtLeast(0)
            app.recordHistory(HistoryEvents.fromTrim(freed, System.currentTimeMillis()))
            _state.update {
                it.copy(
                    busy = false,
                    trimResult = freed,
                    measured = if (freed > 0) Measured(freed, after, before, origin) else null,
                )
            }
            refreshNow()
        }
    }

    /**
     * Results belong to the screen they came from; leaving it clears them, so no stale Undo shows elsewhere. E13: a
     * second tap on the same thing (a double tap) doesn't open it twice. F1b: a tab's root switches to that tab.
     */
    fun open(screen: Screen) = _state.update { Nav.open(it, screen) }

    /** From Home or from the weekly summary; the summary doesn't repeat what was seen here (S7). */
    fun openDownloads() {
        _state.update { Nav.open(Nav.selectTab(it, Tab.FREE), Screen.Downloads) }
        viewModelScope.launch(Dispatchers.IO) { runCatching { WeeklySummary.seen(app, System.currentTimeMillis()) } }
    }

    /** E4: leaving a group with Back ends its selection; at a tab's root Back goes to the first tab ([Nav.back]). */
    fun back() = _state.update { Nav.back(it) }

    /** F1b: show [tab] where it was left (the shown tab again: back to its root). */
    fun selectTab(tab: Tab) = _state.update { Nav.selectTab(it, tab) }

    /** E4: the selection of the group [key] ([GroupKey]). */
    fun select(key: String, paths: Set<String>) = _state.update {
        it.copy(selections = if (paths.isEmpty()) it.selections - key else it.selections + (key to paths))
    }

    /**
     * E4, E11: the one-by-one review of group [key]; null when it closes. PR H2b: every change is also saved (off
     * the main thread), so closing the screen or the app keeps the session; closing keeps it too.
     */
    fun swipe(key: String, decisions: List<SwipeDecision>?) {
        _state.update {
            it.copy(
                swipes = if (decisions == null) it.swipes - key else it.swipes + (key to decisions),
                savedSwipes = when {
                    decisions == null -> it.savedSwipes
                    decisions.isEmpty() -> it.savedSwipes - key
                    else -> it.savedSwipes + (key to decisions)
                },
            )
        }
        if (decisions != null) saveSwipe(key, decisions)
    }

    /** PR H2b: the session of group [key] ended („לסיים ולבדוק”, „להתחיל מחדש”): it is forgotten, also on disk. */
    fun endSwipe(key: String) {
        _state.update { it.copy(swipes = it.swipes - key, savedSwipes = it.savedSwipes - key) }
        saveSwipe(key, emptyList())
    }

    /** The latest decisions per group waiting to be written; one writer, so only the newest list is written. */
    private val pendingSwipes = java.util.concurrent.ConcurrentHashMap<String, List<SwipeDecision>>()
    private val swipeWrites = kotlinx.coroutines.channels.Channel<String>(kotlinx.coroutines.channels.Channel.UNLIMITED)

    private fun saveSwipe(key: String, decisions: List<SwipeDecision>) {
        pendingSwipes[key] = decisions
        swipeWrites.trySend(key)
    }

    init {
        viewModelScope.launch(Dispatchers.IO) {
            val loaded = runCatching { app.swipeStore.loadAll() }.getOrDefault(emptyMap())
            // A session changed in this run before the load finished wins over the one on disk.
            _state.update { s -> s.copy(savedSwipes = loaded - pendingSwipes.keys + s.savedSwipes) }
            for (key in swipeWrites) {
                val latest = pendingSwipes.remove(key) ?: continue
                runCatching { app.swipeStore.save(key, latest) }
            }
        }
    }

    private suspend fun freeNow(): Long = withContext(Dispatchers.IO) { phoneFreeBytes(app) }

    private fun currentScreen(): Screen = _state.value.screens.last()

    fun cancelScan() {
        scanCancelled = true
        scanJob?.cancel()
        // U1: the last look at the phone didn't finish, so nothing can say "nothing new" until one does.
        lastRefresh = lastRefresh?.copy(complete = false)
        _state.update {
            it.copy(scan = ScanState.Idle, scanStopped = true, downloads = it.downloads?.copy(upToDate = false))
        }
    }
}

/** What Home scans; the device check (test builds) scans the same roots. */
object ScanRoots {
    /**
     * With All files access: every mounted volume plus readable cloned-app storage (MSG-3, same rules). Without it
     * (M12b): granted folders (WhatsApp's) at their real paths; MediaStore adds the rest.
     */
    fun of(
        allFiles: Boolean,
        volumes: List<String>,
        clonedReadable: List<String>,
        granted: List<String>,
        /** D5: backup drives and folders ([BackupRoots.scanExclusions]); a volume among them is not walked. */
        excluded: List<String> = emptyList(),
    ): List<KPath.Local> {
        val roots = if (allFiles) (volumes + clonedReadable).distinct() else granted
        val out = excluded.map { it.lowercase(java.util.Locale.ROOT) }
        return roots.filterNot { root ->
            val r = root.lowercase(java.util.Locale.ROOT)
            out.any { r == it || r.startsWith("$it/") }
        }.map { KPath.Local(it) }
    }
}

/** A refresh starts over this many times in a row when access changes under it. */
private const val MAX_ACCESS_RESTARTS = 2

/** S5: a decision about a file that has been gone for this long is forgotten. */
private const val DECISIONS_KEPT = 365L * 24 * 3_600_000

/** D5: every known backup folder and the drive it is on; read from the MOVE jobs (off the main thread). */
suspend fun backupScanExclusions(app: KeepClearApplication): List<String> =
    BackupRoots.scanExclusions(BackupRoots.of(withContext(Dispatchers.IO) { app.moveController.store.jobs() }))

/** D5: a scanner that skips [excluded] and any folder holding a backup place's marker file. */
fun backupAwareScanner(
    app: KeepClearApplication,
    excluded: List<String>,
    media: io.github.tomerar.keepclear.engine.scan.MediaSource = app.mediaSource,
) = Scanner(
    app.localGateway,
    media,
    excluded = excluded,
    skipFoldersWith = io.github.tomerar.keepclear.backup.saf.SafTargets.MARKER,
)

/**
 * CLS-7: Home's classifier, with the user's kept and always-junk choices (shared with the device check). D5: it
 * protects the same backup folders as the executor ([KeepClearApplication.executor]), so a backup copy is never
 * offered for anything even if a scan reached it.
 */
suspend fun homeClassifier(app: KeepClearApplication): Classifier {
    val jobs = withContext(Dispatchers.IO) { app.moveController.store.jobs() }
    val choices = app.userChoices.state.value
    return Classifier(
        protectedPaths = BackupRoots.protectedPaths(jobs, app.packageName),
        keptByUser = choices.kept,
        junkFolders = choices.junk,
    )
}

/** Home's classification of one scan run: second-pass facts (twins, extracted archives; M7), then the rules. */
suspend fun classifyRun(
    gateway: io.github.tomerar.keepclear.core.storage.StorageGateway,
    classifier: Classifier,
    items: List<ScanItem>,
    now: Long,
    /** E13: full hashes of earlier runs, by path, size and date; null hashes every candidate again. */
    hashCache: io.github.tomerar.keepclear.engine.enrich.HashCache? = null,
): Pair<ClassificationSummary, Map<String, Evidence>> {
    // Only for files KeepClear can read by path.
    val enrichment = runCatching {
        FactEnricher(gateway, hashCache).enrich(items.filter { it.ref is KPath.Local })
    }
        .getOrDefault(Enrichment(emptyMap(), emptyMap()))
    return ClassificationSummary.of(
        items.map { classifier.classify(it, enrichment.facts[it.path].orEmpty(), now) },
    ) to enrichment.evidence
}

/** Owner decision 1.3: the plan for items the user confirmed as last copies, keeping their group sizes (SAFETY-8). */
fun lastCopyPlan(id: String, ops: List<PlannedOp>, groupSizes: Map<String, Int>): ActionPlan {
    val groups = ops.mapNotNull { it.duplicateGroup }.toSet()
    return ActionPlan(
        id,
        ops.map { it.copy(lastCopyConfirmed = true) },
        "clean",
        duplicateGroupSizes = groupSizes.filterKeys { it in groups },
    )
}

/** Numbers each run so only the newest one may publish its result (main thread only). */
class LatestRun {
    private var latest = 0L

    fun start(): Long = ++latest

    fun isLatest(run: Long) = run == latest
}
