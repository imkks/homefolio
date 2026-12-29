package com.homefolio.ingest

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate

/**
 * Independent critique round attack fixtures: routing steal,
 * stamp-duty wording, blank-ISIN holdings/currency, damaged
 * UTF-8 line counting, DPC9 windows-1252 names, Kotak date
 * pivot/ISO/timezone, summary exclusivity keeping unread ISINs,
 * bond dash value, IN0 unsupported rows. Synthetic only.
 */
class CritiqueRoundTest {

    private fun bd(expected: String, actual: BigDecimal?) =
        assertEquals(
            0, BigDecimal(expected).compareTo(actual),
            "expected $expected got $actual",
        )

    @Test
    fun `mf cas with holding statement section and cdsl mention is not stolen`() {
        val text = """
            CAMS Consolidated Account Statement
            Demat folios may be held with CDSL or NSDL. DP ID: 12081600 UCC: ABC123
            Holding Statement as on 31-Mar-2024
            PAN: ABCDE1234F
            Period: 01-Apr-2023 to 31-Mar-2024
            Folio No: 12345678
            INF000A00001 - Synthetic Flexi Cap Fund Direct Growth
            Opening Unit Balance: 100.000
            01-Apr-2023 Purchase - SIP 5,000.00 50.000 100.0000 150.000
            Closing Unit Balance: 150.000
            NAV on 31-Mar-2024: INR 120.5000 Valuation: INR 18,075.00
        """.trimIndent()
        val result = CasTextParsers.parseText(text)
        assertEquals(SourceKind.CAMS_CAS, result.source, result.warnings.toString())
        assertEquals(1, result.transactions.size)
    }

    @Test
    fun `kfintech differently worded stamp duty rows both count`() {
        val text = """
            KFintech Consolidated Account Statement
            PAN: ABCDE1234F
            Period: 01-Apr-2025 to 31-Mar-2026
            Folio No: 12345678
            INF123A45679 - Synthetic Flexi Cap Fund Direct Growth
            Opening Unit Balance: 0.000
            Date Transaction Amount Units Price Balance
            10-Apr-2025 Purchase 7,199.64 100.000 71.9964 100.000
            10-Apr-2025 Stamp Duty 0.36 -- -- 100.000
            10-Apr-2025 *** Stamp Duty *** 0.36 -- -- 100.000
            Closing Unit Balance: 100.000
        """.trimIndent()
        val result = CasTextParsers.parseText(text)
        assertEquals(SourceKind.KFINTECH_CAS, result.source)
        assertEquals(1, result.transactions.size, result.warnings.toString())
        // Casparser dict equality: different description is not a
        // reprint, so both duty rows allocate (Chavanni parity).
        bd("0.72", result.transactions.single().charges)
        assertTrue(
            result.warnings.none { "reprinted KFintech stamp duty" in it },
            result.warnings.toString(),
        )
    }

    private fun shareTx(
        isin: String?,
        currency: String = "INR",
        date: LocalDate = LocalDate.of(2025, 4, 15),
    ) = ParsedTransaction(
        source = SourceKind.GENERIC_CSV,
        instrument = InstrumentRef(isin = isin, symbol = "RELIANCE"),
        type = TxType.BUY,
        tradeDate = date,
        quantity = BigDecimal("10"),
        price = BigDecimal("100"),
        amount = BigDecimal("1000"),
        currency = currency,
    )

    @Test
    fun `blank isin holding beside isin holding refused at commit`() {
        val preview = buildPreview(
            ParseResult(
                source = SourceKind.NSDL_CAS,
                holdings = listOf(
                    ParsedHolding(
                        source = SourceKind.NSDL_CAS,
                        instrument = InstrumentRef(
                            isin = "INE002A01018", symbol = "RELIANCE",
                        ),
                        quantity = BigDecimal("10"),
                    ),
                    ParsedHolding(
                        source = SourceKind.NSDL_CAS,
                        instrument = InstrumentRef(symbol = "RELIANCE"),
                        quantity = BigDecimal("5"),
                    ),
                ),
            ),
        )
        val plan = buildCommitPlan(preview) { "commit-holding" }
        assertTrue(
            plan.blockers.any { "without an ISIN" in it },
            plan.blockers.toString(),
        )
    }

    @Test
    fun `blank isin beside isin holding only refused for transaction`() {
        val preview = buildPreview(
            ParseResult(
                source = SourceKind.GENERIC_CSV,
                transactions = listOf(shareTx(null)),
                holdings = listOf(
                    ParsedHolding(
                        source = SourceKind.GENERIC_CSV,
                        instrument = InstrumentRef(
                            isin = "INE002A01018", symbol = "RELIANCE",
                        ),
                        quantity = BigDecimal("10"),
                    ),
                ),
            ),
        )
        val plan = buildCommitPlan(preview) { "commit-mixed" }
        assertTrue(
            plan.blockers.any { "without an ISIN" in it },
            plan.blockers.toString(),
        )
    }

    @Test
    fun `saved blank share in another currency does not exempt`() {
        val preview = buildPreview(
            ParseResult(
                source = SourceKind.GENERIC_CSV,
                transactions = listOf(
                    shareTx("INE002A01018"),
                    shareTx(null, date = LocalDate.of(2025, 4, 16)),
                ),
            ),
        )
        val existing = listOf(
            ExistingTransaction(
                id = "saved-usd-blank",
                source = SourceKind.GENERIC_CSV,
                instrument = InstrumentRef(symbol = "RELIANCE"),
                type = TxType.BUY,
                tradeDate = LocalDate.of(2024, 1, 2),
                quantity = BigDecimal("5"),
                price = BigDecimal("90"),
                amount = BigDecimal("450"),
                currency = "USD",
            ),
            ExistingTransaction(
                id = "saved-isin",
                source = SourceKind.GENERIC_CSV,
                instrument = InstrumentRef(
                    isin = "INE002A01018", symbol = "RELIANCE",
                ),
                type = TxType.BUY,
                tradeDate = LocalDate.of(2024, 1, 3),
                quantity = BigDecimal("5"),
                price = BigDecimal("91"),
                amount = BigDecimal("455"),
                currency = "INR",
            ),
        )
        val plan = buildCommitPlan(preview, existing = existing) {
            "commit-currency"
        }
        assertTrue(
            plan.blockers.any { "without an ISIN" in it },
            plan.blockers.toString(),
        )
    }

    @Test
    fun `damaged marked utf8 line counts python splitlines breaks`() {
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        // Form feed is a bytes.splitlines() break in Python.
        val damaged = bom + "a,b\u000Cc,d\nRel".toByteArray() +
            byteArrayOf(0xFF.toByte()) + "ance,1\n".toByteArray()
        val error = assertThrows(CsvException::class.java) {
            CsvParser.parse(damaged)
        }
        assertTrue(
            error.message!!.startsWith("Line 3 has a damaged character."),
            error.message,
        )
    }

    @Test
    fun `dpc9 windows 1252 name is not garbled`() {
        val head = "01~12081600~1208160012345678~ABCDE1234F~01082026~30092026\n" +
            "02~INE009A01021~CAF"
        val tail = " LTD~S1~0~EQ\n" +
            "03~01082026~Opening Balance~~~0.000\n" +
            "04~31082026~IPO CREDIT~C~15.000~15.000~~~~\n" +
            "05~30092026~Closing Balance~~~15.000\n"
        val bytes = head.toByteArray() + byteArrayOf(0xE9.toByte()) +
            tail.toByteArray()
        val result = TabularParsers.parseCsv(bytes)
        assertEquals(1, result.transactions.size, result.warnings.toString())
        assertTrue(
            result.transactions.single().instrument.name!!.contains("CAFé"),
            result.transactions.single().instrument.toString(),
        )
    }

    private val kotakHeader =
        "Trade Date,Trade Time,Order Time,Security Name,ISIN,Exchange," +
            "Order Source,Transaction Type,Quantity,Market Rate,Total," +
            "GST,Brokerage,Misc.,Total Charges,STT/CTT"

    private fun kotakRow(date: String): String = listOf(
        date, "10:15:00", "10:15:00", "Sample Alpha Ltd",
        "INE000A01018", "NSE", "Kotak Neo", "Buy", "10", "100",
        "1000", "0.10", "0.20", "0.20", "0.50", "1.00",
    ).joinToString(",")

    @Test
    fun `kotak dates pivot iso slash and timezone`() {
        val csv = (listOf(kotakHeader) + listOf(
            kotakRow("15/04/99"),
            kotakRow("15/04/69"),
            kotakRow("2025/04/15"),
            kotakRow("2025-04-15T23:30:00Z"),
            kotakRow("15-Apr-99"),
        )).joinToString("\n")
        val result = TabularParsers.parseCsv(csv.toByteArray())
        assertEquals(
            listOf(
                LocalDate.of(1999, 4, 15),
                LocalDate.of(2069, 4, 15),
                LocalDate.of(2025, 4, 15),
                // 23:30 UTC is 05:00 IST the next day.
                LocalDate.of(2025, 4, 16),
                LocalDate.of(1999, 4, 15),
            ),
            result.transactions.map { it.tradeDate },
            result.warnings.toString(),
        )
    }

    @Test
    fun `nsdl summary isin missing from detailed table is kept`() {
        val text = listOf(
            "National Securities Depository Limited",
            "NSDL Consolidated Account Statement for the period from 01-Oct-2026 to 31-Oct-2026",
            "In the single name of",
            "TEST HOLDER (PAN: ABCDE1234F)",
            "NSDL Demat Account\tEXAMPLE DP\tDP Id: IN300100 Client Id: 12345678\t2\t41,000.00",
            "NSDL Demat Account\tEXAMPLE DP\tDP ID: IN300100 Client ID: 12345678",
            "Equities (E)",
            "Stock Symbol Company Name Face Value Shares Price Value",
            "INE002A01018 RELIANCE INDUSTRIES LTD 10.00 10 2,500.00 25,000.00",
            "INE467B01029 TATA CONSULTANCY LTD 1.00 5 3,200.00 16,000.00",
            "ISIN Description Current Bal Market Price Value",
            "INE002A01018 RELIANCE INDUSTRIES LTD 10 2,600.00 26,000.00",
        ).joinToString("\n")
        val result = CasTextParsers.parseText(text)
        assertEquals(SourceKind.NSDL_CAS, result.source)
        // RELIANCE summary dropped (detailed read it); TCS summary
        // kept - the detailed table never read it.
        assertEquals(2, result.holdings.size, result.holdings.toString())
        val reliance = result.holdings.first {
            it.instrument.isin == "INE002A01018"
        }
        bd("26000.00", reliance.currentValue)
        val tcs = result.holdings.first {
            it.instrument.isin == "INE467B01029"
        }
        bd("5", tcs.quantity)
        bd("16000.00", tcs.currentValue)
        assertTrue(result.skippedRows >= 1, "skipped=${result.skippedRows}")
    }

    @Test
    fun `nsdl bond summary dash value kept unknown and in0 unsupported counted`() {
        val text = listOf(
            "National Securities Depository Limited",
            "NSDL Consolidated Account Statement for the period from 01-Oct-2026 to 31-Oct-2026",
            "NSDL Demat Account\tEXAMPLE DP\tDP Id: IN300100 Client Id: 12345678\t1\t1,00,000.00",
            "NSDL Demat Account\tEXAMPLE DP\tDP ID: IN300100 Client ID: 12345678",
            "Corporate Bonds (C)",
            "ISIN Description Frequency Coupon Maturity No of Bonds Face Value Value",
            "INE123A07011 EXAMPLE BOND Annual 8.10 15-Mar-2030 10 10000 --",
            "Alternate Investment Fund (A)",
            "IN0000000019 EXAMPLE AIF UNITS 100 1000.00 1,00,000.00",
        ).joinToString("\n")
        val result = CasTextParsers.parseText(text)
        val bond = result.holdings.single()
        assertEquals("INE123A07011", bond.instrument.isin)
        bd("10", bond.quantity)
        assertNull(bond.currentValue)
        assertNull(bond.price)
        assertTrue(
            result.warnings.any { "unsupported section" in it },
            result.warnings.toString(),
        )
        assertTrue(result.skippedRows >= 1, "skipped=${result.skippedRows}")
    }
}
