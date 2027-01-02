// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.engine.restore

import io.github.tomerar.keepclear.backup.BackupTarget
import io.github.tomerar.keepclear.backup.GatewayBackupTarget
import io.github.tomerar.keepclear.backup.TargetCaps
import io.github.tomerar.keepclear.core.storage.Capability
import io.github.tomerar.keepclear.core.storage.FakeStorageGateway
import io.github.tomerar.keepclear.core.storage.FakeStorageGateway.Op
import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.core.storage.Stat
import io.github.tomerar.keepclear.core.storage.StorageException
import io.github.tomerar.keepclear.core.storage.StorageGateway
import io.github.tomerar.keepclear.engine.move.InMemoryMoveJobStore
import io.github.tomerar.keepclear.engine.move.JobState
import io.github.tomerar.keepclear.engine.move.MoveEngine
import io.github.tomerar.keepclear.engine.move.MoveJob
import io.github.tomerar.keepclear.engine.move.MovePlanner
import io.github.tomerar.keepclear.engine.scan.ScanItem
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import java.io.InputStream
import java.io.OutputStream

/** MOVE-27, E-RF-1…12, P06/P07 (S13b): a backup comes back into one folder the user picked. */
class FolderRestoreTest {
    private val phone = "/storage/emulated/0"
    private val usb = "/storage/USB-1"
    private val picked = "$phone/Documents/Back home"
    private val inside = "$picked/KeepClear Restored"
    private val fake = FakeStorageGateway(caseInsensitive = true, volumeRoots = listOf(phone, usb)).apply {
        mkdirs(usb)
        mkdirs(picked)
    }
    private val target = GatewayBackupTarget(fake, KPath.Local(usb), "usb-1", "SanDisk", TargetCaps(canReadBack = true))
    private val store = InMemoryMoveJobStore()
    private val contents = (0 until 4).associate { i ->
        "IMG_2021010${i}_120000.jpg" to ByteArray(10_000 + i) { (it * (i + 3)).toByte() }
    }
    private var space: Space? = Space(allocatable = 50_000_000_000, total = 128_000_000_000)
    private var ids = 0

    /**
     * The picked folder as Android gives it: documents have ids without any meaning, nothing outside the folder can be
     * named, and a name has to be looked up.
     */
    private inner class Picked(private val root: String = picked) : StorageGateway {
        private val idOf = HashMap<String, String>()
        private val pathOf = HashMap<String, String>()
        val folder = handle(root)

        private fun handle(path: String): KPath.Saf {
            val id = idOf.getOrPut(path) { "doc-${idOf.size}" }
            pathOf[id] = path
            return KPath.Saf("content://picked", id)
        }

        private fun local(path: KPath) = KPath.Local(pathOf.getValue((path as KPath.Saf).documentId)).also {
            check(it.absolute == root || it.absolute.startsWith("$root/")) { "outside the folder: $it" }
        }

        override val capabilities: Set<Capability> = emptySet()

        override fun list(dir: KPath): Flow<Stat> =
            fake.list(local(dir)).map { it.copy(path = handle((it.path as KPath.Local).absolute)) }

        override suspend fun stat(path: KPath): Stat? = fake.stat(local(path))?.copy(path = path)

        override suspend fun openRead(path: KPath): InputStream = fake.openRead(local(path))

        override suspend fun create(dir: KPath, name: String): OutputStream = fake.create(local(dir), name)

        override suspend fun mkdir(dir: KPath, name: String): KPath =
            handle((fake.mkdir(local(dir), name) as KPath.Local).absolute)

        override suspend fun rename(path: KPath, newParent: KPath, newName: String): KPath =
            handle((fake.rename(local(path), local(newParent), newName) as KPath.Local).absolute)

        override suspend fun delete(path: KPath) = fake.delete(local(path))
    }

    private val place = Picked()

    private fun restore(
        gateway: StorageGateway = place,
        backup: BackupTarget = target,
        folder: KPath = place.folder,
        name: String = "Back home",
        probe: SpaceProbe = SpaceProbe { space },
        dryRun: Boolean = false,
    ) = FolderRestore(backup, gateway, folder, name, probe, { dryRun }, newId = { "t${++ids}" })

    /** A real backup made by the MOVE engine; the originals are gone. */
    private suspend fun backup(files: Map<String, ByteArray> = contents, group: String = "Camera"): List<BackupEntry> {
        val items = files.entries.map { (name, bytes) ->
            val path = "$phone/DCIM/Camera/$name"
            fake.addFile(path, bytes, mtime = 1_610_000_000_000L)
            ScanItem(KPath.Local(path), path, bytes.size.toLong(), 1_610_000_000_000L)
        }
        val rootRel = MovePlanner.rootRel("OnePlus 10T")
        store.putJob(MoveJob("j", target.id, target.label, rootRel, 1))
        MovePlanner.plan("j", items, "OnePlus 10T", group, target.caps).forEach { store.putFile(it) }
        MoveEngine(fake, target, store, clock = { 5L }).run("j").state shouldBe JobState.DONE
        items.forEach { fake.delete(it.ref) }
        return restore().catalog(rootRel)!!
    }

    private fun unfinished() = fake.files("/").filter { TEMP_PREFIX in it }

    private fun text(path: String) = fake.readAllBytes(path).toList()

    @Test
    fun `everything comes back whole into the folder, and nothing is written anywhere else`(): Unit = runBlocking {
        val entries = backup()
        val before = fake.files("/").toSet()
        val report = restore().restore(entries)
        report.restored shouldContainExactlyInAnyOrder contents.keys.map { "Camera/$it" }
        report.restoredBytes shouldBe contents.values.sumOf { it.size.toLong() }
        report.redirected shouldBe 4
        contents.forEach { (name, bytes) -> text("$inside/Camera/$name") shouldBe bytes.toList() }
        (fake.files("/").toSet() - before) shouldBe contents.keys.map { "$inside/Camera/$it" }.toSet()
        (before - fake.files("/").toSet()).shouldBeEmpty()
        unfinished().shouldBeEmpty()
    }

    @Test
    fun `restoring again writes nothing, also when the folder picked is the restore folder itself`(): Unit =
        runBlocking {
            val entries = backup()
            restore().restore(entries).restored shouldHaveSize 4
            val before = fake.files("/").toSet()
            restore().restore(entries).let { it.alreadyThere to it.restored.size } shouldBe (4 to 0)
            val own = Picked(inside)
            restore(own, folder = own.folder, name = "KeepClear Restored").restore(entries)
                .let { it.alreadyThere to it.restored.size } shouldBe (4 to 0)
            fake.files("/").toSet() shouldBe before
        }

    @Test
    fun `a taken name gets a number and the file that has it stays (P06)`(): Unit = runBlocking {
        val entries = backup()
        val name = contents.keys.first()
        // Android's storage doesn't tell capitals apart: this is the same name.
        fake.addFile("$inside/camera/${name.uppercase()}", "someone else's".toByteArray())
        val report = restore().restore(entries)
        report.restored shouldHaveSize 4
        String(fake.readAllBytes("$inside/camera/${name.uppercase()}")) shouldBe "someone else's"
        text("$inside/camera/${name.removeSuffix(".jpg")} (2).jpg") shouldBe contents.getValue(name).toList()
        // The numbered copy is found next time.
        restore().restore(entries).alreadyThere shouldBe 4
    }

    @Test
    fun `a name that is taken between looking and writing is never replaced (SAFETY-6)`(): Unit = runBlocking {
        val entry = backup().first()
        var once = true
        fake.beforeOp = { op, _ ->
            if (op == Op.RENAME && once) {
                once = false
                fake.addFile("$inside/Camera/${entry.name}", "arrived meanwhile".toByteArray())
            }
        }
        val report = restore().restore(listOf(entry))
        fake.beforeOp = null
        report.restored.single() shouldBe "Camera/${entry.name.removeSuffix(".jpg")} (2).jpg"
        String(fake.readAllBytes("$inside/Camera/${entry.name}")) shouldBe "arrived meanwhile"
        unfinished().shouldBeEmpty()
    }

    @Test
    fun `a copy that changed in the backup is never given out`(): Unit = runBlocking {
        val entry = backup().first()
        val onDrive = "$usb/${entry.targetRel}"
        val bytes = fake.readAllBytes(onDrive).also { it[0] = (it[0] + 1).toByte() }
        fake.delete(KPath.Local(onDrive))
        fake.addFile(onDrive, bytes)
        restore().restore(listOf(entry)).damaged shouldBe 1
        fake.files(picked).shouldBeEmpty()
    }

    @Test
    fun `in test mode nothing is written, not even a folder (P15)`(): Unit = runBlocking {
        val entries = backup()
        fake.addFile("$inside/Camera/$TEMP_PREFIX-old", 10)
        var changes = 0
        fake.beforeOp = { op, _ -> if (op in CHANGES) changes++ }
        val preview = restore(dryRun = true).restore(entries).simulated!!
        fake.beforeOp = null
        preview.toRestoreFolder shouldBe 4
        preview.toOriginal shouldBe 0
        changes shouldBe 0
    }

    @Test
    fun `too little room, or room that can't be measured, writes nothing (P06)`(): Unit = runBlocking {
        val entries = backup()
        var changes = 0
        fake.beforeOp = { op, _ -> if (op in CHANGES) changes++ }
        space = Space(allocatable = 1_000_020_000, total = 1_000_000_000)
        restore().restore(entries).notEnoughRoom!!.needed shouldBe contents.values.sumOf { it.size.toLong() }
        space = null
        restore().restore(entries).notEnoughRoom!!.space.shouldBeNull()
        fake.beforeOp = null
        changes shouldBe 0
    }

    @Test
    fun `room that runs out on the way stops before the next file`(): Unit = runBlocking {
        val entries = backup()
        var looks = 0
        val shrinking = SpaceProbe {
            Space(allocatable = if (++looks > 3) 1_000_000_005 else 50_000_000_000, total = 1_000_000_000)
        }
        val report = restore(probe = shrinking).restore(entries)
        report.stoppedLowSpace shouldBe true
        report.restored shouldHaveSize 2
        unfinished().shouldBeEmpty()
    }

    @Test
    fun `access taken back before or during the restore ends it, and what is done stays (P06, P09)`(): Unit =
        runBlocking {
            val entries = backup()
            fake.revoke(picked)
            restore().restore(entries).let { it.folderGone to it.restored.size } shouldBe (true to 0)
            fake.restore(picked)
            var creates = 0
            fake.beforeOp = { op, _ -> if (op == Op.CREATE && ++creates == 3) fake.revoke(picked) }
            val report = restore().restore(entries)
            fake.beforeOp = null
            report.folderGone shouldBe true
            report.interrupted shouldBe false
            report.restored shouldHaveSize 2
            // Given again, the rest comes back and nothing is there twice.
            fake.restore(picked)
            restore().restore(entries).let { it.alreadyThere to it.restored.size } shouldBe (2 to 2)
            fake.files(picked) shouldHaveSize 4
        }

    @Test
    fun `a folder that was removed is said to be gone, not full of failed files`(): Unit = runBlocking {
        val entries = backup()
        fake.delete(KPath.Local(picked))
        restore().restore(entries).let { it.folderGone to it.failed } shouldBe (true to 0)
    }

    @Test
    fun `a folder that can only be read fails each file and leaves nothing (P06)`(): Unit = runBlocking {
        val entries = backup()
        fake.fail(Op.MKDIR, times = 100, { it.toString().startsWith(picked) }) { StorageException.PermissionDenied(it) }
        val report = restore().restore(entries)
        report.failed shouldBe 4
        report.folderGone shouldBe false
        fake.files(picked).shouldBeEmpty()
    }

    @Test
    fun `the backup's place going away ends the restore as an interrupted one`(): Unit = runBlocking {
        val entries = backup()
        var creates = 0
        fake.beforeOp = { op, _ -> if (op == Op.CREATE && ++creates == 3) fake.disconnect(usb) }
        val report = restore().restore(entries)
        fake.beforeOp = null
        report.interrupted shouldBe true
        report.folderGone shouldBe false
        report.restored shouldHaveSize 2
        unfinished().shouldBeEmpty()
    }

    @Test
    fun `a folder that changes names by itself, or doesn't rename, leaves no unfinished file`(): Unit = runBlocking {
        val entry = backup().first()
        val stubborn = object : StorageGateway by place {
            override suspend fun rename(path: KPath, newParent: KPath, newName: String): KPath =
                throw StorageException.Unsupported(path, "no")
        }
        restore(stubborn).restore(listOf(entry)).failed shouldBe 1
        unfinished().shouldBeEmpty()
    }

    @Test
    fun `a file the folder stored differently is not called restored (L3)`(): Unit = runBlocking {
        val entry = backup().first()
        val lying = object : StorageGateway by place {
            override suspend fun openRead(path: KPath): InputStream = "something else".byteInputStream()
        }
        restore(lying).restore(listOf(entry)).let { it.failed to it.restored.size } shouldBe (1 to 0)
        fake.files(picked).shouldBeEmpty()
    }

    @Test
    fun `a stopped restore leaves no unfinished file and goes on later (P07)`(): Unit = runBlocking {
        val entries = backup()
        for (root in listOf(usb, phone)) {
            val job = launch(start = CoroutineStart.LAZY) { restore().restore(entries) }
            var reads = 0
            fake.onReadProgress = { path, _ -> if (path.toString().startsWith("$root/") && ++reads > 2) job.cancel() }
            job.join()
            fake.onReadProgress = null
            job.isCancelled shouldBe true
            unfinished().shouldBeEmpty()
        }
        restore().restore(entries).let { it.restored.size + it.alreadyThere } shouldBe 4
    }

    /** P07: the phone turns off at every possible moment, twice; afterwards every file is whole or not there at all. */
    @Test
    fun `turned off at any moment, the next restore finishes and clears what was unfinished`(): Unit = runBlocking {
        val entries = backup()
        fake.addFile("$inside/Camera/holiday.jpg", "the user's own".toByteArray())
        for (killAt in 1..60) {
            repeat(2) {
                var ops = 0
                fake.beforeOp =
                    { _, path -> if (path.toString().startsWith(phone) && ++ops >= killAt) throw PhoneOff() }
                runCatching { restore().restore(entries) }
                fake.beforeOp = null
                // Whatever has a real name is whole.
                fake.files("$inside/Camera").filter { TEMP_PREFIX !in it && "holiday" !in it }.forEach { path ->
                    text(path) shouldBe contents.getValue(path.substringAfterLast('/')).toList()
                }
            }
            restore().restore(entries).let { it.restored.size + it.alreadyThere } shouldBe 4
            unfinished().shouldBeEmpty()
            String(fake.readAllBytes("$inside/Camera/holiday.jpg")) shouldBe "the user's own"
            contents.keys.forEach { fake.delete(KPath.Local("$inside/Camera/$it")) }
        }
    }

    /** Not an [Exception]: nothing in the restore gets to clean up. */
    private class PhoneOff : Error()

    @Test
    fun `only KeepClear's own unfinished files are cleared, and only in the folder it writes to`(): Unit = runBlocking {
        val entry = backup().first()
        fake.addFile("$inside/Camera/${TEMP_PREFIX}left", 5)
        fake.addFile("$inside/Camera/.hidden", 5)
        fake.addFile("$picked/${TEMP_PREFIX}elsewhere", 5)
        fake.mkdirs("$inside/Camera/${TEMP_PREFIX}folder")
        restore().restore(listOf(entry)).restored shouldHaveSize 1
        fake.exists("$inside/Camera/${TEMP_PREFIX}left") shouldBe false
        fake.exists("$inside/Camera/.hidden") shouldBe true
        fake.exists("$picked/${TEMP_PREFIX}elsewhere") shouldBe true
        fake.exists("$inside/Camera/${TEMP_PREFIX}folder") shouldBe true
    }

    @Test
    fun `a hidden file or a program is never written, and a folder in the way is not touched`(): Unit = runBlocking {
        val entry = backup().first()
        val line = entry.line
        for (name in listOf(".nomedia", "setup.apk")) {
            val evil = entry.copy(line = line.copy(rel = line.rel.replaceAfterLast('/', name)))
            restore().restore(listOf(evil)).skipped shouldBe 1
        }
        fake.addFile("$picked/KeepClear Restored", "a file, not a folder".toByteArray())
        restore().restore(listOf(entry)).failed shouldBe 1
        fake.files(picked) shouldBe listOf("$picked/KeepClear Restored")
    }

    @Test
    fun `a name that the phone can't hold is written as one it can, and is found again`(): Unit = runBlocking {
        val files = mapOf("10:30? a|b.jpg" to "one".toByteArray(), "ב".repeat(125) + ".jpg" to "two".toByteArray())
        val entries = backup(files)
        val report = restore().restore(entries)
        report.restored shouldContain "Camera/10_30_ a_b.jpg"
        report.restored shouldHaveSize 2
        report.restored.forEach { (it.substringAfter('/').toByteArray().size <= 240) shouldBe true }
        restore().restore(entries).alreadyThere shouldBe 2
    }

    @Test
    fun `every name becomes one the storage takes, and keeps its ending`(): Unit = runBlocking {
        checkAll(Arb.string(0..300)) { name ->
            val safe = FolderRestore.safeName(name)
            KPath.isValidName(safe) shouldBe true
            safe.none { it in "\"*/:<>?\\|" || it < ' ' } shouldBe true
            FolderRestore.safeName(safe) shouldBe safe
            KPath.isValidName(Restorer.numbered(safe, 100)) shouldBe true
        }
        FolderRestore.safeName("a".repeat(300) + ".jpeg") shouldBe "a".repeat(235) + ".jpeg"
        FolderRestore.safeName("IMG_1.jpg") shouldBe "IMG_1.jpg"
    }

    private companion object {
        val CHANGES = setOf(Op.CREATE, Op.WRITE, Op.MKDIR, Op.RENAME, Op.DELETE)
    }
}
