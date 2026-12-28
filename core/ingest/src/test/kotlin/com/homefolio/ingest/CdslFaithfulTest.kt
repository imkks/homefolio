package com.homefolio.ingest

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal

/**
 * Faithful CDSL path: casparser cdsl.py layout (roster, descriptive MF
 * blocks, per-account HOLDING STATEMENT, MUTUAL FUND UNITS HELD table)
 * converted per Chavanni _parse_demat_cas. Holdings only — transaction
 * sections are switched off, descriptive UCC/folio blocks are scheme
 * metadata, never holdings rows.
 */
class CdslFaithfulTest {

    private fun bd(expected: String, actual: BigDecimal?) {
        assertEquals(0, BigDecimal(expected).compareTo(actual), "expected $expected got $actual")
    }

    private val cdsl = """
        Central Depository Services (India) Limited
        Consolidated Account Statement for the period from 01-Oct-2026 to 31-Oct-2026
        In the single name of
        TEST HOLDER (PAN: ABCDE1234F)
        CDSL Demat Account EXAMPLE BROKER DP Id: 12081600 Client Id: 12345678 2 1,72,880.00
        Mutual Fund Folios 1 50,000.00
        AMC Name : Example AMC
        Scheme Name : Example Flexi Cap Fund Direct Growth Scheme Code : EXFLEX
        Folio No : 12345678/90
        ISIN : INF204K01UN5 UCC : UCC12345
        DP Name : EXAMPLE BROKER BO ID : 1208160012345678
        STATEMENT OF TRANSACTIONS
        02-Oct-2026 On-Market Purchase INE002A01018 10 110
        HOLDING STATEMENT AS ON 31-Oct-2026
        ISIN Security Current Bal Frozen Bal Pledge Bal Pledge Setup Bal Free Bal Market Price Value
        INE002A01018 RELIANCE INDUSTRIES LTD 100 0 10 0 90 1,228.80 1,22,880.00
        INF277K01101 EXAMPLE INDEX FUND ETF 1087.322 0 0 0 1087.322 45.98 50,000.00
        INE040A01034 HDFC BANK LTD 15 -- -- -- -- 1,600.00 24,000.00
        Sub Total 1,96,880.00
        MUTUAL FUND UNITS HELD AS ON 31-Oct-2026
        Scheme Name ISIN Folio ARN Units NAV Invested Value TER Commission Profit Return
        EXFLEX - Example Flexi Cap Fund Direct Growth INF204K01UN5 12345678/90 DIRECT 1087.322 39.9037 43,388.00 50,000.00 0.50 0.00 6,612.00 15.24
    """.trimIndent()

    @Test
    fun `cdsl faithful holdings only no transactions descriptive blocks not holdings`() {
        val result = CasTextParsers.parseText(cdsl)
        assertEquals(SourceKind.CDSL_CAS, result.source)
        assertEquals(0, result.transactions.size)
        // Reliance + HDFC equities, ETF routed to MF, MF folio holding.
        assertEquals(4, result.holdings.size)
        assertEquals(0, result.skippedRows)
        assertTrue(result.warnings.none { "without an ISIN" in it })
        assertTrue(result.warnings.any { "closing holdings" in it })
    }

    @Test
    fun `cdsl holdings row positional current price value pledge ignored`() {
        val result = CasTextParsers.parseText(cdsl)
        val reliance = result.holdings.first { it.instrument.isin == "INE002A01018" }
        bd("100", reliance.quantity) // Current Bal, not Free 90
        bd("1228.80", reliance.price)
        bd("122880.00", reliance.currentValue)
        assertNull(reliance.averageCost) // cost unknown, never value-as-cost
        assertTrue(reliance.accountMasked!!.startsWith("••••••"))
        assertTrue(reliance.accountMasked!!.endsWith("5678"))
        val hdfc = result.holdings.first { it.instrument.isin == "INE040A01034" }
        bd("15", hdfc.quantity)
        bd("24000.00", hdfc.currentValue)
    }

    @Test
    fun `cdsl mf units held invested is total cost value separate ucc folio kept`() {
        val result = CasTextParsers.parseText(cdsl)
        val mf = result.holdings.first {
            it.instrument.isin == "INF204K01UN5"
        }
        bd("1087.322", mf.quantity)
        bd("39.9037", mf.price)
        bd("50000.00", mf.currentValue)
        // averageCost = total_cost / units (43388/1087.322), not NAV.
        assertTrue(
            mf.averageCost!!.subtract(BigDecimal("39.9037")).abs() <
                BigDecimal("0.01"),
        )
        assertTrue(mf.instrument.folioMasked!!.endsWith("90"))
        assertEquals("UCC12345", mf.rawFields["ucc"])
        bd("6612.00", mf.rawFields["pnl"]?.let(::BigDecimal))
    }

    @Test
    fun `cdsl etf in demat table routes to mutual fund holding`() {
        val result = CasTextParsers.parseText(cdsl)
        val etf = result.holdings.first { it.instrument.isin == "INF277K01101" }
        bd("1087.322", etf.quantity)
        bd("50000.00", etf.currentValue)
        assertNull(etf.instrument.folioMasked)
    }

    @Test
    fun `cdsl mf row without isin inferred from scheme meta`() {
        val text = cdsl.replace(
            "EXFLEX - Example Flexi Cap Fund Direct Growth INF204K01UN5 12345678/90",
            "EXFLEX - Example Flexi Cap Fund Direct Growth 12345678/90",
        )
        val result = CasTextParsers.parseText(text)
        val mf = result.holdings.firstOrNull { it.instrument.isin == "INF204K01UN5" }
        assertTrue(mf != null, "holdings: ${result.holdings.map { it.instrument.isin }}")
        assertTrue(result.warnings.any { "inferred INF204K01UN5" in it })
    }

    @Test
    fun `cdsl reduced mf row units nav value no invested`() {
        val text = """
            Central Depository Services (India) Limited
            Consolidated Account Statement for the period from 01-Oct-2026 to 31-Oct-2026
            Mutual Fund Folios 1 12,064.82
            MUTUAL FUND UNITS HELD AS ON 31-Oct-2026
            Example Flexi Cap Fund INF204K01UN5 12345678/90 100.123 120.50 12,064.82
        """.trimIndent()
        val result = CasTextParsers.parseText(text)
        assertEquals(1, result.holdings.size)
        bd("100.123", result.holdings[0].quantity)
        bd("12064.82", result.holdings[0].currentValue)
        assertNull(result.holdings[0].averageCost)
    }
}
