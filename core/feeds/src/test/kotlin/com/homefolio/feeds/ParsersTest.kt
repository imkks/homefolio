package com.homefolio.feeds

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ParsersTest {
    private fun fixture(name: String): String =
        checkNotNull(javaClass.getResource("/fixtures/$name")) { "missing fixture $name" }
            .readText()

    @Test
    fun `amfi 8-field layout with headings, dash ISIN and missing NAV`() {
        val result = AmfiNavParser.parse(fixture("amfi-navall-8field.txt"))
        assertEquals(3, result.items.size)
        assertEquals(1, result.skippedLines) // the N.A. row
        val axis = result.items.first()
        assertEquals("135762", axis.schemeCode)
        assertEquals("INF846K01WO1", axis.isinGrowthOrPayout)
        assertNull(axis.isinReinvestment)
        assertEquals("Direct Plan", axis.plan)
        assertEquals("Growth Option", axis.option)
        assertEquals(BigDecimal("30.7694"), axis.nav)
        assertEquals(LocalDate.of(2026, 11, 6), axis.date)
        assertEquals("Axis Mutual Fund", axis.fundHouse)
        assertTrue(axis.category!!.contains("Large Cap"))
    }

    @Test
    fun `amfi legacy 6-field layout`() {
        val result = AmfiNavParser.parse(fixture("amfi-navall-6field.txt"))
        assertEquals(1, result.items.size)
        val row = result.items.single()
        assertEquals("119551", row.schemeCode)
        assertNull(row.plan)
        assertEquals(BigDecimal("376.4321"), row.nav)
        assertEquals(LocalDate.of(2026, 5, 11), row.date)
    }

    @Test
    fun `mfapi history meta, string navs, dd-MM-yyyy dates, zero nav dropped`() {
        val history = MfApiParser.parse(fixture("mfapi-history.json"))
        assertEquals("125497", history.schemeCode)
        assertEquals("INF179K01BB2", history.isinGrowth)
        assertNull(history.isinDivReinvestment)
        assertEquals(2, history.navs.size)
        assertEquals(LocalDate.of(2023, 12, 31), history.navs[0].date)
        assertEquals(BigDecimal("45.12300"), history.navs[0].nav)
    }

    @Test
    fun `mfapi non-success status is an error`() {
        assertThrows<IllegalArgumentException> {
            MfApiParser.parse("""{"meta":{},"data":[],"status":"FAIL"}""")
        }
    }

    @Test
    fun `nse udiff bhavcopy`() {
        val result = NseBhavcopyParser.parseCsv(fixture("nse-bhavcopy-udiff.csv"))
        assertEquals(2, result.items.size)
        val reliance = result.items.first()
        assertEquals("RELIANCE", reliance.symbol)
        assertEquals("EQ", reliance.series)
        assertEquals(LocalDate.of(2026, 12, 24), reliance.date)
        assertEquals(BigDecimal("2940.25"), reliance.close)
        assertEquals(1234567L, reliance.volume)
        assertEquals("INE002A01018", reliance.isin)
        assertEquals(1, NseBhavcopyParser.equities(result.items).size)
    }

    @Test
    fun `nse legacy bhavcopy`() {
        val result = NseBhavcopyParser.parseCsv(fixture("nse-bhavcopy-legacy.csv"))
        assertEquals(2, result.items.size)
        assertEquals("M&M", result.items[1].symbol)
        assertEquals(LocalDate.of(2026, 12, 24), result.items[0].date)
        assertEquals(BigDecimal("2940.25"), result.items[0].close)
    }

    @Test
    fun `nse full bhavdata layout yields no rows per oracle`() {
        // The bhavdata layout has no ISIN column; Chavanni
        // parse_bhavcopy_csv drops every such row (missing ISIN reads
        // as empty), it does not price by symbol. No app caller
        // fetches this file.
        val csv = """
            SYMBOL,SERIES,DATE1,PREV_CLOSE,OPEN_PRICE,HIGH_PRICE,LOW_PRICE,LAST_PRICE,CLOSE_PRICE,AVG_PRICE,TTL_TRD_QNTY,TURNOVER_LACS,NO_OF_TRADES,DELIV_QTY,DELIV_PER
            RELIANCE, EQ, 24-Dec-2026, 2895.00, 2900.00, 2950.50, 2880.00, 2941.00, 2940.25, 2920.00, 1234567, 362000.00, 45678, 500000, 40.50
        """.trimIndent()
        val result = NseBhavcopyParser.parseCsv(csv)
        assertEquals(0, result.items.size)
        assertEquals(1, result.skippedLines)
    }

    @Test
    fun `nse negative prev close drops row and short row keeps null prev`() {
        // parse_event_decimal rejects negatives, so a negative
        // prev_close drops the whole row (only blank/zero prev_close
        // is nulled). A row short of the prev_close column reads it
        // as empty (DictReader), so it is kept with null prev_close.
        val csv = """
            TradDt,TckrSymb,SctySrs,ClsPric,PrvsClsgPric,ISIN
            2026-12-24,NEGP,EQ,200.00,-5.00,INENEGP01011
            2026-12-24,SHRT,EQ,200.00
        """.trimIndent()
        // SHRT has no ISIN either (short row), so use a header where
        // prev_close is the trailing column for the kept row.
        val csv2 = """
            TradDt,TckrSymb,SctySrs,ClsPric,ISIN,PrvsClsgPric
            2026-12-24,SHRT,EQ,200.00,INESHRT01011
        """.trimIndent()
        assertEquals(0, NseBhavcopyParser.parseCsv(csv).items.size)
        val row = NseBhavcopyParser.parseCsv(csv2).items.single()
        assertEquals("SHRT", row.symbol)
        assertNull(row.prevClose)
    }

    @Test
    fun `nse bhavcopy zip is unzipped in memory`() {
        val bytes = ByteArrayOutputStream().also { bos ->
            ZipOutputStream(bos).use { zip ->
                zip.putNextEntry(ZipEntry("BhavCopy_NSE_CM_0_0_0_20261224_F_0000.csv"))
                zip.write(fixture("nse-bhavcopy-udiff.csv").toByteArray())
                zip.closeEntry()
            }
        }.toByteArray()
        assertEquals(2, NseBhavcopyParser.parseZip(bytes).items.size)
    }

    @Test
    fun `yahoo chart closes, null holiday dropped, exchange timezone dates`() {
        val chart = YahooChartParser.parse(fixture("yahoo-chart.json"))
        assertEquals("RELIANCE.NS", chart.symbol)
        assertEquals("INR", chart.currency)
        assertEquals(2, chart.closes.size)
        assertEquals(LocalDate.of(2026, 12, 23), chart.closes[0].date)
        assertEquals(BigDecimal("2940.25"), chart.closes[1].nav)
        assertEquals(LocalDate.of(2026, 12, 25), chart.closes[1].date)
        assertEquals(2, chart.adjustedCloses.size)
    }

    @Test
    fun `yahoo error payload throws`() {
        assertThrows<IllegalArgumentException> {
            YahooChartParser.parse(
                """{"chart":{"result":null,"error":{"code":"Not Found","description":"No data found"}}}""",
            )
        }
    }

    @Test
    fun `mini json preserves number precision and escapes`() {
        val parsed = MiniJson.parse("""{"a": 1234.5678, "b": "x\"y\\z", "c": [true, null]}""")
            .asJsonObject("root")
        assertEquals(BigDecimal("1234.5678"), parsed["a"])
        assertEquals("x\"y\\z", parsed["b"])
    }

    @Test
    fun `bhavcopy zip decompressed size is capped`() {
        val csv = "TradDt,TckrSymb,SctySrs,ClsPric\n" + "x".repeat(4096)
        val bytes = ByteArrayOutputStream().also { bos ->
            ZipOutputStream(bos).use { zip ->
                zip.putNextEntry(ZipEntry("BhavCopy.csv"))
                zip.write(csv.toByteArray())
                zip.closeEntry()
            }
        }.toByteArray()
        assertThrows<IllegalArgumentException> {
            NseBhavcopyParser.parseZip(bytes, maxUncompressedBytes = 1024)
        }
    }

    @Test
    fun `mini json rejects deep nesting and giant exponents`() {
        assertThrows<IllegalArgumentException> {
            MiniJson.parse("[".repeat(500) + "]".repeat(500))
        }
        assertThrows<IllegalArgumentException> { MiniJson.parse("1e999999") }
        assertThrows<IllegalArgumentException> { MiniJson.parse("1E+999999") }
    }
}
