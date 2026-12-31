package com.homefolio.ingest

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate

/**
 * Zerodha tradebook parity against Chavanni zerodha.py @82c60bf.
 * Synthetic data only.
 */
class ZerodhaParityTest {

    private fun parse(csv: String) =
        TabularParsers.parseCsv(csv.trimIndent().toByteArray())

    @Test
    fun `minimal and spaced headers route zerodha`() {
        val minimal = parse(
            """
            symbol,trade_date,trade_type,quantity,price
            RELIANCE,2024-04-01,buy,10,2500.50
            """,
        )
        assertEquals(SourceKind.ZERODHA_TRADEBOOK, minimal.source)
        assertEquals(1, minimal.transactions.size)
        assertEquals("NSE:RELIANCE", minimal.transactions[0].instrument.identityKey())
        assertEquals("equity", minimal.transactions[0].instrument.kind)
        assertEquals(LocalDate.of(2024, 4, 1), minimal.periodStart)
        assertEquals(LocalDate.of(2024, 4, 1), minimal.periodEnd)

        val spaced = parse(
            """
            Symbol,Trade Date,Buy/Sell,Qty.,Avg. Price
            TCS,2024-04-02,Sell,5,4100
            """,
        )
        assertEquals(SourceKind.ZERODHA_TRADEBOOK, spaced.source)
        assertEquals(TxType.SELL, spaced.transactions.single().type)
        assertEquals(0, BigDecimal("5").compareTo(spaced.transactions.single().quantity))
    }

    @Test
    fun `symbol aliases scrip scheme fund security`() {
        // Aliases are parse-time only (zerodha.py:929-966 detection
        // is the literal signature): scrip_name carries the
        // "scrip" substring and auto-routes; scheme_name /
        // fund_name / security do not, and read via the aliases
        // only on a forced Zerodha parse.
        for (heading in listOf("scrip_name", "scheme_name", "fund_name", "security")) {
            val csv = """
                $heading,trade_date,trade_type,quantity,price,segment
                SAMPLEFUND,2024-04-01,buy,10,100,MF
                """.trimIndent()
            val auto = TabularParsers.parseCsv(csv.toByteArray())
            if (heading == "scrip_name") {
                assertEquals(SourceKind.ZERODHA_TRADEBOOK, auto.source, heading)
            } else {
                assertTrue(auto.source != SourceKind.ZERODHA_TRADEBOOK, heading)
            }
            val result = TabularParsers.parseCsv(
                csv.toByteArray(), forced = ZerodhaTradebookParser,
            )
            assertEquals(SourceKind.ZERODHA_TRADEBOOK, result.source, heading)
            assertEquals("SAMPLEFUND", result.transactions.single().instrument.symbol)
        }
    }

    @Test
    fun `coin mf header does not detect as zerodha but forced parse carries kind`() {
        // Chavanni detection (zerodha.py:929-966) does not match
        // Coin headings: no symbol/scrip, trade_date, trade_type,
        // quantity/qty or price substring. Auto-routing must not
        // claim it for Zerodha; the aliases still read it forced.
        val auto = parse(
            """
            Scheme Name,ISIN,Date,Type,Units,NAV,Segment
            PPFAS FLEXI CAP,INF879O01027,2026-05-01,buy,12.5,80.0,MF
            """,
        )
        assertTrue(auto.source != SourceKind.ZERODHA_TRADEBOOK, auto.source.toString())
        val result = TabularParsers.parseCsv(
            """
            Scheme Name,ISIN,Date,Type,Units,NAV,Segment
            PPFAS FLEXI CAP,INF879O01027,2026-05-01,buy,12.5,80.0,MF
            NIFTYBEES,INF204KB14I2,2026-05-02,buy,10,250,MF
            """.trimIndent().toByteArray(),
            forced = ZerodhaTradebookParser,
        )
        assertEquals(SourceKind.ZERODHA_TRADEBOOK, result.source)
        val mf = result.transactions[0]
        assertEquals(TxType.PURCHASE, mf.type)
        assertEquals("mutual_fund", mf.instrument.kind)
        assertEquals("mutual_fund", mf.rawFields["kind"])
        assertEquals("AMFI", mf.instrument.exchange)
        assertEquals("AMFI", mf.rawFields["exchange"])
        assertEquals("etf", result.transactions[1].instrument.kind)
    }

    @Test
    fun `duplicate alias first in sheet wins`() {
        val result = parse(
            """
            scrip_name,symbol,trade_date,trade_type,quantity,price,avg_price
            FIRST,SECOND,2024-04-01,buy,10,100,999
            """,
        )
        val tx = result.transactions.single()
        assertEquals("FIRST", tx.instrument.symbol)
        assertEquals(0, BigDecimal("100").compareTo(tx.price))
    }

    @Test
    fun `validation order segment type quantity price date exact`() {
        val result = parse(
            """
            symbol,trade_date,segment,trade_type,quantity,price,trade_id
            RELIANCE,2024-04-01,Equity,buy,10,100,T1
            RELIANCE,2024-04-01,CNC,buy,10,100,T2
            RELIANCE,2024-04-01,NSE_EQ,buy,10,100,T3
            RELIANCE,2024-04-01,EQ,bought,10,100,T4
            RELIANCE,2024-04-01,EQ,sale,10,100,T5
            RELIANCE,2024-04-01,EQ,buy,-10,100,T6
            RELIANCE,2024-04-01,EQ,buy,0,100,T7
            RELIANCE,2024-04-01,EQ,buy,10,-100,T8
            RELIANCE,2024.04.01,EQ,buy,10,100,T9
            RELIANCE,01/04/24,EQ,buy,10,100,T10
            RELIANCE,2024/04-01,EQ,b,10,100,T11
            TCS,01-Apr-2024,EQ,s,5,0,T12
            """,
        )
        assertEquals(2, result.transactions.size, result.toString())
        assertEquals(10, result.skippedRows)
        assertTrue(result.warnings.any { "non-delivery segment" in it && "EQUITY:1" in it })
        assertTrue(result.warnings.any { "Total malformed rows skipped: 7" in it })
        assertTrue(result.warnings.any { "zero execution price" in it })
        assertEquals(LocalDate.of(2024, 4, 1), result.periodStart)
    }

    @Test
    fun `status judged on trade candidates only`() {
        val result = parse(
            """
            symbol,trade_date,segment,trade_type,quantity,price,status
            RELIANCE,2024-04-01,FO,buy,10,100,Cancelled
            RELIANCE,2024-04-01,EQ,buy,-10,100,Pending
            RELIANCE,2024-04-02,EQ,buy,10,100,Cancelled
            TCS,2024-04-03,EQ,buy,10,100,Executed
            INFY,2024-04-04,EQ,buy,10,100,
            """,
        )
        // FO row is a segment skip and the negative row malformed;
        // neither status word is judged. Only the candidate
        // Cancelled row is a status skip.
        assertEquals(2, result.transactions.size, result.toString())
        assertTrue(result.warnings.any { "Left out 1 row(s)" in it })
        assertTrue(result.warnings.any { "Status is empty on line 6 (INFY)" in it })
        assertTrue(result.transactions.all { it.type == TxType.BUY })
    }

    @Test
    fun `empty symbol excluded isin as-is order id not identity charges ignored`() {
        val result = parse(
            """
            symbol,isin,trade_date,trade_type,quantity,price,order_id,brokerage,stt
            ,INE002A01018,2024-04-01,buy,10,100,O1,20,25
            RELIANCE,ine002a01018,2024-04-01,buy,10,100,O2,20,25
            TCS,NOT-AN-ISIN,2024-04-02,buy,5,200,O3,20,25
            """,
        )
        assertEquals(2, result.transactions.size)
        assertEquals(1, result.skippedRows)
        assertEquals("INE002A01018", result.transactions[0].instrument.isin)
        assertEquals("NOT-AN-ISIN", result.transactions[1].instrument.isin)
        assertTrue(result.transactions.all { it.externalId == null })
        assertTrue(result.transactions.all { it.charges == null })
        assertEquals("O2", result.transactions[0].rawFields["order_id"])
    }

    @Test
    fun `identical twins both import and occurrence counts vs ledger`() {
        val csv = """
            symbol,trade_date,trade_type,quantity,price
            RELIANCE,2024-04-01,buy,10,100
            RELIANCE,2024-04-01,buy,10,100
            """
        val result = parse(csv)
        assertEquals(2, result.transactions.size)
        assertEquals(
            listOf("0", "1"),
            result.transactions.map { it.rawFields["occurrence_index"] },
        )
        assertEquals(
            result.transactions[0].rawFields["dedup_key"],
            result.transactions[1].rawFields["dedup_key"],
        )
        assertEquals(2, buildPreview(result).newCount)

        val ledgerCopy = ExistingTransaction(
            id = "ledger-1",
            source = SourceKind.ZERODHA_TRADEBOOK,
            instrument = InstrumentRef(symbol = "RELIANCE"),
            type = TxType.BUY,
            tradeDate = LocalDate.of(2024, 4, 1),
            quantity = BigDecimal("10"),
            price = BigDecimal("100"),
            amount = BigDecimal("1000.00"),
            currency = "INR",
            accountMasked = "ZERODHA-PRIMARY",
        )
        val oneLedger = buildPreview(result, existing = listOf(ledgerCopy))
        assertEquals(1, oneLedger.duplicateCount)
        assertEquals(1, oneLedger.newCount)
        val twoLedger = buildPreview(
            result,
            existing = listOf(ledgerCopy, ledgerCopy.copy(id = "ledger-2")),
        )
        assertEquals(2, twoLedger.duplicateCount)
        assertEquals(0, twoLedger.newCount)
    }

    @Test
    fun `intra file trade id dedup is case sensitive`() {
        val result = parse(
            """
            symbol,trade_date,trade_type,quantity,price,trade_id
            RELIANCE,2024-04-01,buy,10,100,T1
            RELIANCE,2024-04-01,buy,10,100,t1
            RELIANCE,2024-04-01,buy,10,100,T1
            """,
        )
        assertEquals(2, result.transactions.size)
        assertEquals(1, result.skippedRows)
        assertTrue(result.warnings.any { "identical trade_id" in it })
    }

    @Test
    fun `dedup key transliteration`() {
        val key = chavanniDedupKey(
            TxType.BUY, "INE002A01018", LocalDate.of(2024, 4, 1),
            BigDecimal("-10.0"), BigDecimal("1000.00"), "t1", "INR",
        )
        // sha256("BUY|INE002A01018|2024-04-01|10|1000|T1")[:32]
        val expected = java.security.MessageDigest.getInstance("SHA-256")
            .digest("BUY|INE002A01018|2024-04-01|10|1000|T1".toByteArray())
            .joinToString("") { "%02x".format(it) }.take(32)
        assertEquals(expected, key)
        assertNull(
            chavanniDedupKey(
                TxType.BUY, "X", null, BigDecimal.ONE, BigDecimal.ONE, null,
            ),
        )
    }

    @Test
    fun `header deep in csv beyond detection window and holdings guidance`() {
        // Detection reads the first 40 rows only (zerodha.py:
        // 943-966), so a header at row 61 does not auto-route;
        // the parse-time section scan has no limit once forced.
        val preamble = (1..60).joinToString("\n") { "Note line $it" }
        val bytes = ("$preamble\nsymbol,trade_date,trade_type,quantity,price\n" +
            "RELIANCE,2024-04-01,buy,10,100\n").toByteArray()
        val auto = TabularParsers.parseCsv(bytes)
        assertTrue(auto.source != SourceKind.ZERODHA_TRADEBOOK, auto.source.toString())
        val result = TabularParsers.parseCsv(
            bytes, forced = ZerodhaTradebookParser,
        )
        assertEquals(SourceKind.ZERODHA_TRADEBOOK, result.source)
        assertEquals(1, result.transactions.size)

        val error = assertThrows(CsvException::class.java) {
            TabularParsers.parseCsv(
                ("Symbol,ISIN,Quantity Available,Average Price,Unrealized P&L\n" +
                    "RELIANCE,INE002A01018,10,100,5\n").toByteArray(),
                forced = ZerodhaTradebookParser,
            )
        }
        assertTrue(error.message!!.contains("Holdings snapshot"))
    }

    private fun workbookBytes(
        sheets: List<Triple<String, Boolean, List<List<String>>>>,
    ): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(out).use { zip ->
            fun entry(name: String, body: String) {
                zip.putNextEntry(java.util.zip.ZipEntry(name))
                zip.write(body.toByteArray())
                zip.closeEntry()
            }
            val sheetTags = sheets.mapIndexed { i, (name, hidden, _) ->
                """<sheet name="$name" sheetId="${i + 1}" """ +
                    (if (hidden) """state="hidden" """ else "") +
                    """r:id="rId${i + 1}"/>"""
            }.joinToString()
            entry(
                "xl/workbook.xml",
                """<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                    xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                    <sheets>$sheetTags</sheets></workbook>""",
            )
            entry(
                "xl/_rels/workbook.xml.rels",
                """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""" +
                    sheets.indices.joinToString {
                        """<Relationship Id="rId${it + 1}" Target="worksheets/sheet${it + 1}.xml"/>"""
                    } + "</Relationships>",
            )
            sheets.forEachIndexed { i, (_, _, rows) ->
                val body = rows.mapIndexed { r, cells ->
                    """<row r="${r + 1}">""" + cells.joinToString {
                        // Real XLSX XML-escapes cell text (& -> &amp;);
                        // unescaped "P&L" is malformed XML, not a sheet.
                        val esc = it.replace("&", "&amp;")
                            .replace("<", "&lt;").replace(">", "&gt;")
                        """<c t="inlineStr"><is><t>$esc</t></is></c>"""
                    } + "</row>"
                }.joinToString()
                entry(
                    "xl/worksheets/sheet${i + 1}.xml",
                    """<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                        <sheetData>$body</sheetData></worksheet>""",
                )
            }
        }
        return out.toByteArray()
    }

    @Test
    fun `xlsx concatenates signature sheets and warns non signature sheets`() {
        val bytes = workbookBytes(
            listOf(
                Triple(
                    "Equity", false,
                    listOf(
                        listOf("Tradebook for AB1234"),
                        listOf("symbol", "trade_date", "trade_type", "quantity", "price"),
                        listOf("RELIANCE", "2024-04-01", "buy", "10", "100"),
                    ),
                ),
                Triple(
                    "Coin", true,
                    listOf(
                        listOf("Scheme Name", "Date", "Type", "Units", "NAV", "Segment"),
                        listOf("SAMPLEFUND", "2024-04-02", "buy", "5", "50", "MF"),
                    ),
                ),
                Triple(
                    "Notes", false,
                    listOf(listOf("nothing", "here")),
                ),
            ),
        )
        val result = XlsxImport.parse(bytes)
        assertEquals(SourceKind.ZERODHA_TRADEBOOK, result.source)
        // Only the signature sheet concatenates: the hidden Coin
        // sheet aliases onto the tradebook shape but carries no
        // detection signature, so it is named not-imported, as
        // is the Notes sheet, instead of silently swept in.
        assertEquals(1, result.transactions.size, result.toString())
        assertEquals("XX1234", result.transactions[0].accountMasked)
        assertEquals(LocalDate.of(2024, 4, 1), result.periodStart)
        assertEquals(LocalDate.of(2024, 4, 1), result.periodEnd)
        assertTrue(
            result.warnings.any { "Coin" in it && "not" in it && "imported" in it },
            result.warnings.toString(),
        )
        assertTrue(
            result.warnings.any { "Notes" in it && "not" in it },
            result.warnings.toString(),
        )
    }

    @Test
    fun `xlsx holdings guidance when forced zerodha`() {
        val bytes = workbookBytes(
            listOf(
                Triple(
                    "Holdings", false,
                    listOf(
                        listOf(
                            "Symbol", "ISIN", "Quantity Available",
                            "Average Price", "Unrealized P&L",
                        ),
                        listOf("RELIANCE", "INE002A01018", "10", "100", "5"),
                    ),
                ),
            ),
        )
        val error = assertThrows(XlsxException::class.java) {
            XlsxImport.parse(bytes, forced = ZerodhaTradebookParser)
        }
        assertTrue(error.message!!.contains("Holdings snapshot"))
    }
}
