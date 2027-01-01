// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.core.designsystem

import io.github.tomerar.keepclear.core.designsystem.component.DayLineGeometry
import io.github.tomerar.keepclear.core.designsystem.component.DayPoint
import org.junit.Assert.assertEquals
import org.junit.Test

class DayLineGeometryTest {
    private fun p(day: Int, value: Long = 1, series: Int = 0) = DayPoint(day, value, series)

    @Test
    fun `a missing day and another series are gaps`() {
        val runs = DayLineGeometry.runs(listOf(p(5), p(0), p(1), p(3), p(4), p(6, series = 1)))
        assertEquals(listOf(listOf(0, 1), listOf(3, 4, 5), listOf(6)), runs.map { r -> r.map { it.day } })
        assertEquals(emptyList<Any>(), DayLineGeometry.runs(emptyList()))
    }

    @Test
    fun `time starts at the start side, in Hebrew at the right`() {
        assertEquals(0f, DayLineGeometry.x(0, 30, 290f, rtl = false))
        assertEquals(290f, DayLineGeometry.x(29, 30, 290f, rtl = false))
        assertEquals(290f, DayLineGeometry.x(0, 30, 290f, rtl = true))
        assertEquals(0f, DayLineGeometry.x(29, 30, 290f, rtl = true))
    }

    @Test
    fun `the height starts at zero and the goal always fits`() {
        assertEquals(40L, DayLineGeometry.top(listOf(p(0, 10), p(1, 40)), goal = 30))
        assertEquals(60L, DayLineGeometry.top(listOf(p(0, 10)), goal = 60))
        assertEquals(100f, DayLineGeometry.y(0, 40, 100f))
        assertEquals(50f, DayLineGeometry.y(20, 40, 100f))
        assertEquals(0f, DayLineGeometry.y(99, 40, 100f))
    }
}
