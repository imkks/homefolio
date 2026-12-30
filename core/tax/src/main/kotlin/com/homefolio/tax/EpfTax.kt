package com.homefolio.tax

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * One fund year of EPF/PF activity, aggregated by the caller.
 * @param ownContribution the person's own (incl. VPF) contribution;
 *   null = split not recorded, then [totalContribution] is counted as
 *   the person's own (estimated, per Chavanni).
 * @param employerContribution null = not recorded. The Rs 5,00,000
 *   threshold applies only when the employer part is recorded as zero
 *   for the whole year; otherwise Rs 2,50,000.
 * @param totalContribution the year's whole contribution. Required
 *   whenever either part is missing (oracle `_epf_contribution_parts`
 *   always has the event amount): without it the missing part would
 *   silently read as zero and understate the own contribution.
 */
data class EpfYearInput(
    val financialYear: FiscalYear,
    val ownContribution: BigDecimal?,
    val employerContribution: BigDecimal?,
    val totalContribution: BigDecimal? = null,
    val interestCredited: BigDecimal,
    val withdrawal: BigDecimal = BigDecimal.ZERO,
)

data class EpfYearResult(
    val financialYear: FiscalYear,
    val threshold: BigDecimal,
    /** Own contribution above the threshold, into the taxable account. */
    val excessOwnContribution: BigDecimal,
    /** Null = split unknown (never shown as zero). */
    val taxableInterest: BigDecimal?,
    val exemptInterest: BigDecimal?,
    val closingTaxableAccount: BigDecimal?,
    val closingNonTaxableAccount: BigDecimal,
    val closingUnknownComposition: BigDecimal,
    val estimated: Boolean,
    val notes: List<String>,
)

/**
 * EPF taxable interest (old s.10(11)/(12) provisos + Rule 9D; 2025 Act
 * Schedule II / Rule 277), ported from Chavanni's two-account method:
 * from FY 2021-22 own contributions above Rs 2,50,000 a year
 * (Rs 5,00,000 when the employer contributes nothing) go to a taxable
 * account that carries forward with its interest; each year's credited
 * interest is split in proportion to the two account balances.
 *
 * Verified in Chavanni: thresholds, 1 Apr 2021 start, two accounts.
 * Not verified: within-year interest apportionment (proportional here),
 * which account a withdrawal reduces first (non-taxable, then unknown
 * composition, then taxable here), one limit per PAN across accounts,
 * and interest credited late being split by the credit year's balances.
 * A pre-2021 opening balance is wholly non-taxable; a post-2021 opening
 * balance with unknown taxable corpus stays unknown until a full
 * withdrawal resets it. Taxable interest is slab income.
 */
object EpfTax {

    private val THRESHOLD_WITH_EMPLOYER = BigDecimal("250000")
    private val THRESHOLD_NO_EMPLOYER = BigDecimal("500000")

    fun compute(
        years: List<EpfYearInput>,
        openingNonTaxable: BigDecimal = BigDecimal.ZERO,
        openingTaxable: BigDecimal? = BigDecimal.ZERO,
        openingUnknownComposition: BigDecimal = BigDecimal.ZERO,
    ): List<EpfYearResult> {
        // A missing (or negative, i.e. unrecorded) part can only be
        // derived from the total; require it per input row, before
        // duplicate years merge.
        for (raw in years) {
            val own = raw.ownContribution?.takeIf { it.signum() >= 0 }
            val employer = raw.employerContribution?.takeIf { it.signum() >= 0 }
            val total = raw.totalContribution?.takeIf { it.signum() >= 0 }
            require((own != null && employer != null) || total != null) {
                "EPF FY ${raw.financialYear.label}: totalContribution is " +
                    "required when the own/employer split is not fully recorded"
            }
        }
        var nonTaxable = openingNonTaxable.coerceAtLeast(BigDecimal.ZERO)
        var taxable: BigDecimal? = openingTaxable?.coerceAtLeast(BigDecimal.ZERO)
        var unknown = openingUnknownComposition.coerceAtLeast(BigDecimal.ZERO)
        val results = mutableListOf<EpfYearResult>()

        // One row per FY: duplicate years are merged first, or the
        // annual threshold would be granted twice. A split counts as
        // recorded only when every merged row recorded it.
        val mergedYears = years.groupBy { it.financialYear.startYear }.values.map { rows ->
            if (rows.size == 1) {
                rows.single()
            } else {
                EpfYearInput(
                    financialYear = rows.first().financialYear,
                    ownContribution = rows.map { it.ownContribution }
                        .takeIf { parts -> parts.all { it != null } }
                        ?.fold(BigDecimal.ZERO) { a, v -> a + v!! },
                    employerContribution = rows.map { it.employerContribution }
                        .takeIf { parts -> parts.all { it != null } }
                        ?.fold(BigDecimal.ZERO) { a, v -> a + v!! },
                    // Effective total per row (recorded total, else
                    // own+employer — validation guarantees one), so
                    // merging cannot lose a row's total and leave a
                    // missing part to read as zero.
                    totalContribution = rows.fold(BigDecimal.ZERO) { a, r ->
                        val own = r.ownContribution?.takeIf { it.signum() >= 0 }
                        val employer = r.employerContribution?.takeIf { it.signum() >= 0 }
                        a + (r.totalContribution?.takeIf { it.signum() >= 0 }
                            ?: (own!! + employer!!))
                    },
                    interestCredited = rows.fold(BigDecimal.ZERO) { a, r -> a + r.interestCredited },
                    withdrawal = rows.fold(BigDecimal.ZERO) { a, r -> a + r.withdrawal },
                )
            }
        }

        for (rawYear in mergedYears.sortedBy { it.financialYear.startYear }) {
            // Negative amounts are not recorded facts (Chavanni's
            // non-negative parse): they become unknown/zero, never a
            // negative balance or negative taxable interest.
            val year = rawYear.copy(
                ownContribution = rawYear.ownContribution?.takeIf { it.signum() >= 0 },
                employerContribution = rawYear.employerContribution?.takeIf { it.signum() >= 0 },
                totalContribution = rawYear.totalContribution?.takeIf { it.signum() >= 0 },
                interestCredited = rawYear.interestCredited.coerceAtLeast(BigDecimal.ZERO),
                withdrawal = rawYear.withdrawal.coerceAtLeast(BigDecimal.ZERO),
            )
            val notes = mutableListOf<String>()
            var estimated = false
            val fy = year.financialYear
            val pre2021 = fy.startYear < 2021
            // Rs 5,00,000 only when BOTH parts are recorded and the
            // employer part is zero (Chavanni issue #63): an estimated
            // own part must not earn the higher threshold.
            val threshold = if (year.ownContribution != null &&
                year.employerContribution != null &&
                year.employerContribution.signum() == 0
            ) {
                THRESHOLD_NO_EMPLOYER
            } else {
                THRESHOLD_WITH_EMPLOYER
            }
            // Chavanni _epf_contribution_parts: both recorded -> as
            // recorded; only own -> employer is the remainder of the
            // total; only employer -> own is the remainder (estimated,
            // never the whole total on top of the employer part);
            // neither -> the whole total is own (estimated).
            val ownRecorded = year.ownContribution != null
            val own = year.ownContribution ?: run {
                estimated = true
                notes += "Employee/employer split not recorded: the whole " +
                    "contribution is counted as the person's own (estimated)."
                val total = year.totalContribution ?: BigDecimal.ZERO
                val employerPart = year.employerContribution ?: BigDecimal.ZERO
                (total - employerPart).coerceAtLeast(BigDecimal.ZERO)
            }
            val employer = year.employerContribution
                ?: if (ownRecorded) {
                    (year.totalContribution?.minus(own)?.coerceAtLeast(BigDecimal.ZERO)
                        ?: BigDecimal.ZERO)
                } else {
                    BigDecimal.ZERO
                }
            val excess = if (pre2021) {
                BigDecimal.ZERO
            } else {
                (own - threshold).coerceAtLeast(BigDecimal.ZERO)
            }
            // Order within the year: opening, contribution, interest, withdrawal.
            nonTaxable += (own - excess) + employer
            taxable = taxable?.plus(excess)

            val interest = year.interestCredited
            var taxableInterest: BigDecimal?
            var exemptInterest: BigDecimal?
            when {
                pre2021 -> {
                    taxableInterest = BigDecimal.ZERO
                    exemptInterest = interest
                    nonTaxable += interest
                }
                taxable == null || unknown.signum() > 0 ||
                    (nonTaxable.signum() == 0 &&
                        (taxable == null || taxable!!.signum() == 0)) -> {
                    taxableInterest = null
                    exemptInterest = null
                    unknown += interest
                    notes += "The balance composition behind this interest " +
                        "is unknown: the split is unknown, never zero."
                }
                else -> {
                    val total = taxable!! + nonTaxable
                    taxableInterest = if (total.signum() == 0) {
                        BigDecimal.ZERO
                    } else {
                        // Oracle quantize(Decimal("0.01")): HALF_EVEN.
                        (interest * taxable!!).divide(total, 2, RoundingMode.HALF_EVEN)
                            .coerceIn(BigDecimal.ZERO, interest)
                    }
                    exemptInterest = interest - taxableInterest
                    taxable = taxable!! + taxableInterest
                    nonTaxable += exemptInterest
                }
            }

            // Withdrawals reduce non-taxable first, then unknown, then taxable.
            var withdrawalLeft = year.withdrawal
            val fromNonTaxable = minOf(withdrawalLeft, nonTaxable)
            nonTaxable -= fromNonTaxable
            withdrawalLeft -= fromNonTaxable
            val fromUnknown = minOf(withdrawalLeft, unknown)
            unknown -= fromUnknown
            withdrawalLeft -= fromUnknown
            if (withdrawalLeft.signum() > 0 && taxable != null) {
                val fromTaxable = minOf(withdrawalLeft, taxable!!)
                taxable = taxable!! - fromTaxable
                withdrawalLeft -= fromTaxable
            }
            if (withdrawalLeft.signum() > 0) {
                notes += "Withdrawal exceeds the recorded balance by " +
                    "$withdrawalLeft; the excess is not explained by this account."
            }
            if (nonTaxable.signum() == 0 && unknown.signum() == 0 &&
                (taxable == null || taxable!!.signum() == 0)
            ) {
                // Full withdrawal: composition resets for new money.
                taxable = BigDecimal.ZERO
            }
            if (!pre2021) {
                notes += "Interest split in proportion to account balances " +
                    "(not verified); taxable interest is slab income."
            }
            results += EpfYearResult(
                financialYear = fy,
                threshold = threshold,
                excessOwnContribution = excess,
                taxableInterest = taxableInterest,
                exemptInterest = exemptInterest,
                closingTaxableAccount = taxable,
                closingNonTaxableAccount = nonTaxable,
                closingUnknownComposition = unknown,
                estimated = estimated,
                notes = notes,
            )
        }
        return results
    }
}
