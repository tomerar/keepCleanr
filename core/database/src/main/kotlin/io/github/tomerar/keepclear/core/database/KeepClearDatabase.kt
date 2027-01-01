// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.core.database

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * App database. MIG-1: explicit migrations only; never `fallbackToDestructiveMigration`.
 * Version history: 1 = M3 (scan index, hash cache); 2 = M6 (trash_entry, auto-migration 1→2);
 * 3 = M10 (move_job, move_file, auto-migration 2→3); 4 = review PR A (move_job.verifyBootId,
 * move_file.confirmedAt, trash_entry.deletedAtUptime; nullable columns, auto-migration 3→4); 5 = trash_entry.witnessPaths
 * (owner decision 1.3, auto-migration 4→5); 6 = move_file.verifiedBy (M17b, how a copy was verified; nullable,
 * auto-migration 5→6); 7 = move_file.verifyBootId and move_file.verifyAttach (D4, where each file's first check
 * ran; nullable, auto-migration 6→7); 8 = G1b gallery cache (`gallery_feature`, `gallery_state`; new recomputable
 * tables only, no existing column or row touched, auto-migration 7→8, C205); 9 = maintenance S3 (ADR 0016: the
 * `inventory_*` tables, recomputable by the next refresh, and `review_item` / `review_decision`; new tables only,
 * auto-migration 8→9).
 */
@Database(
    entities = [
        ScanItemEntity::class,
        ScanRunEntity::class,
        HashCacheEntity::class,
        TrashEntryEntity::class,
        MoveJobEntity::class,
        MoveFileEntity::class,
        GalleryFeatureEntity::class,
        GalleryStateEntity::class,
        InventorySourceEntity::class,
        InventoryRowEntity::class,
        InventoryStageEntity::class,
        InventoryRunEntity::class,
        InventoryMetaEntity::class,
        ReviewItemEntity::class,
        ReviewDecisionEntity::class,
    ],
    version = 9,
    exportSchema = true,
    autoMigrations = [
        AutoMigration(from = 1, to = 2),
        AutoMigration(from = 2, to = 3),
        AutoMigration(from = 3, to = 4),
        AutoMigration(from = 4, to = 5),
        AutoMigration(from = 5, to = 6),
        AutoMigration(from = 6, to = 7),
        AutoMigration(from = 7, to = 8),
        AutoMigration(from = 8, to = 9),
    ],
)
abstract class KeepClearDatabase : RoomDatabase() {
    abstract fun scanDao(): ScanDao

    abstract fun hashCacheDao(): HashCacheDao

    abstract fun trashDao(): TrashDao

    abstract fun moveDao(): MoveDao

    /** Gallery cache only; hand it to [RoomGalleryFeatureStore], never the whole database (GAL-13). */
    abstract fun galleryDao(): GalleryDao

    abstract fun inventoryDao(): InventoryDao

    companion object {
        const val NAME = "keepclear.db"

        /** Every migration ever shipped, in order. Tested by `MigrationTest`. */
        val MIGRATIONS = arrayOf<androidx.room.migration.Migration>()

        fun build(context: Context): KeepClearDatabase =
            Room.databaseBuilder(context, KeepClearDatabase::class.java, NAME)
                .addMigrations(*MIGRATIONS)
                .build()
    }
}
