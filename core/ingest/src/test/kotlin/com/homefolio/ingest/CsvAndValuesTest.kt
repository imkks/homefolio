package com.homefolio.ingest

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate

class CsvAndValuesTest {

    @Test
    fun `quoted fields embedded commas quotes and newlines`() {
        val document = CsvParser.parse(fixtureBytes("quoted.csv"))
        assertEquals(3, document.rows.size) // header + 2 records (one spans 2 lines)
        val first = document.dataRows[0]
        assertEquals("Fund, Synthetic \"Growth\"", first.fields[0])
        assertEquals("line one\nline two", first.fields[1])
        assertEquals(BigDecimal("123456.78"), parseDecimal(first.fields[2]))
    }

    @Test
    fun `unterminated quote is a hard error`() {
        assertThrows(CsvException::class.java) {
            CsvParser.parse("a,b\n\"unterminated,2".toByteArray())
        }
    }

    @Test
    fun `stray quote inside unquoted field is a hard error`() {
        assertThrows(CsvException::class.java) {
            CsvParser.parse("a,b\nab\"c,2".toByteArray())
        }
    }

    @Test
    fun `strict column count rejects ragged rows, lenient pads with warning`() {
        val csv = "a,b,c\n1,2\n"
        assertThrows(CsvException::class.java) {
            CsvParser.parse(csv.toByteArray(), strictColumnCount = true)
        }
        val lenient = CsvParser.parse(csv.toByteArray())
        assertEquals(listOf("1", "2", ""), lenient.dataRows[0].fields)
        assertTrue(lenient.warnings.any { "missing cells" in it })
    }

    @Test
    fun `utf16 bom and windows1252 fallback decode`() {
        val utf16 = "a,b\n1,2".toByteArray(Charsets.UTF_16LE)
        val withBom = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + utf16
        assertEquals("UTF-16LE", CsvParser.parse(withBom).encodingName)

        // 0x92 is a right single quote in windows-1252, invalid UTF-8 alone.
        val cp1252 = "name\nFund\u2019s".toByteArray(charset("windows-1252"))
        val decoded = CsvParser.parse(cp1252)
        assertEquals("windows-1252", decoded.encodingName)
        assertTrue(decoded.warnings.isNotEmpty())
    }

    @Test
    fun `tab delimiter detected from header`() {
        val document = CsvParser.parse("a\tb\tc\n1\t2\t3".toByteArray())
        assertEquals('\t', document.delimiter)
        assertEquals(listOf("1", "2", "3"), document.dataRows[0].fields)
    }

    @Test
    fun `decimal parsing indian grouping currency parentheses and nulls`() {
        assertEquals(BigDecimal("123456.78"), parseDecimal("1,23,456.78"))
        assertEquals(BigDecimal("5000.00"), parseDecimal("₹5,000.00"))
        assertEquals(BigDecimal("-2200.00"), parseDecimal("(2,200.00)"))
        assertEquals(BigDecimal("2200.00"), parseMagnitude("(2,200.00)"))
        // Double-negative accounting forms stay negative, never flip back.
        assertEquals(BigDecimal("-5000.00"), parseDecimal("(-5,000.00)"))
        assertEquals(BigDecimal("-5000.00"), parseDecimal("-(5,000.00)"))
        // Explicit minus is a signed quantity, not a magnitude.
        assertNull(parseMagnitude("-10"))
        assertNull(parseMagnitude("(-10)"))
        assertNull(parseDecimal(""))
        assertNull(parseDecimal("-"))
        assertNull(parseDecimal("NA"))
        assertNull(parseDecimal("not a number"))
        assertNull(parseDecimal(null))
    }

    @Test
    fun `date parsing formats and unknown stays null`() {
        val expected = LocalDate.of(2024, 4, 1)
        assertEquals(expected, parseDate("2024-04-01"))
        assertEquals(expected, parseDate("01-04-2024"))
        assertEquals(expected, parseDate("01/04/2024"))
        assertEquals(expected, parseDate("01-Apr-2024"))
        assertEquals(expected, parseDate("01 Apr 2024"))
        assertEquals(expected, parseDate("2024-04-01 09:15:00"))
        assertEquals(expected, parseDate("01-Apr-24"))
        assertEquals(expected, parseDate("01/04/24"))
        assertNull(parseDate(""))
        assertNull(parseDate("32-13-2024"))
        assertNull(parseDate("30-02-2024"))
        assertNull(parseDate(null))
    }

    @Test
    fun `dotted pan is masked and coffee is not a fee`() {
        assertEquals("holder XXXXX1234F", maskPansInText("holder ABCDE.1234.F"))
        assertEquals(SYNTHETIC_PAN_MASKED, maskPan("ABCDE.1234.F"))
        assertNull(mapTxType("Coffee"))
        assertNull(mapTxType("Recharge"))
        assertEquals(TxType.CHARGE, mapTxType("Annual fee"))
        assertEquals(TxType.CHARGE, mapTxType("Charges"))
    }

    @Test
    fun `pan masking and filename sanitising`() {
        assertEquals(SYNTHETIC_PAN_MASKED, maskPan(SYNTHETIC_PAN))
        assertNull(maskPan("not-a-pan"))
        assertNull(maskPan(null))
        val sanitized = sanitizeFileName("CAS_${SYNTHETIC_PAN}_2024.pdf")
        assertEquals("CAS_${SYNTHETIC_PAN_MASKED}_2024.pdf", sanitized)
        assertFalse(sanitized!!.contains(SYNTHETIC_PAN))
        assertEquals("statement.pdf", sanitizeFileName("/some/dir/statement.pdf"))
        assertEquals("XXXX5678", maskAccountRef("12345678"))
        assertEquals("XXXX", maskAccountRef("123"))
        assertNull(maskAccountRef("  "))
    }

    @Test
    fun `pipe delimiter detected and quoted pipes kept`() {
        val document = CsvParser.parse(
            "date|symbol|qty\n2024-04-01|\"TCS|EQ\"|10".toByteArray(),
        )
        assertEquals('|', document.delimiter)
        assertEquals(listOf("2024-04-01", "TCS|EQ", "10"), document.dataRows[0].fields)
    }

    @Test
    fun `utf16 without bom detected from nul pattern`() {
        val text = "date,symbol,qty\n2024-04-01,TCS,10"
        val le = CsvParser.parse(text.toByteArray(Charsets.UTF_16LE))
        assertEquals("UTF-16LE", le.encodingName)
        assertEquals(listOf("2024-04-01", "TCS", "10"), le.dataRows[0].fields)
        assertTrue(le.warnings.any { "no byte-order mark" in it })
        val be = CsvParser.parse(text.toByteArray(Charsets.UTF_16BE))
        assertEquals("UTF-16BE", be.encodingName)
        assertEquals(listOf("2024-04-01", "TCS", "10"), be.dataRows[0].fields)
    }

    @Test
    fun `utf32 and malformed declared utf16 refused by name`() {
        val utf32 = byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0, 0) +
            "a,b".toByteArray(Charsets.UTF_16LE)
        val error = assertThrows(CsvException::class.java) {
            CsvParser.parse(utf32)
        }
        assertTrue(error.message!!.contains("UTF-32"))
        // BOM declares UTF-16LE but the payload has an odd byte count.
        val malformed = byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x61)
        assertThrows(CsvException::class.java) { CsvParser.parse(malformed) }
    }
}
