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

    @Test
    fun `doctype declaration inside xlsx xml is rejected`() {
        val out = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(out).use { zip ->
            zip.putNextEntry(java.util.zip.ZipEntry("xl/workbook.xml"))
            zip.write(
                """<?xml version="1.0"?><!DOCTYPE foo [<!ENTITY xxe SYSTEM "file:///etc/passwd">]><workbook/>"""
                    .toByteArray(),
            )
            zip.closeEntry()
        }
        assertThrows(XlsxException::class.java) {
            ZipXmlXlsxReader.read(out.toByteArray())
        }
    }

    @Test
    fun `cells omitting optional r attribute are read in order`() {
        val out = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(out).use { zip ->
            zip.putNextEntry(java.util.zip.ZipEntry("xl/workbook.xml"))
            zip.write(
                """<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                    xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                    <sheets><sheet name="Trades" sheetId="1" r:id="rId1"/></sheets>
                </workbook>""".toByteArray(),
            )
            zip.closeEntry()
            zip.putNextEntry(java.util.zip.ZipEntry("xl/_rels/workbook.xml.rels"))
            zip.write(
                """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                    <Relationship Id="rId1" Target="worksheets/sheet1.xml"/>
                </Relationships>""".toByteArray(),
            )
            zip.closeEntry()
            zip.putNextEntry(java.util.zip.ZipEntry("xl/worksheets/sheet1.xml"))
            zip.write(
                """<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                    <sheetData>
                        <row r="1">
                            <c t="inlineStr"><is><t>Symbol</t></is></c>
                            <c t="inlineStr"><is><t>Qty</t></is></c>
                        </row>
                        <row r="2">
                            <c t="inlineStr"><is><t>TCS</t></is></c>
                            <c><v>5</v></c>
                        </row>
                    </sheetData>
                </worksheet>""".toByteArray(),
            )
            zip.closeEntry()
        }
        val sheet = ZipXmlXlsxReader.read(out.toByteArray()).sheets.single()
        assertEquals(listOf("Symbol", "Qty"), sheet.rows[0])
        assertEquals(listOf("TCS", "5"), sheet.rows[1])
    }
}
