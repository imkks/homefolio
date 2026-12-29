package com.homefolio.ingest

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal

/**
 * Branch parser-fix regressions: positional templates only, unknown
 * is null (never invented), summary/detailed exclusivity, routing
 * gate, blank tab cells, named counted skips. Synthetic only.
 */
class BranchParserFixTest {

    private fun bd(expected: String, actual: BigDecimal?) {
        assertEquals(0, BigDecimal(expected).compareTo(actual), "expected $expected got $actual")
    }

    @Test
    fun `mf cas with bare cdsl nsdl dp ucc mentions is not stolen by depository`() {
        val text = """
            CAMS Consolidated Account Statement
            Demat folios may be held with CDSL or NSDL. DP ID: 12081600 UCC: ABC123 Beneficiary details on file.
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
    fun `blank tab cells keep their column`() {
        val text = listOf(
            "Central Depository Services (India) Limited",
            "Consolidated Account Statement for the period from 01-Oct-2026 to 31-Oct-2026",
            "In the single name of",
            "TEST HOLDER (PAN: ABCDE1234F)",
            "CDSL Demat Account\tEXAMPLE BROKER\tDP Id: 12081600 Client Id: 12345678\t2\t24,000.00",
            "DP Name : EXAMPLE BROKER BO ID : 1208160012345678",
            "HOLDING STATEMENT AS ON 31-Oct-2026",
            // Blank Current Bal: quantity unknown, never Frozen/Free Bal.
            "INE002A01018\tRELIANCE INDUSTRIES LTD\t\t0\t0\t0\t100\t1,228.80\t1,22,880.00",
            // Blank security name: quantity still the Current Bal cell.
            "INE040A01034\t\t15\t0\t0\t0\t15\t1,600.00\t24,000.00",
            "MUTUAL FUND UNITS HELD AS ON 31-Oct-2026",
        ).joinToString("\n")
        val result = CasTextParsers.parseText(text)
        assertEquals(1, result.holdings.size, result.holdings.toString())
        bd("15", result.holdings[0].quantity)
        assertTrue(result.skippedRows >= 1, "skipped=${result.skippedRows}")
        assertTrue(
            result.warnings.any { "no positive quantity" in it },
            result.warnings.toString(),
        )
    }

    @Test
    fun `nsdl summary and detailed equities are exclusive not summed`() {
        val text = listOf(
            "National Securities Depository Limited",
            "NSDL Consolidated Account Statement for the period from 01-Oct-2026 to 31-Oct-2026",
            "In the single name of",
            "TEST HOLDER (PAN: ABCDE1234F)",
            "NSDL Demat Account\tEXAMPLE DP\tDP Id: IN300100 Client Id: 12345678\t1\t26,000.00",
            "NSDL Demat Account\tEXAMPLE DP\tDP ID: IN300100 Client ID: 12345678",
            "Equities (E)",
            "Stock Symbol Company Name Face Value Shares Price Value",
            "INE002A01018 RELIANCE INDUSTRIES LTD 10.00 10 2,500.00 25,000.00",
            "ISIN Description Current Bal Market Price Value",
            "INE002A01018 RELIANCE INDUSTRIES LTD 10 2,600.00 26,000.00",
        ).joinToString("\n")
        val result = CasTextParsers.parseText(text)
        assertEquals(SourceKind.NSDL_CAS, result.source)
        val holding = result.holdings.single()
        bd("10", holding.quantity)
        bd("26000.00", holding.currentValue)
        assertTrue(result.skippedRows >= 1, "skipped=${result.skippedRows}")
        assertTrue(
            result.warnings.any { "summary/detailed exclusivity" in it },
            result.warnings.toString(),
        )
    }

    @Test
    fun `nsdl summary quantity is shares cell not max candidate`() {
        val text = listOf(
            "National Securities Depository Limited",
            "NSDL Consolidated Account Statement for the period from 01-Oct-2026 to 31-Oct-2026",
            "NSDL Demat Account\tEXAMPLE DP\tDP Id: IN300100 Client Id: 12345678\t1\t25,000.00",
            "NSDL Demat Account\tEXAMPLE DP\tDP ID: IN300100 Client ID: 12345678",
            "Equities (E)",
            "Stock Symbol Company Name Face Value Shares Price Value",
            "INE002A01018 RELIANCE INDUSTRIES LTD 1,000.00 10 2,500.00 25,000.00",
        ).joinToString("\n")
        val result = CasTextParsers.parseText(text)
        val holding = result.holdings.single()
        bd("10", holding.quantity)
        bd("2500.00", holding.price)
    }

    @Test
    fun `nsdl mf ambiguous template and zero avg cost`() {
        val text = listOf(
            "National Securities Depository Limited",
            "NSDL Consolidated Account Statement for the period from 01-Oct-2026 to 31-Oct-2026",
            "Mutual Fund Folios\t2\t50,000.00",
            "Mutual Fund Folios (F)",
            // 4 data cells matches no positional template: NeedsReview.
            "INF204K01UN5\tExample Flexi Cap\t12345678/90\tDIRECT\t1,000.000\t50.00\t50,000.00\t5,000.00",
            // Avg cost / total cost printed zero: unknown, never 0.
            "INF579M01019\tExample Focused\t55555/1\tDIRECT\t100.000\t0\t0\t500.00\t50,000.00\t0\t0",
        ).joinToString("\n")
        val result = CasTextParsers.parseText(text)
        assertEquals(1, result.holdings.size, result.holdings.toString())
        assertNull(result.holdings[0].averageCost)
        assertTrue(result.skippedRows >= 1, "skipped=${result.skippedRows}")
        assertTrue(
            result.warnings.any { "NeedsReview" in it },
            result.warnings.toString(),
        )
    }

    @Test
    fun `cdsl invested is never read as value`() {
        val text = """
            Central Depository Services (India) Limited
            Consolidated Account Statement for the period from 01-Oct-2026 to 31-Oct-2026
            Mutual Fund Folios 1 50,000.00
            MUTUAL FUND UNITS HELD AS ON 31-Oct-2026
            Example Flexi Cap Fund INF204K01UN5 12345678/90 DIRECT 100.000 500.0000 45,000.00 -- --
        """.trimIndent()
        val result = CasTextParsers.parseText(text)
        val mf = result.holdings.single()
        bd("100.000", mf.quantity)
        assertNull(mf.currentValue)
        bd("450", mf.averageCost)
    }

    @Test
    fun `unsupported marker does not switch cdsl sections`() {
        val text = """
            Central Depository Services (India) Limited
            Consolidated Account Statement for the period from 01-Oct-2026 to 31-Oct-2026
            CDSL Demat Account EXAMPLE BROKER DP Id: 12081600 Client Id: 12345678 1 12,288.00
            DP Name : EXAMPLE BROKER BO ID : 1208160012345678
            HOLDING STATEMENT AS ON 31-Oct-2026
            Alternate Investment Fund (A)
            INE002A01018 RELIANCE INDUSTRIES LTD 10 0 0 0 10 1,228.80 12,288.00
            MUTUAL FUND UNITS HELD AS ON 31-Oct-2026
        """.trimIndent()
        val result = CasTextParsers.parseText(text)
        assertEquals(1, result.holdings.size, result.holdings.toString())
        bd("10", result.holdings[0].quantity)
    }
}
