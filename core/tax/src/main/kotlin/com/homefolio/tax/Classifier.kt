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

    /** Split lots: grandfathering only when acquisition AND split are both
     * on/before 31 Jan 2018, so the FMV per unit is never multiplied by a
     * post-2018 split-inflated quantity. */
    fun appliesTo(acquisitionDate: LocalDate?, splitDate: LocalDate?): Boolean =
        appliesTo(acquisitionDate) &&
            (splitDate == null || !splitDate.isAfter(LocalDate.of(2018, 1, 31)))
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
        val warnings = mutableListOf<String>()
        if (lot.saleDate.isBefore(LocalDate.of(2017, 4, 1))) {
            // Outside the checked rule table (Chavanni): report the known
            // gain, apply no rate from memory, mark not verified.
            warnings += "Sale before 1 Apr 2017 is outside the checked tax-rule " +
                "table (not verified); left out of totals."
            return ClassifiedGain(
                lot = lot, term = Term.UNKNOWN, rateKind = RateKind.UNKNOWN,
                sectionKind = SectionKind.UNKNOWN, sectionLabel = "unknown",
                specialRate = null,
                gain = lot.costTotal?.let {
                    lot.saleConsiderationTotal - it - lot.transferExpenses
                },
                effectiveCost = lot.costTotal, grandfatheringApplied = false,
                eligible112A = false, longTermThresholdMonths = 12,
                warnings = warnings,
            )
        }
        val rules = TaxRulesCatalog.forTransferDate(lot.saleDate)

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

        var threshold = rules.thresholdMonths(assetClass)
        if (assetClass == AssetClass.SOVEREIGN_GOLD_BOND && lot.sgbHeldInDemat == false) {
            // Certificate-only SGB treated as not listed (not verified).
            threshold = if (lot.saleDate.isBefore(TaxRulesCatalog.BUDGET_2024_EFFECTIVE)) 36 else 24
        }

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

        val rawGain = lot.costTotal?.let {
            lot.saleConsiderationTotal - it - lot.transferExpenses
        }
        // Split lots: a gain's holding period runs from the split date, a
        // loss's from original acquisition. Unknown gain uses the split
        // date (the shorter period) with a warning, never the longer.
        val termDate = when {
            lot.splitDate == null -> lot.acquisitionDate
            rawGain != null && rawGain.signum() < 0 -> lot.acquisitionDate
            else -> lot.splitDate
        }
        if (lot.splitDate != null) warnings += "Split lot (split ${lot.splitDate}): " +
            if (rawGain != null && rawGain.signum() < 0)
                "loss term counted from original acquisition ${lot.acquisitionDate}."
            else "gain term counted from the split date."
        val longTerm = isLongTerm(termDate, lot.saleDate, threshold)
        if (lot.costTotal == null) warnings += "Cost unknown (null): gain unknown."

        // No checked rule: known gain reported, left out of totals.
        if (assetClass == AssetClass.MANUAL_TAX_REVIEW) {
            warnings += "No checked tax rule for this asset (custom asset / bond): " +
                "work this out by hand; left out of totals."
            return result(Term.UNKNOWN, RateKind.UNKNOWN, SectionKind.UNKNOWN,
                null, rawGain, lot.costTotal)
        }

        // s.50AA/s.76 other limbs: market-linked debentures whenever
        // acquired; unlisted bonds transferred on/after 23 Jul 2024;
        // certificate-only SGB redemption in that window (unlisted-bond
        // limb, not verified). All deemed short-term at slab.
        val deemedShortBond = assetClass == AssetClass.MARKET_LINKED_DEBENTURE ||
            ((assetClass == AssetClass.UNLISTED_BOND_DEBENTURE ||
                (assetClass == AssetClass.SOVEREIGN_GOLD_BOND &&
                    lot.sgbHeldInDemat == false)) &&
                !lot.saleDate.isBefore(TaxRulesCatalog.BUDGET_2024_EFFECTIVE))
        if (deemedShortBond) {
            if (assetClass == AssetClass.SOVEREIGN_GOLD_BOND) {
                warnings += "Certificate-only SGB treated as an unlisted bond: " +
                    "deemed short-term at slab (not verified)."
            }
            return result(Term.DEEMED_SHORT, RateKind.SLAB,
                SectionKind.SPECIFIED_MF_DEEMED_ST, null, rawGain, lot.costTotal)
        }

        // Guessed MF class at a loss/break-even held over 12 months:
        // counted as a long-term loss under s.112 (Chavanni), so the
        // conservative guess never widens loss set-off. Decided from
        // actual cost, never the 31-Jan-2018 value.
        if (lot.mfClassGuessed && assetClass in MF_CLASSES && rawGain != null &&
            rawGain.signum() <= 0 &&
            isLongTerm(lot.acquisitionDate, lot.saleDate, 12) &&
            !lot.saleDate.isBefore(LocalDate.of(2018, 4, 1))
        ) {
            warnings += "Fund tax class is a guess (not verified); this loss is " +
                "counted as long-term so the guess does not widen set-off."
            return result(Term.LONG, RateKind.SPECIAL, SectionKind.OTHER_LTCG,
                rules.otherLtcgRate, rawGain, lot.costTotal)
        }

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
            !lot.saleDate.isBefore(LocalDate.of(2018, 4, 1)) &&
            Grandfathering.appliesTo(lot.acquisitionDate, lot.splitDate)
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
            equityClass && sttEligible == true && longTerm &&
                lot.saleDate.isBefore(LocalDate.of(2018, 4, 1)) -> {
                // Old s.10(38): exempt; a loss here is likewise not set
                // off or carried forward (estimator excludes EXEMPT).
                warnings += "FY 2017-18 long-term equity gain exempt under " +
                    "s.10(38); a loss is not set off or carried forward."
                result(term, RateKind.EXEMPT, SectionKind.EXEMPT, null,
                    gain, effectiveCost)
            }
            equityClass && sttEligible == true && longTerm ->
                result(term, RateKind.SPECIAL, SectionKind.EQUITY_LTCG, rules.equityLtcgRate,
                    gain, effectiveCost, grandfathered, eligible112A = true)
            equityClass && sttEligible == true && !longTerm ->
                result(term, RateKind.SPECIAL, SectionKind.EQUITY_STCG, rules.equityStcgRate,
                    gain, effectiveCost, grandfathered)
            longTerm -> {
                // Pre-23-Jul-2024 listed securities other than units
                // (and zero-coupon bonds): tax capped at 10% of the
                // unindexed gain; that cap is the upper limit shown.
                val listedNonUnitCap = rules.otherLtcgIndexationAvailable &&
                    lot.sgbHeldInDemat != false &&
                    assetClass in setOf(
                        AssetClass.LISTED_BOND_DEBENTURE,
                        AssetClass.SOVEREIGN_GOLD_BOND,
                        AssetClass.LISTED_EQUITY, // STT condition not met
                    )
                if (listedNonUnitCap) {
                    warnings += "Pre-23-Jul-2024 listed-security LTCG shown at the " +
                        "10%-without-indexation cap (upper limit); 20% with " +
                        "indexation is not computed."
                    return result(term, RateKind.SPECIAL, SectionKind.OTHER_LTCG,
                        BigDecimal("0.10"), gain, effectiveCost, grandfathered)
                }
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
