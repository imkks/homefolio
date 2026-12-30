package com.homefolio.ingest

import java.math.BigDecimal
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue

/**
 * Round 2 parity critique fixes, each pinned to the Chavanni oracle
 * line it transliterates. Synthetic data only.
 */
class ParserParityRound2Test {

    private fun bd(expected: String, actual: BigDecimal?) {
        assertTrue(
            actual != null &&
                actual.compareTo(BigDecimal(expected)) == 0,
            "expected $expected, was $actual",
        )
    }

    // cas_pdf.py:147-187 _merge_scheme_rows: split scheme blocks in
    // one folio merge (units/value summed, cost summed when both
    // rows state a real total cost, first NAV wins).
    @Test
    fun `split scheme blocks merge by folio and isin`() {
        val text = """
            CAMS Consolidated Account Statement
            PAN: $SYNTHETIC_PAN
            Period: 01-Apr-2024 to 31-Mar-2025
            Folio No: 12345678 / 90
            Alpha Flexi Cap Fund - Growth - ISIN: INF000A01001
            Opening Unit Balance: 100.000
            10-Apr-2024 Purchase 10000.00 50.000 200.0000 150.000
            Closing Unit Balance: 150.000
            NAV on 31-Mar-2025: INR 210.0000
            Valuation on 31-Mar-2025: INR 31500.00
            Cost Value: 25000.00
            Alpha Flexi Cap Fund - Growth - ISIN: INF000A01001
            Opening Unit Balance: 20.000
            12-Apr-2024 Purchase 5000.00 25.000 200.0000 45.000
            Closing Unit Balance: 45.000
            NAV on 31-Mar-2025: INR 210.0000
            Valuation on 31-Mar-2025: INR 9450.00
            Cost Value: 8000.00
        """.trimIndent()
        val result = CasTextParsers.parseText(text)
        val closing = result.holdings.filter {
            it.rawFields["holdingKind"] == "closing"
        }
        assertEquals(1, closing.size, "holdings=${result.holdings}")
        bd("195", closing[0].quantity)
        bd("40950.00", closing[0].currentValue)
        bd("33000.00", closing[0].rawFields["costValue"]?.let(::BigDecimal))
        val opening = result.holdings.filter {
            it.rawFields["holdingKind"] == "snapshot-reconcile"
        }
        assertEquals(1, opening.size, "holdings=${result.holdings}")
        bd("120", opening[0].quantity)
        assertEquals(2, result.transactions.size)
    }

    // cas_pdf.py:171-179: cost dropped when either row lacks a real
    // total cost (zero is none).
    @Test
    fun `merged scheme cost dropped when one row has none`() {
        val text = """
            CAMS Consolidated Account Statement
            PAN: $SYNTHETIC_PAN
            Period: 01-Apr-2024 to 31-Mar-2025
            Folio No: 12345678 / 90
            Alpha Flexi Cap Fund - Growth - ISIN: INF000A01001
            Opening Unit Balance: 0.000
            10-Apr-2024 Purchase 10000.00 50.000 200.0000 50.000
            Closing Unit Balance: 50.000
            NAV on 31-Mar-2025: INR 210.0000
            Valuation on 31-Mar-2025: INR 10500.00
            Cost Value: 10000.00
            Alpha Flexi Cap Fund - Growth - ISIN: INF000A01001
            Opening Unit Balance: 0.000
            12-Apr-2024 Purchase 5000.00 25.000 200.0000 25.000
            Closing Unit Balance: 25.000
            NAV on 31-Mar-2025: INR 210.0000
            Valuation on 31-Mar-2025: INR 5250.00
        """.trimIndent()
        val result = CasTextParsers.parseText(text)
        val closing = result.holdings.single {
            it.rawFields["holdingKind"] == "closing"
        }
        bd("75", closing.quantity)
        assertNull(closing.rawFields["costValue"])
        assertNull(closing.averageCost)
        assertEquals("false", closing.rawFields["costKnown"])
    }

    // Transactions concatenate before reversal matching
    // (cas_pdf.py:181-183,1107-1138): a reversal in the second
    // block cancels the leg in the first.
    @Test
    fun `cross block reversal cancels after scheme merge`() {
        val text = """
            CAMS Consolidated Account Statement
            PAN: $SYNTHETIC_PAN
            Period: 01-Apr-2024 to 31-Mar-2025
            Folio No: 12345678 / 90
            Alpha Flexi Cap Fund - Growth - ISIN: INF000A01001
            Opening Unit Balance: 0.000
            10-Apr-2024 Purchase 10000.00 50.000 200.0000 50.000
            Closing Unit Balance: 50.000
            Alpha Flexi Cap Fund - Growth - ISIN: INF000A01001
            Opening Unit Balance: 50.000
            11-Apr-2024 Purchase Reversal (10000.00) (50.000) 200.0000 0.000
            Closing Unit Balance: 0.000
        """.trimIndent()
        val result = CasTextParsers.parseText(text)
        assertEquals(
            0, result.transactions.size,
            "txns=${result.transactions} warnings=${result.warnings}",
        )
    }

    // cas_pdf.py:56-73 BONUS maps to BUY, so stamp duty allocates
    // onto a bonus leg like any buy leg (cas_pdf.py:1074-1079).
    @Test
    fun `stamp duty allocates onto bonus leg`() {
        val text = """
            CAMS Consolidated Account Statement
            PAN: $SYNTHETIC_PAN
            Period: 01-Apr-2024 to 31-Mar-2025
            Folio No: 12345678 / 90
            Alpha Flexi Cap Fund - Growth - ISIN: INF000A01001
            Opening Unit Balance: 100.000
            10-Apr-2024 Bonus Units 0.00 10.000 0.0000 110.000
            10-Apr-2024 Stamp Duty 5.00 0.000 0.0000 110.000
            Closing Unit Balance: 110.000
        """.trimIndent()
        val result = CasTextParsers.parseText(text)
        val bonus = result.transactions.single()
        assertEquals(TxType.CORPORATE_ACTION, bonus.type)
        bd("5.00", bonus.charges)
    }

    // mfcentral_cas.py:935-963: sign-flip reclassification touches
    // only switch/gift/transmission/merger; segregation keeps type.
    @Test
    fun `segregation sign flip keeps segregation type`() {
        val text = """
            CAMS Consolidated Account Statement
            PAN: $SYNTHETIC_PAN
            Period: 01-Apr-2024 to 31-Mar-2025
            Folio No: 12345678 / 90
            Alpha Credit Risk Fund - Growth - ISIN: INF000A01001
            Opening Unit Balance: 100.000
            10-Apr-2024 Segregation of Portfolio 5000.00 25.000 200.0000 75.000
            Closing Unit Balance: 75.000
        """.trimIndent()
        val result = CasTextParsers.parseText(text)
        val txn = result.transactions.single()
        assertEquals(TxType.CORPORATE_ACTION, txn.type)
        bd("25", txn.quantity)
    }

    // cas_pdf.py:1229-1232 summary NAV falls back to cost/close.
    @Test
    fun `summary opening lot nav falls back to cost over units`() {
        val text = """
            CAMS Consolidated Account Summary
            PAN: $SYNTHETIC_PAN
            As on 31-Mar-2025
            Folio No: 12345678 / 90
            Alpha Flexi Cap Fund - Growth - ISIN: INF000A01001
            Closing Unit Balance: 100.000
            Valuation on 31-Mar-2025: INR 21000.00
            Cost Value: 18000.00
        """.trimIndent()
        val result = CasTextParsers.parseText(text)
        val holding = result.holdings.single()
        bd("180.0000", holding.price)
        bd("100", holding.quantity)
    }

    // Positioned MF text: a blank Units cell stays a dash slot, the
    // row still reads amount/nav/balance in their own columns.
    @Test
    fun `mf positioned tab cells keep blank column`() {
        val text = listOf(
            "CAMS Consolidated Account Statement",
            "PAN: $SYNTHETIC_PAN",
            "Period: 01-Apr-2024 to 31-Mar-2025",
            "Folio No: 12345678 / 90",
            "Alpha Flexi Cap Fund - Growth - ISIN: INF000A01001",
            "Opening Unit Balance: 100.000",
            "10-Apr-2024\tPurchase\t10000.00\t50.000\t200.0000\t150.000",
            "Closing Unit Balance: 150.000",
        ).joinToString("\n")
        val result = CasTextParsers.parseText(text)
        val txn = result.transactions.single()
        assertEquals(TxType.PURCHASE, txn.type)
        bd("50", txn.quantity)
        bd("10000.00", txn.amount)
    }

    // Real UDiFF header is SctiesSttlmTxId (oracle fixture
    // cdsl_udiff_iso_sot.csv; key sctiessttlmtxid, cdsl_dpc9.py:692,977).
    // cdsl_dpc9.py:861-1007 ISO guards: wrong Src, short BO id,
    // bad ISIN, unsupported acctTp, unrecognized booking code and
    // a truncated row all skip named; the one clean row imports.
    @Test
    fun `cdsl iso udiff guards skip named`() {
        val head = "Src,BnfclOwnrId,ISIN,AcctTp,BookgNrrtnCd," +
            "SctiesSttlmTxId,TxnId,OrdrRef,CntrBnfclOwnrId,ExecDt," +
            "CdtDbtInd,PossBookd,StmtFrmDt,StmtToDt,TxnDesc,Rmks,RjctnRsnCd"
        fun row(
            bo: String = "1208160000004321",
            isin: String = "INE002A01018",
            acct: String = "CB",
            code: String = "ONCR",
            dc: String = "C",
            qty: String = "10",
            src: String = "CDSL",
        ) = "$src,$bo,$isin,$acct,$code,SET1,TXN1,ORD1," +
            "1208160000009999,2024-04-02,$dc,$qty,2024-04-01," +
            "2024-04-30,Market purchase,,"
        val csv = listOf(
            head,
            row(),
            row(src = "NSDL"),
            row(bo = "120816000000432"),
            row(isin = "INE002A0101"),
            row(acct = "PB"),
            row(acct = "LB", code = "ZZZ"),
            row(dc = "CREDIT"),
            row(qty = "0"),
            "CDSL,1208160000004321,INE002A01018,CB,ONCR,SET1",
        ).joinToString("\n") + "\n"
        val result = TabularParsers.parseCsv(csv.toByteArray())
        assertEquals(1, result.transactions.size, "warnings=${result.warnings}")
        assertEquals(TxType.TRANSFER_IN, result.transactions[0].type)
        assertEquals("SET1", result.transactions[0].externalId)
        assertTrue(result.warnings.any { "unsupported depository source" in it })
        assertTrue(result.warnings.any { "non-CDSL BO ID" in it })
        assertTrue(result.warnings.any { "invalid ISIN" in it })
        assertTrue(result.warnings.any { "unsupported CDSL UDiFF balance type" in it })
        assertTrue(result.warnings.any { "unrecognized booking code" in it })
        assertTrue(result.warnings.any { "unsupported CDSL UDiFF direction" in it })
        assertTrue(result.warnings.any { "malformed CDSL UDiFF SOT row" in it })
        assertTrue(result.warnings.any { "column count mismatch" in it })
    }

    // cdsl_dpc9.py:723-760 narration conflicts: description says
    // bonus, booking code says market -> unclear transfer.
    @Test
    fun `cdsl iso narration conflict is unclear transfer`() {
        val csv = """
            Src,BnfclOwnrId,ISIN,AcctTp,BookgNrrtnCd,SctiesSttlmTxId,TxnId,OrdrRef,CntrBnfclOwnrId,ExecDt,CdtDbtInd,PossBookd,StmtFrmDt,StmtToDt,TxnDesc,Rmks,RjctnRsnCd
            CDSL,1208160000004321,INE002A01018,CB,ONCR,SET1,TXN1,ORD1,,2024-04-02,C,10,2024-04-01,2024-04-30,Bonus issue,,
        """.trimIndent() + "\n"
        val result = TabularParsers.parseCsv(csv.toByteArray())
        val txn = result.transactions.single()
        assertEquals(TxType.TRANSFER_IN, txn.type)
        assertEquals(
            "true",
            txn.rawFields["narration_unclear"],
        )
        assertTrue(txn.warnings.any { "classify in review" in it })
    }

    // cdsl_dpc9.py:812-859 preamble: BO/holder/PAN/period read,
    // reversed period ignored with warning.
    @Test
    fun `cdsl legacy csv preamble holder pan period`() {
        val csv = """
            CDSL Statement of Transactions
            BO ID,1208160000004321
            Client Name,Test Holder
            PAN,$SYNTHETIC_PAN
            Statement Period,01-04-2024 to 31-03-2025
            ISIN,Security Name,Transaction Date,Debit/Credit,Quantity,Settlement No
            INE002A01018,RELIANCE INDUSTRIES LTD,02-Apr-2024,Credit,100,SET9
        """.trimIndent()
        val result = TabularParsers.parseCsv(csv.toByteArray())
        assertEquals(1, result.transactions.size)
        assertEquals(SYNTHETIC_PAN_MASKED, result.panMasked)
        assertEquals(
            java.time.LocalDate.of(2024, 4, 1), result.periodStart,
        )
        assertEquals(
            "Test Holder",
            result.transactions[0].rawFields["holder_name"],
        )
    }

    // NSDL consolidated casparser layout: holdings only, source
    // NSDL_CAS, transaction section never imported as transfers.
    @Test
    fun `nsdl consolidated layout is holdings only`() {
        val text = """
            NATIONAL SECURITIES DEPOSITORY LIMITED
            NSDL Consolidated Account Statement
            Consolidated Account Statement for the period from 01-Apr-2024 to 30-Apr-2024
            In the single name of
            TEST HOLDER (PAN: $SYNTHETIC_PAN)
            NSDL Demat Account EXAMPLE BROKER DP Id: IN300000 Client Id: 12345678 1 1,22,880.00
            Mutual Fund Folios 0 0.00
            HOLDING STATEMENT AS ON 30-Apr-2024
            ISIN Security Current Bal Frozen Bal Pledge Bal Pledge Setup Bal Free Bal Market Price Value
            INE002A01018 RELIANCE INDUSTRIES LTD 100 0 0 0 100 1,228.80 1,22,880.00
            MUTUAL FUND UNITS HELD AS ON 30-Apr-2024
            Transaction Statement
            02-Apr-2024 INE002A01018 RELIANCE Inter-Depository Transfer from CDSL By Transfer 10 110
        """.trimIndent()
        val result = CasTextParsers.parseText(text)
        assertEquals(SourceKind.NSDL_CAS, result.source)
        assertEquals(0, result.transactions.size, "txns=${result.transactions}")
        assertEquals(1, result.holdings.size, "holdings=${result.holdings}")
        assertEquals(SourceKind.NSDL_CAS, result.holdings[0].source)
        assertEquals("true", result.holdings[0].rawFields["openingLot"])
        assertEquals("false", result.holdings[0].rawFields["costKnown"])
        assertEquals(SYNTHETIC_PAN_MASKED, result.holdings[0].panMasked)
    }
}
