package com.homefolio.ingest

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate

class XlsxTest {

    @Test
    fun `zip xml reader reads shared strings numbers and serial dates`() {
        val spreadsheet = ZipXmlXlsxReader.read(fixtureBytes("groww_stocks.xlsx"))
        assertEquals(1, spreadsheet.sheets.size)
        assertEquals("Orders", spreadsheet.sheets[0].name)
        val rows = spreadsheet.sheets[0].rows
        assertEquals("Stock Name", rows[0][0])
        assertEquals("RELIANCE", rows[1][1])
        assertEquals("10", rows[1][4])
        assertEquals("2500.5", rows[1][5])
        // Date-styled serial 45383 converts to ISO date text.
        assertEquals("2024-04-01", rows[1][7])
        assertEquals("2024-04-02", rows[2][7])
    }

    @Test
    fun `xlsx import delegates to broker parser`() {
        val result = XlsxImport.parse(fixtureBytes("groww_stocks.xlsx"), forced = GrowwParser)
        assertEquals(SourceKind.GROWW, result.source)
        assertEquals(2, result.transactions.size)
        assertEquals(LocalDate.of(2024, 4, 1), result.transactions[0].tradeDate)
        assertEquals(0, BigDecimal("25005").compareTo(result.transactions[0].amount))
        assertEquals(TxType.SELL, result.transactions[1].type)
    }

    @Test
    fun `non xlsx bytes rejected explicitly`() {
        assertThrows(XlsxException::class.java) {
            ZipXmlXlsxReader.read("not a spreadsheet".toByteArray())
        }
    }

    @Test
    fun `excel serial conversion handles fake leap day boundary`() {
        assertEquals(LocalDate.of(1900, 1, 1), ZipXmlXlsxReader.excelSerialToDate(1.0))
        assertEquals(LocalDate.of(1900, 2, 28), ZipXmlXlsxReader.excelSerialToDate(59.0))
        assertEquals(LocalDate.of(1900, 3, 1), ZipXmlXlsxReader.excelSerialToDate(61.0))
        assertEquals(LocalDate.of(2024, 4, 1), ZipXmlXlsxReader.excelSerialToDate(45383.0))
    }
}
