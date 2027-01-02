// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.core.database

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import io.kotest.assertions.throwables.shouldThrowAny
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * S9.3: the update from schema 8 to 9 as it happens on a phone that has been in use: thousands of rows in every table,
 * a full disk, and a process that dies half way. Whatever happens, the file is either the old one or the new one, and
 * every row about the trash and the backups is in both. `MigrationTest` checks the schemas themselves.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UpgradeTest {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        KeepClearDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory(),
    )

    @get:Rule
    val folder = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val file: File get() = context.getDatabasePath(NAME)

    /** A used phone at schema 8. Returns everything in it. */
    private fun usedPhone(): Map<String, List<List<String?>>> = helper.createDatabase(NAME, 8).use { db ->
        AuthoritativeRows.insert(db)
        db.beginTransaction()
        // Every table a few thousand times over: the same row with another key.
        for (n in 2..ROWS) {
            AuthoritativeRows.tables.forEach { table -> db.copyRow(table, n) }
        }
        db.setTransactionSuccessful()
        db.endTransaction()
        AuthoritativeRows.dump(db).onEach { (table, rows) -> check(rows.size == ROWS) { "$table: ${rows.size}" } }
    }

    private fun SupportSQLiteDatabase.copyRow(table: String, n: Int) {
        val columns = query("SELECT * FROM $table LIMIT 0").use { it.columnNames.toList() }
        val values = columns.joinToString { c ->
            when (KEYS[table to c]) {
                null -> c
                'n' -> "$n"
                else -> "$c || '-$n'"
            }
        }
        execSQL("INSERT INTO $table (${columns.joinToString()}) SELECT $values FROM $table ORDER BY rowid LIMIT 1")
    }

    /** What the file holds, without KeepClear's code: its schema version and every row. */
    private fun look(at: File): Pair<Int, Map<String, List<List<String?>>>> =
        SQLiteDatabase.openDatabase(at.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery("PRAGMA integrity_check", null).use {
                it.moveToFirst()
                it.getString(0) shouldBe "ok"
            }
            db.version to AuthoritativeRows.tables.associateWith { table ->
                db.rawQuery("SELECT * FROM $table ORDER BY rowid", null).use { c ->
                    buildList {
                        while (c.moveToNext()) {
                            add((0 until c.columnCount).map { c.getColumnName(it) + "=" + c.getString(it) })
                        }
                    }
                }
            }
        }

    /** KeepClear's own way to open it, with [around] in between. */
    private fun open(around: (SupportSQLiteOpenHelper.Callback) -> SupportSQLiteOpenHelper.Callback = { it }) =
        Room.databaseBuilder(context, KeepClearDatabase::class.java, NAME)
            .addMigrations(*KeepClearDatabase.MIGRATIONS)
            .openHelperFactory { config ->
                FrameworkSQLiteOpenHelperFactory().create(
                    SupportSQLiteOpenHelper.Configuration.builder(config.context)
                        .name(config.name).callback(around(config.callback)).build(),
                )
            }.build()

    private open class Around(private val inner: SupportSQLiteOpenHelper.Callback) :
        SupportSQLiteOpenHelper.Callback(inner.version) {
        override fun onConfigure(db: SupportSQLiteDatabase) = inner.onConfigure(db)

        override fun onCreate(db: SupportSQLiteDatabase) = inner.onCreate(db)

        override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) =
            inner.onUpgrade(db, oldVersion, newVersion)

        override fun onDowngrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) =
            inner.onDowngrade(db, oldVersion, newVersion)

        override fun onOpen(db: SupportSQLiteDatabase) = inner.onOpen(db)
    }

    private fun KeepClearDatabase.useIt() = try {
        runBlocking { inventoryDao().stagedRows() }
    } finally {
        close()
    }

    @Test
    fun `a used phone keeps every row, and the new tables start empty`() {
        val before = usedPhone()
        open().useIt() shouldBe 0
        look(file) shouldBe (9 to before)
    }

    @Test
    fun `a disk that is full leaves the old file whole, and the next start updates it`() {
        val before = usedPhone()
        shouldThrowAny {
            open { inner ->
                object : Around(inner) {
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                        // SQLite refuses to let the file grow from here on: "database or disk is full".
                        db.query("PRAGMA max_page_count = 1").use { it.moveToFirst() }
                        super.onUpgrade(db, oldVersion, newVersion)
                    }
                }
            }.useIt()
        }.stackTraceToString().contains("SQLITE_FULL") shouldBe true
        look(file) shouldBe (8 to before)
        open().useIt() shouldBe 0
        look(file) shouldBe (9 to before)
    }

    @Test
    fun `a process that dies in the middle of the update finds the old file whole`() {
        val before = usedPhone()
        val killed = folder.newFolder()
        open { inner ->
            object : Around(inner) {
                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                    super.onUpgrade(db, oldVersion, newVersion)
                    // All statements ran, nothing is committed: what the storage holds at this moment.
                    file.parentFile!!.listFiles { f -> f.name.startsWith(NAME) }!!.forEach {
                        it.copyTo(File(killed, it.name))
                    }
                }
            }
        }.useIt()
        file.parentFile!!.listFiles { f -> f.name.startsWith(NAME) }!!.forEach { it.delete() }
        killed.listFiles()!!.forEach { it.copyTo(File(file.parentFile, it.name), overwrite = true) }
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use { it.version shouldBe 8 }
        look(file) shouldBe (8 to before)
        open().useIt() shouldBe 0
        look(file) shouldBe (9 to before)
    }

    @Test
    fun `an older KeepClear refuses a newer file and leaves it as it is`() {
        val before = usedPhone()
        open().useIt()
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use { it.version = 10 }
        shouldThrowAny { open().useIt() }
        look(file) shouldBe (10 to before)
    }

    private companion object {
        const val NAME = "upgrade-test"
        const val ROWS = 2_000

        /** What makes a row another one: a number, or the same text with a number behind it. */
        val KEYS = mapOf(
            ("scan_run" to "id") to 'n',
            ("scan_item" to "path") to 't',
            ("scan_item" to "refValue") to 't',
            ("hash_cache" to "path") to 't',
            ("trash_entry" to "id") to 't',
            ("trash_entry" to "trashedPath") to 't',
            ("trash_entry" to "originalPath") to 't',
            ("move_job" to "id") to 't',
            ("move_file" to "fileIndex") to 'n',
            ("move_file" to "sourcePath") to 't',
        )
    }
}
