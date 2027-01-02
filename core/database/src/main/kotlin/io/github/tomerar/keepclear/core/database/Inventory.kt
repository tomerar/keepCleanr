// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.core.database

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.RoomRawQuery
import androidx.room.Upsert
import androidx.room.withTransaction
import io.github.tomerar.keepclear.engine.scan.inventory.Arrival
import io.github.tomerar.keepclear.engine.scan.inventory.ContentVersion
import io.github.tomerar.keepclear.engine.scan.inventory.InventoryRow
import io.github.tomerar.keepclear.engine.scan.inventory.InventoryRun
import io.github.tomerar.keepclear.engine.scan.inventory.InventoryStore
import io.github.tomerar.keepclear.engine.scan.inventory.LedgerDelta
import io.github.tomerar.keepclear.engine.scan.inventory.Publication
import io.github.tomerar.keepclear.engine.scan.inventory.ReviewDecision
import io.github.tomerar.keepclear.engine.scan.inventory.ReviewEntry
import io.github.tomerar.keepclear.engine.scan.inventory.SourceDelta
import io.github.tomerar.keepclear.engine.scan.inventory.SourceId
import io.github.tomerar.keepclear.engine.scan.inventory.SourceState

/**
 * The published checkpoint of one source (ADR 0016). [published] is false for a source that was only staged so far:
 * it has an id for its staged rows and is invisible. [holes] are folders joined with "//", which no path contains (a
 * file name can hold a line break, but never a slash).
 */
@Entity(tableName = "inventory_source", indices = [Index("sourceKey", unique = true)])
data class InventorySourceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sourceKey: String,
    val published: Boolean,
    val scope: String,
    val version: String?,
    val generation: Long?,
    val lastFullAt: Long?,
    val available: Boolean,
    val unavailableSince: Long?,
    val holes: String,
)

/**
 * One published row. [path] is null when it is the row's own key (a walked file), so it isn't stored twice.
 * [isFavorite] is null while nobody could say.
 */
@Entity(tableName = "inventory_row", primaryKeys = ["source", "rowKey"], indices = [Index("path")])
data class InventoryRowEntity(
    val source: Long,
    val rowKey: String,
    val path: String?,
    val size: Long,
    val mtimeMillis: Long,
    val identity: String?,
    val mime: String?,
    val isFavorite: Boolean?,
    val isTrashed: Boolean,
    val generation: Long?,
)

/** What a run wants to change; no query but the publishing one reads it. [removal]: the row is gone. */
@Entity(tableName = "inventory_stage", primaryKeys = ["run", "source", "rowKey"])
data class InventoryStageEntity(
    val run: Long,
    val source: Long,
    val rowKey: String,
    val removal: Boolean,
    val path: String?,
    val size: Long,
    val mtimeMillis: Long,
    val identity: String?,
    val mime: String?,
    val isFavorite: Boolean?,
    val isTrashed: Boolean,
    val generation: Long?,
)

/** A run being prepared. Gone when it was published, dropped, or replaced by a later one. */
@Entity(tableName = "inventory_run")
data class InventoryRunEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val base: Long,
)

/** One row (id 0): the published revision, which every publication has to find unchanged. */
@Entity(tableName = "inventory_meta")
data class InventoryMetaEntity(
    @PrimaryKey val id: Int = 0,
    val revision: Long,
)

/** What refreshes know about a file in the review area. Written only by a publication. */
@Entity(tableName = "review_item")
data class ReviewItemEntity(
    @PrimaryKey val path: String,
    val source: String,
    val size: Long,
    val mtimeSeconds: Long,
    val inode: Long?,
    val arrival: String,
    val firstSeenAt: Long,
    val versionSeenAt: Long,
)

/** What the user decided about one version of a file. Written only by the user's tap. */
@Entity(tableName = "review_decision")
data class ReviewDecisionEntity(
    @PrimaryKey val path: String,
    val size: Long,
    val mtimeSeconds: Long,
    val inode: Long?,
    val kind: String,
    val decidedAt: Long,
    val dueAt: Long?,
)

/** One row of [InventoryDao.flags]. */
data class FavouriteFlag(val path: String, val source: String, val isFavorite: Boolean)

@Dao
interface InventoryDao {
    @Query("SELECT revision FROM inventory_meta WHERE id = 0")
    suspend fun revision(): Long?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun createMeta(meta: InventoryMetaEntity)

    /** The compare-and-set every publication depends on: 0 when someone else published first. */
    @Query("UPDATE inventory_meta SET revision = revision + 1 WHERE id = 0 AND revision = :expected")
    suspend fun claim(expected: Long): Int

    @Insert
    suspend fun createRun(run: InventoryRunEntity): Long

    @Query("SELECT COUNT(*) FROM inventory_run WHERE id = :run")
    suspend fun hasRun(run: Long): Int

    @Query("DELETE FROM inventory_run")
    suspend fun dropRuns()

    @Query("DELETE FROM inventory_run WHERE id = :run")
    suspend fun dropRun(run: Long)

    @Query("DELETE FROM inventory_stage")
    suspend fun dropStages()

    @Query("DELETE FROM inventory_stage WHERE run = :run")
    suspend fun dropStage(run: Long)

    @Query("SELECT COUNT(*) FROM inventory_stage")
    suspend fun stagedRows(): Int

    @Query("SELECT * FROM inventory_source WHERE published = 1 ORDER BY id")
    suspend fun sources(): List<InventorySourceEntity>

    @Query("SELECT * FROM inventory_source WHERE sourceKey = :key")
    suspend fun source(key: String): InventorySourceEntity?

    @Query("SELECT id FROM inventory_source WHERE sourceKey = :key AND published = 1")
    suspend fun publishedId(key: String): Long?

    @Insert
    suspend fun createSource(source: InventorySourceEntity): Long

    @Upsert
    suspend fun putSource(source: InventorySourceEntity)

    /** How many were dropped. */
    @Query("DELETE FROM inventory_source WHERE id NOT IN (:keep)")
    suspend fun dropSourcesExcept(keep: List<Long>): Int

    @Query("DELETE FROM inventory_row WHERE source NOT IN (SELECT id FROM inventory_source)")
    suspend fun dropRowsWithoutSource()

    /** What was prepared for sources that were never published. */
    @Query("DELETE FROM inventory_row WHERE source IN (SELECT id FROM inventory_source WHERE published = 0)")
    suspend fun dropUnpublishedRows()

    @Query("DELETE FROM inventory_row WHERE source = :source")
    suspend fun dropRows(source: Long)

    @Query("DELETE FROM inventory_row WHERE source = :source AND rowKey IN (:keys)")
    suspend fun dropRows(source: Long, keys: List<String>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putRows(rows: List<InventoryRowEntity>)

    @Query("DELETE FROM inventory_stage WHERE run = :run AND source = :source")
    suspend fun dropStage(run: Long, source: Long)

    /** Rows of a run that isn't published yet, wherever they wait. */
    @Query(
        "SELECT (SELECT COUNT(*) FROM inventory_stage) + (SELECT COUNT(*) FROM inventory_row " +
            "WHERE source IN (SELECT id FROM inventory_source WHERE published = 0))",
    )
    suspend fun waitingRows(): Int

    /** One page of a source's rows in key order; pages keep the cursor window small. */
    @Query("SELECT * FROM inventory_row WHERE source = :source AND rowKey > :after ORDER BY rowKey LIMIT :limit")
    suspend fun rows(source: Long, after: String, limit: Int): List<InventoryRowEntity>

    @Query("SELECT COUNT(*) FROM inventory_row WHERE source = :source")
    suspend fun count(source: Long): Int

    @RawQuery
    suspend fun rows(query: RoomRawQuery): List<InventoryRowEntity>

    @Query("SELECT rowKey FROM inventory_row WHERE source = :source AND rowKey > :after ORDER BY rowKey LIMIT :limit")
    suspend fun keys(source: Long, after: String, limit: Int): List<String>

    @Query("SELECT COUNT(*) FROM inventory_row")
    suspend fun countRows(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun stage(rows: List<InventoryStageEntity>)

    @Query(
        "INSERT OR REPLACE INTO inventory_row " +
            "(source, rowKey, path, size, mtimeMillis, identity, mime, isFavorite, isTrashed, generation) " +
            "SELECT source, rowKey, path, size, mtimeMillis, identity, mime, isFavorite, isTrashed, generation " +
            "FROM inventory_stage WHERE run = :run AND removal = 0",
    )
    suspend fun applyUpserts(run: Long)

    @Query(
        "DELETE FROM inventory_row WHERE rowid IN (SELECT r.rowid FROM inventory_stage s " +
            "CROSS JOIN inventory_row r ON r.source = s.source AND r.rowKey = s.rowKey " +
            "WHERE s.run = :run AND s.removal = 1)",
    )
    suspend fun applyRemovals(run: Long)

    @Query("SELECT * FROM review_item")
    suspend fun reviewItems(): List<ReviewItemEntity>

    @Upsert
    suspend fun putReviewItems(items: List<ReviewItemEntity>)

    @Query("DELETE FROM review_item WHERE path IN (:paths)")
    suspend fun dropReviewItems(paths: List<String>)

    @Query("SELECT * FROM review_decision")
    suspend fun decisions(): List<ReviewDecisionEntity>

    @Upsert
    suspend fun putDecisions(decisions: List<ReviewDecisionEntity>)

    @Query("DELETE FROM review_decision WHERE path IN (:paths)")
    suspend fun dropDecisions(paths: List<String>)

    /** S8b: a reminder can be about a file anywhere, so only one that no source knows any more is forgotten. */
    @Query(
        "DELETE FROM review_decision WHERE decidedAt < :before AND path NOT IN (SELECT path FROM review_item) " +
            "AND path NOT IN (SELECT COALESCE(path, rowKey) FROM inventory_row)",
    )
    suspend fun dropOldDecisions(before: Long)

    /** Every favourite flag an available source has for [paths]; its unreadable folders are the caller's check. */
    @Query(
        "SELECT path, source, isFavorite FROM (" +
            "SELECT r.path AS path, s.sourceKey AS source, r.isFavorite AS isFavorite FROM inventory_row r " +
            "JOIN inventory_source s ON s.id = r.source " +
            "WHERE r.path IN (:paths) AND s.published = 1 AND s.available = 1 " +
            "UNION ALL SELECT r.rowKey, s.sourceKey, r.isFavorite FROM inventory_source s " +
            "JOIN inventory_row r ON r.source = s.id " +
            "WHERE r.rowKey IN (:paths) AND r.path IS NULL AND s.published = 1 AND s.available = 1" +
            ") WHERE isFavorite IS NOT NULL",
    )
    suspend fun flags(paths: List<String>): List<FavouriteFlag>
}

/**
 * The inventory in the app database (ADR 0016, schema 9). Everything a run stages stays invisible until [publish],
 * which writes rows, checkpoints, the review ledger and the next revision in one transaction, or nothing at all. No
 * transaction is open while storage is read: staging commits small batches of its own.
 *
 * Changes of a published source wait in the stage table. The rows of a source that was never published need no second
 * copy (S9): they wait in place, under a source that is marked as not published, which no query answers for. Publishing
 * sets that mark. Until then the next [begin] removes them, like everything else that was staged.
 */
class RoomInventoryStore(private val db: KeepClearDatabase) : InventoryStore {
    private val dao = db.inventoryDao()

    override suspend fun begin(): InventoryRun = db.withTransaction {
        dao.dropStages()
        dao.dropUnpublishedRows()
        dao.dropRuns()
        dao.createMeta(InventoryMetaEntity(revision = 0))
        val base = checkNotNull(dao.revision())
        InventoryRun(dao.createRun(InventoryRunEntity(base = base)), base)
    }

    override suspend fun states(): List<SourceState> = dao.sources().mapNotNull { it.toState() }

    override suspend fun rows(source: SourceId, after: String?, limit: Int): List<InventoryRow> {
        val id = dao.publishedId(source.key) ?: return emptyList()
        // A cursor makes a new text for every cell; the type is the same few words in every row.
        val types = HashMap<String, String>()
        return dao.rows(id, after.orEmpty(), limit).map { row ->
            row.toRow().let { it.copy(mime = it.mime?.let { type -> types.getOrPut(type) { type } }) }
        }
    }

    override suspend fun rows(source: SourceId, keys: List<String>): Map<String, InventoryRow> {
        val id = dao.publishedId(source.key) ?: return emptyMap()
        return keys.chunked(CHUNK).flatMap { dao.rows(among(id, it)) }.associate { it.rowKey to it.toRow() }
    }

    override suspend fun count(source: SourceId): Int = dao.publishedId(source.key)?.let { dao.count(it) } ?: 0

    /**
     * The rows of [source] among [keys]. Written by hand because of the order: the library makes room for one more
     * value at every new highest position, so 500 values bound from the first to the last are copied 500 times (about
     * 2 kB for every file of a scan). From the last to the first they are never copied.
     */
    private fun among(source: Long, keys: List<String>) = RoomRawQuery(
        "SELECT * FROM inventory_row WHERE source = ? AND rowKey IN (" + keys.joinToString(",") { "?" } + ")",
    ) { statement ->
        for (i in keys.indices.reversed()) statement.bindText(i + 2, keys[i])
        statement.bindLong(1, source)
    }

    override suspend fun keys(source: SourceId, after: String?, limit: Int): List<String> {
        val id = dao.publishedId(source.key) ?: return emptyList()
        return dao.keys(id, after.orEmpty(), limit)
    }

    override suspend fun ledger(): Map<String, ReviewEntry> =
        dao.reviewItems().mapNotNull { it.toEntry() }.associateBy { it.path }

    override suspend fun stage(run: InventoryRun, source: SourceId, delta: SourceDelta) {
        prepare(run, source, delta.removed) { id, published, keys ->
            if (published) {
                dao.stage(keys.map { InventoryRow(it, it, 0, 0).toStage(run.id, id, removal = true) })
            } else {
                dao.dropRows(id, keys)
            }
        }
        prepare(run, source, delta.upserts) { id, published, rows ->
            if (published) {
                dao.stage(
                    rows.map {
                        it.toStage(run.id, id, false)
                    },
                )
            } else {
                dao.putRows(rows.map { it.toRow(id) })
            }
        }
    }

    /** Writes [all] in small transactions of their own, unless the run was dropped by a later [begin]. */
    private suspend fun <T> prepare(
        run: InventoryRun,
        source: SourceId,
        all: List<T>,
        write: suspend (id: Long, published: Boolean, chunk: List<T>) -> Unit,
    ) {
        for (chunk in all.chunked(CHUNK)) {
            db.withTransaction {
                // Nothing more to prepare then, and publishing will say so.
                if (dao.hasRun(run.id) == 0) return@withTransaction
                val known = dao.source(source.key)
                write(known?.id ?: dao.createSource(unpublished(source)), known?.published == true, chunk)
            }
        }
    }

    override suspend fun unstage(run: InventoryRun, source: SourceId) = db.withTransaction {
        // Rows of a source that isn't published yet belong to the run there is now, which may be a later one.
        if (dao.hasRun(run.id) == 0) return@withTransaction
        val known = dao.source(source.key) ?: return@withTransaction
        if (known.published) dao.dropStage(run.id, known.id) else dao.dropRows(known.id)
    }

    override suspend fun publish(run: InventoryRun, states: List<SourceState>, ledger: LedgerDelta): Publication =
        db.withTransaction {
            val current = dao.hasRun(run.id) == 1 && dao.claim(run.base) == 1
            if (current) {
                dao.applyRemovals(run.id)
                dao.applyUpserts(run.id)
                val kept = states.map { state ->
                    val id = dao.source(state.source.key)?.id ?: dao.createSource(unpublished(state.source))
                    dao.putSource(state.toEntity(id))
                    id
                }
                if (dao.dropSourcesExcept(kept) > 0) dao.dropRowsWithoutSource()
                ledger.upserts.chunked(CHUNK).forEach { chunk -> dao.putReviewItems(chunk.map { it.toEntity() }) }
                ledger.removed.chunked(CHUNK).forEach { dao.dropReviewItems(it) }
                dao.dropStage(run.id)
                dao.dropRun(run.id)
                Publication.Published(run.base + 1)
            } else {
                drop(run)
                Publication.Superseded
            }
        }

    override suspend fun discard(run: InventoryRun) = db.withTransaction { drop(run) }

    /** Rows that wait in place belong to the run there is now; a run that was dropped before has none any more. */
    private suspend fun drop(run: InventoryRun) {
        if (dao.hasRun(run.id) == 1) dao.dropUnpublishedRows()
        dao.dropStage(run.id)
        dao.dropRun(run.id)
    }

    /**
     * Owner decision P2: favourite or not, for the paths the published inventory can answer for. A path that is
     * missing from the result is unknown (never read, hidden, or read without MediaStore), and counts as a favourite.
     */
    suspend fun favourites(paths: Collection<String>): Map<String, Boolean> = db.withTransaction {
        val states = states().associateBy { it.source.key }
        val answers = HashMap<String, Boolean>()
        for (chunk in paths.distinct().chunked(FLAG_CHUNK)) {
            // Rows below a folder nobody could read are kept but hidden: what they once said is not known now.
            for (flag in dao.flags(chunk).filter { states[it.source]?.shows(it.path) == true }) {
                // A "yes" from any source wins.
                answers.merge(flag.path, flag.isFavorite, Boolean::or)
            }
        }
        answers
    }

    private fun unpublished(source: SourceId) = InventorySourceEntity(
        sourceKey = source.key,
        published = false,
        scope = "",
        version = null,
        generation = null,
        lastFullAt = null,
        available = false,
        unavailableSince = null,
        holes = "",
    )

    private fun InventorySourceEntity.toState(): SourceState? = SourceId.parse(sourceKey)?.let {
        SourceState(
            it,
            scope,
            version,
            generation,
            lastFullAt,
            available,
            unavailableSince,
            if (holes.isEmpty()) emptyList() else holes.split(HOLE_SEPARATOR),
        )
    }

    private fun SourceState.toEntity(id: Long) = InventorySourceEntity(
        id,
        source.key,
        true,
        scope,
        version,
        generation,
        lastFullAt,
        available,
        unavailableSince,
        holes.joinToString(HOLE_SEPARATOR),
    )

    private fun InventoryRowEntity.toRow() = InventoryRow(
        rowKey,
        path ?: rowKey,
        size,
        mtimeMillis,
        identity,
        mime,
        isFavorite,
        isTrashed,
        generation,
    )

    private fun InventoryRow.toRow(source: Long) = InventoryRowEntity(
        source,
        key,
        path.takeIf { it != key },
        size,
        mtimeMillis,
        identity,
        mime,
        isFavorite,
        isTrashed,
        generation,
    )

    private fun InventoryRow.toStage(run: Long, source: Long, removal: Boolean) = InventoryStageEntity(
        run,
        source,
        key,
        removal,
        path.takeIf { it != key },
        size,
        mtimeMillis,
        identity,
        mime,
        isFavorite,
        isTrashed,
        generation,
    )

    /** An entry written by a newer version with a value this one doesn't know is left alone and not shown. */
    private fun ReviewItemEntity.toEntry(): ReviewEntry? =
        Arrival.entries.firstOrNull { it.name == arrival }?.let {
            ReviewEntry(path, source, ContentVersion(size, mtimeSeconds, inode), it, firstSeenAt, versionSeenAt)
        }

    private fun ReviewEntry.toEntity() = ReviewItemEntity(
        path,
        source,
        version.size,
        version.mtimeSeconds,
        version.inode,
        arrival.name,
        firstSeenAt,
        versionSeenAt,
    )

    private companion object {
        /** Below SQLite's limit of 999 variables per statement on old versions. */
        const val CHUNK = 500

        /** [InventoryDao.flags] names every path twice. */
        const val FLAG_CHUNK = 250
        const val HOLE_SEPARATOR = "//"
    }
}

/** The user's decisions about versions of files (ADR 0016). Separate from the scans' own records on purpose. */
class ReviewDecisions(private val db: KeepClearDatabase) {
    private val dao = db.inventoryDao()

    suspend fun all(): Map<String, ReviewDecision> = dao.decisions().mapNotNull { e ->
        ReviewDecision.Kind.entries.firstOrNull { it.name == e.kind }?.let {
            ReviewDecision(e.path, ContentVersion(e.size, e.mtimeSeconds, e.inode), it, e.decidedAt, e.dueAt)
        }
    }.associateBy { it.path }

    suspend fun put(decisions: List<ReviewDecision>) = db.withTransaction {
        decisions.chunked(CHUNK).forEach { chunk ->
            dao.putDecisions(
                chunk.map {
                    ReviewDecisionEntity(
                        it.path,
                        it.version.size,
                        it.version.mtimeSeconds,
                        it.version.inode,
                        it.kind.name,
                        it.decidedAt,
                        it.dueAt,
                    )
                },
            )
        }
    }

    suspend fun remove(paths: Collection<String>) = db.withTransaction {
        paths.chunked(CHUNK).forEach { dao.dropDecisions(it) }
    }

    /** Puts back what each path had before a decision: another decision, or none. All of it or nothing. */
    suspend fun restore(before: Map<String, ReviewDecision?>) = db.withTransaction {
        remove(before.filterValues { it == null }.keys)
        put(before.values.filterNotNull())
    }

    /** Forgets decisions made before [before] about files that no scan knows any more. */
    suspend fun forgetOld(before: Long) = dao.dropOldDecisions(before)

    private companion object {
        const val CHUNK = 500
    }
}
