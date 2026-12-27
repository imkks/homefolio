package com.homefolio.tax

import java.math.BigDecimal
import java.time.LocalDate

enum class FundTaxKind { EQUITY_ORIENTED, SPECIFIED, RESIDUAL, UNKNOWN }

/**
 * Grandfathered cost for s.112A assets acquired before 1 Feb 2018
 * (old s.55(2)(ac)): higher of actual cost and lower of (FMV on
 * 31 Jan 2018, sale consideration). Grandfathering therefore never
 * creates a loss by itself, but a real loss below actual cost remains.
 */
object Grandfathering {
    fun effectiveCost(
        actualCostTotal: BigDecimal,
        totalFmv31Jan2018: BigDecimal,
        saleConsiderationTotal: BigDecimal,
    ): BigDecimal = maxOf(actualCostTotal, minOf(totalFmv31Jan2018, saleConsiderationTotal))

    /** Per-unit form, e.g. cost 30, FMV 50, sale 70 -> 50. */
    fun effectiveCostPerUnit(
        actualCostPerUnit: BigDecimal,
        fmv31Jan2018PerUnit: BigDecimal,
        salePricePerUnit: BigDecimal,
    ): BigDecimal = effectiveCost(actualCostPerUnit, fmv31Jan2018PerUnit, salePricePerUnit)

    fun appliesTo(acquisitionDate: LocalDate?): Boolean =
        acquisitionDate != null && acquisitionDate.isBefore(TaxRulesCatalog.GRANDFATHERING_ACQUIRED_BEFORE)
}

object GainsClassifier {

    private val EQUITY_112A_CLASSES = setOf(
        AssetClass.LISTED_EQUITY, AssetClass.EQUITY_MF, AssetClass.BUSINESS_TRUST_LISTED,
    )
    private val MF_CLASSES = setOf(AssetClass.EQUITY_MF, AssetClass.DEBT_MF_SPECIFIED, AssetClass.MF_OTHER)

    /**
     * Derive a fund's tax kind from allocation percentages under the
     * definition in force for the transfer date. Returns UNKNOWN when the
     * percentages needed for the applicable test are missing.
     */
    fun fundTaxKind(
        rules: TaxRules,
        fundEquityPct: BigDecimal?,
        fundDebtMoneyMarketPct: BigDecimal?,
        fundOfFundsIntoSpecifiedPct: BigDecimal? = null,
    ): FundTaxKind {
        if (fundEquityPct != null && fundEquityPct >= rules.equityOrientedMinEquityPct) {
            return FundTaxKind.EQUITY_ORIENTED
        }
        return when (rules.specifiedMfDefinition) {
            SpecifiedMfDefinition.EQUITY_NOT_MORE_THAN_35_PCT -> when {
                fundEquityPct != null && fundEquityPct <= BigDecimal("35") ->
                    FundTaxKind.SPECIFIED
                fundEquityPct != null -> FundTaxKind.RESIDUAL
                // Debt/money-market above 65% leaves at most 35% for
                // domestic equity shares, so the old test is met too.
                fundDebtMoneyMarketPct != null &&
                    fundDebtMoneyMarketPct > BigDecimal("65") -> FundTaxKind.SPECIFIED
                else -> FundTaxKind.UNKNOWN
            }
            SpecifiedMfDefinition.DEBT_MORE_THAN_65_PCT -> when {
                fundDebtMoneyMarketPct != null && fundDebtMoneyMarketPct > BigDecimal("65") ->
                    FundTaxKind.SPECIFIED
                fundOfFundsIntoSpecifiedPct != null &&
                    fundOfFundsIntoSpecifiedPct >= BigDecimal("65") -> FundTaxKind.SPECIFIED
                // Known not specified: debt share itself is at most 65%,
                // or equity above 35% leaves at most 65% for debt. A
                // missing debt share with low/unknown equity could still
                // be a specified fund, so that stays UNKNOWN, never a
                // residual guess that would understate tax.
                fundDebtMoneyMarketPct != null -> FundTaxKind.RESIDUAL
                fundEquityPct != null && fundEquityPct > BigDecimal("35") ->
                    FundTaxKind.RESIDUAL
                else -> FundTaxKind.UNKNOWN
            }
        }
    }

    /** Long-term iff held for *more than* [thresholdMonths] (exactly 12/24 months is short). */
    fun isLongTerm(acquisitionDate: LocalDate, saleDate: LocalDate, thresholdMonths: Long): Boolean =
        saleDate.isAfter(acquisitionDate.plusMonths(thresholdMonths))

    /** First date on which a sale would be long-term. */
    fun longTermFrom(acquisitionDate: LocalDate, thresholdMonths: Long): LocalDate =
        acquisitionDate.plusMonths(thresholdMonths).plusDays(1)

    fun classify(lot: RealisedLot): ClassifiedGain {
        val rules = TaxRulesCatalog.forTransferDate(lot.saleDate)
        val warnings = mutableListOf<String>()

        // Resolve mutual-fund kind from percentages when supplied; they
        // override a generic MF_OTHER label, and contradicting labels warn.
        var assetClass = lot.assetClass
        if (assetClass in MF_CLASSES &&
            (lot.fundEquityPct != null || lot.fundDebtMoneyMarketPct != null ||
                lot.fundOfFundsIntoSpecifiedPct != null)
        ) {
            when (fundTaxKind(rules, lot.fundEquityPct, lot.fundDebtMoneyMarketPct,
                lot.fundOfFundsIntoSpecifiedPct)) {
                FundTaxKind.EQUITY_ORIENTED -> assetClass = AssetClass.EQUITY_MF
                FundTaxKind.SPECIFIED -> assetClass = AssetClass.DEBT_MF_SPECIFIED
                FundTaxKind.RESIDUAL -> assetClass = AssetClass.MF_OTHER
                FundTaxKind.UNKNOWN -> warnings += "Fund allocation unknown; trusting supplied asset class."
            }
            if (assetClass != lot.assetClass) {
                warnings += "Fund kind derived from allocation percentages (${lot.assetClass} -> $assetClass) " +
                    "under the definition in force on ${lot.saleDate}."
            }
        }

        val threshold = rules.thresholdMonths(assetClass)

        fun result(
            term: Term, rateKind: RateKind, section: SectionKind, rate: BigDecimal?,
            gain: BigDecimal?, effectiveCost: BigDecimal?,
            grandfathered: Boolean = false, eligible112A: Boolean = false,
        ) = ClassifiedGain(
            lot = lot, term = term, rateKind = rateKind, sectionKind = section,
            sectionLabel = TaxRulesCatalog.sectionLabel(section, lot.saleDate),
            specialRate = rate, gain = gain, effectiveCost = effectiveCost,
            grandfatheringApplied = grandfathered, eligible112A = eligible112A,
            longTermThresholdMonths = threshold, warnings = warnings.toList(),
        )

        // SGB redemption exemption (old s.47(viic) / 2025 Act s.70(1)(x),
        // Chavanni reading): for a redemption before 1 Apr 2026 only the
        // 2015-I tranche (the 2015 Scheme the old text names) is exempt,
        // with no holding condition; later/unknown series are taxable
        // and not verified. From 1 Apr 2026 exemption needs both holding
        // from original issue and redemption at maturity, explicitly
        // true. An exchange sale is always a taxable transfer.
        if (assetClass == AssetClass.SOVEREIGN_GOLD_BOND) {
            val exempt = if (lot.saleDate.isBefore(LocalDate.of(2026, 4, 1))) {
                lot.isin?.trim()?.uppercase() == SgbTranches.all.first().isin &&
                    lot.sgbRedeemedAtMaturity != false
            } else {
                lot.sgbRedeemedAtMaturity == true && lot.sgbHeldFromOriginalIssue == true
            }
            if (exempt) {
                val gain = lot.costTotal?.let { lot.saleConsiderationTotal - it - lot.transferExpenses }
                return result(Term.EXEMPT_REDEMPTION, RateKind.EXEMPT, SectionKind.EXEMPT,
                    null, gain, lot.costTotal)
            }
            if (lot.sgbRedeemedAtMaturity == false &&
                lot.isin?.trim()?.uppercase() == SgbTranches.all.first().isin &&
                lot.saleDate.isBefore(LocalDate.of(2026, 4, 1))
            ) {
                warnings += "2015-I SGB sold before maturity: an early redemption " +
                    "before 1 Apr 2026 may be exempt, an exchange sale is taxable. " +
                    "Set the maturity-redemption flag if this was a redemption."
            } else if (lot.sgbRedeemedAtMaturity != false) {
                warnings += if (lot.saleDate.isBefore(LocalDate.of(2026, 4, 1))) {
                    "SGB redemption before 1 Apr 2026: only the 2015-I series is " +
                        "confirmed exempt; this series is treated as taxable (not verified)."
                } else {
                    "SGB exemption needs holding from original issue to maturity; " +
                        "treated as a normal transfer — verify."
                }
            }
        }

        if (lot.acquisitionDate == null) {
            warnings += "Acquisition date unknown (null): term and gain cannot be determined; never assumed."
            return result(Term.UNKNOWN, RateKind.UNKNOWN, SectionKind.UNKNOWN, null, null, null)
        }
        if (lot.saleDate.isBefore(lot.acquisitionDate)) {
            // Impossible lot: never let a fabricated term/gain into totals.
            warnings += "Sale date is before acquisition date; term and gain cannot " +
                "be determined — check source data."
            return result(Term.UNKNOWN, RateKind.UNKNOWN, SectionKind.UNKNOWN, null, null, null)
        }

        val longTerm = isLongTerm(lot.acquisitionDate, lot.saleDate, threshold)

        // Specified MF acquired on/after 1 Apr 2023: deemed short-term, slab,
        // no indexation, whatever the holding period.
        if (assetClass == AssetClass.DEBT_MF_SPECIFIED &&
            !lot.acquisitionDate.isBefore(TaxRulesCatalog.SPECIFIED_MF_DEEMED_ST_ACQUIRED_FROM)
        ) {
            val gain = lot.costTotal?.let { lot.saleConsiderationTotal - it - lot.transferExpenses }
            if (lot.costTotal == null) warnings += "Cost unknown (null): gain unknown."
            return result(Term.DEEMED_SHORT, RateKind.SLAB, SectionKind.SPECIFIED_MF_DEEMED_ST,
                null, gain, lot.costTotal)
        }

        val term = if (longTerm) Term.LONG else Term.SHORT
        val equityClass = assetClass in EQUITY_112A_CLASSES

        // STT condition for 111A/112A.
        var sttEligible: Boolean? = null
        if (equityClass) {
            sttEligible = if (assetClass == AssetClass.LISTED_EQUITY) {
                when {
                    lot.sttPaidOnTransfer == false || lot.sttPaidOnAcquisition == false -> false
                    lot.sttPaidOnTransfer == true && lot.sttPaidOnAcquisition == true -> true
                    else -> null
                }
            } else {
                lot.sttPaidOnTransfer
            }
            if (sttEligible == false) {
                warnings += "STT condition not met: 111A/112A special rates do not apply " +
                    "(notified exceptions not modelled)."
            } else if (sttEligible == null) {
                warnings += "STT paid status unknown: 111A/112A eligibility cannot be confirmed."
            }
        }

        // Effective cost, with grandfathering only inside the 112A bucket.
        var effectiveCost: BigDecimal? = lot.costTotal
        var grandfathered = false
        if (lot.costTotal == null) {
            warnings += "Cost unknown (null): gain unknown; never treated as zero."
        } else if (equityClass && longTerm && sttEligible == true &&
            Grandfathering.appliesTo(lot.acquisitionDate)
        ) {
            val qty = lot.quantity
            val fmvPerUnit = lot.fmv31Jan2018PerUnit
            if (qty == null || fmvPerUnit == null) {
                warnings += "Acquired before 1 Feb 2018 but FMV on 31 Jan 2018 (or quantity) " +
                    "unknown: grandfathered cost and gain unknown."
                effectiveCost = null
            } else {
                effectiveCost = Grandfathering.effectiveCost(
                    lot.costTotal, fmvPerUnit * qty, lot.saleConsiderationTotal,
                )
                grandfathered = effectiveCost != lot.costTotal
            }
        }

        val gain = effectiveCost?.let { lot.saleConsiderationTotal - it - lot.transferExpenses }

        return when {
            equityClass && sttEligible == null ->
                result(term, RateKind.UNKNOWN, SectionKind.UNKNOWN, null, gain, effectiveCost, grandfathered)
            equityClass && sttEligible == true && longTerm ->
                result(term, RateKind.SPECIAL, SectionKind.EQUITY_LTCG, rules.equityLtcgRate,
                    gain, effectiveCost, grandfathered, eligible112A = true)
            equityClass && sttEligible == true && !longTerm ->
                result(term, RateKind.SPECIAL, SectionKind.EQUITY_STCG, rules.equityStcgRate,
                    gain, effectiveCost, grandfathered)
            longTerm -> {
                if (rules.otherLtcgIndexationAvailable) {
                    warnings += "Pre-23-Jul-2024 other-asset LTCG: 20% with indexation may apply; " +
                        "indexation is not computed, so tax on this lot is incomplete."
                }
                if (assetClass == AssetClass.IMMOVABLE_PROPERTY &&
                    lot.acquisitionDate.isBefore(TaxRulesCatalog.BUDGET_2024_EFFECTIVE)
                ) {
                    warnings += "Property acquired before 23 Jul 2024 may have a 20%-with-indexation " +
                        "option (resident individual/HUF); not computed here."
                }
                result(term, RateKind.SPECIAL, SectionKind.OTHER_LTCG, rules.otherLtcgRate,
                    gain, effectiveCost, grandfathered)
            }
            else ->
                result(term, RateKind.SLAB, SectionKind.SLAB, null, gain, effectiveCost, grandfathered)
        }
    }

    fun classifyAll(lots: List<RealisedLot>): List<ClassifiedGain> = lots.map(::classify)
}
