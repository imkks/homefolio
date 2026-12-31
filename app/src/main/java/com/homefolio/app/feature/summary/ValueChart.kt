package com.homefolio.app.feature.summary

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfHaptics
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
 * Portfolio value chart with honest gaps: the chart-main line breaks where
 * no stored price values the portfolio, instead of interpolating through
 * invented history. The benchmark proxy (pre-scaled to the portfolio's
 * starting value) is a quiet slate dashed line. X is real date spacing,
 * not point index, so a long gap looks long. Ledger grid, flat colour,
 * no gradient or glow — same language as the shared LineChart.
 *
 * Press and drag horizontally to scrub: an accent crosshair follows the
 * nearest point (gap points included — they read "no price stored"), the
 * mono readout above the plot shows date and value on one line and the
 * nearest stored benchmark observation on the line below (a single line
 * ellipsised the benchmark, then the value itself, at large font
 * scales), and a haptic tick marks each point change.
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
    // Draw-in once on first show (600ms EaseOutQuint, MOTION.md);
    // range changes swap the series without travelling, scrub is
    // 1:1. Reduced motion shows the finished line immediately.
    val reducedMotion =
        com.homefolio.app.ui.components.hfReducedMotion()
    val drawIn = remember {
        androidx.compose.animation.core.Animatable(
            if (reducedMotion) 1f else 0f,
        )
    }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        if (!reducedMotion) {
            drawIn.animateTo(
                1f,
                androidx.compose.animation.core.tween(
                    durationMillis = 600,
                    easing = com.homefolio.app.ui.components.InkMotion.EaseOutQuint,
                ),
            )
        }
    }
    var scrubIndex by remember(points) { mutableStateOf<Int?>(null) }
    var dragging by remember { mutableStateOf(false) }
    var lastTickMs by remember { mutableStateOf(0L) }

    if (points.isEmpty()) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(120.dp)
                .semantics { this.contentDescription = contentDescription },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "No price history yet — refresh prices to start the chart",
                style = HfTextStyles.BodySmall.copy(color = HfColors.MutedSlate),
                textAlign = TextAlign.Center,
            )
        }
        return
    }

    fun setScrub(index: Int?) {
        if (index != scrubIndex) {
            scrubIndex = index
            if (index != null) {
                val now = System.currentTimeMillis()
                if (now - lastTickMs >= 40L) {
                    lastTickMs = now
                    HfHaptics.scrubTick(haptics)
                }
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
        // Readout is two lines whenever a benchmark exists: date + full
        // value on line one, the benchmark on line two. The old single
        // line ("Latest · 27 Dec 2026 · ₹12,34,56,789 · vs ₹12.35 Cr"
        // is ~352dp of mono) ellipsised the benchmark on every phone
        // and, at font_scale 1.3 on a 320dp screen, cut the value
        // itself mid-number. Line one's style shrinks to fit instead
        // of wrapping or truncating the figure; line two is always
        // present with a benchmark, so scrubbing never shifts the plot.
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val lineOnePlain = buildString {
                if (scrubbed == null && displayPoint != null) append("Latest · ")
                if (readoutDate != null) append("$readoutDate · ")
                append(readoutValue)
            }
            val lineOneStyle = rememberFittedTextStyle(
                text = lineOnePlain,
                style = HfTextStyles.MonoCaption,
                maxWidth = maxWidth,
            )
            Column {
                Text(
                    text = buildAnnotatedString {
                        if (scrubbed == null && displayPoint != null) {
                            withStyle(SpanStyle(color = HfColors.MutedSlate)) {
                                append("Latest · ")
                            }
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
                    },
                    style = lineOneStyle,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
                // Second readout line is always reserved so the plot
                // never jumps when a benchmark appears/disappears.
                if (true) {
                    Text(
                        text = if (readoutBenchmark != null) "vs $readoutBenchmark" else " ",
                        style = HfTextStyles.MonoCaption.copy(
                            color = HfColors.Secondary,
                        ),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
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
                        val sidePadPx = HfSpace.Sm.toPx()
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
                        val sidePadPx = HfSpace.Sm.toPx()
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
                val topPad = HfSpace.Xxl.toPx()
                val bottomPad = HfSpace.Md.toPx()
                // Sm, not Xs: the end/scrub dot (4dp radius + stroke)
                // must sit wholly inside the plot at both date ends.
                val sidePad = HfSpace.Sm.toPx()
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
                        start = Offset(sidePad, y),
                        end = Offset(size.width - sidePad, y),
                        strokeWidth = 1.dp.toPx(),
                    )
                }
                drawLine(
                    color = HfColors.Hairline,
                    start = Offset(sidePad, baselineY),
                    end = Offset(size.width - sidePad, baselineY),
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
                        color = HfColors.ChartCompare,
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
                            val wash = Path().apply {
                                addPath(path)
                                lineTo(segment.last().x, baselineY)
                                lineTo(segment.first().x, baselineY)
                                close()
                            }
                            clipRect(right = size.width * drawIn.value) {
                                drawPath(wash, color = HfColors.IvoryWash)
                                drawPath(
                                    path,
                                    color = HfColors.ChartMain,
                                    style = Stroke(
                                        width = 2.5.dp.toPx(),
                                        cap = StrokeCap.Round,
                                        join = StrokeJoin.Round,
                                    ),
                                )
                            }
                        }
                        segment.size == 1 -> drawCircle(
                            color = HfColors.ChartMain,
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
                        color = HfColors.ChartMain,
                        radius = HfSpace.Xs.toPx(),
                        center = end,
                    )
                    drawCircle(
                        color = HfColors.Ivory,
                        radius = HfSpace.Xs.toPx() - 0.5.dp.toPx(),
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
                        color = HfColors.MutedSlate,
                        start = Offset(scrubX, topPad - HfSpace.Xs.toPx()),
                        end = Offset(scrubX, baselineY),
                        strokeWidth = 1.dp.toPx(),
                    )
                    if (displayBenchmark != null) {
                        drawCircle(
                            color = HfColors.ChartCompare,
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
                            color = HfColors.ChartMain,
                            radius = HfSpace.Xs.toPx(),
                            center = at,
                        )
                        drawCircle(
                            color = HfColors.Ivory,
                            radius = HfSpace.Xs.toPx() - 0.5.dp.toPx(),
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
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        Spacer(Modifier.height(HfSpace.Xs))
        // Min label + date range share one baseline row and shrink
        // together to fit: cross-year ranges ("27 Dec 2025 – 27 Dec
        // 2026", ~173dp mono) plus a compact min ("₹123.45 Cr")
        // overflow a 240dp card inner width and used to wrap the
        // dates ragged under the baseline.
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .clearAndSetSemantics {},
        ) {
            val minText = if (extremes != null &&
                extremes.first.knownValue != extremes.second.knownValue
            ) {
                if (amountsHidden) {
                    MASKED_AMOUNT
                } else {
                    formatIndianCompact(extremes.first.knownValue!!)
                }
            } else {
                null
            }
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
            val dateRange = "$firstDate – $lastDate"
            val rowStyle = rememberFittedTextStyle(
                text = listOfNotNull(minText, dateRange).joinToString("   "),
                style = HfTextStyles.MonoCaption.copy(color = HfColors.MutedSlate),
                maxWidth = maxWidth,
            )
            Row(modifier = Modifier.fillMaxWidth()) {
                if (minText != null) {
                    Text(
                        text = minText,
                        modifier = Modifier.alignByBaseline(),
                        style = rowStyle,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                Spacer(Modifier.weight(1f))
                Text(
                    text = dateRange,
                    modifier = Modifier.alignByBaseline(),
                    style = rowStyle,
                    maxLines = 1,
                    softWrap = false,
                    textAlign = TextAlign.End,
                )
            }
        }
    }
}

/**
 * [style] shrunk just enough for [text] to fit [maxWidth] on one line,
 * never enlarged and never below [minScale] of the token size. Figures
 * must never wrap mid-number or ellipsise their last digits, so at
 * 320dp / font_scale 1.3 the type gives a little instead of the value
 * going out of its card. The scale is quantised to 0.02 steps so a
 * scrubbing readout or tweening hero does not pulse in size as digit
 * counts change. Internal (not private) so Summary and Holdings share
 * the one implementation until it is hoisted into Components.kt.
 */
@Composable
internal fun rememberFittedTextStyle(
    text: String,
    style: TextStyle,
    maxWidth: Dp,
    minScale: Float = 0.62f,
): TextStyle {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    return remember(text, style, maxWidth, density, minScale) {
        if (!maxWidth.value.isFinite() || maxWidth <= 0.dp || text.isEmpty()) {
            style
        } else {
            val measuredPx = measurer.measure(
                text = AnnotatedString(text),
                style = style,
                softWrap = false,
                maxLines = 1,
            ).size.width
            val availablePx = with(density) { maxWidth.toPx() }
            if (measuredPx <= 0 || measuredPx <= availablePx) {
                style
            } else {
                val baseSp = if (style.fontSize.isSpecified) style.fontSize.value else 15f
                val scale = com.homefolio.app.ui.components.fittedScale(
                    baseSp, availablePx, measuredPx, minScale,
                )
                style.copy(
                    fontSize = style.fontSize * scale,
                    lineHeight = if (style.lineHeight.isSpecified) {
                        style.lineHeight * scale
                    } else {
                        style.lineHeight
                    },
                    letterSpacing = if (style.letterSpacing.isSpecified) {
                        style.letterSpacing * scale
                    } else {
                        style.letterSpacing
                    },
                )
            }
        }
    }
}

/** Intrinsic one-line width of [text] in [style], for reserving label space. */
@Composable
internal fun rememberMeasuredTextWidth(text: String, style: TextStyle): Dp {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    return remember(text, style, density) {
        val widthPx = measurer.measure(
            text = AnnotatedString(text),
            style = style,
            softWrap = false,
            maxLines = 1,
        ).size.width
        with(density) { widthPx.toDp() }
    }
}
