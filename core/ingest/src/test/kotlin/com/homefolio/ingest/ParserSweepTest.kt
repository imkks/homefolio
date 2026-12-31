package com.homefolio.ingest

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate

/**
 * Regression tests for the import-parser bug sweep. Broker header shapes
 * are the real export columns cross-checked against the Chavanni
 * recipes (Groww order history, Kuvera MF trades, Upstox tradebook);
 * all data is synthetic.
 */
class ParserSweepTest {

    // ------------------------------------------------ real broker shapes

    @Test
    fun `real groww order history headers detected with date and order id`() {
        val csv = """
            Stock name,Symbol,ISIN,Type,Quantity,Value,Exchange,Exchange Order Id,Execution date and time,Order status
            Reliance Industries,RELIANCE,INE002A01018,BUY,10,25005.00,NSE,GW9001,01-04-2024 09:15,Executed
            Infosys,INFY,INE009A01021,BUY,20,30005.00,NSE,GW9002,03-04-2024 10:00,Cancelled
        """.trimIndent()
        val result = TabularParsers.parseCsv(csv.toByteArray())
        assertEquals(SourceKind.GROWW, result.source)
        assertEquals(1, result.transactions.size)
        assertEquals(1, result.skippedRows)
        val tx = result.transactions.single()
        assertEquals(TxType.BUY, tx.type)
        assertEquals(LocalDate.of(2024, 4, 1), tx.tradeDate)
        assertEquals("GW9001", tx.externalId)
        assertEquals(0, BigDecimal("25005.00").compareTo(tx.amount))
    }

    @Test
    fun `real kuvera headers detected with order type and amount inr`() {
        val csv = """
            Date,Folio Number,Name of the Fund,ISIN,Order,Units,NAV,Amount (INR)
            01/04/2024,87654321,Synthetic Index Fund Direct Growth,INF000B00002,buy,80.000,125.00,10000.00
            01/05/2024,87654321,Synthetic Index Fund Direct Growth,INF000B00002,sell,10.000,130.00,1300.00
        """.trimIndent()
        val result = TabularParsers.parseCsv(csv.toByteArray())
        assertEquals(SourceKind.KUVERA, result.source)
        assertEquals(2, result.transactions.size)
        assertEquals(TxType.PURCHASE, result.transactions[0].type)
        assertEquals(TxType.REDEMPTION, result.transactions[1].type)
        assertEquals("Synthetic Index Fund Direct Growth", result.transactions[0].instrument.name)
        assertEquals(0, BigDecimal("10000.00").compareTo(result.transactions[0].amount))
    }

    @Test
    fun `real upstox tradebook headers detected with trade num`() {
        val csv = """
            Trade Date,Trade Time,Scrip Name,ISIN,Exchange,Segment,Side,Quantity,Price,Trade Value,Trade Num
            01-04-2024,09:15,Reliance Industries,INE002A01018,NSE,EQ,BUY,10,2500.50,25005.00,UT7001
        """.trimIndent()
        val result = TabularParsers.parseCsv(csv.toByteArray())
        assertEquals(SourceKind.UPSTOX, result.source)
        val tx = result.transactions.single()
        assertEquals(TxType.BUY, tx.type)
        assertEquals("UT7001", tx.externalId)
        assertEquals(LocalDate.of(2024, 4, 1), tx.tradeDate)
        assertEquals(0, BigDecimal("25005.00").compareTo(tx.amount))
    }

    @Test
    fun `chavanni universal csv event type and kind parse as mf purchase`() {
        val csv = """
            account,pan,kind,isin,ticker,name,event_type,trade_date,quantity,price,amount,fees
            12345678,ABCDE1234F,mutual_fund,INF000A00001,,Synthetic Flexi Cap Fund,BUY,2024-04-01,50.000,100.00,5000.00,0.25
        """.trimIndent()
        val result = TabularParsers.parseCsv(csv.toByteArray(), forced = GenericCsvParser)
        val tx = result.transactions.single()
        assertEquals(TxType.PURCHASE, tx.type)
        assertEquals(LocalDate.of(2024, 4, 1), tx.tradeDate)
        assertEquals(SYNTHETIC_PAN_MASKED, tx.panMasked)
    }

    @Test
    fun `alias priority beats sheet column order`() {
        // "Value" sits before "Amount"; the amount alias must still win.
        val csv = """
            date,type,symbol,quantity,price,value,amount
            2024-04-01,buy,RELIANCE,10,2500.50,999.00,25005.00
        """.trimIndent()
        val result = TabularParsers.parseCsv(csv.toByteArray(), forced = GenericCsvParser)
        assertEquals(0, BigDecimal("25005.00").compareTo(result.transactions.single().amount))
    }

    // ------------------------------------------------ narration mapping

    @Test
    fun `narration verb beats idcw option and tax words inside trades`() {
        assertEquals(TxType.REDEMPTION, mapTxType("Redemption - IDCW Option"))
        assertEquals(TxType.PURCHASE, mapTxType("Purchase - SIP - IDCW"))
        assertEquals(TxType.DIVIDEND_REINVEST, mapTxType("IDCW Reinvestment (Net of TDS)"))
        assertEquals(TxType.DIVIDEND, mapTxType("IDCW Payout (Net of TDS)"))
        assertEquals(TxType.CHARGE, mapTxType("TDS on IDCW"))
        assertEquals(TxType.PURCHASE, mapTxType("Purchase (Incl. Stamp Duty)"))
        assertEquals(TxType.REDEMPTION, mapTxType("Redemption (Less STT)"))
        assertEquals(TxType.CHARGE, mapTxType("Stamp Duty"))
        assertEquals(TxType.CHARGE, mapTxType("STT"))
        assertEquals(TxType.TRANSFER_OUT, mapTxType("Merger Switch Out"))
        assertEquals(TxType.TRANSFER_IN, mapTxType("Switch In - Merger"))
        assertEquals(TxType.TRANSFER_IN, mapTxType("Transmission In"))
        assertEquals(TxType.TRANSFER_OUT, mapTxType("Gift Out"))
        assertEquals(TxType.SWITCH_IN, mapTxType("Lateral Shift In"))
        assertEquals(TxType.REDEMPTION, mapTxType("Repurchase"))
        assertNull(mapTxType("SIP Cancelled"))
        assertNull(mapTxType("Nominee Registration"))
    }

    // ------------------------------------------------ tabular row hygiene

    @Test
    fun `repeated header and totals rows are skipped counted and warned`() {
        val csv = """
            date,type,symbol,quantity,price,amount
            2024-04-01,buy,RELIANCE,10,2500.50,25005.00
            date,type,symbol,quantity,price,amount
            2024-04-02,buy,TCS,5,4100.00,20500.00
            Total,,,,,45505.00
        """.trimIndent()
        val result = TabularParsers.parseCsv(csv.toByteArray(), forced = GenericCsvParser)
        assertEquals(2, result.transactions.size)
        assertEquals(2, result.skippedRows)
        assertTrue(result.warnings.any { "repeated header" in it })
        assertTrue(result.warnings.any { "totals/footer" in it })
    }

    @Test
    fun `unknown status words are questions not skips or trades`() {
        val csv = """
            Stock Name,Symbol,ISIN,Order Type,Quantity,Price,Amount,Date,Order Id,Status,Exchange
            Reliance Industries,RELIANCE,INE002A01018,Buy,10,2500.50,25005.00,01-04-2024,GW1,Open,NSE
            Tata Consultancy Services,TCS,INE467B01029,Buy,5,4100.00,20500.00,02-04-2024,GW2,Partially Executed,NSE
            Infosys,INFY,INE009A01021,Buy,20,1500.25,30005.00,03-04-2024,GW3,Order Placed,NSE
        """.trimIndent()
        val result = TabularParsers.parseCsv(csv.toByteArray(), forced = GrowwParser)
        // Open / Partially Executed / Order Placed are outside
        // Chavanni's leave/use vocabulary: all three stay as
        // unclassified needs-review rows with a status question.
        assertEquals(3, result.transactions.size)
        assertEquals(0, result.skippedRows)
        assertTrue(result.transactions.all { it.type == null })
        assertTrue(
            result.transactions.all { tx ->
                tx.warnings.any { "status question" in it }
            },
        )
    }

    @Test
    fun `invalid isin dropped with warning and isin in symbol column moved`() {
        val csv = """
            date,type,symbol,isin,quantity,price,amount
            2024-04-01,buy,RELIANCE,NOT-AN-ISIN,10,2500.50,25005.00
            2024-04-02,buy,INE467B01029,,5,4100.00,20500.00
        """.trimIndent()
        val result = TabularParsers.parseCsv(csv.toByteArray(), forced = GenericCsvParser)
        assertNull(result.transactions[0].instrument.isin)
        assertTrue(result.transactions[0].warnings.any { "not ISIN-shaped" in it })
        assertEquals("INE467B01029", result.transactions[1].instrument.isin)
        assertNull(result.transactions[1].instrument.symbol)
    }

    @Test
    fun `negative charges become unknown with warning not a positive charge`() {
        val csv = """
            date,type,symbol,quantity,price,amount,charges
            2024-04-01,buy,RELIANCE,10,2500.50,25005.00,-20.00
        """.trimIndent()
        val result = TabularParsers.parseCsv(csv.toByteArray(), forced = GenericCsvParser)
        val tx = result.transactions.single()
        assertNull(tx.charges)
        assertTrue(tx.warnings.any { "Negative charges" in it })
    }

    @Test
    fun `spaced pan is masked everywhere`() {
        val csv = """
            date,type,symbol,quantity,price,amount,notes,pan
            2024-04-01,buy,RELIANCE,10,2500.50,25005.00,holder ABCDE 1234F,ABCDE 1234F
        """.trimIndent()
        val result = TabularParsers.parseCsv(csv.toByteArray(), forced = GenericCsvParser)
        assertEquals(SYNTHETIC_PAN_MASKED, result.transactions.single().panMasked)
        assertFalse(result.toString().contains("ABCDE 1234F"))
        assertFalse(result.toString().contains(SYNTHETIC_PAN))
    }

    @Test
    fun `csv delimiter detection ignores preamble punctuation and padded quotes`() {
        val tsv = "Groww Report; generated for review\n" +
            "date\ttype\tsymbol\tquantity\tprice\tamount\n" +
            "2024-04-01\tbuy\tRELIANCE\t10\t2500.50\t25005.00\n"
        val doc = CsvParser.parse(tsv.toByteArray())
        assertEquals('\t', doc.delimiter)

        val padded = "date,type,name,amount\n2024-04-01,buy, \"Fund, Synthetic\" ,5000.00\n"
        val result = TabularParsers.parseCsv(padded.toByteArray(), forced = GenericCsvParser)
        assertEquals("Fund, Synthetic", result.transactions.single().instrument.name)
    }

    // ------------------------------------------------ MF CAS

    @Test
    fun `mf cas purchase reversal flips instead of double counting`() {
        val text = """
            CAMS Consolidated Account Statement
            PAN: ABCDE1234F
            Period: 01-Apr-2023 to 31-Mar-2024
            Folio No: 12345678
            INF000A00001 - Synthetic Flexi Cap Fund Direct Growth
            Opening Unit Balance: 0.000
            01-Apr-2023 Purchase - SIP 5,000.00 50.000 100.0000 50.000
            03-Apr-2023 Purchase Reversal (5,000.00) (50.000) 100.0000 0.000
            05-Apr-2023 SIP Cancelled 0.00 0.000 100.0000 0.000
            Closing Unit Balance: 0.000
            NAV on 31-Mar-2024: INR 120.5000 Valuation: INR 0.00
        """.trimIndent()
        val result = MutualFundCasParser.parse(text)
        // Staged reversal matching (cas_pdf.py:1018-1068): the exact
        // reversal cancels both legs, neither is a taxable trade.
        assertEquals(0, result.transactions.size)
        assertTrue(result.warnings.any { "Matched and cancelled" in it })
        assertEquals(3, result.skippedRows)
        assertTrue(result.warnings.any { "administrative row skipped" in it })
    }

    @Test
    fun `mf cas integer rows parse and unrecognised dated rows warn`() {
        val text = """
            CAMS Consolidated Account Statement
            PAN: ABCDE1234F
            Period: 01-Apr-2023 to 31-Mar-2024
            Folio No: 12345678 / 90
            Scheme Name: Synthetic Flexi Cap Fund Direct Growth
            ISIN: INF000A00001
            Opening Unit Balance: 0.000
            01-Apr-2023 Purchase 5,000 50 100 50
            02-Apr-2023 Bonus Units Allotted 0 5 100 55
            03-Apr-2023 Mystery Movement 1,234.00 12.340
            Closing Unit Balance: 60.000
            NAV on 31-Mar-2024: INR 120.5000 Valuation: INR 7,230.00
        """.trimIndent()
        val result = MutualFundCasParser.parse(text)
        assertEquals(2, result.transactions.size)
        assertEquals(TxType.PURCHASE, result.transactions[0].type)
        assertEquals(TxType.CORPORATE_ACTION, result.transactions[1].type)
        assertEquals("Synthetic Flexi Cap Fund Direct Growth", result.transactions[0].instrument.name)
        assertTrue(result.transactions[0].instrument.folioMasked!!.endsWith("90"))
        assertFalse(result.transactions[0].instrument.folioMasked!!.contains("1234"))
        assertEquals(1, result.skippedRows)
        assertTrue(result.warnings.any { "transaction-like row not recognised" in it })
        // Closing 60 vs last balance 55 must be flagged on the holding.
        assertTrue(
            result.holdings.single().warnings.any { "does not match the last" in it },
        )
    }

    @Test
    fun `mf cas merger legs are transfers with a warning`() {
        val text = """
            MFCentral Consolidated Account Statement
            PAN: ABCDE1234F
            Period: 01-Apr-2023 to 31-Mar-2024
            Folio No: 12345678
            INF000A00001 - Synthetic Old Fund Direct Growth
            Opening Unit Balance: 50.000
            01-Apr-2023 Merger Switch Out (5,000.00) (50.000) 100.0000 0.000
            Closing Unit Balance: 0.000
        """.trimIndent()
        val result = MutualFundCasParser.parse(text)
        val tx = result.transactions.single()
        assertEquals(TxType.TRANSFER_OUT, tx.type)
        assertTrue(tx.warnings.any { "merger leg" in it })
    }

    // ------------------------------------------------ depository CAS

    @Test
    fun `depository pledge rows and foreign isin and missing isin rows`() {
        val text = """
            NSDL Consolidated Account Statement
            PAN: ABCDE1234F
            DP ID: IN300000 Client ID: 12345678
            Period: 01-Apr-2023 to 31-Mar-2024
            Holdings
            US0378331005 APPLE INC 10 150.00 1500.00
            INE002A01018 RELIANCE INDUSTRIES LTD 100 10 90 1228.80 122880.00
            Transaction Details
            02-Apr-2023 INE002A01018 RELIANCE INDUSTRIES LTD Pledge Debit 40
            03-Apr-2023 UNKNOWN SECURITY Credit 25
        """.trimIndent()
        val result = DepositoryCasParser.parse(text)
        assertEquals(2, result.holdings.size)
        assertEquals("US0378331005", result.holdings[0].instrument.isin)
        assertTrue(result.holdings[1].warnings.any { "numeric columns" in it })
        val pledge = result.transactions.single()
        assertNull(pledge.type)
        assertTrue(pledge.warnings.any { "Pledge/earmark" in it })
        assertEquals(1, result.skippedRows)
        assertTrue(result.warnings.any { "without an ISIN" in it })
    }

    // ------------------------------------------------ dedup pipeline

    private fun sip(
        source: SourceKind = SourceKind.CAMS_CAS,
        folio: String? = "XXXX5678",
        type: TxType = TxType.PURCHASE,
    ) = ParsedTransaction(
        source = source,
        instrument = InstrumentRef(
            isin = "INF000A00001",
            name = "Synthetic Flexi Cap Fund",
            folioMasked = folio,
        ),
        type = type,
        tradeDate = LocalDate.of(2024, 4, 1),
        quantity = BigDecimal("50.000"),
        price = BigDecimal("100.00"),
        amount = BigDecimal("5000.00"),
        currency = "INR",
    )

    @Test
    fun `same purchase from another source is a duplicate`() {
        val existing = ExistingTransaction(
            id = "ledger-1",
            source = SourceKind.GROWW,
            instrument = InstrumentRef(isin = "INF000A00001", folioMasked = "XXXX5678"),
            type = TxType.PURCHASE,
            tradeDate = LocalDate.of(2024, 4, 1),
            quantity = BigDecimal("50.000"),
            price = BigDecimal("100.00"),
            amount = BigDecimal("5000.00"),
            currency = "INR",
            fingerprint = "0".repeat(64),
        )
        val preview = buildPreview(
            ParseResult(SourceKind.CAMS_CAS, listOf(sip())),
            existing = listOf(existing),
        )
        assertEquals(1, preview.duplicateCount)
    }

    @Test
    fun `identical sips in different folios are both new`() {
        val preview = buildPreview(
            ParseResult(
                SourceKind.CAMS_CAS,
                listOf(sip(folio = "XXXX5678"), sip(folio = "XXXX4321")),
            ),
        )
        assertEquals(2, preview.newCount)
        assertEquals(0, preview.duplicateCount)
    }

    @Test
    fun `extra copy beyond ledger count is new not duplicate`() {
        val tx = sip()
        val existing = ExistingTransaction(
            id = "ledger-1",
            source = tx.source,
            instrument = tx.instrument,
            type = tx.type,
            tradeDate = tx.tradeDate,
            quantity = tx.quantity,
            price = tx.price,
            amount = tx.amount,
            currency = "INR",
            fingerprint = tx.fingerprint(),
        )
        val preview = buildPreview(
            ParseResult(SourceKind.CAMS_CAS, listOf(tx, tx.copy())),
            existing = listOf(existing),
        )
        assertEquals(1, preview.duplicateCount)
        assertEquals(1, preview.newCount)
    }

    @Test
    fun `switch in matches ledger buy for duplicate detection`() {
        val existing = ExistingTransaction(
            id = "ledger-1",
            source = SourceKind.UNKNOWN,
            instrument = InstrumentRef(isin = "INF000A00001", folioMasked = "XXXX5678"),
            type = TxType.BUY,
            tradeDate = LocalDate.of(2024, 4, 1),
            quantity = BigDecimal("50.000"),
            price = BigDecimal("100.00"),
            amount = BigDecimal("5000.00"),
            currency = "INR",
            fingerprint = "0".repeat(64),
        )
        val preview = buildPreview(
            ParseResult(SourceKind.MFCENTRAL_CAS, listOf(sip(type = TxType.SWITCH_IN))),
            existing = listOf(existing),
        )
        assertEquals(1, preview.duplicateCount)
    }

    // ------------------------------------------------ XLSX guards

    private fun xlsxBytes(entries: Map<String, String>): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(out).use { zip ->
            for ((name, content) in entries) {
                zip.putNextEntry(java.util.zip.ZipEntry(name))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun workbookXml(sheets: String, extra: String = ""): String =
        """<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
            xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
            $extra<sheets>$sheets</sheets></workbook>"""

    private fun relsXml(vararg ids: String): String =
        """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""" +
            ids.mapIndexed { i, id ->
                """<Relationship Id="$id" Target="worksheets/sheet${i + 1}.xml"/>"""
            }.joinToString("") + "</Relationships>"

    private fun sheetXml(rows: String): String =
        """<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
            <sheetData>$rows</sheetData></worksheet>"""

    @Test
    fun `xlsx crafted column reference is rejected not allocated`() {
        val bytes = xlsxBytes(
            mapOf(
                "xl/workbook.xml" to workbookXml(
                    """<sheet name="Trades" sheetId="1" r:id="rId1"/>""",
                ),
                "xl/_rels/workbook.xml.rels" to relsXml("rId1"),
                "xl/worksheets/sheet1.xml" to sheetXml(
                    """<row r="1"><c r="ZZZZZZ1"><v>1</v></c></row>""",
                ),
            ),
        )
        org.junit.jupiter.api.Assertions.assertThrows(XlsxException::class.java) {
            ZipXmlXlsxReader.read(bytes)
        }
    }

    @Test
    fun `xlsx 1904 date system converts serials correctly`() {
        // 2024-04-01 is serial 43921 in the 1904 system (45383 - 1462).
        assertEquals(
            LocalDate.of(2024, 4, 1),
            ZipXmlXlsxReader.excelSerialToDate(43921.0, date1904 = true),
        )
        val bytes = xlsxBytes(
            mapOf(
                "xl/workbook.xml" to workbookXml(
                    """<sheet name="Trades" sheetId="1" r:id="rId1"/>""",
                    extra = """<workbookPr date1904="1"/>""",
                ),
                "xl/_rels/workbook.xml.rels" to relsXml("rId1"),
                "xl/styles.xml" to
                    """<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                        <cellXfs count="1"><xf numFmtId="14" applyNumberFormat="1"/></cellXfs>
                    </styleSheet>""",
                "xl/worksheets/sheet1.xml" to sheetXml(
                    """<row r="1"><c r="A1" s="0"><v>43921</v></c></row>""",
                ),
            ),
        )
        assertEquals(
            "2024-04-01",
            ZipXmlXlsxReader.read(bytes).sheets.single().rows[0][0],
        )
    }

    @Test
    fun `xlsx other sheets and hidden sheets are reported not silently dropped`() {
        val header = """<row r="1">
            <c t="inlineStr"><is><t>Stock Name</t></is></c>
            <c t="inlineStr"><is><t>Symbol</t></is></c>
            <c t="inlineStr"><is><t>Type</t></is></c>
            <c t="inlineStr"><is><t>Quantity</t></is></c>
            <c t="inlineStr"><is><t>Value</t></is></c>
            <c t="inlineStr"><is><t>Exchange Order Id</t></is></c>
            <c t="inlineStr"><is><t>Execution date and time</t></is></c>
            <c t="inlineStr"><is><t>Order status</t></is></c></row>"""
        val data = """<row r="2">
            <c t="inlineStr"><is><t>Reliance Industries</t></is></c>
            <c t="inlineStr"><is><t>RELIANCE</t></is></c>
            <c t="inlineStr"><is><t>BUY</t></is></c>
            <c><v>10</v></c><c><v>25005</v></c>
            <c t="inlineStr"><is><t>GW1</t></is></c>
            <c t="inlineStr"><is><t>01-04-2024</t></is></c>
            <c t="inlineStr"><is><t>Executed</t></is></c></row>"""
        val bytes = xlsxBytes(
            mapOf(
                "xl/workbook.xml" to workbookXml(
                    """<sheet name="Orders" sheetId="1" r:id="rId1"/>
                       <sheet name="FandO" sheetId="2" r:id="rId2"/>
                       <sheet name="Secret" sheetId="3" state="hidden" r:id="rId3"/>""",
                ),
                "xl/_rels/workbook.xml.rels" to relsXml("rId1", "rId2", "rId3"),
                "xl/worksheets/sheet1.xml" to sheetXml(header + data),
                "xl/worksheets/sheet2.xml" to sheetXml(header + data),
                "xl/worksheets/sheet3.xml" to sheetXml(header + data),
            ),
        )
        val result = XlsxImport.parse(bytes)
        assertEquals(1, result.transactions.size)
        assertTrue(result.warnings.any { "were not imported" in it && "FandO" in it })
    }

    @Test
    fun `negative dividend row is unclassified not imported as income`() {
        val csv = """
            date,type,symbol,quantity,price,amount
            2024-04-01,dividend,RELIANCE,,,-714.00
        """.trimIndent()
        val result = TabularParsers.parseCsv(csv.toByteArray(), forced = GenericCsvParser)
        assertNull(result.transactions.single().type)
        assertTrue(result.transactions.single().warnings.any { "classify manually" in it })
    }
}
