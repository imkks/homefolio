package com.homefolio.feeds

import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Fixtures captured from the live public endpoints on 25-Dec-2026
 * (NAV/trade date 24-Dec-2026). Public market data only; see
 * docs/feeds-verification.md for what was requested and observed.
 */
class LiveFormatTest {
    private fun fixture(name: String): String =
        checkNotNull(javaClass.getResource("/fixtures/$name")) { "missing fixture $name" }
            .readText()

    @Test
    fun `amfi live excerpt 8-field CRLF space-blank lines stale empty plan`() {
        val result = AmfiNavParser.parse(fixture("amfi-navall-live-2026-12-24.txt"))
        assertEquals(3, result.items.size)
        assertEquals(0, result.skippedLines)

        val growth = result.items[0]
        assertEquals("135762", growth.schemeCode)
        assertEquals("INF846K01WO1", growth.isinGrowthOrPayout)
        assertNull(growth.isinReinvestment)
        assertEquals("Direct Plan", growth.plan)
        assertEquals("Growth Option", growth.option)
        assertEquals(BigDecimal("31.4089"), growth.nav)
        assertEquals(LocalDate.of(2026, 12, 24), growth.date)
        assertEquals("Axis Mutual Fund", growth.fundHouse)
        assertTrue(growth.category!!.startsWith("Open Ended Schemes("))

        val idcw = result.items[1]
        assertEquals("INF846K01WQ6", idcw.isinReinvestment)
        assertEquals("IDCW Option", idcw.option)

        // Stale/defunct row: empty Plan/Option in the live file must become
        // null (unknown=null), never "", and the old NAV date is preserved
        // so the cache layer can refuse to regress a newer price.
        val stale = result.items[2]
        assertEquals("130947", stale.schemeCode)
        assertNull(stale.plan)
        assertNull(stale.option)
        assertEquals(BigDecimal("14.9782"), stale.nav)
        assertEquals(LocalDate.of(2020, 4, 24), stale.date)
        assertEquals("ICICI Prudential Mutual Fund", stale.fundHouse)
    }

    @Test
    fun `amfi grouped nav dropped per oracle and amc name with parentheses`() {
        // Chavanni parse_nav_all routes NAV through parse_event_decimal,
        // which rejects commas: a grouped NAV row is dropped, not
        // ungrouped (differential amfi_8field pins this). The AMC name
        // with parentheses is still a fund house, not a heading.
        val text = """
            Scheme Code;ISIN Div Payout/ ISIN Growth;ISIN Div Reinvestment;Scheme Name;Plan;Option;Net Asset Value;Date
            Open Ended Schemes(Debt Scheme - Liquid Fund)
            Synthetic (India) Mutual Fund
            119551;INF200K01RQ2;-;Synthetic Liquid Fund;Direct Plan;Growth;1,376.4321;24-Dec-2026
            119552;INF200K01RR0;-;Synthetic Liquid Fund;Direct Plan;Growth;1376.4321;24-Dec-2026
        """.trimIndent()
        val result = AmfiNavParser.parse(text)
        assertEquals(1, result.skippedLines)
        val row = result.items.single()
        assertEquals("119552", row.schemeCode)
        assertEquals(BigDecimal("1376.4321"), row.nav)
        assertEquals("Synthetic (India) Mutual Fund", row.fundHouse)
        assertTrue(row.category!!.contains("Liquid"))
    }

    @Test
    fun `mfapi latest live payload shape`() {
        val history = MfApiParser.parse(fixture("mfapi-latest-live.json"))
        assertEquals("125497", history.schemeCode)
        assertEquals("SBI Mutual Fund", history.fundHouse)
        assertEquals("INF200K01T51", history.isinGrowth)
        assertNull(history.isinDivReinvestment)
        assertEquals(1, history.navs.size)
        assertEquals(LocalDate.of(2026, 12, 24), history.navs[0].date)
        assertEquals(BigDecimal("212.19830"), history.navs[0].nav)
    }

    @Test
    fun `mfapi empty-string meta fields become null and numeric nav tolerated`() {
        val history = MfApiParser.parse(
            """{"meta":{"scheme_code":125497,"scheme_name":"X","isin_growth":"","isin_div_reinvestment":""},
               "data":[{"date":"24-12-2026","nav":212.1983}],"status":"SUCCESS"}""",
        )
        assertNull(history.isinGrowth)
        assertNull(history.isinDivReinvestment)
        assertEquals(BigDecimal("212.1983"), history.navs.single().nav)
    }

    @Test
    fun `mfapi latest endpoint builder`() {
        assertEquals("https://api.mfapi.in/mf/125497/latest", Endpoints.mfApiLatest("125497"))
    }

    @Test
    fun `nse udiff live excerpt duplicate symbol series and sgb gb series`() {
        val result = NseBhavcopyParser.parseCsv(fixture("nse-bhavcopy-udiff-live-2026-12-24.csv"))
        assertEquals(3, result.items.size)
        assertEquals(0, result.skippedLines)
        assertTrue(result.items.all { it.date == LocalDate.of(2026, 12, 24) })

        // RELIANCE appears in BL and EQ with different closes: filtering by
        // series is mandatory before keying prices by symbol.
        val equities = NseBhavcopyParser.equities(result.items)
        assertEquals(1, equities.size)
        assertEquals("RELIANCE", equities.single().symbol)
        assertEquals(BigDecimal("1228.80"), equities.single().close)
        assertEquals(8846107L, equities.single().volume)

        val sgb = NseBhavcopyParser.sovereignGoldBonds(result.items).single()
        assertEquals("SGBJUN28", sgb.symbol)
        assertEquals("IN0020200104", sgb.isin)
        assertEquals(BigDecimal("12440.61"), sgb.close)
    }
}
