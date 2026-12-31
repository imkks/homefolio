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
        assertEquals("XXXX2345", mf.rawFields["ucc"]) // UCC masked, never raw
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

    @Test
    fun `cdsl equity names with numbers hyphens and maturity years parse accurately`() {
        val tabText = listOf(
            "Central Depository Services (India) Limited",
            "Consolidated Account Statement for the period from 01-Oct-2026 to 31-Oct-2026",
            "In the single name of",
            "TEST HOLDER (PAN: ABCDE1234F)",
            "CDSL Demat Account\tZERODHA BROKING LTD\tDP Id: 12081600 Client Id: 12345678\t4\t4,55,250.00",
            "DP Name : ZERODHA BROKING LTD",
            "BO ID : 1208160012345678",
            "HOLDING STATEMENT AS ON 31-Oct-2026",
            "ISIN\tSecurity\tCurrent Bal\tFrozen Bal\tPledge Bal\tPledge Setup Bal\tFree Bal\tMarket Price\tValue",
            "INE001A01036\t3M INDIA LTD\t10\t0\t0\t0\t10\t30,000.00\t3,00,000.00",
            "INE155A01022\tTATA MOTORS - DVR\t20\t0\t0\t0\t20\t500.00\t10,000.00",
            "INF109KC1NT3\tICICI PRUDENTIAL NIFTY 50 ETF\t100\t0\t0\t0\t100\t250.00\t25,000.00",
            "IN0020200010\t7.50% GOI 2034\t200\t0\t0\t0\t200\t101.25\t20,250.00",
            "Sub Total\t3,55,250.00",
        ).joinToString("\n")
        val result = CasTextParsers.parseText(tabText)
        assertEquals(4, result.holdings.size, result.holdings.toString())
        val threeM = result.holdings.first { it.instrument.isin == "INE001A01036" }
        bd("10", threeM.quantity)
        assertEquals("3M INDIA LTD", threeM.instrument.name)
        assertEquals("ZERODHA BROKING LTD", threeM.rawFields["broker_name"])
        val tata = result.holdings.first { it.instrument.isin == "INE155A01022" }
        bd("20", tata.quantity)
        assertEquals("TATA MOTORS - DVR", tata.instrument.name)
        val niftyEtf = result.holdings.first { it.instrument.isin == "INF109KC1NT3" }
        bd("100", niftyEtf.quantity)
        bd("250.00", niftyEtf.price)
        val goi = result.holdings.first { it.instrument.isin == "IN0020200010" }
        bd("200", goi.quantity)
        bd("20250.00", goi.currentValue)

        // Flat-token mode (no tabs) must also survive numbers/hyphens/years.
        val flatText = tabText.replace('\t', ' ')
        val flatResult = CasTextParsers.parseText(flatText)
        assertEquals(4, flatResult.holdings.size)
        bd("10", flatResult.holdings.first { it.instrument.isin == "INE001A01036" }.quantity)
        bd("20", flatResult.holdings.first { it.instrument.isin == "INE155A01022" }.quantity)
        bd("100", flatResult.holdings.first { it.instrument.isin == "INF109KC1NT3" }.quantity)
        bd("200", flatResult.holdings.first { it.instrument.isin == "IN0020200010" }.quantity)
    }

    @Test
    fun `cdsl mf names with numbers split arn isin merge trailing dashes and metadata`() {
        val text = """
            Central Depository Services (India) Limited
            Consolidated Account Statement for the period from 01-Oct-2026 to 31-Oct-2026
            In the single name of
            HOLDER ONE (PAN: ABCDE1234F)
            CDSL Demat Account BROKER ONE DP Id: 12081600 Client Id: 11111111 0 0.00
            CDSL Demat Account BROKER TWO DP Id: 12088700 Client Id: 22222222 0 0.00
            Mutual Fund Folios 3 1,10,000.00
            Scheme Name : SBI Nifty 50 Index Fund
            Direct Plan Growth Scheme Code : SBIN50
            Folio No : 91012112582/0
            ISIN : INF200K01VT2 UCC : U111
            MUTUAL FUND UNITS HELD AS ON 31-Oct-2026
            SBIN50 - SBI Nifty 50 Index Fund Direct Plan Growth INF200K01VT2 910121125 ARN - 12345 100.000 200.0000 18,000.00 20,000.00 0.50 10.00 2,000.00 11.11
            82/0
            360 ONE Focused Equity Fund Direct Growth INF579M01019 55555/1 DIRECT 100.000 500.0000 50,000.00 -- --
            360 ONE Focused Equity Fund Direct Growth INF579M01019 66666/2 DIRECT 80.000 500.0000 35,000.00 40,000.00
        """.trimIndent()
        val result = CasTextParsers.parseText(text)
        // Chavanni _merge_isin_rows keys by ISIN only (cas_pdf.py:85-123):
        // the two 360 ONE folios merge into one holding.
        assertEquals(2, result.holdings.size, result.holdings.toString())
        val sbi = result.holdings.first { it.instrument.isin == "INF200K01VT2" }
        bd("100.000", sbi.quantity)
        bd("200.0000", sbi.price)
        bd("20000.00", sbi.currentValue)
        assertEquals("ARN-12345", sbi.rawFields["distrib_mode"])
        assertEquals("0.50", sbi.rawFields["ter"])
        assertEquals("10.00", sbi.rawFields["commission"])
        assertEquals("XXXX", sbi.rawFields["ucc"]) // UCC masked, never raw
        assertTrue(sbi.instrument.folioMasked!!.endsWith("82/0") || sbi.instrument.folioMasked!!.endsWith("2/0"))
        val merged = result.holdings.single { it.instrument.isin == "INF579M01019" }
        bd("180.000", merged.quantity)
        // First folio printed invested 50,000 with value "--": invested
        // is never read as value, and unknown is null, never zero -
        // so the merged value is unknown, not the second folio's
        // 40,000 presented as the total. Total cost sums both.
        assertNull(merged.currentValue)
        assertTrue(
            result.warnings.any { "partial" in it },
            result.warnings.toString(),
        )
        bd("85000.00", merged.rawFields["total_cost"]?.let(::BigDecimal))
        assertTrue(result.holdings.all { it.panMasked != null })
    }

    @Test
    fun `cdsl page scoped phases and wrapped isin soft hyphen splice`() {
        val page1 = "Central Depository Services (India) Limited\nConsolidated Account Statement for the period from 01-Oct-2026 to 31-Oct-2026"
        val page2 = """
            In the single name of
            HOLDER ONE (PAN: ABCDE1234F)
            CDSL Demat Account EXAMPLE BROKER DP Id: 12081600 Client Id: 12345678 1 12,288.00
        """.trimIndent()
        val page3 = """
            DP Name : EXAMPLE BROKER BO ID : 1208160012345678
            HOLDING STATEMENT AS ON 31-Oct-2026
            ISIN Security Current Bal Frozen Bal Pledge Bal Pledge Setup Bal Free Bal Market Price Value
            INE002A010${"\u00AD"}
            18 RELIANCE INDUSTRIES LTD 10 0 0 0 10 1,228.80 12,288.00
        """.trimIndent()
        val result = CasTextParsers.parseText(listOf(page1, page2, page3).joinToString("\u000C"))
        assertEquals(1, result.holdings.size)
        assertEquals("INE002A01018", result.holdings[0].instrument.isin)
        bd("10", result.holdings[0].quantity)
        bd("12288.00", result.holdings[0].currentValue)
    }

    @Test
    fun `nsdl consolidated bonds and mf folios f section markers`() {
        val text = listOf(
            "National Securities Depository Limited",
            "NSDL Consolidated Account Statement for the period from 01-Oct-2026 to 31-Oct-2026",
            "In the single name of",
            "TEST HOLDER (PAN: ABCDE1234F)",
            "NSDL Demat Account\tEXAMPLE DP\tDP Id: IN300100 Client Id: 12345678\t1\t1,00,000.00",
            "Mutual Fund Folios\t1\t50,000.00",
            "NSDL Demat Account\tEXAMPLE DP\tDP ID: IN300100 Client ID: 12345678",
            "Corporate Bonds (C)",
            "ISIN\tDescription\tFrequency\tCoupon\tMaturity\tNo of Bonds\tFace Value\tValue",
            "INE123A07011\tACME BOND 2030\tAnnual\t8.10\t15-Mar-2030\t100\t1,000.00\t1,00,000.00",
            "Alternate Investment Fund (A)",
            "INE999A01019\tIGNORED AIF\t10\t100.00\t1,000.00",
            "Mutual Fund Folios (F)",
            "INF204K01UN5\tExample Flexi Cap\t12345678/90\tDIRECT\t1,000.000\t45.00\t45,000.00\t50.00\t50,000.00\t5,000.00\t11.11",
        ).joinToString("\n")
        val result = CasTextParsers.parseText(text)
        assertEquals(SourceKind.NSDL_CAS, result.source)
        assertEquals(2, result.holdings.size, result.holdings.toString())
        // AIF section row: named, counted skip, not silently dropped.
        assertTrue(result.skippedRows >= 1, "skipped=${result.skippedRows}")
        assertTrue(
            result.warnings.any { "unsupported section" in it },
            result.warnings.toString(),
        )
        val bond = result.holdings.first { it.instrument.isin == "INE123A07011" }
        assertEquals("bond", bond.rawFields["holdingKind"])
        assertEquals("8.10", bond.rawFields["coupon_rate"])
        assertEquals("Annual", bond.rawFields["coupon_frequency"])
        assertEquals("15-Mar-2030", bond.rawFields["maturity_date"])
        bd("100000.00", bond.currentValue)
        // cas_pdf.py _parse_demat_cas: px = market price or value/qty.
        bd("1000", bond.price)
        val mf = result.holdings.first { it.instrument.isin == "INF204K01UN5" }
        bd("1000.000", mf.quantity)
        bd("50.00", mf.price)
        bd("50000.00", mf.currentValue)
        assertEquals("5000.00", mf.rawFields["pnl"])
    }

    @Test
    fun `cdsl nps section is count warning only no amounts or pran`() {
        val text = listOf(
            "Central Depository Services (India) Limited",
            "Consolidated Account Statement for the period from 01-Oct-2026 to 31-Oct-2026",
            "In the single name of",
            "TEST HOLDER (PAN: ABCDE1234F)",
            "CDSL Demat Account\tEXAMPLE DP\tDP Id: 12081600 Client Id: 12345678\t1\t10,000.00",
            "DP Name : EXAMPLE DP BO ID : 1208160012345678",
            "HOLDING STATEMENT AS ON 31-Oct-2026",
            "INE002A01018\tRELIANCE\t10\t0\t0\t0\t10\t1,000.00\t10,000.00",
            "NPS-SP: PROTEAN",
            "PRAN ID: 110099887766",
            "Holding Statement as on 31-Oct-2026",
            "NPS TRUST A/C HDFC PENSION FUND SCHEME E - TIER I\t100.5000\t45.0000\t4,522.50",
            "NPS TRUST A/C HDFC PENSION FUND SCHEME C - TIER II\t50.0000\t20.0000\t1,000.00",
            "Portfolio Value INR 5,522.50",
        ).joinToString("\n")
        val result = CasTextParsers.parseText(text)
        // Chavanni count warning only (cas_pdf.py:703-707).
        assertTrue(
            result.warnings.any {
                it == "NPS holdings (2 schemes) detected in Demat CAS; " +
                    "NPS ledger tracking is not yet supported and was skipped."
            },
            result.warnings.toString(),
        )
        assertTrue(result.warnings.none { it.startsWith("NPS summary read") })
        val allText = result.warnings.joinToString(" ") +
            result.holdings.toString()
        for (leak in listOf(
            "110099887766", "7766", "5522.50", "5,522.50", "PROTEAN",
            "PRAN", "Tier I", "Tier II", "100.5000", "4,522.50",
        )) {
            assertTrue(leak !in allText, "$leak leaked: $allText")
        }
    }
}
