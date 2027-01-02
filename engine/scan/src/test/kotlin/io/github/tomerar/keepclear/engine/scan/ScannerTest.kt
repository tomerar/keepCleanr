// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.engine.scan

import io.github.tomerar.keepclear.core.storage.FakeStorageGateway
import io.github.tomerar.keepclear.core.storage.FakeStorageGateway.Op
import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.core.storage.StorageException
import io.github.tomerar.keepclear.testing.fixtures.OwnerDevice
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test

class ScannerTest {
    private val root = KPath.Local(OwnerDevice.ROOT)
    private val clone = KPath.Local(OwnerDevice.CLONE_ROOT)

    private suspend fun Scanner.items(vararg roots: KPath.Local) =
        scan(roots.toList()).filterIsInstance<ScanEvent.Batch>().toList().flatMap { it.items }

    private suspend fun Scanner.done(vararg roots: KPath.Local) =
        scan(roots.toList()).toList().last() as ScanEvent.Done

    @Test
    fun `scans every file of the owner fixture exactly once`(): Unit = runBlocking {
        val f = OwnerDevice.build()
        val items = Scanner(f.gateway).items(root, clone)
        items.map { it.path }.sorted() shouldBe f.gateway.files()
        items.sumOf { it.size } shouldBe f.gateway.files().sumOf { f.gateway.contentOf(it)!!.size }
        Scanner(f.gateway).done(root, clone).complete shouldBe true
    }

    @Test
    fun `symlink loop is not followed and is counted`(): Unit = runBlocking {
        val f = OwnerDevice.build()
        val done = Scanner(f.gateway).done(root)
        done.skippedSymlinks shouldBe 1
    }

    @Test
    fun `Android data and obb are skipped without Shizuku`(): Unit = runBlocking {
        val f = OwnerDevice.build()
        f.gateway.addFile("${OwnerDevice.ROOT}/Android/data/org.telegram.messenger/files/cache.bin", size = 10)
        f.gateway.addFile("${OwnerDevice.ROOT}/Android/obb/com.game/main.obb", size = 10)
        val scanner = Scanner(f.gateway)
        scanner.items(root).none { "/Android/data/" in it.path || "/Android/obb/" in it.path } shouldBe true
        scanner.done(root).skippedRestricted shouldContainAll
            listOf("${OwnerDevice.ROOT}/Android/data", "${OwnerDevice.ROOT}/Android/obb")
        Scanner(f.gateway, readRestrictedAppDirs = true).items(root).any { "/Android/data/" in it.path } shouldBe true
    }

    @Test
    fun `hebrew, NFD and RLM names come through unchanged`(): Unit = runBlocking {
        val f = OwnerDevice.build()
        Scanner(f.gateway).items(root).map { it.path } shouldContainAll f.paths(OwnerDevice.Tag.UNICODE_NAME)
    }

    @Test
    fun `100k-entry directory streams in bounded batches`(): Unit = runBlocking {
        val f = OwnerDevice.build(hugeDirEntries = 100_000)
        val batches = Scanner(
            f.gateway,
            batchSize = 500,
        ).scan(listOf(root)).filterIsInstance<ScanEvent.Batch>().toList()
        batches.sumOf { it.items.size } shouldBe f.gateway.files(OwnerDevice.ROOT).size
        batches.maxOf { it.items.size } shouldBeLessThanOrEqual 500
    }

    @Test
    fun `scanning only reads, and cancelling leaves nothing behind (SCAN-3)`(): Unit = runBlocking {
        val f = OwnerDevice.build()
        val ops = mutableSetOf<Op>()
        f.gateway.beforeOp = { op, _ -> ops += op }
        val before = f.gateway.files()
        Scanner(f.gateway, batchSize = 10).scan(listOf(root)).take(3).toList()
        Scanner(f.gateway).items(root)
        ops shouldBe setOf(Op.LIST)
        f.gateway.files() shouldBe before
    }

    @Test
    fun `unreadable directory is reported and the scan continues (E-STO-6)`(): Unit = runBlocking {
        val f = OwnerDevice.build()
        f.gateway.fail(Op.LIST, matches = { it.toString().endsWith("/MIUI/ShareMe") })
        val events = Scanner(f.gateway).scan(listOf(root)).toList()
        events.filterIsInstance<ScanEvent.Unreadable>().single().path shouldBe "${OwnerDevice.ROOT}/MIUI/ShareMe"
        // Maintenance S1: nobody saw that folder, so the scan isn't complete (it was, and its index rows were dropped).
        (events.last() as ScanEvent.Done).complete shouldBe false
        events.filterIsInstance<ScanEvent.Batch>().flatMap { it.items }.none { "/MIUI/ShareMe/" in it.path } shouldBe
            true
    }

    @Test
    fun `permission revoked mid-scan ends it as incomplete (E-PERM-1)`(): Unit = runBlocking {
        val f = OwnerDevice.build()
        f.gateway.fail(Op.LIST, matches = {
            it.toString().endsWith("/DCIM/Camera")
        }) { StorageException.PermissionDenied(it) }
        val done = Scanner(f.gateway).scan(listOf(root)).toList().last()
        done.shouldBeInstanceOf<ScanEvent.Done>().complete shouldBe false
    }

    @Test
    fun `unreadable root makes the scan incomplete but other roots are scanned`(): Unit = runBlocking {
        val f = OwnerDevice.build()
        f.gateway.revoke(OwnerDevice.CLONE_ROOT)
        val events = Scanner(f.gateway).scan(listOf(clone, root)).toList()
        (events.last() as ScanEvent.Done).complete shouldBe false
        events.filterIsInstance<ScanEvent.Batch>().flatMap { it.items }.map { it.path } shouldContainAll
            f.paths(OwnerDevice.Tag.SCREENSHOT)
    }

    @Test
    fun `lost volume is reported and other roots are still scanned (E-STO-1)`(): Unit = runBlocking {
        val f = OwnerDevice.build()
        f.gateway.disconnect(OwnerDevice.CLONE_ROOT)
        val events = Scanner(f.gateway).scan(listOf(clone, root)).toList()
        events.filterIsInstance<ScanEvent.VolumeLost>().single().root shouldBe OwnerDevice.CLONE_ROOT
        events.filterIsInstance<ScanEvent.Batch>().flatMap { it.items }.map { it.path } shouldContainAll
            f.paths(OwnerDevice.Tag.SCREENSHOT)
    }

    @Test
    fun `a folder without permission is skipped and the rest is still scanned (E10)`(): Unit = runBlocking {
        val f = OwnerDevice.build()
        // The first folder the walk opens is unreadable (whichever it is, so most of the walk comes after it).
        var denied: String? = null
        f.gateway.fail(Op.LIST, matches = { p ->
            val s = p.toString()
            if (s != OwnerDevice.ROOT && denied == null) denied = s
            s == denied
        }) { StorageException.PermissionDenied(it) }
        val events = Scanner(f.gateway).scan(listOf(root)).toList()
        events.filterIsInstance<ScanEvent.Unreadable>().single().path shouldBe denied
        val paths = events.filterIsInstance<ScanEvent.Batch>().flatMap { it.items }.map { it.path }
        // Everything outside that folder is still found; the scan is not complete, so nothing is forgotten.
        val everythingElse = Scanner(OwnerDevice.build().gateway).items(root).map { it.path }
            .filterNot { it.startsWith("$denied/") }
        paths.sorted() shouldBe everythingElse.sorted()
        (events.last() as ScanEvent.Done).complete shouldBe false
    }

    @Test
    fun `a drive removed mid-scan makes the scan incomplete, so its rows are kept (E10)`(): Unit = runBlocking {
        val f = OwnerDevice.build()
        f.gateway.disconnect(OwnerDevice.CLONE_ROOT)
        (Scanner(f.gateway).scan(listOf(clone, root)).toList().last() as ScanEvent.Done).complete shouldBe false
    }

    @Test
    fun `MediaStore rows enrich walked files`(): Unit = runBlocking {
        val f = OwnerDevice.build()
        val photo = f.paths(OwnerDevice.Tag.CAMERA).first()
        val media = MediaSource { listOf(MediaRow(7, "external_primary", photo, 1, 1, "image/jpeg", true, false, 42)) }
        val items = Scanner(f.gateway, media).items(root)
        val item = items.single { it.path == photo }
        item.mediaId shouldBe 7
        item.isFavorite shouldBe true
        item.mime shouldBe "image/jpeg"
        Scanner(f.gateway, media).done(root).maxGeneration shouldBe 42
    }

    @Test
    fun `MediaStore-only mode yields media items (no file access)`(): Unit = runBlocking {
        val fake = FakeStorageGateway()
        val rows = listOf(
            MediaRow(
                1,
                "external_primary",
                "${OwnerDevice.ROOT}/DCIM/Camera/a.jpg",
                10,
                1,
                "image/jpeg",
                false,
                false,
                5,
            ),
            MediaRow(
                2,
                "external_primary",
                "${OwnerDevice.ROOT}/DCIM/.trashed-1700000000-b.jpg",
                20,
                1,
                "image/jpeg",
                false,
                true,
                6,
            ),
        )
        val items = Scanner(fake, MediaSource { rows }).items()
        items.map { it.ref } shouldBe listOf(KPath.Media("external_primary", 1), KPath.Media("external_primary", 2))
        items.map { it.source }.toSet() shouldBe setOf(Source.MEDIA_STORE)
        items.single { it.mediaId == 2L }.isTrashed shouldBe true
    }

    @Test
    fun `S9 a card whose name begins like a walked root is not below it`(): Unit = runBlocking {
        val fs = FakeStorageGateway().apply { addFile("/storage/1234/DCIM/a.jpg", 1) }
        val other = "/storage/1234-ABCD/DCIM/b.jpg"
        val media = MediaSource { listOf(MediaRow(1, "1234-abcd", other, 1, 1, null, false, false, 1)) }
        Scanner(fs, media).scan(listOf(KPath.Local("/storage/1234"))).toList()
            .filterIsInstance<ScanEvent.Batch>().flatMap { it.items }.map { it.path }
            .sorted() shouldBe listOf(other, "/storage/1234/DCIM/a.jpg")
    }

    @Test
    fun `backup drives, backup folders and anything with the backup marker are never scanned (D5)`(): Unit =
        runBlocking {
            val usb = "/storage/1234-ABCD"
            val stick = "/storage/5678-EF01"
            val fake = FakeStorageGateway(volumeRoots = listOf(OwnerDevice.ROOT, usb, stick))
            fake.addFile("${OwnerDevice.ROOT}/DCIM/Camera/a.jpg", size = 10)
            val backedUp = "$usb/Backups/KeepClear/Phone/Camera/2021/01/a.jpg"
            fake.addFile(backedUp, size = 10)
            fake.addFile("$usb/DCIM/other.jpg", size = 10)
            // A backup place KeepClear doesn't know about (another install), recognised by its marker.
            fake.addFile("$stick/Old backup/.keepclear-target", size = 32)
            fake.addFile("$stick/Old backup/KeepClear/Phone/Camera/b.jpg", size = 10)
            fake.addFile("$stick/Music/song.mp3", size = 10)
            // MediaStore indexes the backup drive's photos too.
            val rows = listOf(
                MediaRow(1, "1234-abcd", backedUp, 10, 1, null, false, false, 1),
                MediaRow(2, "1234-abcd", "$usb/DCIM/other.jpg", 10, 1, null, false, false, 2),
            )
            val scanner = Scanner(
                fake,
                MediaSource { rows },
                excluded = listOf(usb),
                skipFoldersWith = ".keepclear-target",
            )
            scanner.items(KPath.Local(OwnerDevice.ROOT), KPath.Local(usb), KPath.Local(stick)).map { it.path }
                .toSet() shouldBe setOf("${OwnerDevice.ROOT}/DCIM/Camera/a.jpg", "$stick/Music/song.mp3")
            // Only the phone in MediaStore-only mode: the excluded drive's rows are dropped as well.
            Scanner(fake, MediaSource { rows }, excluded = listOf("$usb/backups")).items().map { it.path } shouldBe
                listOf("$usb/DCIM/other.jpg")
        }
}

class ScanDiffTest {
    private fun item(path: String, size: Long = 1, mtime: Long = 1, id: String? = "i") =
        ScanItem(KPath.Local(path), path, size, mtime, id)

    @Test
    fun `added, changed, removed and unchanged`() {
        val previous = listOf(item("/a"), item("/b"), item("/c"), item("/d")).associateBy { it.path }
        val current = listOf(item("/a"), item("/b", size = 2), item("/c", id = "other"), item("/e"))
        val diff = ScanDiff.compute(previous, current)
        diff.added.map { it.path } shouldBe listOf("/e")
        diff.changed.map { it.path } shouldBe listOf("/b", "/c")
        diff.removed shouldBe listOf("/d")
        diff.unchanged shouldBe 1
    }
}

class SpaceModeTest {
    @Test
    fun thresholds() {
        SpaceMode.of(40_000_000) shouldBe SpaceMode.MINIMAL
        SpaceMode.of(99_999_999) shouldBe SpaceMode.MINIMAL
        SpaceMode.of(100_000_000) shouldBe SpaceMode.LIGHT
        SpaceMode.of(499_999_999) shouldBe SpaceMode.LIGHT
        SpaceMode.of(500_000_000) shouldBe SpaceMode.NORMAL
        SpaceMode.MINIMAL.persistScanResults shouldBe false
        SpaceMode.LIGHT.persistScanResults shouldBe false
        SpaceMode.NORMAL.persistScanResults shouldBe true
        SpaceMode.MINIMAL.canStartMove shouldBe false
        SpaceMode.LIGHT.diskThumbnails shouldBe false
        listOf(SpaceMode.NORMAL, SpaceMode.LIGHT) shouldContain SpaceMode.of(1L shl 40)
    }
}
