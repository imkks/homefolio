package com.homefolio.ingest

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate

class CasTest {

    @Test
    fun `cams detailed cas transactions holdings period and masked pan`() {
        val result = CasTextParsers.parseText(fixtureText("cams_cas.txt"))
        assertEquals(SourceKind.CAMS_CAS, result.source)
        assertEquals(SYNTHETIC_PAN_MASKED, result.panMasked)
        assertEquals(LocalDate.of(2023, 4, 1), result.periodStart)
        assertEquals(LocalDate.of(2024, 3, 31), result.periodEnd)
        assertEquals(3, result.transactions.size)
        assertEquals(TxType.PURCHASE, result.transactions[0].type)
        assertEquals(TxType.REDEMPTION, result.transactions[1].type)
        // Parenthesised redemption amounts/units become positive magnitudes.
        assertEquals(0, BigDecimal("2200.00").compareTo(result.transactions[1].amount))
        assertEquals(0, BigDecimal("20.000").compareTo(result.transactions[1].quantity))
        assertEquals("XXXX5678", result.transactions[0].instrument.folioMasked)
        // 2 closing snapshots + 1 opening-lot holding (100 opening units)
        assertEquals(3, result.holdings.size)
        assertEquals(0, BigDecimal("130.000").compareTo(result.holdings[0].quantity))
        assertEquals(0, BigDecimal("15665.00").compareTo(result.holdings[0].currentValue))
        assertFalse(result.toString().contains(SYNTHETIC_PAN), "raw PAN leaked into CAS result")
    }

    @Test
    fun `kfintech and mfcentral sources detected`() {
        val kfin = CasTextParsers.parseText(fixtureText("kfintech_cas.txt"))
        assertEquals(SourceKind.KFINTECH_CAS, kfin.source)
        assertEquals(1, kfin.transactions.size)
        // Closing snapshot + opening-lot holding (10 opening units)
        assertEquals(2, kfin.holdings.size)

        val mfCentral = CasTextParsers.parseText(fixtureText("mfcentral_cas.txt"))
        assertEquals(SourceKind.MFCENTRAL_CAS, mfCentral.source)
        assertEquals(TxType.SWITCH_IN, mfCentral.transactions.single().type)
    }

    @Test
    fun `nsdl cas holdings and credit transaction`() {
        val result = CasTextParsers.parseText(fixtureText("nsdl_cas.txt"))
        assertEquals(SourceKind.NSDL_CAS, result.source)
        assertEquals(SYNTHETIC_PAN_MASKED, result.panMasked)
        assertEquals(2, result.holdings.size)
        assertEquals(0, BigDecimal("10").compareTo(result.holdings[0].quantity))
        assertEquals(0, BigDecimal("25005.00").compareTo(result.holdings[0].currentValue))
        assertEquals(1, result.transactions.size)
        assertEquals(TxType.TRANSFER_IN, result.transactions[0].type)
        assertEquals(0, BigDecimal("20").compareTo(result.transactions[0].quantity))
        assertTrue(result.holdings[0].accountMasked!!.endsWith("5678"))
        assertFalse(result.toString().contains(SYNTHETIC_PAN), "raw PAN leaked into NSDL result")
    }

    @Test
    fun `cdsl cas holdings and debit transaction`() {
        val result = CasTextParsers.parseText(fixtureText("cdsl_cas.txt"))
        assertEquals(SourceKind.CDSL_CAS, result.source)
        assertEquals(1, result.holdings.size)
        assertEquals(TxType.TRANSFER_OUT, result.transactions.single().type)
        assertEquals(0, BigDecimal("5").compareTo(result.transactions.single().quantity))
    }

    @Test
    fun `unrecognisable cas text warns instead of inventing rows`() {
        val result = CasTextParsers.parseText("hello world\nnothing to see here")
        assertTrue(result.transactions.isEmpty())
        assertTrue(result.holdings.isEmpty())
        assertTrue(result.warnings.isNotEmpty())
    }

    @Test
    fun `password provider flow wipes password and re-prompts once`() {
        val casText = fixtureText("cams_cas.txt")
        var prompts = 0
        var captured: CharArray? = null
        val provider = PasswordProvider {
            prompts++
            // First attempt wrong, second correct. Synthetic password only.
            if (prompts == 1) "wrong".toCharArray() else "synthetic-pass".toCharArray()
                .also { captured = it }
        }
        val extractor = object : PdfTextExtractor {
            override fun extract(pdfBytes: ByteArray, password: CharArray?): ExtractedText {
                if (password == null || String(password) != "synthetic-pass") {
                    throw WrongPdfPasswordException()
                }
                return ExtractedText(listOf(casText))
            }
        }
        val service = CasImportService(extractor, provider)
        val result = service.parsePdf(byteArrayOf(1, 2, 3), "CAS_${SYNTHETIC_PAN}.pdf")
        assertEquals(2, prompts)
        assertEquals(SourceKind.CAMS_CAS, result.source)
        // The array handed to the extractor was wiped after use.
        assertTrue(captured!!.all { it == '\u0000' })
    }

    @Test
    fun `wrong password twice propagates typed exception`() {
        val provider = PasswordProvider { "wrong".toCharArray() }
        val extractor = object : PdfTextExtractor {
            override fun extract(pdfBytes: ByteArray, password: CharArray?): ExtractedText =
                throw WrongPdfPasswordException()
        }
        assertThrows(WrongPdfPasswordException::class.java) {
            CasImportService(extractor, provider).parsePdf(byteArrayOf(1), "cas.pdf")
        }
    }

    @Test
    fun `cams summary cas parses header and rows with nav date column`() {
        val text = """
            Consolidated Account Summary
            CAMS
            PAN: $SYNTHETIC_PAN
            Folio No. ISIN Scheme Name Cost Value Unit Balance NAV Date NAV Market Value
            12345678 INF204K01UN5 Parag Parikh Flexi Cap Fund Direct Growth 100,000.00 2,000.000 24-Dec-2026 75.0000 150,000.00
        """.trimIndent()
        val result = CasTextParsers.parseText(text)
        assertEquals(SourceKind.CAMS_CAS, result.source)
        assertEquals(1, result.holdings.size, result.warnings.toString())
        val h = result.holdings.single()
        assertEquals("INF204K01UN5", h.instrument.isin)
        assertEquals("XXXX5678", h.instrument.folioMasked)
        assertEquals(0, BigDecimal("2000.000").compareTo(h.quantity))
        assertEquals(0, BigDecimal("75.0000").compareTo(h.price))
        assertEquals(0, BigDecimal("150000.00").compareTo(h.currentValue))
        assertEquals(LocalDate.of(2026, 12, 24), h.asOfDate)
        assertEquals("100000.00", h.rawFields["costValue"])
        assertFalse(result.toString().contains(SYNTHETIC_PAN), "raw PAN leaked")
    }

    @Test
    fun `headerless summary row with embedded nav date reconciles cost units nav value`() {
        val text = """
            Consolidated Account Summary
            CAMS
            INF204K01UN5 Parag Parikh Flexi Cap Fund 100,000.00 2,000.000 24-Dec-2026 75.0000 150,000.00
        """.trimIndent()
        val result = CasTextParsers.parseText(text)
        assertEquals(1, result.holdings.size, result.warnings.toString())
        val h = result.holdings.single()
        assertEquals(0, BigDecimal("2000.000").compareTo(h.quantity))
        assertEquals(0, BigDecimal("75.0000").compareTo(h.price))
        assertEquals(0, BigDecimal("150000.00").compareTo(h.currentValue))
        assertEquals(LocalDate.of(2026, 12, 24), h.asOfDate)
        assertEquals("100000.00", h.rawFields["costValue"])
    }
}
