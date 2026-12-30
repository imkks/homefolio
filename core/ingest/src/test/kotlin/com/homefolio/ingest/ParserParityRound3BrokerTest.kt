package com.homefolio.ingest

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate

/**
 * Round 3 parity critique fixes: broker/generic/mapper/CSV/XLSX/
 * JSON/pipeline divergences against Chavanni static text.
 * Synthetic data only.
 */
class ParserParityRound3BrokerTest {

    // zerodha.py:563-620 detect_status_columns runs over every
    // column: an unlabelled trailing Cancelled leaves the row out,
    // an unknown word beside it is a status question.
    @Test
    fun `unlabelled status column skips cancelled and questions pending`() {
        val csv = """
            symbol,trade_date,trade_type,quantity,price,trade_id,
            RELIANCE,2024-04-01,buy,10,2500,T1,
            RELIANCE,2024-04-02,buy,10,2510,T2,Cancelled
            RELIANCE,2024-04-03,buy,10,2520,T3,Pending
        """.trimIndent()
        val result = TabularParsers.parseCsv(
            csv.toByteArray(), forced = ZerodhaTradebookParser,
        )
        assertEquals(2, result.transactions.size, result.toString())
        assertEquals(TxType.BUY, result.transactions[0].type)
        assertNull(result.transactions[1].type)
        assertTrue(
            result.transactions[1].warnings.any { "status question" in it },
        )
        assertTrue(result.skippedRows >= 1)
        assertTrue(result.warnings.any { "non-executed" in it })
    }

    // csv_guard.py _unwrap_excel_text: ="1001" and ="a,b" are text.
    @Test
    fun `excel text formula cells unwrap`() {
        val document = CsvParser.parse(
            "id,name\n=\"1001\",=\"Fund, Growth\"\n\"=\"\"1002\"\"\",Plain"
                .toByteArray(),
        )
        assertEquals(listOf("1001", "Fund, Growth"), document.dataRows[0].fields)
        assertEquals(listOf("1002", "Plain"), document.dataRows[1].fields)
    }

    // zerodha.py:62-72,532-536 client id from title/filename;
    // zerodha.py:764-778 blank exchange defaults to NSE in dedup.
    @Test
    fun `zerodha client id from preamble and filename, blank exchange dedups`() {
        val preamble = """
            Equity tradebook for ABC1234
            symbol,trade_date,exchange,trade_type,quantity,price,trade_id
            RELIANCE,2024-04-01,,buy,10,2500,T1
            RELIANCE,2024-04-01,NSE,buy,10,2500,T1
        """.trimIndent()
        val fromPreamble = TabularParsers.parseCsv(preamble.toByteArray())
        assertEquals(1, fromPreamble.transactions.size, fromPreamble.toString())
        assertEquals(
            "XXX1234", fromPreamble.transactions.single().accountMasked,
        )

        val noPreamble = """
            symbol,trade_date,trade_type,quantity,price,trade_id
            RELIANCE,2024-04-01,buy,10,2500,T1
        """.trimIndent()
        val fromName = TabularParsers.parseCsv(
            noPreamble.toByteArray(), fileName = "tradebook-XYZ9876.csv",
        )
        assertEquals(
            "XXX9876", fromName.transactions.single().accountMasked,
        )
    }

    // statement_schema.py:630 missing event_type defaults BUY;
    // :720-745 blank amount derives qty x price half-even.
    @Test
    fun `statement v1 missing event type and amount derive`() {
        val json = """
            {"format":"statement-v1","events":[
              {"kind":"equity","isin":"INE002A01018","name":"Reliance",
               "trade_date":"2024-04-01","quantity":"3","price":"10.005"}
            ]}
        """.trimIndent()
        val result = StatementV1Parser.parse(json.toByteArray())
        val tx = result.transactions.single()
        assertEquals(TxType.BUY, tx.type)
        // 3 x 10.005 = 30.015 -> 30.02 half-even at paise scale.
        assertEquals(0, BigDecimal("30.02").compareTo(tx.amount))
    }

    // statement_schema.py:668-672 VALUATION gate; :642-652 FD
    // summary fields; :842 NPS columns; :944,953 snapshot negatives.
    @Test
    fun `statement v1 misuse gates refuse`() {
        fun statement(event: String) =
            """{"format":"statement-v1","events":[$event]}""".toByteArray()
        val base = """"kind":"equity","name":"X","trade_date":"2024-04-01""""
        assertTrue(
            assertThrows(StatementValidationException::class.java) {
                StatementV1Parser.parse(
                    statement("""{$base,"event_type":"VALUATION","quantity":"1","amount":"10"}"""),
                )
            }.message!!.contains("VALUATION is only"),
        )
        assertTrue(
            assertThrows(StatementValidationException::class.java) {
                StatementV1Parser.parse(
                    statement("""{$base,"event_type":"BUY","principal":"1000"}"""),
                )
            }.message!!.contains("fixed-deposit VALUATION"),
        )
        assertTrue(
            assertThrows(StatementValidationException::class.java) {
                StatementV1Parser.parse(
                    statement("""{$base,"event_type":"BUY","voluntary_amount":"100"}"""),
                )
            }.message!!.contains("NPS columns"),
        )
        assertTrue(
            assertThrows(StatementValidationException::class.java) {
                StatementV1Parser.parse(
                    """{"format":"statement-v1","events":[],"snapshots":[
                      {"kind":"equity","name":"X","as_of":"2024-04-30",
                       "reported_units":"-1","reported_value":"10"}]}"""
                        .toByteArray(),
                )
            }.message!!.contains("cannot be negative"),
        )
    }

    // Universal CSV may omit event_type (defaults BUY) when every
    // heading is a universal column.
    @Test
    fun `chavanni csv without event type column imports as buy`() {
        val csv = """
            account,kind,isin,name,trade_date,quantity,price
            12345678,equity,INE002A01018,Reliance,2024-04-01,10,2500
        """.trimIndent()
        val result = TabularParsers.parseCsv(csv.toByteArray())
        assertEquals(SourceKind.CHAVANNI_CSV, result.source)
        assertEquals(TxType.BUY, result.transactions.single().type)
        assertEquals(
            0, BigDecimal("25000").compareTo(result.transactions.single().amount),
        )
    }

    private fun buy(
        source: SourceKind = SourceKind.ZERODHA_TRADEBOOK,
        date: LocalDate = LocalDate.of(2024, 4, 1),
        quantity: String = "10",
        price: String = "2500",
        amount: String = "25000",
        externalId: String? = null,
    ) = ParsedTransaction(
        source = source,
        externalId = externalId,
        instrument = InstrumentRef(isin = "INE002A01018", symbol = "RELIANCE"),
        type = TxType.BUY,
        tradeDate = date,
        quantity = BigDecimal(quantity),
        price = BigDecimal(price),
        amount = BigDecimal(amount),
        currency = "INR",
    )

    private fun existingFrom(tx: ParsedTransaction) = ExistingTransaction(
        id = "ledger-1",
        source = tx.source,
        externalId = tx.externalId,
        instrument = tx.instrument,
        type = tx.type,
        tradeDate = tx.tradeDate,
        quantity = tx.quantity,
        price = tx.price,
        amount = tx.amount,
        currency = tx.currency,
        fingerprint = "0".repeat(64),
    )

    // common.py _cross_source_conflicts + preview.py:1443-1461:
    // same trade 1-2 days apart in ANOTHER account of the same
    // effective PAN is a conflict, not a second import. The
    // earlier form of this test asserted the conflict with no
    // PAN and no account on either side — that was the bug
    // (legacy date-shift fallthrough with no PAN gate), not a
    // stale expectation: oracle cross-source only runs with an
    // effective PAN, own-account otherwise.
    @Test
    fun `cross source date shifted twin conflicts`() {
        val ledger = buy(source = SourceKind.CDSL_CAS).copy(
            accountMasked = "••••••5678",
            panMasked = "••••••1234",
        )
        val incoming = buy(date = LocalDate.of(2024, 4, 2)).copy(
            accountMasked = "XXX1234",
            panMasked = "XXXXX1234F",
        )
        val preview = buildPreview(
            ParseResult(SourceKind.ZERODHA_TRADEBOOK, listOf(incoming)),
            existing = listOf(
                existingFrom(ledger).copy(
                    accountMasked = ledger.accountMasked,
                    panMasked = ledger.panMasked,
                ),
            ),
        )
        assertEquals(1, preview.conflictCount, preview.transactions.toString())
        assertEquals(0, preview.newCount)

        // Same shape, no effective PAN: another account's trade
        // does not clash (own-account otherwise).
        val noPan = buildPreview(
            ParseResult(
                SourceKind.ZERODHA_TRADEBOOK,
                listOf(incoming.copy(panMasked = null)),
            ),
            existing = listOf(
                existingFrom(ledger).copy(
                    accountMasked = ledger.accountMasked,
                    panMasked = ledger.panMasked,
                ),
            ),
        )
        assertEquals(1, noPan.newCount, noPan.transactions.toString())
        assertEquals(0, noPan.conflictCount)

        // Same source next-day repeat stays new.
        val sameSource = buildPreview(
            ParseResult(SourceKind.ZERODHA_TRADEBOOK, listOf(incoming)),
            existing = listOf(existingFrom(buy())),
        )
        assertEquals(1, sameSource.newCount, sameSource.transactions.toString())
    }

    // common.py _same_day_conflicts: quantity and amount both
    // corrected is still a conflict unless trade ids prove two
    // distinct trades.
    @Test
    fun `same day quantity and amount both changed conflicts`() {
        val corrected = buy(quantity = "12", price = "2400", amount = "28800")
        val preview = buildPreview(
            ParseResult(SourceKind.ZERODHA_TRADEBOOK, listOf(corrected)),
            existing = listOf(existingFrom(buy())),
        )
        assertEquals(1, preview.conflictCount, preview.transactions.toString())

        val provenDistinct = buildPreview(
            ParseResult(
                SourceKind.ZERODHA_TRADEBOOK,
                listOf(corrected.copy(externalId = "T2")),
            ),
            existing = listOf(existingFrom(buy(externalId = "T1"))),
        )
        assertEquals(
            1, provenDistinct.newCount, provenDistinct.transactions.toString(),
        )
    }

    // Restricted type word on a status-pending row is left out,
    // not kept as needs-review.
    @Test
    fun `mapper restricted word on pending status row left out`() {
        val data = TabularData(
            headers = listOf("Date", "Scheme", "Type", "Units", "NAV", "Status"),
            rows = listOf(
                TabularRow(
                    2,
                    listOf("2024-04-01", "Fund A", "SIP", "100", "50", "Executed"),
                ),
                TabularRow(
                    3,
                    listOf(
                        "2024-04-02", "Fund A", "Switch In", "10", "50",
                        "Pending",
                    ),
                ),
            ),
        )
        val mapping = ColumnMapper.defaultMapping(data).copy(
            fileKind = MappedFileKind.MUTUAL_FUND,
            accountName = "AMC",
            instruments = mapOf(
                "name:funda" to InstrumentAnswer(existing = true),
            ),
        )
        val result = ColumnMapper.parse(data, mapping)
        assertEquals(1, result.transactions.size, result.toString())
        assertEquals(TxType.PURCHASE, result.transactions.single().type)
        assertTrue(result.skippedRows >= 1)
    }

    // XLSX rich text: phonetic <rPh> runs are not cell text;
    // date serial time fraction is preserved.
    @Test
    fun `xlsx phonetic runs excluded and time fraction kept`() {
        val out = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(out).use { zip ->
            fun entry(name: String, body: String) {
                zip.putNextEntry(java.util.zip.ZipEntry(name))
                zip.write(body.toByteArray())
                zip.closeEntry()
            }
            entry(
                "xl/workbook.xml",
                """<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                    xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                    <sheets><sheet name="Trades" sheetId="1" r:id="rId1"/></sheets>
                </workbook>""",
            )
            entry(
                "xl/_rels/workbook.xml.rels",
                """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                    <Relationship Id="rId1" Target="worksheets/sheet1.xml"/>
                </Relationships>""",
            )
            entry(
                "xl/styles.xml",
                """<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                    <cellXfs count="1"><xf numFmtId="14" applyNumberFormat="1"/></cellXfs>
                </styleSheet>""",
            )
            entry(
                "xl/worksheets/sheet1.xml",
                """<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                    <sheetData>
                        <row r="1">
                            <c t="inlineStr"><is><r><t>RELI</t></r><rPh><t>phonetic</t></rPh><r><t>ANCE</t></r></is></c>
                            <c s="0"><v>45383.3854166667</v></c>
                        </row>
                    </sheetData>
                </worksheet>""",
            )
        }
        val sheet = ZipXmlXlsxReader.read(out.toByteArray()).sheets.single()
        assertEquals("RELIANCE", sheet.rows[0][0])
        assertEquals("2024-04-01 09:15:00", sheet.rows[0][1])
    }
}
