// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.engine.scan.inventory

import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.engine.scan.MediaRow
import io.github.tomerar.keepclear.engine.scan.MediaSource
import io.github.tomerar.keepclear.engine.scan.PathSet
import io.github.tomerar.keepclear.engine.scan.ScanEvent
import io.github.tomerar.keepclear.engine.scan.ScanItem
import io.github.tomerar.keepclear.engine.scan.Scanner
import io.github.tomerar.keepclear.engine.scan.Source
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/** What one refresh cost and what became of it. Counts only: never a path or a name. */
data class RefreshReport(
    val outcome: Outcome,
    val revision: Long? = null,
    val volumes: List<Volume> = emptyList(),
    /** Why MediaStore was read by the trusted one-query reader instead; null when it wasn't. */
    val fallback: String? = null,
    val added: Int = 0,
    val changed: Int = 0,
    val removed: Int = 0,
    /** This refresh started the review's baseline for at least one source: nothing in it is announced as new. */
    val startedBaseline: Boolean = false,
    /** [AccessScope.tag] everything was read with; whatever is counted from it holds for this access only. */
    val scope: String = "",
) {
    enum class Outcome {
        PUBLISHED,

        /** Kept in memory only, as asked (the phone is nearly full). */
        NOT_SAVED,

        /** Another refresh published first. What was read is still right, it just isn't what is stored. */
        SUPERSEDED,

        /** The inventory couldn't be written; the previous one is untouched. */
        SAVE_FAILED,

        /** What KeepClear may read changed meanwhile: the result may not be shown or stored. */
        ACCESS_CHANGED,
    }

    data class Volume(val name: String, val full: FullReason?, val rowsRead: Int, val membersRead: Int)

    /** Rows written to the store, out of everything that was compared. */
    val rowsWritten: Int get() = added + changed + removed
}

/**
 * One refresh of the phone's inventory (ADR 0016). It streams exactly the events of [Scanner], whose merge rules stay
 * the only ones: MediaStore's rows come from [MediaReader] (changes only, when the checkpoint can be trusted), folder
 * trees are always walked. What differs from the published inventory is staged as it arrives and published at the end
 * in one step, with the checkpoint, and only if access and revision are still the ones it started with.
 *
 * Everything that can go wrong with the inventory leaves the user's result alone: without a store, with a store that
 * fails, or with a MediaStore the reader can't trust, the same items come from a full reading in memory.
 */
class InventoryRefresher(
    private val store: InventoryStore?,
    private val catalog: MediaCatalog,
    private val trusted: MediaSource,
    private val scanner: (MediaSource) -> Scanner,
    private val access: suspend () -> AccessScope,
    private val clock: () -> Long = System::currentTimeMillis,
    private val reader: MediaReader = MediaReader(catalog),
) {
    fun refresh(roots: List<KPath.Local>): Flow<ScanEvent> = flow {
        val scope = access()
        val saving = Saving(store)
        saving.start()
        try {
            val media = readMedia(scope, saving)
            val walks = roots.associate { it.absolute to Walk(it.absolute) }
            val review = ArrayList<ScanItem>()
            val rows = MediaSource { media.rows ?: trusted.query(null).also { media.fallbackRows = it } }
            scanner(rows).scan(roots).collect { event ->
                when (event) {
                    is ScanEvent.Batch -> {
                        emit(event)
                        event.items.filterTo(review) { !it.isTrashed && ReviewArea.contains(it.path) }
                        event.items.filter { it.source == Source.FILE_WALK }
                            .groupBy { item ->
                                walks.values.filter { it.holds(item.path) }.maxByOrNull { it.root.length }
                            }
                            .forEach { (walk, items) ->
                                if (walk != null) saving.walked(walk, items, scope.media == AccessScope.Media.ALL)
                            }
                    }

                    is ScanEvent.Unreadable -> {
                        emit(event)
                        if (!event.gone) walks.values.filter { it.holds(event.path) }.forEach { it.holes += event.path }
                    }

                    is ScanEvent.RootWalked -> {
                        emit(event)
                        walks[event.root]?.finished = true
                    }

                    is ScanEvent.Done -> {
                        val report = finish(scope, saving, media, walks.values, review)
                        emit(ScanEvent.Refreshed(report))
                        val kept = report.outcome != RefreshReport.Outcome.ACCESS_CHANGED &&
                            report.outcome != RefreshReport.Outcome.SAVE_FAILED
                        emit(event.copy(complete = event.complete && kept))
                    }

                    else -> {
                        emit(event)
                    }
                }
            }
        } finally {
            saving.abandon()
        }
    }

    private class Media(val rows: List<MediaRow>?, val readings: List<MediaReading.Read>, val fallback: String?) {
        /** What the trusted reader showed instead; null when it wasn't needed or couldn't answer either. */
        var fallbackRows: List<MediaRow>? = null
    }

    /** One walked root in this refresh. */
    private class Walk(val root: String) {
        val source = SourceId.walk(root)
        val seen = PathSet()

        /** How many of the published files the walk met. */
        var found = 0
        val holes = mutableListOf<String>()
        var finished = false
        private val below = "$root/"

        /** A root of "/storage/x" holds itself (its own listing can fail) and everything below. */
        fun holds(path: String) = path == root || path.startsWith(below)
    }

    private suspend fun readMedia(scope: AccessScope, saving: Saving): Media {
        val volumes = try {
            catalog.volumes()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return Media(null, emptyList(), e.javaClass.simpleName)
        }
        // The phone's own storage is always a volume: no volume at all is no answer, not an empty phone.
        if (volumes.isEmpty()) return Media(null, emptyList(), "no volumes")
        val readings = ArrayList<MediaReading.Read>()
        for (volume in volumes) {
            val source = SourceId.media(volume)
            // An unreadable store means nothing is known: the volume is then simply read in full.
            val known = saving.published(source)
            val state = if (known == null) null else saving.states[source]
            when (val reading = reader.read(volume, state, scope, known.orEmpty(), saving.changesOf(source))) {
                is MediaReading.Read -> {
                    readings += reading
                }

                // One volume without an answer: read everything the trusted way, and conclude nothing from it. A
                // change of another volume is never saved when its checkpoint won't be.
                is MediaReading.Failed -> {
                    volumes.forEach { saving.startOver(SourceId.media(it)) }
                    return Media(null, emptyList(), reading.reason)
                }
            }
        }
        return Media(readings.singleOrNull()?.rows ?: readings.flatMap { it.rows }, readings, null)
    }

    private suspend fun finish(
        scope: AccessScope,
        saving: Saving,
        media: Media,
        walks: Collection<Walk>,
        review: List<ScanItem>,
    ): RefreshReport {
        fun report(outcome: RefreshReport.Outcome, revision: Long? = null, baseline: Boolean = false) = RefreshReport(
            outcome,
            revision,
            media.readings.map { RefreshReport.Volume(it.volume, it.full, it.rowsRead, it.membersRead) },
            media.fallback,
            saving.added,
            saving.changed,
            saving.removed,
            baseline,
            scope.tag,
        )
        if (!stillAllowed(scope, media)) {
            saving.abandon()
            return report(RefreshReport.Outcome.ACCESS_CHANGED)
        }
        if (store == null) return report(RefreshReport.Outcome.NOT_SAVED)

        walks.filter { it.finished }.forEach { saving.reconcile(it) }
        val now = clock()
        val before = saving.states
        val read = HashMap<SourceId, SourceState>()
        for (r in media.readings) {
            val source = SourceId.media(r.volume)
            val lastFull = if (r.full != null) now else before[source]?.lastFullAt
            read[source] = SourceState(source, scope.tag, r.mark.version, r.mark.generation, lastFull)
        }
        for (w in walks.filter { it.finished }) {
            // A root that couldn't be listed at all wasn't read, however far the walk "got".
            val lastFull = if (w.root in w.holes) before[w.source]?.lastFullAt else now
            read[w.source] = SourceState(w.source, WALK_SCOPE, lastFullAt = lastFull, holes = w.holes.toList())
        }
        // The trusted reader says nothing about single volumes either: their rows wait, hidden, with their checkpoints.
        val states = read.values + before.values.filter { it.source !in read }.map { it.unavailable(now) }
            .filterNot { it.unavailableSince != null && now - it.unavailableSince > FORGET_AFTER }

        fun startsBaseline(source: SourceId): Boolean {
            if (source.kind == SourceId.Kind.MEDIA && scope.media == AccessScope.Media.SELECTED) return true
            val old = before[source]
            return old?.lastFullAt == null || old.scope != (read[source]?.scope ?: old.scope)
        }

        /** What was hidden below an unreadable folder last time may be old: it is never announced as new. */
        fun wasHole(source: SourceId, path: String) = before[source]?.copy(available = true)?.shows(path) == false
        val ledger = saving.read { ledger() }?.let { known ->
            val bySource = walks.associateBy { it.root }
            val sightings = review.mapNotNull { item ->
                val source = when (val ref = item.ref) {
                    is KPath.Media -> SourceId.media(ref.volume)
                    else -> bySource.values.filter { it.holds(item.path) }.maxByOrNull { it.root.length }?.source
                } ?: return@mapNotNull null
                // Seen by a source whose reading doesn't count (fallback, lost root): a fact for next time.
                if (source !in read) return@mapNotNull null
                val old = startsBaseline(source) || wasHole(source, item.path)
                ReviewSighting(item.path, source.key, ContentVersion.of(item), baseline = old)
            }
            val seenAnywhere = review.mapTo(HashSet()) { it.path }
            val kept = states.mapTo(HashSet()) { it.source.key }
            ReviewLedger.fold(known, sightings, { source, path ->
                val state = SourceId.parse(source)?.let { read[it] }
                source !in kept || (state != null && state.shows(path) && path !in seenAnywhere)
            }, now)
        }
        if (ledger == null) return report(RefreshReport.Outcome.SAVE_FAILED)
        return when (val p = saving.publish(states, ledger)) {
            is Publication.Published -> {
                report(RefreshReport.Outcome.PUBLISHED, p.revision, read.keys.any { startsBaseline(it) })
            }

            Publication.Superseded -> {
                report(RefreshReport.Outcome.SUPERSEDED)
            }

            null -> {
                report(RefreshReport.Outcome.SAVE_FAILED)
            }
        }
    }

    /** Access is the same as at the start, and with "Selected photos" so is the selection itself. */
    private suspend fun stillAllowed(scope: AccessScope, media: Media): Boolean {
        if (access().tag != scope.tag) return false
        if (scope.media != AccessScope.Media.SELECTED) return true
        if (!media.readings.all { reader.sameMembers(it.volume, it.rows) }) return false
        val shown = media.fallbackRows ?: return true
        return try {
            trusted.query(null).mapTo(HashSet()) { it.volume to it.id } == shown.mapTo(HashSet()) { it.volume to it.id }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Nobody can say whether a photo was taken back meanwhile.
            false
        }
    }

    private class Counts(var added: Int = 0, var changed: Int = 0, var removed: Int = 0)

    /** The store for one refresh. The first failure ends saving, never the refresh; a cancellation always passes. */
    private inner class Saving(private val store: InventoryStore?) {
        private var run: InventoryRun? = null
        var states: Map<SourceId, SourceState> = emptyMap()
            private set

        private val counts = HashMap<SourceId, Counts>()
        val added get() = counts.values.sumOf { it.added }
        val changed get() = counts.values.sumOf { it.changed }
        val removed get() = counts.values.sumOf { it.removed }

        suspend fun start() {
            run = attempt { begin() }
            states = read { states() }.orEmpty().associateBy { it.source }
        }

        suspend fun <T> read(block: suspend InventoryStore.() -> T): T? = if (run == null) null else attempt(block)

        /** [new] of the rows in [delta] are not known yet; for the report only. */
        suspend fun stage(source: SourceId, delta: SourceDelta, new: Int) {
            val r = run ?: return
            if (delta.isEmpty) return
            attempt { stage(r, source, delta) } ?: return
            counts.getOrPut(source) { Counts() }.let {
                it.added += new
                it.changed += delta.upserts.size - new
                it.removed += delta.removed.size
            }
        }

        /** What was staged for [source] so far is void. */
        suspend fun startOver(source: SourceId) {
            val r = run ?: return
            if (counts.remove(source) != null) attempt { unstage(r, source) }
        }

        fun changesOf(source: SourceId) = object : MediaChanges {
            override suspend fun add(delta: SourceDelta, new: Int) = stage(source, delta, new)

            override suspend fun startOver() = startOver(source)
        }

        /** The published rows of a volume as the reader compares them; null when the store can't say. */
        suspend fun published(source: SourceId): List<MediaRow>? {
            if (source !in states) return if (run == null) null else emptyList()
            return read {
                val rows = ArrayList<MediaRow>()
                eachPage(source) { page -> page.mapTo(rows) { it.toMedia(source.name) } }
                // The store orders keys as text.
                rows.apply { sortWith { a, b -> a.id.compareTo(b.id) } }
            }
        }

        /** [flagsComplete]: MediaStore showed every file, so one it doesn't list isn't a favourite. */
        suspend fun walked(walk: Walk, items: List<ScanItem>, flagsComplete: Boolean) {
            // Nothing is published for a root that is read for the first time: nothing to compare, nothing to miss.
            val known = if (walk.source in states) {
                // A path counts once, however often the walk comes by.
                val new = items.filter { walk.seen.add(it.path) }
                val published = read { rows(walk.source, items.map { it.path }) } ?: return
                walk.found += new.count { it.path in published }
                published
            } else {
                emptyMap()
            }
            val rows = items.map {
                val favourite = when {
                    it.isFavorite -> true
                    flagsComplete && it.flagsKnown -> false
                    else -> known[it.path]?.isFavorite
                }
                // The device number in an identity changes at a restart; only what is stable is worth a write.
                val inode = ContentVersion.of(it).inode?.let { n -> "ino=$n" }
                InventoryRow(it.path, it.path, it.size, it.mtimeMillis, inode, isFavorite = favourite)
            }
            val upserts = rows.filter { known[it.key] != it }
            stage(walk.source, SourceDelta(upserts, emptyList()), upserts.count { it.key !in known })
        }

        /** Everything published for a fully walked root that the walk didn't meet is gone, except below its holes. */
        suspend fun reconcile(walk: Walk) {
            if (walk.source !in states) return
            // Every published file was met: none is gone, and nobody has to go through them to know.
            if ((read { count(walk.source) } ?: return) == walk.found) return
            val state = SourceState(walk.source, WALK_SCOPE, holes = walk.holes)
            var after: String? = null
            while (true) {
                val keys = read { keys(walk.source, after, KEYS) } ?: return
                if (keys.isEmpty()) return
                after = keys.last()
                val gone = keys.filter { it !in walk.seen && state.shows(it) }
                stage(walk.source, SourceDelta(emptyList(), gone), 0)
            }
        }

        suspend fun publish(states: List<SourceState>, ledger: LedgerDelta): Publication? {
            val r = run ?: return null
            return attempt { publish(r, states, ledger) }.also { if (it is Publication.Published) run = null }
        }

        suspend fun abandon() {
            val r = run ?: return
            run = null
            // Also when this refresh was cancelled: what it staged must not wait for the next start. If even that
            // fails, the next begin() removes it; it was never visible.
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                runCatching { store?.discard(r) }
            }
        }

        private suspend fun <T> attempt(block: suspend InventoryStore.() -> T): T? {
            val s = store ?: return null
            return try {
                s.block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                abandon()
                null
            }
        }
    }

    private fun SourceState.unavailable(now: Long) = copy(available = false, unavailableSince = unavailableSince ?: now)

    companion object {
        private const val KEYS = 1_000

        /** A card or a permission that hasn't been back for this long: its rows are forgotten, only to be read anew. */
        const val FORGET_AFTER = 90L * 24 * 3_600_000

        /** A walk is always complete for what it can list; its access shows in its holes, not in a scope. */
        const val WALK_SCOPE = "walk"
    }
}
