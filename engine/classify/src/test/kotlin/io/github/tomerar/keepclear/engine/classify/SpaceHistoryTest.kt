// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.engine.classify

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Test

/** Maintenance S6 (T14): one sample a day, and an estimate only when the days really carry one. */
class SpaceHistoryTest {
    private val gb = 1_000_000_000L
    private val total = 128 * gb
    private val day = 86_400_000L
    private val first = 20_000L

    /** [free] GB on the days from [first] on; null is a day without a sample. */
    private fun days(vararg free: Number?, from: Long = first): List<SpaceSample> =
        free.foldIndexed(emptyList()) { i, all, gbs ->
            val d = from + i
            if (gbs == null) all else SpaceHistory.add(all, d, d * day, (gbs.toDouble() * gb).toLong(), total)
        }

    private fun List<SpaceSample>.trend(goal: Long? = null) = SpaceTrend.of(this, last().day, goal)

    private fun falling(days: Int, from: Int = 60, perDay: Int = 2) = days(*Array(days) { from - it * perDay })

    @Test
    fun `a day has one sample, the last one, for 30 days`() {
        var s = SpaceHistory.add(emptyList(), first, 1_000, 5 * gb, total)
        s = SpaceHistory.add(s, first, 2_000, 9 * gb, total)
        s.map { it.free } shouldBe listOf(9 * gb)
        val many = days(*Array(45) { 50 })
        many.size shouldBe 30
        many.first().day shouldBe first + 15
    }

    @Test
    fun `a measurement that can't be true is ignored`() {
        val s = days(10)
        SpaceHistory.add(s, first + 1, 1, -1, total) shouldBe s
        SpaceHistory.add(s, first + 1, 1, total + 1, total) shouldBe s
        SpaceHistory.add(s, first + 1, 1, 0, 0) shouldBe s
    }

    @Test
    fun `T14 a clock that went back starts over, and days that never were are dropped`() {
        val s = days(50, 48, 46)
        val back = SpaceHistory.add(s, first + 1, (first + 1) * day, 46 * gb, total)
        back.map { it.day } shouldBe listOf(first, first + 1)
        back.map { it.series } shouldBe listOf(0, 1)
        // A flight west: the local day before, but time went on.
        val west = SpaceHistory.add(s, first + 1, s.last().at + 3_600_000, 45 * gb, total)
        west.map { it.day to it.series } shouldBe listOf(first to 0, first + 1 to 0, first + 2 to 0)
        west.last().free shouldBe 45 * gb
    }

    @Test
    fun `T14 another storage size starts over`() {
        val s = falling(8)
        val reset = SpaceHistory.add(s, first + 8, (first + 8) * day, 100 * gb, 2 * total)
        reset.last().series shouldBe 1
        reset.trend() shouldBe SpaceTrend.TooFewDays(1, 7)
    }

    @Test
    fun `the file is read back as it was, and damage costs only the damaged line`() {
        val s = days(50, null, 46, 44)
        SpaceHistoryFormat.read(SpaceHistoryFormat.write(s)) shouldBe s
        val lines = SpaceHistoryFormat.write(s).lines().toMutableList()
        lines[2] = "oops|1|2|3|4"
        lines += listOf("1|2|3", "30000|1|-5|10|0", "30000|1|11|10|0", "")
        SpaceHistoryFormat.read(lines.joinToString("\n")) shouldBe listOf(s[0], s[2])
        SpaceHistoryFormat.read(null).shouldBeEmpty()
        SpaceHistoryFormat.read("keepclear-space v=2\n1|1|1|1|0").shouldBeEmpty()
    }

    @Test
    fun `T14 fewer than seven days in two weeks say nothing`() {
        SpaceTrend.of(emptyList(), first, null) shouldBe SpaceTrend.TooFewDays(0, 7)
        falling(6).trend() shouldBe SpaceTrend.TooFewDays(6, 7)
        // Seven days, but only five of them in the last two weeks.
        days(50, 49, *arrayOfNulls<Int>(9), 40, 39, 38, 37, 36).trend() shouldBe SpaceTrend.TooFewDays(5, 7)
        falling(7).trend().shouldBeInstanceOf<SpaceTrend.GoingDown>()
    }

    @Test
    fun `T14 rising, flat and mixed space gives no estimate`() {
        days(*Array(10) { 40 + it }).trend(30 * gb) shouldBe SpaceTrend.Steady
        days(*Array(10) { 40 }).trend(30 * gb) shouldBe SpaceTrend.Steady
        // 50 MB a day on a 128 GB phone.
        days(*Array(10) { 40 - it * 0.05 }).trend(30 * gb) shouldBe SpaceTrend.Steady
        // Down for a week, and up again for four days.
        days(60, 57, 54, 51, 48, 45, 42, 43, 44, 45).trend(30 * gb) shouldBe SpaceTrend.Mixed
        days(60, 40, 60, 38, 59, 37, 58, 30, 57, 28).trend(20 * gb) shouldBe SpaceTrend.Mixed
    }

    @Test
    fun `the example of the plan, 40 GB and 2 GB a day to a goal of 30 GB, is five days`() {
        val s = falling(11)
        s.last().free shouldBe 40 * gb
        s.trend(30 * gb) shouldBe SpaceTrend.GoingDown(2 * gb, 11, 5..5)
        s.trend(null) shouldBe SpaceTrend.GoingDown(2 * gb, 11, null)
        // Reached already, or too far away to say.
        s.trend(45 * gb) shouldBe SpaceTrend.GoingDown(2 * gb, 11, null)
        falling(11, from = 120, perDay = 1).trend(30 * gb) shouldBe SpaceTrend.GoingDown(gb, 11, null)
    }

    @Test
    fun `one day of cleaning up in between doesn't turn the direction`() {
        val s = days(60, 58, 56, 54, 52, 50, 55, 53, 51, 49, 47, 45)
        val t = s.trend() as SpaceTrend.GoingDown
        (t.perDay in gb..2 * gb) shouldBe true
    }

    @Test
    fun `no number of days until the last days would have confirmed it`() {
        // Seven to nine days: a direction, but nothing held back to check it with.
        (falling(8).trend(30 * gb) as SpaceTrend.GoingDown).daysToGoal shouldBe null
        SpaceTrend.checkError(falling(8), first + 7) shouldBe null
        // It was slow, then 15 GB went in the last three days: the earlier days foretold something else.
        val jump = days(60, 59, 58, 57, 56, 55, 54, 53, 48, 43, 38)
        (jump.trend(30 * gb) as SpaceTrend.GoingDown).daysToGoal shouldBe null
        SpaceTrend.confirmed(falling(11), first + 10) shouldBe true
    }

    @Test
    fun `an uneven fall gives a range, not one number`() {
        val s = days(70, 69, 66, 65, 62, 61, 58, 57, 54, 53, 50)
        val days = (s.trend(30 * gb) as SpaceTrend.GoingDown).daysToGoal!!
        (days.first <= 10 && days.last >= 10) shouldBe true
    }
}
