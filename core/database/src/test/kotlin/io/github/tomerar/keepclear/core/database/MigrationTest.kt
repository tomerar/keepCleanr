// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.core.database

import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * MIG-1 harness: every exported schema must be openable and migrate to the current version with no
 * row loss. With only version 1 so far, this checks the schema export exists and the database can be
 * created from it; each new version adds a migrate-and-validate case here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MigrationTest {
    private companion object {
        const val LATEST = 9
        val NEW_IN_9 = listOf(
            "inventory_source",
            "inventory_row",
            "inventory_stage",
            "inventory_run",
            "inventory_meta",
            "review_item",
            "review_decision",
        )
    }

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        KeepClearDatabase::class.java,
        emptyList(),
        androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory(),
    )

    @Test
    fun `schema 1 is exported and creatable`() {
        File("schemas/${KeepClearDatabase::class.java.name}/1.json").exists() shouldBe true
        helper.createDatabase("migration-test", 1).use { db ->
            db.execSQL(
                "INSERT INTO scan_item (path, refKind, refValue, size, mtimeMillis, identity, mime, mediaId, " +
                    "isFavorite, isTrashed, source, scanRunId) " +
                    "VALUES ('/a', 'local', '/a', 1, 1, NULL, NULL, NULL, 0, 0, 'FILE_WALK', 1)",
            )
        }
        helper.runMigrationsAndValidate("migration-test", LATEST, true, *KeepClearDatabase.MIGRATIONS).use { db ->
            db.query("SELECT COUNT(*) FROM scan_item").use { c ->
                c.moveToFirst()
                c.getInt(0) shouldBe 1
            }
        }
    }

    @Test
    fun `1 to 2 adds the trash table and keeps scan rows`() {
        helper.createDatabase("m12", 1).use { db ->
            db.execSQL(
                "INSERT INTO scan_item (path, refKind, refValue, size, mtimeMillis, identity, mime, mediaId, " +
                    "isFavorite, isTrashed, source, scanRunId) VALUES ('/b', 'local', '/b', 2, 2, NULL, NULL, NULL, 0, 0, 'FILE_WALK', 1)",
            )
        }
        helper.runMigrationsAndValidate("m12", LATEST, true, *KeepClearDatabase.MIGRATIONS).use { db ->
            db.query("SELECT COUNT(*) FROM scan_item").use { c ->
                c.moveToFirst()
                c.getInt(0) shouldBe 1
            }
            db.query("SELECT COUNT(*) FROM trash_entry").use { c ->
                c.moveToFirst()
                c.getInt(0) shouldBe 0
            }
        }
    }

    @Test
    fun `2 to 3 adds the move tables and keeps trash rows`() {
        helper.createDatabase("m23", 2).use { db ->
            db.execSQL(
                "INSERT INTO trash_entry (id, originalPath, trashedPath, volumeRoot, size, mtimeMillis, sha256, " +
                    "ruleId, reason, deletedAt, expiresAt, deletedAtElapsed, bootId, state, trusted, verifiedCopy) " +
                    "VALUES ('t1', '/o', '/t', '/v', 1, 1, NULL, NULL, 'r', 1, 2, 1, 'b', 'ACTIVE', 1, NULL)",
            )
        }
        helper.runMigrationsAndValidate("m23", LATEST, true, *KeepClearDatabase.MIGRATIONS).use { db ->
            db.query("SELECT COUNT(*) FROM trash_entry").use { c ->
                c.moveToFirst()
                c.getInt(0) shouldBe 1
            }
            db.query("SELECT COUNT(*) FROM move_file").use { c ->
                c.moveToFirst()
                c.getInt(0) shouldBe 0
            }
        }
    }

    @Test
    fun `3 to 4 adds the second-pass and uptime columns as null and keeps every row (H1, M2)`() {
        helper.createDatabase("m34", 3).use { db ->
            db.execSQL(
                "INSERT INTO trash_entry (id, originalPath, trashedPath, volumeRoot, size, mtimeMillis, sha256, " +
                    "ruleId, reason, deletedAt, expiresAt, deletedAtElapsed, bootId, state, trusted, verifiedCopy) " +
                    "VALUES ('t1', '/o', '/t', '/v', 1, 1, NULL, NULL, 'r', 1, 2, 1, 'b', 'ACTIVE', 1, NULL)",
            )
            db.execSQL(
                "INSERT INTO move_job (id, targetId, targetLabel, rootRel, createdAt, state, pauseReason, targetRef) " +
                    "VALUES ('j', 't', 'USB', 'KeepClear/P', 1, 'DONE', NULL, NULL)",
            )
            db.execSQL(
                "INSERT INTO move_file (jobId, fileIndex, source, sourcePath, sourceSize, sourceMtime, " +
                    "sourceIdentity, relTarget, state, sourceSha256, attempts, failReason, verifiedAt, nameChanged, " +
                    "reusedExisting) VALUES ('j', 0, 'local:/a', '/a', 1, 1, NULL, 'KeepClear/P/a', 'VERIFIED', " +
                    "NULL, 0, NULL, 5, 0, 0)",
            )
        }
        helper.runMigrationsAndValidate("m34", LATEST, true, *KeepClearDatabase.MIGRATIONS).use { db ->
            db.query("SELECT deletedAtUptime FROM trash_entry").use { c ->
                c.moveToFirst()
                c.isNull(0) shouldBe true
            }
            db.query("SELECT verifyBootId FROM move_job").use { c ->
                c.moveToFirst()
                c.isNull(0) shouldBe true
            }
            // A file verified before this version is NOT confirmed: it must be checked again before freeing.
            db.query("SELECT confirmedAt, state FROM move_file").use { c ->
                c.moveToFirst()
                c.isNull(0) shouldBe true
                c.getString(1) shouldBe "VERIFIED"
            }
        }
    }

    @Test
    fun `4 to 5 adds witness paths as null and keeps trash rows (owner decision 1-3)`() {
        helper.createDatabase("m45", 4).use { db ->
            db.execSQL(
                "INSERT INTO trash_entry (id, originalPath, trashedPath, volumeRoot, size, mtimeMillis, sha256, " +
                    "ruleId, reason, deletedAt, expiresAt, deletedAtElapsed, bootId, state, trusted, verifiedCopy, " +
                    "deletedAtUptime) VALUES ('t1', '/o', '/t', '/v', 1, 1, NULL, NULL, 'r', 1, 2, 1, 'b', 'ACTIVE', " +
                    "1, NULL, 5)",
            )
        }
        helper.runMigrationsAndValidate("m45", LATEST, true, *KeepClearDatabase.MIGRATIONS).use { db ->
            db.query("SELECT witnessPaths, deletedAtUptime FROM trash_entry").use { c ->
                c.moveToFirst()
                c.isNull(0) shouldBe true
                c.getLong(1) shouldBe 5
            }
        }
    }

    @Test
    fun `5 to 6 adds the verification method as null and keeps every move row (M17b)`() {
        helper.createDatabase("m56", 5).use { db ->
            db.execSQL(
                "INSERT INTO move_job (id, targetId, targetLabel, rootRel, createdAt, state, pauseReason, targetRef, " +
                    "verifyBootId) VALUES ('j', 't', 'USB', 'KeepClear/P', 1, 'DONE', NULL, NULL, 'b')",
            )
            db.execSQL(
                "INSERT INTO move_file (jobId, fileIndex, source, sourcePath, sourceSize, sourceMtime, " +
                    "sourceIdentity, relTarget, state, sourceSha256, attempts, failReason, verifiedAt, nameChanged, " +
                    "reusedExisting, confirmedAt) VALUES ('j', 0, 'local:/a', '/a', 1, 1, NULL, 'KeepClear/P/a', " +
                    "'VERIFIED', NULL, 0, NULL, 5, 0, 0, 7)",
            )
        }
        helper.runMigrationsAndValidate("m56", LATEST, true, *KeepClearDatabase.MIGRATIONS).use { db ->
            // An older copy keeps its state and confirmation; how it was verified is simply not known.
            db.query("SELECT verifiedBy, confirmedAt, state FROM move_file").use { c ->
                c.moveToFirst()
                c.isNull(0) shouldBe true
                c.getLong(1) shouldBe 7
                c.getString(2) shouldBe "VERIFIED"
            }
        }
    }

    @Test
    fun `6 to 7 adds the per-file first-check boot and drive stamp as null, keeping every move row (D4)`() {
        helper.createDatabase("m67", 6).use { db ->
            db.execSQL(
                "INSERT INTO move_job (id, targetId, targetLabel, rootRel, createdAt, state, pauseReason, targetRef, " +
                    "verifyBootId) VALUES ('j', 't', 'USB', 'KeepClear/P', 1, 'DONE', NULL, NULL, 'b')",
            )
            db.execSQL(
                "INSERT INTO move_file (jobId, fileIndex, source, sourcePath, sourceSize, sourceMtime, " +
                    "sourceIdentity, relTarget, state, sourceSha256, attempts, failReason, verifiedAt, nameChanged, " +
                    "reusedExisting, confirmedAt, verifiedBy) VALUES ('j', 0, 'local:/a', '/a', 1, 1, NULL, " +
                    "'KeepClear/P/a', 'VERIFIED', NULL, 0, NULL, 5, 0, 0, NULL, 'READ_BACK')",
            )
        }
        helper.runMigrationsAndValidate("m67", LATEST, true, *KeepClearDatabase.MIGRATIONS).use { db ->
            // An older copy keeps everything; where its first check ran is simply not known (the job's boot id).
            db.query("SELECT verifyBootId, verifyAttach, verifiedBy, state FROM move_file").use { c ->
                c.moveToFirst()
                c.isNull(0) shouldBe true
                c.isNull(1) shouldBe true
                c.getString(2) shouldBe "READ_BACK"
                c.getString(3) shouldBe "VERIFIED"
            }
            db.query("SELECT verifyBootId FROM move_job").use { c ->
                c.moveToFirst()
                c.getString(0) shouldBe "b"
            }
        }
    }

    @Test
    fun `7 to 8 adds only the empty gallery cache and keeps every authoritative row intact (C205, T-G12)`() {
        File("schemas/${KeepClearDatabase::class.java.name}/8.json").exists() shouldBe true
        val before = helper.createDatabase("m78", 7).use { db ->
            AuthoritativeRows.insert(db)
            AuthoritativeRows.dump(db)
        }
        before.values.forEach { it.size shouldBe 1 }
        helper.runMigrationsAndValidate("m78", LATEST, true, *KeepClearDatabase.MIGRATIONS).use { db ->
            AuthoritativeRows.dump(db) shouldBe before
            listOf("gallery_feature", "gallery_state").forEach { table ->
                db.query("SELECT COUNT(*) FROM $table").use { c ->
                    c.moveToFirst()
                    c.getInt(0) shouldBe 0
                }
            }
        }
    }

    @Test
    fun `8 to 9 adds only empty inventory and review tables and keeps every other row intact (ADR 0016)`() {
        File("schemas/${KeepClearDatabase::class.java.name}/9.json").exists() shouldBe true
        val before = helper.createDatabase("m89", 8).use { db ->
            AuthoritativeRows.insert(db)
            AuthoritativeRows.dump(db)
        }
        before.values.forEach { it.size shouldBe 1 }
        helper.runMigrationsAndValidate("m89", LATEST, true, *KeepClearDatabase.MIGRATIONS).use { db ->
            AuthoritativeRows.dump(db) shouldBe before
            NEW_IN_9.forEach { table ->
                db.query("SELECT COUNT(*) FROM $table").use { c ->
                    c.moveToFirst()
                    c.getInt(0) shouldBe 0
                }
            }
        }
    }

    @Test
    fun `destructive fallback is never configured`() {
        val source = File("src/main/kotlin/io/github/tomerar/keepclear/core/database/KeepClearDatabase.kt").readText()
        source.contains("fallbackToDestructive" + "Migration(") shouldBe false
    }
}
