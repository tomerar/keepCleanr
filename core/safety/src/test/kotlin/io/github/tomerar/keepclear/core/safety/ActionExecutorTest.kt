// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.core.safety

import io.github.tomerar.keepclear.core.hash.Sha256
import io.github.tomerar.keepclear.core.storage.FakeStorageGateway
import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.core.storage.StorageException
import io.github.tomerar.keepclear.core.storage.StorageGateway
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test

class ActionExecutorTest {
    private val fake = FakeStorageGateway(caseInsensitive = true)
    private val protectedPaths = ProtectedPaths()
    private val handler = RecordingHandler(moveToTrash = true)

    private fun executor(dryRun: Boolean = false, h: ActionHandler = handler) =
        ActionExecutor(fake, SafetyGuard(protectedPaths), protectedPaths, h, SESSION, dryRun = dryRun)

    private val a = "$ROOT/DCIM/Camera/a.jpg"
    private val b = "$ROOT/DCIM/Camera/b.jpg"

    init {
        fake.addFile(a, size = 1000, mtime = 10)
        fake.addFile(b, size = 2000, mtime = 20)
    }

    private fun ran(report: ExecutionReport) = report as ExecutionReport.Ran

    @Test
    fun `performs confirmed ops through the handler`(): Unit = runBlocking {
        val report = ran(executor().run(plan(fake.op(a), fake.op(b))))
        report.done.size shouldBe 2
        fake.exists(a) shouldBe false
        fake.files("$ROOT/.KeepClearTrash").size shouldBe 2
    }

    @Test
    fun `unconfirmed plan never reaches the handler (SAFETY-1)`(): Unit = runBlocking {
        executor().run(ActionPlan("p", listOf(fake.op(a)), "t")).shouldBeInstanceOf<ExecutionReport.Rejected>()
        handler.performed.shouldBeEmpty()
        fake.exists(a) shouldBe true
    }

    @Test
    fun `dry run simulates and changes nothing (SAFETY-9)`(): Unit = runBlocking {
        val report = ran(executor(dryRun = true).run(plan(fake.op(a))))
        report.results.single().shouldBeInstanceOf<OpResult.Simulated>()
        handler.performed.shouldBeEmpty()
        fake.exists(a) shouldBe true
    }

    @Test
    fun `turning dry run on mid-plan stops every remaining operation (SAFETY-9)`(): Unit = runBlocking {
        var testMode = false
        val executor = ActionExecutor(
            fake,
            SafetyGuard(protectedPaths),
            protectedPaths,
            handler,
            SESSION,
            isDryRun = { testMode },
            onResult = { testMode = true }, // switched on right after the first operation
        )
        val report = ran(executor.run(plan(fake.op(a), fake.op(b))))
        report.results[0].shouldBeInstanceOf<OpResult.Done>()
        report.results[1].shouldBeInstanceOf<OpResult.Simulated>()
        handler.performed.size shouldBe 1
        fake.exists(b) shouldBe true
    }

    @Test
    fun `a path kept while the plan runs is skipped (CLS-7)`(): Unit = runBlocking {
        val kept = mutableSetOf<String>()
        val executor = ActionExecutor(
            fake,
            SafetyGuard(protectedPaths),
            protectedPaths,
            handler,
            SESSION,
            onResult = { kept += b }, // the user keeps b right after the first operation
            keptNow = { it in kept },
        )
        val report = ran(executor.run(plan(fake.op(a), fake.op(b))))
        report.results[0].shouldBeInstanceOf<OpResult.Done>()
        (report.results[1] as OpResult.Skipped).reason shouldBe SkipReason.CONTAINS_PROTECTED
        fake.exists(b) shouldBe true
    }

    @Test
    fun `changed size or mtime is skipped (SAFETY-6, E-DEL-1)`(): Unit = runBlocking {
        val opA = fake.op(a)
        val opB = fake.op(b)
        fake.modify(a, FakeStorageGateway.Content.Virtual(1, 1001), mtime = 10)
        fake.setMtime(b, 21)
        val report = ran(executor().run(plan(opA, opB)))
        report.skipped.map { it.reason } shouldBe listOf(SkipReason.CHANGED, SkipReason.CHANGED)
        handler.performed.shouldBeEmpty()
    }

    @Test
    fun `missing file is skipped`(): Unit = runBlocking {
        val opA = fake.op(a)
        fake.delete(KPath.Local(a))
        ran(executor().run(plan(opA))).skipped.single().reason shouldBe SkipReason.MISSING
    }

    @Test
    fun `file swapped for a symlink is skipped (SEC-4, E-SEC-7)`(): Unit = runBlocking {
        val opA = fake.op(a)
        fake.delete(KPath.Local(a))
        fake.addSymlink(a, "$ROOT/Android/media/com.whatsapp/WhatsApp/Databases/msgstore.db.crypt14")
        ran(executor().run(plan(opA))).skipped.single().reason shouldBe SkipReason.SYMLINK
        handler.performed.shouldBeEmpty()
    }

    @Test
    fun `file replaced by another with same size and mtime is skipped by identity`(): Unit = runBlocking {
        val opA = fake.op(a)
        fake.delete(KPath.Local(a))
        fake.addFile(a, size = 1000, mtime = 10, seed = 999)
        ran(executor().run(plan(opA))).skipped.single().reason shouldBe SkipReason.IDENTITY_CHANGED
    }

    @Test
    fun `directory containing a protected file is refused at the choke point`(): Unit = runBlocking {
        val dir = "$ROOT/Download/old phone"
        fake.addFile("$dir/photo.jpg", size = 10)
        fake.addFile("$dir/WhatsApp/Databases/msgstore.db.crypt14", size = 10)
        ran(executor().run(plan(fake.op(dir)))).skipped.single().reason shouldBe SkipReason.CONTAINS_PROTECTED
        fake.exists("$dir/WhatsApp/Databases/msgstore.db.crypt14") shouldBe true
    }

    @Test
    fun `directory that changed after confirmation is skipped (SAFETY-6)`(): Unit = runBlocking {
        var now = 100L
        val g = FakeStorageGateway(caseInsensitive = true, clock = { now++ })
        g.mkdirs("$ROOT/Download/empty")
        val dirOp = g.op("$ROOT/Download/empty")
        g.addFile("$ROOT/Download/empty/new.pdf", size = 5)
        val ex = ActionExecutor(g, SafetyGuard(protectedPaths), protectedPaths, handler, SESSION)
        ran(ex.run(plan(dirOp))).skipped.single().reason shouldBe SkipReason.CHANGED
        g.exists("$ROOT/Download/empty/new.pdf") shouldBe true
    }

    @Test
    fun `directory containing a symlink is refused`(): Unit = runBlocking {
        val dir = "$ROOT/Download/links"
        fake.addSymlink("$dir/l", "$ROOT/DCIM")
        ran(executor().run(plan(fake.op(dir)))).skipped.single().reason shouldBe SkipReason.CONTAINS_PROTECTED
    }

    @Test
    fun `strict mode re-hashes MOVE originals (SEC-4, Q13)`(): Unit = runBlocking {
        val sha = fake.openRead(KPath.Local(a)).use { Sha256.of(it) }
        val opA = fake.op(a, OpKind.MOVE_DELETE_ORIGINAL, sha = sha)
        // Same size and mtime, different bytes: only the re-hash can catch it.
        fake.modify(a, FakeStorageGateway.Content.Virtual(12345, 1000), mtime = 10)
        ran(executor().run(plan(opA))).skipped.single().reason shouldBe SkipReason.HASH_MISMATCH
        fake.exists(a) shouldBe true
    }

    @Test
    fun `strict mode passes an unchanged original`(): Unit = runBlocking {
        val sha = fake.openRead(KPath.Local(a)).use { Sha256.of(it) }
        ran(executor().run(plan(fake.op(a, OpKind.MOVE_DELETE_ORIGINAL, sha = sha)))).done.size shouldBe 1
    }

    @Test
    fun `ENOSPC in the handler fails one op and the run continues (LOW-4)`(): Unit = runBlocking {
        var calls = 0
        val flaky = ActionHandler { op, gateway ->
            calls++
            if (calls == 1) throw StorageException.NoSpace(op.ref)
            handler.perform(op, gateway)
        }
        val report = ran(executor(h = flaky).run(plan(fake.op(a), fake.op(b))))
        report.failed.single().error.shouldBeInstanceOf<StorageException.NoSpace>()
        report.done.size shouldBe 1
    }

    @Test
    fun `revoked permission stops the remaining ops (E-PERM-2)`(): Unit = runBlocking {
        val opA = fake.op(a)
        val opB = fake.op(b)
        fake.revoke("$ROOT/DCIM")
        val report = ran(executor().run(plan(opA, opB)))
        report.failed.single().error.shouldBeInstanceOf<StorageException.PermissionDenied>()
        report.skipped.single().reason shouldBe SkipReason.STOPPED
    }

    @Test
    fun `handler sees ops only after the guard`(): Unit = runBlocking {
        val sneaky = object : StorageGateway by fake {}
        val ex = ActionExecutor(sneaky, SafetyGuard(protectedPaths), protectedPaths, handler, SESSION)
        val db = "$ROOT/Android/media/com.whatsapp/WhatsApp/Databases/msgstore.db.crypt14"
        fake.addFile(db, size = 5)
        ran(ex.run(plan(fake.op(db)))).skipped.single().reason shouldBe SkipReason.PROTECTED
        handler.performed.shouldBeEmpty()
    }

    @Test
    fun `T15 a folder renamed, swapped or made a backup after the preview leaves nothing to delete`(): Unit =
        runBlocking {
            val folder = "$ROOT/Download/old"
            val shown = "$folder/Media/clip.mp4"
            fake.addFile(shown, size = 30, mtime = 3)
            val preview = fake.op(shown)
            // Renamed: what was shown is not there any more, and where it went is protected.
            fake.rename(KPath.Local("$folder/Media"), KPath.Local(folder), "Databases")
            ran(executor().run(plan(preview))).skipped.single().reason shouldBe SkipReason.MISSING
            // Another file took the place of the one that was shown.
            fake.addFile(shown, size = 30, mtime = 3, seed = 9)
            ran(executor().run(plan(preview))).skipped.single().reason shouldBe SkipReason.IDENTITY_CHANGED
            // The folder became a backup place while the preview was open: the rules of the moment decide.
            val before = fake.op(shown)
            val now = ProtectedPaths(listOf(folder))
            val report = ran(ActionExecutor(fake, SafetyGuard(now), now, handler, SESSION).run(plan(before)))
            report.skipped.single().reason shouldBe SkipReason.PROTECTED
            handler.performed.shouldBeEmpty()
            fake.exists(shown) shouldBe true
            fake.exists("$folder/Databases/clip.mp4") shouldBe true
        }

    @Test
    fun `a protected item is skipped with a reason, the rest of the plan still runs (D5)`(): Unit = runBlocking {
        val db = "$ROOT/Android/media/com.whatsapp/WhatsApp/Databases/msgstore.db.crypt14"
        val chats = "$ROOT/Android/media/com.whatsapp/WhatsApp"
        fake.addFile(db, size = 5)
        val report = ran(executor().run(plan(fake.op(a), fake.op(db), fake.op(chats), fake.op(b))))
        report.done.map { it.op.displayPath } shouldBe listOf(a, b)
        report.skipped.map { it.op.displayPath to it.reason } shouldBe
            listOf(db to SkipReason.PROTECTED, chats to SkipReason.PROTECTED)
        handler.performed.map { it.displayPath } shouldBe listOf(a, b)
        fake.exists(db) shouldBe true
    }

    @Test
    fun `a non-storage error (database full) is reported, never thrown, and stops the run (D6)`(): Unit =
        runBlocking {
            val full = object : ActionHandler {
                override suspend fun perform(op: PlannedOp, gateway: StorageGateway) =
                    throw IllegalStateException("database or disk is full (code 13 SQLITE_FULL)")
            }
            val report = ran(executor(h = full).run(plan(fake.op(a), fake.op(b))))
            report.failed.single().op.displayPath shouldBe a
            (report.failed.single().error.cause is IllegalStateException) shouldBe true
            report.skipped.single().reason shouldBe SkipReason.STOPPED
            fake.exists(a) shouldBe true
            fake.exists(b) shouldBe true
        }

    @Test
    fun `an error in the handler's own check (veto) is reported, never thrown (D6)`(): Unit = runBlocking {
        val broken = object : ActionHandler {
            override suspend fun perform(op: PlannedOp, gateway: StorageGateway) = handler.perform(op, gateway)

            override suspend fun veto(op: PlannedOp, gateway: StorageGateway): SkipReason? =
                throw RuntimeException("Room: cannot open database")
        }
        val report = ran(executor(h = broken).run(plan(fake.op(a))))
        report.failed.single().op.displayPath shouldBe a
        handler.performed.shouldBeEmpty()
    }

    @Test
    fun `a witness with a new date, or new content of the same size and date, is gone (D6)`(): Unit =
        runBlocking {
            val shaB = fake.openRead(KPath.Local(b)).use { Sha256.of(it) }
            val witness = Witness(KPath.Local(b), b, size = 2000, mtime = 20, sha256 = shaB)
            ran(executor(dryRun = true).run(plan(fake.op(a).copy(witnesses = listOf(witness))))).results.single()
                .shouldBeInstanceOf<OpResult.Simulated>()

            // Same size, new date: the copy that stays was edited.
            fake.setMtime(b, 21)
            val dated = ran(executor().run(plan(fake.op(a).copy(witnesses = listOf(witness)))))
            (dated.results.single() as OpResult.Skipped).reason shouldBe SkipReason.WITNESS_GONE

            // Same size, same date, other bytes: only the recorded SHA-256 catches it.
            fake.modify(b, FakeStorageGateway.Content.Virtual(4242, 2000), mtime = 20)
            val swapped = ran(executor().run(plan(fake.op(a).copy(witnesses = listOf(witness)))))
            (swapped.results.single() as OpResult.Skipped).reason shouldBe SkipReason.WITNESS_GONE
            handler.performed.shouldBeEmpty()
            fake.exists(a) shouldBe true
        }

    @Test
    fun `a duplicate that no longer holds what was compared is skipped, also in test mode (S9)`(): Unit = runBlocking {
        val compared = Sha256.of(fake.readAllBytes(a))
        val op = fake.op(a).copy(expectedSha256 = compared)
        fake.modify(a, FakeStorageGateway.Content.Virtual(999, op.expectedSize), mtime = op.expectedMtime)
        for (dryRun in listOf(true, false)) {
            val skipped = ran(executor(dryRun).run(plan(op))).results.single()
            skipped.shouldBeInstanceOf<OpResult.Skipped>().reason shouldBe SkipReason.CHANGED
        }
        // A file that can't be read now stays too.
        fake.fail(FakeStorageGateway.Op.OPEN_READ)
        ran(executor().run(plan(op))).results.single().shouldBeInstanceOf<OpResult.Failed>()
        handler.performed.shouldBeEmpty()
        val now = fake.op(a).copy(expectedSha256 = Sha256.of(fake.readAllBytes(a)))
        ran(executor().run(plan(now))).results.single().shouldBeInstanceOf<OpResult.Done>()
        handler.performed.size shouldBe 1
    }

    @Test
    fun `another name of the same file is no second copy (S10c, P02)`(): Unit = runBlocking {
        val link = "$ROOT/Pictures/second name.jpg"
        fake.addHardLink(link, a)
        val stat = fake.stat(KPath.Local(link))!!
        val witness = Witness(stat.path, link, stat.size, stat.mtimeMillis)
        val report = ran(executor().run(plan(fake.op(a).copy(witnesses = listOf(witness)))))
        report.results.single().shouldBeInstanceOf<OpResult.Skipped>().reason shouldBe SkipReason.WITNESS_GONE
        handler.performed.size shouldBe 0
        fake.exists(a) shouldBe true
    }

    @Test
    fun `a duplicate whose witness vanished or changed is skipped (H2, SAFETY-8)`(): Unit = runBlocking {
        val witness = Witness(KPath.Local(b), "b", size = 2000)
        val report = ran(executor().run(plan(fake.op(a).copy(witnesses = listOf(witness)))))
        report.done.size shouldBe 1

        fake.addFile(a, size = 1000, mtime = 10)
        fake.modify(b, FakeStorageGateway.Content.Bytes(ByteArray(5)), mtime = 21)
        val changed = ran(executor().run(plan(fake.op(a).copy(witnesses = listOf(witness)))))
        (changed.results.single() as OpResult.Skipped).reason shouldBe SkipReason.WITNESS_GONE
        fake.delete(KPath.Local(b))
        val gone = ran(executor().run(plan(fake.op(a).copy(witnesses = listOf(witness)))))
        (gone.results.single() as OpResult.Skipped).reason shouldBe SkipReason.WITNESS_GONE
        fake.exists(a) shouldBe true
    }

    private data class Dialog(override val ops: List<PlannedOp>) : ConsentRequest

    /** Stands in for the MediaStore trash: Android asks the user itself (M12). */
    private class ConsentHandler : ActionHandler {
        val asked = mutableListOf<List<PlannedOp>>()

        override suspend fun perform(op: PlannedOp, gateway: StorageGateway) = error("must not run without consent")

        override fun needsConsent(op: PlannedOp) = true

        override suspend fun requestConsent(ops: List<PlannedOp>): List<ConsentRequest> {
            asked += ops
            return listOf(Dialog(ops))
        }
    }

    @Test
    fun `items Android must confirm are checked first, then handed over in one batch (M12)`(): Unit = runBlocking {
        val h = ConsentHandler()
        fake.modify(b, FakeStorageGateway.Content.Bytes(ByteArray(3)), mtime = 99) // changed since the scan
        val report =
            ran(executor(h = h).run(plan(fake.op(a), fake.op(b).copy(expectedSize = 2000, expectedMtime = 20))))
        report.results[0].shouldBeInstanceOf<OpResult.NeedsConsent>()
        (report.results[1] as OpResult.Skipped).reason shouldBe SkipReason.CHANGED
        h.asked.single().map { it.displayPath } shouldBe listOf(a)
        report.consent.single().ops.map { it.displayPath } shouldBe listOf(a)
        fake.exists(a) shouldBe true
    }

    @Test
    fun `in test mode nothing is handed to Android (SAFETY-9, M12)`(): Unit = runBlocking {
        val h = ConsentHandler()
        val report = ran(executor(dryRun = true, h = h).run(plan(fake.op(a))))
        report.results.single().shouldBeInstanceOf<OpResult.Simulated>()
        h.asked.shouldBeEmpty()
        report.consent.shouldBeEmpty()
    }
}
