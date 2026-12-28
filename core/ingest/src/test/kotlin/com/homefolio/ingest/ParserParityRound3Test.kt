package com.homefolio.ingest

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Round 3 parity critique fixes against the remaining grouped
 * divergences in docs/parser-transliteration.md. Synthetic only.
 */
class ParserParityRound3Test {

    private fun List<String>.anyContains(needle: String): Boolean =
        any { it.contains(needle, ignoreCase = true) }

    // Zero-holdings/NPS fallback group: a consolidated demat CAS is
    // holdings only (cas_pdf.py:277 _parse_demat_cas). When the
    // faithful reader reads no holdings, the legacy fallback may
    // rescue holdings but must not leak the transaction section.
    @Test
    fun `nsdl consolidated fallback rescues holdings only`() {
        val text = """
            NATIONAL SECURITIES DEPOSITORY LIMITED
            NSDL Consolidated Account Statement
            Consolidated Account Statement for the period from 01-Apr-2024 to 30-Apr-2024
            TEST HOLDER (PAN: $SYNTHETIC_PAN)
            HOLDING STATEMENT AS ON 30-Apr-2024
            ISIN Security Current Balance Free Balance Rate Value
            INE002A01018 RELIANCE INDUSTRIES LTD 100 100 1,228.80 1,22,880.00
            MUTUAL FUND UNITS HELD AS ON 30-Apr-2024
            Transaction Statement
            02-Apr-2024 INE002A01018 RELIANCE Inter-Depository Transfer from CDSL By Transfer 10 110
        """.trimIndent()
        val result = CasTextParsers.parseText(text)
        assertEquals(SourceKind.NSDL_CAS, result.source)
        assertEquals(1, result.holdings.size, "holdings=${result.holdings}")
        assertEquals(0, result.transactions.size, "txns=${result.transactions}")
        assertTrue(result.warnings.anyContains("holdings only"))
        assertTrue(result.skippedRows >= 1, "skipped=${result.skippedRows}")
    }

    // _merge_isin_rows exact-dedup group: Chavanni sums
    // (cas_pdf.py:85-123); Homefolio keeps one exact repeat as an
    // anti-double-count superset, but it must be named, not silent.
    @Test
    fun `cdsl exact duplicate holding row named not summed`() {
        val text = """
            Central Depository Services (India) Limited
            Consolidated Account Statement for the period from 01-Apr-2024 to 30-Apr-2024
            In the single name of
            TEST HOLDER (PAN: $SYNTHETIC_PAN)
            CDSL Demat Account EXAMPLE BROKER DP Id: 12081600 Client Id: 12345678 1 1,22,880.00
            DP Name : EXAMPLE BROKER BO ID : 1208160012345678
            HOLDING STATEMENT AS ON 30-Apr-2024
            ISIN Security Current Bal Frozen Bal Pledge Bal Pledge Setup Bal Free Bal Market Price Value
            INE002A01018 RELIANCE INDUSTRIES LTD 100 0 0 0 100 1,228.80 1,22,880.00
            INE002A01018 RELIANCE INDUSTRIES LTD 100 0 0 0 100 1,228.80 1,22,880.00
            MUTUAL FUND UNITS HELD AS ON 30-Apr-2024
        """.trimIndent()
        val result = CasTextParsers.parseText(text)
        assertEquals(1, result.holdings.size, "holdings=${result.holdings}")
        assertTrue(
            result.holdings[0].quantity!!.compareTo(
                java.math.BigDecimal("100"),
            ) == 0,
            "quantity=${result.holdings[0].quantity}",
        )
        assertTrue(
            result.warnings.anyContains("exact duplicate"),
            "warnings=${result.warnings}",
        )
    }

    // Balance-warning group: oracle CDSL branch warns specifically
    // when no holdings rows were read against a reported balance
    // (cas_pdf.py:514-524).
    @Test
    fun `cdsl reported balance no holdings rows warning`() {
        val text = """
            Central Depository Services (India) Limited
            Consolidated Account Statement for the period from 01-Apr-2024 to 30-Apr-2024
            In the single name of
            TEST HOLDER (PAN: $SYNTHETIC_PAN)
            CDSL Demat Account EXAMPLE BROKER DP Id: 12081600 Client Id: 12345678 1 1,22,880.00
            DP Name : EXAMPLE BROKER BO ID : 1208160012345678
            HOLDING STATEMENT AS ON 30-Apr-2024
            ISIN Security Current Bal Frozen Bal Pledge Bal Pledge Setup Bal Free Bal Market Price Value
            MUTUAL FUND UNITS HELD AS ON 30-Apr-2024
        """.trimIndent()
        val result = CasTextParsers.parseText(text)
        assertTrue(result.holdings.isEmpty(), "holdings=${result.holdings}")
        assertEquals(0, result.transactions.size)
        assertTrue(
            result.warnings.anyContains("no holdings rows were read"),
            "warnings=${result.warnings}",
        )
    }
}
