package com.homefolio.ledger

import com.homefolio.model.Bonus
import com.homefolio.model.Buy
import com.homefolio.model.Dividend
import com.homefolio.model.Fee
import com.homefolio.model.Interest
import com.homefolio.model.LedgerEvent
import com.homefolio.model.OpeningLot
import com.homefolio.model.PanScope
import com.homefolio.model.Sell
import com.homefolio.model.Split
import com.homefolio.model.TransferIn
import com.homefolio.model.TransferOut
import com.homefolio.model.roundToPaisa
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * Portfolio value history, time-weighted return (TWR) and benchmark
 * alignment, derived only from ledger events + stored price observations.
 *
 * Honesty rules (same as everywhere in Homefolio):
 * - A holding with no price observation on/before a date contributes
 *   nothing to that date's known value and is counted in
 *   [ValuePoint.unpricedHoldingCount]; it is never valued at cost or zero.
 * - Before the first stored/trade price there is a gap ([ValuePoint.knownValue]
 *   is null), never fabricated history. Between observations the last known
 *   price is carried forward, and [ValuePoint.oldestPriceDate] says how old
 *   the stalest ingredient is so the UI can disclose it.
 * - Trade prices implied by Buy/Sell events (total ÷ quantity) are real
 *   observations on the trade date and anchor the series; a stored feed
 *   price for the same instrument/date wins over the trade-implied one.
 * - TWR is null (with a reason) when a boundary valuation or an external
 *   flow amount is unknown. Holdings that have never had any price are
 *   excluded from both value and flows, consistently, and counted in
 *   [TwrResult.excludedUnpricedCount] — the same "known subset, disclosed"
 *   rule the snapshot net worth uses.
 */

/** One stored end-of-day price observation for an instrument. */
data class DatedPrice(
    val instrumentId: UUID,
    val date: LocalDate,
    val pricePerUnit: BigDecimal,
) {
    init {
        require(pricePerUnit.signum() > 0) { "price must be positive; missing is absent, not zero" }
    }
}

/** A generic dated series point (benchmark index level / NAV). */
data class SeriesPoint(val date: LocalDate, val value: BigDecimal) {
    init {
        require(value.signum() > 0) { "series value must be positive" }
    }
}

data class ValuePoint(
    val date: LocalDate,
    /** Sum over priced holdings; null when nothing held is priced (a gap). */
    val knownValue: BigDecimal?,
    /** Held instruments with no price on/before [date]; excluded above. */
    val unpricedHoldingCount: Int,
    /** Oldest price observation used; null when [knownValue] is null. */
    val oldestPriceDate: LocalDate?,
)

data class TwrResult(
    /** Chain-linked fraction (0.21 = 21% over the period); null = unavailable. */
    val rate: BigDecimal?,
    /** Actual period used; start moves to the first contribution when the
     *  portfolio was empty/unpriced at the requested start. */
    val startDate: LocalDate?,
    val endDate: LocalDate,
    /** Never-priced holdings excluded from value and flows alike. */
    val excludedUnpricedCount: Int = 0,
    /** External flows whose amount was unknown; >0 makes [rate] null. */
    val unknownFlowCount: Int = 0,
    /** Plain-words reason when [rate] is null. */
    val unavailableReason: String? = null,
)

data class BenchmarkResult(
    /** Fraction over the aligned window; null = unavailable. */
    val rate: BigDecimal?,
    /** Actual benchmark observation dates used (trading days). */
    val startDate: LocalDate?,
    val endDate: LocalDate?,
    val unavailableReason: String? = null,
)

object PortfolioAnalytics {

    /** Default cap on chart points; dates are thinned evenly, never invented. */
    const val MAX_VALUE_POINTS: Int = 160

    /** Benchmark observations may lag the requested dates by this much
     *  (weekends/holidays) before the comparison is called unavailable. */
    const val BENCHMARK_TOLERANCE_DAYS: Long = 10

    /**
     * Trade-implied price observations from effective Buy/Sell events.
     * Buy cost includes fees when known, so this is a close anchor, not a
     * feed price; stored observations override it for the same date.
     */
    fun tradePrices(
        events: Collection<LedgerEvent>,
        scope: PanScope = PanScope.Family,
    ): List<DatedPrice> {
        val scoped = events.filter { scope.includes(it.meta.personId) }
        // Aggregate same instrument/date trades quantity-weighted: with
        // several buys/sells that day, whichever happened to sort first
        // is not the day's price.
        val totals = linkedMapOf<Pair<UUID, LocalDate>, Pair<BigDecimal, BigDecimal>>()
        for (event in effectiveEventsOf(scoped, asOf = null)) {
            val date = event.meta.businessDate ?: continue
            val (quantity, amount) = when (event) {
                is Buy -> event.quantity to (event.resolvedTotalCost?.amount ?: continue)
                is Sell -> event.quantity to (event.resolvedProceeds?.amount ?: continue)
                else -> continue
            }
            if (amount.signum() <= 0) continue
            val key = event.meta.instrumentId to date
            val (qtySoFar, amountSoFar) = totals[key] ?: (BigDecimal.ZERO to BigDecimal.ZERO)
            totals[key] = (qtySoFar + quantity) to (amountSoFar + amount)
        }
        return totals.map { (key, qtyAmount) ->
            val (instrumentId, date) = key
            val (quantity, amount) = qtyAmount
            DatedPrice(
                instrumentId, date,
                amount.divide(quantity, 8, RoundingMode.HALF_UP),
            )
        }
    }

    /**
     * Known portfolio value over [from]..[to]. Candidate dates are price
     * observation dates and event dates inside the window plus the bounds,
     * thinned evenly to [maxPoints]. Points before any priced holding are
     * gaps (null), so a chart drawn from this never invents history.
     */
    fun valueSeries(
        events: Collection<LedgerEvent>,
        prices: List<DatedPrice>,
        scope: PanScope = PanScope.Family,
        from: LocalDate,
        to: LocalDate,
        maxPoints: Int = MAX_VALUE_POINTS,
    ): List<ValuePoint> {
        if (to.isBefore(from) || maxPoints < 2) return emptyList()
        val book = PriceBook(prices + tradePrices(events, scope))
        val candidates = sortedSetOf(from, to)
        book.dates.forEach { if (!it.isBefore(from) && !it.isAfter(to)) candidates += it }
        events.forEach { event ->
            val date = event.meta.businessDate
            if (date != null && !date.isBefore(from) && !date.isAfter(to) &&
                scope.includes(event.meta.personId)
            ) {
                candidates += date
            }
        }
        val dates = thin(candidates.toList(), maxPoints)
        return dates.map { date ->
            val valuation = valueAt(events, book, scope, date, inclusive = true, excluded = emptySet())
            ValuePoint(
                date = date,
                knownValue = valuation.knownValue,
                unpricedHoldingCount = valuation.unpricedInstrumentIds.size,
                oldestPriceDate = valuation.oldestPriceDate,
            )
        }
    }

    /**
     * Time-weighted return over [from]..[to], splitting sub-periods at each
     * external flow date and chain-linking with [Twr.linkReturns].
     *
     * External flows (contribution positive): Buy +cost, Sell −proceeds,
     * Dividend/Interest −amount (cash leaves the tracked holdings, so it is
     * added back through the split), Fee +amount (drag, as if paid from the
     * portfolio), OpeningLot/TransferIn +market value on arrival,
     * TransferOut −market value on departure. Split/Bonus are not flows.
     * The base is the value at [from] including that day's events; flows in
     * (from, to] split the period. A sub-period return is
     * `(valueAfter(flow day) − flow) / valueAfter(previous flow) − 1`
     * (Chavanni's formulation): the flow-day value already reflects the
     * day's events, so subtracting the external flow isolates market
     * movement. This is what makes income count once — a dividend does
     * not change holdings, so `value − (−dividend)` adds the cash back
     * as return instead of subtracting it from the next base.
     */
    fun twr(
        events: Collection<LedgerEvent>,
        prices: List<DatedPrice>,
        scope: PanScope = PanScope.Family,
        from: LocalDate,
        to: LocalDate,
    ): TwrResult {
        fun unavailable(
            reason: String,
            excluded: Int = 0,
            unknownFlows: Int = 0,
            start: LocalDate? = null,
        ) = TwrResult(null, start, to, excluded, unknownFlows, reason)

        if (!to.isAfter(from)) {
            return unavailable("period is too short to measure")
        }
        val book = PriceBook(prices + tradePrices(events, scope))
        val scoped = events.filter { scope.includes(it.meta.personId) }
        val effective = effectiveEventsOf(scoped, asOf = to)

        // Never-priced instruments that are held or flow inside the window
        // are excluded from value and flows alike (disclosed, not zeroed).
        val heldIds = heldInstrumentIds(events, scope, from) +
            heldInstrumentIds(events, scope, to)
        val flowEvents = effective.filter { event ->
            val date = event.meta.businessDate
            date != null && date.isAfter(from) && !date.isAfter(to)
        }
        val relevantIds = heldIds + flowEvents.map { it.meta.instrumentId }
        val excluded = relevantIds.filter { !book.hasPriceOnOrBefore(it, to) }.toSet()

        // Net external flow per date; unknown amounts are counted, not zeroed.
        val flowsByDate = sortedMapOf<LocalDate, BigDecimal>()
        var unknownFlows = 0
        for (event in flowEvents) {
            if (event.meta.instrumentId in excluded) continue
            val date = event.meta.businessDate ?: continue
            val flow: BigDecimal? = when (event) {
                is Buy -> event.resolvedTotalCost?.amount
                is Sell -> event.resolvedProceeds?.amount?.negate()
                is Dividend -> event.amount.amount.negate()
                is Interest -> event.amount.amount.negate()
                is Fee -> event.amount.amount
                is OpeningLot -> marketValueOf(event.quantity, event.meta.instrumentId, date, book)
                is TransferIn -> marketValueOf(event.quantity, event.meta.instrumentId, date, book)
                is TransferOut -> marketValueOf(event.quantity, event.meta.instrumentId, date, book)
                    ?.negate()
                is Split, is Bonus, is com.homefolio.model.Reversal -> BigDecimal.ZERO
            }
            if (flow == null) {
                unknownFlows++
            } else if (flow.signum() != 0) {
                flowsByDate[date] = (flowsByDate[date] ?: BigDecimal.ZERO) + flow
            }
        }
        if (unknownFlows > 0) {
            return unavailable(
                "$unknownFlows transaction amount(s) in this period are unknown",
                excluded = excluded.size,
                unknownFlows = unknownFlows,
            )
        }

        // Base value at `from`; if the portfolio was empty/unpriced then,
        // the period honestly starts at the first contribution instead.
        var start = from
        var base = valueAt(events, book, scope, from, inclusive = true, excluded = excluded)
        if (base.knownValue == null || base.knownValue.signum() == 0) {
            val firstFlowDate = flowsByDate.keys.firstOrNull()
                ?: return unavailable(
                    "no priced holdings in this period",
                    excluded = excluded.size,
                )
            start = firstFlowDate
            base = valueAt(events, book, scope, start, inclusive = true, excluded = excluded)
            if (base.knownValue == null || base.knownValue.signum() == 0) {
                return unavailable(
                    "no priced value at the first contribution",
                    excluded = excluded.size,
                    start = start,
                )
            }
        }
        if (base.unpricedInstrumentIds.isNotEmpty()) {
            return unavailable(
                "a holding has no stored price at the period start",
                excluded = excluded.size,
                start = start,
            )
        }

        val returns = mutableListOf<BigDecimal>()
        var previousAfter = base.knownValue!!
        for ((date, flow) in flowsByDate) {
            if (!date.isAfter(start)) continue
            val after = valueAt(events, book, scope, date, inclusive = true, excluded = excluded)
            if (after.unpricedInstrumentIds.isNotEmpty()) {
                return unavailable(
                    "a holding has no stored price on $date",
                    excluded = excluded.size,
                    start = start,
                )
            }
            // Everything may have been sold that day: after-value is a
            // genuine zero, not a gap, when nothing unpriced is held.
            val afterValue = after.knownValue ?: BigDecimal.ZERO
            val marketValue = afterValue - flow
            if (marketValue.signum() < 0) {
                return unavailable(
                    "recorded withdrawals exceed the portfolio value",
                    excluded = excluded.size,
                    start = start,
                )
            }
            if (previousAfter.signum() > 0) {
                returns += marketValue.divide(previousAfter, 10, RoundingMode.HALF_UP) -
                    BigDecimal.ONE
            } else if (marketValue.signum() != 0) {
                return unavailable(
                    "value appears without a recorded contribution",
                    excluded = excluded.size,
                    start = start,
                )
            }
            previousAfter = afterValue
        }

        val end = valueAt(events, book, scope, to, inclusive = true, excluded = excluded)
        if (end.unpricedInstrumentIds.isNotEmpty()) {
            return unavailable(
                "a holding has no stored price at the period end",
                excluded = excluded.size,
                start = start,
            )
        }
        // Null with nothing unpriced held = fully exited: a genuine
        // zero end value, not a missing price.
        val endValue = end.knownValue ?: BigDecimal.ZERO
        if (previousAfter.signum() > 0) {
            returns += endValue.divide(previousAfter, 10, RoundingMode.HALF_UP) -
                BigDecimal.ONE
        } else if (endValue.signum() != 0) {
            return unavailable(
                "value appears without a recorded contribution",
                excluded = excluded.size,
                start = start,
            )
        }
        val rate = Twr.linkReturns(returns)
            ?: return unavailable(
                "period is too short to measure",
                excluded = excluded.size,
                start = start,
            )
        return TwrResult(
            rate = rate,
            startDate = start,
            endDate = to,
            excludedUnpricedCount = excluded.size,
        )
    }

    /**
     * Benchmark return aligned to [from]..[to]: the last observation
     * on/before each bound (trading-day alignment), each within
     * [toleranceDays] of its bound, otherwise unavailable with the actual
     * dates named. A first observation shortly after [from] is used as the
     * start when nothing exists before it, and disclosed via startDate.
     */
    fun benchmarkReturn(
        series: List<SeriesPoint>,
        from: LocalDate,
        to: LocalDate,
        toleranceDays: Long = BENCHMARK_TOLERANCE_DAYS,
    ): BenchmarkResult {
        val points = series
            .groupBy { it.date }
            .map { (_, sameDay) -> sameDay.last() }
            .sortedBy { it.date }
        if (points.size < 2) {
            return BenchmarkResult(null, null, null, "benchmark history is not downloaded yet")
        }
        val startPoint = points.lastOrNull { !it.date.isAfter(from) }
            ?: points.firstOrNull { ChronoUnit.DAYS.between(from, it.date) <= toleranceDays }
            ?: return BenchmarkResult(
                null, null, null,
                "benchmark history starts ${points.first().date}, after this period begins",
            )
        if (ChronoUnit.DAYS.between(startPoint.date, from) > toleranceDays) {
            return BenchmarkResult(
                null, startPoint.date, null,
                "no benchmark value near $from (nearest is ${startPoint.date})",
            )
        }
        val endPoint = points.lastOrNull { !it.date.isAfter(to) }
            ?: return BenchmarkResult(
                null, startPoint.date, null,
                "benchmark history ends ${points.last().date}; refresh prices",
            )
        if (ChronoUnit.DAYS.between(endPoint.date, to) > toleranceDays) {
            return BenchmarkResult(
                null, startPoint.date, endPoint.date,
                "benchmark data ends ${endPoint.date}; refresh prices",
            )
        }
        if (!endPoint.date.isAfter(startPoint.date)) {
            return BenchmarkResult(
                null, startPoint.date, endPoint.date,
                "period is too short to measure",
            )
        }
        val rate = endPoint.value.divide(startPoint.value, 10, RoundingMode.HALF_UP) -
            BigDecimal.ONE
        return BenchmarkResult(rate, startPoint.date, endPoint.date)
    }

    // ------------------------------------------------------------------

    private data class Valuation(
        val knownValue: BigDecimal?,
        val unpricedInstrumentIds: Set<UUID>,
        val oldestPriceDate: LocalDate?,
    )

    private fun heldInstrumentIds(
        events: Collection<LedgerEvent>,
        scope: PanScope,
        date: LocalDate,
    ): Set<UUID> =
        HoldingsProjector.project(events, asOf = date, scope = scope)
            .holdings.map { it.key.instrumentId }.toSet()

    /**
     * Known value of holdings at [date]. [inclusive] counts that day's
     * events; exclusive values the portfolio as it stood before them
     * (undated opening lots are pre-existing either way, matching the
     * projector). Prices are the last observation on/before [date].
     */
    private fun valueAt(
        events: Collection<LedgerEvent>,
        book: PriceBook,
        scope: PanScope,
        date: LocalDate,
        inclusive: Boolean,
        excluded: Set<UUID>,
    ): Valuation {
        val asOf = if (inclusive) date else date.minusDays(1)
        val holdings = HoldingsProjector.project(events, asOf = asOf, scope = scope).holdings
        val quantityByInstrument = holdings
            .filter { it.key.instrumentId !in excluded }
            .groupBy { it.key.instrumentId }
            .mapValues { (_, rows) ->
                rows.fold(BigDecimal.ZERO) { acc, row -> acc + row.quantity }
            }
            .filterValues { it.signum() > 0 }
        var known = BigDecimal.ZERO
        var pricedCount = 0
        var oldest: LocalDate? = null
        val unpriced = mutableSetOf<UUID>()
        for ((instrumentId, quantity) in quantityByInstrument) {
            val price = book.onOrBefore(instrumentId, date)
            if (price == null) {
                unpriced += instrumentId
            } else {
                known += quantity * price.pricePerUnit
                pricedCount++
                if (oldest == null || price.date.isBefore(oldest)) oldest = price.date
            }
        }
        return Valuation(
            knownValue = if (pricedCount == 0) null else known.roundToPaisa(),
            unpricedInstrumentIds = unpriced,
            oldestPriceDate = oldest,
        )
    }

    private fun marketValueOf(
        quantity: BigDecimal,
        instrumentId: UUID,
        date: LocalDate,
        book: PriceBook,
    ): BigDecimal? = book.onOrBefore(instrumentId, date)
        ?.let { (quantity * it.pricePerUnit).roundToPaisa() }

    /** Evenly thin [dates] to at most [maxPoints], keeping both ends. */
    private fun thin(dates: List<LocalDate>, maxPoints: Int): List<LocalDate> {
        if (dates.size <= maxPoints) return dates
        val picked = sortedSetOf<Int>()
        for (i in 0 until maxPoints) {
            picked += (i.toLong() * (dates.size - 1) / (maxPoints - 1)).toInt()
        }
        return picked.map { dates[it] }
    }

    /**
     * Last-observation-carried-forward price lookup. Later entries in the
     * input win for the same instrument/date, so callers pass trade-implied
     * prices first and stored feed prices after them — except
     * [valueSeries]/[twr] append trade prices after stored ones, so this
     * class instead keeps the FIRST entry per instrument/date and the
     * stored price (passed first) wins. See call sites.
     */
    private class PriceBook(prices: List<DatedPrice>) {
        private val byInstrument: Map<UUID, List<DatedPrice>>
        val dates: Set<LocalDate>

        init {
            val deduped = LinkedHashMap<Pair<UUID, LocalDate>, DatedPrice>()
            for (price in prices) {
                deduped.putIfAbsent(price.instrumentId to price.date, price)
            }
            byInstrument = deduped.values
                .groupBy { it.instrumentId }
                .mapValues { (_, rows) -> rows.sortedBy { it.date } }
            dates = deduped.values.map { it.date }.toSet()
        }

        fun hasPriceOnOrBefore(instrumentId: UUID, date: LocalDate): Boolean =
            onOrBefore(instrumentId, date) != null

        fun onOrBefore(instrumentId: UUID, date: LocalDate): DatedPrice? {
            val rows = byInstrument[instrumentId] ?: return null
            var lo = 0
            var hi = rows.size - 1
            var found: DatedPrice? = null
            while (lo <= hi) {
                val mid = (lo + hi) / 2
                if (!rows[mid].date.isAfter(date)) {
                    found = rows[mid]
                    lo = mid + 1
                } else {
                    hi = mid - 1
                }
            }
            return found
        }
    }
}
