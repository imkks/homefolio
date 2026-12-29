package com.homefolio.app.data.importing

import com.homefolio.ingest.ExtractedText
import com.homefolio.ingest.PdfTextExtractor
import com.homefolio.ingest.SheetChoiceRequiredException
import com.homefolio.ingest.SourceKind
import com.homefolio.ingest.WrongPdfPasswordException
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Load-failure path for a real email CAS PDF: routing, password
 * variants, extraction-layout retry, token repair and staged errors.
 *
 * A synthetic encrypted PDF cannot be generated in JVM unit tests
 * with the current deps: PdfBox-Android calls android.util.Log from
 * static init (PDFTextStripper) and ships its AFM/glyph resources as
 * Android assets, so PDDocument extraction dies on the unit-test
 * classpath. These tests therefore fake the extractor seam and unit
 * test every stage around it; decrypt+extract itself needs an
 * instrumented/device test (see report).
 */
class PdfLoadPathTest {

    private val casText = """
        Consolidated Account Statement
        CAMS
        PAN: XXXXX1234F
        Folio No: 12345678 / 90
        Parag Parikh Flexi Cap Fund ISIN: INF204K01UN5
        Opening Unit Balance 0.000
        01-Jan-2026 Purchase 50,000.00 125.000 400.0000 125.000
        Closing Unit Balance 125.000
    """.trimIndent()

    private fun pdfBytes(body: String = "x"): ByteArray =
        "%PDF-1.7\n$body".toByteArray()

    private class FakeExtractor(
        private val primary: ExtractedText,
        private val alternates: Map<Int, ExtractedText> = emptyMap(),
    ) : AlternatePdfTextExtractor {
        var primaryCalls = 0
        val alternateAttempts = mutableListOf<Int>()
        var lastBytes: ByteArray? = null

        override fun extract(pdfBytes: ByteArray, password: CharArray?): ExtractedText {
            primaryCalls++
            lastBytes = pdfBytes
            return primary
        }

        override fun extractAlternate(
            pdfBytes: ByteArray,
            password: CharArray?,
            attempt: Int,
        ): ExtractedText? {
            alternateAttempts += attempt
            return alternates[attempt]
        }
    }

    // ------------------------------------------------------------ routing

    @Test
    fun `pdf header after junk prefix still routes to pdf`() {
        val bytes = "junk-from-mail-forward\n".toByteArray() + pdfBytes()
        assertEquals(
            StatementFormat.PDF,
            StatementFormatDetector.detect(bytes, "statement", "application/octet-stream"),
        )
    }

    @Test
    fun `mislabelled mime and missing extension still route by content`() {
        assertEquals(
            StatementFormat.PDF,
            StatementFormatDetector.detect(pdfBytes(), null, "application/octet-stream"),
        )
        assertEquals(
            StatementFormat.PDF,
            StatementFormatDetector.detect(
                "not really".toByteArray(), "CAS.PDF", "Application/X-PDF; name=x",
            ),
        )
        assertEquals(
            StatementFormat.ZIP,
            StatementFormatDetector.detect(
                zipOf("statement.pdf" to pdfBytes()), "cas.zip", "application/zip",
            ),
        )
    }

    @Test
    fun `empty file and html download fail with staged actionable errors`() {
        val parser = StatementParser(FakeExtractor(ExtractedText(listOf(casText))))
        val empty = assertThrows(StatementImportException::class.java) {
            parser.parse(ByteArray(0), "cas.pdf", "application/pdf")
        }
        assertEquals(ImportStage.READ, empty.stage)
        assertTrue(empty.message!!.contains("empty"))

        val html = assertThrows(StatementImportException::class.java) {
            parser.parse(
                "<!DOCTYPE html><html>login</html>".toByteArray(),
                "cas.pdf", "application/pdf",
            )
        }
        assertEquals(ImportStage.ROUTE, html.stage)
        assertTrue(html.message!!.contains("web page"))
    }

    @Test
    fun `file named pdf without pdf header is a route error not csv garbage`() {
        val parser = StatementParser(FakeExtractor(ExtractedText(listOf(casText))))
        val error = assertThrows(StatementImportException::class.java) {
            parser.parse("hello,world".toByteArray(), "cas.pdf", "application/pdf")
        }
        assertEquals(ImportStage.ROUTE, error.stage)
    }

    @Test
    fun `zip containing the cas pdf is unwrapped and parsed`() {
        val inner = pdfBytes("inner")
        val fake = FakeExtractor(ExtractedText(listOf(casText)))
        val result = StatementParser(fake).parse(
            zipOf("readme.txt" to "hi".toByteArray(), "CAS.pdf" to inner),
            "statement.zip", "application/octet-stream",
        )
        assertEquals(1, result.transactions.size)
        assertTrue(fake.lastBytes!!.contentEquals(inner))
    }

    @Test
    fun `zip without a statement explains itself`() {
        val parser = StatementParser(FakeExtractor(ExtractedText(listOf(casText))))
        val error = assertThrows(StatementImportException::class.java) {
            parser.parse(zipOf("photo.jpg" to byteArrayOf(1, 2, 3)), "x.zip", null)
        }
        assertEquals(ImportStage.ROUTE, error.stage)
        assertTrue(error.message!!.contains("does not contain"))
    }

    // ----------------------------------------------------------- password

    @Test
    fun `password variants try exact first then pan spellings`() {
        assertEquals(listOf<String?>(null), PdfPasswordVariants.of(null))
        assertEquals(
            listOf("abcde1234f", "ABCDE1234F"),
            PdfPasswordVariants.of("abcde1234f".toCharArray()),
        )
        assertEquals(
            listOf(" abcde 1234f ", "abcde 1234f", "ABCDE 1234F", "ABCDE1234F"),
            PdfPasswordVariants.of(" abcde 1234f ".toCharArray()),
        )
        // Already-correct PAN: exactly one attempt, no behaviour change.
        assertEquals(
            listOf("ABCDE1234F"),
            PdfPasswordVariants.of("ABCDE1234F".toCharArray()),
        )
    }

    @Test
    fun `load failure classification prompts instead of dead-ending`() {
        assertEquals(
            PdfLoadFailure.WRONG_PASSWORD,
            classifyPdfLoadFailure(
                "com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException",
                "Cannot decrypt PDF, the password is incorrect",
                looksEncrypted = true, passwordSupplied = true,
            ),
        )
        // Encrypted, no password tried, unexpected PdfBox failure:
        // prompt rather than claim the file is damaged.
        assertEquals(
            PdfLoadFailure.WRONG_PASSWORD,
            classifyPdfLoadFailure(
                "java.io.IOException", "Error reading stream",
                looksEncrypted = true, passwordSupplied = false,
            ),
        )
        assertEquals(
            PdfLoadFailure.UNSUPPORTED_ENCRYPTION,
            classifyPdfLoadFailure(
                "java.io.IOException", "Public key security handler not supported",
                looksEncrypted = true, passwordSupplied = true,
            ),
        )
        assertEquals(
            PdfLoadFailure.CORRUPT_OR_NOT_PDF,
            classifyPdfLoadFailure(
                "java.io.IOException", "Error: End-of-File, expected line",
                looksEncrypted = false, passwordSupplied = false,
            ),
        )
    }

    @Test
    fun `encrypted detection sees hex-escaped encrypt and perms`() {
        assertTrue(looksEncryptedPdf("%PDF-1.7 trailer << /Enc#72ypt 5 0 R >>".toByteArray()))
        assertTrue(looksEncryptedPdf("%PDF-1.7 << /Perms (abc) >>".toByteArray()))
        assertTrue(looksEncryptedPdf("%PDF-1.7 trailer << /Encrypt 5 0 R >>".toByteArray()))
    }

    @Test
    fun `wrong password propagates unwrapped so ui re-prompts`() {
        val parser = StatementParser(object : PdfTextExtractor {
            override fun extract(pdfBytes: ByteArray, password: CharArray?) =
                throw WrongPdfPasswordException()
        })
        assertThrows(WrongPdfPasswordException::class.java) {
            parser.parse(pdfBytes(), "cas.pdf", "application/pdf", "nope".toCharArray())
        }
    }

    // ------------------------------------------------- extraction retries

    @Test
    fun `alternate layout rescues a cas the primary extraction garbled`() {
        val fake = FakeExtractor(
            primary = ExtractedText(listOf("interleaved columns nothing parses")),
            alternates = mapOf(1 to ExtractedText(listOf(casText))),
        )
        val result = StatementParser(fake).parse(pdfBytes(), "cas.pdf", "application/pdf")
        assertEquals(1, result.transactions.size)
        assertEquals(listOf(1), fake.alternateAttempts)
        assertTrue(result.warnings.first().contains("second reading pass"))
    }

    @Test
    fun `no alternate attempts when primary parses`() {
        val fake = FakeExtractor(ExtractedText(listOf(casText)))
        val result = StatementParser(fake).parse(pdfBytes(), "cas.pdf", "application/pdf")
        assertEquals(1, result.transactions.size)
        assertTrue(fake.alternateAttempts.isEmpty())
    }

    @Test
    fun `scanned pdf keeps extractor warning first`() {
        val scanned = "No text could be read from this PDF (stage: extract). " +
            "Scanned or photographed statements are not supported"
        val fake = FakeExtractor(ExtractedText(listOf("", "  "), listOf(scanned)))
        val result = StatementParser(fake).parse(pdfBytes(), "cas.pdf", "application/pdf")
        assertTrue(result.transactions.isEmpty() && result.holdings.isEmpty())
        assertEquals(scanned, result.warnings.first())
    }

    @Test
    fun `readable non-cas pdf names the parse stage and supported sources`() {
        val fake = FakeExtractor(
            ExtractedText(listOf("Zerodha Profit and Loss statement for the year")),
        )
        val result = StatementParser(fake).parse(pdfBytes(), "pnl.pdf", "application/pdf")
        assertTrue(result.transactions.isEmpty())
        assertTrue(result.warnings.first().contains("stage: parse"))
        assertTrue(result.warnings.first().contains("not CAS"))
    }

    // ------------------------------------------------------ token repair

    @Test
    fun `normalization repairs glued columns nbsp and ligatures`() {
        val damaged = "Folio\u00A0No: 12345678\n" +
            "Parag Parikh Flexi Cap FundINF204K01UN5\n" +
            "01-Jan-2026Purchase50,000.00125.000400.0000 125.000"
        val fixed = normalizeExtractedCasText(damaged)
        assertTrue(fixed.contains("Folio No:"), fixed)
        assertTrue(fixed.contains("Fund INF204K01UN5"), fixed)
        assertTrue(
            fixed.contains("01-Jan-2026 Purchase 50,000.00 125.000 400.0000"),
            fixed,
        )
        assertTrue(normalizeExtractedCasText("Folio").contains("Folio"))
        // A single long decimal is never split.
        assertEquals("NAV 123.456789", normalizeExtractedCasText("NAV 123.456789"))
    }

    @Test
    fun `damaged extraction still parses after normalization`() {
        val damaged = casText
            .replace("Fund ISIN:", "Fund")
            .replace("01-Jan-2026 Purchase 50,000.00", "01-Jan-2026Purchase50,000.00")
        val fake = FakeExtractor(ExtractedText(listOf(damaged)))
        val result = StatementParser(fake).parse(pdfBytes(), "cas.pdf", "application/pdf")
        assertEquals(1, result.transactions.size)
        assertEquals("INF204K01UN5", result.transactions.single().instrument.isin)
        // Columns must land in the right fields, not merely parse.
        assertEquals(0, java.math.BigDecimal("50000.00")
            .compareTo(result.transactions.single().amount))
        assertEquals(0, java.math.BigDecimal("125.000")
            .compareTo(result.transactions.single().quantity))
    }


    @Test
    fun `saved password retries reactively only without supplied password`() {
        val extractor = object : PdfTextExtractor {
            override fun extract(
                pdfBytes: ByteArray,
                password: CharArray?,
            ): ExtractedText {
                if (password == null || String(password) != "saved-pw") {
                    throw WrongPdfPasswordException()
                }
                return ExtractedText(listOf(casText))
            }
        }
        val parser = StatementParser(extractor)
        val wrong = "wrong".toCharArray()
        val saved = "saved-pw".toCharArray()
        val result = parser.parseWithSavedPasswords(
            pdfBytes(), "cas.pdf", "application/pdf",
        ) { listOf(wrong, saved) }
        assertEquals(1, result.transactions.size)
        assertTrue(result.warnings.first().contains("saved CAS password"))
        // Saved arrays are wiped by the retry seam.
        assertTrue(saved.all { it == '\u0000' })

        // A supplied-but-wrong password never falls through to saved.
        var providerCalled = false
        assertThrows(WrongPdfPasswordException::class.java) {
            parser.parseWithSavedPasswords(
                pdfBytes(), "cas.pdf", "application/pdf",
                password = "typed-wrong".toCharArray(),
            ) {
                providerCalled = true
                listOf("saved-pw".toCharArray())
            }
        }
        assertTrue(!providerCalled)
    }

    @Test
    fun `zip tie break is deterministic regardless of entry order`() {
        val parser = StatementParser(
            FakeExtractor(ExtractedText(listOf(casText))),
        )
        val first = casText.replace("50,000.00", "50,000.00").toByteArray()
        val second = casText.replace("12345678", "87654321").toByteArray()
        val forward = parser.parse(
            zipOf("a.txt" to first, "b.txt" to second),
            "statement.zip", "application/zip",
        )
        val reversed = parser.parse(
            zipOf("b.txt" to second, "a.txt" to first),
            "statement.zip", "application/zip",
        )
        assertEquals(1, forward.transactions.size)
        assertEquals(
            forward.transactions.single().instrument.folioMasked,
            reversed.transactions.single().instrument.folioMasked,
        )
    }

    @Test
    fun `alternate modes never repeat the primary layout`() {
        assertEquals(
            listOf(
                PdfExtractionMode.SORTED,
                PdfExtractionMode.LAYOUT,
                PdfExtractionMode.CONTENT_ORDER,
            ),
            pdfAlternateModes(primaryWasPositioned = true),
        )
        assertEquals(
            PdfExtractionMode.POSITIONED,
            pdfAlternateModes(primaryWasPositioned = false).first(),
        )
    }

    @Test
    fun `positioned extraction is primary for mf and depository cas`() {
        // MF CAS (casparser/MFCentral positioned atoms).
        assertTrue(
            positionedPrimaryForHead(
                "CONSOLIDATED ACCOUNT STATEMENT\nCAMS\nFOLIO NO: 123",
            ),
        )
        assertTrue(
            positionedPrimaryForHead("MFCENTRAL CONSOLIDATED ACCOUNT SUMMARY"),
        )
        assertTrue(
            positionedPrimaryForHead(
                "KFINTECH\nCONSOLIDATED ACCOUNT STATEMENT\nFOLIO",
            ),
        )
        // Depository CAS.
        assertTrue(
            positionedPrimaryForHead(
                "CENTRAL DEPOSITORY SERVICES (INDIA) LIMITED\nBO ID: 120816",
            ),
        )
        assertTrue(
            positionedPrimaryForHead(
                "NATIONAL SECURITIES DEPOSITORY LIMITED\nDP ID: IN300000",
            ),
        )
        // A broker contract note mentioning a registrar is not a CAS.
        org.junit.jupiter.api.Assertions.assertFalse(
            positionedPrimaryForHead("ZERODHA CONTRACT NOTE\nTRADE DATE"),
        )
    }

    @Test
    fun `positioned line builder drops mangal vertical watermarks shadow duplicates and splits tight columns`() {
        val output = PositionedLineBuilder.buildLines(
            listOf(
                // Real cell + duplicate shadow copy shifted 0.8pt
                PositionedTextAtom(y = 100f, x = 20f, endX = 80f, text = "INF204K01UN5", fontName = "ABCDEF+Helvetica"),
                PositionedTextAtom(y = 100.8f, x = 20.5f, endX = 80.5f, text = "INF204K01UN5", fontName = "ABCDEF+Helvetica"),
                // Hindi Mangal overlay on top of English line
                PositionedTextAtom(y = 100f, x = 30f, endX = 70f, text = "हिंदी", fontName = "XYZ+Mangal"),
                // Rotated vertical watermark
                PositionedTextAtom(y = 100f, x = 580f, endX = 590f, text = "CAMSCASWS", fontName = "Helvetica", isVertical = true),
                // Two words inside one cell (gap 2.5pt -> space)
                PositionedTextAtom(y = 100f, x = 90f, endX = 120f, text = "NIFTY", fontName = "Helvetica"),
                PositionedTextAtom(y = 100f, x = 122.5f, endX = 135f, text = "50", fontName = "Helvetica"),
                // Adjacent folio and units columns only 5.3pt apart (pageobj.py:410 -> tab)
                PositionedTextAtom(y = 100f, x = 140.3f, endX = 190f, text = "9013692", fontName = "Helvetica"),
                PositionedTextAtom(y = 100f, x = 195.6f, endX = 250f, text = "1,11,359.0", fontName = "Helvetica"),
            ),
        )
        assertEquals("INF204K01UN5\tNIFTY 50\t9013692\t1,11,359.0", output)
    }

    @Test
    fun `normalization splices wrapped soft hyphens and splits cdsl glued decimals`() {
        val wrapped = "INF179K01\u00AD\nWN9\n39.903743,388.0050,000.00"
        val fixed = normalizeExtractedCasText(wrapped)
        assertTrue(fixed.startsWith("INF179K01WN9\n"), fixed)
        assertTrue(fixed.contains("39.9037 43,388.00 50,000.00"), fixed)
    }

    @Test
    fun `normalization segments glued decimal runs by column shape`() {
        // Invested|value, units|NAV(2dp), amount|units|NAV cascades:
        // pairwise regex splits misread every one of these.
        assertEquals(
            "43,388.00 50,000.00",
            normalizeExtractedCasText("43,388.0050,000.00"),
        )
        assertEquals(
            "100.000 500.00",
            normalizeExtractedCasText("100.000500.00"),
        )
        assertEquals(
            "50,000.00 100.000 39.9037",
            normalizeExtractedCasText("50,000.00100.00039.9037"),
        )
        // A single long decimal, a dotted date and an ambiguous
        // run are never split into invented columns.
        assertEquals(
            "NAV 123.456789",
            normalizeExtractedCasText("NAV 123.456789"),
        )
        assertEquals(
            "01.04.2025",
            normalizeExtractedCasText("01.04.2025"),
        )
        assertEquals(
            "3.14159.26",
            normalizeExtractedCasText("3.14159.26"),
        )
    }

    @Test
    fun `parseExtracted preserves page boundaries for cdsl parser`() {
        val page1 = "Central Depository Services (India) Limited\nConsolidated Account Statement for the period from 01-Oct-2026 to 31-Oct-2026"
        val page2 = "In the single name of\nTEST HOLDER (PAN: ABCDE1234F)\nCDSL Demat Account BROKER DP Id: 12081600 Client Id: 12345678 1 12,288.00"
        val page3 = "DP Name : BROKER BO ID : 1208160012345678\nHOLDING STATEMENT AS ON 31-Oct-2026\nINE002A01018\tRELIANCE\t10\t0\t0\t0\t10\t1,228.80\t12,288.00"
        val fake = FakeExtractor(ExtractedText(listOf(page1, page2, page3)))
        val result = StatementParser(fake).parse(pdfBytes(), "cdsl.pdf", "application/pdf")
        assertEquals(1, result.holdings.size)
        assertEquals("INE002A01018", result.holdings.single().instrument.isin)
    }

    @Test
    fun `statement parser propagates sheet choice required unwrapped and retries with selected sheet`() {
        val sheetXml = """
            <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
              <sheetData>
                <row r="1">
                  <c r="A1" t="inlineStr"><is><t>date</t></is></c>
                  <c r="B1" t="inlineStr"><is><t>type</t></is></c>
                  <c r="C1" t="inlineStr"><is><t>symbol</t></is></c>
                  <c r="D1" t="inlineStr"><is><t>quantity</t></is></c>
                  <c r="E1" t="inlineStr"><is><t>price</t></is></c>
                </row>
                <row r="2">
                  <c r="A2" t="inlineStr"><is><t>2025-04-15</t></is></c>
                  <c r="B2" t="inlineStr"><is><t>buy</t></is></c>
                  <c r="C2" t="inlineStr"><is><t>RELIANCE</t></is></c>
                  <c r="D2"><v>2</v></c>
                  <c r="E2"><v>1200</v></c>
                </row>
              </sheetData>
            </worksheet>
        """.trimIndent().toByteArray()
        val workbookBytes = zipOf(
            "xl/workbook.xml" to """
                <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                          xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                  <sheets>
                    <sheet name="Summary" sheetId="1" r:id="rId1"/>
                    <sheet name="Trades" sheetId="2" r:id="rId2"/>
                  </sheets>
                </workbook>
            """.trimIndent().toByteArray(),
            "xl/_rels/workbook.xml.rels" to """
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                  <Relationship Id="rId1" Target="worksheets/sheet1.xml"/>
                  <Relationship Id="rId2" Target="worksheets/sheet2.xml"/>
                </Relationships>
            """.trimIndent().toByteArray(),
            "xl/worksheets/sheet1.xml" to sheetXml,
            "xl/worksheets/sheet2.xml" to sheetXml,
        )
        val parser = StatementParser(FakeExtractor(ExtractedText(emptyList())))
        val thrown = assertThrows(SheetChoiceRequiredException::class.java) {
            parser.parse(
                workbookBytes,
                "multi.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            )
        }
        assertEquals(listOf("Summary", "Trades"), thrown.sheets.map { it.name })
        val retried = parser.parse(
            workbookBytes,
            "multi.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            selectedSheet = "Trades",
        )
        assertEquals(SourceKind.GENERIC_CSV, retried.source)
        assertEquals(1, retried.transactions.size)
        assertEquals("RELIANCE", retried.transactions.single().instrument.symbol)
    }

    @Test
    fun `extractTabularForMapping returns unknown csv headers and rows`() {
        val csv = """
            ColA,ColB,ColC
            2025-04-15,ACME,10
        """.trimIndent().toByteArray()
        val parser = StatementParser(FakeExtractor(ExtractedText(emptyList())))
        val extracted = parser.extractTabularForMapping(csv, "custom.csv", "text/csv")
        assertTrue(extracted != null)
        val (data, kind, sheet) = extracted!!
        assertEquals("csv", kind)
        assertEquals(null, sheet)
        assertEquals(listOf("ColA", "ColB", "ColC"), data.headers)
        assertEquals(1, data.rows.size)
        assertEquals(listOf("2025-04-15", "ACME", "10"), data.rows.single().fields)
    }

    private fun zipOf(vararg entries: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, content) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }
}
