package com.homefolio.app.data.mapper

import com.homefolio.ledger.Holding
import com.homefolio.ledger.RealizedGain
import com.homefolio.model.AssetClass as ModelAssetClass
import com.homefolio.model.Instrument
import com.homefolio.tax.AssetClass as TaxAssetClass
import com.homefolio.tax.OpenLot
import com.homefolio.tax.RealisedLot
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

/**
 * core:ledger realised gains -> core:tax DTOs.
 *
 * core:tax deliberately owns its input DTOs and does not depend on
 * core:model/core:ledger (see core/tax/build.gradle.kts); this adapter is
 * the documented integration point. One ledger [RealizedGain] becomes one
 * tax [RealisedLot] per FIFO lot consumption, because tax classification
 * (term, grandfathering, section) is per acquisition lot, not per sell.
 *
 * Unknowns are preserved: a consumption with unknown cost basis maps to
 * `costTotal = null` and unknown acquisition date to
 * `acquisitionDate = null`; core:tax then classifies the gain as unknown
 * and excludes it from totals. Rows that cannot be represented at all
 * (unknown sale date or unknown proceeds — both non-null in the tax DTO,
 * or an asset class with no capital-gains treatment) are returned in
 * [TaxMappingResult.excluded] with a reason, never zero-filled or dropped
 * silently.
 *
 * Asset-class mapping is conservative: a mutual fund maps to
 * [TaxAssetClass.MF_OTHER] unless the caller supplies the fund's equity /
 * debt allocation or an explicit tax class, because equity-oriented vs
 * specified-MF treatment cannot be guessed from the instrument name.
 * NPS/EPF/PPF/FD/cash gains are excluded unless explicitly overridden —
 * they are not taxed as capital gains on this path.
 */
data class TaxInstrumentInfo(
    val name: String,
    val isin: String? = null,
    val modelAssetClass: ModelAssetClass,
    /** Explicit tax class; wins over [LedgerTaxMapper.defaultTaxClass]. */
    val taxAssetClassOverride: TaxAssetClass? = null,
    val fundEquityPct: BigDecimal? = null,
    val fundDebtMoneyMarketPct: BigDecimal? = null,
    val fundOfFundsIntoSpecifiedPct: BigDecimal? = null,
    val fmv31Jan2018PerUnit: BigDecimal? = null,
    /** Null = unknown; never assumed paid. */
    val sttPaidOnAcquisition: Boolean? = null,
    val sttPaidOnTransfer: Boolean? = null,
    val sgbHeldFromOriginalIssue: Boolean? = null,
    val sgbRedeemedAtMaturity: Boolean? = null,
) {
    companion object {
        fun from(instrument: Instrument): TaxInstrumentInfo = TaxInstrumentInfo(
            name = instrument.name,
            isin = instrument.isin,
            modelAssetClass = instrument.assetClass,
        )
    }
}

data class ExcludedTaxLot(
    val sellEventId: UUID,
    val instrumentId: UUID,
    val quantity: BigDecimal,
    val reason: String,
)

data class TaxMappingResult(
    val lots: List<RealisedLot>,
    val excluded: List<ExcludedTaxLot>,
)

object LedgerTaxMapper {

    /**
     * Default model -> tax class, or null when the class has no
     * capital-gains mapping on this path (caller must override or accept
     * exclusion). Mutual funds default to the residual MF_OTHER.
     */
    fun defaultTaxClass(model: ModelAssetClass): TaxAssetClass? = when (model) {
        ModelAssetClass.EQUITY -> TaxAssetClass.LISTED_EQUITY
        ModelAssetClass.MUTUAL_FUND -> TaxAssetClass.MF_OTHER
        ModelAssetClass.SGB -> TaxAssetClass.SOVEREIGN_GOLD_BOND
        ModelAssetClass.OTHER -> TaxAssetClass.OTHER_CAPITAL_ASSET
        ModelAssetClass.NPS, ModelAssetClass.EPF, ModelAssetClass.PPF,
        ModelAssetClass.FIXED_DEPOSIT, ModelAssetClass.CASH -> null
    }

    fun mapRealizedGains(
        gains: List<RealizedGain>,
        instrumentInfo: (UUID) -> TaxInstrumentInfo?,
    ): TaxMappingResult {
        val lots = mutableListOf<RealisedLot>()
        val excluded = mutableListOf<ExcludedTaxLot>()

        for (gain in gains) {
            val info = instrumentInfo(gain.key.instrumentId)
            for ((index, consumption) in gain.consumptions.withIndex()) {
                fun exclude(reason: String) {
                    excluded += ExcludedTaxLot(
                        sellEventId = gain.sellEventId,
                        instrumentId = gain.key.instrumentId,
                        quantity = consumption.quantity,
                        reason = reason,
                    )
                }
                if (info == null) {
                    exclude("Instrument metadata unknown; tax class cannot be determined")
                    continue
                }
                val taxClass = info.taxAssetClassOverride
                    ?: defaultTaxClass(info.modelAssetClass)
                if (taxClass == null) {
                    exclude(
                        "${info.modelAssetClass} has no capital-gains mapping; " +
                            "supply a tax class override if this is taxable here",
                    )
                    continue
                }
                val saleDate = gain.businessDate
                if (saleDate == null) {
                    exclude("Sale date unknown; tax year cannot be determined")
                    continue
                }
                val proceeds = consumption.proceedsAllocated
                if (proceeds == null) {
                    exclude("Sale proceeds unknown for this lot")
                    continue
                }
                lots += RealisedLot(
                    id = "${gain.sellEventId}:$index:" +
                        (consumption.lotSourceEventId?.toString() ?: "unknown-lot"),
                    assetClass = taxClass,
                    name = info.name,
                    isin = info.isin,
                    quantity = consumption.quantity,
                    acquisitionDate = consumption.acquiredDate, // null preserved
                    costTotal = consumption.costBasis, // null preserved, never 0
                    saleDate = saleDate,
                    saleConsiderationTotal = proceeds,
                    // Ledger proceeds are already net of sell fees; adding
                    // transfer expenses again would double-count. STT is
                    // never deductible and is not included anywhere here.
                    transferExpenses = BigDecimal.ZERO,
                    fmv31Jan2018PerUnit = info.fmv31Jan2018PerUnit,
                    sttPaidOnAcquisition = info.sttPaidOnAcquisition,
                    sttPaidOnTransfer = info.sttPaidOnTransfer,
                    fundEquityPct = info.fundEquityPct,
                    fundDebtMoneyMarketPct = info.fundDebtMoneyMarketPct,
                    fundOfFundsIntoSpecifiedPct = info.fundOfFundsIntoSpecifiedPct,
                    sgbHeldFromOriginalIssue = info.sgbHeldFromOriginalIssue,
                    sgbRedeemedAtMaturity = info.sgbRedeemedAtMaturity,
                )
            }
        }
        return TaxMappingResult(lots, excluded)
    }

    /**
     * Open FIFO lots -> tax [OpenLot]s for harvesting analysis. Lots with
     * no usable price or no tax mapping are skipped and counted in the
     * returned pair's second component; unknown cost/date stay null.
     */
    fun mapOpenLots(
        holdings: List<Holding>,
        pricePerUnit: (UUID) -> BigDecimal?,
        instrumentInfo: (UUID) -> TaxInstrumentInfo?,
    ): Pair<List<OpenLot>, Int> {
        val lots = mutableListOf<OpenLot>()
        var skipped = 0
        for (holding in holdings) {
            val info = instrumentInfo(holding.key.instrumentId)
            val taxClass = info?.let {
                it.taxAssetClassOverride ?: defaultTaxClass(it.modelAssetClass)
            }
            val price = pricePerUnit(holding.key.instrumentId)
            if (info == null || taxClass == null || price == null) {
                skipped += holding.lots.size
                continue
            }
            for (lot in holding.lots) {
                lots += OpenLot(
                    id = lot.sourceEventId.toString(),
                    assetClass = taxClass,
                    name = info.name,
                    isin = info.isin,
                    quantity = lot.quantityRemaining,
                    acquisitionDate = lot.acquiredDate,
                    costTotal = lot.totalCostRemaining,
                    currentValueTotal = lot.quantityRemaining * price,
                    fmv31Jan2018PerUnit = info.fmv31Jan2018PerUnit,
                    sttPaidOnAcquisition = info.sttPaidOnAcquisition,
                    sttPaidOnTransfer = info.sttPaidOnTransfer,
                    fundEquityPct = info.fundEquityPct,
                    fundDebtMoneyMarketPct = info.fundDebtMoneyMarketPct,
                    fundOfFundsIntoSpecifiedPct = info.fundOfFundsIntoSpecifiedPct,
                )
            }
        }
        return lots to skipped
    }

    /** Convenience: gains in one financial year (1 Apr – 31 Mar, IST dates). */
    fun inFinancialYear(gains: List<RealizedGain>, fyStart: LocalDate): List<RealizedGain> {
        val fyEnd = fyStart.plusYears(1).minusDays(1)
        return gains.filter { gain ->
            val date = gain.businessDate
            date != null && !date.isBefore(fyStart) && !date.isAfter(fyEnd)
        }
    }
}
