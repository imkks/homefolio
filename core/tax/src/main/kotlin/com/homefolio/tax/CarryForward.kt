package com.homefolio.tax

import java.math.BigDecimal

enum class CarryForwardKind { CAPITAL_SHORT_TERM, CAPITAL_LONG_TERM, SPECULATION }

/** One vintage of unused loss. Amount is positive. */
data class LossVintage(
    val lossFinancialYear: FiscalYear,
    val kind: CarryForwardKind,
    val amount: BigDecimal,
)

/**
 * Carry-forward expiry (old ss.74/73; 2025 Act ss.111/113): capital
 * losses carry forward 8 assessment years, speculation losses 4,
 * with the same set-off restrictions, and only if the return was
 * filed by the due date (not modelled). Chavanni does not use
 * brought-forward losses at all; Homefolio's estimator accepts
 * amounts, and this filters vintages to those still live in a year.
 */
object CarryForward {

    fun maxYears(kind: CarryForwardKind): Int =
        if (kind == CarryForwardKind.SPECULATION) 4 else 8

    fun isLive(vintage: LossVintage, inFinancialYear: FiscalYear): Boolean =
        vintage.amount.signum() > 0 &&
            inFinancialYear.startYear - vintage.lossFinancialYear.startYear in
            1..maxYears(vintage.kind)

    fun liveTotal(
        vintages: List<LossVintage>,
        kind: CarryForwardKind,
        inFinancialYear: FiscalYear,
    ): BigDecimal = vintages
        .filter { it.kind == kind && isLive(it, inFinancialYear) }
        .fold(BigDecimal.ZERO) { acc, v -> acc + v.amount }

    /**
     * Assessment years still left to use [vintage] as of
     * [inFinancialYear] (the loss year itself counts the full
     * window; 0 once expired).
     */
    fun yearsLeft(vintage: LossVintage, inFinancialYear: FiscalYear): Int =
        (maxYears(vintage.kind) -
            (inFinancialYear.startYear - vintage.lossFinancialYear.startYear))
            .coerceAtLeast(0)

    /** Last FY in which [vintage] can still be set off. */
    fun lastUsableFinancialYear(vintage: LossVintage): FiscalYear =
        FiscalYear(
            vintage.lossFinancialYear.startYear + maxYears(vintage.kind),
        )

    fun expired(
        vintages: List<LossVintage>,
        inFinancialYear: FiscalYear,
    ): List<LossVintage> = vintages.filter {
        it.amount.signum() > 0 &&
            inFinancialYear.startYear - it.lossFinancialYear.startYear >
            maxYears(it.kind)
    }
}
