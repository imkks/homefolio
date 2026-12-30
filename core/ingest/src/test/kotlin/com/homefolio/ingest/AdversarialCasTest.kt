package com.homefolio.ingest

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate

/**
 * STREAM D adversarial critique, round 1 (v0.3.9 parsers).
 *
 * Every test states the EXPECTED-CORRECT behaviour field-by-field, derived
 * from the Chavanni oracle's MFCentral classifier/reconciler (wrapped
 * narrations, dash placeholders, page-break dedup only when the printed
 * balance does not move, opening + transactions = closing, zero-unit
 * admin/tax rows, generic IDCW with positive units = reinvestment) and
 * from this module's own locked conventions (unknown = null, sign lives
 * in TxType, low confidence must surface in review, raw PAN never stored).
 *
 * "CURRENT: FAIL/PASS" is by code reading only; no build was run for this
 * file. Failing tests are evidence for the fixing streams, not mistakes.
 * All data synthetic; PANs are the fixtures' fake PANs.
 */
class AdversarialCasTest {

    private fun bd(expected: String, actual: BigDecimal?) =
        assertTrue(
            actual != null && BigDecimal(expected).compareTo(actual) == 0,
            "expected $expected got $actual",
        )

    private fun List<String>.anyContains(needle: String): Boolean =
        any { it.contains(needle, ignoreCase = true) }

    private fun mfCas(body: String): ParseResult = MutualFundCasParser.parse(
        """
        CAMS Consolidated Account Statement
        PAN: ABCDE1234F
        Period: 01-Apr-2023 to 31-Mar-2024
        """.trimIndent() + "\n" + body.trimIndent(),
    )

    private fun block(rows: String): String =
        "Folio No: 12345678\n" +
            "INF000A00001 - Synthetic Flexi Cap Fund Direct Growth\n" +
            rows.trimIndent()

    // ============================================================ columns

    // CURRENT: FAIL. txPattern's lazy description absorbs "1 00", so the
    // amount group reads "000.00" = 0; the amount-vs-units*NAV sanity check
    // is skipped for amount 0, so a Rs 1,00,000 purchase imports as
    // amount 0, quantity 1000, confidence 0.9, no warning.
    @Test
    fun `space grouped indian amount is not read as zero`() {
        val result = mfCas(
            block(
                """
                Opening Unit Balance: 0.000
                01-Apr-2023 Purchase 1 00 000.00 1,000.000 100.0000 1,000.000
                Closing Unit Balance: 1,000.000
                """,
            ),
        )
        val tx = result.transactions.single()
        assertEquals(TxType.PURCHASE, tx.type)
        bd("100000.00", tx.amount)
        bd("1000.000", tx.quantity)
        bd("100.0000", tx.price)
        assertEquals("INF000A00001", tx.instrument.isin)
    }

    // CURRENT: PASS (pin). Comma-grouped crore amounts already parse.
    @Test
    fun `indian grouping crore amount units and balance parse exactly`() {
        val result = mfCas(
            block(
                """
                Opening Unit Balance: 0.000
                01-Apr-2023 Purchase 1,00,00,000.00 1,00,000.000 100.0000 1,00,000.000
                Closing Unit Balance: 1,00,000.000
                NAV on 31-Mar-2024: INR 100.0000 Valuation: INR 1,00,00,000.00
                """,
            ),
        )
        val tx = result.transactions.single()
        assertEquals(TxType.PURCHASE, tx.type)
        bd("10000000.00", tx.amount)
        bd("100000.000", tx.quantity)
        bd("100.0000", tx.price)
        bd("100000.000", result.holdings.single().quantity)
        bd("10000000.00", result.holdings.single().currentValue)
    }

    // CURRENT: FAIL. A fifth numeric column (stamp duty between amount
    // and units) shifts every group left: description absorbs the real
    // amount, amount reads 0.25, and the row imports at confidence 0.9
    // with only a mismatch warning. Expected: amount 5000, charges 0.25.
    @Test
    fun `extra stamp duty column does not become the amount`() {
        val result = mfCas(
            block(
                """
                Opening Unit Balance: 100.000
                01-Apr-2023 Purchase 5,000.00 0.25 50.000 100.0000 150.000
                Closing Unit Balance: 150.000
                """,
            ),
        )
        val tx = result.transactions.single()
        assertEquals(TxType.PURCHASE, tx.type)
        bd("5000.00", tx.amount)
        bd("0.25", tx.charges)
        bd("50.000", tx.quantity)
        bd("100.0000", tx.price)
    }

    // CURRENT: FAIL. NAV/units columns swapped: amount = units x NAV is
    // commutative, so the sanity check passes; opening balance is never
    // read and the per-row balance delta is never reconciled, so
    // quantity 100 / price 50 imports at confidence 0.9 with no warning
    // even though opening 100 + 100 != printed balance 150.
    @Test
    fun `swapped nav and units columns are flagged by balance delta`() {
        val result = mfCas(
            block(
                """
                Opening Unit Balance: 100.000
                01-Apr-2023 Purchase 5,000.00 100.0000 50.000 150.000
                Closing Unit Balance: 150.000
                """,
            ),
        )
        val tx = result.transactions.single()
        assertTrue(
            tx.warnings.anyContains("balance") || tx.warnings.anyContains("column"),
            "swapped columns must be flagged, warnings=${tx.warnings}",
        )
        assertTrue(tx.confidence <= 0.7, "confidence ${tx.confidence} must be low")
    }

    // CURRENT: FAIL. Opening balance is parsed by nobody. With no balance
    // column, a missing/misread row is undetectable: opening 100 +
    // purchase 50 != closing 200 produces no warning anywhere.
    @Test
    fun `opening plus transactions reconciles to closing without balance column`() {
        val result = mfCas(
            block(
                """
                Opening Unit Balance: 100.000
                01-Apr-2023 Purchase 5,000.00 50.000 100.0000
                Closing Unit Balance: 200.000
                NAV on 31-Mar-2024: INR 100.0000 Valuation: INR 20,000.00
                """,
            ),
        )
        val holding = result.holdings.single { it.rawFields["holdingKind"] == "closing" }
        bd("200.000", holding.quantity)
        assertTrue(
            holding.warnings.anyContains("opening") ||
                holding.warnings.anyContains("reconcil") ||
                result.warnings.anyContains("opening"),
            "opening+txns != closing must warn, holding warnings=${holding.warnings}",
        )
    }

    // CURRENT: FAIL. Dash placeholders (oracle: explicit dash slots) are
    // not numeric tokens: both rows are dropped as unrecognised instead
    // of bonus qty 13.5 / IDCW payout amount 714 with unknown NAV.
    @Test
    fun `dash placeholders for amount units and nav still parse`() {
        val result = mfCas(
            block(
                """
                Opening Unit Balance: 100.000
                01-Apr-2023 Bonus Units Allotted - 13.500 100.0000 113.500
                15-Jun-2023 IDCW Payout 714.00 - - 113.500
                Closing Unit Balance: 113.500
                """,
            ),
        )
        assertEquals(2, result.transactions.size, "warnings=${result.warnings}")
        val bonus = result.transactions[0]
        assertEquals(TxType.CORPORATE_ACTION, bonus.type)
        assertNull(bonus.amount)
        bd("13.500", bonus.quantity)
        bd("100.0000", bonus.price)
        val payout = result.transactions[1]
        assertEquals(TxType.DIVIDEND, payout.type)
        bd("714.00", payout.amount)
        assertNull(payout.quantity)
        assertNull(payout.price)
    }

    // CURRENT: FAIL. "( 5,000.00 )" is absorbed into the description and
    // amount/units/NAV all shift (amount 50, units 100, NAV 150);
    // parenthesised NAV and trailing-minus rows are dropped outright.
    @Test
    fun `spaced parentheses parenthesised nav and trailing minus parse`() {
        val result = mfCas(
            block(
                """
                Opening Unit Balance: 100.000
                01-Apr-2023 Purchase ( 5,000.00 ) 50.000 100.0000 150.000
                02-Apr-2023 Purchase 5,000.00 50.000 (100.0000) 200.000
                03-Apr-2023 Redemption 2,200.00- 20.000- 110.0000 180.000
                Closing Unit Balance: 180.000
                """,
            ),
        )
        assertEquals(3, result.transactions.size, "warnings=${result.warnings}")
        bd("5000.00", result.transactions[0].amount)
        bd("50.000", result.transactions[0].quantity)
        bd("100.0000", result.transactions[0].price)
        bd("5000.00", result.transactions[1].amount)
        bd("50.000", result.transactions[1].quantity)
        bd("100.0000", result.transactions[1].price)
        assertEquals(TxType.REDEMPTION, result.transactions[2].type)
        bd("2200.00", result.transactions[2].amount)
        bd("20.000", result.transactions[2].quantity)
        bd("110.0000", result.transactions[2].price)
    }

    // CURRENT: FAIL. Amount parenthesised but units positive: CAS sign
    // logic only looks at units, so the contradiction imports silently
    // at confidence 0.9. Balance 100 -> 150 proves units really rose;
    // expected PURCHASE plus a sign warning and low confidence.
    @Test
    fun `parenthesised amount with positive units is flagged not silent`() {
        val result = mfCas(
            block(
                """
                Opening Unit Balance: 100.000
                01-Apr-2023 Purchase (5,000.00) 50.000 100.0000 150.000
                Closing Unit Balance: 150.000
                """,
            ),
        )
        val tx = result.transactions.single()
        assertEquals(TxType.PURCHASE, tx.type)
        bd("5000.00", tx.amount)
        bd("50.000", tx.quantity)
        assertTrue(
            tx.warnings.anyContains("sign") || tx.warnings.anyContains("parenthes"),
            "sign contradiction must warn, warnings=${tx.warnings}",
        )
        assertTrue(tx.confidence <= 0.7, "confidence ${tx.confidence} must be low")
    }

    // ============================================================ wrapping

    // CURRENT: FAIL. Wrapped scheme name: second line is silently
    // ignored, name truncates to "...Flexi Cap Fund" without the option.
    @Test
    fun `wrapped scheme name is joined not truncated`() {
        val result = mfCas(
            """
            Folio No: 12345678
            INF000A00001 - Synthetic Very Long Flexi Cap Fund
            Direct Growth
            Opening Unit Balance: 0.000
            01-Apr-2023 Purchase 5,000.00 50.000 100.0000 50.000
            Closing Unit Balance: 50.000
            """,
        )
        val tx = result.transactions.single()
        assertEquals(
            "Synthetic Very Long Flexi Cap Fund Direct Growth",
            tx.instrument.name,
        )
        assertEquals("INF000A00001", tx.instrument.isin)
        bd("50.000", tx.quantity)
    }

    // CURRENT: FAIL, silently. Wrapped narration: line 1 has no numbers
    // (ignored), line 2 has no date (not even counted as unrecognised).
    // The whole switch-out vanishes with skippedRows = 0.
    @Test
    fun `wrapped transaction narration is joined not silently dropped`() {
        val result = mfCas(
            block(
                """
                Opening Unit Balance: 100.000
                01-Apr-2023 Switch Out - To Synthetic
                Index Fund (3,300.00) (30.000) 110.0000 70.000
                Closing Unit Balance: 70.000
                """,
            ),
        )
        val tx = result.transactions.single()
        assertEquals(TxType.SWITCH_OUT, tx.type)
        assertEquals(LocalDate.of(2023, 4, 1), tx.tradeDate)
        bd("3300.00", tx.amount)
        bd("30.000", tx.quantity)
        bd("110.0000", tx.price)
        assertTrue(tx.rawType!!.contains("Index Fund"), "rawType=${tx.rawType}")
    }

    // CURRENT: FAIL, silently. One-number cash row and dot-date row:
    // looksLikeTx needs a recognised date AND >= 2 numeric tokens, so
    // neither is imported, counted, or warned about.
    @Test
    fun `amount only idcw row and dot date row are not silently dropped`() {
        val result = mfCas(
            block(
                """
                Opening Unit Balance: 100.000
                01.02.2024 Purchase 5,000.00 50.000 100.0000 150.000
                15-Jun-2023 IDCW Payout 714.00
                Closing Unit Balance: 150.000
                """,
            ),
        )
        assertEquals(2, result.transactions.size, "warnings=${result.warnings}")
        val purchase = result.transactions[0]
        assertEquals(LocalDate.of(2024, 2, 1), purchase.tradeDate)
        bd("50.000", purchase.quantity)
        val payout = result.transactions[1]
        assertEquals(TxType.DIVIDEND, payout.type)
        bd("714.00", payout.amount)
        assertNull(payout.quantity)
    }

    // ===================================================== structural rows

    // CURRENT: FAIL. Dated opening/closing/total rows match txPattern and
    // import as type=null phantom transactions (the dated closing row
    // even sets closingUnits = 15,000 from its amount column).
    @Test
    fun `dated opening closing and total rows are not transactions`() {
        val result = mfCas(
            block(
                """
                Opening Unit Balance: 100.000
                01-Apr-2023 Opening Unit Balance 10,000.00 100.000 100.0000 100.000
                02-Apr-2023 Purchase 5,000.00 50.000 100.0000 150.000
                31-Mar-2024 Closing Unit Balance 15,000.00 150.000 100.0000 150.000
                31-Mar-2024 Total 15,000.00 150.000 100.0000 150.000
                Closing Unit Balance: 150.000
                """,
            ),
        )
        val tx = result.transactions.single()
        assertEquals(TxType.PURCHASE, tx.type)
        bd("50.000", tx.quantity)
        assertTrue(result.skippedRows >= 3, "skipped=${result.skippedRows}")
        bd("150.000", result.holdings.single { it.rawFields["holdingKind"] == "closing" }.quantity)
    }

    // CURRENT: FAIL. Only zero-amount "SIP Cancelled" is treated as
    // administrative. Non-zero cancelled purchase/redemption import as
    // real trades; zero "SIP Registration" imports as a zero purchase.
    @Test
    fun `cancelled trades and sip registration are skipped counted`() {
        val result = mfCas(
            block(
                """
                Opening Unit Balance: 100.000
                01-Apr-2023 Purchase Cancelled 5,000.00 50.000 100.0000 100.000
                02-Apr-2023 Redemption Cancelled (2,200.00) (20.000) 110.0000 100.000
                03-Apr-2023 SIP Registration 0.00 0.000 100.0000 100.000
                04-Apr-2023 Purchase 5,000.00 50.000 100.0000 150.000
                Closing Unit Balance: 150.000
                """,
            ),
        )
        val tx = result.transactions.single()
        assertEquals(TxType.PURCHASE, tx.type)
        assertEquals(LocalDate.of(2023, 4, 4), tx.tradeDate)
        assertTrue(result.skippedRows >= 3, "skipped=${result.skippedRows}")
    }

    // CURRENT: FAIL. Scheme line without ISIN (and a "Scheme:" label with
    // no ISIN line ever) never sets schemeName: transactions lose their
    // instrument identity and the closing holding is silently not emitted.
    @Test
    fun `scheme without isin still names transactions and emits holding`() {
        val result = mfCas(
            """
            Folio No: 12345678
            Synthetic Flexi Cap Fund Direct Growth
            Opening Unit Balance: 0.000
            01-Apr-2023 Purchase 5,000.00 50.000 100.0000 50.000
            Closing Unit Balance: 50.000
            NAV on 31-Mar-2024: INR 120.5000 Valuation: INR 6,025.00
            """,
        )
        val tx = result.transactions.single()
        assertEquals("Synthetic Flexi Cap Fund Direct Growth", tx.instrument.name)
        assertNull(tx.instrument.isin)
        assertEquals("XXXX5678", tx.instrument.folioMasked)
        // Oracle cas_pdf.py:1022-1025: ISIN-less scheme kept by
        // name at full standing (0.9), no confidence penalty —
        // pinned also by CasRobustnessTest/CamsCasPortTest.
        assertEquals(0.9, tx.confidence, 0.001)
        val holding = result.holdings.single()
        bd("50.000", holding.quantity)
        bd("120.5000", holding.price)
        bd("6025.00", holding.currentValue)
    }

    // CURRENT: FAIL, silently. Summary-CAS scheme row with unlabelled
    // quantity/NAV/value columns: no closing/NAV/valuation label matches,
    // so no holding is emitted and nothing warns.
    @Test
    fun `summary scheme row with unlabelled columns emits holding`() {
        val result = mfCas(
            """
            Folio No: 12345678
            INF000A00001 - Synthetic Flexi Cap Fund Direct Growth 130.000 120.5000 15,665.00
            """,
        )
        val holding = result.holdings.single()
        assertEquals("INF000A00001", holding.instrument.isin)
        assertEquals("Synthetic Flexi Cap Fund Direct Growth", holding.instrument.name)
        bd("130.000", holding.quantity)
        bd("120.5000", holding.price)
        bd("15665.00", holding.currentValue)
        assertTrue(holding.confidence <= 0.8, "unlabelled columns must be low confidence")
    }

    // CURRENT: FAIL (name only). NAV/valuation text on the scheme line is
    // extracted for the holding but also left inside the scheme name,
    // breaking name matching; numbers/dates in the real name must stay.
    @Test
    fun `scheme name with year keeps year but drops nav valuation text`() {
        val result = mfCas(
            """
            Folio No: 12345678
            INF000A00001 - Synthetic Target 2030 Fund Direct Growth NAV on 31-Mar-2024: INR 120.5000 Valuation: INR 15,665.00
            Closing Unit Balance: 130.000
            """,
        )
        val holding = result.holdings.single()
        assertEquals("Synthetic Target 2030 Fund Direct Growth", holding.instrument.name)
        bd("130.000", holding.quantity)
        bd("120.5000", holding.price)
        bd("15665.00", holding.currentValue)
    }

    // ============================================================ folio traps

    // CURRENT: FAIL. folioPattern matches the word "Folio" inside a
    // scheme name and captures "Fund" as the folio, flushing the block
    // and stamping folioMasked XXXX on every transaction.
    @Test
    fun `folio word inside scheme name does not hijack the folio`() {
        val result = mfCas(
            """
            Folio No: 12345678
            INF000A00001 - Folio Fund Direct Growth
            Opening Unit Balance: 0.000
            01-Apr-2023 Purchase 5,000.00 50.000 100.0000 50.000
            Closing Unit Balance: 50.000
            """,
        )
        val tx = result.transactions.single()
        assertEquals("XXXX5678", tx.instrument.folioMasked)
        assertEquals("INF000A00001", tx.instrument.isin)
        assertEquals("Folio Fund Direct Growth", tx.instrument.name)
    }

    // CURRENT: FAIL. Folio/PAN scans are only suppressed for strict
    // txPattern rows. An integer-amount fallback row whose narration
    // mentions another folio flushes the scheme block and the row loses
    // its ISIN/name and gains the narration's folio.
    @Test
    fun `folio mentioned in fallback row narration does not reset scheme`() {
        val result = mfCas(
            block(
                """
                Opening Unit Balance: 0.000
                01-Apr-2023 Purchase Folio 99998888 5,000 50 100 50
                Closing Unit Balance: 50.000
                """,
            ),
        )
        val tx = result.transactions.single()
        assertEquals(TxType.PURCHASE, tx.type)
        assertEquals("INF000A00001", tx.instrument.isin)
        assertEquals("XXXX5678", tx.instrument.folioMasked)
        bd("50", tx.quantity)
        bd("5000", tx.amount)
    }

    // casparser FOLIO_LINE_RE preserves leading zeros: folio
    // 012345678 is a different account identity from 12345678
    // (distinct mfIdentityHash), never merged by stripping zeros.
    @Test
    fun `folio repeat with leading zero is a distinct identity`() {
        val result = mfCas(
            block(
                """
                Opening Unit Balance: 0.000
                01-Apr-2023 Purchase 5,000.00 50.000 100.0000 50.000
                Page 2 of 3
                Folio No: 012345678
                01-May-2023 Purchase 5,000.00 50.000 100.0000 100.000
                Closing Unit Balance: 100.000
                """,
            ),
        )
        assertEquals(2, result.transactions.size)
        val hashes = result.transactions.map {
            it.rawFields["mfIdentityHash"]
        }
        assertTrue(hashes.all { it != null })
        assertTrue(hashes[0] != hashes[1], "hashes=$hashes")
        assertTrue(
            result.transactions.all {
                it.instrument.folioMasked!!.endsWith("5678")
            },
        )
    }

    // casparser FOLIO_LINE_RE captures one digit group: spaced
    // groups are not merged, "1234 5678" is folio 1234.
    @Test
    fun `spaced folio digits are not merged`() {
        val result = mfCas(
            """
            Folio No: 1234 5678
            INF000A00001 - Synthetic Flexi Cap Fund Direct Growth
            Opening Unit Balance: 0.000
            01-Apr-2023 Purchase 5,000.00 50.000 100.0000 50.000
            Closing Unit Balance: 50.000
            """,
        )
        val tx = result.transactions.single()
        assertEquals("XXXX", tx.instrument.folioMasked)
        assertEquals(
            mfFolioIdentityHash("Mutual Fund", "1234"),
            tx.rawFields["mfIdentityHash"],
        )
    }

    // ===================================================== type classification

    // CURRENT: FAIL. Bare "IDCW" with positive units is a reinvestment
    // (oracle: generic IDCW + units > 0 = DIVIDEND_REINVEST). mapTxType
    // has no units input and the CAS parser never re-checks, so it
    // imports as DIVIDEND carrying quantity 5 at confidence 0.9.
    @Test
    fun `bare idcw with positive units is dividend reinvestment`() {
        val result = mfCas(
            block(
                """
                Opening Unit Balance: 100.000
                15-Jun-2023 IDCW 650.00 5.000 130.0000 105.000
                Closing Unit Balance: 105.000
                """,
            ),
        )
        val tx = result.transactions.single()
        assertEquals(TxType.DIVIDEND_REINVEST, tx.type)
        bd("650.00", tx.amount)
        bd("5.000", tx.quantity)
        bd("130.0000", tx.price)
    }

    // CURRENT: PASS (pin). Explicit IDCW reinvest vs payout, STP, SWP.
    @Test
    fun `idcw reinvest payout stp out and swp classify exactly`() {
        val result = mfCas(
            block(
                """
                Opening Unit Balance: 100.000
                15-Jun-2023 IDCW Reinvestment 650.00 5.000 130.0000 105.000
                15-Jul-2023 IDCW Payout 714.00 0.000 130.0000 105.000
                01-Aug-2023 STP Out (1,300.00) (10.000) 130.0000 95.000
                01-Sep-2023 SWP - Systematic Withdrawal (1,300.00) (10.000) 130.0000 85.000
                Closing Unit Balance: 85.000
                """,
            ),
        )
        assertEquals(
            listOf(
                TxType.DIVIDEND_REINVEST, TxType.DIVIDEND,
                TxType.SWITCH_OUT, TxType.REDEMPTION,
            ),
            result.transactions.map { it.type },
        )
        bd("5.000", result.transactions[0].quantity)
        assertNull(result.transactions[1].quantity)
        bd("714.00", result.transactions[1].amount)
        bd("10.000", result.transactions[2].quantity)
        bd("10.000", result.transactions[3].quantity)
    }

    // CURRENT: FAIL. "Systematic Transfer Plan - Out/In" matches neither
    // "stp out" nor "transfer out", so the CAS bare-transfer fallback
    // guesses TRANSFER_OUT/IN. A switch leg mislabelled as a transfer
    // loses its taxable-disposal / cost-basis semantics.
    @Test
    fun `systematic transfer plan legs are switches not transfers`() {
        val result = mfCas(
            block(
                """
                Opening Unit Balance: 100.000
                01-Apr-2023 Systematic Transfer Plan - Out (5,000.00) (50.000) 100.0000 50.000
                Closing Unit Balance: 50.000
                """,
            ) + "\n" + """
            Folio No: 87654321
            INF000B00002 - Synthetic Index Fund Direct Growth
            Opening Unit Balance: 0.000
            01-Apr-2023 Systematic Transfer Plan - In 5,000.00 50.000 100.0000 50.000
            Closing Unit Balance: 50.000
            """.trimIndent(),
        )
        assertEquals(TxType.SWITCH_OUT, result.transactions[0].type)
        assertEquals(TxType.SWITCH_IN, result.transactions[1].type)
        bd("5000.00", result.transactions[0].amount)
        bd("50.000", result.transactions[1].quantity)
    }

    // CURRENT: FAIL. mapTxType's administrative list contains "nominee"
    // unconditionally, so a non-zero transmission TO a nominee (oracle:
    // admin only for zero-unit rows) imports unclassified.
    @Test
    fun `transmission to nominee with units is transfer in`() {
        val result = mfCas(
            block(
                """
                Opening Unit Balance: 0.000
                01-Apr-2023 Transmission to Nominee 5,000.00 50.000 100.0000 50.000
                Closing Unit Balance: 50.000
                """,
            ),
        )
        val tx = result.transactions.single()
        assertEquals(TxType.TRANSFER_IN, tx.type)
        bd("50.000", tx.quantity)
        bd("5000.00", tx.amount)
    }

    // CURRENT: FAIL. A lone switch-out leg (counterpart in another
    // AMC/statement) is never flagged as unmatched anywhere in parse or
    // preview, so review cannot tell a half-imported switch from a
    // deliberate exit.
    @Test
    fun `unmatched switch leg is flagged for review`() {
        val result = mfCas(
            block(
                """
                Opening Unit Balance: 100.000
                01-Apr-2023 Switch Out (5,000.00) (50.000) 100.0000 50.000
                Closing Unit Balance: 50.000
                """,
            ),
        )
        assertEquals(TxType.SWITCH_OUT, result.transactions.single().type)
        val preview = buildPreview(result)
        assertTrue(
            preview.warnings.anyContains("unmatched") ||
                result.transactions.single().warnings.anyContains("unmatched"),
            "unmatched switch leg must warn, warnings=${preview.warnings}",
        )
    }

    // ===================================================== holders and PAN

    // CURRENT: FAIL. Second-holder PAN line before the folio re-attributes
    // the whole block to the joint holder; the only warning is a generic
    // "2 PANs" note. Expected: first-holder attribution + joint flag.
    @Test
    fun `joint holder pan does not steal first holder attribution`() {
        val result = CasTextParsers.parseText(
            """
            CAMS Consolidated Account Statement
            First Holder PAN: ABCDE1234F
            Second Holder PAN: FGHIJ5678K
            Period: 01-Apr-2023 to 31-Mar-2024
            Folio No: 12345678
            INF000A00001 - Synthetic Flexi Cap Fund Direct Growth
            Opening Unit Balance: 0.000
            01-Apr-2023 Purchase 5,000.00 50.000 100.0000 50.000
            Closing Unit Balance: 50.000
            """.trimIndent(),
        )
        val tx = result.transactions.single()
        assertEquals("XXXXX1234F", tx.panMasked)
        assertEquals("XXXXX1234F", result.holdings.single().panMasked)
        assertTrue(
            result.warnings.anyContains("joint") ||
                tx.warnings.anyContains("joint"),
            "joint holding must be flagged, warnings=${result.warnings}",
        )
        assertFalse(result.toString().contains("FGHIJ5678K"))
    }

    // CURRENT: FAIL. A nominee PAN line between folio and scheme lines
    // overwrites blockPanMasked at the scheme line, so the nominee
    // becomes the holder of record for every row in the block.
    @Test
    fun `nominee pan between folio and scheme does not become holder`() {
        val result = mfCas(
            """
            Folio No: 12345678
            Nominee PAN: FGHIJ5678K
            INF000A00001 - Synthetic Flexi Cap Fund Direct Growth
            Opening Unit Balance: 0.000
            01-Apr-2023 Purchase 5,000.00 50.000 100.0000 50.000
            Closing Unit Balance: 50.000
            """,
        )
        assertEquals("XXXXX1234F", result.transactions.single().panMasked)
        assertEquals("XXXXX1234F", result.holdings.single().panMasked)
    }

    // CURRENT: FAIL. Minor folio: rows are stamped with the guardian's
    // PAN and nothing flags that this is a minor's folio, so it merges
    // indistinguishably with the guardian's own holdings/tax lots.
    @Test
    fun `minor folio with guardian pan is flagged`() {
        val result = CasTextParsers.parseText(
            """
            CAMS Consolidated Account Statement
            Minor: Baby Synthetic
            Guardian PAN: ABCDE1234F
            Period: 01-Apr-2023 to 31-Mar-2024
            Folio No: 12345678
            INF000A00001 - Synthetic Flexi Cap Fund Direct Growth
            Opening Unit Balance: 0.000
            01-Apr-2023 Purchase 5,000.00 50.000 100.0000 50.000
            Closing Unit Balance: 50.000
            """.trimIndent(),
        )
        val tx = result.transactions.single()
        assertEquals("XXXXX1234F", tx.panMasked)
        assertTrue(
            result.warnings.anyContains("minor") ||
                result.warnings.anyContains("guardian") ||
                tx.warnings.anyContains("minor"),
            "minor/guardian folio must be flagged, warnings=${result.warnings}",
        )
    }

    // CURRENT: FAIL. PAN inside a fallback-row narration is scanned as a
    // holder header (scan suppression only covers strict txPattern rows)
    // and re-attributes the NEXT folio block to the narration's PAN.
    @Test
    fun `pan in narration does not reattribute the next folio block`() {
        val result = mfCas(
            block(
                """
                Opening Unit Balance: 0.000
                01-Apr-2023 Purchase PAN FGHIJ5678K 5,000 50 100 50
                Closing Unit Balance: 50.000
                """,
            ) + "\n" + """
            Folio No: 87654321
            INF000B00002 - Synthetic Index Fund Direct Growth
            Opening Unit Balance: 0.000
            01-May-2023 Purchase 5,000.00 50.000 100.0000 50.000
            Closing Unit Balance: 50.000
            """.trimIndent(),
        )
        assertEquals(2, result.transactions.size)
        assertEquals("XXXXX1234F", result.transactions[0].panMasked)
        assertEquals("XXXXX1234F", result.transactions[1].panMasked)
        assertFalse(result.toString().contains("FGHIJ5678K"))
    }

    // CURRENT: FAIL. Dotted PAN "ABCDE.1234.F" matches neither PAN
    // pattern and leaks verbatim into notes/rawFields/review.
    @Test
    fun `dotted pan in csv notes is masked everywhere`() {
        val csv = """
            date,type,symbol,quantity,price,amount,notes
            2024-04-01,buy,RELIANCE,10,2500.50,25005.00,holder ABCDE.1234.F
        """.trimIndent()
        val result = TabularParsers.parseCsv(csv.toByteArray(), forced = GenericCsvParser)
        assertFalse(result.toString().contains("ABCDE.1234.F"), "dotted PAN leaked")
        assertFalse(result.toString().contains("ABCDE"), "PAN prefix leaked")
    }

    // CURRENT: FAIL. Depository parser has no block protection: a nominee
    // PAN line between holdings rows re-attributes later holdings.
    @Test
    fun `depository nominee pan does not reattribute later holdings`() {
        val result = DepositoryCasParser.parse(
            """
            NSDL Consolidated Account Statement
            PAN: ABCDE1234F
            DP ID: IN300000 Client ID: 12345678
            Period: 01-Apr-2023 to 31-Mar-2024
            Holdings
            INE002A01018 RELIANCE INDUSTRIES LTD 10 2500.50 25005.00
            Nominee PAN: FGHIJ5678K
            INE467B01029 TATA CONSULTANCY SERVICES LTD 5 4100.00 20500.00
            """.trimIndent(),
        )
        assertEquals(2, result.holdings.size)
        assertTrue(result.holdings.all { it.panMasked == "XXXXX1234F" })
        assertFalse(result.toString().contains("FGHIJ5678K"))
    }

    // ===================================================== depository traps

    // CURRENT: FAIL. G-Sec name ends in a maturity year directly before
    // the quantity, so trailing-number capture reads quantity 2033,
    // price 500, value 101.20 (SGB tranches survive only because
    // "SR III" breaks the number run).
    @Test
    fun `gsec maturity year in name is not the quantity`() {
        val result = DepositoryCasParser.parse(
            """
            NSDL Consolidated Account Statement
            PAN: ABCDE1234F
            DP ID: IN300000 Client ID: 12345678
            Period: 01-Apr-2023 to 31-Mar-2024
            Holdings
            IN0020230018 7.18% GS 2033 500 101.20 50600.00
            """.trimIndent(),
        )
        val holding = result.holdings.single()
        assertEquals("IN0020230018", holding.instrument.isin)
        assertTrue(holding.instrument.name!!.contains("2033"))
        bd("500", holding.quantity)
        bd("101.20", holding.price)
        bd("50600.00", holding.currentValue)
    }

    // CURRENT: FAIL, silently. Holdings row without ISIN is ignored with
    // no skipped count or warning (transaction rows without ISIN warn).
    @Test
    fun `depository holding without isin is counted and warned`() {
        val result = DepositoryCasParser.parse(
            """
            NSDL Consolidated Account Statement
            PAN: ABCDE1234F
            DP ID: IN300000 Client ID: 12345678
            Period: 01-Apr-2023 to 31-Mar-2024
            Holdings
            RELIANCE INDUSTRIES LTD 10 2500.50 25005.00
            INE467B01029 TATA CONSULTANCY SERVICES LTD 5 4100.00 20500.00
            """.trimIndent(),
        )
        assertEquals(1, result.holdings.size)
        assertTrue(result.skippedRows >= 1, "skipped=${result.skippedRows}")
        assertTrue(
            result.warnings.anyContains("without an ISIN"),
            "warnings=${result.warnings}",
        )
    }

    // CURRENT: FAIL. Negative depository quantity is absolutised by
    // parseMagnitude with no sign warning; a short/erroneous position
    // becomes a long holding.
    @Test
    fun `negative depository quantity is not silently absolutised`() {
        val result = DepositoryCasParser.parse(
            """
            NSDL Consolidated Account Statement
            PAN: ABCDE1234F
            DP ID: IN300000 Client ID: 12345678
            Period: 01-Apr-2023 to 31-Mar-2024
            Holdings
            INE002A01018 RELIANCE INDUSTRIES LTD -10 2500.50 25005.00
            """.trimIndent(),
        )
        val holding = result.holdings.single()
        assertTrue(
            holding.quantity == null ||
                holding.warnings.anyContains("negative"),
            "negative quantity must be unknown or flagged, qty=${holding.quantity} " +
                "warnings=${holding.warnings}",
        )
        assertTrue(holding.confidence <= 0.6, "confidence ${holding.confidence}")
    }

    // CURRENT: FAIL. Combined statement: MF parser wins detection, the
    // demat holdings line is swallowed as a "scheme" (flushing the MF
    // block) and no demat holding or "section not imported" warning
    // ever appears.
    @Test
    fun `combined mf and demat statement does not swallow demat section`() {
        val result = CasTextParsers.parseText(
            """
            MFCentral Consolidated Account Statement
            PAN: ABCDE1234F
            Period: 01-Apr-2023 to 31-Mar-2024
            Folio No: 12345678
            INF000A00001 - Synthetic Flexi Cap Fund Direct Growth
            Opening Unit Balance: 0.000
            01-Apr-2023 Purchase 5,000.00 50.000 100.0000 50.000
            Closing Unit Balance: 50.000
            Demat Holdings
            INE002A01018 RELIANCE INDUSTRIES LTD 10 2500.50 25005.00
            """.trimIndent(),
        )
        assertEquals(1, result.transactions.size)
        assertEquals("INF000A00001", result.transactions.single().instrument.isin)
        val demat = result.holdings.firstOrNull { it.instrument.isin == "INE002A01018" }
        assertTrue(
            demat != null || result.warnings.anyContains("demat"),
            "demat section must import or warn; holdings=${result.holdings} " +
                "warnings=${result.warnings}",
        )
        if (demat != null) bd("10", demat.quantity)
    }

    // CURRENT: FAIL. Registrar detection is substring-anywhere with
    // KFintech checked before the CAMS default: a CAMS statement whose
    // footer mentions KFintech-serviced schemes is labelled KFINTECH_CAS,
    // corrupting provenance and source-scoped dedup.
    @Test
    fun `footer mention of another registrar does not relabel source`() {
        val result = CasTextParsers.parseText(
            """
            CAMS Consolidated Account Statement
            PAN: ABCDE1234F
            Period: 01-Apr-2023 to 31-Mar-2024
            Folio No: 12345678
            INF000A00001 - Synthetic Flexi Cap Fund Direct Growth
            Opening Unit Balance: 0.000
            01-Apr-2023 Purchase 5,000.00 50.000 100.0000 50.000
            Closing Unit Balance: 50.000
            For schemes serviced by KFintech, please refer to that registrar.
            """.trimIndent(),
        )
        assertEquals(SourceKind.CAMS_CAS, result.source)
        assertEquals(1, result.transactions.size)
    }

    // ===================================================== period and dates

    // CURRENT: FAIL. "From Date: ... To Date: ..." does not match
    // PERIOD_PATTERN (period stays null) and a transaction dated after
    // the period end imports with no warning at confidence 0.9.
    @Test
    fun `from date to date period parses and out of period row flags`() {
        val result = CasTextParsers.parseText(
            """
            CAMS Consolidated Account Statement
            PAN: ABCDE1234F
            From Date: 01-Apr-2023 To Date: 31-Mar-2024
            Folio No: 12345678
            INF000A00001 - Synthetic Flexi Cap Fund Direct Growth
            Opening Unit Balance: 0.000
            01-Apr-2025 Purchase 5,000.00 50.000 100.0000 50.000
            Closing Unit Balance: 50.000
            """.trimIndent(),
        )
        assertEquals(LocalDate.of(2023, 4, 1), result.periodStart)
        assertEquals(LocalDate.of(2024, 3, 31), result.periodEnd)
        val tx = result.transactions.single()
        assertTrue(
            tx.warnings.anyContains("period") || result.warnings.anyContains("period"),
            "out-of-period transaction must warn, warnings=${tx.warnings}",
        )
        assertTrue(tx.confidence <= 0.7, "confidence ${tx.confidence} must be low")
    }

    // CURRENT: PASS (pin). Day-first is the documented Indian convention:
    // 01/02/2024 is 1 Feb, never silently swapped to 2 Jan.
    @Test
    fun `ambiguous slash date is day first`() {
        assertEquals(LocalDate.of(2026, 2, 1), parseDate("01/02/2026"))
        val result = mfCas(
            block(
                """
                Opening Unit Balance: 0.000
                01/02/2024 Purchase 5,000.00 50.000 100.0000 50.000
                Closing Unit Balance: 50.000
                """,
            ),
        )
        assertEquals(
            LocalDate.of(2024, 2, 1),
            result.transactions.single().tradeDate,
        )
    }

    // ===================================================== duplicates

    // CURRENT: PASS (pin). Page-break repeat with the SAME printed
    // balance is one transaction (oracle dedup condition).
    @Test
    fun `page break repeat with same balance is a duplicate`() {
        val result = mfCas(
            block(
                """
                Opening Unit Balance: 0.000
                01-Apr-2023 SIP Purchase 5,000.00 50.000 100.0000 50.000
                Page 2 of 3
                01-Apr-2023 SIP Purchase 5,000.00 50.000 100.0000 50.000
                Closing Unit Balance: 50.000
                """,
            ),
        )
        val preview = buildPreview(result)
        assertEquals(1, preview.newCount)
        assertEquals(1, preview.duplicateCount)
    }

    // CURRENT: FAIL, and contradicts EdgeCasesTest's identical-SIP test.
    // Two same-day SIP mandates print balances 50 then 100: the balance
    // progression proves both are real (oracle dedups only when the
    // balance does not move). The parser discards balance, fingerprint
    // collides, and the second instalment is classified Duplicate and
    // skipped by the default commit plan.
    @Test
    fun `identical sips with progressing balance are both new`() {
        val result = mfCas(
            block(
                """
                Opening Unit Balance: 0.000
                01-Apr-2023 SIP Purchase 5,000.00 50.000 100.0000 50.000
                01-Apr-2023 SIP Purchase 5,000.00 50.000 100.0000 100.000
                Closing Unit Balance: 100.000
                """,
            ),
        )
        val preview = buildPreview(result)
        assertEquals(2, preview.newCount)
        assertEquals(0, preview.duplicateCount)
    }

    // CURRENT: FAIL. Duplicate page for folio A repeated after folio B:
    // transactions dedup, but holdings are never deduped in preview or
    // commit plan, so folio A's holding snapshot appears twice.
    @Test
    fun `repeated folio block does not duplicate its holding`() {
        val folioA = block(
            """
            Opening Unit Balance: 0.000
            01-Apr-2023 Purchase 5,000.00 50.000 100.0000 50.000
            Closing Unit Balance: 50.000
            """,
        )
        val folioB = """
            Folio No: 87654321
            INF000B00002 - Synthetic Index Fund Direct Growth
            Opening Unit Balance: 0.000
            01-Apr-2023 Purchase 5,000.00 50.000 100.0000 50.000
            Closing Unit Balance: 50.000
            """.trimIndent()
        val result = mfCas(folioA + "\n" + folioB + "\n" + folioA)
        val preview = buildPreview(result)
        assertEquals(2, preview.newCount)
        assertEquals(1, preview.duplicateCount)
        assertEquals(2, preview.holdings.size, "holdings=${preview.holdings}")
    }

    // CURRENT: FAIL. Holder comparison uses only the last 4 digits, so
    // folios ...5678 of different lengths and PANs sharing digits but
    // differing in the final letter are treated as the same holder and
    // an identical SIP in the other folio is swallowed as a duplicate.
    @Test
    fun `last four digit holder collisions are not duplicates`() {
        fun sip(folio: String, pan: String) = ParsedTransaction(
            source = SourceKind.CAMS_CAS,
            instrument = InstrumentRef(
                isin = "INF000A00001",
                name = "Synthetic Flexi Cap Fund",
                folioMasked = folio,
            ),
            type = TxType.PURCHASE,
            tradeDate = LocalDate.of(2024, 4, 1),
            quantity = BigDecimal("50.000"),
            price = BigDecimal("100.00"),
            amount = BigDecimal("5000.00"),
            currency = "INR",
            panMasked = pan,
        )
        val folioCollision = buildPreview(
            ParseResult(
                SourceKind.CAMS_CAS,
                listOf(sip("XXX5678", "XXXXX1234F"), sip("XXXXX5678", "XXXXX1234F")),
            ),
        )
        assertEquals(0, folioCollision.duplicateCount)
        val panCollision = buildPreview(
            ParseResult(
                SourceKind.CAMS_CAS,
                listOf(sip("XXXX5678", "XXXXX1234F"), sip("XXXX5678", "XXXXX1234K")),
            ),
        )
        assertEquals(0, panCollision.duplicateCount)
    }

    // CURRENT: FAIL. Near-match dedup ignores currency: a USD row and an
    // INR row with identical numbers classify as Duplicate even though
    // differingFields (external-id path only) knows currency matters.
    @Test
    fun `same numbers in different currency are not duplicates`() {
        fun tx(currency: String) = ParsedTransaction(
            source = SourceKind.GENERIC_CSV,
            instrument = InstrumentRef(isin = "US0378331005", name = "Synthetic Foreign"),
            type = TxType.BUY,
            tradeDate = LocalDate.of(2024, 4, 1),
            quantity = BigDecimal("10"),
            price = BigDecimal("150.00"),
            amount = BigDecimal("1500.00"),
            currency = currency,
        )
        val preview = buildPreview(
            ParseResult(SourceKind.GENERIC_CSV, listOf(tx("USD"), tx("INR"))),
        )
        assertEquals(0, preview.duplicateCount)
        assertEquals(2, preview.newCount + preview.conflictCount)
    }

    // CURRENT: FAIL. Commit plan inserts every New row, including
    // type=null / date=null garbage (footer lines, unclassified rows)
    // at confidence 0, unless the user manually excludes each one.
    @Test
    fun `commit plan does not insert unclassified dateless rows`() {
        val garbage = ParsedTransaction(
            source = SourceKind.GENERIC_CSV,
            rawType = "Disclaimer: this statement is computer generated",
            confidence = 0.0,
            warnings = listOf("Transaction type not recognised"),
        )
        val preview = buildPreview(ParseResult(SourceKind.GENERIC_CSV, listOf(garbage)))
        val plan = buildCommitPlan(preview)
        assertTrue(plan.entries.isEmpty(), "entries=${plan.entries}")
        assertEquals(1, plan.skipped.size)
    }

    // ===================================================== confidence

    // CURRENT: FAIL. Warnings never reduce confidence: amount-vs-units*NAV
    // mismatch and zero-quantity purchase both sit at 0.9, so any
    // review UI sorting/filtering by confidence buries them.
    @Test
    fun `material warnings cap confidence`() {
        val mismatch = mfCas(
            block(
                """
                Opening Unit Balance: 0.000
                01-Apr-2023 Purchase 9,999.00 50.000 100.0000 50.000
                Closing Unit Balance: 50.000
                """,
            ),
        ).transactions.single()
        assertTrue(mismatch.warnings.anyContains("does not match"))
        assertTrue(
            mismatch.confidence <= 0.7,
            "mismatch confidence ${mismatch.confidence} must be low",
        )

        val zero = mfCas(
            block(
                """
                Opening Unit Balance: 100.000
                01-Apr-2023 Purchase 0.00 0.000 100.0000 100.000
                Closing Unit Balance: 100.000
                """,
            ),
        )
        assertTrue(
            zero.transactions.isEmpty() ||
                zero.transactions.single().confidence <= 0.7,
            "zero purchase must be skipped or low confidence: ${zero.transactions}",
        )
    }

    // CURRENT: FAIL. Broker reversal flip is warned but confidence stays
    // 1.0 (default) because finishRow only counts field presence.
    @Test
    fun `broker reversal flip is not full confidence`() {
        val csv = """
            date,type,isin,name,quantity,price,amount,folio
            2024-04-01,Purchase Reversal,INF000A00001,Synthetic Fund,10.000,100.00,1000.00,12345678
        """.trimIndent()
        val tx = TabularParsers.parseCsv(csv.toByteArray(), forced = GenericCsvParser)
            .transactions.single()
        assertEquals(TxType.REDEMPTION, tx.type)
        assertTrue(tx.warnings.anyContains("opposite leg"))
        assertTrue(tx.confidence <= 0.8, "confidence ${tx.confidence} must be capped")
    }

    // ===================================================== tabular traps

    // CURRENT: FAIL. Unquoted Indian grouping splits the amount cell:
    // amount reads "1", the rest shifts into phantom columns, and a
    // Rs 1,00,000 dividend imports as amount 1 at confidence 0.8 (the
    // only warning is a file-level "extra cells kept").
    @Test
    fun `unquoted indian grouping in csv does not import amount one`() {
        val csv = """
            date,type,isin,name,amount
            2024-04-01,dividend,INE002A01018,Reliance Industries,1,00,000.00
        """.trimIndent()
        val result = TabularParsers.parseCsv(csv.toByteArray(), forced = GenericCsvParser)
        val tx = result.transactions.single()
        assertEquals(TxType.DIVIDEND, tx.type)
        assertTrue(
            tx.amount == null || BigDecimal("100000.00").compareTo(tx.amount) == 0,
            "amount must be unknown or 100000, got ${tx.amount}",
        )
        assertTrue(tx.confidence <= 0.7, "confidence ${tx.confidence} must be low")
    }

    // Oracle: reversed/refunded are NOT in the closed status
    // vocabulary (status_columns.py:10-38), so Chavanni neither
    // imports nor skips them — the mapped reader raises a status
    // question and the rows stay pending (mapped.py:403-410,
    // 437-455). Homefolio equivalent: kept unclassified
    // (type null = needs-review) with the status question named,
    // never as a fresh purchase. (Test previously expected a
    // skip, which the oracle does not do.)
    @Test
    fun `csv status reversed does not import as fresh purchase`() {
        val csv = """
            date,type,symbol,quantity,price,amount,status
            2024-04-01,purchase,RELIANCE,10,2500.50,25005.00,Reversed
            2024-04-02,purchase,TCS,5,4100.00,20500.00,Refunded
        """.trimIndent()
        val result = TabularParsers.parseCsv(csv.toByteArray(), forced = GenericCsvParser)
        assertTrue(
            result.transactions.none { it.type == TxType.PURCHASE || it.type == TxType.BUY },
            "reversed/refunded rows must not import as purchases: ${result.transactions}",
        )
        assertEquals(2, result.transactions.size)
        assertTrue(
            result.transactions.all { tx ->
                tx.type == null &&
                    tx.warnings.any { "status question" in it }
            },
            "unknown status must stay unclassified with a question: " +
                "${result.transactions}",
        )
        assertEquals(0, result.skippedRows)
    }

    // CURRENT: FAIL. usableRows only recognises a bare "Total" first
    // cell. "Total for FY...", opening-balance and disclaimer/footer
    // rows all import as phantom transactions.
    @Test
    fun `csv total for period opening balance and footer rows are skipped`() {
        val csv = """
            date,type,symbol,quantity,price,amount
            2024-04-01,buy,RELIANCE,10,2500.50,25005.00
            2024-04-01,Opening Balance,RELIANCE,10,2500.50,25005.00
            Total for FY 2023-24,,,,,45505.00
            Disclaimer: computer generated statement,,,,,
        """.trimIndent()
        val result = TabularParsers.parseCsv(csv.toByteArray(), forced = GenericCsvParser)
        val tx = result.transactions.single()
        assertEquals(TxType.BUY, tx.type)
        bd("25005.00", tx.amount)
        assertTrue(result.skippedRows >= 3, "skipped=${result.skippedRows}")
    }

    // CURRENT: FAIL. Preamble client/PAN lines above the header are
    // turned into warnings and discarded: rows lose account and holder
    // attribution even though the file stated both.
    @Test
    fun `csv preamble client and pan are captured not discarded`() {
        val csv = """
            Client ID: 12345678
            PAN: ABCDE1234F
            date,type,symbol,quantity,price,amount
            2024-04-01,buy,RELIANCE,10,2500.50,25005.00
        """.trimIndent()
        val result = TabularParsers.parseCsv(csv.toByteArray(), forced = GenericCsvParser)
        val tx = result.transactions.single()
        assertEquals("XXXXX1234F", tx.panMasked)
        assertTrue(
            tx.accountMasked?.endsWith("5678") == true,
            "accountMasked=${tx.accountMasked}",
        )
        assertFalse(result.toString().contains("ABCDE1234F"))
    }

    // CURRENT: FAIL. Negative broker price is absolutised silently in
    // every tabular parser (price = parseDecimal(...)?.abs()).
    @Test
    fun `negative broker price is flagged not absolutised`() {
        val csv = """
            symbol,isin,trade_date,exchange,segment,series,trade_type,auction,quantity,price,trade_id,order_id,order_execution_time
            RELIANCE,INE002A01018,2024-04-01,NSE,EQ,EQ,buy,false,10,-2500.50,T3001,O3001,2024-04-01 09:15:00
        """.trimIndent()
        // Chavanni zerodha.py:721-728: price < 0 is a malformed
        // skip, never a null-price commit.
        val result = TabularParsers.parseCsv(csv.toByteArray(), forced = ZerodhaTradebookParser)
        assertEquals(0, result.transactions.size)
        assertEquals(1, result.skippedRows)
        assertTrue(result.warnings.anyContains("malformed quantity/price"))
    }

    // CURRENT: FAIL. parseDecimal("(-5,000.00)") negates an already
    // negative number and returns +5000, so a reversal amount imports
    // as a fresh purchase with no warning.
    @Test
    fun `double negative accounting amount does not become positive purchase`() {
        val csv = """
            date,type,isin,name,quantity,price,amount,folio
            2024-04-01,purchase,INF000A00001,Synthetic Fund,50.000,100.00,"(-5,000.00)",12345678
        """.trimIndent()
        val tx = TabularParsers.parseCsv(csv.toByteArray(), forced = GenericCsvParser)
            .transactions.single()
        assertEquals(TxType.REDEMPTION, tx.type)
        bd("5000.00", tx.amount)
        bd("50.000", tx.quantity)
        assertTrue(tx.warnings.isNotEmpty(), "sign flip must warn")
    }
}
