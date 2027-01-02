// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(ThisDeviceInTests::class)

package io.github.tomerar.keepclear.backup.smb

import io.github.tomerar.keepclear.backup.net.ThisDeviceInTests
import io.github.tomerar.keepclear.core.safety.ProtectedPaths
import io.github.tomerar.keepclear.core.storage.FakeStorageGateway
import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.engine.move.FreshRead
import io.github.tomerar.keepclear.engine.move.InMemoryMoveJobStore
import io.github.tomerar.keepclear.engine.move.JobState
import io.github.tomerar.keepclear.engine.move.MoveEngine
import io.github.tomerar.keepclear.engine.move.MoveFileState
import io.github.tomerar.keepclear.engine.move.MoveJob
import io.github.tomerar.keepclear.engine.move.MovePlanner
import io.github.tomerar.keepclear.engine.move.PauseReason
import io.github.tomerar.keepclear.engine.restore.RestoreEngine
import io.github.tomerar.keepclear.engine.restore.Space
import io.github.tomerar.keepclear.engine.scan.ScanItem
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.util.UUID

/** S13c: whole backups to a real Samba, and back, with the Wi-Fi gone on the way (E-MOVE-1, E-MOVE-2, E-RES-3). */
class SmbDrillTest {
    private val env = SmbTestEnv.location()
    private val run = "drill-${UUID.randomUUID()}"
    private val phone = "/storage/emulated/0"
    private val fake = FakeStorageGateway(caseInsensitive = true, volumeRoots = listOf(phone))
    private val store = InMemoryMoveJobStore()
    private lateinit var wire: CutWire
    private lateinit var target: SmbBackupTarget
    private val items = (0 until 4).map { i ->
        val path = "$phone/DCIM/Camera/IMG_2021010${i}_120000.jpg"
        fake.addFile(path, ByteArray(700_000 + i) { (it * (i + 3)).toByte() }, mtime = 1_610_000_000_000L + i)
        ScanItem(KPath.Local(path), path, (700_000 + i).toLong(), 1_610_000_000_000L + i)
    }

    @Before
    fun setUp() {
        assumeTrue("no Samba test server", env != null)
        wire = CutWire(env!!.port)
        target = open()
    }

    @After
    fun tearDown(): Unit = runBlocking {
        if (::target.isInitialized) target.close()
        if (::wire.isInitialized) wire.close()
    }

    private fun open() =
        SmbBackupTarget(env!!.copy(port = wire.port, folder = run), id = "smb", label = "PC", timeoutSeconds = 5)

    private suspend fun job(): String {
        target.mkdirs("")
        store.putJob(MoveJob("j", target.id, target.label, MovePlanner.rootRel("Phone"), 1))
        MovePlanner.plan("j", items, "Phone", "Camera", target.caps).forEach { store.putFile(it) }
        return "j"
    }

    private fun engine() = MoveEngine(fake, target, store, clock = { 9L })

    /** Every file of the backup folder, by its path below it. */
    private suspend fun files(dir: String = ""): List<String> = target.list(dir).flatMap {
        val rel = if (dir.isEmpty()) it.name else "$dir/${it.name}"
        if (it.isDirectory) files(rel) else listOf(rel)
    }

    private suspend fun everyCopyIsWhole(id: String) {
        assertTrue(store.files(id).all { it.state == MoveFileState.VERIFIED })
        target.close()
        assertEquals(4, engine().confirm(id, FreshRead.NEW_SESSION).ok)
        for (f in store.files(id)) {
            assertArrayEquals(fake.readAllBytes(f.sourcePath), target.openRead(f.relTarget).use { it.readBytes() })
        }
    }

    @Test
    fun `a backup that lost the Wi-Fi goes on while the server still holds the old connection (P07)`(): Unit =
        runBlocking {
            val id = job()
            // In the first file, twice in the second, and late, where copies are read back and the list is written.
            for (after in listOf(300_000L, 1_000_000L, 200_000L, 1_500_000L)) {
                wire.cutAfter(after)
                val paused = engine().run(id)
                assertEquals("cut after $after", JobState.PAUSED, paused.state)
                assertEquals("cut after $after", PauseReason.TARGET_DISCONNECTED, paused.pauseReason)
                assertTrue("nothing may be freed yet", engine().originalsPlan(id).isEmpty())
                wire.mend()
            }
            val done = engine().run(id)
            assertEquals("$done", JobState.DONE, done.state)
            everyCopyIsWhole(id)
            // Once the server lets go of the old connections, nothing unfinished stays.
            target.close()
            wire.serverNotices()
            var left = files()
            for (i in 1..50) {
                if (left.none { ".kc-tmp" in it }) break
                Thread.sleep(100)
                left = files()
            }
            assertEquals(4, left.count { it.endsWith(".jpg") })
            assertEquals(emptyList<String>(), left.filter { ".kc-tmp" in it || ".kc-old" in it })
        }

    @Test
    fun `a restore that lost the Wi-Fi keeps what came back, and the next one brings the rest (P06)`(): Unit =
        runBlocking {
            val id = job()
            assertEquals(JobState.DONE, engine().run(id).state)
            val originals = items.associate { it.path to fake.readAllBytes(it.path) }
            items.forEach { fake.delete(it.ref) }
            val restore = RestoreEngine(
                target,
                fake,
                ProtectedPaths(),
                phone,
                { Space(allocatable = 50_000_000_000, total = 128_000_000_000) },
                { src, sha -> store.files(id).any { it.sourcePath == src && it.sourceSha256 == sha } },
                { false },
                newId = { UUID.randomUUID().toString() },
            )
            val catalog = restore.catalog(restore.backups().single())!!
            assertEquals(4, catalog.size)
            val first = restore.restore(catalog) { done -> if (done == 2) wire.cut() }
            assertTrue("$first", first.interrupted)
            assertTrue("$first", first.restored.size in 1..3)
            assertEquals("no half file", emptyList<String>(), fake.files(phone).filter { ".kc-restore-" in it })
            wire.mend()
            val second = restore.restore(catalog)
            assertEquals("$second", first.restored.size, second.alreadyThere)
            assertEquals("$second", 4 - first.restored.size, second.restored.size)
            for ((path, bytes) in originals) assertArrayEquals(bytes, fake.readAllBytes(path))
        }
}
