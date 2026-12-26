package com.homefolio.app.feature.summary

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.homefolio.app.ui.components.HfColors
import com.homefolio.ledger.SeriesPoint
import com.homefolio.ledger.ValuePoint
import java.time.LocalDate

/**
 * Portfolio value chart with honest gaps: the champagne line breaks where
 * no stored price values the portfolio, instead of interpolating through
 * invented history. The benchmark proxy (pre-scaled to the portfolio's
 * starting value) is a quiet slate dashed line. X is real date spacing,
 * not point index, so a long gap looks long. Ledger grid, flat colour,
 * no gradient or glow — same language as the shared LineChart.
 */
@Composable
fun ValueChart(
    points: List<ValuePoint>,
    benchmark: List<SeriesPoint>,
    contentDescription: String,
    modifier: Modifier = Modifier,
) {
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(120.dp)
            .semantics { this.contentDescription = contentDescription },
    ) {
        val known = points.filter { it.knownValue != null }
        if (known.size < 2) return@Canvas
        val dates = (points.map { it.date } + benchmark.map { it.date })
        val minDay = dates.minOrNull()?.toEpochDay() ?: return@Canvas
        val maxDay = dates.maxOrNull()?.toEpochDay() ?: return@Canvas
        val daySpan = (maxDay - minDay).coerceAtLeast(1).toDouble()
        val values = known.map { it.knownValue!!.toDouble() } +
            benchmark.map { it.value.toDouble() }
        var minValue = values.minOrNull() ?: return@Canvas
        var maxValue = values.maxOrNull() ?: return@Canvas
        if (maxValue == minValue) {
            maxValue += 1.0
            minValue -= 1.0
        }
        val pad = (maxValue - minValue) * 0.08
        minValue -= pad
        maxValue += pad

        val topPad = 12.dp.toPx()
        val bottomPad = 12.dp.toPx()
        val sidePad = 4.dp.toPx()
        val usableHeight = size.height - topPad - bottomPad
        val usableWidth = size.width - sidePad * 2

        fun offset(date: LocalDate, value: Double): Offset {
            val x = sidePad + ((date.toEpochDay() - minDay) / daySpan).toFloat() * usableWidth
            val fraction = ((value - minValue) / (maxValue - minValue)).toFloat()
                .coerceIn(0f, 1f)
            return Offset(x, topPad + (1f - fraction) * usableHeight)
        }

        // Muted ledger grid: three rules and the baseline.
        listOf(0.25f, 0.5f, 0.75f).forEach { fraction ->
            val y = topPad + fraction * usableHeight
            drawLine(
                color = HfColors.Hairline.copy(alpha = 0.55f),
                start = Offset(0f, y),
                end = Offset(size.width, y),
                strokeWidth = 1.dp.toPx(),
            )
        }
        drawLine(
            color = HfColors.Hairline,
            start = Offset(0f, size.height - bottomPad / 2f),
            end = Offset(size.width, size.height - bottomPad / 2f),
            strokeWidth = 1.dp.toPx(),
        )

        // Benchmark first, underneath: slate dashed, no dots.
        if (benchmark.size >= 2) {
            val path = Path()
            benchmark.forEachIndexed { index, point ->
                val at = offset(point.date, point.value.toDouble())
                if (index == 0) path.moveTo(at.x, at.y) else path.lineTo(at.x, at.y)
            }
            drawPath(
                path,
                color = HfColors.SegmentSlate,
                style = Stroke(
                    width = 1.5.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                    pathEffect = PathEffect.dashPathEffect(
                        floatArrayOf(6.dp.toPx(), 4.dp.toPx()),
                    ),
                ),
            )
        }

        // Portfolio segments, broken at gaps. A lone known point between
        // gaps is drawn as a quiet dot, never connected across the gap.
        var segment = mutableListOf<Offset>()
        fun flushSegment() {
            when {
                segment.size >= 2 -> {
                    val path = Path()
                    segment.forEachIndexed { index, at ->
                        if (index == 0) {
                            path.moveTo(at.x, at.y)
                        } else {
                            val previous = segment[index - 1]
                            val midX = (previous.x + at.x) / 2f
                            path.cubicTo(midX, previous.y, midX, at.y, at.x, at.y)
                        }
                    }
                    drawPath(
                        path,
                        color = HfColors.Champagne,
                        style = Stroke(
                            width = 2.dp.toPx(),
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round,
                        ),
                    )
                }
                segment.size == 1 -> drawCircle(
                    color = HfColors.Champagne,
                    radius = 2.dp.toPx(),
                    center = segment.single(),
                )
            }
            segment = mutableListOf()
        }
        for (point in points) {
            val value = point.knownValue
            if (value == null) {
                flushSegment()
            } else {
                segment += offset(point.date, value.toDouble())
            }
        }
        flushSegment()

        // End point: the one bright detail, ivory-ringed.
        val last = known.last()
        val end = offset(last.date, last.knownValue!!.toDouble())
        drawCircle(color = HfColors.Raised, radius = 6.dp.toPx(), center = end)
        drawCircle(color = HfColors.Champagne, radius = 4.dp.toPx(), center = end)
        drawCircle(
            color = HfColors.Ivory,
            radius = 6.dp.toPx(),
            center = end,
            style = Stroke(width = 1.dp.toPx()),
        )
    }
}
