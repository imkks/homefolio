package com.homefolio.tax

import java.math.BigDecimal
import java.math.RoundingMode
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
    /** Interest/growth credited inside NPS; taxed on withdrawal, not yearly. */
    NPS_INTEREST,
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

/**
 * @param amount null = unknown amount; excluded from totals, counted in unknownCount.
 * @param payerDomestic for dividends and MF IDCW: true = Indian
 *   payer (INE/IN9 ISIN for a company, INF/AMFI for a fund), false =
 *   foreign payer, null = payer not identified. Before 1 Apr 2020
 *   only domestic-company dividends (s.10(34)) and Indian-fund IDCW
 *   (s.10(35)) were exempt; foreign and unidentified-payer amounts
 *   are taxable (unidentified labelled not verified), per Chavanni.
 */
data class IncomeEvent(
    val id: String,
    val date: LocalDate,
    val kind: IncomeKind,
    val amount: BigDecimal?,
    val tds: BigDecimal? = null,
    val sourceName: String = "",
    val payerDomestic: Boolean? = null,
)

/** One Schedule OS item 10 dividend period (ITR-2), within a financial year. */
data class DividendPeriodTotal(
    val label: String,
    val from: LocalDate,
    val to: LocalDate,
    val dividendTotal: BigDecimal,
    /** Period boundaries checked against the notified form for this FY. */
    val formChecked: Boolean,
)

data class IncomeSummary(
    val financialYear: FiscalYear,
    val totalsByKind: Map<IncomeKind, BigDecimal>,
    val slabTaxableTotal: BigDecimal,
    val exemptTotal: BigDecimal,
    /** Pre-1-Apr-2020 domestic dividends above Rs 10 lakh in the FY (s.115BBDA). */
    val specialRateTaxableTotal: BigDecimal = BigDecimal.ZERO,
    /** 10% on [specialRateTaxableTotal], before surcharge/cess. */
    val specialRateTax: BigDecimal = BigDecimal.ZERO,
    val conditionalTotal: BigDecimal,
    val unknownAmountCount: Int,
    /** Sum of known TDS amounts (a credit, not a tax computation). */
    val tdsTotal: BigDecimal,
    /** Equity dividends in the five Schedule OS item 10 periods. */
    val dividendPeriods: List<DividendPeriodTotal> = emptyList(),
    val notes: List<String>,
    val disclaimer: String = TaxDisclaimer.ESTIMATE_ONLY,
    val rulesCheckedDate: LocalDate = TaxRulesCatalog.RULES_CHECKED_DATE,
)

/**
 * Dividends/interest FY summary. Treatment basics (see README sources):
 * dividends and IDCW received on/after 1 Apr 2020 are taxable at slab in
 * the recipient's hands; before that, domestic-company dividends and MF
 * income were exempt (old ss.10(34)/(35)), except domestic dividends
 * above Rs 10 lakh in a year, taxed at 10% on the excess (s.115BBDA,
 * not verified for later amendments). Pre-2020 exemption needs an
 * identified domestic payer ([IncomeEvent.payerDomestic] true);
 * foreign/unidentified dividends and IDCW are slab-taxable. FD,
 * savings, bond and SGB interest at slab; PPF interest/maturity exempt
 * (EEE); EPF exempt subject to conditions (5 years' service; interest on
 * employee contribution above Rs 2.5 lakh/yr taxable); NPS annuity taxable
 * as pension, lump-sum up to 60% of corpus exempt (conditions apply, and
 * treatment above 60% was flagged unclarified in sources checked).
 * Deductions (80C/80TTA etc., old regime), TDS thresholds and accrual-vs-
 * receipt choices are NOT modelled.
 */
object IncomeSummariser {

    /**
     * Date- and payer-aware treatment: pre-1-Apr-2020 dividends/IDCW
     * were exempt only from an identified domestic payer; a foreign
     * or unidentified payer is taxable at slab (oracle
     * `_dividend_payer` indian_company/indian_fund gate).
     */
    fun treatment(
        kind: IncomeKind,
        date: LocalDate,
        payerDomestic: Boolean? = null,
    ): IncomeTaxTreatment =
        if ((kind == IncomeKind.DIVIDEND_EQUITY || kind == IncomeKind.MF_IDCW) &&
            date.isBefore(LocalDate.of(2020, 4, 1))
        ) {
            if (payerDomestic == true) {
                IncomeTaxTreatment.EXEMPT
            } else {
                IncomeTaxTreatment.SLAB
            }
        } else {
            treatment(kind)
        }

    fun treatment(kind: IncomeKind): IncomeTaxTreatment = when (kind) {
        IncomeKind.DIVIDEND_EQUITY, IncomeKind.MF_IDCW, IncomeKind.FD_INTEREST,
        IncomeKind.SAVINGS_INTEREST, IncomeKind.BOND_INTEREST, IncomeKind.SGB_INTEREST,
        IncomeKind.NPS_ANNUITY -> IncomeTaxTreatment.SLAB
        IncomeKind.PPF_INTEREST -> IncomeTaxTreatment.EXEMPT
        IncomeKind.EPF_INTEREST, IncomeKind.NPS_LUMPSUM_WITHDRAWAL,
        IncomeKind.NPS_INTEREST ->
            IncomeTaxTreatment.EXEMPT_CONDITIONAL
        IncomeKind.OTHER -> IncomeTaxTreatment.UNKNOWN
    }

    /**
     * The five fixed Schedule OS item 10 periods: up to 15 Jun,
     * 16 Jun-15 Sep, 16 Sep-15 Dec, 16 Dec-15 Mar, 16-31 Mar.
     * Boundaries verified against notified ITR-2 forms for FY 2022-23
     * and FY 2025-26 only; other years use the same periods, unchecked.
     */
    fun dividendPeriods(events: List<IncomeEvent>, fy: FiscalYear): List<DividendPeriodTotal> {
        val y = fy.startYear
        val bounds = listOf(
            Triple("Up to 15 June", LocalDate.of(y, 4, 1), LocalDate.of(y, 6, 15)),
            Triple("16 June to 15 September", LocalDate.of(y, 6, 16), LocalDate.of(y, 9, 15)),
            Triple("16 September to 15 December", LocalDate.of(y, 9, 16), LocalDate.of(y, 12, 15)),
            Triple("16 December to 15 March", LocalDate.of(y, 12, 16), LocalDate.of(y + 1, 3, 15)),
            Triple("16 March to 31 March", LocalDate.of(y + 1, 3, 16), LocalDate.of(y + 1, 3, 31)),
        )
        val checked = y == 2022 || y == 2025
        // Oracle quantises each amount to the paisa (_q2, direct
        // HALF_UP) and skips amounts that quantise to <= 0.
        val dividends = events.mapNotNull { e ->
            val amount = e.amount?.setScale(2, RoundingMode.HALF_UP)
            if (e.kind == IncomeKind.DIVIDEND_EQUITY && e.date in fy &&
                amount != null && amount.signum() > 0
            ) {
                e.date to amount
            } else {
                null
            }
        }
        return bounds.map { (label, from, to) ->
            DividendPeriodTotal(
                label = label, from = from, to = to,
                dividendTotal = dividends
                    .filter { !it.first.isBefore(from) && !it.first.isAfter(to) }
                    .fold(BigDecimal.ZERO) { acc, e -> acc + e.second },
                formChecked = checked,
            )
        }
    }

    fun summarise(events: List<IncomeEvent>, fy: FiscalYear): IncomeSummary {
        val inFy = events.filter { it.date in fy }
        val totals = mutableMapOf<IncomeKind, BigDecimal>()
        var slab = BigDecimal.ZERO
        var exempt = BigDecimal.ZERO
        var conditional = BigDecimal.ZERO
        var unknown = 0
        var tds = BigDecimal.ZERO

        // s.115BBDA: first Rs 10 lakh of pre-1-Apr-2020 domestic
        // dividends in the FY exempt, excess at 10% (per PAN; this
        // summary is already per person in the app wiring). The
        // section applies only from FY 2016-17 (oracle
        // DIVIDEND_115BBDA_FROM): earlier domestic dividends are
        // wholly exempt, however large.
        var pre2020DividendExemptLeft = if (fy.startYear >= 2016) {
            BigDecimal("1000000")
        } else {
            BigDecimal("999999999999")
        }
        var specialTaxable = BigDecimal.ZERO
        for (e in inFy.sortedBy { it.date }) {
            e.tds?.let { tds += it }
            // Oracle: amt = _q2(amount) (paisa, direct HALF_UP);
            // amt <= 0 is skipped entirely — not counted unknown,
            // never netted against totals or the 115BBDA allowance.
            val amount = e.amount?.setScale(2, RoundingMode.HALF_UP)
            if (amount == null) { unknown++; continue }
            if (amount.signum() <= 0) continue
            totals[e.kind] = (totals[e.kind] ?: BigDecimal.ZERO) + amount
            if ((e.kind == IncomeKind.DIVIDEND_EQUITY || e.kind == IncomeKind.MF_IDCW) &&
                e.date.isBefore(LocalDate.of(2020, 4, 1))
            ) {
                when {
                    e.kind == IncomeKind.DIVIDEND_EQUITY && e.payerDomestic == true -> {
                        val exemptPart = minOf(pre2020DividendExemptLeft, amount)
                        pre2020DividendExemptLeft -= exemptPart
                        exempt += exemptPart
                        specialTaxable += amount - exemptPart
                    }
                    e.kind == IncomeKind.MF_IDCW && e.payerDomestic == true ->
                        exempt += amount // s.10(35), Indian fund only
                    else -> {
                        // Foreign payer was never exempt; an
                        // unidentified payer is treated as taxable
                        // (not verified), never silently exempted.
                        slab += amount
                    }
                }
                continue
            }
            when (treatment(e.kind, e.date, e.payerDomestic)) {
                IncomeTaxTreatment.SLAB -> slab += amount
                IncomeTaxTreatment.EXEMPT -> exempt += amount
                IncomeTaxTreatment.EXEMPT_CONDITIONAL -> conditional += amount
                IncomeTaxTreatment.UNKNOWN -> unknown++
            }
        }

        return IncomeSummary(
            financialYear = fy, totalsByKind = totals,
            slabTaxableTotal = slab, exemptTotal = exempt,
            specialRateTaxableTotal = specialTaxable,
            specialRateTax = specialTaxable * BigDecimal("0.10"),
            conditionalTotal = conditional,
            unknownAmountCount = unknown, tdsTotal = tds,
            dividendPeriods = dividendPeriods(events, fy),
            notes = listOf(
                "Slab total is added to other income; tax depends on regime/slab/deductions, not computed here.",
                "EPF: exempt only with 5 years' continuous service; interest attributable to employee " +
                    "contribution above Rs 2,50,000/yr (Rs 5,00,000 if employer does not contribute) is taxable.",
                "NPS lump sum: up to 60% of corpus exempt at exit; annuity taxed as pension. " +
                    "Split the withdrawal before entering it here.",
                "PPF interest and maturity are exempt; still report exempt income in the return.",
                "Dividends before 1 Apr 2020 are exempt only from an identified " +
                    "domestic payer, with domestic dividends above Rs 10,00,000 in " +
                    "the year taxed at 10% on the excess (s.115BBDA, not verified). " +
                    "Foreign dividends were never exempt; an unidentified payer is " +
                    "treated as taxable (not verified).",
            ),
        )
    }
}
