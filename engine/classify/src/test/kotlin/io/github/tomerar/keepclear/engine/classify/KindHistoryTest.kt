// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.engine.classify

import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.engine.scan.ScanItem
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test

/** Maintenance S12b: growth is told apart from what KeepClear just couldn't see, and a missing day is no answer. */
class KindHistoryTest {
    private val gb = 1_000_000_000L
    private val mb = 1_000_000L
    private val day = 86_400_000L
    private val full = KindHistory.sign("all files")
    private val media = KindHistory.sign("photos")

    private fun bytes(photos: Long = 0, videos: Long = 0, documents: Long = 0) =
        mapOf(FileType.PHOTOS to photos, FileType.VIDEOS to videos, FileType.DOCUMENTS to documents)

    private fun history(vararg days: Triple<Long, String, Map<FileType, Long>>) =
        days.fold(emptyList<KindSample>()) { all, (d, access, b) -> KindHistory.add(all, d, d * day, access, b) }

    private fun scanned(
        rel: String,
        size: Long,
        root: String = "/storage/emulated/0",
        identity: String? = null,
        trashed: Boolean = false,
    ): ScanItem {
        val path = "$root/$rel"
        return ScanItem(KPath.Local(path), path, size, 1_700_000_000_000, identity = identity, isTrashed = trashed)
    }

    @Test
    fun `totals count the phone's own files once, by kind`() {
        val items = listOf(
            scanned("DCIM/Camera/a.jpg", 3 * mb),
            scanned("DCIM/Camera/b.mp4", 5 * mb),
            scanned("Movies/b.mp4", 5 * mb, identity = "9"),
            scanned("Movies/the same file.mp4", 5 * mb, identity = "9"),
            scanned("Download/c.pdf", 7 * mb),
            scanned("DCIM/Camera/gone.jpg", 11 * mb, trashed = true),
            scanned("Movies/card.mp4", 13 * mb, root = "/storage/1234-5678"),
        )
        val t = KindHistory.totals(
            ClassificationSummary.of(
                items.map {
                    Classifier().classify(it, now = 1_800_000_000_000)
                },
            ),
        )
        t[FileType.PHOTOS] shouldBe 3 * mb
        t[FileType.VIDEOS] shouldBe 10 * mb
        t[FileType.DOCUMENTS] shouldBe 7 * mb
        t[FileType.OTHER] shouldBe 0
    }

    @Test
    fun `the newest day is compared with the closest one a week before, and the days are named`() {
        val h = history(
            Triple(100, full, bytes(photos = 1 * gb)),
            Triple(108, full, bytes(photos = 2 * gb, videos = 9 * gb, documents = gb)),
            Triple(112, full, bytes(photos = 50 * gb)), // too close to compare with
            Triple(116, full, bytes(photos = 5 * gb, videos = 8 * gb, documents = gb + 20 * mb)),
        )
        KindHistory.change(h, full) shouldBe
            KindChange.Between(108, 116, listOf(FileType.PHOTOS to 3 * gb, FileType.VIDEOS to -1 * gb))
    }

    @Test
    fun `nothing is said without a day to compare with, or with another access`() {
        KindHistory.change(emptyList(), full) shouldBe KindChange.TooEarly
        KindHistory.change(history(Triple(100, full, bytes(gb))), full) shouldBe KindChange.TooEarly
        KindHistory.change(history(Triple(100, full, bytes(gb)), Triple(106, full, bytes(gb))), full) shouldBe
            KindChange.TooEarly
        // Access went from everything to photos: the documents aren't gone, they just can't be seen.
        KindHistory.change(
            history(Triple(100, full, bytes(gb, documents = 9 * gb)), Triple(110, media, bytes(gb))),
            media,
        ) shouldBe KindChange.OtherAccess
        // What was seen with more access isn't shown either, once it was taken back.
        KindHistory.change(history(Triple(100, full, bytes(gb)), Triple(110, full, bytes(9 * gb))), media) shouldBe
            KindChange.OtherAccess
        // And back: the days with the same access are compared, over the gap between them.
        val back = history(
            Triple(100, full, bytes(gb, documents = 9 * gb)),
            Triple(105, media, bytes(gb)),
            Triple(110, full, bytes(2 * gb, documents = 9 * gb)),
        )
        KindHistory.change(back, full) shouldBe KindChange.Between(100, 110, listOf(FileType.PHOTOS to gb))
        KindChange.Between(1, 9, listOf(FileType.PHOTOS to gb, FileType.VIDEOS to -gb)).grewBy(FileType.PHOTOS) shouldBe
            gb
    }

    @Test
    fun `hardly any change is an answer too`() {
        KindHistory.change(history(Triple(100, full, bytes(gb)), Triple(107, full, bytes(gb + 49 * mb))), full) shouldBe
            KindChange.Between(100, 107, emptyList())
    }

    @Test
    fun `after the clock went back the days before it don't count`() {
        val before = history(Triple(100, full, bytes(gb)), Triple(120, full, bytes(gb)))
        val after = KindHistory.add(before, 90, 90 * day, full, bytes(2 * gb))
        after.map { it.day to it.series } shouldBe listOf(90L to 1)
        KindHistory.change(after, full) shouldBe KindChange.TooEarly
        // A day that starts again while time goes on (a flight west) is the same day.
        KindHistory.add(before, 119, 121 * day, full, bytes(3 * gb)).map { it.day to it.series } shouldBe
            listOf(100L to 0, 120L to 0)
    }

    @Test
    fun `one sample a day for thirty days`() {
        val h = (1L..60L).fold(emptyList<KindSample>()) { all, d ->
            KindHistory.add(all, d, d * day, full, bytes(d * mb))
        }
        h.size shouldBe 30
        h.first().day shouldBe 31
        KindHistory.add(h, 60, 60 * day + 5, full, bytes(7 * mb)).last().bytes[FileType.PHOTOS] shouldBe 7 * mb
        KindHistory.add(h, 61, 61 * day, full, bytes(-1)) shouldBe h
    }

    @Test
    fun `the file holds numbers only, and what can't be read is left out`() {
        val h = history(Triple(100, full, bytes(gb, 2 * gb)), Triple(109, media, bytes(3 * gb)))
        val text = KindHistoryFormat.write(h)
        KindHistoryFormat.read(text) shouldBe h
        text shouldNotContain "/"
        KindHistory.sign("content://tree/Family") shouldNotContain "Family"
        KindHistory.sign("a") shouldNotBe KindHistory.sign("b")
        KindHistoryFormat.read(null) shouldBe emptyList()
        KindHistoryFormat.read(text.replace("v=1", "v=2")) shouldBe emptyList()
        val damaged =
            text +
                "110|1|0|$full|PHOTOS=-4\n111|1|0|/storage/x|PHOTOS=4\n112|1|0|$full|CATS=4\n113|1|-2|$full|PHOTOS=4\nx\n"
        KindHistoryFormat.read(damaged) shouldBe h
    }
}
