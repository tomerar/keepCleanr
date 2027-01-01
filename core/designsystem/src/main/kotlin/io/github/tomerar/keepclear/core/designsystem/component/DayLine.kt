// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.core.designsystem.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/** One day's value; [day] counts from the chart's first day (0). Points of another [series] are never joined. */
data class DayPoint(val day: Int, val value: Long, val series: Int = 0)

/** Pure geometry of [DayLine], tested on the JVM. */
internal object DayLineGeometry {
    /** The days that are joined: next to each other and of one series. A missing day stays a gap. */
    fun runs(points: List<DayPoint>): List<List<DayPoint>> = points.sortedBy { it.day }
        .fold(mutableListOf<MutableList<DayPoint>>()) { runs, p ->
            val last = runs.lastOrNull()?.last()
            if (last != null && p.day == last.day + 1 && p.series == last.series) {
                runs.last() += p
            } else {
                runs += mutableListOf(p)
            }
            runs
        }

    /** The value at the top: everything fits, the goal too; the bottom is always zero. */
    fun top(points: List<DayPoint>, goal: Long?): Long = maxOf(points.maxOfOrNull { it.value } ?: 0, goal ?: 0, 1)

    /** Time runs from the start side: from the right in Hebrew. */
    fun x(day: Int, days: Int, width: Float, rtl: Boolean): Float {
        val x = if (days <= 1) width else width * day.coerceIn(0, days - 1) / (days - 1)
        return if (rtl) width - x else x
    }

    fun y(value: Long, top: Long, height: Float): Float =
        height * (1 - (value.toDouble() / top).coerceIn(0.0, 1.0)).toFloat()
}

/**
 * One measure over [days] days (maintenance S6): a thin ink line from zero up, gaps where nothing was measured, a dot
 * on the last day, and the [goal] as a dashed line. No colour carries a meaning of its own; the numbers stand next to
 * it in text, and [description] says all of it to TalkBack.
 */
@Composable
fun DayLine(
    points: List<DayPoint>,
    days: Int,
    description: String,
    modifier: Modifier = Modifier,
    goal: Long? = null,
    height: Dp = 120.dp,
) {
    val ink = MaterialTheme.colorScheme.primary
    val paper = MaterialTheme.colorScheme.surfaceContainer
    val line = MaterialTheme.colorScheme.outline
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Canvas(modifier.fillMaxWidth().height(height).clearAndSetSemantics { contentDescription = description }) {
        val inset = DOT.toPx() + RING.toPx()
        val width = size.width - 2 * inset
        val plot = size.height - 2 * inset
        val top = DayLineGeometry.top(points, goal)

        fun at(p: DayPoint) = Offset(
            inset + DayLineGeometry.x(p.day, days, width, rtl),
            inset + DayLineGeometry.y(p.value, top, plot),
        )
        val zero = inset + plot
        drawLine(line, Offset(0f, zero), Offset(size.width, zero), strokeWidth = 1.dp.toPx())
        if (goal != null) {
            val y = inset + DayLineGeometry.y(goal, top, plot)
            val dashes = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))
            drawLine(line, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.5.dp.toPx(), pathEffect = dashes)
        }
        for (run in DayLineGeometry.runs(points)) {
            run.zipWithNext { a, b -> drawLine(ink, at(a), at(b), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round) }
            if (run.size == 1) drawCircle(ink, 2.dp.toPx(), at(run.single()))
        }
        points.maxByOrNull { it.day }?.let { last ->
            drawCircle(paper, inset, at(last))
            drawCircle(ink, DOT.toPx(), at(last))
        }
    }
}

private val DOT = 4.dp
private val RING = 2.dp
