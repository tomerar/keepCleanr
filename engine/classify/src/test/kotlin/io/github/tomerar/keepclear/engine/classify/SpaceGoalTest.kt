// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.engine.classify

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** Maintenance S6: the goal is arithmetic on measured bytes. What could help is in [SuggestionsTest] (S12a). */
class SpaceGoalTest {
    private val gb = SpaceGoal.GB
    private val phone = 128 * gb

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
}
