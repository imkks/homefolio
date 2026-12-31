package com.homefolio.ingest

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate

/**
 * Synthetic-but-realistic email CAS fixtures: multi-page detailed CAS
 * with wrapped scheme names/narrations, repeated page headers/footers,
 * swapped columns, registrar date/number shapes, summary CAS, and the
 * full narration classification matrix. All PANs/ISINs synthetic
 * (ISINs carry valid check digits unless a test says otherwise).
 */
class CasRobustnessTest {

    private fun bd(expected: String, actual: BigDecimal?) =
        assertEquals(0, BigDecimal(expected).compareTo(actual), "expected $expected got $actual")

    @Test
    fun `multi page email cas wrapped names narration headers footers duplicate print`() {
        val result = CasTextParsers.parseText(
            """
            CAMS Consolidated Account Statement
            Investor Name: Synthetic Investor
            PAN: ABCDE1234F
            Period: 01-Apr-2023 to 31-Mar-2024
            Synthetic Mutual Fund
            Folio No: 12345678 PAN: ABCDE1234F KYC: OK
            Synthetic Flexi Cap Fund Direct
            Growth Option (Advisor: ARN-12345) ISIN: INF123A45679
            Opening Unit Balance: 100.000
            Date Transaction Amount (INR) Units Price (INR) Balance Units
            01-Apr-2023 Purchase - SIP 5,000.00 50.000 100.0000 150.000
            Page 1 of 2
            This is a computer generated statement and does not require a signature
            Consolidated Account Statement
            Synthetic Investor
            PAN: ABCDE1234F
            Period: 01-Apr-2023 to 31-Mar-2024
            Folio No: 12345678
            INF123A45679 - Synthetic Flexi Cap Fund Direct Growth Option
            Date Transaction Amount Units Price Balance
            01-Apr-2023 Purchase - SIP 5,000.00 50.000 100.0000 150.000
            15-May-2023 Switch Out to Synthetic
            Index Fund Direct Growth (3,300.00) (30.000) 110.0000 120.000
            Closing Unit Balance: 120.000
            NAV on 31-Mar-2024: INR 120.5000 Valuation on 31-Mar-2024: INR 14,460.00
            Total Valuation: INR 14,460.00
            """.trimIndent(),
        )
        assertEquals(SourceKind.CAMS_CAS, result.source)
        assertEquals("XXXXX1234F", result.panMasked)
        assertEquals(LocalDate.of(2023, 4, 1), result.periodStart)
        assertEquals(LocalDate.of(2024, 3, 31), result.periodEnd)
        // Duplicate page-break print is kept for review (preview dedup
        // classifies it) and flagged; the totals row is skipped, counted.
        assertEquals(3, result.transactions.size)
        assertEquals(1, result.skippedRows)
        assertTrue(
            result.transactions[1].warnings.any { "duplicate print" in it },
        )
        assertTrue(result.warnings.any { "totals row skipped" in it })

        val purchase = result.transactions[0]
        assertEquals(TxType.PURCHASE, purchase.type)
        assertEquals(LocalDate.of(2023, 4, 1), purchase.tradeDate)
        bd("5000.00", purchase.amount)
        bd("50.000", purchase.quantity)
        bd("100.0000", purchase.price)
        assertEquals("INF123A45679", purchase.instrument.isin)
        assertEquals(
            "Synthetic Flexi Cap Fund Direct Growth Option",
            purchase.instrument.name,
        )
        assertEquals("XXXX5678", purchase.instrument.folioMasked)
        assertEquals("XXXXX1234F", purchase.panMasked)
        assertEquals(0.9, purchase.confidence, 0.001)
        assertFalse(purchase.warnings.any { "check digit" in it })

        val switchOut = result.transactions[2]
        assertEquals(TxType.SWITCH_OUT, switchOut.type)
        assertTrue(switchOut.rawType!!.contains("Index Fund Direct Growth"))
        bd("3300.00", switchOut.amount)
        bd("30.000", switchOut.quantity)
        bd("110.0000", switchOut.price)

        val holding = result.holdings.single { it.rawFields["holdingKind"] == "closing" }
        bd("120.000", holding.quantity)
        bd("120.5000", holding.price)
        bd("14460.00", holding.currentValue)
        assertEquals(LocalDate.of(2024, 3, 31), holding.asOfDate)
        assertEquals("100.000", holding.rawFields["openingUnits"])
        assertEquals("120.000", holding.rawFields["closingUnits"])
        assertTrue(holding.warnings.any { "Opening unit balance" in it })
        assertFalse(result.toString().contains("ABCDE1234F"), "raw PAN leaked")
    }

    @Test
    fun `column order from header and from arithmetic when header absent`() {
        val headerSwapped = CasTextParsers.parseText(
            """
            KFintech Consolidated Account Statement
            PAN: ABCDE1234F
            Period: 01-Apr-2023 to 31-Mar-2024
            Folio No: 12345678
            INF123A45679 - Synthetic Flexi Cap Fund Direct Growth
            Opening Unit Balance: 100.000
            Date Transaction Units NAV Amount Balance
            01-Apr-2023 Purchase 50.000 100.0000 5,000.00 150.000
            Closing Unit Balance: 150.000
            """.trimIndent(),
        )
        val fromHeader = headerSwapped.transactions.single()
        assertEquals(TxType.PURCHASE, fromHeader.type)
        bd("5000.00", fromHeader.amount)
        bd("50.000", fromHeader.quantity)
        bd("100.0000", fromHeader.price)
        assertFalse(fromHeader.warnings.any { "reordered" in it })

        // No header: amount printed last, then units/NAV swapped. The
        // product alone cannot separate units from NAV in row 2; the
        // decimal shape and balance continuity do.
        val noHeader = CasTextParsers.parseText(
            """
            CAMS Consolidated Account Statement
            PAN: ABCDE1234F
            Period: 01-Apr-2023 to 31-Mar-2024
            Folio No: 12345678
            INF123A45679 - Synthetic Flexi Cap Fund Direct Growth
            Opening Unit Balance: 100.000
            01-Apr-2023 Purchase 50.000 100.0000 5,000.00 150.000
            02-Apr-2023 Purchase 5,000.00 100.0000 50.000 200.000
            Closing Unit Balance: 200.000
            """.trimIndent(),
        )
        assertEquals(2, noHeader.transactions.size)
        for (tx in noHeader.transactions) {
            bd("5000.00", tx.amount)
            bd("50.000", tx.quantity)
            bd("100.0000", tx.price)
            assertTrue(tx.warnings.any { "reordered" in it }, tx.warnings.toString())
            assertEquals(0.5, tx.confidence, 0.001)
        }
    }

    @Test
    fun `date and number shapes indian grouping trailing minus dash columns`() {
        val result = CasTextParsers.parseText(
            """
            MFCentral Consolidated Account Statement
            PAN: ABCDE1234F
            (From Date: 01-Apr-2023 To Date: 31-Mar-2024)
            Folio No: 12345678
            INF123A45679 - Synthetic Flexi Cap Fund Direct Growth
            Opening Unit Balance: 0.000
            Date Transaction Amount Units Price Balance
            01/04/2023 Purchase ₹1,00,000.00 1,000.000 100.0000 1,000.000
            02.04.2023 IDCW Payout 714.00 -- -- 1,000.000
            03-Apr-23 Stamp Duty (₹25.00) -- -- 1,000.000
            04 Apr 2023 Redemption 10,000.00- 100.000- 100.0000 900.000
            Apr 05, 2023 Purchase 5,000.00 50.000 100.0000 950.000
            2023/04/06 SWP Redemption (5,000.00) (50.000) 100.0000 900.000
            Closing Unit Balance: 900.000
            NAV as on 31-Mar-2024: INR 120.5000 Valuation as on 31-Mar-2024: INR 1,08,450.00
            """.trimIndent(),
        )
        assertEquals(SourceKind.MFCENTRAL_CAS, result.source)
        assertEquals(LocalDate.of(2023, 4, 1), result.periodStart)
        assertEquals(LocalDate.of(2024, 3, 31), result.periodEnd)
        assertEquals(6, result.transactions.size)
        val tx = result.transactions
        assertEquals(
            listOf(
                LocalDate.of(2023, 4, 1), LocalDate.of(2023, 4, 2),
                LocalDate.of(2023, 4, 3), LocalDate.of(2023, 4, 4),
                LocalDate.of(2023, 4, 5), LocalDate.of(2023, 4, 6),
            ),
            tx.map { it.tradeDate },
        )
        assertEquals(
            listOf(
                TxType.PURCHASE, TxType.DIVIDEND, TxType.CHARGE,
                TxType.REDEMPTION, TxType.PURCHASE, TxType.REDEMPTION,
            ),
            tx.map { it.type },
        )
        bd("100000.00", tx[0].amount)
        bd("1000.000", tx[0].quantity)
        bd("714.00", tx[1].amount)
        assertNull(tx[1].quantity)
        assertNull(tx[1].price)
        bd("25.00", tx[2].amount)
        assertNull(tx[2].quantity)
        bd("10000.00", tx[3].amount)
        bd("100.000", tx[3].quantity)
        val holding = result.holdings.single()
        bd("900.000", holding.quantity)
        bd("108450.00", holding.currentValue)
        assertEquals("2024-03-31", holding.rawFields["navDate"])
        assertEquals("2024-03-31", holding.rawFields["valuationDate"])
    }

    @Test
    fun `narration classification matrix unknown stays for review`() {
        val result = CasTextParsers.parseText(
            """
            CAMS Consolidated Account Statement
            PAN: ABCDE1234F
            Period: 01-Apr-2023 to 31-Mar-2024
            Folio No: 12345678
            INF123A45679 - Synthetic Flexi Cap Fund Direct Growth
            Opening Unit Balance: 1,000.000
            Date Transaction Amount Units Price Balance
            01-Apr-2023 SIP Purchase 5,000.00 50.000 100.0000 1,050.000
            02-Apr-2023 STP In 1,000.00 10.000 100.0000 1,060.000
            03-Apr-2023 STP (1,000.00) (10.000) 100.0000 1,050.000
            04-Apr-2023 Systematic Transfer 1,000.00 10.000 100.0000 1,060.000
            05-Apr-2023 SWP (1,000.00) (10.000) 100.0000 1,050.000
            06-Apr-2023 IDCW Payout 500.00 0.000 100.0000 1,050.000
            07-Apr-2023 IDCW 650.00 5.000 130.0000 1,055.000
            08-Apr-2023 IDCW Reinvestment 650.00 5.000 130.0000 1,060.000
            09-Apr-2023 Bonus Units Allotted -- 10.000 100.0000 1,070.000
            10-Apr-2023 Merger Switch In 1,000.00 10.000 100.0000 1,080.000
            11-Apr-2023 Merger Switch Out (1,000.00) (10.000) 100.0000 1,070.000
            12-Apr-2023 Gift (500.00) (5.000) 100.0000 1,065.000
            13-Apr-2023 TDS on IDCW (71.40) 0.000 100.0000 1,065.000
            14-Apr-2023 Purchase Cancellation (500.00) (5.000) 100.0000 1,060.000
            15-Apr-2023 Reversal (500.00) (5.000) 100.0000 1,055.000
            16-Apr-2023 Mystery Movement 500.00 5.000 100.0000 1,060.000
            17-Apr-2023 SIP Cancelled 0.00 0.000 100.0000 1,060.000
            Closing Unit Balance: 1,060.000
            """.trimIndent(),
        )
        assertEquals(
            listOf(
                TxType.PURCHASE, TxType.SWITCH_IN, TxType.SWITCH_OUT,
                TxType.SWITCH_IN, TxType.REDEMPTION, TxType.DIVIDEND,
                TxType.DIVIDEND_REINVEST, TxType.DIVIDEND_REINVEST,
                TxType.CORPORATE_ACTION,
                TxType.TRANSFER_IN, TxType.TRANSFER_OUT, TxType.TRANSFER_OUT,
                // TDS: type=null review copy, never a CHARGE.
                null, TxType.TRANSFER_OUT, TxType.TRANSFER_OUT, null,
            ),
            result.transactions.map { it.type },
        )
        assertEquals(1, result.skippedRows)
        val tx = result.transactions
        assertNull(tx[8].amount)
        bd("10.000", tx[8].quantity)
        assertTrue(tx[9].warnings.any { "merger leg" in it })
        assertTrue(tx[11].warnings.any { "previous owner" in it })
        bd("71.40", tx[12].amount)
        assertTrue(tx[13].warnings.any { "non-taxable" in it })
        assertTrue(tx[14].warnings.any { "non-taxable" in it })
        assertTrue(tx[15].warnings.any { "not recognised" in it })
        assertEquals(0.6, tx[15].confidence, 0.001)
        bd("1060.000", result.holdings.single { it.rawFields["holdingKind"] == "closing" }.quantity)
    }

    @Test
    fun `dated balance rows totals and balance mismatch flag`() {
        val result = CasTextParsers.parseText(
            """
            CAMS Consolidated Account Statement
            PAN: ABCDE1234F
            Period: 01-Apr-2023 to 31-Mar-2024
            Folio No: 12345678
            INF123A45679 - Synthetic Flexi Cap Fund Direct Growth
            01-Apr-2023 Opening Balance 100.000
            Date Transaction Amount Units Price Balance
            02-Apr-2023 Purchase 5,000.00 50.000 100.0000 140.000
            03-Apr-2023 Total 5,000.00 50.000 100.0000 140.000
            31-Mar-2024 Closing Balance 140.000
            NAV on 31-Mar-2024: INR 120.5000 Valuation: INR 16,870.00
            """.trimIndent(),
        )
        assertEquals(1, result.transactions.size)
        // Dated opening + dated total + dated closing rows are counted.
        assertEquals(3, result.skippedRows)
        val tx = result.transactions.single()
        assertTrue(tx.warnings.any { "Balance check failed" in it })
        assertEquals(0.5, tx.confidence, 0.001)
        val holding = result.holdings.single { it.rawFields["holdingKind"] == "closing" }
        bd("140.000", holding.quantity)
        assertEquals("1", holding.rawFields["balanceMismatches"])
        assertEquals(0.5, holding.confidence, 0.001)
    }

    @Test
    fun `summary cas holdings only and detailed holdings only with cost`() {
        val summary = CasTextParsers.parseText(
            """
            MFCentral Consolidated Account Summary
            PAN: ABCDE1234F
            As on Date: 31-Mar-2024
            Folio No: 12345678
            Scheme Units NAV Value
            INF123A45679 Synthetic Flexi Cap Fund Direct Growth 120.000 120.5000 14,460.00
            INF234B56786 Synthetic Index Fund Direct Growth 80.000 130.0000 10,400.00
            Total Value: 24,860.00
            """.trimIndent(),
        )
        assertEquals(SourceKind.MFCENTRAL_CAS, summary.source)
        assertNull(summary.periodStart)
        assertEquals(LocalDate.of(2024, 3, 31), summary.periodEnd)
        assertTrue(summary.transactions.isEmpty())
        assertEquals(2, summary.holdings.size)
        assertEquals(1, summary.skippedRows)
        bd("120.000", summary.holdings[0].quantity)
        bd("120.5000", summary.holdings[0].price)
        bd("14460.00", summary.holdings[0].currentValue)
        assertEquals("XXXX5678", summary.holdings[0].instrument.folioMasked)
        bd("80.000", summary.holdings[1].quantity)
        assertTrue(summary.warnings.any { "summary CAS" in it })

        val detailed = CasTextParsers.parseText(
            """
            KFintech Consolidated Account Statement
            PAN: ABCDE1234F
            Period: 01-Apr-2023 to 31-Mar-2024
            Folio No: 12345678
            INF123A45679 - Synthetic Flexi Cap Fund Direct Growth
            Opening Unit Balance: 100.000
            No Transaction during this statement period
            Closing Unit Balance: 100.000
            NAV on 31-Mar-2024: INR 120.5000 Valuation: INR 12,050.00
            Total Cost Value: INR 9,000.00
            """.trimIndent(),
        )
        assertTrue(detailed.transactions.isEmpty())
        val holding = detailed.holdings.single()
        bd("100.000", holding.quantity)
        bd("90.0000", holding.averageCost)
        assertEquals("9000.00", holding.rawFields["costValue"])
        assertEquals("true", holding.rawFields["noTransactions"])
        assertTrue(holding.warnings.any { "Holdings-only" in it })
        assertTrue(detailed.warnings.any { "opening lots" in it })
    }

    @Test
    fun `wrapped folio scheme name registrar furniture and isin check digit`() {
        val wrapped = CasTextParsers.parseText(
            """
            KFintech Consolidated Account Statement
            PAN: ABCDE1234F
            Period: 01-Apr-2023 to 31-Mar-2024
            Folio No:
            87654321
            Synthetic Liquid Fund
            Direct Plan - Growth Option
            ISIN: INF345C67892 Registrar: KFintech
            Opening Unit Balance: 10.000
            01-Apr-2023 Purchase 1,000.00 10.000 100.0000 20.000
            Closing Unit Balance: 20.000
            """.trimIndent(),
        )
        assertEquals(SourceKind.KFINTECH_CAS, wrapped.source)
        val tx = wrapped.transactions.single()
        assertEquals(
            "Synthetic Liquid Fund Direct Plan - Growth Option",
            tx.instrument.name,
        )
        assertEquals("INF345C67892", tx.instrument.isin)
        assertEquals("XXXX4321", tx.instrument.folioMasked)

        val badIsin = CasTextParsers.parseText(
            """
            CAMS Consolidated Account Statement
            PAN: ABCDE1234F
            Period: 01-Apr-2023 to 31-Mar-2024
            Folio No: 12345678
            INF000A00001 - Synthetic Flexi Cap Fund PAN: ABCDE1234F KYC: OK
            Opening Unit Balance: 0.000
            01-Apr-2023 Purchase 5,000.00 50.000 100.0000 50.000
            Closing Unit Balance: 50.000
            """.trimIndent(),
        )
        assertEquals(
            "Synthetic Flexi Cap Fund",
            badIsin.transactions.single().instrument.name,
        )
        assertTrue(
            badIsin.holdings.single().warnings.any { "check digit" in it },
        )
        assertFalse(badIsin.toString().contains("ABCDE1234F"), "raw PAN leaked")
    }

    @Test
    fun `name only scheme and opening balance before scheme header`() {
        val nameOnly = CasTextParsers.parseText(
            """
            CAMS Consolidated Account Statement
            PAN: ABCDE1234F
            Period: 01-Apr-2023 to 31-Mar-2024
            Folio No: 12345678
            Synthetic Debt Fund Direct Growth
            Opening Unit Balance: 10.000
            01-Apr-2023 Purchase 1,000.00 10.000 100.0000 20.000
            Closing Unit Balance: 20.000
            """.trimIndent(),
        )
        assertEquals(
            "Synthetic Debt Fund Direct Growth",
            nameOnly.transactions.single().instrument.name,
        )
        assertNull(nameOnly.transactions.single().instrument.isin)
        // cas_pdf.py:1022-1025: ISIN-less scheme kept by name at
        // full standing — no low-confidence penalty, no
        // ISIN-not-found review warning.
        val nameOnlyClosing = nameOnly.holdings.single {
            it.rawFields["holdingKind"] == "closing"
        }
        assertEquals(0.9, nameOnlyClosing.confidence, 0.001)
        assertTrue(
            nameOnlyClosing.warnings.none { "ISIN not found" in it },
            nameOnlyClosing.warnings.toString(),
        )
        assertEquals(
            0.9, nameOnly.transactions.single().confidence, 0.001,
        )

        val openingFirst = CasTextParsers.parseText(
            """
            CAMS Consolidated Account Statement
            PAN: ABCDE1234F
            Period: 01-Apr-2023 to 31-Mar-2024
            Folio No: 12345678
            Opening Unit Balance: 100.000
            INF123A45679 - Synthetic Flexi Cap Fund Direct Growth
            01-Apr-2023 Purchase 5,000.00 50.000 100.0000 150.000
            Closing Unit Balance: 150.000
            """.trimIndent(),
        )
        val tx = openingFirst.transactions.single()
        assertFalse(tx.warnings.any { "Balance check failed" in it })
        assertEquals(
            "100.000",
            openingFirst.holdings.single { it.rawFields["holdingKind"] == "closing" }.rawFields["openingUnits"],
        )
    }

    @Test
    fun `registrar markers beat mentions and two digit year pivot`() {
        assertEquals(
            SourceKind.CAMS_CAS,
            MutualFundCasParser.detectSource("CAMSCASWS statement, see also MFCentral"),
        )
        assertEquals(
            SourceKind.KFINTECH_CAS,
            MutualFundCasParser.detectSource("KFINCASWS statement, see also CAMS"),
        )
        assertEquals(
            SourceKind.MFCENTRAL_CAS,
            MutualFundCasParser.detectSource("MFCentralDetailCAS_v1.0"),
        )
        val old = CasTextParsers.parseText(
            """
            CAMS Consolidated Account Statement
            PAN: ABCDE1234F
            Period: 01-Apr-2023 to 31-Mar-2024
            Folio No: 12345678
            INF123A45679 - Synthetic Flexi Cap Fund Direct Growth
            Opening Unit Balance: 0.000
            01-Apr-99 Purchase 5,000.00 50.000 100.0000 50.000
            Closing Unit Balance: 50.000
            """.trimIndent(),
        )
        val tx = old.transactions.single()
        assertEquals(LocalDate.of(1999, 4, 1), tx.tradeDate)
        assertTrue(tx.warnings.any { "before the statement period" in it })
    }

    @Test
    fun `unknown integer row imports for review instead of dropping`() {
        val result = CasTextParsers.parseText(
            """
            CAMS Consolidated Account Statement
            PAN: ABCDE1234F
            Period: 01-Apr-2023 to 31-Mar-2024
            Folio No: 12345678
            INF123A45679 - Synthetic Flexi Cap Fund Direct Growth
            Opening Unit Balance: 50.000
            01-Apr-2023 Mystery Movement 500 5 100 55
            Closing Unit Balance: 55.000
            """.trimIndent(),
        )
        val tx = result.transactions.single()
        assertNull(tx.type)
        bd("500", tx.amount)
        bd("5", tx.quantity)
        bd("100", tx.price)
        assertTrue(tx.warnings.any { "not recognised" in it })
    }
}
