package com.homefolio.feeds

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.time.LocalDate
import java.util.zip.CRC32
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Critique-fix round (prices): exact-match edges against the Chavanni
 * oracle @82c60bf — BSE basic ISO week dates, AMFI Python
 * `splitlines()` boundaries, the Python `strip()` whitespace set in
 * NSE/BSE/HTML sniff, NSE zip duplicate `.csv` entries, and the
 * Python csv field-size limit. Plus the two pinned known divergences
 * (BSE empty ISIN, NSE zip cap) that must stay explicit, not silent.
 * All inputs synthetic.
 */
class PricesCritiqueFixTest {

    private val today: LocalDate = LocalDate.of(2026, 12, 30)

    // ------------------------------------------------------------ BSE dates

    @Test
    fun `bse basic and extended iso week dates parse like date fromisoformat`() {
        // Oracle: date.fromisoformat on TradDt[:10]. 2026W524 and
        // 2026-W52-4 are both 2026-12-24; the no-weekday forms are
        // the Monday 2026-12-21; a basic date with a time tail inside
        // the 10-char slice still parses. Week 53 of 2021 (a 52-week
        // year) and weekday 8 are rejected and the rows dropped.
        val header =
            "TradDt,FinInstrmId,ISIN,TckrSymb,FinInstrmNm,SctySrs,ClsPric,PrvsClsgPric"
        fun row(date: String, scrip: String, isin: String, symbol: String) =
            "$date,$scrip,$isin,$symbol,$symbol Co,A,10.00,9.00"
        val csv = listOf(
            header,
            row("2026W524", "500101", "INEALPA01011", "ALPA"),
            row("2026-W52-4", "500102", "INEBETA01011", "BETA"),
            row("2026W52", "500103", "INEGAMA01011", "GAMA"),
            row("2026-W52", "500104", "INEDELT01011", "DELT"),
            row("20261224", "500105", "INEEPSI01011", "EPSI"),
            row("2026W524T12:00", "500106", "INEZETA01011", "ZETA"),
            row("2021W534", "500107", "INEETAA01011", "ETAA"),
            row("2026W528", "500108", "INETHET01011", "THET"),
        ).joinToString("\n")
        val result = BseBhavcopyParser.parseCsv(csv, today)
        assertEquals(
            listOf(
                "2026-12-24", "2026-12-24", "2026-12-21",
                "2026-12-21", "2026-12-24", "2026-12-24",
            ).map { LocalDate.parse(it) },
            result.items.map { it.tradeDate },
        )
        assertEquals(2, result.skippedLines)
    }

    // ------------------------------------------------- AMFI splitlines/strip

    @Test
    fun `amfi rows split on python splitlines boundaries`() {
        // amfi.py:128 text.splitlines(): \f, \v, U+2028, U+2029,
        // U+0085, U+001C and U+001E are line boundaries too, not just
        // \n/\r. Kotlin lines() would merge these rows into one
        // unparseable line and lose every scheme.
        fun row(code: String, isin: String) =
            "$code;$isin;-;Alpha Fund - Growth;10.5000;24-Dec-2026"
        val boundaries = listOf(
            "\u000C", "\u000B", "\u2028", "\u2029",
            "\u0085", "\u001C", "\u001E", "\r",
        )
        val text = boundaries.mapIndexed { index, boundary ->
            row("10000$index", "INFALPA0101$index") + boundary
        }.joinToString("") + row("100009", "INFALPA01019")
        val result = AmfiNavParser.parse(text, today)
        assertEquals(
            (0..7).map { "10000$it" } + "100009",
            result.items.map { it.schemeCode },
        )
        assertEquals(0, result.skippedLines)
    }

    @Test
    fun `python strip set includes nel nbsp and narrow spaces but not zwsp`() {
        assertEquals(
            "x",
            "\u0085\u00A0\u2007\u202F\u3000x\u0085\u00A0\u2007\u202F".pyStrip(),
        )
        // U+200B zero-width space is not Python whitespace.
        assertEquals("\u200Bx", "\u200Bx".pyStrip())
        assertEquals(
            listOf("a", "b", "c", "d"),
            "a\u000Cb\u2028c\u0085d".pySplitLines(),
        )
        assertEquals(emptyList(), "".pySplitLines())
        assertEquals(listOf("a", ""), "a\n\n".pySplitLines())
    }

    @Test
    fun `amfi fields strip python whitespace`() {
        val text = "100001;\u00A0INFALPA01011\u00A0;-;Alpha Fund - Growth;" +
            "\u00A010.5000\u00A0;24-Dec-2026"
        val row = AmfiNavParser.parse(text, today).items.single()
        assertEquals("INFALPA01011", row.isinGrowthOrPayout)
        assertEquals(BigDecimal("10.5000"), row.nav)
    }

    // ------------------------------------------------------ NSE/BSE strip

    @Test
    fun `nse fields strip python whitespace incl nel`() {
        // Oracle-verified: every field below is .strip()ed by
        // parse_bhavcopy_csv; Kotlin trim() would keep U+0085/U+00A0/
        // U+202F/U+2007 and drop or mangle the row.
        val csv = "TradDt,TckrSymb,SctySrs,ClsPric,PrvsClsgPric,ISIN\n" +
            "\u00852026-12-24\u0085,\u00A0ALPHA\u00A0,\u202FEQ\u202F," +
            "\u200710.00\u2007,9.00,\u0085INEALPA01011\u0085\n"
        val row = NseBhavcopyParser.parseCsv(csv, today).items.single()
        assertEquals("ALPHA", row.symbol)
        assertEquals("EQ", row.series)
        assertEquals("INEALPA01011", row.isin)
        assertEquals(LocalDate.of(2026, 12, 24), row.date)
        assertEquals(BigDecimal("10.00"), row.close)
    }

    @Test
    fun `bse header and fields strip python whitespace incl nel`() {
        val csv = "\u00A0TradDt\u00A0,FinInstrmId,ISIN,TckrSymb,SctySrs," +
            "ClsPric,PrvsClsgPric\n" +
            "\u00852026-12-24\u0085,\u00A0500101\u00A0," +
            "\u202FINEALPA01011\u202F,\u2007ALPHA\u2007,EQ,10.00,9.00\n"
        val row = BseBhavcopyParser.parseCsv(csv, today).items.single()
        assertEquals("500101", row.scripCode)
        assertEquals("INEALPA01011", row.isin)
        assertEquals("ALPHA", row.symbol)
        assertEquals(LocalDate.of(2026, 12, 24), row.tradeDate)
    }

    @Test
    fun `bse html sniff lstrips python whitespace`() {
        // _is_bse_html_response: .lstrip().lower() with the Python set.
        assertTrue(
            isBseHtmlResponse(
                "text/csv",
                "\u0085\u00A0\u202F<html lang=en>".toByteArray(Charsets.UTF_8),
            ),
        )
        assertTrue(
            isBseHtmlResponse(
                null,
                "\uFEFF\u0085<!doctype html>".toByteArray(Charsets.UTF_8),
            ),
        )
        // U+200B is not stripped by Python, so this is not a sniff hit.
        assertFalse(
            isBseHtmlResponse(
                "text/csv",
                "\u200B<html>".toByteArray(Charsets.UTF_8),
            ),
        )
        assertFalse(
            isBseHtmlResponse("text/csv", "TradDt,ISIN".toByteArray()),
        )
    }

    // --------------------------------------------------------- NSE zip

    private fun nseCsv(symbol: String, close: String): String =
        "TradDt,TckrSymb,SctySrs,ClsPric,PrvsClsgPric,ISIN\n" +
            "2026-12-24,$symbol,EQ,$close,9.00,INEALPA01011\n"

    @Test
    fun `nse zip duplicate csv entry names last wins`() {
        // Oracle opens infos[0].filename by name, so the LAST entry
        // with the first .csv entry's exact name is the content; a
        // differently named .csv in between is never read.
        val bytes = zipOf(
            "bhav.csv" to nseCsv("FIRST", "10.00"),
            "other.csv" to nseCsv("OTHER", "20.00"),
            "bhav.csv" to nseCsv("LAST", "99.00"),
        )
        val row = NseBhavcopyParser.parseZip(bytes, today = today).items.single()
        assertEquals("LAST", row.symbol)
        assertEquals(BigDecimal("99.00"), row.close)
    }

    @Test
    fun `nse zip differently cased duplicate name is a different entry`() {
        val bytes = zipOf(
            "bhav.csv" to nseCsv("FIRST", "10.00"),
            "BHAV.csv" to nseCsv("OTHER", "20.00"),
        )
        val row = NseBhavcopyParser.parseZip(bytes, today = today).items.single()
        assertEquals("FIRST", row.symbol)
    }

    @Test
    fun `nse zip cap applies to the opened last duplicate`() {
        // An oversized earlier duplicate is drained/discarded; the
        // small last duplicate the oracle would open still parses.
        val oversized = nseCsv("FIRST", "10.00") + "x".repeat(4096)
        val replaced = zipOf(
            "bhav.csv" to oversized,
            "bhav.csv" to nseCsv("LAST", "99.00"),
        )
        val row = NseBhavcopyParser.parseZip(
            replaced, maxUncompressedBytes = 1024, today = today,
        ).items.single()
        assertEquals("LAST", row.symbol)

        val finalOversized = zipOf(
            "bhav.csv" to nseCsv("FIRST", "10.00"),
            "bhav.csv" to oversized,
        )
        assertThrows<IllegalArgumentException> {
            NseBhavcopyParser.parseZip(
                finalOversized, maxUncompressedBytes = 1024, today = today,
            )
        }
    }

    @Test
    fun `nse zip cap is the pinned 32 mib known divergence`() {
        // KNOWN DIVERGENCE: oracle MAX_ZIP_UNCOMPRESSED is 150 MiB;
        // Homefolio caps at 32 MiB for phone memory (the CSV is held
        // as bytes + String + record lists). See core/feeds README.
        assertEquals(32L * 1024 * 1024, NseBhavcopyParser.MAX_UNCOMPRESSED_BYTES)
    }

    // ---------------------------------------------------- csv field limit

    @Test
    fun `csv field over 131072 throws like python csv module`() {
        // csv.field_size_limit() == 131072: exactly that length is
        // fine, one more char raises _csv.Error and fails the whole
        // parse (the row is not dropped), in both bhavcopy parsers.
        val atLimit = "TradDt,TckrSymb,SctySrs,ClsPric,PrvsClsgPric,ISIN\n" +
            "2026-12-24," + "X".repeat(131072) +
            ",EQ,10.00,9.00,INEALPA01011\n"
        val row = NseBhavcopyParser.parseCsv(atLimit, today).items.single()
        assertEquals(131072, row.symbol.length)

        val overLimit = "TradDt,TckrSymb,SctySrs,ClsPric,PrvsClsgPric,ISIN\n" +
            "2026-12-24," + "X".repeat(131073) +
            ",EQ,10.00,9.00,INEALPA01011\n"
        val nseError = assertThrows<IllegalArgumentException> {
            NseBhavcopyParser.parseCsv(overLimit, today)
        }
        assertEquals(
            "field larger than field limit (131072)", nseError.message,
        )

        val bseOverLimit =
            "TradDt,FinInstrmId,ISIN,TckrSymb,FinInstrmNm,SctySrs," +
                "ClsPric,PrvsClsgPric\n" +
                "2026-12-24,500101,INEALPA01011,ALPHA," +
                "N".repeat(131073) + ",A,10.00,9.00\n"
        assertThrows<IllegalArgumentException> {
            BseBhavcopyParser.parseCsv(bseOverLimit, today)
        }

        // The limit counts Python code points, not UTF-16 units:
        // 131072 surrogate pairs are exactly at the limit.
        val emoji = "\uD83D\uDE00"
        assertEquals(
            131072,
            csvRecords("A\n" + emoji.repeat(131072))[1][0]
                .codePointCount(0, 262144),
        )
        assertThrows<IllegalArgumentException> {
            csvRecords("A\n" + emoji.repeat(131073))
        }
    }

    // ------------------------------------------- BSE empty ISIN divergence

    @Test
    fun `bse empty isin row dropped known divergence oracle crashes`() {
        // KNOWN DIVERGENCE: the oracle crashes the whole parse here
        // (clean_isin("") -> None, valid_isin_format(None) raises
        // TypeError). Homefolio drops the empty/whitespace-ISIN rows,
        // counts them skipped and keeps the good row. The fixture is
        // deliberately not a manifest case: the oracle produces no
        // rows to record. See core/feeds README.
        val text = checkNotNull(
            javaClass.getResourceAsStream(
                "/differential/prices/bse_empty_isin_known_divergence.input.csv",
            ),
        ) { "missing known-divergence fixture" }
            .readBytes().toString(Charsets.UTF_8)
        val result = BseBhavcopyParser.parseCsv(text, today)
        assertEquals(listOf("BETA"), result.items.map { it.symbol })
        assertEquals(2, result.skippedLines)

        // Short row with the ISIN column missing entirely: same drop.
        val shortRow = "TradDt,FinInstrmId,TckrSymb,SctySrs,ClsPric," +
            "PrvsClsgPric,ISIN\n" +
            "2026-12-24,500101,ALPHA,A,10.00,9.00\n" +
            "2026-12-24,500102,BETA,A,20.00,19.00,INEBETA01011\n"
        val shortResult = BseBhavcopyParser.parseCsv(shortRow, today)
        assertEquals(listOf("BETA"), shortResult.items.map { it.symbol })
        assertEquals(1, shortResult.skippedLines)
    }

    // ---------------------------------------------------------- zip builder

    /**
     * Minimal stored-entry zip writer. ZipOutputStream refuses
     * duplicate entry names, which is exactly the shape under test,
     * so the archive is assembled by hand (local headers + central
     * directory + end record, no compression).
     */
    private fun zipOf(vararg entries: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        val central = ByteArrayOutputStream()
        for ((name, body) in entries) {
            val nameBytes = name.toByteArray(Charsets.UTF_8)
            val data = body.toByteArray(Charsets.UTF_8)
            val crc = CRC32().apply { update(data) }.value.toInt()
            val localOffset = out.size()
            writeLe32(out, 0x04034b50)
            writeLe16(out, 20) // version needed
            writeLe16(out, 0x0800) // UTF-8 names
            writeLe16(out, 0) // stored
            writeLe16(out, 0) // mod time
            writeLe16(out, 0x21) // mod date 1980-01-01
            writeLe32(out, crc)
            writeLe32(out, data.size)
            writeLe32(out, data.size)
            writeLe16(out, nameBytes.size)
            writeLe16(out, 0) // extra
            out.write(nameBytes)
            out.write(data)

            writeLe32(central, 0x02014b50)
            writeLe16(central, 20) // version made by
            writeLe16(central, 20) // version needed
            writeLe16(central, 0x0800)
            writeLe16(central, 0)
            writeLe16(central, 0)
            writeLe16(central, 0x21)
            writeLe32(central, crc)
            writeLe32(central, data.size)
            writeLe32(central, data.size)
            writeLe16(central, nameBytes.size)
            writeLe16(central, 0) // extra
            writeLe16(central, 0) // comment
            writeLe16(central, 0) // disk
            writeLe16(central, 0) // internal attrs
            writeLe32(central, 0) // external attrs
            writeLe32(central, localOffset)
            central.write(nameBytes)
        }
        val centralOffset = out.size()
        out.write(central.toByteArray())
        writeLe32(out, 0x06054b50)
        writeLe16(out, 0)
        writeLe16(out, 0)
        writeLe16(out, entries.size)
        writeLe16(out, entries.size)
        writeLe32(out, central.size())
        writeLe32(out, centralOffset)
        writeLe16(out, 0) // comment
        return out.toByteArray()
    }

    private fun writeLe16(out: ByteArrayOutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value shr 8) and 0xFF)
    }

    private fun writeLe32(out: ByteArrayOutputStream, value: Int) {
        writeLe16(out, value and 0xFFFF)
        writeLe16(out, (value shr 16) and 0xFFFF)
    }
}
