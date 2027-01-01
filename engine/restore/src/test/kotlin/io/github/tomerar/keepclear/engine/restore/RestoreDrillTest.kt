// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.engine.restore

import io.github.tomerar.keepclear.backup.GatewayBackupTarget
import io.github.tomerar.keepclear.backup.TargetCaps
import io.github.tomerar.keepclear.core.safety.ProtectedPaths
import io.github.tomerar.keepclear.core.storage.FakeStorageGateway
import io.github.tomerar.keepclear.core.storage.FakeStorageGateway.Op
import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.core.storage.StorageGateway
import io.github.tomerar.keepclear.engine.move.FreshRead
import io.github.tomerar.keepclear.engine.move.InMemoryMoveJobStore
import io.github.tomerar.keepclear.engine.move.JobState
import io.github.tomerar.keepclear.engine.move.Manifest
import io.github.tomerar.keepclear.engine.move.MoveEngine
import io.github.tomerar.keepclear.engine.move.MoveJob
import io.github.tomerar.keepclear.engine.move.MovePlanner
import io.github.tomerar.keepclear.engine.move.PauseReason
import io.github.tomerar.keepclear.engine.scan.ScanItem
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import java.io.InputStream
import kotlin.random.Random

/** Maintenance S8a: a trial restore says what it found, leaves nothing behind and proves nothing for freeing. */
class RestoreDrillTest {
    private val phone = "/storage/emulated/0"
    private val home = "/storage/HOME"
    private val scratch = "/data/app/cache/trial"
    private val fake = FakeStorageGateway(caseInsensitive = true, volumeRoots = listOf(phone, home, "/data")).apply {
        mkdirs(home)
        mkdirs(scratch)
    }

    /** A computer at home: every read comes from there, never from the phone's own memory. */
    private val caps = TargetCaps(canReadBack = true, readsFromServer = true)
    private val target = GatewayBackupTarget(fake, KPath.Local(home), "home-1", "pc", caps)
    private val store = InMemoryMoveJobStore()
    private val rootRel = MovePlanner.rootRel("OnePlus 10T")
    private val items = (0 until 6).map { i ->
        val path = "$phone/DCIM/Camera/IMG_2021010${i}_120000.jpg"
        fake.addFile(path, ByteArray(10_000 + i) { (it * (i + 3)).toByte() }, mtime = 1_610_000_000_000L + i)
        ScanItem(KPath.Local(path), path, (10_000 + i).toLong(), 1_610_000_000_000L + i)
    }
    private var space: Space? = Space(allocatable = 50_000_000_000, total = 128_000_000_000)
    private var ids = 0

    private fun mover() = MoveEngine(fake, target, store, clock = { 5L })

    private suspend fun backUp(): JobState {
        store.putJob(MoveJob("j", target.id, target.label, rootRel, 1))
        MovePlanner.plan("j", items, "OnePlus 10T", "Camera", target.caps).forEach { store.putFile(it) }
        return mover().run("j").state
    }

    private suspend fun entries(): List<BackupEntry> =
        RestoreEngine(target, fake, ProtectedPaths(), phone, { space }).catalog(rootRel).orEmpty()

    private suspend fun trial(
        list: List<BackupEntry>? = null,
        random: Random = Random(1),
        phone: StorageGateway = fake,
    ) = RestoreDrill(
        target,
        phone,
        KPath.Local(scratch),
        { space },
        random,
        newId = { "t${++ids}" },
    ).run(list ?: entries())

    private fun onPhone() = fake.files(phone).associateWith { fake.readAllBytes(it).toList() }

    private fun damage(change: (String) -> Unit) = fake.files(home).filter { it.endsWith(".jpg") }.forEach(change)

    @Test
    fun `three files come back exactly, nothing stays behind and no file of the user is touched`(): Unit = runBlocking {
        backUp() shouldBe JobState.DONE
        val before = onPhone()
        val writes = mutableListOf<String>()
        fake.beforeOp = { op, path ->
            if (op in listOf(Op.CREATE, Op.WRITE, Op.MKDIR, Op.RENAME, Op.DELETE)) writes += path.toString()
        }
        val report = trial()
        report.passed shouldBe true
        report.fine shouldBe RestoreDrill.FILES
        (report.bytes > 30_000) shouldBe true
        writes.filterNot { it == scratch || it.startsWith("$scratch/") }.shouldBeEmpty()
        fake.files(scratch).shouldBeEmpty()
        onPhone() shouldBe before
    }

    @Test
    fun `missing, shortened, changed and longer copies are all found, and none of them stays on the phone`(): Unit =
        runBlocking {
            backUp()
            val list = entries()
            val original = fake.files(home).filter { it.endsWith(".jpg") }.associateWith { fake.readAllBytes(it) }
            val faults = listOf<(String) -> Unit>(
                { runBlocking { fake.delete(KPath.Local(it)) } },
                { fake.modify(it, FakeStorageGateway.Content.Bytes(original.getValue(it).copyOf(5_000))) },
                {
                    fake.modify(
                        it,
                        FakeStorageGateway.Content.Bytes(
                            original.getValue(it).clone().also { b ->
                                b[9]++
                            },
                        ),
                    )
                },
                { fake.modify(it, FakeStorageGateway.Content.Bytes(original.getValue(it).copyOf(900_000))) },
            )
            for (fault in faults) {
                damage(fault)
                val report = trial(list)
                report.copy(bytes = 0) shouldBe DrillReport(tried = 3, damaged = 3)
                report.passed shouldBe false
                fake.files(scratch).shouldBeEmpty()
                original.forEach { (path, bytes) -> if (!fake.exists(path)) fake.addFile(path, bytes) }
                original.forEach { (path, bytes) -> fake.modify(path, FakeStorageGateway.Content.Bytes(bytes)) }
            }
            trial(list).passed shouldBe true
        }

    @Test
    fun `the place going away in the middle is an interruption, never a pass or damage`(): Unit = runBlocking {
        backUp()
        val list = entries()
        fake.failAfterBytes(Op.READ, 4_000, matches = { it.toString().startsWith(home) })
        val report = trial(list)
        report.interrupted shouldBe true
        report.passed shouldBe false
        report.damaged shouldBe 0
        fake.files(scratch).shouldBeEmpty()
        fake.disconnect(home)
        trial(list).let { it.interrupted to it.fine } shouldBe (true to 0)
    }

    @Test
    fun `a phone that can't write or read its own copy says nothing about the backup`(): Unit = runBlocking {
        backUp()
        val list = entries()
        for (op in listOf(Op.CREATE, Op.OPEN_READ)) {
            fake.fail(op, times = 3, matches = { it.toString().startsWith("$scratch/") || it.toString() == scratch })
            trial(list).let { Triple(it.failed, it.damaged, it.passed) } shouldBe Triple(3, 0, false)
            fake.files(scratch).shouldBeEmpty()
            fake.clearFaults()
        }
    }

    @Test
    fun `a phone that stores something else fails, and the backup isn't blamed`(): Unit = runBlocking {
        backUp()
        val list = entries()
        val bad = object : StorageGateway by fake {
            override suspend fun openRead(path: KPath): InputStream {
                if (!path.toString().startsWith("$scratch/")) return fake.openRead(path)
                return fake.openRead(path).use { it.readBytes() }.also { it[0]++ }.inputStream()
            }
        }
        trial(list, phone = bad).let { Triple(it.failed, it.damaged, it.passed) } shouldBe Triple(3, 0, false)
        fake.files(scratch).shouldBeEmpty()
    }

    @Test
    fun `without room or a measurement nothing is read or written`(): Unit = runBlocking {
        backUp()
        val list = entries()
        for (s in listOf(null, Space(allocatable = 6_400_000_000, total = 128_000_000_000))) {
            space = s
            fake.beforeOp = { op, path -> check(op == Op.LIST) { "nothing should happen, but: $op $path" } }
            trial(list) shouldBe DrillReport(notEnoughRoom = true)
            fake.beforeOp = null
        }
    }

    @Test
    fun `stopping removes the unfinished copy, and a copy left by a killed app goes at the next trial`(): Unit =
        runBlocking {
            backUp()
            val list = entries()
            // Stopped while a copy is read from the place, and while it is read again on the phone; the first or last.
            for ((root, file) in listOf(home to 1, scratch to 1, home to 3, scratch to 3)) {
                var result: DrillReport? = null
                val job = launch(start = CoroutineStart.LAZY) { result = trial(list) }
                val seen = HashSet<String>()
                fake.onReadProgress = { path, _ ->
                    if (path.toString().startsWith("$root/") && seen.add(path.toString()) &&
                        seen.size == file
                    ) {
                        job.cancel()
                    }
                }
                job.join()
                job.isCancelled shouldBe true
                result shouldBe null
                fake.files(scratch).shouldBeEmpty()
                fake.onReadProgress = null
            }
            fake.addFile("$scratch/.kc-restore-old", 5_000)
            fake.addFile("$scratch/other", 7)
            trial(list).passed shouldBe true
            fake.files(scratch) shouldBe listOf("$scratch/other")
        }

    @Test
    fun `a copy left by a killed app is removed before the free space is measured`(): Unit = runBlocking {
        backUp()
        val list = entries()
        fake.addFile("$scratch/.kc-restore-old", 5_000)
        space = Space(allocatable = 6_400_000_000, total = 128_000_000_000)
        trial(list) shouldBe DrillReport(notEnoughRoom = true)
        fake.files(scratch).shouldBeEmpty()
    }

    @Test
    fun `lost before the check, continued, tried, and still not free to delete (S8a drill)`(): Unit = runBlocking {
        // The home computer disappears while the third file is copied: before anything about it was verified.
        fake.failAfterBytes(Op.WRITE, 5_000, matches = { it.toString().endsWith("/.kc-tmp-j-2") })
        backUp() shouldBe JobState.PAUSED
        store.job("j")!!.pauseReason shouldBe PauseReason.TARGET_DISCONNECTED
        mover().receipt("j").verified shouldBe 2
        mover().receipt("j").confirmed shouldBe 0
        mover().receipt("j").complete shouldBe false
        // Continue, and everything is copied once.
        mover().run("j").state shouldBe JobState.DONE
        val report = trial()
        report.passed shouldBe true
        // A trial that went well is no proof: the originals wait for the second check of every file (SAFETY-5).
        mover().receipt("j").confirmed shouldBe 0
        mover().confirm("j", FreshRead.NEW_SESSION)
        mover().receipt("j").confirmed shouldBe items.size
        items.forEach { fake.exists(it.path) shouldBe true }
    }

    @Test
    fun `no list, an empty one and only programs are no backup to try`(): Unit = runBlocking {
        trial(emptyList()) shouldBe DrillReport(noBackup = true)
        trial(listOf(entry("Other/app.apk"), entry("Other/.nomedia"))) shouldBe DrillReport(noBackup = true)
    }

    private fun entry(rel: String, size: Long = 1_000, content: String = rel) = BackupEntry(
        rootRel,
        Manifest.Line(
            rel,
            "$phone/$rel",
            size,
            mtime = 1,
            sha256 = "%064x".format(content.hashCode().toLong() and 0xffffffffL),
            verifiedAt = 1,
            nameChanged = false,
        ),
    )

    @Test
    fun `of a copy that was made again the newer one is tried`() {
        val list = listOf(entry("A/1.jpg"), entry("A/2.jpg"), entry("A/1 (2).jpg", content = "A/1.jpg"))
        repeat(10) { seed ->
            RestoreDrill.choose(list, Random(seed)).map { it.name }.toSet() shouldBe setOf("2.jpg", "1 (2).jpg")
        }
    }

    @Test
    fun `the choice mixes folders and kinds, stays small and changes from trial to trial`() {
        val photos = (1..50).map { entry("Camera/$it.jpg") }
        val others = listOf(entry("Camera/a.mp4", 150_000_000), entry("WhatsApp/b.pdf"))
        repeat(30) { seed ->
            val chosen = RestoreDrill.choose(photos + others, Random(seed))
            chosen shouldHaveSize 3
            chosen.map { RestoreNames.extension(it.name) } shouldContainExactlyInAnyOrder listOf("jpg", "mp4", "pdf")
            (chosen.sumOf { it.line.size } <= RestoreDrill.BUDGET) shouldBe true
        }
        (0..20).map { RestoreDrill.choose(photos, Random(it)).toSet() }.toSet().size shouldBe 21
        // Two large videos don't both fit; if every file is larger than a trial should be, the smallest one is tried.
        RestoreDrill.choose(
            listOf(entry("A/a.mp4", 150_000_000), entry("B/b.mp4", 150_000_000)),
            Random(1),
        ) shouldHaveSize
            1
        val large = listOf(entry("A/a.mp4", 900_000_000), entry("B/b.mp4", 300_000_000))
        RestoreDrill.choose(large, Random(1)).map { it.name } shouldBe listOf("b.mp4")
    }
}
