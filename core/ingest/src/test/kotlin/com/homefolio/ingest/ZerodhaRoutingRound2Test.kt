package com.homefolio.ingest

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate

/**
 * Fix round 2, Zerodha routing: detection is Chavanni's literal
 * signature (zerodha.py:929-966 @82c60bf), aliases parse-time
 * only. Synthetic headers/rows only; no real data.
 */
class ZerodhaRoutingRound2Test {

    private fun parse(csv: String, fileName: String? = null) =
        TabularParsers.parseCsv(csv.trimIndent().toByteArray(), fileName = fileName)

    @Test
    fun `routing matrix literal signature only`() {
        // Minimal and spaced Zerodha headings route Zerodha.
        val minimal = parse(
            """
            symbol,trade_date,trade_type,quantity,price
            RELIANCE,2024-04-01,buy,10,100
            """,
        )
        assertEquals(SourceKind.ZERODHA_TRADEBOOK, minimal.source)
        val spaced = parse(
            """
            Symbol,Trade Date,Buy/Sell,Qty.,Avg. Price
            TCS,2024-04-02,Sell,5,4100
            """,
        )
        assertEquals(SourceKind.ZERODHA_TRADEBOOK, spaced.source)

        // Coin MF: Chavanni detection does not match these
        // headings, so it must not route Zerodha.
        val coin = parse(
            """
            Scheme Name,ISIN,Date,Type,Units,NAV,Segment
            SAMPLE FLEXI CAP,INF879O01027,2024-04-01,buy,12.5,80,MF
            """,
        )
        assertNotEquals(SourceKind.ZERODHA_TRADEBOOK, coin.source)

        // Generic documented format routes Generic, not Zerodha.
        val generic = parse(
            """
            date,type,symbol,isin,name,quantity,price,amount
            2024-04-01,BUY,RELIANCE,INE002A01018,Reliance,10,100,1000
            """,
        )
        assertEquals(SourceKind.GENERIC_CSV, generic.source)

        // Groww MF without folio.
        val groww = parse(
            """
            Scheme Name,ISIN,Date,Type,Units,NAV,Amount
            SAMPLE FLEXI CAP,INF879O01027,2024-04-01,BUY,12.5,80,1000
            """,
        )
        assertEquals(SourceKind.GROWW, groww.source)

        // Kuvera without folio.
        val kuvera = parse(
            """
            Date,Name of the Fund,ISIN,Order,Units,NAV,Amount (INR)
            2024-04-01,Sample Flexi Cap,INF879O01027,Buy,12.5,80,1000
            """,
        )
        assertEquals(SourceKind.KUVERA, kuvera.source)

        // Upstox recipe plus an extra column (exact recipe broken).
        val upstox = parse(
            """
            Trade Date,Trade Time,Scrip Name,ISIN,Exchange,Segment,Side,Quantity,Price,Trade Value,Trade Num,Notes
            2024-04-01,10:15,RELIANCE,INE002A01018,NSE,EQ,BUY,10,100,1000,T1,hello
            """,
        )
        assertEquals(SourceKind.UPSTOX, upstox.source)

        // Kotak variant (recipe heading renamed) must not route
        // Zerodha; mapper/unknown question instead of a refusal.
        val kotak = parse(
            """
            Trade Date,Trade Time,Order Time,Security Name,ISIN,Exchange,Order Source,Transaction Type,Quantity,Rate,Total,GST,Brokerage,Misc.,Total Charges,STT/CTT
            2024-04-01,10:15,10:14,RELIANCE,INE002A01018,NSE,WEB,Buy,10,100,1000,1,2,0,3,1
            """,
        )
        assertNotEquals(SourceKind.ZERODHA_TRADEBOOK, kotak.source)

        // Folio guard: literal signature plus a folio heading is
        // an MF folio statement, never a tradebook.
        val folio = parse(
            """
            symbol,trade_date,trade_type,quantity,price,folio_number
            RELIANCE,2024-04-01,buy,10,100,F12345
            """,
        )
        assertNotEquals(SourceKind.ZERODHA_TRADEBOOK, folio.source)
    }

    @Test
    fun `tradebook filename non canonical reaches mapper not hard refuse`() {
        val result = parse(
            """
            Date,Description,Amount,Type
            2024-04-01,RELIANCE purchase,1000,Buy
            """,
            fileName = "tradebook-ABC1234.csv",
        )
        assertNotEquals(SourceKind.ZERODHA_TRADEBOOK, result.source)
        assertTrue(
            result.source == SourceKind.COLUMN_MAPPING ||
                result.source == SourceKind.UNKNOWN,
            result.source.toString(),
        )
    }

    @Test
    fun `account hash full client id masked collision distinct`() {
        fun identified(clientId: String) = parse(
            """
            Client ID: $clientId
            symbol,trade_date,trade_type,quantity,price
            RELIANCE,2024-04-01,buy,10,100
            """,
        ).transactions.single()
        val abc = identified("ABC1234")
        val xyz = identified("XYZ1234")
        // Masked forms collide; full-id hashes and fingerprints do not.
        assertEquals(abc.accountMasked, xyz.accountMasked)
        assertNotEquals(abc.accountHash, xyz.accountHash)
        assertNotEquals(abc.fingerprint(), xyz.fingerprint())

        // Filename identity hashes the full id too.
        val fromName = parse(
            """
            symbol,trade_date,trade_type,quantity,price
            RELIANCE,2024-04-01,buy,10,100
            """,
            fileName = "tradebook-ABC1234.csv",
        ).transactions.single()
        assertEquals(abc.accountHash, fromName.accountHash)

        // Same trade in the other masked-collision account is New,
        // not a duplicate of this account's row.
        val preview = buildPreview(
            parse(
                """
                Client ID: ABC1234
                symbol,trade_date,trade_type,quantity,price
                RELIANCE,2024-04-01,buy,10,100
                """,
            ),
            existing = listOf(
                ExistingTransaction(
                    id = "ledger-xyz",
                    source = SourceKind.ZERODHA_TRADEBOOK,
                    instrument = xyz.instrument,
                    type = xyz.type,
                    tradeDate = xyz.tradeDate,
                    quantity = xyz.quantity,
                    price = xyz.price,
                    amount = xyz.amount,
                    currency = "INR",
                    accountMasked = xyz.accountMasked,
                    accountHash = xyz.accountHash,
                ),
            ),
        )
        assertEquals(1, preview.newCount, preview.toString())
        assertEquals(0, preview.duplicateCount)
    }

    @Test
    fun `primary to identified reimport is account change question`() {
        val primary = parse(
            """
            symbol,trade_date,trade_type,quantity,price
            RELIANCE,2024-04-01,buy,10,100
            """,
        )
        val primaryTx = primary.transactions.single()
        assertEquals("ZERODHA-PRIMARY", primaryTx.accountMasked)
        assertTrue(primary.warnings.any { "ZERODHA-PRIMARY" in it })

        val identified = parse(
            """
            Client ID: ABC1234
            symbol,trade_date,trade_type,quantity,price
            RELIANCE,2024-04-01,buy,10,100
            """,
        )
        val preview = buildPreview(
            identified,
            existing = listOf(
                ExistingTransaction(
                    id = "ledger-primary",
                    source = SourceKind.ZERODHA_TRADEBOOK,
                    instrument = primaryTx.instrument,
                    type = primaryTx.type,
                    tradeDate = primaryTx.tradeDate,
                    quantity = primaryTx.quantity,
                    price = primaryTx.price,
                    amount = primaryTx.amount,
                    currency = "INR",
                    accountMasked = primaryTx.accountMasked,
                    accountHash = primaryTx.accountHash,
                ),
            ),
        )
        // Not a silent double, not a silent duplicate: a question
        // naming the account change.
        assertEquals(0, preview.newCount, preview.toString())
        assertEquals(0, preview.duplicateCount)
        assertEquals(1, preview.conflictCount)
        assertTrue(
            preview.warnings.any {
                "Account identity changed" in it &&
                    "ZERODHA-PRIMARY" in it && "XXX1234" in it
            },
            preview.warnings.toString(),
        )
        val reason = (preview.transactions.single().classification
            as Classification.Conflict).reason
        assertTrue("account changed" in reason, reason)
    }

    @Test
    fun `csv width extra filled grouping and short merged refuse`() {
        val extra = assertThrows(CsvException::class.java) {
            parse(
                """
                symbol,trade_date,trade_type,quantity,price
                RELIANCE,2024-04-01,buy,10,100,EXTRA
                """,
            )
        }
        assertTrue("more filled cells" in extra.message!!, extra.message)

        // Unquoted grouping comma shifts the price columns.
        val grouping = assertThrows(CsvException::class.java) {
            parse(
                """
                symbol,trade_date,trade_type,quantity,price
                RELIANCE,2024-04-01,buy,10,1,000.00
                """,
            )
        }
        assertTrue("more filled cells" in grouping.message!!, grouping.message)

        // Short merged row: one quoted cell holding the whole row.
        val merged = assertThrows(CsvException::class.java) {
            parse(
                """
                symbol,trade_date,trade_type,quantity,price
                "RELIANCE,2024-04-01,buy,10,100"
                """,
            )
        }
        assertTrue("fewer cells" in merged.message!!, merged.message)

        // Extra blank cells pass, as in Chavanni.
        val blanks = parse(
            """
            symbol,trade_date,trade_type,quantity,price
            RELIANCE,2024-04-01,buy,10,100,
            """,
        )
        assertEquals(1, blanks.transactions.size)
    }

    @Test
    fun `mf inst key nse default amfi exchange first kind wins`() {
        val mf = parse(
            """
            symbol,trade_date,trade_type,quantity,price,segment
            SAMPLEFUND,2024-04-01,buy,10,100,MF
            """,
        ).transactions.single()
        assertEquals("NSE:SAMPLEFUND", mf.instrument.identityKey())
        assertEquals("NSE:SAMPLEFUND", mf.rawFields["instrument_key"])
        assertEquals("AMFI", mf.instrument.exchange)
        assertEquals("mutual_fund", mf.instrument.kind)
        assertEquals(TxType.PURCHASE, mf.type)

        // First file row wins kind per instrument, both ways.
        val mfFirst = parse(
            """
            symbol,trade_date,trade_type,quantity,price,segment
            SAMPLE,2024-04-01,buy,10,100,MF
            SAMPLE,2024-04-02,sell,10,110,EQ
            """,
        ).transactions
        assertEquals(listOf("mutual_fund", "mutual_fund"), mfFirst.map { it.instrument.kind })
        assertEquals(TxType.REDEMPTION, mfFirst[1].type)

        val eqFirst = parse(
            """
            symbol,trade_date,trade_type,quantity,price,segment
            SAMPLE,2024-04-01,buy,10,100,EQ
            SAMPLE,2024-04-02,sell,10,110,MF
            """,
        ).transactions
        assertEquals(listOf("equity", "equity"), eqFirst.map { it.instrument.kind })
        assertEquals(TxType.SELL, eqFirst[1].type)
    }

    @Test
    fun `sgb tranche isin kind before equity hint`() {
        val tx = parse(
            """
            symbol,isin,trade_date,trade_type,quantity,price,segment
            GOLDBOND,IN0020230184,2024-04-01,buy,10,6000,GB
            """,
        ).transactions.single()
        assertEquals("sgb", tx.instrument.kind)
    }

    @Test
    fun `unknown status excluded from coverage and beats closed`() {
        val result = parse(
            """
            symbol,trade_date,trade_type,quantity,price,status
            RELIANCE,2024-01-01,buy,10,100,Frobnicate
            TCS,2024-04-02,buy,5,200,Executed
            """,
        )
        assertEquals(LocalDate.of(2024, 4, 2), result.periodStart)
        assertEquals(LocalDate.of(2024, 4, 2), result.periodEnd)
        assertEquals(2, result.transactions.size)

        // Closed + unknown on one row: the unknown question wins,
        // the row is kept unclassified, not left out as closed.
        val both = parse(
            """
            symbol,trade_date,trade_type,quantity,price,status,order_status
            RELIANCE,2024-04-01,buy,10,100,Cancelled,Frobnicate
            TCS,2024-04-02,buy,5,200,Executed,Executed
            """,
        )
        assertEquals(2, both.transactions.size, both.toString())
        val questioned = both.transactions.first { it.instrument.symbol == "RELIANCE" }
        assertNull(questioned.type)
        assertTrue(questioned.warnings.any { "status question" in it })
        assertTrue(both.warnings.none { "Left out" in it }, both.warnings.toString())
        assertEquals(LocalDate.of(2024, 4, 2), both.periodStart)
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
                        """<c t="inlineStr"><is><t>$it</t></is></c>"""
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

    private val tradebookSheet = listOf(
        listOf("symbol", "trade_date", "trade_type", "quantity", "price"),
        listOf("RELIANCE", "2024-04-01", "buy", "10", "100"),
    )

    @Test
    fun `xlsx cover sheet client id duplicate copy and not imported warnings`() {
        val bytes = workbookBytes(
            listOf(
                Triple(
                    "Cover", false,
                    listOf(listOf("Client ID", "ABC1234")),
                ),
                Triple("Equity", false, tradebookSheet),
                Triple("Equity copy", false, tradebookSheet),
                Triple(
                    "Notes", false,
                    listOf(listOf("some", "notes")),
                ),
            ),
        )
        val result = XlsxImport.parse(bytes)
        assertEquals(SourceKind.ZERODHA_TRADEBOOK, result.source)
        // Duplicate copy sheet (identical, no trade_id) not doubled.
        assertEquals(1, result.transactions.size, result.toString())
        val tx = result.transactions.single()
        // Cover-sheet client id names the account, hashed in full.
        assertEquals("XXX1234", tx.accountMasked)
        assertEquals(zerodhaAccountHash("ABC1234"), tx.accountHash)
        assertTrue(
            result.warnings.any { "identical copy" in it },
            result.warnings.toString(),
        )
        assertTrue(
            result.warnings.any { "Notes" in it && "not" in it },
            result.warnings.toString(),
        )
    }

    @Test
    fun `xlsx generic sheet choice preserved without signature`() {
        val genericSheet = listOf(
            listOf("Date", "Description", "Amount"),
            listOf("2024-04-01", "Sample purchase", "1000"),
        )
        val bytes = workbookBytes(
            listOf(
                Triple("One", false, genericSheet),
                Triple("Two", false, genericSheet),
            ),
        )
        assertThrows(SheetChoiceRequiredException::class.java) {
            XlsxImport.parse(bytes)
        }
    }

    @Test
    fun `quantity sanity`() {
        val tx = parse(
            """
            symbol,trade_date,trade_type,quantity,price
            RELIANCE,2024-04-01,buy,10,100
            """,
        ).transactions.single()
        assertEquals(0, BigDecimal("10").compareTo(tx.quantity))
    }
}
