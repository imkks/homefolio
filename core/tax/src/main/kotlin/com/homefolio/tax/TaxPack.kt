package com.homefolio.tax

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Tax-pack CSV bundle (filename -> content), ported from Chavanni's
 * pack contents as far as core data allows: capital gains rows and
 * totals, Schedule 112A worksheet, same-day speculative trades,
 * dividends by Schedule OS period, other income, sales left out.
 * Chavanni also ships summary HTML, interest/SGB-coupon/EPF splits,
 * accounts-and-statements and rules CSVs, which need app/ledger data
 * this module does not own. Schedule CG item F periods are not
 * included (Chavanni names them on its cover too). Every file carries
 * the estimate-only disclaimer; unknown figures stay blank, never 0.
 */
object TaxPack {

    fun build(
        estimate: TaxEstimate,
        income: IncomeSummary,
        speculative: SpeculativeResult? = null,
    ): Map<String, String> {
        val fy = estimate.financialYear
        val files = linkedMapOf<String, String>()
        files["capital_gains.csv"] = capitalGainsCsv(estimate)
        files["capital_gains_totals.csv"] = totalsCsv(estimate)
        files["schedule_112a.csv"] =
            Schedule112A.worksheet(estimate.classified.map { it.lot }, fy).toCsv()
        files["same_day_trades.csv"] = speculativeCsv(speculative)
        files["dividends_by_period.csv"] = dividendsCsv(income)
        files["other_income.csv"] = otherIncomeCsv(income)
        files["sales_left_out.csv"] = leftOutCsv(estimate)
        return files
    }

    private fun header(title: String): String =
        "# $title\n# ${TaxDisclaimer.ESTIMATE_ONLY}\n" +
            "# Rules checked: ${TaxRulesCatalog.RULES_CHECKED_DATE}\n"

    // Chavanni core/export_format.py:escape_csv_cell, transliterated:
    // formula-prefix first (incl. after spaces / tab / CR / leading
    // apostrophe), then CSV quoting, so a quoted "=x,y" is still safe.
    private fun csvCell(s: String): String {
        val escaped = when {
            s.isEmpty() -> s
            s.startsWith("'") -> "'$s"
            s[0] in charArrayOf('=', '+', '-', '@', '\t', '\r') ||
                s.trimStart(' ').firstOrNull()
                    ?.let { it in charArrayOf('=', '+', '-', '@') } == true -> "'$s"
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

    private fun row(cells: List<String>): String =
        cells.joinToString(",") { csvCell(it) } + "\n"

    private fun capitalGainsCsv(estimate: TaxEstimate): String = buildString {
        append(header("Capital gains, FY ${estimate.financialYear.label}"))
        append(row(listOf(
            "lot_id", "name", "isin", "acquisition_date", "sale_date",
            "term", "section", "rate", "sale_consideration",
            "effective_cost", "transfer_expenses", "gain", "warnings",
        )))
        for (c in estimate.classified) {
            append(row(listOf(
                c.lot.id, c.lot.name, c.lot.isin ?: "",
                c.lot.acquisitionDate?.toString() ?: "",
                c.lot.saleDate.toString(), c.term.name, c.sectionLabel,
                c.specialRate?.toPlainString() ?: "",
                num(c.lot.saleConsiderationTotal), num(c.effectiveCost),
                num(c.lot.transferExpenses), num(c.gain),
                c.warnings.joinToString("; "),
            )))
        }
    }

    private fun totalsCsv(estimate: TaxEstimate): String = buildString {
        append(header("Capital gains totals, FY ${estimate.financialYear.label}"))
        append(row(listOf("figure", "amount")))
        append(row(listOf("net_112a_gain_after_set_off", num(estimate.net112AGainAfterSetOff))))
        append(row(listOf("exemption_112a_limit", num(estimate.exemptionLimit))))
        append(row(listOf("exemption_112a_used", num(estimate.exemptionUsed))))
        append(row(listOf("exemption_112a_headroom", num(estimate.exemptionHeadroom))))
        for ((rate, amount) in estimate.taxableByRate) {
            append(row(listOf("taxable_at_rate_${rate.toPlainString()}", num(amount))))
        }
        append(row(listOf("slab_taxable_gain_tax_not_included", num(estimate.slabTaxableGain))))
        append(row(listOf("exempt_gain", num(estimate.exemptGain))))
        append(row(listOf("carry_forward_short_term_loss", num(estimate.carryForwardShortTermLoss))))
        append(row(listOf("carry_forward_long_term_loss", num(estimate.carryForwardLongTermLoss))))
        append(row(listOf(
            "carry_forward_speculative_loss",
            estimate.carryForwardSpeculativeLoss?.let { num(it) } ?: "unknown",
        )))
        append(row(listOf(
            "carry_forward_unknown",
            estimate.carryForwardUnknown.toString(),
        )))
        append(row(listOf("base_tax_special_rates", num(estimate.baseTaxKnown))))
        append(row(listOf("surcharge", num(estimate.surcharge))))
        append(row(listOf("cess", num(estimate.cess))))
        append(row(listOf("known_tax_special_rates_only", num(estimate.knownTax))))
        append(row(listOf("estimate_complete", estimate.isComplete.toString())))
        for (warning in estimate.warnings) {
            append(row(listOf("warning", warning)))
        }
    }

    private fun speculativeCsv(speculative: SpeculativeResult?): String = buildString {
        append(header("Same-day speculative trades"))
        append(row(listOf(
            "date", "account_id", "instrument_id", "quantity",
            "buy_amount", "buy_charges", "buy_stt",
            "sale_amount", "sale_charges", "sale_stt", "gain",
        )))
        speculative?.matches?.forEach { m ->
            append(row(listOf(
                m.date.toString(), m.accountId, m.instrumentId,
                m.quantity.stripTrailingZeros().toPlainString(),
                num(m.buyAmount), num(m.buyCharges), num(m.buyStt),
                num(m.saleAmount), num(m.saleCharges), num(m.saleStt),
                num(m.gain),
            )))
        }
    }

    private fun dividendsCsv(income: IncomeSummary): String = buildString {
        append(header(
            "Dividends by Schedule OS item 10 period, FY ${income.financialYear.label}",
        ))
        append(row(listOf("period", "from", "to", "dividend_total", "form_checked")))
        for (period in income.dividendPeriods) {
            append(row(listOf(
                period.label, period.from.toString(), period.to.toString(),
                num(period.dividendTotal), period.formChecked.toString(),
            )))
        }
    }

    private fun otherIncomeCsv(income: IncomeSummary): String = buildString {
        append(header("Other income, FY ${income.financialYear.label}"))
        append(row(listOf("kind", "total")))
        for ((kind, total) in income.totalsByKind) {
            append(row(listOf(kind.name, num(total))))
        }
        append(row(listOf("slab_taxable_total", num(income.slabTaxableTotal))))
        append(row(listOf("exempt_total", num(income.exemptTotal))))
        append(row(listOf("conditional_total", num(income.conditionalTotal))))
        append(row(listOf("special_rate_115bbda_taxable", num(income.specialRateTaxableTotal))))
        append(row(listOf("special_rate_115bbda_tax", num(income.specialRateTax))))
        append(row(listOf("tds_total_credit_only", num(income.tdsTotal))))
        append(row(listOf("unknown_amount_count", income.unknownAmountCount.toString())))
    }

    private fun leftOutCsv(estimate: TaxEstimate): String = buildString {
        append(header("Sales left out, FY ${estimate.financialYear.label}"))
        append(row(listOf("lot_id", "name", "sale_date", "known_gain", "reason")))
        for (c in estimate.classified) {
            if (c.gain == null || c.rateKind == RateKind.UNKNOWN) {
                append(row(listOf(
                    c.lot.id, c.lot.name, c.lot.saleDate.toString(), num(c.gain),
                    c.warnings.firstOrNull() ?: "Unknown; work out by hand.",
                )))
            }
        }
    }
}
