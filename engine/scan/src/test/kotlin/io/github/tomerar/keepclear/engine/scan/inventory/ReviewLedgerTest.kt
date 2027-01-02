// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.engine.scan.inventory

import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.engine.scan.ScanItem
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** The review clock (ADR 0016, T13): only a decision resolves a version, and only the version it was made for. */
class ReviewLedgerTest {
    private val path = "/storage/emulated/0/Download/a.pdf"

    private fun item(path: String, size: Long = 1, mtime: Long = 5_250, identity: String? = null) =
        ScanItem(KPath.Local(path), path, size, mtime, identity)

    private fun entry(version: ContentVersion, arrival: Arrival = Arrival.NEW) =
        ReviewEntry(path, "walk:/storage/emulated/0", version, arrival, 1, 1)

    @Test
    fun `a version is the same after a restart, from MediaStore and from the walk`() {
        val walked = ContentVersion.of(item(path, identity = "(dev=fe2c,ino=42)"))
        walked shouldBe ContentVersion(1, 5, 42)
        walked.sameAs(ContentVersion.of(item(path, identity = "(dev=fe31,ino=42)"))) shouldBe true
        walked.sameAs(ContentVersion.of(item(path, mtime = 5_000))) shouldBe true // MediaStore: seconds, no inode
        walked.sameAs(ContentVersion.of(item(path, identity = "(dev=fe2c,ino=43)"))) shouldBe false
        walked.sameAs(ContentVersion.of(item(path, size = 2, identity = "(dev=fe2c,ino=42)"))) shouldBe false
        walked.sameAs(ContentVersion.of(item(path, mtime = 6_000, identity = "(dev=fe2c,ino=42)"))) shouldBe false
    }

    @Test
    fun `cards make inodes up at every mount, so there they don't count`() {
        val card = "/storage/1234-ABCD/Download/a.pdf"
        ContentVersion.of(item(card, identity = "(dev=b3,ino=7)")) shouldBe ContentVersion(1, 5, null)
    }

    @Test
    fun `T13 dismissing and refreshing resolve nothing, a decision does, a replacement asks again`() {
        val v1 = ContentVersion(10, 5, 1)
        val v2 = ContentVersion(10, 5, 2)
        ReviewLedger.isPending(entry(v1), null, now = 99) shouldBe true
        val keep = ReviewDecision(path, v1, ReviewDecision.Kind.KEEP, decidedAt = 50)
        ReviewLedger.isPending(entry(v1), keep, now = 1_000_000) shouldBe false
        ReviewLedger.isPending(entry(v2, Arrival.CHANGED), keep, now = 99) shouldBe true
        // Keeping an old file's version says nothing about what replaces it.
        ReviewLedger.isPending(entry(v1, Arrival.BASELINE), null, now = 99) shouldBe false
    }

    @Test
    fun `T13 a reminder comes back when it is due, and a clock set back never buries it`() {
        val v = ContentVersion(10, 5, 1)
        val later = ReviewDecision(path, v, ReviewDecision.Kind.LATER, decidedAt = 100, dueAt = 200)
        ReviewLedger.isPending(entry(v), later, now = 150) shouldBe false
        ReviewLedger.isPending(entry(v), later, now = 200) shouldBe true
        ReviewLedger.isPending(entry(v, Arrival.BASELINE), later, now = 200) shouldBe true
        ReviewLedger.isPending(entry(v), later, now = 40) shouldBe true
    }

    @Test
    fun `T06 a replacement of the same size is another version, by its time or by its inode`() {
        val known = mapOf(path to entry(ContentVersion(10, 5, 1), Arrival.BASELINE))
        for (version in listOf(ContentVersion(10, 6, 1), ContentVersion(10, 5, 2))) {
            val seen = listOf(ReviewSighting(path, "walk:/storage/emulated/0", version, false))
            val next = ReviewLedger.fold(known, seen, { _, _ -> true }, 9).upserts.single()
            next.arrival shouldBe Arrival.CHANGED
            next.version shouldBe version
            next.versionSeenAt shouldBe 9
        }
    }

    @Test
    fun `only a source that was read to the end says a file is gone`() {
        val v = ContentVersion(10, 5, 1)
        val known = mapOf(path to entry(v))
        ReviewLedger.fold(known, emptyList(), { _, _ -> false }, 9) shouldBe LedgerDelta()
        ReviewLedger.fold(known, emptyList(), { _, _ -> true }, 9) shouldBe LedgerDelta(removed = listOf(path))
    }

    @Test
    fun `a detail learned later completes the version without making it new`() {
        val known = mapOf(path to entry(ContentVersion(10, 5, null)))
        val seen = listOf(ReviewSighting(path, "walk:/storage/emulated/0", ContentVersion(10, 5, 8), false))
        ReviewLedger.fold(known, seen, { _, _ -> true }, 9) shouldBe
            LedgerDelta(listOf(entry(ContentVersion(10, 5, 8))))
    }

    @Test
    fun `the review covers downloads on the phone and on cards, and no unfinished file`() {
        listOf(
            "/storage/emulated/0/Download/a.apk",
            "/storage/emulated/0/Download/Telegram/חוזה.pdf",
            "/storage/emulated/999/download/a.zip",
            "/storage/1234-ABCD/Downloads/a.zip",
        ).forEach { ReviewArea.contains(it) shouldBe true }
        listOf(
            "/storage/emulated/0/DCIM/Download/a.jpg",
            "/storage/emulated/0/Download",
            "/storage/emulated/0/Downloaded/a.zip",
            "/storage/emulated/0/Download/a.zip.crdownload",
            "/storage/emulated/0/Download/.pending-17-a.zip",
            "/storage/emulated/0/Download/.trashed-17-a.zip",
            "/data/user/0/Download/a.zip",
        ).forEach { ReviewArea.contains(it) shouldBe false }
    }

    @Test
    fun `S9 the quick look at a path never changes the answer`() {
        // The rule as it was written first.
        val folder = Regex("""^/storage/(emulated/\d+|[^/]+)/downloads?/.+""")
        val unfinished = listOf(".crdownload", ".part", ".partial", ".download", ".opdownload", ".tmp")

        fun rule(path: String): Boolean {
            val lower = path.lowercase(java.util.Locale.ROOT)
            val name = lower.substringAfterLast('/')
            return folder.matches(lower) && !name.startsWith(".pending-") && !name.startsWith(".trashed-") &&
                unfinished.none { name.endsWith(it) }
        }
        val parts = listOf(
            "storage",
            "Storage",
            "emulated",
            "EMULATED",
            "0",
            "10",
            "1234-ABCD",
            "Download",
            "downloads",
            "DOWNLOAD",
            "Downloaded",
            "down\u212Aload",
            "DCIM",
            "",
            "a.zip",
            "a.tmp",
            ".pending-1",
            "\u0130",
        )
        var yes = 0
        val random = kotlin.random.Random(9)
        repeat(300_000) {
            // Mostly paths that begin as real ones do.
            val path = listOf("/storage/emulated/0/", "/storage/emulated/", "/storage/", "/", "").random(random) +
                List(random.nextInt(1, 5)) { parts.random(random) }.joinToString("/")
            val expected = rule(path)
            if (expected) yes++
            if (ReviewArea.contains(path) != expected) throw AssertionError("$path should be $expected")
        }
        (yes > 1_000) shouldBe true
    }
}
