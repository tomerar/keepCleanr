// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.engine.enrich

import io.github.tomerar.keepclear.core.hash.Sha256
import io.github.tomerar.keepclear.core.model.Category
import io.github.tomerar.keepclear.core.safety.ActionExecutor
import io.github.tomerar.keepclear.core.safety.ExecutionReport
import io.github.tomerar.keepclear.core.safety.OpResult
import io.github.tomerar.keepclear.core.safety.ProtectedPaths
import io.github.tomerar.keepclear.core.safety.SafetyGuard
import io.github.tomerar.keepclear.core.safety.SkipReason
import io.github.tomerar.keepclear.core.storage.FakeStorageGateway
import io.github.tomerar.keepclear.core.storage.FakeStorageGateway.Content
import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.core.storage.Stat
import io.github.tomerar.keepclear.core.storage.StorageException
import io.github.tomerar.keepclear.engine.classify.Classifier
import io.github.tomerar.keepclear.engine.classify.Fact
import io.github.tomerar.keepclear.engine.scan.CountingGateway
import io.github.tomerar.keepclear.engine.scan.ScanEvent
import io.github.tomerar.keepclear.engine.scan.ScanItem
import io.github.tomerar.keepclear.engine.scan.Scanner
import io.github.tomerar.keepclear.engine.trash.FakeClock
import io.github.tomerar.keepclear.engine.trash.FakeSigner
import io.github.tomerar.keepclear.engine.trash.InMemoryTrashIndex
import io.github.tomerar.keepclear.engine.trash.TrashManager
import io.github.tomerar.keepclear.testing.fixtures.OwnerDevice
import io.github.tomerar.keepclear.testing.fixtures.OwnerDevice.Tag
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class FactEnricherTest {
    private val root = OwnerDevice.ROOT

    private suspend fun scan(gateway: FakeStorageGateway): List<ScanItem> =
        Scanner(gateway).scan(listOf(KPath.Local(root))).filterIsInstance<ScanEvent.Batch>().toList().flatMap {
            it.items
        }

    @Test
    fun `owner fixture - every Sent duplicate and only those get a twin fact`(): Unit = runBlocking {
        val f = OwnerDevice.build()
        val facts = FactEnricher(f.gateway).facts(scan(f.gateway))
        val twins = facts.filterValues { Fact.HAS_TWIN_OUTSIDE_MESSENGER in it }.keys
        twins shouldBe f.paths(Tag.WA_SENT_DUPLICATE).toSet()
    }

    @Test
    fun `owner fixture - full and partial extraction`(): Unit = runBlocking {
        val f = OwnerDevice.build()
        val facts = FactEnricher(f.gateway).facts(scan(f.gateway))
        facts[f.paths(Tag.ZIP_FULLY_EXTRACTED).single()] shouldBe setOf(Fact.ARCHIVE_FULLY_EXTRACTED)
        facts[f.paths(Tag.ZIP_PARTIALLY_EXTRACTED).single()] shouldBe setOf(Fact.ARCHIVE_PARTIALLY_EXTRACTED)
    }

    @Test
    fun `same size but different bytes is not a twin (E-CLS-1)`(): Unit = runBlocking {
        val g = FakeStorageGateway(caseInsensitive = true)
        g.addFile("$root/DCIM/Camera/IMG_1.jpg", ByteArray(10_000) { 1 })
        val bytes = ByteArray(10_000) { 1 }.also { it[5_000] = 2 } // differs only in the middle: prehash equal
        g.addFile("$root/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/Sent/IMG_1.jpg", bytes)
        FactEnricher(g).facts(scan(g)) shouldBe emptyMap()
    }

    @Test
    fun `a twin inside another messenger folder does not count`(): Unit = runBlocking {
        val g = FakeStorageGateway(caseInsensitive = true)
        val bytes = ByteArray(1_000) { 9 }
        g.addFile("$root/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/IMG-received.jpg", bytes)
        g.addFile("$root/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/Sent/IMG-sent.jpg", bytes)
        g.addFile("$root/Pictures/Telegram/copy.jpg", bytes)
        FactEnricher(g).facts(scan(g)) shouldBe emptyMap()
    }

    @Test
    fun `a copy that is itself SAFE (another app's recycle bin) is not a witness (SAFETY-8)`(): Unit = runBlocking {
        val g = FakeStorageGateway(caseInsensitive = true)
        val bytes = ByteArray(2_000) { 4 }
        g.addFile("$root/.FileManagerRecycler/IMG_9.jpg", bytes)
        g.addFile("$root/DCIM/.thumbnails/IMG_9.jpg", bytes)
        g.addFile("$root/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/Sent/IMG_9.jpg", bytes)
        FactEnricher(g).facts(scan(g)) shouldBe emptyMap()
        // With a copy that stays (camera), the Sent copy is redundant.
        g.addFile("$root/DCIM/Camera/IMG_9.jpg", bytes)
        FactEnricher(g).facts(scan(g)).keys shouldBe
            setOf("$root/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/Sent/IMG_9.jpg")
    }

    @Test
    fun `empty files never count as twins`(): Unit = runBlocking {
        val g = FakeStorageGateway(caseInsensitive = true)
        g.addFile("$root/DCIM/empty.jpg", ByteArray(0))
        g.addFile("$root/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/Sent/empty.jpg", ByteArray(0))
        FactEnricher(g).facts(scan(g)) shouldBe emptyMap()
    }

    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { z ->
            entries.forEach { (name, data) ->
                z.putNextEntry(ZipEntry(name))
                z.write(data)
                z.closeEntry()
            }
        }
    }.toByteArray()

    @Test
    fun `hostile archive names are never SAFE (SEC-2, E-SEC-4)`(): Unit = runBlocking {
        for (bad in listOf("../../DCIM/x.jpg", "/sdcard/x.jpg", "a/../../x", "C:/x", "a/./b", "a//b")) {
            val g = FakeStorageGateway(caseInsensitive = true)
            g.addFile("$root/Download/evil.zip", zip("ok.txt" to "a".toByteArray(), bad to "b".toByteArray()))
            g.addFile("$root/Download/evil/ok.txt", "a".toByteArray())
            g.addFile("$root/DCIM/x.jpg", "b".toByteArray())
            FactEnricher(g).facts(scan(g)) shouldBe emptyMap()
        }
    }

    @Test
    fun `changed extracted file (same size, different CRC) makes it partial`(): Unit = runBlocking {
        val g = FakeStorageGateway(caseInsensitive = true)
        g.addFile("$root/Download/a.zip", zip("x.txt" to "hello".toByteArray(), "y.txt" to "world".toByteArray()))
        g.addFile("$root/Download/a/x.txt", "hello".toByteArray())
        g.addFile("$root/Download/a/y.txt", "WORLD".toByteArray())
        FactEnricher(g).facts(scan(g))["$root/Download/a.zip"] shouldBe setOf(Fact.ARCHIVE_PARTIALLY_EXTRACTED)
    }

    @Test
    fun `renamed sibling folder means no fact`(): Unit = runBlocking {
        val g = FakeStorageGateway(caseInsensitive = true)
        g.addFile("$root/Download/a.zip", zip("x.txt" to "hello".toByteArray()))
        g.addFile("$root/Download/a (1)/x.txt", "hello".toByteArray())
        FactEnricher(g).facts(scan(g)) shouldBe emptyMap()
    }

    @Test
    fun `garbage zip is ignored`(): Unit = runBlocking {
        val g = FakeStorageGateway(caseInsensitive = true)
        g.addFile("$root/Download/a.zip", ByteArray(500) { 7 })
        g.addFile("$root/Download/a/x.txt", "hello".toByteArray())
        FactEnricher(g).facts(scan(g)) shouldBe emptyMap()
    }

    private suspend fun scanAll(g: FakeStorageGateway, vararg roots: String): List<ScanItem> =
        Scanner(g).scan(roots.map { KPath.Local(it) }).filterIsInstance<ScanEvent.Batch>().toList().flatMap { it.items }

    @Test
    fun `a copy in our own trash, on a removable volume or in a backup folder is no witness (H2)`(): Unit =
        runBlocking {
            val sd = "/storage/1234-ABCD"
            val g = FakeStorageGateway(caseInsensitive = true, volumeRoots = listOf(root, sd))
            val bytes = ByteArray(3_000) { 6 }
            val sent = "$root/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/Sent/IMG_7.jpg"
            g.addFile(sent, bytes)
            g.addFile("$root/.KeepClearTrash/20261101/00000000-0000-4000-8000-000000000001/IMG_7.jpg", bytes)
            g.addFile("$sd/DCIM/IMG_7.jpg", bytes)
            g.addFile("$root/KeepClear/OnePlus 10T/Camera/IMG_7.jpg", bytes)
            FactEnricher(g).facts(scanAll(g, root, sd)) shouldBe emptyMap()
            g.addFile("$root/DCIM/Camera/IMG_7.jpg", bytes)
            val e = FactEnricher(g).enrich(scanAll(g, root, sd))
            e.facts.keys shouldBe setOf(sent)
            e.evidence.getValue(sent).witnesses.map { it.path } shouldBe listOf("$root/DCIM/Camera/IMG_7.jpg")
        }

    @Test
    fun `an extracted archive's evidence lists every extracted file (H2)`(): Unit = runBlocking {
        val g = FakeStorageGateway(caseInsensitive = true)
        g.addFile("$root/Download/a.zip", zip("x.txt" to "hello".toByteArray(), "d/y.txt" to "world".toByteArray()))
        g.addFile("$root/Download/a/x.txt", "hello".toByteArray())
        g.addFile("$root/Download/a/d/y.txt", "world".toByteArray())
        val ev = FactEnricher(g).enrich(scan(g)).evidence.getValue("$root/Download/a.zip")
        ev.witnesses.map { it.path }.toSet() shouldBe setOf("$root/Download/a/x.txt", "$root/Download/a/d/y.txt")
        ev.witnesses.map { it.size }.toSet() shouldBe setOf(5L)
    }

    /** Keeps everything it is given, by path, size, date and identity. */
    private class Kept : HashCache {
        private val kept = HashMap<List<Any?>, Any>()

        private fun key(i: ScanItem) = listOf(i.path, i.size, i.mtimeMillis, i.identity)

        private fun key(s: Stat) = listOf(s.path, s.size, s.mtimeMillis, s.identity)

        override suspend fun get(item: ScanItem) = kept[key(item) + "hash"] as String?

        override suspend fun put(item: ScanItem, sha256: String) {
            kept[key(item) + "hash"] = sha256
        }

        override suspend fun extracted(file: Stat) = kept[key(file)] as Checksums?

        override suspend fun putExtracted(file: Stat, sums: Checksums) {
            kept[key(file)] = sums
        }
    }

    /** The files that were opened since the last call. */
    private class Opened(g: FakeStorageGateway) {
        private val paths = mutableListOf<String>()

        init {
            g.beforeOp = { op, path ->
                if (op ==
                    FakeStorageGateway.Op.OPEN_READ
                ) {
                    paths += (path as KPath.Local).absolute.substringAfterLast('/')
                }
            }
        }

        fun take() = paths.toSet().also { paths.clear() }
    }

    @Test
    fun `S9 an archive is opened only when a folder is beside it, and its files again only when they changed`(): Unit =
        runBlocking {
            val g = FakeStorageGateway(caseInsensitive = true)
            g.addFile("$root/Download/a.zip", zip("x.txt" to "hello".toByteArray(), "y.txt" to "world".toByteArray()))
            g.addFile("$root/Download/a/x.txt", "hello".toByteArray())
            g.addFile("$root/Download/a/y.txt", "world".toByteArray())
            g.addFile("$root/Download/alone.zip", zip("x.txt" to "hello".toByteArray()))
            g.addFile("$root/Download/bad.zip", zip("../x.txt" to "hello".toByteArray()))
            g.addFile("$root/Download/bad/x.txt", "hello".toByteArray())
            val opened = Opened(g)
            val kept = Kept()

            suspend fun look() = FactEnricher(g, kept).enrich(scan(g))
            val first = look()
            first.facts shouldBe mapOf("$root/Download/a.zip" to setOf(Fact.ARCHIVE_FULLY_EXTRACTED))
            opened.take() shouldBe setOf("a.zip", "bad.zip", "x.txt", "y.txt")
            look() shouldBe first
            // Only the lists of names inside them, never the files that came out.
            opened.take() shouldBe setOf("a.zip", "bad.zip")
            // The answer without anything kept is the same one.
            FactEnricher(g).enrich(scan(g)) shouldBe first
            opened.take()
            // One extracted file is another one now: only that one is read.
            g.modify("$root/Download/a/y.txt", Content.Bytes("WORLD".toByteArray()), mtime = 77_000)
            look().facts shouldBe mapOf("$root/Download/a.zip" to setOf(Fact.ARCHIVE_PARTIALLY_EXTRACTED))
            opened.take() shouldBe setOf("a.zip", "bad.zip", "y.txt")
            // So is the archive.
            g.modify("$root/Download/a.zip", Content.Bytes(zip("x.txt" to "hello".toByteArray())), mtime = 88_000)
            look().facts shouldBe mapOf("$root/Download/a.zip" to setOf(Fact.ARCHIVE_FULLY_EXTRACTED))
            opened.take() shouldBe setOf("a.zip", "bad.zip")
        }

    @Test
    fun `S9 a file of another size is not the extracted one, whatever its checksum`(): Unit = runBlocking {
        // These four bytes have the checksum 0, and so has a file without any.
        val four = byteArrayOf(0x9D.toByte(), 0x0A, 0xD9.toByte(), 0x6D)
        java.util.zip.CRC32().apply { update(four) }.value shouldBe 0
        val g = FakeStorageGateway(caseInsensitive = true)
        g.addFile("$root/Download/a.zip", zip("x.txt" to four))
        g.addFile("$root/Download/a/x.txt", ByteArray(0))
        FactEnricher(g, Kept()).facts(scan(g)) shouldBe emptyMap()
    }

    @Test
    fun `S9 a new file of the same size costs a look at its ends, not a full reading`(): Unit = runBlocking {
        val g = FakeStorageGateway(caseInsensitive = true)
        val sent = "$root/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Video/Sent/v.mp4"
        g.addFile(sent, 5_000_000, seed = 1)
        g.addFile("$root/DCIM/v.mp4", 5_000_000, seed = 1)
        val counting = CountingGateway(g)
        val kept = Kept()
        FactEnricher(counting, kept).facts(scan(g)).keys shouldBe setOf(sent)
        // The copy is gone; what is known about the sent one is still known.
        g.delete(KPath.Local("$root/DCIM/v.mp4"))
        g.addFile("$root/DCIM/another.mp4", 5_000_000, seed = 2)
        counting.reset()
        FactEnricher(counting, kept).facts(scan(g)) shouldBe emptyMap()
        (counting.bytesRead < 100_000) shouldBe true
    }

    @Test
    fun `S9 an archive that could not be read once is tried again`(): Unit = runBlocking {
        val g = FakeStorageGateway(caseInsensitive = true)
        g.addFile("$root/Download/a.zip", zip("x.txt" to "hello".toByteArray()))
        g.addFile("$root/Download/a/x.txt", "hello".toByteArray())
        val kept = Kept()
        for (away in listOf("a.zip", "x.txt")) {
            g.beforeOp = { op, path ->
                if (op == FakeStorageGateway.Op.OPEN_READ && (path as KPath.Local).absolute.endsWith(away)) {
                    throw StorageException.Io(path, java.io.IOException("away"))
                }
            }
            FactEnricher(g, kept).facts(scan(g)) shouldBe emptyMap()
        }
        g.beforeOp = null
        FactEnricher(g, kept).facts(scan(g)).keys shouldBe setOf("$root/Download/a.zip")
    }

    @Test
    fun `S9 what was kept never deletes - the executor reads the extracted files again (D6)`(): Unit = runBlocking {
        val g = FakeStorageGateway(caseInsensitive = true)
        g.addFile("$root/Download/a.zip", zip("x.txt" to "hello".toByteArray()))
        g.addFile("$root/Download/a/x.txt", "hello".toByteArray(), mtime = 55_000)
        val kept = Kept()
        FactEnricher(g, kept).facts(scan(g)).size shouldBe 1
        // Other content with the same size and date: nothing but reading it can tell.
        g.modify("$root/Download/a/x.txt", Content.Bytes("HELLO".toByteArray()), mtime = 55_000)
        clean(g, kept, "$root/Download/a.zip").results.single().shouldBeInstanceOf<OpResult.Skipped>().reason shouldBe
            SkipReason.WITNESS_GONE
        g.exists("$root/Download/a.zip") shouldBe true
    }

    /** A Sent video and its copy in the camera folder, already compared once. */
    private fun comparedVideos(kept: Kept): FakeStorageGateway = runBlocking {
        FakeStorageGateway(caseInsensitive = true).also { g ->
            g.addFile(sentVideo, video, mtime = 55_000)
            g.addFile("$root/DCIM/v.mp4", video, mtime = 44_000)
            FactEnricher(g, kept).facts(scan(g)).keys shouldBe setOf(sentVideo)
        }
    }

    private val sentVideo = "$root/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Video/Sent/v.mp4"
    private val video = ByteArray(40_000) { (it % 97).toByte() }

    @Test
    fun `S9 a file written over with the same size and date is no duplicate, whatever was remembered`(): Unit =
        runBlocking {
            val kept = Kept()
            val g = comparedVideos(kept)
            g.modify(sentVideo, Content.Bytes(video.copyOf().also { it[10] = 99 }), mtime = 55_000)
            FactEnricher(g, kept).facts(scan(g)) shouldBe emptyMap()
        }

    @Test
    fun `S9 a duplicate that changed only in the middle stays - the executor reads all of it again`(): Unit =
        runBlocking {
            val kept = Kept()
            val g = comparedVideos(kept)
            // Neither its size, its date, its beginning nor its end tells.
            g.modify(sentVideo, Content.Bytes(video.copyOf().also { it[20_000] = 99 }), mtime = 55_000)
            val report = clean(g, kept, sentVideo)
            report.results.single().shouldBeInstanceOf<OpResult.Skipped>().reason shouldBe SkipReason.CHANGED
            g.exists(sentVideo) shouldBe true
            // Back to what it was, it goes.
            g.modify(sentVideo, Content.Bytes(video), mtime = 55_000)
            clean(g, kept, sentVideo).results.single().shouldBeInstanceOf<OpResult.Done>()
            g.exists(sentVideo) shouldBe false
            g.exists("$root/DCIM/v.mp4") shouldBe true
        }

    @Test
    fun `S9 an archive written over with the same size and date is looked into again`(): Unit = runBlocking {
        val g = FakeStorageGateway(caseInsensitive = true)
        g.addFile("$root/Download/a.zip", zip("x.txt" to "hello".toByteArray()), mtime = 55_000)
        g.addFile("$root/Download/a/x.txt", "hello".toByteArray())
        val kept = Kept()
        FactEnricher(g, kept).facts(scan(g)).size shouldBe 1
        g.modify("$root/Download/a.zip", Content.Bytes(zip("x.txt" to "HELLO".toByteArray())), mtime = 55_000)
        FactEnricher(g, kept).facts(scan(g)) shouldBe emptyMap()
    }

    /** Scans, and puts the SAFE item [path] in the trash as "Clean now" does. */
    private suspend fun clean(g: FakeStorageGateway, kept: HashCache, path: String): ExecutionReport.Ran {
        val items = scan(g)
        val found = FactEnricher(g, kept).enrich(items)
        val item = items.map { Classifier().classify(it, found.facts[it.path].orEmpty(), OwnerDevice.NOW) }
            .filter { it.item.path == path }
        item.single().category shouldBe Category.SAFE
        val protectedPaths = ProtectedPaths()
        val trash = TrashManager(g, InMemoryTrashIndex(), FakeSigner(), FakeClock(), protectedPaths, listOf(root))
        val executor = ActionExecutor(g, SafetyGuard(protectedPaths), protectedPaths, trash, "s")
        return executor.run(
            CleanPlanner.plan("p", item, found.evidence, "clean").confirm(1, "s"),
        ) as ExecutionReport.Ran
    }
}
