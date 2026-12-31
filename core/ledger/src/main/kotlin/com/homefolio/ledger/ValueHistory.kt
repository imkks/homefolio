package com.homefolio.ledger

import com.homefolio.model.Bonus
import com.homefolio.model.Buy
import com.homefolio.model.Dividend
import com.homefolio.model.DividendReinvest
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
    /**
     * Held instruments left out of this point because their events have
     * no business date and so cannot be placed in history (undated
     * opening lots are pre-existing and do count).
     */
    val undatedHoldingCount: Int = 0,
)

data class TwrResult(
    /** Chain-linked fraction (0.21 = 21% over the period); null = unavailable. */
    val rate: BigDecimal?,
    /** Actual period used; start moves to the first contribution when the
     *  portfolio was empty/unpriced at the requested start. */
    val startDate: LocalDate?,
    val endDate: LocalDate,
    /** Holdings excluded from value and flows alike (never-priced or undated; see [undatedExcludedCount]). */
    val excludedUnpricedCount: Int = 0,
    /** External flows whose amount was unknown; >0 makes [rate] null. */
    val unknownFlowCount: Int = 0,
    /** Plain-words reason when [rate] is null. */
    val unavailableReason: String? = null,
    /**
     * [rate] annualised, only when the measured span is at least a
     * year (Chavanni TWR headline rule); null for shorter spans, where
     * annualising would fabricate a figure. Label "p.a." only when
     * [annualised] is true.
     */
    val annualisedRate: BigDecimal? = null,
    val annualised: Boolean = false,
    /** Instruments excluded because an event of theirs is undated. */
    val undatedExcludedCount: Int = 0,
    /**
     * Oldest price observation any boundary valuation relied on
     * (Chavanni old-price disclosure); null when unavailable.
     */
    val oldestBoundaryPriceDate: LocalDate? = null,
)

data class BenchmarkResult(
    /** Fraction over the aligned window; null = unavailable. */
    val rate: BigDecimal?,
    /** Actual benchmark observation dates used (trading days). */
    val startDate: LocalDate?,
    val endDate: LocalDate?,
    val unavailableReason: String? = null,
    /** [rate] annualised when the aligned span is at least a year. */
    val annualisedRate: BigDecimal? = null,
    val annualised: Boolean = false,
)

/**
 * Annualise a period return fraction over [spanDays]; null under a
 * year or when the growth factor is not positive/finite (Chavanni
 * `_annualised_twr_pct`, as a fraction rather than percent).
 */
internal fun annualisedRate(rate: BigDecimal, spanDays: Long): BigDecimal? {
    if (spanDays < 365) return null
    val factor = 1.0 + rate.toDouble()
    if (!factor.isFinite() || factor <= 0.0) return null
    val annualised = Math.pow(factor, 365.0 / spanDays) - 1.0
    if (!annualised.isFinite()) return null
    return BigDecimal.valueOf(annualised).setScale(10, RoundingMode.HALF_UP)
}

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
        context: ProjectionContext = ProjectionContext(),
    ): List<DatedPrice> {
        val scoped = events.filter { scope.includes(context.effectivePersonId(it)) }
        // Aggregate same instrument/date trades quantity-weighted: with
        // several buys/sells that day, whichever happened to sort first
        // is not the day's price.
        val totals = linkedMapOf<Pair<UUID, LocalDate>, Pair<BigDecimal, BigDecimal>>()
        for (event in effectiveEventsOf(scoped, asOf = null)) {
            val date = event.meta.businessDate ?: continue
            val (quantity, amount) = when (event) {
                is Buy -> event.quantity to (
                    if (event.totalCost.isNonInr() || event.fees.isNonInr()) continue
                    else event.resolvedTotalCost.inrAmountOrNull() ?: continue
                    )
                // Reinvest NAV is a market price that day (oracle
                // MARKET_PRICE_EVENTS includes DIVIDEND_REINVEST).
                is DividendReinvest -> event.quantity to (
                    if (event.totalCost.isNonInr() || event.fees.isNonInr()) continue
                    else event.resolvedTotalCost.inrAmountOrNull() ?: continue
                    )
                is Sell -> event.quantity to (
                    if (event.totalProceeds.isNonInr() || event.fees.isNonInr()) continue
                    else event.resolvedProceeds.inrAmountOrNull() ?: continue
                    )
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
        context: ProjectionContext = ProjectionContext(),
    ): List<ValuePoint> {
        if (to.isBefore(from) || maxPoints < 2) return emptyList()
        val book = PriceBook(
            prices + tradePrices(events, scope, context),
            corporateActions(events, scope),
        )
        val candidates = sortedSetOf(from, to)
        book.dates.forEach { if (!it.isBefore(from) && !it.isAfter(to)) candidates += it }
        events.forEach { event ->
            val date = event.meta.businessDate
            if (date != null && !date.isBefore(from) && !date.isAfter(to) &&
                scope.includes(context.effectivePersonId(event))
            ) {
                candidates += date
            }
        }
        val dates = thin(candidates.toList(), maxPoints)
        return dates.map { date ->
            val valuation = valueAt(
                events, book, scope, date, inclusive = true,
                excluded = emptySet(), context = context,
            )
            // Instruments held only through undated events cannot be
            // placed at this date; count them instead of valuing them
            // as if they had always been there.
            val heldIncludingUndated = HoldingsProjector.project(
                events, asOf = date, scope = scope, context = context,
            ).holdings.map { it.key.instrumentId }.toSet()
            val heldDated = HoldingsProjector.project(
                events, asOf = date, scope = scope,
                undated = UndatedEventPolicy.EXCLUDE, context = context,
            ).holdings.map { it.key.instrumentId }.toSet()
            ValuePoint(
                date = date,
                knownValue = valuation.knownValue,
                unpricedHoldingCount = valuation.unpricedInstrumentIds.size,
                oldestPriceDate = valuation.oldestPriceDate,
                undatedHoldingCount = (heldIncludingUndated - heldDated).size,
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
     * TransferOut −market value on departure. Split/Bonus are not flows,
     * and neither is a dividend reinvestment: the new units raise the
     * holding's value with no external flow, so the reinvested dividend
     * counts as return exactly as a paid-out dividend added back does
     * (oracle: DIVIDEND_REINVEST in neither INFLOW nor OUTFLOW types).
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
        context: ProjectionContext = ProjectionContext(),
    ): TwrResult {
        fun unavailable(
            reason: String,
            excluded: Int = 0,
            unknownFlows: Int = 0,
            start: LocalDate? = null,
            undatedExcluded: Int = 0,
        ) = TwrResult(
            rate = null, startDate = start, endDate = to,
            excludedUnpricedCount = excluded, unknownFlowCount = unknownFlows,
            unavailableReason = reason, undatedExcludedCount = undatedExcluded,
        )

        if (!to.isAfter(from)) {
            return unavailable("period is too short to measure")
        }
        val book = PriceBook(
            prices + tradePrices(events, scope, context),
            corporateActions(events, scope),
        )
        val scoped = events.filter { scope.includes(context.effectivePersonId(it)) }
        val effective = effectiveEventsOf(scoped, asOf = to)

        // Never-priced instruments that are held or flow inside the window
        // are excluded from value and flows alike (disclosed, not zeroed).
        val heldIds = heldInstrumentIds(events, scope, from, context) +
            heldInstrumentIds(events, scope, to, context)
        val flowEvents = effective.filter { event ->
            val date = event.meta.businessDate
            date != null && date.isAfter(from) && !date.isAfter(to)
        }
        val relevantIds = heldIds + flowEvents.map { it.meta.instrumentId }
        // An instrument with an undated (non-opening) event cannot be
        // placed inside the window: left out of value and flows alike,
        // like Chavanni's left-out instruments, and counted.
        val undatedIds = effective
            .filter { it.meta.businessDate == null && it !is OpeningLot }
            .map { it.meta.instrumentId }
            .toSet()
            .intersect(relevantIds + heldInstrumentIdsIncludingUndated(events, scope, to, context))
        val excluded = relevantIds.filter { !book.hasPriceOnOrBefore(it, to) }.toSet() +
            undatedIds

        // Net external flow per date; unknown amounts are counted, not zeroed.
        val flowsByDate = sortedMapOf<LocalDate, BigDecimal>()
        var unknownFlows = 0
        for (event in flowEvents) {
            if (event.meta.instrumentId in excluded) continue
            val date = event.meta.businessDate ?: continue
            val flow: BigDecimal? = when (event) {
                is Buy -> if (event.totalCost.isNonInr() || event.fees.isNonInr()) null
                else event.resolvedTotalCost.inrAmountOrNull()
                is Sell -> if (event.totalProceeds.isNonInr() || event.fees.isNonInr()) null
                else event.resolvedProceeds.inrAmountOrNull()?.negate()
                is Dividend -> event.amount.inrAmountOrNull()?.negate()
                is Interest -> event.amount.inrAmountOrNull()?.negate()
                is Fee -> event.amount.inrAmountOrNull()
                is OpeningLot -> marketValueOf(event.quantity, event.meta.instrumentId, date, book)
                is TransferIn -> marketValueOf(event.quantity, event.meta.instrumentId, date, book)
                is TransferOut -> marketValueOf(event.quantity, event.meta.instrumentId, date, book)
                    ?.negate()
                is Split, is Bonus, is com.homefolio.model.Reversal,
                is DividendReinvest -> BigDecimal.ZERO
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
                excluded = excluded.size, undatedExcluded = undatedIds.size,
                unknownFlows = unknownFlows,
            )
        }

        var oldestBoundaryPrice: LocalDate? = null
        fun noteBoundary(valuation: Valuation) {
            val oldest = valuation.oldestPriceDate ?: return
            if (oldestBoundaryPrice == null || oldest.isBefore(oldestBoundaryPrice)) {
                oldestBoundaryPrice = oldest
            }
        }

        // Base value at `from`; if the portfolio was empty/unpriced then,
        // the period honestly starts at the first contribution instead.
        var start = from
        var base = valueAt(events, book, scope, from, inclusive = true, excluded = excluded, context = context)
        noteBoundary(base)
        if (base.knownValue == null || base.knownValue.signum() == 0) {
            val firstFlowDate = flowsByDate.keys.firstOrNull()
                ?: return unavailable(
                    "no priced holdings in this period",
                    excluded = excluded.size, undatedExcluded = undatedIds.size,
                )
            start = firstFlowDate
            base = valueAt(events, book, scope, start, inclusive = true, excluded = excluded, context = context)
            noteBoundary(base)
            if (base.knownValue == null || base.knownValue.signum() == 0) {
                return unavailable(
                    "no priced value at the first contribution",
                    excluded = excluded.size, undatedExcluded = undatedIds.size,
                    start = start,
                )
            }
        }
        if (base.unpricedInstrumentIds.isNotEmpty()) {
            return unavailable(
                "a holding has no stored price at the period start",
                excluded = excluded.size, undatedExcluded = undatedIds.size,
                start = start,
            )
        }

        val returns = mutableListOf<BigDecimal>()
        var previousAfter = base.knownValue!!
        for ((date, flow) in flowsByDate) {
            if (!date.isAfter(start)) continue
            val after = valueAt(events, book, scope, date, inclusive = true, excluded = excluded, context = context)
            noteBoundary(after)
            if (after.unpricedInstrumentIds.isNotEmpty()) {
                return unavailable(
                    "a holding has no stored price on $date",
                    excluded = excluded.size, undatedExcluded = undatedIds.size,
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
                    excluded = excluded.size, undatedExcluded = undatedIds.size,
                    start = start,
                )
            }
            if (previousAfter.signum() > 0) {
                returns += marketValue.divide(previousAfter, 10, RoundingMode.HALF_UP) -
                    BigDecimal.ONE
            } else if (marketValue.signum() != 0) {
                return unavailable(
                    "value appears without a recorded contribution",
                    excluded = excluded.size, undatedExcluded = undatedIds.size,
                    start = start,
                )
            }
            previousAfter = afterValue
        }

        val end = valueAt(events, book, scope, to, inclusive = true, excluded = excluded, context = context)
        noteBoundary(end)
        if (end.unpricedInstrumentIds.isNotEmpty()) {
            return unavailable(
                "a holding has no stored price at the period end",
                excluded = excluded.size, undatedExcluded = undatedIds.size,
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
                excluded = excluded.size, undatedExcluded = undatedIds.size,
                start = start,
            )
        }
        val rate = Twr.linkReturns(returns)
            ?: return unavailable(
                "period is too short to measure",
                excluded = excluded.size, undatedExcluded = undatedIds.size,
                start = start,
            )
        val spanDays = ChronoUnit.DAYS.between(start, to)
        val annualised = annualisedRate(rate, spanDays)
        return TwrResult(
            rate = rate,
            startDate = start,
            endDate = to,
            excludedUnpricedCount = excluded.size,
            annualisedRate = annualised,
            annualised = annualised != null,
            undatedExcludedCount = undatedIds.size,
            oldestBoundaryPriceDate = oldestBoundaryPrice,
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
        val annualised = annualisedRate(
            rate, ChronoUnit.DAYS.between(startPoint.date, endPoint.date),
        )
        return BenchmarkResult(
            rate, startPoint.date, endPoint.date,
            annualisedRate = annualised, annualised = annualised != null,
        )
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
        context: ProjectionContext = ProjectionContext(),
    ): Set<UUID> =
        HoldingsProjector.project(
            events, asOf = date, scope = scope,
            undated = UndatedEventPolicy.EXCLUDE, context = context,
        ).holdings.map { it.key.instrumentId }.toSet()

    private fun heldInstrumentIdsIncludingUndated(
        events: Collection<LedgerEvent>,
        scope: PanScope,
        date: LocalDate,
        context: ProjectionContext = ProjectionContext(),
    ): Set<UUID> =
        HoldingsProjector.project(events, asOf = date, scope = scope, context = context)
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
        context: ProjectionContext = ProjectionContext(),
    ): Valuation {
        val asOf = if (inclusive) date else date.minusDays(1)
        val holdings = HoldingsProjector.project(
            events, asOf = asOf, scope = scope,
            undated = UndatedEventPolicy.EXCLUDE, context = context,
        ).holdings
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

    /**
     * Market value of units arriving/leaving on [date]. With no price
     * on or before that day, the earliest later price values the
     * arrival (Chavanni `_inflow_value`/`price_after`): units that
     * arrived before price history starts are not a made-up gain.
     */
    private fun marketValueOf(
        quantity: BigDecimal,
        instrumentId: UUID,
        date: LocalDate,
        book: PriceBook,
    ): BigDecimal? = (book.onOrBefore(instrumentId, date) ?: book.firstAfter(instrumentId, date))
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
     * Dated split/bonus factors per instrument, for price
     * adjustment. Canonical dedup shared with latest-price
     * adjustment ([canonicalPriceCorporateActions]): the same
     * action recorded per account, on ex-date in one and credit
     * date in another, adjusts a price once, not twice. A
     * split/bonus is an instrument fact: it adjusts prices in
     * every scope, even when recorded under one person/account.
     */
    private fun corporateActions(
        events: Collection<LedgerEvent>,
        scope: PanScope,
    ): Map<UUID, List<Pair<LocalDate, BigDecimal>>> =
        canonicalPriceCorporateActions(events)
            .mapValues { (_, actions) -> actions.map { it.date to it.factor } }

    /**
     * Last-observation-carried-forward price lookup. Later entries in the
     * input win for the same instrument/date, so callers pass trade-implied
     * prices first and stored feed prices after them — except
     * [valueSeries]/[twr] append trade prices after stored ones, so this
     * class instead keeps the FIRST entry per instrument/date and the
     * stored price (passed first) wins. See call sites.
     *
     * A price carried across a split/bonus ex-date is adjusted per
     * unit (Chavanni `price_on`/`_per_unit_on`): post-split quantity
     * times a pre-split price would otherwise fabricate value.
     */
    private class PriceBook(
        prices: List<DatedPrice>,
        private val actions: Map<UUID, List<Pair<LocalDate, BigDecimal>>> = emptyMap(),
    ) {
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

        /** Earliest observation strictly after [date], if any. */
        fun firstAfter(instrumentId: UUID, date: LocalDate): DatedPrice? =
            byInstrument[instrumentId]?.firstOrNull { it.date.isAfter(date) }
                ?.let { adjust(it, date) }

        /**
         * [price] restated per unit as of [target]: divided by the
         * split/bonus factors between the price date and a later
         * target, multiplied back for an earlier target. The
         * observation date itself is unchanged (staleness disclosure).
         */
        private fun adjust(price: DatedPrice, target: LocalDate): DatedPrice {
            var perUnit = price.pricePerUnit
            for ((exDate, factor) in actions[price.instrumentId].orEmpty()) {
                if (exDate.isAfter(price.date) && !exDate.isAfter(target)) {
                    perUnit = perUnit.divide(factor, 12, RoundingMode.HALF_UP)
                } else if (exDate.isAfter(target) && !exDate.isAfter(price.date)) {
                    perUnit *= factor
                }
            }
            return if (perUnit.compareTo(price.pricePerUnit) == 0) price
            else price.copy(pricePerUnit = perUnit)
        }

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
            return found?.let { adjust(it, date) }
        }
    }
}
