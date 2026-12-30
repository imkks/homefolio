package com.homefolio.ledger

import com.homefolio.model.AssetClass
import com.homefolio.model.DataQuality
import com.homefolio.model.Buy
import com.homefolio.model.Dividend
import com.homefolio.model.DividendReinvest
import com.homefolio.model.Fee
import com.homefolio.model.Instrument
import com.homefolio.model.Interest
import com.homefolio.model.LedgerEvent
import com.homefolio.model.OpeningLot
import com.homefolio.model.PanScope
import com.homefolio.model.QualityReason
import com.homefolio.model.Sell
import com.homefolio.model.TransferIn
import com.homefolio.model.TransferOut
import com.homefolio.model.roundToPaisa
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

/**
 * Overview/dashboard derivations (Chavanni `analytics/overview.py` and
 * `portfolio_totals`/`day_change_summary` in `analytics/returns.py`),
 * as pure core functions the Summary screen can consume. Unknown stays
 * unknown: a holding with no price counts only as unpriced, invested
 * and gain cover exactly the priced holdings whose cost is known, and
 * no figure is zero-filled.
 */
data class PortfolioTotals(
    /** Every priced holding; null when holdings exist but none is priced. */
    val netWorth: BigDecimal?,
    /** Priced, known-cost holdings only; null when none qualifies but holdings exist. */
    val invested: BigDecimal?,
    val gain: BigDecimal?,
    /** Percent points (12.5 = +12.5%); null when gain/invested unknown or invested is zero. */
    val gainPercent: BigDecimal?,
    /** Priced holdings whose cost is unknown, and their market value. */
    val costUnknownCount: Int,
    val costUnknownValue: BigDecimal,
    val unpricedCount: Int,
    val holdingsCount: Int,
)

data class AllocationRow(
    val assetClass: AssetClass,
    /** Null when no holding in the row is priced. */
    val marketValue: BigDecimal?,
    /** Share of total priced value, percent points; null when unpriced/zero total. */
    val sharePercent: BigDecimal?,
    /** Priced known-cost holdings only; null when none qualifies. */
    val costBasis: BigDecimal?,
    val unrealisedGain: BigDecimal?,
    val gainPercent: BigDecimal?,
    /** Over holdings that have a day change; null when none does. */
    val dayChange: BigDecimal?,
    val costUnknownCount: Int,
    val costUnknownValue: BigDecimal?,
    val unpricedCount: Int,
)

data class OverviewHolding(
    val key: HoldingKey,
    val marketValue: BigDecimal,
    /** Percent points of total priced value. */
    val weightPercent: BigDecimal,
    val unrealisedGain: BigDecimal?,
    val gainPercent: BigDecimal?,
    val dayChange: DayChange?,
)

data class MonthlyCashflow(
    /** "2026-12" */
    val monthKey: String,
    /** "Dec 26" */
    val label: String,
    /** Money put in (buys, known-cost arrivals) — outside-family part only. */
    val inflow: BigDecimal,
    /** Money taken out (sales, dividends, interest). */
    val outflow: BigDecimal,
    val net: BigDecimal,
    /**
     * A transfer in this month could not be matched or valued, so its
     * amount is left out of inflow/outflow rather than guessed.
     */
    val unclear: Boolean = false,
)

data class MonthlyCashflows(
    val months: List<MonthlyCashflow>,
    /** Inflows left out anywhere in the window for unknown cost/date/currency. */
    val excludedUnknownCount: Int,
)

object Overview {

    /** Chavanni `period_start`: 1M/6M/1Y/5Y by days, FY/CY calendar, else all. */
    // Oracle period_start is case-sensitive: "1m" is unknown and
    // falls through to ALL. Callers pass the canonical uppercase codes.
    fun periodStart(period: String, today: LocalDate): LocalDate = when (period) {
        "1M" -> today.minusDays(30)
        "6M" -> today.minusDays(182)
        "1Y" -> today.minusDays(365)
        "5Y" -> today.minusDays(365L * 5)
        "FY" -> LocalDate.of(if (today.monthValue >= 4) today.year else today.year - 1, 4, 1)
        "CY" -> LocalDate.of(today.year, 1, 1)
        else -> LocalDate.of(2000, 1, 1)
    }


    /**
     * Chavanni `compute_holdings`: open lots grouped by instrument
     * across accounts/folios into ONE holding row. Units, market
     * value and day change sum; cost is known only when every part's
     * cost is known (one unknown folio makes the instrument's cost
     * unknown, never a known-only subtotal). An instrument whose
     * merged units are at/below [HELD_UNITS_MIN] is dust and drops
     * out. Per-account rows remain available from the unmerged
     * valuation for drill-down only; totals/allocation/top-N must
     * consume this merged form.
     */
    fun mergedByInstrument(
        valuation: PortfolioValuation,
        instruments: Map<UUID, Instrument> = emptyMap(),
    ): PortfolioValuation {
        val merged = valuation.valuedHoldings
            .groupBy { it.holding.key.instrumentId }
            .values.mapNotNull { parts ->
                val quantity = parts.fold(BigDecimal.ZERO) { a, v -> a + v.holding.quantity }
                if (quantity <= HELD_UNITS_MIN) return@mapNotNull null
                val knownQty = parts.fold(BigDecimal.ZERO) { a, v -> a + v.holding.knownCostQuantity }
                val unknownQty = parts.fold(BigDecimal.ZERO) { a, v -> a + v.holding.unknownCostQuantity }
                val investedKnown = parts.fold(BigDecimal.ZERO) { a, v -> a + v.holding.investedKnown }
                val totalInvested = if (unknownQty.signum() == 0) {
                    parts.mapNotNull { it.holding.totalInvested }
                        .fold(BigDecimal.ZERO, BigDecimal::add)
                } else {
                    null
                }
                val persons = parts.map { it.holding.key.personId }.distinct()
                val holding = Holding(
                    key = HoldingKey(
                        accountId = parts.first().holding.key.accountId,
                        instrumentId = parts.first().holding.key.instrumentId,
                        personId = persons.singleOrNull(),
                    ),
                    quantity = quantity,
                    investedKnown = investedKnown,
                    knownCostQuantity = knownQty,
                    unknownCostQuantity = unknownQty,
                    totalInvested = totalInvested,
                    avgCost = if (totalInvested != null && quantity.signum() > 0) {
                        totalInvested.divide(quantity, 8, RoundingMode.HALF_UP)
                    } else {
                        null
                    },
                    avgCostKnownPortion = if (knownQty.signum() > 0) {
                        investedKnown.divide(knownQty, 8, RoundingMode.HALF_UP)
                    } else {
                        null
                    },
                    lots = parts.flatMap { it.holding.lots },
                    quality = parts.fold(DataQuality.COMPLETE) { a, v -> a.merge(v.holding.quality) },
                )
                val marketValue = if (parts.all { it.marketValue != null }) {
                    parts.mapNotNull { it.marketValue }.fold(BigDecimal.ZERO, BigDecimal::add)
                } else {
                    null
                }
                val prices = parts.mapNotNull { it.pricePerUnit }.distinct()
                val dayParts = parts.filter { it.dayChange != null && it.marketValue != null }
                val dayChange = if (marketValue != null && dayParts.isNotEmpty()) {
                    val amount = dayParts.mapNotNull { it.dayChange?.amount }
                        .fold(BigDecimal.ZERO, BigDecimal::add)
                    val previous = dayParts.fold(BigDecimal.ZERO) { a, v ->
                        a + (v.marketValue!! - v.dayChange!!.amount)
                    }
                    DayChange(
                        amount,
                        if (previous.signum() <= 0) null
                        else amount.divide(previous, 8, RoundingMode.HALF_UP),
                    )
                } else {
                    null
                }
                var quality = parts.fold(DataQuality.COMPLETE) { a, v -> a.merge(v.quality) }
                if (marketValue == null) quality = quality.with(QualityReason.MISSING_PRICE)
                ValuedHolding(
                    holding = holding,
                    pricePerUnit = prices.singleOrNull(),
                    marketValue = marketValue,
                    unrealisedGain = if (marketValue != null && totalInvested != null) {
                        marketValue - totalInvested
                    } else {
                        null
                    },
                    dayChange = dayChange,
                    quality = quality,
                )
            }
            .sortedWith(
                compareBy({ it.holding.key.instrumentId.toString() }),
            )
        val contributors = merged.filter { it.dayChange != null && it.marketValue != null }
        return PortfolioValuation(
            valuedHoldings = merged,
            totalMarketValueKnown = merged.mapNotNull { it.marketValue }
                .fold(BigDecimal.ZERO, BigDecimal::add),
            missingPriceCount = merged.count { it.marketValue == null },
            totalUnrealisedGain = if (merged.all { it.unrealisedGain != null }) {
                merged.mapNotNull { it.unrealisedGain }.fold(BigDecimal.ZERO, BigDecimal::add)
            } else {
                null
            },
            dayChange = if (contributors.isEmpty()) {
                null
            } else {
                val amount = contributors.mapNotNull { it.dayChange?.amount }
                    .fold(BigDecimal.ZERO, BigDecimal::add)
                val previous = contributors.fold(BigDecimal.ZERO) { a, v ->
                    a + (v.marketValue!! - v.dayChange!!.amount)
                }
                DayChange(
                    amount,
                    if (previous.signum() <= 0) null
                    else amount.divide(previous, 8, RoundingMode.HALF_UP),
                )
            },
            assetMix = Analytics.assetMix(merged, instruments),
            quality = merged.fold(DataQuality.COMPLETE) { a, v -> a.merge(v.quality) },
        )
    }

    fun portfolioTotals(valuation: PortfolioValuation): PortfolioTotals {
        // Per-instrument first (compute_holdings), then totals over
        // those rows (portfolio_totals): counts are instruments.
        val merged = mergedByInstrument(valuation).valuedHoldings
        val valued = merged.filter { it.marketValue != null }
        val unpriced = merged.filter { it.marketValue == null }
        val netWorth = when {
            merged.isEmpty() -> BigDecimal.ZERO
            valued.isEmpty() -> null
            else -> valued.mapNotNull { it.marketValue }
                .fold(BigDecimal.ZERO, BigDecimal::add).roundToPaisa()
        }
        val costUnknown = valued.filter { it.holding.totalInvested == null }
        val eligible = valued.filter { it.holding.totalInvested != null }
        val invested = when {
            eligible.isNotEmpty() -> eligible.mapNotNull { it.holding.totalInvested }
                .fold(BigDecimal.ZERO, BigDecimal::add).roundToPaisa()
            merged.isEmpty() -> BigDecimal.ZERO
            else -> null
        }
        val gain = if (netWorth != null && invested != null && eligible.isNotEmpty()) {
            eligible.mapNotNull { it.unrealisedGain }
                .fold(BigDecimal.ZERO, BigDecimal::add).roundToPaisa()
        } else {
            null
        }
        val gainPercent = if (gain != null && invested != null && invested.signum() > 0) {
            gain.multiply(BigDecimal(100)).divide(invested, 4, RoundingMode.HALF_UP)
        } else {
            null
        }
        return PortfolioTotals(
            netWorth = netWorth,
            invested = invested,
            gain = gain,
            gainPercent = gainPercent,
            costUnknownCount = costUnknown.size,
            costUnknownValue = costUnknown.mapNotNull { it.marketValue }
                .fold(BigDecimal.ZERO, BigDecimal::add).roundToPaisa(),
            unpricedCount = unpriced.size,
            holdingsCount = merged.size,
        )
    }

    /**
     * Allocation rows by asset class. Rows add up to the headline
     * invested/gain: cost and gain cover only priced known-cost
     * holdings; the rest is reported per row as cost-unknown/unpriced.
     */
    fun allocationRows(
        valuation: PortfolioValuation,
        instruments: Map<UUID, Instrument> = emptyMap(),
    ): List<AllocationRow> {
        val merged = mergedByInstrument(valuation, instruments).valuedHoldings
        val totalValue = merged.mapNotNull { it.marketValue }
            .fold(BigDecimal.ZERO, BigDecimal::add)
        return merged
            .groupBy { instruments[it.holding.key.instrumentId]?.assetClass ?: AssetClass.OTHER }
            .map { (assetClass, rows) ->
                val priced = rows.filter { it.marketValue != null }
                val eligible = priced.filter { it.holding.totalInvested != null }
                val costUnknown = priced.filter { it.holding.totalInvested == null }
                val value = priced.mapNotNull { it.marketValue }
                    .fold(BigDecimal.ZERO, BigDecimal::add).roundToPaisa()
                val costBasis = if (eligible.isEmpty()) null else eligible
                    .mapNotNull { it.holding.totalInvested }
                    .fold(BigDecimal.ZERO, BigDecimal::add).roundToPaisa()
                val gain = if (eligible.isEmpty()) null else eligible
                    .mapNotNull { it.unrealisedGain }
                    .fold(BigDecimal.ZERO, BigDecimal::add).roundToPaisa()
                val dayRows = priced.filter { it.dayChange != null }
                AllocationRow(
                    assetClass = assetClass,
                    marketValue = if (priced.isEmpty()) null else value,
                    sharePercent = if (priced.isNotEmpty() && totalValue.signum() > 0) {
                        value.multiply(BigDecimal(100))
                            .divide(totalValue, 4, RoundingMode.HALF_UP)
                    } else {
                        null
                    },
                    costBasis = costBasis,
                    unrealisedGain = gain,
                    gainPercent = if (gain != null && costBasis != null &&
                        costBasis.signum() > 0
                    ) {
                        gain.multiply(BigDecimal(100))
                            .divide(costBasis, 4, RoundingMode.HALF_UP)
                    } else {
                        null
                    },
                    dayChange = if (dayRows.isEmpty()) null else dayRows
                        .mapNotNull { it.dayChange?.amount }
                        .fold(BigDecimal.ZERO, BigDecimal::add).roundToPaisa(),
                    costUnknownCount = costUnknown.size,
                    costUnknownValue = if (costUnknown.isEmpty()) null else costUnknown
                        .mapNotNull { it.marketValue }
                        .fold(BigDecimal.ZERO, BigDecimal::add).roundToPaisa(),
                    unpricedCount = rows.size - priced.size,
                )
            }
            .sortedWith(
                compareByDescending<AllocationRow> { it.marketValue ?: BigDecimal.ZERO }
                    .thenBy { it.assetClass.name },
            )
    }

    private fun overviewHoldings(valuation: PortfolioValuation): List<OverviewHolding> {
        val priced = mergedByInstrument(valuation).valuedHoldings
            .filter { it.marketValue != null && it.marketValue.signum() > 0 }
        val total = priced.mapNotNull { it.marketValue }
            .fold(BigDecimal.ZERO, BigDecimal::add)
        return priced.map { valued ->
            val invested = valued.holding.totalInvested
            OverviewHolding(
                key = valued.holding.key,
                marketValue = valued.marketValue!!,
                weightPercent = if (total.signum() > 0) {
                    valued.marketValue!!.multiply(BigDecimal(100))
                        .divide(total, 4, RoundingMode.HALF_UP)
                } else {
                    BigDecimal.ZERO
                },
                unrealisedGain = valued.unrealisedGain,
                gainPercent = if (valued.unrealisedGain != null && invested != null &&
                    invested.signum() > 0
                ) {
                    valued.unrealisedGain.multiply(BigDecimal(100))
                        .divide(invested, 4, RoundingMode.HALF_UP)
                } else {
                    null
                },
                dayChange = valued.dayChange,
            )
        }
    }

    /** Largest priced holdings first (Chavanni top 8). */
    fun topHoldings(valuation: PortfolioValuation, limit: Int = 8): List<OverviewHolding> =
        overviewHoldings(valuation)
            .sortedByDescending { it.marketValue }
            .take(limit)

    /** Best unrealised gain % first, positive only (Chavanni top 5). */
    fun topGainers(valuation: PortfolioValuation, limit: Int = 5): List<OverviewHolding> =
        overviewHoldings(valuation)
            .filter { it.gainPercent != null && it.gainPercent.signum() > 0 }
            .sortedByDescending { it.gainPercent }
            .take(limit)

    /** Worst unrealised gain % first, negative only (Chavanni top 5). */
    fun topLosers(valuation: PortfolioValuation, limit: Int = 5): List<OverviewHolding> =
        overviewHoldings(valuation)
            .filter { it.gainPercent != null && it.gainPercent.signum() < 0 }
            .sortedBy { it.gainPercent }
            .take(limit)

    /** Most recent effective events in scope, newest first (Chavanni top 12). */
    fun recentEvents(
        events: Collection<LedgerEvent>,
        scope: PanScope = PanScope.Family,
        limit: Int = 12,
    ): List<LedgerEvent> =
        effectiveEventsOf(events.filter { scope.includes(it.meta.personId) }, asOf = null)
            .sortedWith(
                compareByDescending<LedgerEvent> { it.meta.businessDate ?: LocalDate.MIN }
                    .thenByDescending { it.meta.recordedAt }
                    .thenBy { it.id.toString() },
            )
            .take(limit)

    /**
     * External money in vs out per calendar month for the last
     * [months] months ending at [today] (Chavanni 12M cashflow pace).
     * Internal own/family transfers add nothing; a partly-inside gift
     * counts only its outside part; an unmatched or unclear transfer
     * marks its month [MonthlyCashflow.unclear] and its amount is left
     * out (a transfer-out carries no amount in this model). Arrivals
     * with unknown cost or purchase date are not money put in.
     */
    fun monthlyCashflows(
        events: Collection<LedgerEvent>,
        scope: PanScope = PanScope.Family,
        today: LocalDate,
        months: Int = 12,
        personByAccount: Map<UUID, UUID> = emptyMap(),
    ): MonthlyCashflows {
        require(months > 0) { "months must be positive" }
        val scoped = events.filter { scope.includes(it.meta.personId) }
        val giftMatch = FamilyGifts.match(scoped, cutoff = today, personByAccount)
        val firstMonth = YearMonth.from(today).minusMonths((months - 1).toLong())
        val monthList = (0 until months).map { firstMonth.plusMonths(it.toLong()) }
        val inflow = monthList.associateWith { BigDecimal.ZERO }.toMutableMap()
        val outflow = monthList.associateWith { BigDecimal.ZERO }.toMutableMap()
        val unclear = mutableSetOf<YearMonth>()
        var excludedUnknown = 0

        fun inWindow(date: LocalDate?): Boolean =
            date == null || (YearMonth.from(date) in inflow && !date.isAfter(today))

        fun add(map: MutableMap<YearMonth, BigDecimal>, date: LocalDate, amount: BigDecimal) {
            val month = YearMonth.from(date)
            if (month in map && !date.isAfter(today)) {
                map[month] = map.getValue(month) + amount
            }
        }

        for (event in effectiveEventsOf(scoped, asOf = today)) {
            when (event) {
                is Buy -> {
                    val date = event.meta.businessDate
                    val cost = if (event.totalCost.isNonInr() || event.fees.isNonInr()) null
                    else event.resolvedTotalCost.inrAmountOrNull()
                    if (date == null || cost == null) { if (inWindow(date)) excludedUnknown++ }
                    else add(inflow, date, cost)
                }
                is OpeningLot, is TransferIn -> {
                    if (event is TransferIn && giftMatch.isFullyInside(event)) continue
                    val quantity = when (event) {
                        is OpeningLot -> event.quantity
                        is TransferIn -> event.quantity
                        else -> BigDecimal.ZERO
                    }
                    val totalCost = when (event) {
                        is OpeningLot -> event.totalCost
                        is TransferIn -> event.totalCost
                        else -> null
                    }
                    val resolved = when (event) {
                        is OpeningLot -> event.resolvedTotalCost
                        is TransferIn -> event.resolvedTotalCost
                        else -> null
                    }
                    val acquired = when (event) {
                        is OpeningLot -> event.acquiredDate
                        is TransferIn -> event.acquiredDate
                        else -> null
                    }
                    val cost = if (totalCost.isNonInr()) null else resolved.inrAmountOrNull()
                    if (acquired == null || cost == null) {
                        if (inWindow(acquired)) excludedUnknown++
                        if (event.id in giftMatch.unclearEventIds) {
                            event.meta.businessDate?.let { unclear += YearMonth.from(it) }
                        }
                    } else {
                        add(
                            inflow, acquired,
                            FamilyGifts.outsideAmount(
                                cost, giftMatch.insideUnitsOf(event.id), quantity,
                            ),
                        )
                    }
                }
                is TransferOut -> {
                    if (giftMatch.isFullyInside(event)) continue
                    // Units left the family (or may have): no amount is
                    // recorded, so the month is unclear, not zero.
                    event.meta.businessDate?.let { unclear += YearMonth.from(it) }
                        ?: excludedUnknown++
                }
                is Sell -> {
                    val date = event.meta.businessDate
                    val proceeds = if (event.totalProceeds.isNonInr() || event.fees.isNonInr()) {
                        null
                    } else {
                        event.resolvedProceeds.inrAmountOrNull()
                    }
                    if (date == null || proceeds == null) { if (inWindow(date)) excludedUnknown++ }
                    else add(outflow, date, proceeds)
                }
                is Dividend -> {
                    val date = event.meta.businessDate
                    val amount = event.amount.inrAmountOrNull()
                    if (date == null || amount == null) { if (inWindow(date)) excludedUnknown++ }
                    else add(outflow, date, amount)
                }
                is Interest -> {
                    val date = event.meta.businessDate
                    val amount = event.amount.inrAmountOrNull()
                    if (date == null || amount == null) { if (inWindow(date)) excludedUnknown++ }
                    else add(outflow, date, amount)
                }
                // Standalone fees are drag inside the portfolio, not a
                // monthly external flow (Chavanni monthly cashflows).
                is Fee -> Unit
                // Internal reinvestment: no external money in or out,
                // and an unknown cost/date is not an excluded flow.
                is DividendReinvest -> Unit
                else -> Unit
            }
        }

        val labelFormat = DateTimeFormatter.ofPattern("MMM yy", Locale.ENGLISH)
        return MonthlyCashflows(
            months = monthList.map { month ->
                val inAmount = inflow.getValue(month).roundToPaisa()
                val outAmount = outflow.getValue(month).roundToPaisa()
                MonthlyCashflow(
                    monthKey = month.toString(),
                    label = month.format(labelFormat),
                    inflow = inAmount,
                    outflow = outAmount,
                    net = (inAmount - outAmount).roundToPaisa(),
                    unclear = month in unclear,
                )
            },
            excludedUnknownCount = excludedUnknown,
        )
    }
}
