package com.homefolio.ingest

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal

/**
 * Hardened edge cases: multi-PAN/multi-folio CAS, SIP instalments, switch
 * pair, IDCW payout/reinvest + TDS, bonus/split corporate actions, SGB
 * tranches, duplicate re-import, password markers, and broker CSV
 * quoted commas / Indian grouping / negative-reversal rows.
 * All fixtures synthetic; no real PAN anywhere.
 */
class EdgeCasesTest {

    private fun bd(expected: String, actual: BigDecimal?) =
        assertEquals(0, BigDecimal(expected).compareTo(actual), "expected $expected got $actual")

    // ------------------------------------------------------------- MF CAS

    @Test
    fun `cas sip instalments switch pair idcw payout reinvest tds bonus`() {
        val result = CasTextParsers.parseText(fixtureText("cas_edge_cases.txt"))
        assertEquals(9, result.transactions.size)
        // Closing snapshots + distinct opening-lot holding(s)
        assertEquals(3, result.holdings.size)
        val tx = result.transactions

        // Three SIP instalments, same amount, different dates/NAVs.
        assertTrue(tx.take(3).all { it.type == TxType.PURCHASE })
        assertEquals(3, tx.take(3).map { it.tradeDate }.distinct().size)
        bd("5000.00", tx[0].amount)
        bd("47.619", tx[1].quantity)

        // IDCW payout is cash income: amount known, units not applicable.
        assertEquals(TxType.DIVIDEND, tx[3].type)
        bd("714.00", tx[3].amount)
        assertNull(tx[3].quantity)
        // TDS on IDCW is a tax credit, not income and not a
        // committable charge: type=null review copy (oracle drops
        // it, cas_pdf.py:1083-1084).
        assertEquals(null, tx[4].type)
        assertEquals("TDS_TAX", tx[4].rawFields["mfRawType"])
        bd("71.40", tx[4].amount)
        assertNull(tx[4].quantity)
        assertNull(tx[4].charges)
        assertTrue(tx[4].warnings.any { "tax credit" in it })

        // Switch pair: parenthesised switch-out, plain switch-in, same
        // date and amount, opposite folios/schemes.
        assertEquals(TxType.SWITCH_OUT, tx[5].type)
        bd("3300.00", tx[5].amount)
        bd("30.000", tx[5].quantity)
        assertEquals(TxType.SWITCH_IN, tx[6].type)
        assertEquals(tx[5].tradeDate, tx[6].tradeDate)
        bd("3300.00", tx[6].amount)

        // IDCW reinvestment credits units at NAV -> reinvest leg.
        assertEquals(TxType.DIVIDEND_REINVEST, tx[7].type)
        bd("5.000", tx[7].quantity)
        bd("650.00", tx[7].amount)

        // Bonus units: corporate action, zero consideration as printed.
        assertEquals(TxType.CORPORATE_ACTION, tx[8].type)
        bd("13.500", tx[8].quantity)
        bd("0.00", tx[8].amount)
    }

    @Test
    fun `cas multi pan multi folio attribution and masking`() {
        val result = CasTextParsers.parseText(fixtureText("cas_edge_cases.txt"))
        assertEquals("XXXXX1234F", result.panMasked)
        assertTrue(result.warnings.any { "2 PANs" in it })
        // First block belongs to the first PAN, second block to the second.
        assertTrue(result.transactions.take(6).all { it.panMasked == "XXXXX1234F" })
        assertTrue(result.transactions.drop(6).all { it.panMasked == "XXXXX5678K" })
        assertEquals("XXXXX1234F", result.holdings[0].panMasked)
        assertEquals("XXXXX5678K", result.holdings[1].panMasked)
        assertEquals("XXXX5678", result.transactions[0].instrument.folioMasked)
        assertEquals("XXXX4321", result.transactions[6].instrument.folioMasked)
        assertFalse(result.toString().contains("ABCDE1234F"), "raw PAN leaked")
        assertFalse(result.toString().contains("FGHIJ5678K"), "raw PAN leaked")
    }

    @Test
    fun `cas duplicate re-import and overlapping period`() {
        val result = CasTextParsers.parseText(fixtureText("cas_edge_cases.txt"))
        fun existing(txs: List<ParsedTransaction>) = txs.mapIndexed { i, tx ->
            ExistingTransaction(
                id = "ledger-$i",
                source = tx.source,
                externalId = tx.externalId,
                instrument = tx.instrument,
                type = tx.type,
                tradeDate = tx.tradeDate,
                quantity = tx.quantity,
                price = tx.price,
                amount = tx.amount,
                currency = tx.currency,
                fingerprint = tx.fingerprint(),
            )
        }
        // Re-importing the identical CAS: everything duplicate, plan empty.
        val again = buildPreview(result, "cas.pdf", existing(result.transactions))
        assertEquals(0, again.newCount)
        assertEquals(9, again.duplicateCount)
        assertEquals(0, again.conflictCount)
        assertTrue(buildCommitPlan(again, existing(result.transactions)).entries.isEmpty())

        // Overlapping period (first 4 already in ledger): rest are new.
        val overlap = buildPreview(result, "cas.pdf", existing(result.transactions.take(4)))
        assertEquals(4, overlap.duplicateCount)
        assertEquals(5, overlap.newCount)
    }

    // Two identical same-day SIP rows whose printed balance progresses
    // 50 -> 100 are two real mandates, not a duplicate print. (A repeat
    // with the SAME balance is the page-break duplicate; see
    // AdversarialCasTest.) This expectation was corrected in round 2:
    // the old assertion encoded the fingerprint collision as intended.
    @Test
    fun `identical sip rows with progressing balance are both new`() {
        val text = """
            CAMS Consolidated Account Statement
            PAN: ABCDE1234F
            Folio No: 12345678
            INF000A00001 - Synthetic Flexi Cap Fund Direct Growth
            01-Apr-2023 SIP Purchase 5,000.00 50.000 100.0000 50.000
            01-Apr-2023 SIP Purchase 5,000.00 50.000 100.0000 100.000
            Closing Unit Balance: 100.000
        """.trimIndent()
        val preview = buildPreview(CasTextParsers.parseText(text), "cas.pdf")
        assertEquals(2, preview.newCount)
        assertEquals(0, preview.duplicateCount)
    }

    // ------------------------------------------------------ depository CAS

    @Test
    fun `depository sgb tranches keep distinct isins and gram quantities`() {
        val result = CasTextParsers.parseText(fixtureText("depository_sgb_corp.txt"))
        assertEquals(3, result.holdings.size)
        val sgb = result.holdings.take(2)
        assertEquals(listOf("IN0020200104", "IN0020200286"), sgb.map { it.instrument.isin })
        // Quantity is grams (10 / 5), not the 2.5% coupon or 2028 maturity
        // year embedded in the tranche name.
        bd("10", sgb[0].quantity)
        bd("12440.61", sgb[0].price)
        bd("124406.10", sgb[0].currentValue)
        bd("5", sgb[1].quantity)
        assertTrue(sgb[0].instrument.name!!.contains("GOLDBONDS 2028"))
    }

    @Test
    fun `depository bonus split interest dividend beat credit debit wording`() {
        val result = CasTextParsers.parseText(fixtureText("depository_sgb_corp.txt"))
        assertEquals(5, result.transactions.size)
        val tx = result.transactions
        assertEquals(TxType.CORPORATE_ACTION, tx[0].type) // bonus credit
        bd("100", tx[0].quantity)
        assertEquals(TxType.CORPORATE_ACTION, tx[1].type) // split credit
        bd("200", tx[1].quantity)
        assertEquals(TxType.INTEREST, tx[2].type) // SGB interest credit
        bd("1250.00", tx[2].amount)
        assertNull(tx[2].quantity)
        assertEquals(TxType.DIVIDEND, tx[3].type)
        bd("1500.00", tx[3].amount)
        assertNull(tx[3].quantity)
        assertEquals(TxType.TRANSFER_OUT, tx[4].type) // plain debit
        bd("5", tx[4].quantity)
        bd("20500.00", tx[4].amount)
    }

    // ---------------------------------------------------------- passwords

    @Test
    fun `unprotected pdf never prompts for a password`() {
        var prompts = 0
        val provider = PasswordProvider { prompts++; "synthetic".toCharArray() }
        val extractor = object : PdfTextExtractor {
            override fun extract(pdfBytes: ByteArray, password: CharArray?): ExtractedText {
                assertNull(password)
                return ExtractedText(listOf(fixtureText("cams_cas.txt")))
            }
        }
        val result = CasImportService(extractor, provider)
            .parsePdf("%PDF-1.7 synthetic unprotected".toByteArray(), "cas.pdf")
        assertEquals(0, prompts)
        assertEquals(SourceKind.CAMS_CAS, result.source)
    }

    @Test
    fun `encrypt marker prompts before first extraction`() {
        val pdf = "%PDF-1.7 synthetic trailer /Encrypt 12 0 R".toByteArray()
        assertTrue(isPasswordProtectedPdf(pdf))
        assertFalse(isPasswordProtectedPdf("%PDF-1.7 plain".toByteArray()))
        var prompts = 0
        var firstPassword: CharArray? = null
        var calls = 0
        val provider = PasswordProvider { prompts++; "synthetic-pass".toCharArray() }
        val extractor = object : PdfTextExtractor {
            override fun extract(pdfBytes: ByteArray, password: CharArray?): ExtractedText {
                calls++
                if (calls == 1) firstPassword = password?.copyOf()
                if (password == null || String(password) != "synthetic-pass") {
                    throw WrongPdfPasswordException()
                }
                return ExtractedText(listOf(fixtureText("cams_cas.txt")))
            }
        }
        val result = CasImportService(extractor, provider).parsePdf(pdf, "cas.pdf")
        assertEquals(1, prompts)
        assertEquals(1, calls)
        assertEquals("synthetic-pass", String(firstPassword!!))
        assertEquals(SourceKind.CAMS_CAS, result.source)
    }

    @Test
    fun `password protected text marker is named in warnings`() {
        val result = CasTextParsers.parseText(
            "This document is password protected. Enter the password to view it.",
        )
        assertTrue(result.transactions.isEmpty())
        assertTrue(result.warnings.any { "password-protected" in it })
    }

    // ---------------------------------------------------------- broker CSV

    @Test
    fun `broker quoted commas indian grouping negative and reversal rows`() {
        val result = TabularParsers.parseCsv(
            fixtureBytes("broker_reversals.csv"),
            forced = GenericCsvParser,
        )
        assertEquals(5, result.transactions.size)
        val tx = result.transactions

        // Quoted comma inside the scheme name survives; grouped amount parses.
        assertEquals("Synthetic Fund, Growth Option", tx[0].instrument.name)
        assertEquals(TxType.PURCHASE, tx[0].type)
        bd("5000.00", tx[0].amount)

        // Negative quantity/amount with purchase wording -> opposite leg,
        // positive magnitudes, loud warning, original wording preserved.
        assertEquals(TxType.REDEMPTION, tx[1].type)
        bd("50.000", tx[1].quantity)
        bd("5000.00", tx[1].amount)
        assertEquals("purchase", tx[1].rawType)
        assertTrue(tx[1].warnings.any { "opposite leg" in it })

        // Reversal wording with positive magnitudes flips exactly once.
        assertEquals(TxType.REDEMPTION, tx[2].type)
        bd("10.000", tx[2].quantity)
        assertEquals("XXXXX5678K", tx[2].panMasked)

        // Bare reversal: direction not guessed.
        assertNull(tx[3].type)
        assertTrue(tx[3].warnings.any { "classify manually" in it })

        // Indian digit grouping in quoted price/amount.
        assertEquals(TxType.BUY, tx[4].type)
        bd("1234.56", tx[4].price)
        bd("123456.00", tx[4].amount)

        assertTrue(result.warnings.any { "2 PANs" in it })
        assertFalse(result.toString().contains("ABCDE1234F"), "raw PAN leaked")
        assertFalse(result.toString().contains("FGHIJ5678K"), "raw PAN leaked")
    }

    @Test
    fun `groww mf negative reversal and zerodha negative quantity flip once`() {
        val groww = TabularParsers.parseCsv(
            """
            Scheme Name,Folio Number,ISIN,Transaction Type,Amount,NAV,Units,Date,Status
            Synthetic Fund,12345678,INF000A00001,SIP Purchase,5000.00,100.00,50.000,01-Apr-2024,Completed
            Synthetic Fund,12345678,INF000A00001,Purchase Reversal,-5000.00,100.00,-50.000,02-Apr-2024,Completed
            """.trimIndent().toByteArray(),
            forced = GrowwParser,
        )
        assertEquals(TxType.PURCHASE, groww.transactions[0].type)
        // Both reversal wording AND negative values: still one flip.
        assertEquals(TxType.REDEMPTION, groww.transactions[1].type)
        bd("50.000", groww.transactions[1].quantity)
        bd("5000.00", groww.transactions[1].amount)

        val zerodha = TabularParsers.parseCsv(
            """
            symbol,isin,trade_date,exchange,segment,series,trade_type,auction,quantity,price,trade_id,order_id,order_execution_time
            RELIANCE,INE002A01018,2024-04-01,NSE,EQ,EQ,buy,false,-10,2500.50,T2001,O2001,2024-04-01 09:15:00
            """.trimIndent().toByteArray(),
            forced = ZerodhaTradebookParser,
        )
        // Chavanni zerodha.py:721-728: negative quantity is a
        // malformed skip in the Zerodha path, never a flip.
        assertEquals(0, zerodha.transactions.size)
        assertEquals(1, zerodha.skippedRows)
        assertTrue(zerodha.warnings.any { "malformed quantity/price" in it })
    }

    @Test
    fun `tx type wording idcw tds systematic split variants`() {
        assertEquals(TxType.DIVIDEND, mapTxType("IDCW Payout"))
        assertEquals(TxType.DIVIDEND_REINVEST, mapTxType("IDCW Re-investment"))
        assertEquals(TxType.DIVIDEND_REINVEST, mapTxType("Dividend Reinvestment"))
        assertEquals(TxType.CHARGE, mapTxType("TDS on Dividend"))
        assertEquals(TxType.PURCHASE, mapTxType("Systematic Investment Plan"))
        assertEquals(TxType.REDEMPTION, mapTxType("Systematic Withdrawal"))
        assertEquals(TxType.CORPORATE_ACTION, mapTxType("Sub-division of shares"))
        assertEquals(TxType.SWITCH_OUT, mapTxType("Switch-Out"))
        assertNull(mapTxType("Reversal"))
    }
}
