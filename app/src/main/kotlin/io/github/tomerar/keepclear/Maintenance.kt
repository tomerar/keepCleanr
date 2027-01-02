// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import android.app.ActivityManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.edit
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequest
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.tomerar.keepclear.core.common.ByteSize
import io.github.tomerar.keepclear.core.i18n.R
import io.github.tomerar.keepclear.core.storage.media.MediaAccess
import io.github.tomerar.keepclear.engine.classify.ClassificationSummary
import io.github.tomerar.keepclear.engine.classify.DownloadsReview
import io.github.tomerar.keepclear.engine.classify.SpaceGoal
import io.github.tomerar.keepclear.engine.scan.ScanEvent
import io.github.tomerar.keepclear.engine.scan.ScanItem
import io.github.tomerar.keepclear.engine.scan.SpaceMode
import io.github.tomerar.keepclear.engine.scan.inventory.RefreshReport
import io.github.tomerar.keepclear.engine.scan.inventory.ReviewArea
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/**
 * Maintenance S7 (ADR 0017): two separate opt-ins, both off until the user turns them on.
 *
 * 1. **The background look**: once a day, while the phone charges, the same metadata refresh Home runs. It reads names,
 *    sizes and dates, never a file's content, and has no way to delete, move, copy or send anything.
 * 2. **The weekly summary**: at most one notification a week, never at night, only when what waits has changed.
 */
class MaintenanceSwitches(private val prefs: SharedPreferences) {
    /** Read by the worker at every step that matters: turning it off holds from that moment. */
    var lookInBackground: Boolean
        get() = MainThreadPolicy.settings { prefs.getBoolean(LOOK, false) }
        set(value) = MainThreadPolicy.settings { prefs.edit(commit = true) { putBoolean(LOOK, value) } }

    var weeklySummary: Boolean
        get() = MainThreadPolicy.settings { prefs.getBoolean(SUMMARY, false) }
        set(value) = MainThreadPolicy.settings { prefs.edit(commit = true) { putBoolean(SUMMARY, value) } }

    /** What waited in Downloads at the last look: counts and times, never a path or a name. */
    var waiting: WaitingFacts?
        get() = prefs.getString(SCOPE, null)?.let { scope ->
            WaitingFacts(
                prefs.getInt(FILES, 0),
                prefs.getLong(BYTES, 0),
                prefs.getLong(NEWEST, 0),
                scope,
                prefs.getLong(AT, 0),
            )
        }
        set(value) = prefs.edit(commit = true) {
            putInt(FILES, value?.files ?: 0)
            putLong(BYTES, value?.bytes ?: 0)
            putLong(NEWEST, value?.newestAt ?: 0)
            putString(SCOPE, value?.scope)
            putLong(AT, value?.at ?: 0)
        }

    /** When the last summary showed; 0 when never. */
    var summaryShownAt: Long
        get() = prefs.getLong(SHOWN, 0)
        set(value) = prefs.edit(commit = true) { putLong(SHOWN, value) }

    /** When the user last saw what waits: on the Downloads screen or in a summary. */
    var seenAt: Long
        get() = prefs.getLong(SEEN, 0)
        set(value) = prefs.edit(commit = true) { putLong(SEEN, value) }

    private companion object {
        const val LOOK = "lookInBackground"
        const val SUMMARY = "weeklySummary"
        const val FILES = "waitingFiles"
        const val BYTES = "waitingBytes"
        const val NEWEST = "waitingNewestAt"
        const val SCOPE = "waitingScope"
        const val AT = "waitingAt"
        const val SHOWN = "summaryShownAt"
        const val SEEN = "waitingSeenAt"
    }
}

/**
 * How many downloads wait, as of [at]. [newestAt] is when the newest of them came to the review, or came back to it
 * after "remind me later". [scope] is the access it was read with ([InventoryAccess]).
 */
data class WaitingFacts(val files: Int, val bytes: Long, val newestAt: Long, val scope: String, val at: Long) {
    companion object {
        fun of(review: DownloadsReview, scope: String, now: Long): WaitingFacts =
            WaitingFacts(review.pending.files, review.pending.bytes, review.newestAt ?: 0, scope, now)
    }
}

/** When the weekly summary may show (T16): a pure decision, tested as a table. */
object SummaryPolicy {
    const val WEEK_MILLIS = 7L * 24 * 3_600_000

    /** What was seen longer ago than this says nothing about today. */
    const val STALE_MILLIS = 14L * 24 * 3_600_000

    /** From ten in the evening to nine in the morning, on the phone's own clock. */
    private val QUIET = setOf(22, 23) + (0..8)

    fun isQuiet(now: Long, zone: ZoneId): Boolean = Instant.ofEpochMilli(now).atZone(zone).hour in QUIET

    /** [scope] is the access there is now: a count made with another access isn't repeated. */
    fun shouldShow(
        enabled: Boolean,
        waiting: WaitingFacts?,
        scope: String,
        shownAt: Long,
        seenAt: Long,
        now: Long,
        zone: ZoneId,
    ): Boolean = enabled && waiting != null && waiting.files > 0 && waiting.scope == scope &&
        now - waiting.at in 0..STALE_MILLIS &&
        // The same files as last time: the user knows, and saying it again changes nothing.
        waiting.newestAt > seenAt &&
        (shownAt == 0L || now - shownAt >= WEEK_MILLIS) &&
        !isQuiet(now, zone)
}

/**
 * One background look at the phone. Only one runs at a time, and the user's own scan always goes first: it stops this
 * one, which then publishes nothing (the inventory drops what it had staged).
 */
class BackgroundLook(private val app: KeepClearApplication) {
    enum class Outcome {
        /** Everything was read and saved. */
        DONE,

        /** Turned off, the app is open, no access, too little space: nothing was read, and nothing is wrong. */
        SKIPPED,

        /** Stopped by the user's own scan, by turning it off, or by Android. Nothing was saved. */
        STOPPED,

        /** MediaStore or the inventory didn't answer, or something couldn't be read. Worth one more try later. */
        INCOMPLETE,
    }

    /** Tests only: [Dispatchers.Unconfined] makes every step happen in a fixed order. */
    internal var dispatcher: CoroutineDispatcher = Dispatchers.IO

    /** Tests only: whether KeepClear is on screen. */
    internal var onScreen: () -> Boolean = {
        ActivityManager.RunningAppProcessInfo().also(ActivityManager::getMyMemoryState).importance <=
            ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE
    }

    /** Ends a running look and returns when it can't publish any more. */
    suspend fun stop() = app.refreshTurn.endLook()

    suspend fun run(): Outcome = supervisorScope {
        // Lazy: nothing of a look happens before it has the turn, and from then on [stop] finds it (S9).
        val look = async(dispatcher, CoroutineStart.LAZY) { look() }
        if (!app.refreshTurn.claim(look)) {
            look.cancel()
            return@supervisorScope Outcome.SKIPPED
        }
        try {
            look.await()
        } catch (e: CancellationException) {
            // Only this look was stopped, or the whole job (then this passes on).
            coroutineContext[kotlinx.coroutines.Job]?.let { if (!it.isActive) throw e }
            Outcome.STOPPED
        } finally {
            withContext(NonCancellable) { look.cancelAndJoin() }
            app.refreshTurn.release(look)
        }
    }

    private suspend fun look(): Outcome {
        val started = SystemClock.elapsedRealtime()
        if (!app.maintenance.lookInBackground || onScreen()) return Outcome.SKIPPED
        val allFiles = BuildConfig.FLAVOR == "foss" && MediaAccess.hasAllFiles()
        if (!allFiles && MediaAccess.current(app) == MediaAccess.NONE) {
            WeeklySummary.forget(app)
            return Outcome.SKIPPED
        }
        if (!SpaceMode.of(phoneFreeBytes(app)).persistScanResults) return Outcome.SKIPPED
        app.refreshGrantedFolders()
        val excluded = backupScanExclusions(app)
        val cloned = ClonedApps.probe(
            allFiles = allFiles,
            exists = { java.io.File(it).exists() },
            canList = { java.io.File(it).list() != null },
        )
        val roots = ScanRoots.of(
            allFiles,
            app.volumeRoots(),
            cloned.readable,
            app.grantedFolders.keys.sorted(),
            excluded,
        )
        var report: RefreshReport? = null
        var complete = false
        val found = mutableListOf<ScanItem>()
        homeRefresher(app, excluded, save = true, allowed = { app.maintenance.lookInBackground })
            .refresh(roots).collect { event ->
                when (event) {
                    is ScanEvent.Batch -> event.items.filterTo(found) { ReviewArea.contains(it.path) }
                    is ScanEvent.Refreshed -> report = event.report
                    is ScanEvent.Done -> complete = event.complete
                    else -> Unit
                }
            }
        val saved = report?.outcome == RefreshReport.Outcome.PUBLISHED
        if (saved) remember(found, complete, checkNotNull(report).scope)
        report?.let {
            android.util.Log.i("KeepClear-Maintenance", RefreshLog.line(it, SystemClock.elapsedRealtime() - started))
        }
        return when {
            saved && complete -> Outcome.DONE
            report?.outcome == RefreshReport.Outcome.ACCESS_CHANGED -> Outcome.STOPPED
            report?.outcome == RefreshReport.Outcome.SUPERSEDED -> Outcome.STOPPED
            else -> Outcome.INCOMPLETE
        }
    }

    /** What the summary and Home need of this look. The rules run on names, sizes and dates only: nothing is opened. */
    private suspend fun remember(found: List<ScanItem>, complete: Boolean, scope: String) {
        stillWanted()
        val now = System.currentTimeMillis()
        if (complete) runCatching { app.maintenancePrefs.lastCheckedAt = now }
        val stat = android.os.StatFs(app.filesDir.absolutePath)
        app.spaceStore.record(stat.availableBytes, stat.totalBytes, now, ZoneId.systemDefault())
        // Like Home's own count: half a look says nothing about what waits, so the last whole one stays.
        if (!complete) return
        val classifier = homeClassifier(app)
        val summary = ClassificationSummary.of(found.map { classifier.classify(it, now = now) })
        try {
            val review = DownloadsReview.of(summary, app.inventory.ledger(), app.reviewDecisions.all(), now)
            stillWanted()
            WeeklySummary.remember(app, WaitingFacts.of(review, scope, now))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("KeepClear-Maintenance", "nothing to summarise: ${e.javaClass.simpleName}")
        }
    }

    /** Off means off also between saving and counting. */
    private suspend fun stillWanted() {
        currentCoroutineContext().ensureActive()
        if (!app.maintenance.lookInBackground) throw CancellationException("turned off")
    }
}

/** Daily (WorkManager), only while charging: runs [BackgroundLook]. Nothing else. */
class BackgroundLookWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = MaintenanceWork.result(
        (applicationContext as KeepClearApplication).backgroundLook.run(),
        runAttemptCount,
    )
}

/** Twice a day (WorkManager): shows the summary when [SummaryPolicy] says so. It reads a few stored numbers. */
class WeeklySummaryWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        WeeklySummary.check(
            applicationContext as KeepClearApplication,
            System.currentTimeMillis(),
            ZoneId.systemDefault(),
        )
        return Result.success()
    }
}

object MaintenanceWork {
    const val LOOK = "maintenance-look"
    const val SUMMARY = "maintenance-summary"
    private const val TRIES = 3

    /** A few tries with growing pauses, then tomorrow: never a storm of retries. */
    fun result(outcome: BackgroundLook.Outcome, attempt: Int): androidx.work.ListenableWorker.Result =
        if (outcome == BackgroundLook.Outcome.INCOMPLETE && attempt + 1 < TRIES) {
            androidx.work.ListenableWorker.Result.retry()
        } else {
            androidx.work.ListenableWorker.Result.success()
        }

    /**
     * Once a day, somewhere in the last six hours of it, and only while charging with enough battery and space: what a
     * look costs was never measured on a phone, so it never runs on the battery (ADR 0017). No network is asked for.
     */
    fun look(): PeriodicWorkRequest =
        PeriodicWorkRequestBuilder<BackgroundLookWorker>(24, TimeUnit.HOURS, 6, TimeUnit.HOURS)
            .setConstraints(
                Constraints.Builder()
                    .setRequiresCharging(true)
                    .setRequiresBatteryNotLow(true)
                    .setRequiresStorageNotLow(true)
                    .build(),
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
            .build()

    /** Every 12 hours, so that at least one of the day's two checks falls outside the quiet hours. */
    fun summary(): PeriodicWorkRequest = PeriodicWorkRequestBuilder<WeeklySummaryWorker>(12, TimeUnit.HOURS).build()

    fun schedule(context: Context, name: String, on: Boolean) {
        val wm = WorkManager.getInstance(context)
        if (on) {
            val request = if (name == LOOK) look() else summary()
            wm.enqueueUniquePeriodicWork(name, ExistingPeriodicWorkPolicy.KEEP, request)
        } else {
            wm.cancelUniqueWork(name)
        }
    }
}

object WeeklySummary {
    private const val ID = 79

    /** Home opens the Downloads screen for this intent, and nothing else happens. */
    const val EXTRA_DOWNLOADS = "io.github.tomerar.keepclear.DOWNLOADS"

    /** One check at a time: two together would both find that nothing has been shown yet. */
    private val checking = Mutex()

    /** What waits according to the latest count. A summary on the screen that says otherwise goes away. */
    fun remember(app: KeepClearApplication, facts: WaitingFacts) {
        app.maintenance.waiting = facts
        if (facts.files == 0) dismiss(app)
    }

    /** Access was taken back: the count is forgotten, and so is a summary made from it. */
    fun forget(app: KeepClearApplication) {
        app.maintenance.waiting = null
        dismiss(app)
    }

    /** The user has seen what waits. */
    fun seen(app: KeepClearApplication, now: Long) {
        app.maintenance.seenAt = now
        dismiss(app)
    }

    fun dismiss(app: Context) = app.getSystemService(NotificationManager::class.java).cancel(ID)

    /** True when a summary was shown. */
    suspend fun check(app: KeepClearApplication, now: Long, zone: ZoneId): Boolean = checking.withLock {
        checkNow(app, now, zone)
    }

    private suspend fun checkNow(app: KeepClearApplication, now: Long, zone: ZoneId): Boolean {
        val switches = app.maintenance
        // A clock that was ahead once must not silence the summary until it gets there again.
        if (switches.summaryShownAt > now) switches.summaryShownAt = now
        if (switches.seenAt > now) switches.seenAt = now
        val waiting = switches.waiting ?: return false
        val scope = InventoryAccess.current(app).tag
        val show = SummaryPolicy.shouldShow(
            switches.weeklySummary,
            waiting,
            scope,
            switches.summaryShownAt,
            switches.seenAt,
            now,
            zone,
        )
        if (!show || !NotificationChannels.shows(app, NotificationChannels.SUMMARY)) return false
        val stat = android.os.StatFs(app.filesDir.absolutePath)
        val gap = app.maintenancePrefs.goalBytes?.let { SpaceGoal.gap(it, stat.availableBytes, stat.totalBytes) }
        show(app, waiting, gap)
        // Turned off, or forgotten, while this was being prepared: whoever did that dismissed it a moment too early.
        if (!switches.weeklySummary || switches.waiting != waiting) {
            dismiss(app)
            return false
        }
        switches.summaryShownAt = now
        switches.seenAt = now
        return true
    }

    /** Counts and sizes only: never a file's name. */
    fun text(context: Context, waiting: WaitingFacts, gap: Long?): String {
        val locale = context.resources.configuration.locales[0]
        val number = java.text.NumberFormat.getIntegerInstance(locale).format(waiting.files)
        val size = ByteSize.format(waiting.bytes, locale)
        val files = context.resources.getQuantityString(R.plurals.summary_waiting, waiting.files, number, size)
        if (gap == null || gap == 0L) return files
        return "$files " + context.getString(R.string.summary_goal, ByteSize.format(gap, locale))
    }

    private fun show(app: Context, waiting: WaitingFacts, gap: Long?) {
        val context = AppLanguage.wrap(app)
        NotificationChannels.registerAll(context)
        context.getSystemService(
            NotificationManager::class.java,
        ).notify(ID, build(context, text(context, waiting, gap)))
    }

    fun build(context: Context, body: String): android.app.Notification {
        // Explicit and immutable (SEC-5); it only opens a screen.
        val open = PendingIntent.getActivity(
            context,
            ID,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(EXTRA_DOWNLOADS, true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        fun base() = NotificationCompat.Builder(context, NotificationChannels.SUMMARY)
            .setSmallIcon(io.github.tomerar.keepclear.R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.summary_title))
        return base()
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(open)
            .setAutoCancel(true)
            // On a locked phone only the title shows.
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(base().build())
            .build()
    }
}
