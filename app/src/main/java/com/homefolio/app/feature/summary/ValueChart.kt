package com.homefolio.app.feature.summary

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfSpace
import com.homefolio.app.ui.components.HfTextStyles
import com.homefolio.app.ui.components.MASKED_AMOUNT
import com.homefolio.app.ui.state.dateShortText
import com.homefolio.app.ui.state.dateText
import com.homefolio.app.ui.state.moneyText
import com.homefolio.ledger.SeriesPoint
import com.homefolio.ledger.ValuePoint
import com.homefolio.model.formatIndianCompact
import java.time.LocalDate

/**
 * Portfolio value chart with honest gaps: the champagne line breaks where
 * no stored price values the portfolio, instead of interpolating through
 * invented history. The benchmark proxy (pre-scaled to the portfolio's
 * starting value) is a quiet slate dashed line. X is real date spacing,
 * not point index, so a long gap looks long. Ledger grid, flat colour,
 * no gradient or glow — same language as the shared LineChart.
 *
 * Press and drag horizontally to scrub: a champagne crosshair follows the
 * nearest point (gap points included — they read "no price stored"), the
 * mono readout above the plot shows date, value and the nearest stored
 * benchmark observation, and a haptic tick marks each point change.
 * Vertical scrolling still wins over the scrub. When not scrubbing the
 * readout is the end-value callout: the latest known point. Min/max
 * labels sit inside the plot corners, first/last dates below it, all in
 * mono caption. [amountsHidden] masks every amount in the readout,
 * labels and accessibility description; dates stay visible.
 */
@Composable
fun ValueChart(
    points: List<ValuePoint>,
    benchmark: List<SeriesPoint>,
    contentDescription: String,
    modifier: Modifier = Modifier,
    amountsHidden: Boolean = false,
) {
    val haptics = LocalHapticFeedback.current
    var scrubIndex by remember(points) { mutableStateOf<Int?>(null) }
    var dragging by remember { mutableStateOf(false) }

    if (points.isEmpty()) {
        Canvas(
            modifier = modifier
                .fillMaxWidth()
                .height(120.dp)
                .semantics { this.contentDescription = contentDescription },
        ) {}
        return
    }

    fun setScrub(index: Int?) {
        if (index != scrubIndex) {
            scrubIndex = index
            if (index != null) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
        }
    }

    val known = points.filter { it.knownValue != null }
    val extremes = knownExtremes(points)
    val latest = known.lastOrNull()
    val scrubbed = scrubIndex?.let { points.getOrNull(it) }
    val displayPoint = scrubbed ?: latest
    val displayBenchmark = displayPoint?.let { nearestBenchmarkPoint(benchmark, it.date) }

    // Readout parts, shared by the visible mono line and TalkBack state.
    val readoutDate = displayPoint?.date?.dateText()
    val readoutValue = when {
        displayPoint == null -> "No price stored yet"
        displayPoint.knownValue == null -> "no price stored"
        else -> displayPoint.knownValue.moneyText(hidden = amountsHidden)
    }
    val readoutBenchmark = displayBenchmark?.let {
        if (amountsHidden) MASKED_AMOUNT else formatIndianCompact(it.value)
    }
    val readoutPlain = buildString {
        if (scrubbed == null && displayPoint != null) append("Latest · ")
        if (readoutDate != null) append("$readoutDate · ")
        append(readoutValue)
        if (readoutBenchmark != null) append(" · vs $readoutBenchmark")
    }

    val enrichedDescription = buildString {
        append(contentDescription)
        if (latest != null) {
            append(". Latest ${latest.date.dateText()}")
            append(
                if (amountsHidden) {
                    ", amounts hidden"
                } else {
                    " ${latest.knownValue.moneyText()}"
                },
            )
        }
        if (extremes != null && !amountsHidden) {
            append(
                ". Low ${formatIndianCompact(extremes.first.knownValue!!)}" +
                    ", high ${formatIndianCompact(extremes.second.knownValue!!)}",
            )
        }
        append(". Press and drag to scrub, or use the previous and next point actions.")
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = buildAnnotatedString {
                if (scrubbed == null && displayPoint != null) {
                    withStyle(SpanStyle(color = HfColors.MutedSlate)) { append("Latest · ") }
                }
                if (readoutDate != null) {
                    withStyle(SpanStyle(color = HfColors.MutedSlate)) {
                        append("$readoutDate · ")
                    }
                }
                withStyle(
                    SpanStyle(
                        color = if (displayPoint?.knownValue != null) {
                            HfColors.Ivory
                        } else {
                            HfColors.Secondary
                        },
                        fontWeight = FontWeight.Medium,
                    ),
                ) { append(readoutValue) }
                if (readoutBenchmark != null) {
                    withStyle(SpanStyle(color = HfColors.Secondary)) {
                        append(" · vs $readoutBenchmark")
                    }
                }
            },
            style = HfTextStyles.MonoCaption,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(HfSpace.Xs))
        Box(modifier = Modifier.fillMaxWidth()) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(120.dp)
                    .semantics {
                        this.contentDescription = enrichedDescription
                        stateDescription = readoutPlain
                        customActions = listOf(
                            CustomAccessibilityAction("Previous chart point") {
                                setScrub(steppedScrubIndex(points, scrubIndex, forward = false))
                                true
                            },
                            CustomAccessibilityAction("Next chart point") {
                                setScrub(steppedScrubIndex(points, scrubIndex, forward = true))
                                true
                            },
                            CustomAccessibilityAction("Show latest value") {
                                setScrub(null)
                                true
                            },
                        )
                    }
                    .pointerInput(points) {
                        val sidePadPx = HfSpace.Xs.toPx()
                        fun indexAt(x: Float): Int? {
                            val usable = (size.width - sidePadPx * 2).coerceAtLeast(1f)
                            return nearestPointIndex(points, (x - sidePadPx) / usable)
                        }
                        detectTapGestures(
                            onPress = { offset ->
                                setScrub(indexAt(offset.x))
                                tryAwaitRelease()
                                // A drag taking over keeps the scrub alive;
                                // the drag detector clears it on release.
                                if (!dragging) setScrub(null)
                            },
                        )
                    }
                    .pointerInput(points) {
                        val sidePadPx = HfSpace.Xs.toPx()
                        fun indexAt(x: Float): Int? {
                            val usable = (size.width - sidePadPx * 2).coerceAtLeast(1f)
                            return nearestPointIndex(points, (x - sidePadPx) / usable)
                        }
                        detectHorizontalDragGestures(
                            onDragStart = { offset ->
                                dragging = true
                                setScrub(indexAt(offset.x))
                            },
                            onDragEnd = {
                                dragging = false
                                setScrub(null)
                            },
                            onDragCancel = {
                                dragging = false
                                setScrub(null)
                            },
                            onHorizontalDrag = { change, _ ->
                                change.consume()
                                setScrub(indexAt(change.position.x))
                            },
                        )
                    },
            ) {
                val dates = points.map { it.date } + benchmark.map { it.date }
                val minDay = dates.minOf { it.toEpochDay() }
                val maxDay = dates.maxOf { it.toEpochDay() }
                val daySpan = (maxDay - minDay).coerceAtLeast(1).toDouble()
                val values = known.map { it.knownValue!!.toDouble() } +
                    benchmark.map { it.value.toDouble() }
                if (values.isEmpty()) return@Canvas
                var minValue = values.min()
                var maxValue = values.max()
                if (maxValue == minValue) {
                    maxValue += 1.0
                    minValue -= 1.0
                }
                val pad = (maxValue - minValue) * 0.08
                minValue -= pad
                maxValue += pad

                // Room inside the plot for the max corner label.
                val topPad = HfSpace.Xl.toPx()
                val bottomPad = HfSpace.Md.toPx()
                val sidePad = HfSpace.Xs.toPx()
                val usableHeight = size.height - topPad - bottomPad
                val usableWidth = size.width - sidePad * 2
                val baselineY = size.height - bottomPad / 2f

                fun offset(date: LocalDate, value: Double): Offset {
                    val x = sidePad +
                        ((date.toEpochDay() - minDay) / daySpan).toFloat() * usableWidth
                    val fraction = ((value - minValue) / (maxValue - minValue)).toFloat()
                        .coerceIn(0f, 1f)
                    return Offset(x, topPad + (1f - fraction) * usableHeight)
                }

                // Muted ledger grid: three rules and the baseline.
                listOf(0.25f, 0.5f, 0.75f).forEach { fraction ->
                    val y = topPad + fraction * usableHeight
                    drawLine(
                        color = HfColors.GridLine,
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = 1.dp.toPx(),
                    )
                }
                drawLine(
                    color = HfColors.Hairline,
                    start = Offset(0f, baselineY),
                    end = Offset(size.width, baselineY),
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
                                floatArrayOf(HfSpace.Sm.toPx(), HfSpace.Xs.toPx()),
                            ),
                        ),
                    )
                }

                // Portfolio segments, broken at gaps. A lone known point
                // between gaps is a quiet dot, never connected across.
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
                if (latest != null) {
                    val end = offset(latest.date, latest.knownValue!!.toDouble())
                    drawCircle(
                        color = HfColors.Champagne,
                        radius = HfSpace.Xs.toPx(),
                        center = end,
                    )
                    drawCircle(
                        color = HfColors.Ivory,
                        radius = HfSpace.Xs.toPx(),
                        center = end,
                        style = Stroke(width = 1.dp.toPx()),
                    )
                }

                // Scrub crosshair and highlighted point. A gap point gets
                // a hollow ring on the baseline — no invented height.
                if (scrubbed != null) {
                    val scrubX = sidePad +
                        ((scrubbed.date.toEpochDay() - minDay) / daySpan).toFloat() *
                        usableWidth
                    drawLine(
                        color = HfColors.Champagne,
                        start = Offset(scrubX, topPad - HfSpace.Xs.toPx()),
                        end = Offset(scrubX, baselineY),
                        strokeWidth = 1.dp.toPx(),
                    )
                    if (displayBenchmark != null) {
                        drawCircle(
                            color = HfColors.SegmentSlate,
                            radius = 2.dp.toPx(),
                            center = offset(
                                displayBenchmark.date,
                                displayBenchmark.value.toDouble(),
                            ),
                        )
                    }
                    val scrubValue = scrubbed.knownValue
                    if (scrubValue != null) {
                        val at = offset(scrubbed.date, scrubValue.toDouble())
                        drawCircle(
                            color = HfColors.Champagne,
                            radius = HfSpace.Xs.toPx(),
                            center = at,
                        )
                        drawCircle(
                            color = HfColors.Ivory,
                            radius = HfSpace.Xs.toPx(),
                            center = at,
                            style = Stroke(width = 1.dp.toPx()),
                        )
                    } else {
                        drawCircle(
                            color = HfColors.MutedSlate,
                            radius = HfSpace.Xs.toPx(),
                            center = Offset(scrubX, baselineY),
                            style = Stroke(width = 1.dp.toPx()),
                        )
                    }
                }
            }
            // Max corner label: visual only, the chart description
            // already carries the range for TalkBack.
            if (extremes != null) {
                Text(
                    text = if (amountsHidden) {
                        MASKED_AMOUNT
                    } else {
                        formatIndianCompact(extremes.second.knownValue!!)
                    },
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .clearAndSetSemantics {},
                    style = HfTextStyles.MonoCaption.copy(color = HfColors.MutedSlate),
                )
            }
        }
        Spacer(Modifier.height(HfSpace.Xs))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clearAndSetSemantics {},
        ) {
            if (extremes != null &&
                extremes.first.knownValue != extremes.second.knownValue
            ) {
                Text(
                    text = if (amountsHidden) {
                        MASKED_AMOUNT
                    } else {
                        formatIndianCompact(extremes.first.knownValue!!)
                    },
                    modifier = Modifier.alignByBaseline(),
                    style = HfTextStyles.MonoCaption.copy(color = HfColors.MutedSlate),
                )
            }
            Spacer(Modifier.weight(1f))
            val crossYear = points.first().date.year != points.last().date.year
            val firstDate = if (crossYear) {
                points.first().date.dateText()
            } else {
                points.first().date.dateShortText()
            }
            val lastDate = if (crossYear) {
                points.last().date.dateText()
            } else {
                points.last().date.dateShortText()
            }
            Text(
                text = "$firstDate – $lastDate",
                modifier = Modifier.alignByBaseline(),
                style = HfTextStyles.MonoCaption.copy(color = HfColors.MutedSlate),
                textAlign = TextAlign.End,
            )
        }
    }
}
