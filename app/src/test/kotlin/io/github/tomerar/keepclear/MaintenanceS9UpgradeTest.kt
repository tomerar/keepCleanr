// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import io.github.tomerar.keepclear.MaintenancePhone.Companion.ROOT
import io.github.tomerar.keepclear.MaintenancePhone.Companion.lines
import io.github.tomerar.keepclear.core.database.KeepClearDatabase
import io.github.tomerar.keepclear.core.safety.ActionPlan
import io.github.tomerar.keepclear.core.safety.ExecutionReport
import io.github.tomerar.keepclear.core.safety.OpKind
import io.github.tomerar.keepclear.core.safety.PlannedOp
import io.github.tomerar.keepclear.core.storage.KPath
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * S9.3: a phone that has been used with the version before the inventory (database 8) gets this one. Everything the user
 * decided and everything that brings files back is still there and still works: settings, kept places, the trash and the
 * records of backups. `UpgradeTest` checks the file itself.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], shadows = [AllFilesSwitch::class])
class MaintenanceS9UpgradeTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var p: MaintenancePhone
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val file: File get() = context.getDatabasePath(KeepClearDatabase.NAME)
    private val kept = "$ROOT/Download/keep"
    private val thrown = "$ROOT/Download/old.zip"

    @Before
    fun setUp() {
        p = start(null)
    }

    @After
    fun tearDown() = p.close()

    private fun start(earlier: MaintenancePhone?) = MaintenancePhone(tmp.newFolder(), earlier).also {
        it.app.databaseFactory = { context -> KeepClearDatabase.build(context) }
        it.app.testMode.turnOff()
    }

    private fun trash(path: String): ExecutionReport.Ran = runBlocking {
        val s = p.files.stat(KPath.Local(path))!!
        val op = PlannedOp(s.path, path, OpKind.TRASH, false, s.size, s.mtimeMillis, s.identity)
        p.app.executor().run(ActionPlan("p", listOf(op), "clean").confirm(1, p.app.sessionId)) as ExecutionReport.Ran
    }

    /** Every setting KeepClear has written on this phone, by file, without the clocks that move on by themselves. */
    private fun settings() = File(context.applicationInfo.dataDir, "shared_prefs").listFiles().orEmpty()
        .map { it.nameWithoutExtension }.associateWith {
            context.getSharedPreferences(it, 0).all.filterKeys { key -> CLOCKS.none(key::startsWith) }
        }
        .filterValues { it.isNotEmpty() }

    private fun sql(block: SQLiteDatabase.() -> Unit) =
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use(block)

    /**
     * Uses the phone for a while, then makes its database the one of version 8: 9 only added tables, so without them
     * and with 8's own stamp it is exactly the file that version left behind (Room refuses anything else).
     */
    private fun usedWithVersion8() {
        (1..40).forEach { p.add("$ROOT/Pictures/Screenshots/$it.png", mime = "image/png", favorite = it == 5) }
        (1..5).forEach { p.add("$kept/$it.zip", size = 2_000L + it) }
        p.add(thrown, size = 9_000)
        scanned()
        assertTrue(p.app.userChoices.keep(kept))
        p.app.maintenancePrefs.goalBytes = 5_000_000_000
        assertEquals(1, trash(thrown).done.size)
        p.media.truth().filter { it.path == thrown }.forEach { p.media.delete(it.id) } // as MediaStore does
        p.app.database.openHelper.writableDatabase.apply {
            execSQL(
                "INSERT INTO move_job (id, targetId, targetLabel, rootRel, createdAt, state, pauseReason, " +
                    "targetRef, verifyBootId) VALUES ('j', 'usb', 'USB', 'KeepClear/Phone', 1, 'DONE', NULL, " +
                    "'tree:x', 'boot')",
            )
            execSQL(
                "INSERT INTO move_file (jobId, fileIndex, source, sourcePath, sourceSize, sourceMtime, " +
                    "sourceIdentity, relTarget, state, sourceSha256, attempts, failReason, verifiedAt, nameChanged, " +
                    "reusedExisting, confirmedAt, verifiedBy, verifyBootId, verifyAttach) VALUES ('j', 0, " +
                    "'local:$ROOT/DCIM/a.jpg', '$ROOT/DCIM/a.jpg', 1, 2, NULL, 'KeepClear/Phone/a.jpg', 'VERIFIED', " +
                    "'${"ef".repeat(32)}', 1, NULL, 5, 0, 0, 7, 'READ_BACK', 'boot', 'attach')",
            )
        }
        p.close()
        sql {
            listOf("source", "row", "stage", "run", "meta").forEach { execSQL("DROP TABLE inventory_$it") }
            listOf("item", "decision").forEach { execSQL("DROP TABLE review_$it") }
            execSQL("UPDATE room_master_table SET identity_hash = '$HASH_8'")
            version = 8
        }
    }

    /** What has to be there after every start, whatever happened to the one before. */
    private fun assertNothingLost(before: Map<String, Map<String, Any?>>) {
        before.forEach { (name, values) ->
            assertEquals(name, values, settings().getValue(name).filterKeys(values::containsKey))
        }
        assertEquals(setOf(kept), p.app.userChoices.state.value.kept)
        assertEquals(5_000_000_000, p.app.maintenancePrefs.goalBytes)
        assertEquals("a kept place is refused at the choke point", 0, trash("$kept/1.zip").done.size)
        assertTrue(p.files.exists("$kept/1.zip"))
        runBlocking {
            assertEquals(listOf(thrown), p.app.trashManager.entries().map { it.originalPath })
            val backup = p.app.moveController.store
            assertEquals(listOf("j"), backup.jobs().map { it.id })
            assertEquals(listOf(7L), backup.files("j").map { it.confirmedAt })
        }
    }

    /** Home after a start: it looks at the access it has and reads the phone. */
    private fun scanned() = p.home().also {
        it.refresh()
        p.awaitShown(it)
    }

    private fun revision() = runBlocking { p.app.database.inventoryDao().revision() ?: 0 }

    private fun assertShowsTheTruth() {
        val home = scanned()
        assertEquals(p.truth(), home.state.value.summary?.lines())
    }

    @Test
    fun `everything is there after the update, and the trash still gives its file back`() {
        usedWithVersion8()
        val before = settings()
        p = start(p)
        assertNothingLost(before)
        assertEquals("the inventory starts empty", 0L, revision())
        assertShowsTheTruth()
        assertEquals(1L, revision())
        assertNothingLost(before)
        val e = runBlocking { p.app.trashManager.entries() }.single()
        val back = PlannedOp(KPath.Local(e.trashedPath), e.trashedPath, OpKind.RESTORE, false, e.size, e.mtimeMillis)
        val report = runBlocking {
            p.app.executor().run(ActionPlan("r", listOf(back), "restore").confirm(2, p.app.sessionId))
        }
        assertEquals(1, (report as ExecutionReport.Ran).done.size)
        assertEquals(9_000L, p.files.contentOf(thrown)!!.size)
    }

    @Test
    fun `a disk that is full during the first scan after the update costs nothing but the saving`() {
        usedWithVersion8()
        val before = settings()
        p = start(p)
        p.app.database.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER full BEFORE INSERT ON inventory_row BEGIN SELECT RAISE(ABORT, 'disk full'); END",
        )
        assertShowsTheTruth()
        assertEquals(0L, revision())
        assertNothingLost(before)
        p.close()
        sql { execSQL("DROP TRIGGER full") }
        p = start(p)
        assertShowsTheTruth()
        assertEquals(1L, revision())
        assertNothingLost(before)
        assertEquals(0, runBlocking { p.app.database.inventoryDao().waitingRows() })
    }

    @Test
    fun `a version that is too old for the file says so and changes nothing`() {
        usedWithVersion8()
        p = start(p)
        scanned()
        p.close()
        sql { version = 10 } // as if a later KeepClear had been here
        p = start(p)
        assertTrue(runCatching { runBlocking { p.app.trashManager.entries() } }.isFailure)
        sql {
            assertEquals(10, version)
            version = 9
        }
        p.close()
        p = start(p)
        assertEquals(listOf(thrown), runBlocking { p.app.trashManager.entries() }.map { it.originalPath })
    }

    private companion object {
        /** When the phone was last looked at, and the marks the trash measures its 30 days with. */
        val CLOCKS = listOf("lastCheckedAt", "waiting", "uptime", "mark")

        /** `identityHash` in `schemas/…/8.json`. */
        const val HASH_8 = "b620d970806da09015c3626480dd91ff"
    }
}
