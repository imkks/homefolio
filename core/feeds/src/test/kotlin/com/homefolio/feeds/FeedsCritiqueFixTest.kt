package com.homefolio.feeds

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.time.LocalDate
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Critique-fix round: feeds/alerts defects, synthetic inputs only. */
class FeedsCritiqueFixTest {
    private val today: LocalDate = LocalDate.of(2026, 12, 28)

    private fun zipOf(vararg entries: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, bytes) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun gzipOf(text: String): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(text.toByteArray(Charsets.UTF_8)) }
        return out.toByteArray()
    }

    // ------------------------------------------------------------ NPS

    private fun npsZip(body: String, name: String = "NAV_File_24122026.out") =
        zipOf(name to body.toByteArray(Charsets.UTF_8))

    @Test
    fun `nps latestByScheme picks max navDate not last row`() {
        val body = "12/24/2026,PFM001,SBI Pension,SM001001,Scheme E,45.0000\n" +
            "12/23/2026,PFM001,SBI Pension,SM001001,Scheme E,44.0000\n" +
            "12/24/2026,PFM001,SBI Pension,SM001002,Scheme C,30.0000\n"
        val rows = NpsNavParser.parseZip(npsZip(body), today = today)
        val best = NpsNavParser.latestByScheme(rows)
        assertEquals(BigDecimal("45.0000"), best.getValue("SM001001").nav)
        assertEquals(LocalDate.of(2026, 12, 24), best.getValue("SM001001").navDate)
    }

    @Test
    fun `nps strict csv refuses unterminated quote and NUL`() {
        val unterminated = "12/24/2026,PFM001,\"SBI Pension,SM001001,Scheme E,45.0\n"
        assertThrows<IllegalArgumentException> {
            NpsNavParser.parseZip(npsZip(unterminated), today = today)
        }
        val nul = "12/24/2026,PFM001,SBI\u0000Pension,SM001001,Scheme E,45.0\n"
        assertThrows<IllegalArgumentException> {
            NpsNavParser.parseZip(npsZip(nul), today = today)
        }
    }

    @Test
    fun `nps corrupt zip is wrapped as IllegalArgumentException`() {
        assertThrows<IllegalArgumentException> {
            NpsNavParser.parseZip(
                "not a zip at all".toByteArray(), today = today,
            )
        }
        val good = npsZip(
            "12/24/2026,PFM001,SBI Pension,SM001001,Scheme E,45.0\n",
        )
        assertThrows<IllegalArgumentException> {
            NpsNavParser.parseZip(good.copyOf(55), today = today)
        }
    }

    @Test
    fun `nps name check is code point based`() {
        // Astral char (surrogate pair) is category So, not C: accepted,
        // and NBSP collapses like Python split().
        val body = "12/24/2026,PFM001,SBI\u00A0Pension,SM001001," +
            "Scheme \uD83D\uDE00 E,45.0\n"
        val rows = NpsNavParser.parseZip(npsZip(body), today = today)
        assertEquals("SBI Pension", rows.single().pfmName)
        assertEquals("Scheme \uD83D\uDE00 E", rows.single().schemeName)
        // 121 code points of astral chars exceed the 120 cap even
        // though each is 2 UTF-16 units (cap is code points).
        val longName = "\uD83D\uDE00".repeat(121)
        assertThrows<IllegalArgumentException> {
            NpsNavParser.parseZip(
                npsZip("12/24/2026,PFM001,$longName,SM001001,Scheme E,45.0\n"),
                today = today,
            )
        }
    }

    @Test
    fun `nps year zero and impossible day refused`() {
        assertThrows<IllegalArgumentException> {
            NpsNavParser.parseZip(
                npsZip(
                    "12/24/0000,PFM001,SBI Pension,SM001001,Scheme E,45.0\n",
                    name = "NAV_File_24120000.out",
                ),
                today = today,
            )
        }
        // 30 Feb must not roll to 28 Feb (strict resolver).
        assertThrows<IllegalArgumentException> {
            NpsNavParser.parseZip(
                npsZip("02/30/2026,PFM001,SBI Pension,SM001001,Scheme E,45.0\n"),
                today = today,
            )
        }
    }

    // ------------------------------------------------------- FundCosts

    private val fundHeader =
        "scheme_code,isin,isin2,ter_date,ter_regular,ter_direct,source\n"

    @Test
    fun `fund costs gzip reads every member and rejects trailing bytes`() {
        val a = gzipOf(fundHeader)
        val b = gzipOf("100001,INF000000001,,2026-12-01,1.10,0.55,MF\n")
        val rows = FundCosts.parseGzip(a + b, today)
        assertEquals(1, rows.size)
        assertEquals("100001", rows.single().schemeCode)
        assertEquals(
            fundHeader + "100001",
            FundCosts.unpack(a + gzipOf("100001")).toString(Charsets.UTF_8),
        )
        assertThrows<IllegalArgumentException> {
            FundCosts.unpack(a + "trailing".toByteArray())
        }
        assertThrows<IllegalArgumentException> {
            FundCosts.parseGzip(a + byteArrayOf(0, 0, 0), today)
        }
        // Corrupt CRC in the second member refuses the whole file.
        val badCrc = b.copyOf()
        badCrc[badCrc.size - 5] = (badCrc[badCrc.size - 5] + 1).toByte()
        assertThrows<IllegalArgumentException> {
            FundCosts.parseGzip(a + badCrc, today)
        }
    }

    @Test
    fun `fund costs fromisoformat grammar`() {
        // Valid Python datetime.fromisoformat shapes.
        for (raw in listOf(
            "2026-09-01 13:54:38", "2026-09-01T13:54", "2026-09-01t13:54:38.123456",
            "2026-09-01 13:54:38+05:30", "2026-09-01T135438Z",
            "20260901T13:54:38+0530", "2026-09-01", "2026-W36-2",
        )) {
            assertTrue(
                FundCosts.documentDate(raw, today) != null,
                "expected valid: $raw",
            )
        }
        // Invalid: ranges and shapes Python refuses.
        for (raw in listOf(
            "2026-09-01 13:54:99", "2026-09-01 24:00:00",
            "2026-09-01 13:54:38+99:99", "2026-09-01 13:54:38+24:00",
            "2026-09-01 13:60:00", "0000-09-01 13:54:38",
            "2026-13-01 13:54:38", "2026-09-01 13:54:38.",
            "2026-09-01 1:54:38", "2026-09-01T13:54:38+05",
        )) {
            assertNull(FundCosts.documentDate(raw, today), "expected invalid: $raw")
        }
        assertEquals("2026-09-01", FundCosts.documentDate("2026-09-01 13:54:38", today))
    }

    @Test
    fun `pythonIsoDate week dates and year at least one`() {
        assertEquals(LocalDate.of(2026, 1, 1), pythonIsoDateOrNull("2026-W01-4"))
        assertEquals(LocalDate.of(2026, 1, 1), pythonIsoDateOrNull("2026W014"))
        assertNull(pythonIsoDateOrNull("0000-01-01"))
        assertNull(pythonIsoDateOrNull("00000101"))
        assertNull(pythonIsoDateOrNull("2021-W53-1")) // 2021 has 52 ISO weeks
        assertEquals(LocalDate.of(2020, 12, 28), pythonIsoDateOrNull("2020-W53-1"))
    }

    @Test
    fun `validateReplacement counts dated any-non-null ratio`() {
        fun row(code: String, reg: String?, dir: String?, date: String?) =
            FundCostRow(code, null, null, reg, dir, date, null, null, false, null)
        val rows = (1..6000).map {
            // Only Direct published: still a dated ratio.
            row("S$it", null, "0.55", "2026-12-01")
        }
        assertEquals(6000, FundCosts.validateReplacement(rows, 0, 0))
        // Ratio without a date does not count.
        val undated = (1..6000).map { row("S$it", "1.10", null, null) }
        assertThrows<IllegalArgumentException> {
            FundCosts.validateReplacement(undated, 0, 0)
        }
    }

    // ------------------------------------------------- corporate actions

    @Test
    fun `pr zip retains only bc candidates, exact beats fallback`() {
        val big = ByteArray(2 * 1024 * 1024) { 'x'.code.toByte() }
        val zip = zipOf(
            "notes.txt" to big,
            "bcnotes.csv" to "fallback".toByteArray(),
            "other.csv" to big,
            "bc241226.csv" to "exact-body".toByteArray(),
            "bc251226.csv" to "second-exact".toByteArray(),
        )
        val (name, text) = CorporateActionsFeed.extractBcCsvFromPrZip(zip)
        assertEquals("bc241226.csv", name)
        assertEquals("exact-body", text)
        // Fallback only.
        val (fbName, fbText) = CorporateActionsFeed.extractBcCsvFromPrZip(
            zipOf("big.bin" to big, "bcnotes.csv" to "fallback".toByteArray()),
        )
        assertEquals("bcnotes.csv", fbName)
        assertEquals("fallback", fbText)
        assertThrows<IllegalArgumentException> {
            CorporateActionsFeed.extractBcCsvFromPrZip(
                zipOf("notes.txt" to big),
            )
        }
    }

    @Test
    fun `ca date year zero refused and unicode purpose collapse`() {
        assertThrows<IllegalArgumentException> {
            CorporateActionsFeed.parseNseCaDate("01/01/0000")
        }
        val csv = "SYMBOL,SERIES,PURPOSE,EX_DT,RECORD_DT\n" +
            "RELIANCE,EQ,Bonus\u00A01:1,02/01/2027,02/01/2027\n"
        val rows = CorporateActionsFeed.parseNseBcCsv(csv, today)
        assertEquals("Bonus 1:1", rows.single().rawPurpose)
    }

    // ---------------------------------------------------------- locale

    @Test
    fun `casing and format ignore default locale`() {
        val previous = java.util.Locale.getDefault()
        try {
            // Turkish dotted-I is the classic casing trap.
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("tr-TR"))
            val body = "12/24/2026,PFM001,SBI Pension,sm001001,Scheme E,45.0\n"
            val rows = NpsNavParser.parseZip(npsZip(body), today = today)
            assertEquals("SM001001", rows.single().schemeCode)
            val csv = fundHeader +
                "100001,inf000000001,,2026-12-01,1.10,0.55,MF\n"
            assertEquals(
                "INF000000001",
                FundCosts.parse(csv, today).single().isin,
            )
        } finally {
            java.util.Locale.setDefault(previous)
        }
    }
}
