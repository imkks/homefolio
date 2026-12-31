package com.homefolio.app.data.mapper

import com.homefolio.ledger.Holding
import com.homefolio.ledger.RealizedGain
import com.homefolio.model.AssetClass as ModelAssetClass
import com.homefolio.model.BusinessDates
import com.homefolio.model.Instrument
import com.homefolio.tax.AssetClass as TaxAssetClass
import com.homefolio.tax.Fmv2018
import com.homefolio.tax.Fmv2018Source
import com.homefolio.tax.MfClassificationSource
import com.homefolio.tax.MfTaxClassifier
import com.homefolio.tax.OpenLot
import com.homefolio.tax.RealisedLot
import com.homefolio.tax.SgbTranche
import com.homefolio.tax.SgbTranches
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
 * Tax facts are populated, in order of trust:
 * 1. the user's per-holding [TaxOverride] (always wins),
 * 2. explicit fields on [TaxInstrumentInfo] (allocation percentages etc.),
 * 3. automatic answers: MF class from AMFI category / scheme name
 *    ([MfTaxClassifier], sale-date aware), 31-Jan-2018 FMV from the
 *    bundled exchange table ([Fmv2018], by ISIN), STT from instrument
 *    type (exchange/demat equity and equity-fund redemptions attract
 *    STT by law; off-market/gift cases are the user's override), and
 *    SGB issue/maturity flags from the tranche table ([SgbTranches]).
 * Anything still unknown stays null — in particular an equity fund's
 * 31-Jan-2018 NAV is not in the exchange table and stays unknown until
 * the user enters it. NPS/EPF/PPF/FD/cash gains are excluded unless
 * explicitly overridden — they are not taxed as capital gains here.
 */
data class TaxInstrumentInfo(
    val name: String,
    val isin: String? = null,
    val modelAssetClass: ModelAssetClass,
    val symbol: String? = null,
    val schemeCode: String? = null,
    val currency: String = "INR",
    /** AMFI category heading when known, e.g. "Equity Scheme - Large Cap Fund". */
    val amfiCategory: String? = null,
    /** The user's stored tax facts for this instrument; wins over automatic. */
    val override: TaxOverride? = null,
    /** Explicit tax class; wins over automatic classification. */
    val taxAssetClassOverride: TaxAssetClass? = null,
    val fundEquityPct: BigDecimal? = null,
    val fundDebtMoneyMarketPct: BigDecimal? = null,
    val fundOfFundsIntoSpecifiedPct: BigDecimal? = null,
    val fmv31Jan2018PerUnit: BigDecimal? = null,
    /** Null = work out from instrument type; never silently assumed beyond that rule. */
    val sttPaidOnAcquisition: Boolean? = null,
    val sttPaidOnTransfer: Boolean? = null,
    val sgbHeldFromOriginalIssue: Boolean? = null,
    val sgbRedeemedAtMaturity: Boolean? = null,
) {
    companion object {
        fun from(
            instrument: Instrument,
            amfiCategory: String? = null,
            override: TaxOverride? = null,
        ): TaxInstrumentInfo = TaxInstrumentInfo(
            name = instrument.name,
            isin = instrument.isin,
            modelAssetClass = instrument.assetClass,
            symbol = instrument.symbol,
            schemeCode = instrument.schemeCode,
            currency = instrument.currency,
            amfiCategory = amfiCategory,
            override = override,
        )
    }
}

/** Who decided the resolved tax class, for honest labelling in the UI. */
enum class TaxClassSource {
    USER,
    AMFI_CATEGORY,
    NAME_HEURISTIC,
    CONSERVATIVE_GUESS,
    INSTRUMENT_TYPE,
}

/** Tax facts for one instrument and one (hypothetical) sale, fully resolved. */
data class ResolvedTaxInfo(
    /** Null when the model class has no capital-gains mapping here. */
    val taxAssetClass: TaxAssetClass?,
    val classSource: TaxClassSource?,
    val classNote: String?,
    val fmv31Jan2018PerUnit: BigDecimal?,
    val fmvSource: Fmv2018Source?,
    val sttPaidOnAcquisition: Boolean?,
    val sttPaidOnTransfer: Boolean?,
    val sgbHeldFromOriginalIssue: Boolean?,
    val sgbRedeemedAtMaturity: Boolean?,
    val sgbTranche: SgbTranche?,
)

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
     * Default model -> tax class without name/category evidence, or null
     * when the class has no capital-gains mapping on this path. Mutual
     * funds are classified by [MfTaxClassifier] in [resolve]; this stays
     * as the conservative fallback for callers with no scheme name.
     */
    fun defaultTaxClass(model: ModelAssetClass): TaxAssetClass? = when (model) {
        ModelAssetClass.EQUITY -> TaxAssetClass.LISTED_EQUITY
        ModelAssetClass.MUTUAL_FUND -> TaxAssetClass.MF_OTHER
        ModelAssetClass.SGB -> TaxAssetClass.SOVEREIGN_GOLD_BOND
        ModelAssetClass.OTHER -> TaxAssetClass.OTHER_CAPITAL_ASSET
        ModelAssetClass.NPS, ModelAssetClass.EPF, ModelAssetClass.PPF,
        ModelAssetClass.FIXED_DEPOSIT, ModelAssetClass.CASH -> null
    }

    /**
     * Resolve class/FMV/STT/SGB facts for [info] for a sale on [saleDate]
     * of a lot acquired on [acquisitionDate] (null = unknown). The MF
     * class is sale-date aware because the specified-fund definition
     * changed on 1 Apr 2025.
     */
    fun resolve(
        info: TaxInstrumentInfo,
        saleDate: LocalDate,
        acquisitionDate: LocalDate? = null,
    ): ResolvedTaxInfo {
        val override = info.override
        var classSource: TaxClassSource? = null
        var classNote: String? = null
        val taxClass: TaxAssetClass? = when {
            override?.taxAssetClass != null -> {
                classSource = TaxClassSource.USER
                classNote = "Set by you on the holding page."
                override.taxAssetClass
            }
            info.taxAssetClassOverride != null -> {
                classSource = TaxClassSource.USER
                info.taxAssetClassOverride
            }
            info.modelAssetClass == ModelAssetClass.EQUITY &&
                (info.currency.uppercase() != "INR" ||
                    (info.isin != null && !info.isin.uppercase().startsWith("IN"))) -> {
                // 111A/112A need an Indian STT-paid sale; a foreign share
                // is an other capital asset (24 months, slab short-term).
                classSource = TaxClassSource.INSTRUMENT_TYPE
                classNote = "Foreign share: taxed as an other capital asset, " +
                    "not under the Indian equity special rates."
                TaxAssetClass.OTHER_CAPITAL_ASSET
            }
            info.modelAssetClass == ModelAssetClass.MUTUAL_FUND -> {
                val classified = MfTaxClassifier.classify(info.name, info.amfiCategory, saleDate)
                classSource = when (classified.source) {
                    MfClassificationSource.AMFI_CATEGORY -> TaxClassSource.AMFI_CATEGORY
                    MfClassificationSource.NAME_HEURISTIC -> TaxClassSource.NAME_HEURISTIC
                    MfClassificationSource.CONSERVATIVE_GUESS -> TaxClassSource.CONSERVATIVE_GUESS
                }
                classNote = classified.note
                classified.assetClass
            }
            else -> {
                classSource = TaxClassSource.INSTRUMENT_TYPE
                defaultTaxClass(info.modelAssetClass)
            }
        }

        // The bundled table is listed shares/equity units only; never
        // attach its value to a debt/gold/other instrument by ISIN.
        val tableFmv = if (taxClass in setOf(
                TaxAssetClass.LISTED_EQUITY,
                TaxAssetClass.EQUITY_MF,
                TaxAssetClass.BUSINESS_TRUST_LISTED,
            )
        ) {
            Fmv2018.lookup(info.isin)
        } else {
            null
        }
        val fmv = override?.fmv31Jan2018PerUnit ?: info.fmv31Jan2018PerUnit
            ?: tableFmv?.valuePerUnit
        val fmvSource = when {
            override?.fmv31Jan2018PerUnit != null -> Fmv2018Source.USER
            info.fmv31Jan2018PerUnit != null -> Fmv2018Source.USER
            else -> tableFmv?.source
        }

        // STT by instrument type: listed equity bought/sold on an exchange
        // or through demat, and equity-oriented fund units redeemed with
        // the AMC, attract STT by law. Off-market transfers, gifts and
        // IPO allotments can differ — that is what the override is for.
        val (autoSttAcq, autoSttTransfer) = when (taxClass) {
            TaxAssetClass.LISTED_EQUITY -> true to true
            TaxAssetClass.EQUITY_MF, TaxAssetClass.BUSINESS_TRUST_LISTED -> null to true
            else -> null to null
        }

        val tranche = if (taxClass == TaxAssetClass.SOVEREIGN_GOLD_BOND) {
            SgbTranches.lookup(info.isin, info.symbol)
        } else {
            null
        }

        return ResolvedTaxInfo(
            taxAssetClass = taxClass,
            classSource = classSource,
            classNote = classNote,
            fmv31Jan2018PerUnit = fmv,
            fmvSource = if (fmv != null) fmvSource else null,
            sttPaidOnAcquisition = override?.sttPaidOnAcquisition
                ?: info.sttPaidOnAcquisition ?: autoSttAcq,
            sttPaidOnTransfer = override?.sttPaidOnTransfer
                ?: info.sttPaidOnTransfer ?: autoSttTransfer,
            sgbHeldFromOriginalIssue = override?.sgbHeldFromOriginalIssue
                ?: info.sgbHeldFromOriginalIssue
                ?: tranche?.let { SgbTranches.heldFromOriginalIssue(it, acquisitionDate) },
            sgbRedeemedAtMaturity = override?.sgbRedeemedAtMaturity
                ?: info.sgbRedeemedAtMaturity
                ?: tranche?.let { SgbTranches.redeemedAtMaturity(it, saleDate) },
            sgbTranche = tranche,
        )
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
                val saleDate = gain.businessDate
                if (saleDate == null) {
                    exclude("Sale date unknown; tax year cannot be determined")
                    continue
                }
                val resolved = resolve(info, saleDate, consumption.acquiredDate)
                val taxClass = resolved.taxAssetClass
                if (taxClass == null) {
                    exclude(
                        "${info.modelAssetClass} has no capital-gains mapping; " +
                            "supply a tax class override if this is taxable here",
                    )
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
                    fmv31Jan2018PerUnit = resolved.fmv31Jan2018PerUnit,
                    sttPaidOnAcquisition = resolved.sttPaidOnAcquisition,
                    sttPaidOnTransfer = resolved.sttPaidOnTransfer,
                    // A user/explicit class wins: allocation percentages
                    // must not re-derive a different class in core:tax.
                    fundEquityPct = info.fundEquityPct.takeIf {
                        info.override?.taxAssetClass == null &&
                            info.taxAssetClassOverride == null
                    },
                    fundDebtMoneyMarketPct = info.fundDebtMoneyMarketPct.takeIf {
                        info.override?.taxAssetClass == null &&
                            info.taxAssetClassOverride == null
                    },
                    fundOfFundsIntoSpecifiedPct = info.fundOfFundsIntoSpecifiedPct.takeIf {
                        info.override?.taxAssetClass == null &&
                            info.taxAssetClassOverride == null
                    },
                    sgbHeldFromOriginalIssue = resolved.sgbHeldFromOriginalIssue,
                    sgbRedeemedAtMaturity = resolved.sgbRedeemedAtMaturity,
                    mfClassGuessed = resolved.classSource ==
                        TaxClassSource.CONSERVATIVE_GUESS ||
                        resolved.classSource == TaxClassSource.NAME_HEURISTIC,
                    splitDate = consumption.splitDate,
                )
            }
        }
        return TaxMappingResult(lots, excluded)
    }

    /**
     * Open FIFO lots -> tax [OpenLot]s for harvesting analysis, as if sold
     * on [asOf] (the MF class and SGB flags are resolved for that date).
     * Lots with no usable price or no tax mapping are skipped and counted
     * in the returned pair's second component; unknown cost/date stay null.
     */
    fun mapOpenLots(
        holdings: List<Holding>,
        pricePerUnit: (UUID) -> BigDecimal?,
        instrumentInfo: (UUID) -> TaxInstrumentInfo?,
        asOf: LocalDate = BusinessDates.today(),
    ): Pair<List<OpenLot>, Int> {
        val lots = mutableListOf<OpenLot>()
        var skipped = 0
        for (holding in holdings) {
            val info = instrumentInfo(holding.key.instrumentId)
            val price = pricePerUnit(holding.key.instrumentId)
            if (info == null || price == null) {
                skipped += holding.lots.size
                continue
            }
            for (lot in holding.lots) {
                val resolved = resolve(info, asOf, lot.acquiredDate)
                val taxClass = resolved.taxAssetClass
                if (taxClass == null) {
                    skipped++
                    continue
                }
                lots += OpenLot(
                    id = lot.sourceEventId.toString(),
                    assetClass = taxClass,
                    name = info.name,
                    isin = info.isin,
                    quantity = lot.quantityRemaining,
                    acquisitionDate = lot.acquiredDate,
                    costTotal = lot.totalCostRemaining,
                    currentValueTotal = lot.quantityRemaining * price,
                    fmv31Jan2018PerUnit = resolved.fmv31Jan2018PerUnit,
                    sttPaidOnAcquisition = resolved.sttPaidOnAcquisition,
                    // Hypothetical sale: STT would be paid on an exchange /
                    // AMC redemption for equity classes; override wins.
                    sttPaidOnTransfer = resolved.sttPaidOnTransfer,
                    fundEquityPct = info.fundEquityPct.takeIf {
                        info.override?.taxAssetClass == null &&
                            info.taxAssetClassOverride == null
                    },
                    fundDebtMoneyMarketPct = info.fundDebtMoneyMarketPct.takeIf {
                        info.override?.taxAssetClass == null &&
                            info.taxAssetClassOverride == null
                    },
                    fundOfFundsIntoSpecifiedPct = info.fundOfFundsIntoSpecifiedPct.takeIf {
                        info.override?.taxAssetClass == null &&
                            info.taxAssetClassOverride == null
                    },
                    sgbHeldFromOriginalIssue = resolved.sgbHeldFromOriginalIssue,
                    sgbRedeemedAtMaturity = resolved.sgbRedeemedAtMaturity,
                    mfClassGuessed = resolved.classSource ==
                        TaxClassSource.CONSERVATIVE_GUESS ||
                        resolved.classSource == TaxClassSource.NAME_HEURISTIC,
                    splitDate = lot.splitDate,
                )
            }
        }
        return lots to skipped
    }
}
