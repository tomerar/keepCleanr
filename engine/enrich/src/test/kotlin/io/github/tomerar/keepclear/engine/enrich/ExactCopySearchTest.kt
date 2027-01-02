// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.engine.enrich

import io.github.tomerar.keepclear.core.safety.ActionExecutor
import io.github.tomerar.keepclear.core.safety.ActionHandler
import io.github.tomerar.keepclear.core.safety.Confirmation
import io.github.tomerar.keepclear.core.safety.ConsentRequest
import io.github.tomerar.keepclear.core.safety.ExecutionReport
import io.github.tomerar.keepclear.core.safety.OpResult
import io.github.tomerar.keepclear.core.safety.PlannedOp
import io.github.tomerar.keepclear.core.safety.ProtectedPaths
import io.github.tomerar.keepclear.core.safety.SafetyGuard
import io.github.tomerar.keepclear.core.safety.SkipReason
import io.github.tomerar.keepclear.core.storage.FakeStorageGateway
import io.github.tomerar.keepclear.core.storage.FakeStorageGateway.Content
import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.core.storage.StorageGateway
import io.github.tomerar.keepclear.engine.classify.ClassifiedItem
import io.github.tomerar.keepclear.engine.classify.Classifier
import io.github.tomerar.keepclear.engine.classify.Total
import io.github.tomerar.keepclear.engine.scan.CountingGateway
import io.github.tomerar.keepclear.engine.scan.ScanEvent
import io.github.tomerar.keepclear.engine.scan.ScanItem
import io.github.tomerar.keepclear.engine.scan.Scanner
import io.github.tomerar.keepclear.engine.trash.FakeClock
import io.github.tomerar.keepclear.engine.trash.FakeSigner
import io.github.tomerar.keepclear.engine.trash.InMemoryTrashIndex
import io.github.tomerar.keepclear.engine.trash.TrashManager
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.longs.shouldBeLessThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.checkAll
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test

/** S10c: exact copies anywhere on the phone, on controlled files only. */
class ExactCopySearchTest {
    private val root = "/storage/emulated/0"
    private val now = 1_700_000_000_000L
    private val old = now - 90L * 86_400_000
    private val fake = FakeStorageGateway(clock = { now })

    private val photo = "$root/Documents/Trip/beach.jpg"
    private val copyInDownloads = "$root/Download/beach (1).jpg"

    private fun bytes(size: Int, seed: Int, change: Int? = null) =
        ByteArray(size) { (it * 31 + seed).toByte() }.also { b -> change?.let { b[it] = (b[it] + 1).toByte() } }

    private suspend fun classified(
        keep: List<String> = emptyList(),
        edit: (ScanItem) -> ScanItem = { it },
    ): List<ClassifiedItem> {
        val classifier = Classifier(keptByUser = keep)
        return Scanner(fake).scan(listOf(KPath.Local(root))).filterIsInstance<ScanEvent.Batch>().toList()
            .flatMap { it.items }.map { classifier.classify(edit(it), now = now) }
    }

    private suspend fun search(items: List<ClassifiedItem>, cache: HashCache? = null) =
        ExactCopySearch(fake, cache).search(ExactCopySearch.candidates(items))

    private fun paths(search: CopySearch) = search.groups.map { g -> g.copies.map { it.path } }

    @Test
    fun `copies are found across folders, names and dates, for every kind of file`(): Unit = runBlocking {
        fun twice(a: String, b: String, seed: Long, size: Long) {
            fake.addFile(a, size, old, seed)
            fake.addFile(b, size, old + 5_000, seed)
        }
        twice(photo, copyInDownloads, seed = 1, size = 2_000_000)
        twice("$root/Documents/tax.pdf", "$root/Download/tax-final.PDF", seed = 2, size = 300_000)
        twice("$root/Download/app.apk", "$root/Documents/app-old.apk", seed = 3, size = 40_000_000)
        twice("$root/Movies/clip.mp4", "$root/Download/clip.mp4", seed = 4, size = 90_000_000)
        val found = search(classified())
        found.finished shouldBe true
        found.skipped shouldBe 0
        // The biggest gain first, and inside a group the oldest first.
        paths(found) shouldContainExactly listOf(
            listOf("$root/Movies/clip.mp4", "$root/Download/clip.mp4"),
            listOf("$root/Download/app.apk", "$root/Documents/app-old.apk"),
            listOf(photo, copyInDownloads),
            listOf("$root/Documents/tax.pdf", "$root/Download/tax-final.PDF"),
        )
        found.checked shouldBe found.total.files
        found.checkedBytes shouldBe found.total.bytes
    }

    @Test
    fun `the same name, size and date with one other byte is no copy, wherever that byte is`(): Unit = runBlocking {
        val size = 200_000
        for ((i, change) in listOf(0, 5_000, size / 2, size - 5_000, size - 1).withIndex()) {
            fake.addFile("$root/Download/$i/scan.pdf", bytes(size, seed = i), old)
            fake.addFile("$root/Documents/$i/scan.pdf", bytes(size, seed = i, change = change), old)
        }
        val found = search(classified())
        found.groups shouldBe emptyList()
        found.checked shouldBe 10
        found.skipped shouldBe 0
    }

    @Test
    fun `two identical files of 500 MB can free 500 MB at most, three 1 GB`(): Unit = runBlocking {
        val size = 500_000_000L
        val items = listOf("a", "b", "c").map { item("$root/Download/$it.mp4", size) }

        fun group(n: Int) = CopyGroup("00", size, items.take(n).map { ExactCopy(it) })
        group(2).extra shouldBe Total(1, size)
        group(3).extra shouldBe Total(2, 2 * size)
        // One that stays anyway is the one that is left.
        CopyGroup("00", size, listOf(ExactCopy(items[0], Stays.MEMORY), ExactCopy(items[1]))).extra shouldBe
            Total(1, size)
        CopyGroup("00", size, listOf(ExactCopy(items[0], Stays.MEMORY), ExactCopy(items[1], Stays.FAVOURITE)))
            .extra shouldBe Total(0, 0)
    }

    @Test
    fun `another name of one file is not a copy of it, and is never offered`(): Unit = runBlocking {
        fake.addFile(photo, 2_000_000, old, 1)
        fake.addHardLink("$root/Documents/link.jpg", photo)
        search(classified()).groups shouldBe emptyList()
        // The same folder written in another way.
        val item = classified().first { it.item.path == photo }
        val alias = item.copy(item = item.item.copy(path = photo.replace("Documents", "documents"), identity = null))
        ExactCopySearch.candidates(listOf(item, alias)).total shouldBe Total()
        // With a real copy beside it, the pair counts once and stays; the copy can go.
        fake.addFile(copyInDownloads, 2_000_000, old, 1)
        val group = search(classified()).groups.single()
        group.copies.size shouldBe 2
        group.copies.map { it.stays } shouldContainExactly listOf(Stays.NOT_SURE, null)
        group.extra shouldBe Total(1, 2_000_000)
    }

    @Test
    fun `memories and favourites stay, what the user kept and what is protected is never read`(): Unit = runBlocking {
        val camera = "$root/DCIM/Camera/IMG_1.jpg"
        val kept = "$root/Documents/kept.jpg"
        val favourite = "$root/Documents/favourite.jpg"
        for (path in listOf(camera, kept, favourite, copyInDownloads)) fake.addFile(path, 2_000_000, old, 1)
        fake.addFile("$root/WhatsApp/Databases/msgstore.pdf", 2_000_000, old, 1)
        val opened = mutableListOf<String>()
        fake.beforeOp = { op, path -> if (op == FakeStorageGateway.Op.OPEN_READ) opened += path.toString() }
        val items = classified(keep = listOf(kept)) { it.copy(isFavorite = it.path == favourite) }
        val group = search(items).groups.single()
        group.copies.associate { it.path to it.stays } shouldBe
            mapOf(camera to Stays.MEMORY, favourite to Stays.FAVOURITE, copyInDownloads to null)
        opened.toSet() shouldBe setOf(camera, favourite, copyInDownloads)
        group.canChoose(copyInDownloads, emptySet()) shouldBe true
        group.canChoose(camera, emptySet()) shouldBe false
        // A photo of an album is a memory as much as one of the camera: shown, with nothing to remove.
        fake.addFile("$root/DCIM/Camera/IMG_2.jpg", 3_000_000, old, 2)
        fake.addFile("$root/Pictures/Trip/IMG_2.jpg", 3_000_000, old, 2)
        val album = search(classified(keep = listOf(kept))).groups.single { it.size == 3_000_000L }
        album.copies.map { it.stays } shouldContainExactly listOf(Stays.MEMORY, Stays.MEMORY)
        album.extra shouldBe Total()
        // Nobody could say whether it is a favourite: it stays too.
        search(classified { it.copy(flagsKnown = false) }).groups.map { it.extra } shouldBe listOf(Total(), Total())
    }

    @Test
    fun `junk, small files, unknown kinds, other apps' folders, bins, cards and backups are left out`(): Unit =
        runBlocking {
            val places = listOf(
                "$root/DCIM/.thumbnails/1.jpg", // junk that "Clean now" has already
                "$root/Download/data.bin", // an unknown kind
                "$root/Android/media/com.example.app/files/1.jpg", // another app's own folder
                "$root/KeepClear/Pixel/1.jpg", // a backup
                "$root/.KeepClearTrash/files/1.jpg",
                "/storage/1234-ABCD/DCIM/1.jpg", // a card can be taken out
            )
            val items = places.map { item(it, 2_000_000) } + item("$root/Pictures/bin.jpg", 2_000_000, trashed = true)
            ExactCopySearch.candidates(items + item(photo, 2_000_000)).total shouldBe Total()
            val small = listOf(photo, copyInDownloads).map { item(it, ExactCopySearch.MIN_BYTES - 1) }
            ExactCopySearch.candidates(small).total shouldBe Total()
            val enough = listOf(photo, copyInDownloads).map { item(it, ExactCopySearch.MIN_BYTES) }
            ExactCopySearch.candidates(enough).total shouldBe Total(2, 200_000)
        }

    private fun item(path: String, size: Long, trashed: Boolean = false) =
        Classifier().classify(ScanItem(KPath.Local(path), path, size, old, isTrashed = trashed), now = now)

    @Test
    fun `a file that is gone, unreadable or changed since the scan is skipped and said so`(): Unit = runBlocking {
        fake.addFile(photo, 2_000_000, old, 1)
        for (i in 1..4) fake.addFile("$root/Download/$i.jpg", 2_000_000, old, 1)
        val items = classified()
        fake.delete(KPath.Local("$root/Download/1.jpg"))
        fake.revoke("$root/Download/2.jpg")
        fake.setMtime("$root/Download/3.jpg", old + 1)
        val found = search(items)
        paths(found) shouldContainExactly listOf(listOf(photo, "$root/Download/4.jpg"))
        found.skipped shouldBe 3
        found.checked shouldBe 5
    }

    @Test
    fun `access taken back halfway ends with what was proved before`(): Unit = runBlocking {
        fake.addFile("$root/Movies/a.mp4", 50_000_000, old, 1)
        fake.addFile("$root/Movies/b.mp4", 50_000_000, old, 1)
        fake.addFile(photo, 2_000_000, old, 2)
        fake.addFile(copyInDownloads, 2_000_000, old, 2)
        val items = classified()
        // Right in the middle of the second video.
        fake.onReadProgress = { path, read ->
            if (path.toString().endsWith("b.mp4") && read > 20_000_000) {
                fake.onReadProgress = null
                fake.revoke("$root/Movies")
                throw SecurityException("revoked")
            }
        }
        val found = search(items)
        paths(found) shouldContainExactly listOf(listOf(photo, copyInDownloads))
        found.skipped shouldBe 1
    }

    @Test
    fun `Stop ends inside a long file, and looking again doesn't read it twice`(): Unit = runBlocking {
        val cache = Remembered()
        fake.addFile("$root/Movies/a.mp4", 500_000_000, old, 1)
        fake.addFile("$root/Download/a.mp4", 500_000_000, old, 1)
        val counting = CountingGateway(fake)
        val candidates = ExactCopySearch.candidates(classified())
        val search = ExactCopySearch(counting, cache)
        var last: CopySearch? = null
        shouldThrow<CancellationException> {
            search.search(
                candidates,
                onProgress = { last = it },
                checkCancelled = { if (counting.bytesRead > 600_000_000) throw CancellationException("stop") },
            )
        }
        counting.bytesRead shouldBeLessThan 603_000_000
        last!!.finished shouldBe false
        last.groups shouldBe emptyList()
        last.checked shouldBe 1
        counting.reset()
        search.search(candidates).groups.single().copies.size shouldBe 2
        // The first video is remembered; its two ends are looked at again all the same.
        counting.bytesRead shouldBeLessThan 501_000_000
    }

    @Test
    fun `a remembered file that was written over in place is not believed`(): Unit = runBlocking {
        val cache = Remembered()
        fake.addFile(photo, bytes(300_000, 1), old)
        fake.addFile(copyInDownloads, bytes(300_000, 1), old)
        val items = classified()
        search(items, cache).groups.size shouldBe 1
        fake.modify(copyInDownloads, Content.Bytes(bytes(300_000, 7)), mtime = old)
        search(items, cache).groups shouldBe emptyList()
    }

    @Test
    fun `files whose ends differ are not read to the end`(): Unit = runBlocking {
        fake.addFile("$root/Movies/a.mp4", 500_000_000, old, 1)
        fake.addFile("$root/Movies/b.mp4", 500_000_000, old, 2)
        val counting = CountingGateway(fake)
        val found = ExactCopySearch(counting).search(ExactCopySearch.candidates(classified()))
        found.groups shouldBe emptyList()
        found.checked shouldBe 2
        counting.bytesRead shouldBe 4L * ExactCopySearch.SAMPLE_BYTES
    }

    // -------------------------------------------------------------------------- the choke point

    private fun trashOf(gateway: FakeStorageGateway) = TrashManager(
        gateway,
        InMemoryTrashIndex(),
        FakeSigner(),
        FakeClock(now),
        ProtectedPaths(),
        volumeRoots = listOf(root),
    )

    private val trash = trashOf(fake)

    private suspend fun remove(search: CopySearch, items: List<ClassifiedItem>, chosen: Set<String>): ExecutionReport {
        val evidence = search.groups.fold(emptyMap<String, Evidence>()) { all, g -> all + g.evidence(chosen) }
        val plan = CleanPlanner.plan("p", items.filter { it.item.path in chosen }, evidence, "copies")
        val rules = ProtectedPaths()
        return ActionExecutor(
            fake,
            SafetyGuard(rules),
            rules,
            trash,
            "s",
        ).run(plan.confirm(Confirmation.of(chosen, now), "s"))
    }

    @Test
    fun `a chosen copy goes to the trash after both were read again`(): Unit = runBlocking {
        fake.addFile(photo, 2_000_000, old, 1)
        fake.addFile(copyInDownloads, 2_000_000, old, 1)
        val items = classified()
        val report = remove(search(items), items, setOf(copyInDownloads)) as ExecutionReport.Ran
        report.done.single().op.displayPath shouldBe copyInDownloads
        fake.exists(photo) shouldBe true
        trash.entries().single().originalPath shouldBe copyInDownloads
    }

    @Test
    fun `a plan with every copy is refused and nothing moves (P02)`(): Unit = runBlocking {
        for (path in listOf(photo, copyInDownloads, "$root/Documents/b.jpg")) fake.addFile(path, 2_000_000, old, 1)
        val items = classified()
        val found = search(items)
        val all = found.groups.single().copies.mapTo(HashSet()) { it.path }
        remove(found, items, all).shouldBeInstanceOf<ExecutionReport.Rejected>()
        fake.files(root).size shouldBe 3
        // All but one is fine, whichever it is.
        for (left in all) found.groups.single().canChoose(left, all - left) shouldBe false
        (remove(found, items, all - photo) as ExecutionReport.Ran).done.size shouldBe 2
        fake.exists(photo) shouldBe true
    }

    @Test
    fun `when the copy that stays is gone or changed meanwhile, the chosen one stays (P01, P02)`(): Unit = runBlocking {
        fake.addFile(photo, bytes(300_000, 1), old)
        fake.addFile(copyInDownloads, bytes(300_000, 1), old)
        val items = classified()
        val found = search(items)

        suspend fun reason() = (remove(found, items, setOf(copyInDownloads)) as ExecutionReport.Ran)
            .results.single().shouldBeInstanceOf<OpResult.Skipped>().reason
        // The same size and date, another middle: only reading it tells.
        fake.modify(photo, Content.Bytes(bytes(300_000, 1, change = 150_000)), mtime = old)
        reason() shouldBe SkipReason.WITNESS_GONE
        fake.modify(photo, Content.Bytes(bytes(300_000, 1)), mtime = old)
        fake.modify(copyInDownloads, Content.Bytes(bytes(300_000, 1, change = 150_000)), mtime = old)
        reason() shouldBe SkipReason.CHANGED
        fake.delete(KPath.Local(photo))
        reason() shouldBe SkipReason.WITNESS_GONE
        fake.exists(copyInDownloads) shouldBe true
    }

    /** What the Play build sees: the same files, reached only through Android's library. */
    private inner class Library(val rows: Map<KPath.Media, String>) : StorageGateway by fake {
        private fun file(path: KPath) = KPath.Local(rows.getValue(path as KPath.Media))

        override suspend fun stat(path: KPath) = fake.stat(file(path))?.let {
            // A row's identity is that of a version: here the same for every row.
            it.copy(path = path, identity = "generation 1")
        }

        override suspend fun openRead(path: KPath) = fake.openRead(file(path))
    }

    @Test
    fun `files seen only through Android's library - Android is asked, after both were read again`(): Unit =
        runBlocking {
            fake.addFile(photo, bytes(300_000, 1), old)
            fake.addFile(copyInDownloads, bytes(300_000, 1), old)
            val library = Library(
                listOf(photo, copyInDownloads).withIndex()
                    .associate { (i, path) -> KPath.Media("external_primary", i + 1L) to path },
            )
            val items = library.rows.map { (row, path) ->
                Classifier().classify(ScanItem(row, path, 300_000, old, mediaId = row.id), now = now)
            }
            val found = ExactCopySearch(library, null).search(ExactCopySearch.candidates(items))
            paths(found).single() shouldContainExactlyInAnyOrder listOf(photo, copyInDownloads)

            val asked = mutableListOf<PlannedOp>()
            val android = object : ActionHandler by trash {
                override fun needsConsent(op: PlannedOp) = true

                override suspend fun requestConsent(ops: List<PlannedOp>): List<ConsentRequest> {
                    asked += ops
                    return emptyList()
                }
            }

            suspend fun remove(): ExecutionReport.Ran {
                val chosen = setOf(copyInDownloads)
                val plan = CleanPlanner.plan(
                    "p",
                    items.filter { it.item.path in chosen },
                    found.groups.single().evidence(chosen),
                    "copies",
                )
                val rules = ProtectedPaths()
                return ActionExecutor(library, SafetyGuard(rules), rules, android, "s")
                    .run(plan.confirm(Confirmation.of(chosen, now), "s")) as ExecutionReport.Ran
            }
            remove().results.single().shouldBeInstanceOf<OpResult.NeedsConsent>()
            asked.single().displayPath shouldBe copyInDownloads
            // The copy that stays was written over: Android isn't even asked.
            asked.clear()
            fake.modify(photo, Content.Bytes(bytes(300_000, 1, change = 150_000)), mtime = old)
            remove().results.single().shouldBeInstanceOf<OpResult.Skipped>().reason shouldBe SkipReason.WITNESS_GONE
            asked shouldBe emptyList()
            fake.exists(copyInDownloads) shouldBe true
        }

    @Test
    fun `property - groups are exactly the files with equal bytes, and any choice leaves one of each`(): Unit =
        runBlocking {
            // Each number is a file: its content is one of six, three of which differ in one byte only.
            checkAll(60, Arb.list(Arb.int(0..5), 2..12), Arb.int(0..4095)) { contents, pick ->
                val disk = FakeStorageGateway(clock = { now })
                val size = 120_000

                fun content(c: Int) = when (c) {
                    in 0..2 -> bytes(size, 1, change = listOf(null, 60_000, size - 1)[c])
                    else -> bytes(size + c, c)
                }
                val folders = listOf("Download", "Documents", "Pictures/Trip")
                val files = contents.mapIndexed { i, c ->
                    "$root/${folders[i % 3]}/$i.pdf".also { disk.addFile(it, content(c), old) } to c
                }
                val items = files.map { (path, _) ->
                    val stat = disk.stat(KPath.Local(path))!!
                    Classifier().classify(ScanItem(stat.path, path, stat.size, old, stat.identity), now = now)
                }
                val found = ExactCopySearch(disk).search(ExactCopySearch.candidates(items))
                val expected = files.groupBy({ it.second }, { it.first }).values.filter { it.size > 1 }
                found.groups.map { g -> g.copies.map { it.path }.toSet() } shouldContainExactlyInAnyOrder
                    expected.map { it.toSet() }
                // Any choice the screen allows, one tap after the other.
                val chosen = LinkedHashSet<String>()
                for (group in found.groups) {
                    for ((i, copy) in group.copies.withIndex()) {
                        if ((pick shr (i % 12)) and 1 == 1 && group.canChoose(copy.path, chosen)) chosen += copy.path
                    }
                }
                if (chosen.isEmpty()) return@checkAll
                val evidence = found.groups.fold(emptyMap<String, Evidence>()) { all, g -> all + g.evidence(chosen) }
                val plan = CleanPlanner.plan("p", items.filter { it.item.path in chosen }, evidence, "copies")
                val rules = ProtectedPaths()
                val report = ActionExecutor(disk, SafetyGuard(rules), rules, trashOf(disk), "s")
                    .run(plan.confirm(Confirmation.of(chosen, now), "s")) as ExecutionReport.Ran
                report.done.map { it.op.displayPath }.toSet() shouldBe chosen
                for (paths in expected) paths.any { disk.exists(it) } shouldBe true
            }
        }

    @Test
    fun `nothing worth comparing reads nothing`(): Unit = runBlocking {
        fake.addFile(photo, 2_000_000, old, 1)
        val counting = CountingGateway(fake)
        val candidates = ExactCopySearch.candidates(classified())
        candidates.total shouldBe Total()
        ExactCopySearch(counting).search(candidates) shouldBe CopySearch(Total(), finished = true)
        counting.bodiesOpened shouldBe 0
    }

    private class Remembered : HashCache {
        private val known = HashMap<String, String>()

        private fun key(item: ScanItem) = "${item.path} ${item.size} ${item.mtimeMillis} ${item.identity}"

        override suspend fun get(item: ScanItem): String? = known[key(item)]

        override suspend fun put(item: ScanItem, sha256: String) {
            known[key(item)] = sha256
        }
    }
}
