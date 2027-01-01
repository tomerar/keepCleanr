// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.engine.classify

import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.engine.scan.ScanItem
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** Maintenance S6: the goal is arithmetic on measured bytes; every file counts once and copies never count. */
class SpaceGoalTest {
    private val gb = SpaceGoal.GB
    private val phone = 128 * gb
    private val root = "/storage/emulated/0"
    private val now = 1_800_000_000_000L

    private fun file(rel: String, size: Long, identity: String? = null, root: String = this.root) =
        "$root/$rel".let { ScanItem(KPath.Local(it), it, size, now - 400L * 86_400_000, identity = identity) }

    private fun summary(vararg items: ScanItem) =
        ClassificationSummary.of(items.map { Classifier().classify(it, now = now) })

    @Test
    fun `T14 only a goal this phone can have is accepted`() {
        mapOf(
            "30" to 30 * gb,
            " 30 " to 30 * gb,
            "٣٠" to 30 * gb,
            "128" to 128 * gb,
            "1" to gb,
            "0" to null,
            "-5" to null,
            "129" to null,
            "999999" to null,
            "9999999999999999999" to null,
            "" to null,
            "3.5" to null,
            "NaN" to null,
            "30GB" to null,
        ).forEach { (text, goal) -> "$text=${SpaceGoal.parse(text, phone)}" shouldBe "$text=$goal" }
        SpaceGoal.parse("30", 0) shouldBe null
    }

    @Test
    fun `the gap is the goal less the free space, never negative and never a guess`() {
        SpaceGoal.gap(30 * gb, 10 * gb, phone) shouldBe 20 * gb
        SpaceGoal.gap(30 * gb, 30 * gb, phone) shouldBe 0
        SpaceGoal.gap(30 * gb, 40 * gb, phone) shouldBe 0
        SpaceGoal.gap(30 * gb, 0, 0) shouldBe null
        SpaceGoal.gap(30 * gb, -1, phone) shouldBe null
        SpaceGoal.gap(30 * gb, phone + 1, phone) shouldBe null
    }

    @Test
    fun `the largest review groups are named only until the gap is covered`() {
        val s = summary(
            file("DCIM/.thumbnails/1.jpg", 2 * gb),
            file("Download/app.apk", 3 * gb),
            file("Download/old.zip", 6 * gb),
            file("Pictures/Screenshots/1.png", 1 * gb),
            file("DCIM/Camera/film.jpg", 50 * gb),
        )
        val o = SpaceGoal.options(s, trashBytes = 1 * gb, gap = 8 * gb)
        o.trash shouldBe gb
        o.safe shouldBe Total(1, 2 * gb)
        o.groups.map { it.second.bytes / gb } shouldBe listOf(6L)
        o.uncovered shouldBe 0
        // Everything there is, against 20 GB: 1 + 2 + 6 + 3 + 1. The 50 GB of photos are for backup and never count.
        val all = SpaceGoal.options(s, trashBytes = 1 * gb, gap = 20 * gb)
        all.groups.map { it.second.bytes / gb } shouldBe listOf(6L, 3L, 1L)
        all.uncovered shouldBe 7 * gb
        SpaceGoal.options(s, 0, 0).groups shouldBe emptyList()
    }

    @Test
    fun `of copies with the same content one always stays, so it isn't counted`() {
        val paths = listOf("a.zip", "b.zip", "c.zip").map { "$root/Download/$it" }
        val s = summary(*paths.map { file(it.removePrefix("$root/"), 2 * gb) }.toTypedArray(), file("x.apk", gb))
        SpaceGoal.options(s, 0, 20 * gb).uncovered shouldBe 13 * gb
        SpaceGoal.options(s, 0, 20 * gb, listOf(paths.toSet())).uncovered shouldBe 15 * gb
        // One copy is somewhere else (backed up, or on a card): all of these could go.
        SpaceGoal.options(s, 0, 20 * gb, listOf(paths.toSet() + "/storage/x/d.zip")).uncovered shouldBe 13 * gb
    }

    @Test
    fun `one file under two names counts once, and a memory card doesn't count for the phone`() {
        val s = summary(
            file("Download/a.zip", 6 * gb, identity = "7"),
            file("Download/b.zip", 6 * gb, identity = "7"),
            file("Download/card.zip", 9 * gb, root = "/storage/1234-5678"),
        )
        val o = SpaceGoal.options(s, 0, 20 * gb)
        o.groups.sumOf { it.second.bytes } shouldBe 6 * gb
        o.uncovered shouldBe 14 * gb
    }
}
