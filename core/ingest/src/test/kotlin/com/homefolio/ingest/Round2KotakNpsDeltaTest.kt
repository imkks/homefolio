package com.homefolio.ingest

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate

/**
 * Round 2: Kotak Neo exact recipe, NPS count-only, Delta P0 ports
 * (KFintech stamp-duty reprint c9c4cd2, CDSL unchanged-balance
 * fcfc036/7f4f6f4, damaged marked UTF-8 98be544, blank-ISIN beside
 * ISIN cc0c2e1). Chavanni read as static plain text; all fixtures
 * synthetic.
 */
class Round2KotakNpsDeltaTest {

    private fun bd(expected: String, actual: BigDecimal?) =
        assertEquals(
            0, BigDecimal(expected).compareTo(actual),
            "expected $expected got $actual",
        )

    private val kotakHeader =
        "Trade Date,Trade Time,Order Time,Security Name,ISIN,Exchange," +
            "Order Source,Transaction Type,Quantity,Market Rate,Total," +
            "GST,Brokerage,Misc.,Total Charges,STT/CTT"

    private fun kotakRow(
        date: String = "15/04/2025",
        name: String = "Sample Alpha Ltd",
        isin: String = "INE000A01018",
        exchange: String = "NSE",
        type: String = "Buy",
        qty: String = "10",
        price: String = "100",
        total: String = "1000",
        gst: String = "0.10",
        brokerage: String = "0.20",
        misc: String = "0.20",
        totalCharges: String = "0.50",
        stt: String = "1.00",
    ): String = listOf(
        date, "10:15:00", "10:15:00", name, isin, exchange, "Kotak Neo",
        type, qty, price, total, gst, brokerage, misc, totalCharges, stt,
    ).joinToString(",")

    private fun kotakCsv(vararg rows: String): ByteArray =
        (listOf(kotakHeader) + rows).joinToString("\n").toByteArray()

    // Chavanni tests/fixtures/recipes/kotak_neo_transaction_statement
    // sample.csv + expected.json rows, verbatim.
    @Test
    fun `kotak chavanni fixture rows exact recipe`() {
        val csv = "\uFEFF" + kotakHeader + "\n" + listOf(
            "20/05/2025,11:30:00,11:30:00,Sample Gold ETF,INF000A01017   ,NSE,SIPIT,Buy,40,100.25,4010,0.02,0,0.78,0.8,4.01",
            "16/04/2025,14:05:10,14:05:10,Sample Alpha Motors Ltd,INE000A01018   ,NSE,Kotak Neo,Sell,10,252.5,2525,0,0.01,0.08,0.09,0.63",
            "16/04/2025,10:15:00,10:15:00,Sample Alpha Motors Ltd,INE000A01018   ,NSE,Kotak Neo,Buy,10,250,2500,0.01,0,0.17,0.18,0",
            "15/04/2025,09:15:05,09:15:05,GOVERNMENT OF SAMPLE - 7.00 FV RS 100,IN0000000019   ,NSE,Kotak Neo,Buy,50,98.4,4920,0.03,0.01,0.15,0.19,4.92",
        ).joinToString("\n")
        val result = TabularParsers.parseCsv(csv.toByteArray())
        assertEquals(SourceKind.KOTAK_NEO, result.source)
        assertEquals(4, result.transactions.size, result.warnings.toString())
        val expected = listOf(
            Triple(TxType.BUY, "INF000A01017", LocalDate.of(2025, 5, 20)),
            Triple(TxType.SELL, "INE000A01018", LocalDate.of(2025, 4, 16)),
            Triple(TxType.BUY, "INE000A01018", LocalDate.of(2025, 4, 16)),
            Triple(TxType.BUY, "IN0000000019", LocalDate.of(2025, 4, 15)),
        )
        for ((tx, exp) in result.transactions.zip(expected)) {
            assertEquals(exp.first, tx.type)
            assertEquals(exp.second, tx.instrument.isin)
            assertEquals(exp.third, tx.tradeDate)
        }
        bd("4010", result.transactions[0].amount)
        bd("2525", result.transactions[1].amount)
        // Total Charges = components in every fixture row, and
        // oracle fees = Total Charges alone (mapped.py:1897);
        // STT/CTT is detail only, never added to charges.
        bd("0.8", result.transactions[0].charges)
        bd("0.09", result.transactions[1].charges)
        bd("0.18", result.transactions[2].charges)
        bd("0.19", result.transactions[3].charges)
    }

    @Test
    fun `kotak alias headers forced only never auto routed`() {
        val csv = """
            Trade Date,Company Name,ISIN,Exchange,Order Source,Transaction Type,Quantity,Market Rate,Total,Total Charges,STT/CTT
            15/04/2025,Sample Alpha Ltd,INE000A01018,NSE,Kotak Neo,Buy,10,100,1000,0.50,1.00
        """.trimIndent()
        val headers = csv.lineSequence().first().split(",")
        assertEquals(0.0, KotakNeoParser.headerConfidence(headers), 0.0)
        val auto = TabularParsers.parseCsv(csv.toByteArray())
        assertTrue(auto.source != SourceKind.KOTAK_NEO, auto.source.toString())
        val forced = TabularParsers.parseCsv(
            csv.toByteArray(), forced = KotakNeoParser,
        )
        assertEquals(SourceKind.KOTAK_NEO, forced.source)
        assertEquals(1, forced.transactions.size)
        bd("1000", forced.transactions.single().amount)
    }

    @Test
    fun `kotak net amount is not an amount alias`() {
        val csv = """
            Trade Date,Security Name,ISIN,Transaction Type,Quantity,Market Rate,Net Amount
            15/04/2025,Sample Alpha Ltd,INE000A01018,Buy,10,100,1050
        """.trimIndent()
        val forced = TabularParsers.parseCsv(
            csv.toByteArray(), forced = KotakNeoParser,
        )
        // Amount is quantity x price before charges, never the net.
        bd("1000", forced.transactions.single().amount)
    }

    @Test
    fun `kotak charges three way reconciliation`() {
        val result = TabularParsers.parseCsv(
            kotakCsv(
                // Total = components -> Total alone (oracle fees).
                kotakRow(),
                // Total = components + STT -> Total alone + warning.
                kotakRow(totalCharges = "1.50"),
                // Total matches neither -> unknown + question.
                kotakRow(totalCharges = "0.90"),
                // Negative / blank / unparseable -> unknown, no abs,
                // no partial sum.
                kotakRow(gst = "-0.10"),
                kotakRow(misc = ""),
                kotakRow(brokerage = "abc"),
                kotakRow(stt = "-1.00"),
            ),
        )
        assertEquals(7, result.transactions.size, result.warnings.toString())
        bd("0.50", result.transactions[0].charges)
        bd("1.50", result.transactions[1].charges)
        assertTrue(
            result.transactions[1].warnings.any {
                "already includes STT/CTT" in it
            },
            result.transactions[1].warnings.toString(),
        )
        assertNull(result.transactions[2].charges)
        assertTrue(
            result.transactions[2].warnings.any { "Charges question" in it },
        )
        for (i in 3..6) {
            assertNull(
                result.transactions[i].charges,
                "row $i charges must be unknown",
            )
            assertTrue(
                result.transactions[i].warnings.any {
                    "not a partial sum" in it
                },
                result.transactions[i].warnings.toString(),
            )
        }
    }

    @Test
    fun `kotak sttctt and ctt are charge components when forced`() {
        val sttCtt = """
            Trade Date,Security Name,ISIN,Transaction Type,Quantity,Market Rate,Total,Brokerage,STT/CTT
            15/04/2025,Sample Alpha Ltd,INE000A01018,Buy,10,100,1000,20,1.50
        """.trimIndent()
        val a = TabularParsers.parseCsv(
            sttCtt.toByteArray(), forced = KotakNeoParser,
        )
        bd("21.50", a.transactions.single().charges)
        val ctt = sttCtt.replace("STT/CTT", "CTT")
        val b = TabularParsers.parseCsv(
            ctt.toByteArray(), forced = KotakNeoParser,
        )
        bd("21.50", b.transactions.single().charges)
    }

    @Test
    fun `kotak fo exchanges are counted skips`() {
        val result = TabularParsers.parseCsv(
            kotakCsv(
                kotakRow(exchange = "NSE"),
                kotakRow(exchange = "NFO"),
                kotakRow(exchange = "BFO"),
                kotakRow(exchange = "MCX"),
                kotakRow(exchange = "CDS"),
                kotakRow(exchange = "NSE FO"),
            ),
        )
        assertEquals(1, result.transactions.size)
        assertEquals(5, result.skippedRows, result.warnings.toString())
        assertEquals(
            5,
            result.warnings.count { "F&O/non-equity exchange" in it },
        )
    }

    @Test
    fun `kotak type words buy sell only else needs review`() {
        val result = TabularParsers.parseCsv(
            kotakCsv(
                kotakRow(type = "Buy"),
                kotakRow(type = "SELL"),
                kotakRow(type = "Purchase"),
                kotakRow(type = "Bought"),
                kotakRow(type = "Sold"),
            ),
        )
        assertEquals(TxType.BUY, result.transactions[0].type)
        assertEquals(TxType.SELL, result.transactions[1].type)
        for (i in 2..4) {
            assertNull(result.transactions[i].type, "row $i")
            assertTrue(
                result.transactions[i].warnings.any {
                    "is not Buy/Sell; needs review" in it
                },
                result.transactions[i].warnings.toString(),
            )
        }
    }

    @Test
    fun `kotak dates are dmy never month first`() {
        val result = TabularParsers.parseCsv(
            kotakCsv(
                kotakRow(date = "05/06/2025"),
                kotakRow(date = "05/20/2025"),
            ),
        )
        assertEquals(
            LocalDate.of(2025, 6, 5),
            result.transactions[0].tradeDate,
        )
        assertNull(result.transactions[1].tradeDate)
        assertTrue(
            result.transactions[1].warnings.any { "DMY" in it },
            result.transactions[1].warnings.toString(),
        )
    }

    private fun kfintech(body: String): ParseResult =
        CasTextParsers.parseText(
            """
            KFintech Consolidated Account Statement
            PAN: ABCDE1234F
            Period: 01-Apr-2025 to 31-Mar-2026
            Folio No: 12345678
            INF123A45679 - Synthetic Flexi Cap Fund Direct Growth
            Opening Unit Balance: 0.000
            Date Transaction Amount Units Price Balance
            $body
            """.trimIndent(),
        )

    // c9c4cd2: reprinted duty row counts once; two equal purchases
    // keep both of theirs.
    @Test
    fun `kfintech reprinted stamp duty counted once`() {
        val reprint = kfintech(
            """
            10-Apr-2025 Purchase 7,199.64 100.000 71.9964 100.000
            10-Apr-2025 Stamp Duty 0.36 -- -- 100.000
            10-Apr-2025 Stamp Duty 0.36 -- -- 100.000
            12-May-2025 Purchase 6,399.68 80.000 79.9960 180.000
            12-May-2025 Stamp Duty 0.32 -- -- 180.000
            Closing Unit Balance: 180.000
            """.trimIndent(),
        )
        assertEquals(SourceKind.KFINTECH_CAS, reprint.source)
        assertEquals(2, reprint.transactions.size, reprint.warnings.toString())
        bd("0.36", reprint.transactions[0].charges)
        bd("0.32", reprint.transactions[1].charges)
        assertTrue(
            reprint.warnings.any { "reprinted KFintech stamp duty" in it },
            reprint.warnings.toString(),
        )

        val twoPurchases = kfintech(
            """
            10-Apr-2025 Purchase 7,199.64 100.000 71.9964 100.000
            10-Apr-2025 Purchase 7,199.64 100.000 71.9964 200.000
            10-Apr-2025 Stamp Duty 0.36 -- -- 200.000
            10-Apr-2025 Stamp Duty 0.36 -- -- 200.000
            Closing Unit Balance: 200.000
            """.trimIndent(),
        )
        assertEquals(
            2, twoPurchases.transactions.size,
            twoPurchases.warnings.toString(),
        )
        val totalCharges = twoPurchases.transactions
            .fold(BigDecimal.ZERO) { acc, tx -> acc + (tx.charges ?: BigDecimal.ZERO) }
        bd("0.72", totalCharges)
    }

    private fun dpc9(rows: String, opening: String, closing: String): ByteArray =
        (
            "01~12081600~1208160012345678~ABCDE1234F~01082026~30092026\n" +
                "02~INE009A01021~INFOSYS LTD~S1~0~EQ\n" +
                "03~01082026~Opening Balance~~~$opening\n" +
                rows +
                "05~30092026~Closing Balance~~~$closing\n"
            ).toByteArray()

    // fcfc036 early pay-in marks + 7f4f6f4 agreeing closing trust.
    @Test
    fun `cdsl unchanged balance rows skipped when balances prove it`() {
        val result = TabularParsers.parseCsv(
            dpc9(
                "04~31082026~INITIAL PUBLIC OFFERING CREDIT~C~15.000~15.000~~~~\n" +
                    "04~02092026~EP-IREM Txn:1~C~15.000~15.000~~~~\n" +
                    "04~03092026~EP-REVL Txn:2~D~15.000~15.000~~~~\n" +
                    "04~03092026~EP-DR Txn:3~D~15.000~0.000~~~~\n",
                opening = "0.000",
                closing = "0.000",
            ),
        )
        assertEquals(
            listOf(TxType.TRANSFER_IN, TxType.TRANSFER_OUT),
            result.transactions.map { it.type },
            result.warnings.toString(),
        )
        assertTrue(
            result.warnings.any {
                it == "Skipped 2 row(s) that left the share balance " +
                    "unchanged, such as early pay-in marks around a " +
                    "sale. They moved no units."
            },
            result.warnings.toString(),
        )
        assertEquals(2, result.skippedRows)

        // Mark alone, opening == closing: trusted and skipped.
        val markOnly = TabularParsers.parseCsv(
            dpc9(
                "04~31082026~EP-IREM Txn:1~C~15.000~30.000~~~~\n",
                opening = "30.000",
                closing = "30.000",
            ),
        )
        assertTrue(markOnly.transactions.isEmpty(), markOnly.warnings.toString())
        assertTrue(
            markOnly.warnings.any { "balance unchanged" in it },
            markOnly.warnings.toString(),
        )

        // Balances do not add up: every row kept.
        val untrusted = TabularParsers.parseCsv(
            dpc9(
                "04~31082026~IPO CREDIT~C~15.000~15.000~~~~\n" +
                    "04~02092026~EP-IREM Txn:1~C~15.000~15.000~~~~\n" +
                    "04~03092026~EP-DR Txn:3~D~15.000~5.000~~~~\n",
                opening = "0.000",
                closing = "5.000",
            ),
        )
        assertEquals(3, untrusted.transactions.size)
        assertTrue(
            untrusted.warnings.none { "balance unchanged" in it },
            untrusted.warnings.toString(),
        )
    }

    // 98be544: BOM-marked UTF-8 with a damaged byte is refused,
    // naming the line; unmarked windows-1252 still decodes.
    @Test
    fun `damaged marked utf8 refused naming line`() {
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        val damaged = bom + "a,b\nRel".toByteArray() +
            byteArrayOf(0xFF.toByte()) + "ance,1\n".toByteArray()
        val error = assertThrows(CsvException::class.java) {
            CsvParser.parse(damaged)
        }
        assertTrue(
            error.message!!.startsWith("Line 2 has a damaged character."),
            error.message,
        )
        assertThrows(CsvException::class.java) {
            TabularParsers.parseCsv(damaged)
        }
        // DPC9 literal path refuses too.
        val dpc9Damaged = bom +
            "01~12081600~1208160012345678~ABCDE1234F~01082026~30092026\n"
                .toByteArray() +
            "02~INE009A01021~INF".toByteArray() +
            byteArrayOf(0xFF.toByte()) + "SYS LTD~S1~0~EQ\n".toByteArray()
        val dpc9Error = assertThrows(CsvException::class.java) {
            TabularParsers.parseCsv(dpc9Damaged)
        }
        assertTrue(
            dpc9Error.message!!.startsWith("Line 2 has a damaged character."),
            dpc9Error.message,
        )
        // No BOM: the same byte is windows-1252 text, with a warning.
        val unmarked = CsvParser.parse(
            "a,b\nRel".toByteArray() + byteArrayOf(0xE9.toByte()) +
                "ance,1\n".toByteArray(),
        )
        assertEquals("windows-1252", unmarked.encodingName)
    }

    private fun shareTx(
        isin: String?,
        symbol: String = "RELIANCE",
        date: LocalDate = LocalDate.of(2025, 4, 15),
    ) = ParsedTransaction(
        source = SourceKind.GENERIC_CSV,
        instrument = InstrumentRef(isin = isin, symbol = symbol),
        type = TxType.BUY,
        tradeDate = date,
        quantity = BigDecimal("10"),
        price = BigDecimal("100"),
        amount = BigDecimal("1000"),
        currency = "INR",
    )

    // cc0c2e1: blank ISIN beside same symbol with ISIN is refused
    // before anything is saved.
    @Test
    fun `blank isin beside isin refused at commit`() {
        val preview = buildPreview(
            ParseResult(
                source = SourceKind.GENERIC_CSV,
                transactions = listOf(
                    shareTx("INE002A01018"),
                    shareTx(null, date = LocalDate.of(2025, 4, 16)),
                ),
            ),
        )
        val plan = buildCommitPlan(preview) { "commit-blank-isin" }
        assertTrue(
            plan.blockers.any {
                it.startsWith(
                    "Rows without an ISIN have the same symbol as " +
                        "rows with one: RELIANCE (INE002A01018).",
                )
            },
            plan.blockers.toString(),
        )
        // Excluding the blank-ISIN row in review settles it.
        val excluded = buildCommitPlan(
            preview,
            options = CommitOptions(excludedIndexes = setOf(1)),
        ) { "commit-excluded" }
        assertTrue(
            excluded.blockers.none { "without an ISIN" in it },
            excluded.blockers.toString(),
        )
        // A saved share without an ISIN plus a saved ISIN share
        // splits off nothing new.
        val existing = listOf(
            ExistingTransaction(
                id = "saved-no-isin",
                source = SourceKind.GENERIC_CSV,
                instrument = InstrumentRef(symbol = "RELIANCE"),
                type = TxType.BUY,
                tradeDate = LocalDate.of(2024, 1, 2),
                quantity = BigDecimal("5"),
                price = BigDecimal("90"),
                amount = BigDecimal("450"),
                currency = "INR",
            ),
            ExistingTransaction(
                id = "saved-isin",
                source = SourceKind.GENERIC_CSV,
                instrument = InstrumentRef(
                    isin = "INE002A01018", symbol = "RELIANCE",
                ),
                type = TxType.BUY,
                tradeDate = LocalDate.of(2024, 1, 3),
                quantity = BigDecimal("5"),
                price = BigDecimal("91"),
                amount = BigDecimal("455"),
                currency = "INR",
            ),
        )
        val allowed = buildCommitPlan(preview, existing = existing) {
            "commit-allowed"
        }
        assertTrue(
            allowed.blockers.none { "without an ISIN" in it },
            allowed.blockers.toString(),
        )
    }
}
