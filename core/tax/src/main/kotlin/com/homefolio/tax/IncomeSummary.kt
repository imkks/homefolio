package com.homefolio.tax

import java.math.BigDecimal
import java.time.LocalDate

enum class IncomeKind {
    DIVIDEND_EQUITY,
    /** Mutual-fund IDCW / dividend option payout. */
    MF_IDCW,
    FD_INTEREST,
    SAVINGS_INTEREST,
    BOND_INTEREST,
    SGB_INTEREST,
    PPF_INTEREST,
    EPF_INTEREST,
    NPS_ANNUITY,
    NPS_LUMPSUM_WITHDRAWAL,
    OTHER,
}

enum class IncomeTaxTreatment {
    /** Taxable at slab under "income from other sources" (or salary/pension for annuity). */
    SLAB,
    EXEMPT,
    /** Exempt only if conditions hold; counted separately, never silently exempted. */
    EXEMPT_CONDITIONAL,
    UNKNOWN,
}

/** @param amount null = unknown amount; excluded from totals, counted in unknownCount. */
data class IncomeEvent(
    val id: String,
    val date: LocalDate,
    val kind: IncomeKind,
    val amount: BigDecimal?,
    val tds: BigDecimal? = null,
    val sourceName: String = "",
)

data class IncomeSummary(
    val financialYear: FiscalYear,
    val totalsByKind: Map<IncomeKind, BigDecimal>,
    val slabTaxableTotal: BigDecimal,
    val exemptTotal: BigDecimal,
    val conditionalTotal: BigDecimal,
    val unknownAmountCount: Int,
    /** Sum of known TDS amounts (a credit, not a tax computation). */
    val tdsTotal: BigDecimal,
    val notes: List<String>,
    val disclaimer: String = TaxDisclaimer.ESTIMATE_ONLY,
    val rulesCheckedDate: LocalDate = TaxRulesCatalog.RULES_CHECKED_DATE,
)

/**
 * Dividends/interest FY summary. Treatment basics (see README sources):
 * dividends and IDCW are taxable at slab in the recipient's hands; FD,
 * savings, bond and SGB interest at slab; PPF interest/maturity exempt
 * (EEE); EPF exempt subject to conditions (5 years' service; interest on
 * employee contribution above Rs 2.5 lakh/yr taxable); NPS annuity taxable
 * as pension, lump-sum up to 60% of corpus exempt (conditions apply, and
 * treatment above 60% was flagged unclarified in sources checked).
 * Deductions (80C/80TTA etc., old regime), TDS thresholds and accrual-vs-
 * receipt choices are NOT modelled.
 */
object IncomeSummariser {

    fun treatment(kind: IncomeKind): IncomeTaxTreatment = when (kind) {
        IncomeKind.DIVIDEND_EQUITY, IncomeKind.MF_IDCW, IncomeKind.FD_INTEREST,
        IncomeKind.SAVINGS_INTEREST, IncomeKind.BOND_INTEREST, IncomeKind.SGB_INTEREST,
        IncomeKind.NPS_ANNUITY -> IncomeTaxTreatment.SLAB
        IncomeKind.PPF_INTEREST -> IncomeTaxTreatment.EXEMPT
        IncomeKind.EPF_INTEREST, IncomeKind.NPS_LUMPSUM_WITHDRAWAL ->
            IncomeTaxTreatment.EXEMPT_CONDITIONAL
        IncomeKind.OTHER -> IncomeTaxTreatment.UNKNOWN
    }

    fun summarise(events: List<IncomeEvent>, fy: FiscalYear): IncomeSummary {
        val inFy = events.filter { it.date in fy }
        val totals = mutableMapOf<IncomeKind, BigDecimal>()
        var slab = BigDecimal.ZERO
        var exempt = BigDecimal.ZERO
        var conditional = BigDecimal.ZERO
        var unknown = 0
        var tds = BigDecimal.ZERO

        for (e in inFy) {
            e.tds?.let { tds += it }
            val amount = e.amount
            if (amount == null) { unknown++; continue }
            totals[e.kind] = (totals[e.kind] ?: BigDecimal.ZERO) + amount
            when (treatment(e.kind)) {
                IncomeTaxTreatment.SLAB -> slab += amount
                IncomeTaxTreatment.EXEMPT -> exempt += amount
                IncomeTaxTreatment.EXEMPT_CONDITIONAL -> conditional += amount
                IncomeTaxTreatment.UNKNOWN -> unknown++
            }
        }

        return IncomeSummary(
            financialYear = fy, totalsByKind = totals,
            slabTaxableTotal = slab, exemptTotal = exempt, conditionalTotal = conditional,
            unknownAmountCount = unknown, tdsTotal = tds,
            notes = listOf(
                "Slab total is added to other income; tax depends on regime/slab/deductions, not computed here.",
                "EPF: exempt only with 5 years' continuous service; interest attributable to employee " +
                    "contribution above Rs 2,50,000/yr (Rs 5,00,000 if employer does not contribute) is taxable.",
                "NPS lump sum: up to 60% of corpus exempt at exit; annuity taxed as pension. " +
                    "Split the withdrawal before entering it here.",
                "PPF interest and maturity are exempt; still report exempt income in the return.",
            ),
        )
    }
}
