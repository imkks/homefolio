package com.homefolio.tax

import java.math.BigDecimal
import java.time.LocalDate

/**
 * Input DTOs owned by this module (integration point: map :core:model /
 * :core:ledger types onto these; see build.gradle.kts).
 *
 * Locked invariant: unknown cost or unknown date is `null`, NEVER zero.
 * A null cost/date makes the gain/classification unknown, and such lots are
 * excluded from totals with an explicit reason instead of silently
 * contributing a fabricated number. All money is [BigDecimal] rupees.
 */
enum class AssetClass {
    LISTED_EQUITY,
    /** Equity-oriented fund (>= ~65% listed domestic equity; see README boundary note). */
    EQUITY_MF,
    BUSINESS_TRUST_LISTED,
    LISTED_BOND_DEBENTURE,
    /** e.g. listed gold/silver ETF units, other listed securities. */
    LISTED_OTHER_SECURITY,
    UNLISTED_SHARE,
    /** Caller asserts the fund is a "specified mutual fund" for its sale year. */
    DEBT_MF_SPECIFIED,
    /** Residual MF: neither equity-oriented nor specified (hybrid, international, gold FoF, ...). */
    MF_OTHER,
    GOLD_PHYSICAL,
    IMMOVABLE_PROPERTY,
    SOVEREIGN_GOLD_BOND,
    OTHER_CAPITAL_ASSET,
}

enum class Term { LONG, SHORT, DEEMED_SHORT, EXEMPT_REDEMPTION, UNKNOWN }

enum class RateKind {
    /** Flat special rate known to this module (111A/112A/112 type). */
    SPECIAL,
    /** Taxed at the person's slab; amount of tax cannot be computed here. */
    SLAB,
    EXEMPT,
    UNKNOWN,
}

/**
 * One realised lot (already FIFO-matched by the ledger layer; this module
 * does not do lot matching).
 *
 * @param costTotal actual cost of acquisition for the quantity sold, or null if unknown.
 * @param acquisitionDate null if unknown.
 * @param saleConsiderationTotal full value of consideration for the quantity sold.
 * @param transferExpenses expenses wholly/exclusively for the transfer.
 *   STT is NOT deductible and must not be included here.
 * @param fmv31Jan2018PerUnit fair market value per unit on 31 Jan 2018
 *   (highest quoted price that day for listed shares; NAV for unlisted fund
 *   units), required only for s.112A assets acquired before 1 Feb 2018.
 * @param sttPaidOnAcquisition / [sttPaidOnTransfer] null = unknown.
 *   For equity shares s.112A/111A generally need STT on both legs (with
 *   notified exceptions); for fund/business-trust units, on transfer.
 * @param fundEquityPct / [fundDebtMoneyMarketPct] annual-average allocation
 *   percentages (0-100) used to derive fund tax kind when [assetClass] is a
 *   mutual-fund class; null = unknown / trust [assetClass].
 * @param sgbHeldFromOriginalIssue / [sgbRedeemedAtMaturity] SGB exemption
 *   conditions; null = unknown.
 */
data class RealisedLot(
    val id: String,
    val assetClass: AssetClass,
    val name: String,
    val isin: String? = null,
    val quantity: BigDecimal? = null,
    val acquisitionDate: LocalDate? = null,
    val costTotal: BigDecimal? = null,
    val saleDate: LocalDate,
    val saleConsiderationTotal: BigDecimal,
    val transferExpenses: BigDecimal = BigDecimal.ZERO,
    val fmv31Jan2018PerUnit: BigDecimal? = null,
    val sttPaidOnAcquisition: Boolean? = null,
    val sttPaidOnTransfer: Boolean? = null,
    val fundEquityPct: BigDecimal? = null,
    val fundDebtMoneyMarketPct: BigDecimal? = null,
    val fundOfFundsIntoSpecifiedPct: BigDecimal? = null,
    val sgbHeldFromOriginalIssue: Boolean? = null,
    val sgbRedeemedAtMaturity: Boolean? = null,
)

/** One open (unrealised) lot, valued as of a date, for harvesting analysis. */
data class OpenLot(
    val id: String,
    val assetClass: AssetClass,
    val name: String,
    val isin: String? = null,
    val quantity: BigDecimal? = null,
    val acquisitionDate: LocalDate? = null,
    val costTotal: BigDecimal? = null,
    val currentValueTotal: BigDecimal,
    val fmv31Jan2018PerUnit: BigDecimal? = null,
    val sttPaidOnAcquisition: Boolean? = null,
    /** Assumed STT would be paid on a hypothetical exchange sale; null = unknown. */
    val sttPaidOnTransfer: Boolean? = true,
    val fundEquityPct: BigDecimal? = null,
    val fundDebtMoneyMarketPct: BigDecimal? = null,
    val fundOfFundsIntoSpecifiedPct: BigDecimal? = null,
    val sgbHeldFromOriginalIssue: Boolean? = null,
    val sgbRedeemedAtMaturity: Boolean? = null,
)

data class ClassifiedGain(
    val lot: RealisedLot,
    val term: Term,
    val rateKind: RateKind,
    val sectionKind: SectionKind,
    val sectionLabel: String,
    /** Flat rate fraction when [rateKind] is SPECIAL, else null. */
    val specialRate: BigDecimal?,
    /** Sale - effective cost - transfer expenses; null when cost/date/FMV unknown. */
    val gain: BigDecimal?,
    /** Cost actually used (grandfathered where applicable); null when unknown. */
    val effectiveCost: BigDecimal?,
    val grandfatheringApplied: Boolean,
    /** True only for long-term STT-paid listed equity / equity MF / business trust (112A bucket). */
    val eligible112A: Boolean,
    val longTermThresholdMonths: Long,
    val warnings: List<String> = emptyList(),
)
