package com.homefolio.tax

import java.math.BigDecimal
import java.time.LocalDate

/** How a "specified mutual fund" (deemed-STCG, old s.50AA / 2025 Act s.76) is identified. */
enum class SpecifiedMfDefinition {
    /** Finance Act 2023 original: not more than 35% of proceeds in domestic equity shares. */
    EQUITY_NOT_MORE_THAN_35_PCT,

    /**
     * Finance (No. 2) Act 2024 substitution, applicable to transfers in
     * FY 2025-26 onwards: more than 65% in debt/money-market instruments,
     * or a fund-of-funds with 65% or more in such a fund.
     */
    DEBT_MORE_THAN_65_PCT,
}

/**
 * One dated version of the capital-gains rules. Rates are fractions
 * (0.125 = 12.5%). A new Finance Act should add a new entry to
 * [TaxRulesCatalog.versions], never edit history in place.
 *
 * Sources and uncertainties are documented in README.md. Do not add a rate
 * here without a cited source.
 */
data class TaxRules(
    val effectiveFrom: LocalDate,
    /** Inclusive; null = still in force as of [TaxRulesCatalog.RULES_CHECKED_DATE]. */
    val effectiveTo: LocalDate?,
    val label: String,
    /** Old s.111A / 2025 Act s.196: STCG on STT-paid listed equity / equity MF / business trust. */
    val equityStcgRate: BigDecimal,
    /** Old s.112A / 2025 Act s.198: LTCG on the same assets, above the annual exemption. */
    val equityLtcgRate: BigDecimal,
    /**
     * Annual aggregate exemption for s.112A-type gains. NOTE the FY 2024-25
     * special case in [TaxRulesCatalog.exemptionForFinancialYear]: the
     * Rs 1,25,000 limit applies to the whole of FY 2024-25 even though the
     * rate changed mid-year on 23 Jul 2024.
     */
    val equityLtcgExemptionPerFy: BigDecimal,
    /** Old s.112 / 2025 Act s.197: LTCG on other assets. */
    val otherLtcgRate: BigDecimal,
    /** True before 23 Jul 2024 (20% with indexation); indexation is NOT computed by this module. */
    val otherLtcgIndexationAvailable: Boolean,
    /** Months that must be *exceeded* for long-term treatment, per asset class. */
    val longTermThresholdMonths: Map<AssetClass, Long>,
    val specifiedMfDefinition: SpecifiedMfDefinition,
    /** Equity-oriented fund: minimum % in listed domestic equity. Boundary (>= vs >) flagged uncertain in README. */
    val equityOrientedMinEquityPct: BigDecimal = BigDecimal("65"),
    val healthAndEducationCessRate: BigDecimal = BigDecimal("0.04"),
    /** Surcharge on tax under old ss.111A/112/112A (2025 Act ss.196/197/198) and dividends is capped at 15%. */
    val specialRateSurchargeCap: BigDecimal = BigDecimal("0.15"),
    val notes: List<String> = emptyList(),
) {
    fun thresholdMonths(assetClass: AssetClass): Long =
        longTermThresholdMonths[assetClass]
            ?: longTermThresholdMonths.getValue(AssetClass.OTHER_CAPITAL_ASSET)
}

object TaxRulesCatalog {
    /** Date the rules in this file were last checked against sources (see README). */
    val RULES_CHECKED_DATE: LocalDate = LocalDate.of(2026, 12, 25)

    val GRANDFATHERING_ACQUIRED_BEFORE: LocalDate = LocalDate.of(2018, 2, 1)

    /** Specified-MF units acquired on/after this date are deemed short-term (old s.50AA). */
    val SPECIFIED_MF_DEEMED_ST_ACQUIRED_FROM: LocalDate = LocalDate.of(2023, 4, 1)

    /**
     * Transfers on/after this date use the substituted specified-MF
     * definition (>65% debt/money-market); before it, not more than 35%
     * in domestic equity shares. See [SpecifiedMfDefinition].
     */
    val SPECIFIED_MF_NEW_DEFINITION_FROM: LocalDate = LocalDate.of(2025, 4, 1)

    /** Budget 2024 rate/holding-period change date. */
    val BUDGET_2024_EFFECTIVE: LocalDate = LocalDate.of(2024, 7, 23)

    private fun thresholds(
        listedEquity: Long = 12,
        businessTrust: Long,
        listedBond: Long,
        listedOther: Long,
        residualMf: Long,
        other: Long,
    ): Map<AssetClass, Long> = mapOf(
        AssetClass.LISTED_EQUITY to listedEquity,
        AssetClass.EQUITY_MF to listedEquity,
        AssetClass.BUSINESS_TRUST_LISTED to businessTrust,
        AssetClass.LISTED_BOND_DEBENTURE to listedBond,
        AssetClass.LISTED_OTHER_SECURITY to listedOther,
        AssetClass.SOVEREIGN_GOLD_BOND to listedOther,
        AssetClass.UNLISTED_SHARE to 24,
        AssetClass.IMMOVABLE_PROPERTY to 24,
        AssetClass.DEBT_MF_SPECIFIED to residualMf, // only used for pre-1-Apr-2023 units
        AssetClass.MF_OTHER to residualMf,
        AssetClass.GOLD_PHYSICAL to other,
        AssetClass.MARKET_LINKED_DEBENTURE to other, // deemed short regardless
        AssetClass.UNLISTED_BOND_DEBENTURE to other, // deemed short from 23 Jul 2024
        AssetClass.MANUAL_TAX_REVIEW to other,
        AssetClass.OTHER_CAPITAL_ASSET to other,
    )

    val versions: List<TaxRules> = listOf(
        TaxRules(
            // FY 2017-18: long-term STT-paid equity/equity-fund gains
            // exempt under old s.10(38) (classifier special-cases them,
            // losses included: not set off or carried forward).
            effectiveFrom = LocalDate.of(2017, 4, 1),
            effectiveTo = LocalDate.of(2018, 3, 31),
            label = "FY 2017-18 (s.10(38) exemption; 1961 Act)",
            equityStcgRate = BigDecimal("0.15"),
            equityLtcgRate = BigDecimal.ZERO,
            equityLtcgExemptionPerFy = BigDecimal.ZERO,
            otherLtcgRate = BigDecimal("0.20"),
            otherLtcgIndexationAvailable = true,
            longTermThresholdMonths = thresholds(
                businessTrust = 36, listedBond = 12, listedOther = 36,
                residualMf = 36, other = 36,
            ),
            specifiedMfDefinition = SpecifiedMfDefinition.EQUITY_NOT_MORE_THAN_35_PCT,
            notes = listOf(
                "Long-term equity gains exempt under s.10(38); such losses are not set off.",
                "Sales before 1 Apr 2017 are outside the checked rule table (not verified).",
            ),
        ),
        TaxRules(
            effectiveFrom = LocalDate.of(2018, 4, 1),
            effectiveTo = LocalDate.of(2024, 7, 22),
            label = "Pre-Budget-2024 (ss.111A/112/112A, 1961 Act)",
            equityStcgRate = BigDecimal("0.15"),
            equityLtcgRate = BigDecimal("0.10"),
            equityLtcgExemptionPerFy = BigDecimal("100000"),
            otherLtcgRate = BigDecimal("0.20"),
            otherLtcgIndexationAvailable = true,
            // 12m: listed equity/equity MF/listed bonds; 24m: unlisted
            // shares & property; 36m: most other assets incl. debt MF
            // units, gold, and listed non-equity units (gold ETFs,
            // business-trust units) — those became 12m only from
            // 23 Jul 2024.
            longTermThresholdMonths = thresholds(
                businessTrust = 36, listedBond = 12, listedOther = 36,
                residualMf = 36, other = 36,
            ),
            specifiedMfDefinition = SpecifiedMfDefinition.EQUITY_NOT_MORE_THAN_35_PCT,
            notes = listOf(
                "Other-asset LTCG was generally 20% with indexation; this module does not compute indexation.",
                "Specified-MF deemed-STCG applies only to units acquired on/after 2023-04-01.",
            ),
        ),
        TaxRules(
            effectiveFrom = BUDGET_2024_EFFECTIVE,
            effectiveTo = LocalDate.of(2025, 3, 31),
            label = "Budget 2024 / Finance (No. 2) Act 2024 (from 23 Jul 2024)",
            equityStcgRate = BigDecimal("0.20"),
            equityLtcgRate = BigDecimal("0.125"),
            equityLtcgExemptionPerFy = BigDecimal("125000"),
            otherLtcgRate = BigDecimal("0.125"),
            otherLtcgIndexationAvailable = false,
            // Two holding periods: listed securities 12m, everything else 24m.
            longTermThresholdMonths = thresholds(
                businessTrust = 12, listedBond = 12, listedOther = 12,
                residualMf = 24, other = 24,
            ),
            specifiedMfDefinition = SpecifiedMfDefinition.EQUITY_NOT_MORE_THAN_35_PCT,
            notes = listOf(
                "Immovable property acquired on/before 2024-07-22 may keep a 20%-with-indexation " +
                    "option for resident individuals/HUFs; not computed here (flagged, see README).",
            ),
        ),
        TaxRules(
            effectiveFrom = LocalDate.of(2025, 4, 1),
            effectiveTo = LocalDate.of(2026, 3, 31),
            label = "FY 2025-26 (specified-MF definition substituted; rates unchanged)",
            equityStcgRate = BigDecimal("0.20"),
            equityLtcgRate = BigDecimal("0.125"),
            equityLtcgExemptionPerFy = BigDecimal("125000"),
            otherLtcgRate = BigDecimal("0.125"),
            otherLtcgIndexationAvailable = false,
            longTermThresholdMonths = thresholds(
                businessTrust = 12, listedBond = 12, listedOther = 12,
                residualMf = 24, other = 24,
            ),
            specifiedMfDefinition = SpecifiedMfDefinition.DEBT_MORE_THAN_65_PCT,
            notes = listOf(
                "Budget 2025 did not change these capital-gains rates/thresholds (see README).",
                "Specified MF now means >65% debt/money-market (or >=65% FoF into such a fund), " +
                    "so gold/international/residual funds are no longer caught merely for low Indian equity.",
            ),
        ),
        TaxRules(
            effectiveFrom = LocalDate.of(2026, 4, 1),
            effectiveTo = null,
            label = "Tax year 2026-27, Income-tax Act 2025 (ss.196/197/198/76; rates unchanged)",
            equityStcgRate = BigDecimal("0.20"),
            equityLtcgRate = BigDecimal("0.125"),
            equityLtcgExemptionPerFy = BigDecimal("125000"),
            otherLtcgRate = BigDecimal("0.125"),
            otherLtcgIndexationAvailable = false,
            longTermThresholdMonths = thresholds(
                businessTrust = 12, listedBond = 12, listedOther = 12,
                residualMf = 24, other = 24,
            ),
            specifiedMfDefinition = SpecifiedMfDefinition.DEBT_MORE_THAN_65_PCT,
            notes = listOf(
                "Section renumbering only for these provisions: 111A->196, 112->197, 112A->198, 50AA->76.",
                "Finance Act 2026 / Budget 2026 changes outside this scope (e.g. buybacks) are not modelled; see README uncertainties.",
            ),
        ),
    )

    /** Rules in force on a transfer date. Throws for dates before the modelled range. */
    fun forTransferDate(date: LocalDate): TaxRules =
        versions.lastOrNull { !date.isBefore(it.effectiveFrom) }
            ?: throw IllegalArgumentException(
                "No tax rules modelled for transfer date $date (earliest ${versions.first().effectiveFrom})"
            )

    /**
     * Annual s.112A exemption for a financial year. FY 2024-25 gets the
     * Rs 1,25,000 aggregate limit for the whole year (both rate periods),
     * per the CBDT FAQ / statutory proviso; earlier FYs Rs 1,00,000.
     */
    fun exemptionForFinancialYear(fy: FiscalYear): BigDecimal =
        if (fy.startYear >= 2024) BigDecimal("125000") else BigDecimal("100000")

    /** Section label appropriate to the transfer date (1961 Act vs 2025 Act). */
    fun sectionLabel(kind: SectionKind, transferDate: LocalDate): String {
        val newAct = !transferDate.isBefore(LocalDate.of(2026, 4, 1))
        return when (kind) {
            SectionKind.EQUITY_STCG -> if (newAct) "s.196 (2025 Act; old s.111A)" else "s.111A"
            SectionKind.EQUITY_LTCG -> if (newAct) "s.198 (2025 Act; old s.112A)" else "s.112A"
            SectionKind.OTHER_LTCG -> if (newAct) "s.197 (2025 Act; old s.112)" else "s.112"
            SectionKind.SPECIFIED_MF_DEEMED_ST ->
                if (newAct) "s.76 (2025 Act; old s.50AA)" else "s.50AA"
            SectionKind.SLAB -> "slab rate"
            SectionKind.EXEMPT -> "exempt / not a transfer"
            SectionKind.UNKNOWN -> "unknown"
        }
    }
}

enum class SectionKind { EQUITY_STCG, EQUITY_LTCG, OTHER_LTCG, SPECIFIED_MF_DEEMED_ST, SLAB, EXEMPT, UNKNOWN }
