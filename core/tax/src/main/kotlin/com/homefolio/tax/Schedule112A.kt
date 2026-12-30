package com.homefolio.tax

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

/**
 * One Schedule 112A worksheet row (ITR-2/ITR-3), mirroring the schedule's
 * fields by name. Column numbering differs slightly between utility
 * versions/sources (see README), so fields are named, not numbered.
 * Null = unknown / not applicable, never zero-filled.
 */
data class Schedule112ARow(
    val lotId: String,
    val acquiredOnOrBefore31Jan2018: Boolean,
    val transferredOnOrAfter23Jul2024: Boolean,
    val isin: String?,
    val name: String,
    val quantity: BigDecimal?,
    val salePricePerUnit: BigDecimal?,
    val totalSaleValue: BigDecimal,
    /** Actual cost of acquisition, without indexation. */
    val costOfAcquisitionWithoutIndexation: BigDecimal?,
    val fmvPerUnit31Jan2018: BigDecimal?,
    val totalFmv31Jan2018: BigDecimal?,
    /** Lower of total sale value and total FMV; only for pre-1-Feb-2018 acquisitions. */
    val lowerOfSaleValueAndFmv: BigDecimal?,
    /** Higher of actual cost and [lowerOfSaleValueAndFmv] (grandfathered cost). */
    val costToBeTaken: BigDecimal?,
    val transferExpenses: BigDecimal,
    val totalDeductions: BigDecimal?,
    /** Balance: total sale value - total deductions (the 112A gain/loss). */
    val balanceGain: BigDecimal?,
)

data class Schedule112AWorksheet(
    val financialYear: FiscalYear,
    val rows: List<Schedule112ARow>,
    /** Lots that look like 112A lots but could not be rowed (unknown cost/FMV/STT/date). */
    val excludedLotIdsWithReasons: List<Pair<String, String>>,
    /** Sum of row balances; null if any balance is unknown or any lot was excluded. */
    val totalBalanceGain: BigDecimal?,
    val disclaimer: String = TaxDisclaimer.ESTIMATE_ONLY,
    val rulesCheckedDate: LocalDate = TaxRulesCatalog.RULES_CHECKED_DATE,
) {
    /**
     * CSV export as a string. By default prefixed with `#` disclaimer
     * comment lines (strip them before any portal import; this is a
     * worksheet, not a validated ITR upload file).
     */
    fun toCsv(includeDisclaimerComment: Boolean = true): String {
        val sb = StringBuilder()
        if (includeDisclaimerComment) {
            sb.appendLine("# Homefolio Schedule 112A worksheet, FY ${financialYear.label}")
            sb.appendLine("# $disclaimer")
            sb.appendLine("# Rules checked: $rulesCheckedDate")
        }
        sb.appendLine(
            listOf(
                "acquired_on_or_before_31jan2018", "transferred_on_or_after_23jul2024",
                "isin", "name_of_share_or_unit", "number_of_units",
                "sale_price_per_unit", "full_value_of_consideration",
                "cost_of_acquisition_without_indexation",
                "fmv_per_unit_31jan2018", "total_fmv_31jan2018",
                "lower_of_sale_value_and_fmv", "cost_to_be_taken",
                "transfer_expenses", "total_deductions", "balance_gain",
            ).joinToString(",")
        )
        for (r in rows) {
            sb.appendLine(
                listOf(
                    r.acquiredOnOrBefore31Jan2018.toString(),
                    r.transferredOnOrAfter23Jul2024.toString(),
                    csv(r.isin ?: ""), csv(r.name),
                    qty(r.quantity), num(r.salePricePerUnit), num(r.totalSaleValue),
                    num(r.costOfAcquisitionWithoutIndexation),
                    num(r.fmvPerUnit31Jan2018), num(r.totalFmv31Jan2018),
                    num(r.lowerOfSaleValueAndFmv), num(r.costToBeTaken),
                    num(r.transferExpenses), num(r.totalDeductions), num(r.balanceGain),
                ).joinToString(",")
            )
        }
        return sb.toString()
    }

    /**
     * Spreadsheet-formula-safe cell, mirroring Chavanni's
     * export_format.escape_csv_cell: a leading =, +, -, @, tab or CR
     * (or a leading apostrophe) gets an apostrophe prefix before
     * quoting, so a crafted instrument name cannot run as a formula
     * when the worksheet is opened.
     */
    private fun csv(s: String): String {
        val escaped = when {
            s.isEmpty() -> s
            s.startsWith("'") -> "'$s"
            s[0] in charArrayOf('=', '+', '-', '@', '\t', '\r') ||
                s.trimStart(' ').firstOrNull()?.let { it in charArrayOf('=', '+', '-', '@') } == true -> "'$s"
            else -> s
        }
        return if (escaped.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) {
            "\"" + escaped.replace("\"", "\"\"") + "\""
        } else {
            escaped
        }
    }

    // Oracle pack _money: to_paisa — noise-strip to scale 12
    // before paisa rounding, so 100.0049999999999 prints 100.01.
    private fun num(v: BigDecimal?): String =
        v?.setScale(12, RoundingMode.HALF_UP)
            ?.setScale(2, RoundingMode.HALF_UP)?.toPlainString() ?: ""

    /** Units keep full precision (MF units to 3+ decimals); never 2dp-rounded. */
    private fun qty(v: BigDecimal?): String =
        v?.stripTrailingZeros()?.toPlainString() ?: ""
}

object Schedule112A {
    private val MF_CLASSES = setOf(
        AssetClass.EQUITY_MF, AssetClass.DEBT_MF_SPECIFIED, AssetClass.MF_OTHER,
    )
    private val EQUITY_112A_CLASSES = setOf(
        AssetClass.LISTED_EQUITY, AssetClass.EQUITY_MF, AssetClass.BUSINESS_TRUST_LISTED,
    )

    fun worksheet(lots: List<RealisedLot>, fy: FiscalYear): Schedule112AWorksheet {
        val rows = mutableListOf<Schedule112ARow>()
        val excluded = mutableListOf<Pair<String, String>>()

        for (lot in lots.filter { it.saleDate in fy }) {
            val c = GainsClassifier.classify(lot)
            val effectiveClass = if (lot.assetClass in MF_CLASSES &&
                (lot.fundEquityPct != null || lot.fundDebtMoneyMarketPct != null ||
                    lot.fundOfFundsIntoSpecifiedPct != null)
            ) {
                val rules = TaxRulesCatalog.forTransferDate(lot.saleDate)
                when (GainsClassifier.fundTaxKind(
                    rules, lot.fundEquityPct, lot.fundDebtMoneyMarketPct,
                    lot.fundOfFundsIntoSpecifiedPct,
                )) {
                    FundTaxKind.EQUITY_ORIENTED -> AssetClass.EQUITY_MF
                    FundTaxKind.SPECIFIED -> AssetClass.DEBT_MF_SPECIFIED
                    FundTaxKind.RESIDUAL -> AssetClass.MF_OTHER
                    FundTaxKind.UNKNOWN -> lot.assetClass
                }
            } else {
                lot.assetClass
            }
            val equityClass = c.eligible112A || effectiveClass in EQUITY_112A_CLASSES
            if (!equityClass || c.term != Term.LONG) continue
            if (!c.eligible112A) {
                excluded += lot.id to (c.warnings.firstOrNull()
                    ?: "Long-term equity lot not confirmed eligible for s.112A.")
                continue
            }
            val pre2018 = Grandfathering.appliesTo(lot.acquisitionDate, lot.splitDate)
            val totalFmv = if (pre2018 && lot.quantity != null && lot.fmv31Jan2018PerUnit != null)
                lot.fmv31Jan2018PerUnit * lot.quantity else null
            val lower = if (pre2018 && totalFmv != null)
                minOf(lot.saleConsiderationTotal, totalFmv) else null
            // Oracle quantize(Decimal("0.0001")): HALF_EVEN.
            val salePerUnit = lot.quantity?.takeIf { it.signum() != 0 }?.let {
                lot.saleConsiderationTotal.divide(it, 4, RoundingMode.HALF_EVEN)
            }
            val totalDeductions = c.effectiveCost?.plus(lot.transferExpenses)
            // Oracle acquired tag uses holding_from: a split gain
            // counts from the split date, a split loss from original
            // acquisition (so a pre-2018 lot split later and sold at
            // a loss still tags "on or before", while its FMV fields
            // stay not-applicable via pre2018 above). Gain is the
            // paisa test from actual cost (lot_is_gain), never the
            // raw or grandfathered gain: a sub-paisa raw gain is
            // break-even and keeps the acquisition date.
            fun paisa(v: BigDecimal): BigDecimal =
                v.setScale(12, RoundingMode.HALF_UP).setScale(2, RoundingMode.HALF_UP)
            val paisaGain = lot.costTotal?.let {
                paisa(lot.saleConsiderationTotal) - paisa(lot.transferExpenses) -
                    paisa(it) > BigDecimal.ZERO
            } ?: false
            val holdingFrom = if (lot.splitDate != null && paisaGain) {
                maxOf(lot.acquisitionDate ?: lot.splitDate, lot.splitDate)
            } else {
                lot.acquisitionDate
            }
            rows += Schedule112ARow(
                lotId = lot.id,
                acquiredOnOrBefore31Jan2018 =
                    holdingFrom != null && !holdingFrom.isAfter(LocalDate.of(2018, 1, 31)),
                transferredOnOrAfter23Jul2024 =
                    !lot.saleDate.isBefore(TaxRulesCatalog.BUDGET_2024_EFFECTIVE),
                isin = lot.isin,
                name = lot.name,
                quantity = lot.quantity,
                salePricePerUnit = salePerUnit,
                totalSaleValue = lot.saleConsiderationTotal,
                costOfAcquisitionWithoutIndexation = lot.costTotal,
                fmvPerUnit31Jan2018 = if (pre2018) lot.fmv31Jan2018PerUnit else null,
                totalFmv31Jan2018 = totalFmv,
                lowerOfSaleValueAndFmv = lower,
                costToBeTaken = c.effectiveCost,
                transferExpenses = lot.transferExpenses,
                totalDeductions = totalDeductions,
                balanceGain = c.gain,
            )
        }

        val total = if (excluded.isEmpty() && rows.all { it.balanceGain != null })
            rows.fold(BigDecimal.ZERO) { acc, r -> acc + r.balanceGain!! } else null

        return Schedule112AWorksheet(fy, rows, excluded, total)
    }
}
