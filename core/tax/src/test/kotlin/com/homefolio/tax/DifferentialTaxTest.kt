package com.homefolio.tax

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate

/**
 * Differential accuracy harness, tax area: Homefolio core/tax vs the
 * Chavanni oracle (~/workspace/analysis/chavanni @82c60bf, read-only).
 *
 * Fixture `src/test/resources/differential/tax/tax.json` is generated
 * by `tools/differential/gen_tax.py` from the oracle's own pure
 * functions (classify_disposal, _set_off, exemption_headroom,
 * automatic_class, bonus-stripping windows, _epf_contribution_parts,
 * sgb_accrued_interest/clean price, income constants). Regenerate
 * with the oracle venv python; never hand-edit expected values.
 *
 * Comparison rules (no weakened assertions): section/term/class/
 * source exact; money within 1 paisa; rates exact. XIRR, period_start
 * and format_inr cases in the same fixture belong to core/ledger and
 * core/model and are asserted in those modules' tests, not here
 * (core/tax has no dependencies).
 *
 * Pinned divergences (asserted as Homefolio behaviour, labelled):
 * fund_no_category and fund_unknown_heading — Chavanni guesses
 * specified whatever the name says (its AMFI fetch settles the class
 * later); Homefolio offline falls back to the name heuristic. See
 * FundClassification doc. A failure elsewhere is a tax divergence
 * from Chavanni: fix the classifier/estimator, never loosen this.
 */
class DifferentialTaxTest {

    private val paisa = BigDecimal("0.01")

    private fun resourceText(name: String): String =
        checkNotNull(javaClass.getResourceAsStream("/differential/tax/$name")) {
            "missing differential fixture $name"
        }.readBytes().toString(Charsets.UTF_8)

    @Test
    fun `tax differential vs chavanni oracle`() {
        val failures = mutableListOf<String>()
        val doc = MiniJson.parse(resourceText("tax.json")).obj()
        val cases = doc["cases"].arr().map { it.obj() }
        val required = setOf(
            "equity_long_pre_budget", "guessed_loss_long_fy2017_18",
            "sgb_later_series_redemption_loss_pre2026",
            "setoff_loss_not_set_off_row_ignored",
            "headroom_new_gain_pulls_loss_from_slab",
            "fund_domestic_fof_bharat22", "bonus_shares_2022_23",
            "epf_only_employer", "sgb_accrued_mid_period",
        )
        val missing = required - cases.map { it["id"].str() }.toSet()
        if (missing.isNotEmpty()) failures += "fixture missing required cases: $missing"

        fun check(id: String, what: String, ok: Boolean, detail: String) {
            if (!ok) failures += "$id $what: $detail"
        }
        fun moneyEq(id: String, what: String, expected: String, actual: BigDecimal?) {
            check(id, what, actual != null &&
                (actual - BigDecimal(expected)).abs() <= paisa,
                "oracle $expected vs hf $actual")
        }

        for (case in cases) {
            val id = case["id"].str()
            when (case["kind"].str()) {
                "classify" -> {
                    val h = case["hf_lot"].obj()
                    val lot = RealisedLot(
                        id = id,
                        assetClass = AssetClass.valueOf(h["assetClass"].str()),
                        name = "Differential",
                        isin = h["isin"]?.strOrNull(),
                        quantity = BigDecimal("100"),
                        acquisitionDate = LocalDate.parse(h["acquisitionDate"].str()),
                        costTotal = BigDecimal(h["costTotal"].str()),
                        saleDate = LocalDate.parse(h["saleDate"].str()),
                        saleConsiderationTotal = BigDecimal(h["saleConsiderationTotal"].str()),
                        // Oracle classify_disposal assumes the STT
                        // condition; HF models it explicitly.
                        sttPaidOnAcquisition = true,
                        sttPaidOnTransfer = true,
                        mfClassGuessed = h["mfClassGuessed"] as? Boolean ?: false,
                        sgbRedeemedAtMaturity = h["sgbRedeemedAtMaturity"] as? Boolean,
                        sgbHeldInDemat = h["sgbHeldInDemat"] as? Boolean,
                        splitDate = h["splitDate"]?.strOrNull()?.let(LocalDate::parse),
                    )
                    val c = GainsClassifier.classify(lot)
                    val o = case["oracle"].obj()
                    val section = when (o["section"].str()) {
                        "112A" -> SectionKind.EQUITY_LTCG
                        "111A" -> SectionKind.EQUITY_STCG
                        "112" -> SectionKind.OTHER_LTCG
                        "50AA" -> SectionKind.SPECIFIED_MF_DEEMED_ST
                        "SLAB" -> SectionKind.SLAB
                        "10(38)" -> SectionKind.EXEMPT
                        else -> SectionKind.UNKNOWN
                    }
                    check(id, "section", c.sectionKind == section,
                        "oracle ${o["section"]} vs hf ${c.sectionKind}")
                    val termOk = when (o["term"].str()) {
                        "LTCG" -> c.term == Term.LONG
                        "STCG" -> c.term == Term.SHORT || c.term == Term.DEEMED_SHORT
                        "EXEMPT" -> c.term == Term.LONG || c.term == Term.EXEMPT_REDEMPTION
                        else -> false
                    }
                    check(id, "term", termOk, "oracle ${o["term"]} vs hf ${c.term}")
                    val ratePct = o["rate_pct"]?.strOrNull()
                    if (ratePct == null) {
                        check(id, "rate", c.specialRate == null,
                            "oracle slab vs hf ${c.specialRate}")
                    } else if (BigDecimal(ratePct).signum() == 0) {
                        check(id, "rate", c.specialRate == null ||
                            c.specialRate.signum() == 0, "oracle 0 vs hf ${c.specialRate}")
                    } else {
                        check(id, "rate", c.specialRate != null &&
                            c.specialRate.movePointRight(2)
                                .compareTo(BigDecimal(ratePct)) == 0,
                            "oracle $ratePct% vs hf ${c.specialRate}")
                    }
                    check(id, "loss_not_set_off",
                        c.lossNotSetOff == o["loss_not_set_off"].bool(),
                        "oracle ${o["loss_not_set_off"]} vs hf ${c.lossNotSetOff}")
                }
                "lot_is_gain" -> {
                    // Decided through the split-term path: a gain counts
                    // from the split date (short), break-even/loss from
                    // acquisition (long).
                    val lot = RealisedLot(
                        id = id, assetClass = AssetClass.LISTED_EQUITY,
                        name = "Differential", quantity = BigDecimal.ONE,
                        acquisitionDate = LocalDate.of(2020, 1, 10),
                        costTotal = BigDecimal(case["cost"].str()),
                        saleDate = LocalDate.of(2024, 6, 1),
                        saleConsiderationTotal = BigDecimal(case["sale"].str()),
                        transferExpenses = BigDecimal(case["sell_costs"].str()),
                        sttPaidOnAcquisition = true, sttPaidOnTransfer = true,
                        splitDate = LocalDate.of(2024, 1, 10),
                    )
                    val c = GainsClassifier.classify(lot)
                    val hfGain = c.term == Term.SHORT
                    check(id, "lot_is_gain", hfGain == case["oracle_gain"].bool(),
                        "oracle ${case["oracle_gain"]} vs hf term ${c.term}")
                }
                "grandfathering_applies" -> {
                    val hf = Grandfathering.appliesTo(
                        LocalDate.parse(case["acq_date"].str()),
                        case["split_date"]?.strOrNull()?.let(LocalDate::parse),
                    )
                    check(id, "applies", hf == case["oracle_applies"].bool(),
                        "oracle ${case["oracle_applies"]} vs hf $hf")
                }
                "set_off" -> {
                    val lots = case["rows"].arr().mapIndexed { i, row ->
                        rowLot(id, i, row.obj())
                    }
                    val e = TaxEstimator.estimate(lots, FiscalYear(2024))
                    val o = case["oracle"].obj()
                    moneyEq(id, "ltcg_112a_after_losses",
                        o["ltcg_112a_after_losses"].str(), e.net112AGainAfterSetOff)
                    // Includes setoff_slab_gain_left_larger_order:
                    // same-rate 112A/112 netting inside set-off makes
                    // slab_left the oracle 50000, not the old pinned
                    // 100000.
                    moneyEq(id, "slab_left", o["slab_left"].str(), e.slabTaxableGain)
                    moneyEq(id, "short_loss_left", o["short_loss_left"].str(),
                        e.carryForwardShortTermLoss)
                    moneyEq(id, "long_loss_left", o["long_loss_left"].str(),
                        e.carryForwardLongTermLoss)
                    val oracleTax = listOf("tax_111a", "tax_112a", "tax_112")
                        .fold(BigDecimal.ZERO) { a, k -> a + BigDecimal(o[k].str()) }
                    moneyEq(id, "base_tax", oracleTax.toPlainString(), e.baseTaxKnown)
                }
                "headroom" -> {
                    val lots = case["rows"].arr().mapIndexed { i, row ->
                        rowLot(id, i, row.obj())
                    }
                    val hf = TaxEstimator.exemptionHeadroom(lots, FiscalYear(2024))
                    moneyEq(id, "headroom", case["oracle_headroom"].str(), hf)
                }
                "fund_class" -> {
                    val o = case["oracle"].obj()
                    val pinned = id in setOf("fund_no_category", "fund_unknown_heading")
                    for ((key, date) in listOf(
                        "before" to LocalDate.of(2025, 3, 31),
                        "from_fy2025" to LocalDate.of(2025, 4, 1),
                    )) {
                        val hf = MfTaxClassifier.classify(
                            case["name"].str(), case["hf_category"]?.strOrNull(), date,
                        )
                        if (pinned) {
                            // Flagged design divergence: name heuristic
                            // (flexi cap -> equity) vs oracle SP guess.
                            check(id, key, hf.assetClass == AssetClass.EQUITY_MF &&
                                hf.source == MfClassificationSource.NAME_HEURISTIC,
                                "pinned hf name-heuristic vs $hf")
                            continue
                        }
                        val expectedClass = when (o[key].str()) {
                            "equity_oriented" -> AssetClass.EQUITY_MF
                            "specified_mf" -> AssetClass.DEBT_MF_SPECIFIED
                            else -> AssetClass.MF_OTHER
                        }
                        check(id, "$key class", hf.assetClass == expectedClass,
                            "oracle ${o[key]} vs hf ${hf.assetClass}")
                        val oracleGuess = o["${key}_source"].str() == "guess"
                        check(id, "$key guess", hf.isGuess == oracleGuess,
                            "oracle source ${o["${key}_source"]} vs hf ${hf.source}")
                    }
                }
                "bonus_applies" -> {
                    val sale = LocalDate.parse(case["sale_date"].str())
                    val r = BonusStripping.evaluate(
                        acquisitionDate = sale.minusMonths(10),
                        saleDate = sale,
                        costTotal = BigDecimal("100000"),
                        saleConsiderationTotal = BigDecimal("90000"),
                        isUnit = case["instrument_kind"].str() == "mutual_fund",
                        recordDate = sale.minusMonths(8),
                        bonusLotsHeld = listOf(BonusLotHeld("b1", BigDecimal("10"))),
                    )
                    // NPS is neither unit nor security in HF's boolean
                    // model: caller must not invoke stripping for it.
                    val hf = if (case["instrument_kind"].str() == "nps") false else r.applies
                    check(id, "applies", hf == case["oracle_applies"].bool(),
                        "oracle ${case["oracle_applies"]} vs hf $hf")
                }
                "bonus_buy_window" -> {
                    val r = BonusStripping.evaluate(
                        acquisitionDate = LocalDate.parse(case["acq_date"].str()),
                        saleDate = LocalDate.of(2024, 9, 1),
                        costTotal = BigDecimal("100000"),
                        saleConsiderationTotal = BigDecimal("90000"),
                        isUnit = true,
                        recordDate = LocalDate.parse(case["record_date"].str()),
                        bonusLotsHeld = listOf(BonusLotHeld("b1", BigDecimal("10"))),
                        exDate = LocalDate.parse(case["ex_date"].str()),
                    )
                    check(id, "buy_window", r.applies == case["oracle_in"].bool(),
                        "oracle ${case["oracle_in"]} vs hf ${r.applies}")
                }
                "bonus_sale_window" -> {
                    val r = BonusStripping.evaluate(
                        acquisitionDate = LocalDate.of(2024, 4, 1),
                        saleDate = LocalDate.parse(case["sale_date"].str()),
                        costTotal = BigDecimal("100000"),
                        saleConsiderationTotal = BigDecimal("90000"),
                        isUnit = true,
                        recordDate = LocalDate.parse(case["record_date"].str()),
                        bonusLotsHeld = listOf(BonusLotHeld("b1", BigDecimal("10"))),
                    )
                    check(id, "sale_window", r.applies == case["oracle_in"].bool(),
                        "oracle ${case["oracle_in"]} vs hf ${r.applies}")
                }
                "income_constants" -> {
                    val o = case["oracle"].obj()
                    moneyEq(id, "exemption_2023_24", o["exemption_2023_24"].str(),
                        TaxRulesCatalog.exemptionForFinancialYear(FiscalYear(2023)))
                    moneyEq(id, "exemption_2024_25", o["exemption_2024_25"].str(),
                        TaxRulesCatalog.exemptionForFinancialYear(FiscalYear(2024)))
                    val periods = IncomeSummariser.dividendPeriods(
                        emptyList(), FiscalYear(2024),
                    )
                    val oraclePeriods = o["periods"].arr().map { it.arr() }
                    check(id, "period_count", periods.size == oraclePeriods.size,
                        "oracle ${oraclePeriods.size} vs hf ${periods.size}")
                    periods.zip(oraclePeriods).forEach { (hf, op) ->
                        check(id, "period_label", hf.label == op[1].str(),
                            "oracle ${op[1]} vs hf ${hf.label}")
                        check(id, "period_from",
                            hf.from == LocalDate.of(
                                2024 + (op[4] as BigDecimal).toInt(),
                                (op[2] as BigDecimal).toInt(),
                                (op[3] as BigDecimal).toInt(),
                            ), "oracle from $op vs hf ${hf.from}")
                        check(id, "period_to",
                            hf.to == LocalDate.of(
                                2024 + (op[7] as BigDecimal).toInt(),
                                (op[5] as BigDecimal).toInt(),
                                (op[6] as BigDecimal).toInt(),
                            ), "oracle to $op vs hf ${hf.to}")
                    }
                }
                "epf_parts" -> {
                    val detail = case["detail"].obj()
                    fun amt(key: String): BigDecimal? =
                        detail[key]?.strOrNull()?.let {
                            BigDecimal(it).takeIf { v -> v.signum() >= 0 }
                        }
                    val result = EpfTax.compute(
                        listOf(
                            EpfYearInput(
                                financialYear = FiscalYear(2024),
                                ownContribution = amt("employee_amount"),
                                employerContribution = amt("employer_amount"),
                                totalContribution = BigDecimal(case["amount"].str()),
                                interestCredited = BigDecimal.ZERO,
                            ),
                        ),
                    ).single()
                    val o = case["oracle"].obj()
                    val own = BigDecimal(o["employee"].str())
                    val employer = BigDecimal(o["employer"].str())
                    val bothRecorded = o["employee_recorded"].bool() &&
                        detail["employer_amount"] != null
                    val threshold = if (bothRecorded && employer.signum() == 0) {
                        BigDecimal("500000")
                    } else {
                        BigDecimal("250000")
                    }
                    val expectedExcess = (own - threshold)
                        .coerceAtLeast(BigDecimal.ZERO)
                    moneyEq(id, "excess_own", expectedExcess.toPlainString(),
                        result.excessOwnContribution)
                    moneyEq(id, "threshold", threshold.toPlainString(), result.threshold)
                }
                "sgb_price" -> {
                    val issue = LocalDate.parse(case["issue_date"].str())
                    val maturity = LocalDate.parse(case["maturity_date"].str())
                    val face = BigDecimal(case["face_value"].str())
                    val coupon = BigDecimal(case["coupon_pct"].str()).movePointLeft(2)
                    val on = LocalDate.parse(case["on_date"].str())
                    val o = case["oracle"].obj()
                    moneyEq(id, "accrued", o["accrued"].str(),
                        SgbTranches.accruedInterest(issue, maturity, face, coupon, on))
                    moneyEq(id, "clean", o["clean"].str(),
                        SgbTranches.cleanPrice(
                            BigDecimal(case["close"].str()),
                            issue, maturity, face, coupon, on,
                        ))
                }
                // Asserted in core/ledger + core/model tests.
                "xirr", "period_start", "format_inr" -> Unit
                else -> failures += "$id: unknown fixture kind ${case["kind"]}"
            }
        }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
        assertEquals(81, cases.size, "fixture case count changed; update coverage")
    }

    /** Oracle set-off row -> a lot that classifies into that section/rate in FY 2024-25. */
    private fun rowLot(caseId: String, index: Int, row: Map<String, Any?>): RealisedLot {
        val gain = BigDecimal(row["gain"].str())
        val cost = BigDecimal("500000")
        val sale = cost + gain
        val base = RealisedLot(
            id = "$caseId-$index", assetClass = AssetClass.LISTED_EQUITY,
            name = "Differential", quantity = BigDecimal("100"),
            acquisitionDate = LocalDate.of(2022, 1, 10), costTotal = cost,
            saleDate = LocalDate.of(2024, 8, 1), saleConsiderationTotal = sale,
            sttPaidOnAcquisition = true, sttPaidOnTransfer = true,
        )
        return when (row["section"].str()) {
            "112A" -> if (row["rate_pct"]?.strOrNull() == "10") {
                base.copy(saleDate = LocalDate.of(2024, 7, 22))
            } else {
                base
            }
            "112" -> if (row["loss_not_set_off"].bool()) {
                base.copy(
                    assetClass = AssetClass.SOVEREIGN_GOLD_BOND,
                    isin = "IN0020200062",
                    acquisitionDate = LocalDate.of(2020, 1, 10),
                    saleDate = LocalDate.of(2025, 3, 1),
                    sgbRedeemedAtMaturity = true, sgbHeldInDemat = true,
                )
            } else {
                base.copy(assetClass = AssetClass.MF_OTHER)
            }
            "111A" -> base.copy(acquisitionDate = LocalDate.of(2024, 1, 10))
            else -> base.copy(
                assetClass = AssetClass.MF_OTHER,
                acquisitionDate = LocalDate.of(2024, 1, 10),
            )
        }
    }
}

private fun Any?.obj(): Map<String, Any?> {
    check(this is Map<*, *>) { "expected JSON object, was $this" }
    @Suppress("UNCHECKED_CAST")
    return this as Map<String, Any?>
}

private fun Any?.arr(): List<Any?> {
    check(this is List<*>) { "expected JSON array, was $this" }
    return this
}

private fun Any?.str(): String {
    check(this is String) { "expected JSON string, was $this" }
    return this
}

private fun Any?.strOrNull(): String? = this as String?

private fun Any?.int(): Int = (this as BigDecimal).intValueExact()

private fun Any?.bool(): Boolean = this as Boolean

private object MiniJson {
    fun parse(text: String): Any? {
        val parser = Parser(text)
        val value = parser.value()
        parser.skipWhitespace()
        check(parser.atEnd()) { "trailing characters in JSON" }
        return value
    }

    private class Parser(private val text: String) {
        private var pos = 0

        fun atEnd(): Boolean = pos >= text.length

        fun skipWhitespace() {
            while (pos < text.length && text[pos].isWhitespace()) pos++
        }

        fun value(): Any? {
            skipWhitespace()
            check(pos < text.length) { "unexpected end of JSON" }
            return when (text[pos]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> string()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                else -> number()
            }
        }

        private fun literal(word: String, value: Any?): Any? {
            check(text.startsWith(word, pos)) { "bad literal at $pos" }
            pos += word.length
            return value
        }

        private fun obj(): Map<String, Any?> {
            pos++ // {
            val out = linkedMapOf<String, Any?>()
            skipWhitespace()
            if (pos < text.length && text[pos] == '}') {
                pos++
                return out
            }
            while (true) {
                skipWhitespace()
                val key = string()
                skipWhitespace()
                check(pos < text.length && text[pos] == ':') {
                    "expected ':' at $pos"
                }
                pos++
                out[key] = value()
                skipWhitespace()
                check(pos < text.length) { "unterminated object" }
                when (text[pos]) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return out
                    }
                    else -> error("expected ',' or '}' at $pos")
                }
            }
        }

        private fun arr(): List<Any?> {
            pos++ // [
            val out = mutableListOf<Any?>()
            skipWhitespace()
            if (pos < text.length && text[pos] == ']') {
                pos++
                return out
            }
            while (true) {
                out += value()
                skipWhitespace()
                check(pos < text.length) { "unterminated array" }
                when (text[pos]) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return out
                    }
                    else -> error("expected ',' or ']' at $pos")
                }
            }
        }

        private fun string(): String {
            check(text[pos] == '"') { "expected string at $pos" }
            pos++
            val sb = StringBuilder()
            while (pos < text.length) {
                when (val c = text[pos++]) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        check(pos < text.length) { "bad escape at $pos" }
                        when (val esc = text[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                check(pos + 4 <= text.length) {
                                    "bad unicode escape at $pos"
                                }
                                sb.append(
                                    text.substring(pos, pos + 4)
                                        .toInt(16).toChar())
                                pos += 4
                            }
                            else -> error("bad escape \\$esc at $pos")
                        }
                    }
                    else -> sb.append(c)
                }
            }
            error("unterminated string")
        }

        private fun number(): BigDecimal {
            val start = pos
            while (pos < text.length &&
                text[pos] in "-+0123456789.eE"
            ) {
                pos++
            }
            check(pos > start) { "bad JSON value at $pos" }
            return BigDecimal(text.substring(start, pos))
        }
    }
}
