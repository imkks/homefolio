package com.homefolio.app.feature.summary

import com.homefolio.app.data.model.PortfolioData
import com.homefolio.ledger.BenchmarkResult
import com.homefolio.ledger.PortfolioAnalytics
import com.homefolio.ledger.SeriesPoint
import com.homefolio.ledger.TwrResult
import com.homefolio.ledger.ValuePoint
import com.homefolio.model.PanScope
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

/**
 * Summary performance analytics for one range: portfolio value history
 * (with honest gaps), time-weighted return, and the Nifty 50 benchmark
 * proxy aligned to the same actual window. Pure derivation from
 * [PortfolioData] — no I/O, no network; the benchmark series arrives via
 * the consent-gated price refresh and is cached in Room.
 */
data class SummaryAnalytics(
    val range: String,
    val scope: PanScope,
    val from: LocalDate,
    val to: LocalDate,
    val valuePoints: List<ValuePoint>,
    /** Benchmark series scaled to the portfolio's first known value in
     *  the window, for chart overlay only. Empty when unavailable. */
    val benchmarkScaled: List<SeriesPoint>,
    val twr: TwrResult,
    val benchmark: BenchmarkResult,
    /** TWR minus benchmark, as a fraction; null unless both are known
     *  over the same window. */
    val excess: BigDecimal?,
) {
    /** At least two known values on distinct dates: a real value chart. */
    val hasValueChart: Boolean
        get() = valuePoints.count { it.knownValue != null } >= 2

    /** Any gap or unpriced holding inside the window (caption honesty). */
    val hasGaps: Boolean
        get() = valuePoints.any { it.knownValue == null || it.unpricedHoldingCount > 0 }

}

object SummaryAnalyticsBuilder {

    /** Web periods (map §3.4): 1M 6M 1Y 5Y FY CY ALL. */
    val RANGES: List<String> = listOf("1M", "6M", "1Y", "5Y", "FY", "CY", "ALL")

    fun build(
        data: PortfolioData,
        scope: PanScope,
        range: String,
        asOf: LocalDate,
    ): SummaryAnalytics {
        val from = windowStart(data, scope, range, asOf).let {
            if (!it.isBefore(asOf)) asOf.minusDays(1) else it
        }
        val context = data.projectionContext()
        val valuePoints = PortfolioAnalytics.valueSeries(
            events = data.events,
            prices = data.priceHistory,
            scope = scope,
            from = from,
            to = asOf,
            context = context,
        )
        val twr = PortfolioAnalytics.twr(
            events = data.events,
            prices = data.priceHistory,
            scope = scope,
            from = from,
            to = asOf,
            context = context,
        )
        // Align the benchmark to the window TWR actually measured (its
        // start moves to the first contribution when the portfolio was
        // empty at the requested start).
        val benchmarkFrom = twr.startDate ?: from
        val benchmark = PortfolioAnalytics.benchmarkReturn(
            series = data.benchmarkHistory,
            from = benchmarkFrom,
            to = asOf,
        )
        val twrRate = twr.rate
        val benchmarkRate = benchmark.rate
        val excess = if (twrRate != null && benchmarkRate != null) {
            twrRate - benchmarkRate
        } else {
            null
        }
        return SummaryAnalytics(
            range = range,
            scope = scope,
            from = from,
            to = asOf,
            valuePoints = valuePoints,
            benchmarkScaled = scaledBenchmark(data.benchmarkHistory, benchmark, valuePoints),
            twr = twr,
            benchmark = benchmark,
            excess = excess,
        )
    }

    private fun windowStart(
        data: PortfolioData,
        scope: PanScope,
        range: String,
        asOf: LocalDate,
    ): LocalDate = when (range) {
        "1M" -> asOf.minusMonths(1)
        "6M" -> asOf.minusMonths(6)
        "1Y" -> asOf.minusYears(1)
        "5Y" -> asOf.minusYears(5)
        // Indian financial year starts 1 April.
        "FY" -> if (asOf.monthValue >= 4) {
            LocalDate.of(asOf.year, 4, 1)
        } else {
            LocalDate.of(asOf.year - 1, 4, 1)
        }
        "CY" -> LocalDate.of(asOf.year, 1, 1)
        else -> {
            // All: from the first dated event in scope. Undated opening
            // lots are pre-existing; with no dated events at all, fall
            // back to a year so the chart still has a window.
            val reversedIds = data.events
                .filterIsInstance<com.homefolio.model.Reversal>()
                .map { it.reversesEventId }
                .toSet()
            val context = data.projectionContext()
            val first = data.events
                .filter {
                    it !is com.homefolio.model.Reversal &&
                        it.id !in reversedIds &&
                        scope.includes(context.effectivePersonId(it))
                }
                .mapNotNull { it.meta.businessDate }
                .minOrNull()
            when {
                first == null -> asOf.minusYears(1)
                first.isBefore(asOf) -> first
                else -> asOf.minusDays(1)
            }
        }
    }

    /**
     * Benchmark points inside the aligned window, scaled so the first
     * point equals the portfolio's first known value in the window.
     * Thinned to the value series' density; dates are real observations.
     */
    private fun scaledBenchmark(
        series: List<SeriesPoint>,
        benchmark: BenchmarkResult,
        valuePoints: List<ValuePoint>,
    ): List<SeriesPoint> {
        val start = benchmark.startDate ?: return emptyList()
        val end = benchmark.endDate ?: return emptyList()
        if (benchmark.rate == null) return emptyList()
        val base = valuePoints.firstOrNull { it.knownValue != null }?.knownValue
            ?: return emptyList()
        val window = series
            .filter { !it.date.isBefore(start) && !it.date.isAfter(end) }
            .sortedBy { it.date }
        if (window.size < 2) return emptyList()
        val firstValue = window.first().value
        if (firstValue.signum() == 0) return emptyList()
        val factor = base.divide(firstValue, 10, RoundingMode.HALF_UP)
        val scaled = window.map { point ->
            SeriesPoint(point.date, (point.value * factor).setScale(2, RoundingMode.HALF_UP))
        }
        val maxPoints = PortfolioAnalytics.MAX_VALUE_POINTS
        if (scaled.size <= maxPoints) return scaled
        val picked = sortedSetOf<Int>()
        for (i in 0 until maxPoints) {
            picked += (i.toLong() * (scaled.size - 1) / (maxPoints - 1)).toInt()
        }
        return picked.map { scaled[it] }
    }
}

/**
 * Plain-words provenance for the performance card: actual window, proxy
 * source, exclusions, and why a figure is unavailable when it is.
 */
internal fun performanceCaption(perf: SummaryAnalytics?, consentGranted: Boolean): String {
    if (perf == null) return "Working out returns from your ledger and stored prices."
    val lines = mutableListOf<String>()
    val twr = perf.twr
    val benchmark = perf.benchmark
    val twrStart = twr.startDate
    if (twr.rate != null && twrStart != null) {
        lines += "Time-weighted return removes the effect of when you added " +
            "or withdrew money. ${twrStart.captionDate()} – ${twr.endDate.captionDate()}."
    } else {
        lines += "Time-weighted return unavailable — " +
            "${twr.unavailableReason ?: "not enough stored price history"}. " +
            "History builds as prices are stored."
    }
    if (twr.undatedExcludedCount > 0) {
        lines += "Excludes ${twr.undatedExcludedCount} undated " +
            "holding(s) that cannot be placed in this window."
    }
    twr.oldestBoundaryPriceDate?.let { oldest ->
        lines += "Oldest price used at a window boundary: ${oldest.captionDate()}."
    }
    if (twr.excludedUnpricedCount > 0) {
        lines += "Excludes ${twr.excludedUnpricedCount} holding" +
            (if (twr.excludedUnpricedCount == 1) "" else "s") +
            " with no stored price."
    }
    if (benchmark.rate != null) {
        lines += "Benchmark: ${com.homefolio.feeds.NiftyBenchmark.SOURCE_LABEL}."
    } else if (!consentGranted) {
        lines += "Benchmark not downloaded — allow price feeds to fetch " +
            "Nifty 50 proxy history. One fixed public scheme code is sent, " +
            "nothing about your holdings."
    } else {
        lines += "Benchmark unavailable — " +
            "${benchmark.unavailableReason ?: "not downloaded yet"}. " +
            "Tap Refresh to download it."
    }
    return lines.joinToString(" ")
}

private fun LocalDate.captionDate(): String =
    format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", java.util.Locale.ENGLISH))
