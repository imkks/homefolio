package com.homefolio.ledger

import com.homefolio.model.AssetClass
import com.homefolio.model.DataQuality
import com.homefolio.model.Instrument
import com.homefolio.model.QualityReason
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.util.UUID

/** A price snapshot supplied by feeds. Null previous price = day change unknown. */
data class PriceQuote(
    val instrumentId: UUID,
    val pricePerUnit: BigDecimal,
    val previousPricePerUnit: BigDecimal? = null,
    val asOfDate: LocalDate? = null,
    /** Date of [previousPricePerUnit] (distinct earlier NAV / prev close). */
    val previousAsOfDate: LocalDate? = null,
    /** Latest price older than the stale window: label it, don't
     * present it as today's. */
    val isStale: Boolean = false,
)

data class DayChange(
    val amount: BigDecimal,
    /** Fraction (0.01 = 1%); null when previous value is zero/unknown. */
    val percent: BigDecimal?,
)

fun dayChange(currentValue: BigDecimal, previousValue: BigDecimal): DayChange {
    // Chavanni day_chg = (price - prev_price) * units, unrounded;
    // rounding is presentation-only, so sums stay exact here.
    val exact = currentValue - previousValue
    val percent = if (previousValue.signum() <= 0) null
    else exact.divide(previousValue, 8, RoundingMode.HALF_UP)
    return DayChange(exact, percent)
}

data class ValuedHolding(
    val holding: Holding,
    val pricePerUnit: BigDecimal?,
    /** Null when price is missing — never valued at cost or zero. */
    val marketValue: BigDecimal?,
    /** Null when market value or full cost basis is unknown. */
    val unrealisedGain: BigDecimal?,
    val dayChange: DayChange?,
    val quality: DataQuality,
)

data class AssetMixEntry(
    val assetClass: AssetClass,
    val marketValue: BigDecimal,
    /** Share of total known market value, percent 0..100. */
    val sharePercent: BigDecimal,
)

data class PortfolioValuation(
    val valuedHoldings: List<ValuedHolding>,
    /** Sum over holdings with a price. See [missingPriceCount]. */
    val totalMarketValueKnown: BigDecimal,
    val missingPriceCount: Int,
    /** Null when any holding has unknown cost or missing price. */
    val totalUnrealisedGain: BigDecimal?,
    /**
     * Over exactly the holdings that have a previous price (Chavanni
     * day-change summary): the percent denominator is those holdings'
     * previous value only, so unpriced / one-NAV holdings neither hide
     * nor dilute a known day change. Null when none contribute.
     */
    val dayChange: DayChange?,
    val assetMix: List<AssetMixEntry>,
    val quality: DataQuality,
)

object Analytics {

    fun valueHoldings(
        holdings: List<Holding>,
        prices: Map<UUID, PriceQuote>,
        instruments: Map<UUID, Instrument> = emptyMap(),
    ): PortfolioValuation {
        val valued = holdings.map { holding ->
            // A non-positive price is missing data, not a valuation
            // (same rule as DatedPrice): never a zero/negative market
            // value, never a crash on a corrupt feed row.
            val quote = prices[holding.key.instrumentId]
                ?.takeIf { it.pricePerUnit.signum() > 0 }
            var quality = holding.quality
            if (quote == null) quality = quality.with(QualityReason.MISSING_PRICE)
            val marketValue = quote?.let { holding.quantity * it.pricePerUnit }
            val unrealised = if (marketValue != null && holding.totalInvested != null)
                marketValue - holding.totalInvested else null
            val previousPrice = quote?.previousPricePerUnit
                ?.takeIf { it.signum() > 0 }
            // (price - prev) * units exactly; denominator is the
            // contributors' previous value only (day_change_summary).
            val change = if (previousPrice != null && quote != null) {
                dayChange(
                    holding.quantity * quote.pricePerUnit,
                    holding.quantity * previousPrice,
                )
            } else null
            ValuedHolding(holding, quote?.pricePerUnit, marketValue, unrealised, change, quality)
        }

        val totalKnown = valued.mapNotNull { it.marketValue }
            .fold(BigDecimal.ZERO, BigDecimal::add)
        val missing = valued.count { it.marketValue == null }
        val totalUnrealised = if (valued.all { it.unrealisedGain != null })
            valued.mapNotNull { it.unrealisedGain }.fold(BigDecimal.ZERO, BigDecimal::add)
        else null
        val contributors = valued.filter { it.dayChange != null && it.marketValue != null }
        val totalDayChange = if (contributors.isNotEmpty()) {
            val amount = contributors.mapNotNull { it.dayChange?.amount }
                .fold(BigDecimal.ZERO, BigDecimal::add)
            val previous = contributors.fold(BigDecimal.ZERO) { acc, v ->
                acc + (v.marketValue!! - v.dayChange!!.amount)
            }
            DayChange(amount, if (previous.signum() <= 0) null
                else amount.divide(previous, 8, RoundingMode.HALF_UP))
        } else null

        var quality = valued.fold(DataQuality.COMPLETE) { acc, v -> acc.merge(v.quality) }
        if (missing > 0) quality = quality.with(QualityReason.MISSING_PRICE)

        return PortfolioValuation(
            valuedHoldings = valued,
            totalMarketValueKnown = totalKnown,
            missingPriceCount = missing,
            totalUnrealisedGain = totalUnrealised,
            dayChange = totalDayChange,
            assetMix = assetMix(valued, instruments),
            quality = quality,
        )
    }

    /**
     * Asset mix over known market values. Holdings whose instrument is absent
     * from [instruments] bucket as [AssetClass.OTHER]. Sorted descending;
     * shares sum to ~100 (paisa/percent rounding).
     */
    fun assetMix(
        valuedHoldings: List<ValuedHolding>,
        instruments: Map<UUID, Instrument>,
    ): List<AssetMixEntry> {
        val byClass = valuedHoldings
            .filter { it.marketValue != null && it.marketValue.signum() > 0 }
            .groupBy { instruments[it.holding.key.instrumentId]?.assetClass ?: AssetClass.OTHER }
            .mapValues { (_, list) ->
                list.mapNotNull { it.marketValue }.fold(BigDecimal.ZERO, BigDecimal::add)
            }
        val total = byClass.values.fold(BigDecimal.ZERO, BigDecimal::add)
        if (total.signum() == 0) return emptyList()
        return byClass.entries
            .map { (assetClass, value) ->
                AssetMixEntry(
                    assetClass, value,
                    value.multiply(BigDecimal(100)).divide(total, 4, RoundingMode.HALF_UP),
                )
            }
            .sortedByDescending { it.marketValue }
    }
}
