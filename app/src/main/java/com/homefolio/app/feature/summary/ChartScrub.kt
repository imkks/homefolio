package com.homefolio.app.feature.summary

import com.homefolio.ledger.SeriesPoint
import com.homefolio.ledger.ValuePoint
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Pure scrub-selection logic for [ValueChart], kept free of Compose so it
 * can be unit-tested directly. X is real date spacing, not point index:
 * a finger halfway across the chart selects the point nearest the date
 * halfway through the range, however unevenly the points are spaced.
 * Gap points (knownValue == null) are selectable on purpose — scrubbing
 * into a gap must read "no price stored", never skip to an invented value.
 */

/**
 * Index of the date in [dates] nearest to [target], or null when [dates]
 * is empty. Ties resolve to the earlier date, so scrubbing left-to-right
 * never jumps past the point under the finger. [dates] need not be sorted.
 */
fun nearestDateIndex(dates: List<LocalDate>, target: LocalDate): Int? {
    if (dates.isEmpty()) return null
    var bestIndex = 0
    var bestDistance = abs(dates[0].toEpochDay() - target.toEpochDay())
    for (index in 1 until dates.size) {
        val distance = abs(dates[index].toEpochDay() - target.toEpochDay())
        if (distance < bestDistance) {
            bestIndex = index
            bestDistance = distance
        }
    }
    return bestIndex
}

/**
 * Index of the point nearest horizontal [fraction] (0 = left edge of the
 * plot, 1 = right edge) across the date span of [points]. Fractions
 * outside 0..1 clamp to the ends. Null when [points] is empty; a single
 * point is always index 0. Gap points are returned like any other point.
 */
fun nearestPointIndex(points: List<ValuePoint>, fraction: Float): Int? {
    if (points.isEmpty()) return null
    if (points.size == 1) return 0
    val dates = points.map { it.date }
    return nearestDateIndex(dates, dateAtFraction(dates, fraction))
}

/**
 * The date at horizontal [fraction] of the span covered by [dates],
 * clamped to the span. With a single distinct date, that date.
 */
fun dateAtFraction(dates: List<LocalDate>, fraction: Float): LocalDate {
    require(dates.isNotEmpty()) { "dates must not be empty" }
    val minDay = dates.minOf { it.toEpochDay() }
    val maxDay = dates.maxOf { it.toEpochDay() }
    if (maxDay == minDay) return LocalDate.ofEpochDay(minDay)
    val clamped = fraction.coerceIn(0f, 1f).toDouble()
    val day = minDay + ((maxDay - minDay) * clamped).roundToLong()
    return LocalDate.ofEpochDay(day)
}

/**
 * Horizontal fraction (0..1) of [date] within the span [minDate]..[maxDate],
 * for placing the crosshair. A zero-length span puts everything at 0.
 */
fun fractionForDate(date: LocalDate, minDate: LocalDate, maxDate: LocalDate): Float {
    val span = maxDate.toEpochDay() - minDate.toEpochDay()
    if (span <= 0L) return 0f
    val offset = date.toEpochDay() - minDate.toEpochDay()
    return (offset.toDouble() / span.toDouble()).toFloat().coerceIn(0f, 1f)
}

/**
 * The benchmark point nearest [date], for the scrub readout. Null when
 * there is no benchmark series. Nearest, not interpolated: the readout
 * shows a stored observation, never a value invented between two.
 */
fun nearestBenchmarkPoint(benchmark: List<SeriesPoint>, date: LocalDate): SeriesPoint? {
    val index = nearestDateIndex(benchmark.map { it.date }, date) ?: return null
    return benchmark[index]
}

/**
 * Lowest and highest known points in [points] as (min, max), ignoring
 * gaps. Null when nothing is priced. When only one point is known it is
 * both the min and the max.
 */
fun knownExtremes(points: List<ValuePoint>): Pair<ValuePoint, ValuePoint>? {
    val known = points.filter { it.knownValue != null }
    if (known.isEmpty()) return null
    val min = known.minByOrNull { it.knownValue!! } ?: return null
    val max = known.maxByOrNull { it.knownValue!! } ?: return null
    return min to max
}

/**
 * Move a scrub selection one step: [current] null starts from the latest
 * point (the end-value callout) when stepping back, or the first point
 * when stepping forward. Clamped to the list; null when [points] is empty.
 * Used by the chart's accessibility actions.
 */
fun steppedScrubIndex(points: List<ValuePoint>, current: Int?, forward: Boolean): Int? {
    if (points.isEmpty()) return null
    val start = current ?: if (forward) -1 else points.size
    val next = if (forward) start + 1 else start - 1
    return next.coerceIn(0, points.lastIndex)
}
