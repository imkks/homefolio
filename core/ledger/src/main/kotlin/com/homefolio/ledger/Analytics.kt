package com.homefolio.ledger

import com.homefolio.model.AssetClass
import com.homefolio.model.DataQuality
import com.homefolio.model.Instrument
import com.homefolio.model.QualityReason
import com.homefolio.model.roundToPaisa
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
)

data class DayChange(
    val amount: BigDecimal,
    /** Fraction (0.01 = 1%); null when previous value is zero/unknown. */
    val percent: BigDecimal?,
)

fun dayChange(currentValue: BigDecimal, previousValue: BigDecimal): DayChange {
    val amount = (currentValue - previousValue).roundToPaisa()
    val percent = if (previousValue.signum() == 0) null
    else amount.divide(previousValue.abs(), 8, RoundingMode.HALF_UP)
    return DayChange(amount, percent)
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
    /** Null when any priced holding lacks a previous price. */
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
            val quote = prices[holding.key.instrumentId]
            var quality = holding.quality
            if (quote == null) quality = quality.with(QualityReason.MISSING_PRICE)
            val marketValue = quote?.let { (holding.quantity * it.pricePerUnit).roundToPaisa() }
            val unrealised = if (marketValue != null && holding.totalInvested != null)
                (marketValue - holding.totalInvested).roundToPaisa() else null
            val change = if (quote?.previousPricePerUnit != null && marketValue != null) {
                dayChange(marketValue, (holding.quantity * quote.previousPricePerUnit).roundToPaisa())
            } else null
            ValuedHolding(holding, quote?.pricePerUnit, marketValue, unrealised, change, quality)
        }

        val totalKnown = valued.mapNotNull { it.marketValue }
            .fold(BigDecimal.ZERO, BigDecimal::add).roundToPaisa()
        val missing = valued.count { it.marketValue == null }
        val totalUnrealised = if (valued.all { it.unrealisedGain != null })
            valued.mapNotNull { it.unrealisedGain }.fold(BigDecimal.ZERO, BigDecimal::add).roundToPaisa()
        else null
        val totalDayChange = if (valued.isNotEmpty() && valued.all { it.dayChange != null }) {
            val amount = valued.mapNotNull { it.dayChange?.amount }
                .fold(BigDecimal.ZERO, BigDecimal::add).roundToPaisa()
            val previous = totalKnown - amount
            DayChange(amount, if (previous.signum() == 0) null
                else amount.divide(previous.abs(), 8, RoundingMode.HALF_UP))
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
            .filter { it.marketValue != null }
            .groupBy { instruments[it.holding.key.instrumentId]?.assetClass ?: AssetClass.OTHER }
            .mapValues { (_, list) ->
                list.mapNotNull { it.marketValue }.fold(BigDecimal.ZERO, BigDecimal::add).roundToPaisa()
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
