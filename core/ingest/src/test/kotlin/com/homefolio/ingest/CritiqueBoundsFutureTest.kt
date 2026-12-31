package com.homefolio.ingest

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.nio.charset.Charset
import java.time.LocalDate
import java.time.ZoneId

/**
 * Critique round: derived price/amount 15/8 bounds, future-dated
 * snapshots, ColumnMapper future rows, printed integer digits,
 * DPC9/CDSL head guard + head decoding, Unicode DPC9 ids, USD on
 * unmodelled kinds. Synthetic only.
 */
class CritiqueBoundsFutureTest {

    private val future: LocalDate =
        LocalDate.now(ZoneId.of("Asia/Kolkata")).plusDays(30)

    private fun table(
        headers: List<String>,
        vararg rows: List<String>,
    ) = TabularData(
        headers = headers,
        rows = rows.mapIndexed { i, fields -> TabularRow(i + 2, fields) },
    )

    // M1: derived amount/price bounds, null+warn in tolerant layers.

    @Test
    fun `broker derived amount out of range is null with warning`() {
        val csv = "date,type,symbol,quantity,price\n" +
            "2024-04-01,BUY,RELIANCE,999999999999999,10\n"
        val tx = TabularParsers.parseCsv(
            csv.toByteArray(), forced = GenericCsvParser,
        ).transactions.single()
        assertNull(tx.amount)
        assertTrue(tx.warnings.any { "out of range" in it }, tx.warnings.toString())
    }

    @Test
    fun `zerodha derived amount out of range is null with warning`() {
        val csv = "symbol,isin,trade_date,exchange,segment,series," +
            "trade_type,auction,quantity,price,trade_id,order_id," +
            "order_execution_time\n" +
            "RELIANCE,INE002A01018,2024-04-01,NSE,EQ,EQ,buy,false," +
            "999999999999999,10,T1,O1,2024-04-01 09:15:00\n"
        val result = TabularParsers.parseCsv(csv.toByteArray())
        assertNull(result.transactions.single().amount)
        assertTrue(
            result.warnings.any { "out of range" in it },
            result.warnings.toString(),
        )
    }

    @Test
    fun `groww derived price out of range is null with warning`() {
        val csv = "Stock name,Symbol,ISIN,Type,Quantity,Value," +
            "Exchange,Exchange Order Id,Execution date and time," +
            "Order status\n" +
            "Sample Ltd,SAMPLE,INE000A01018,BUY,0.00000001," +
            "999999999999999,NSE,G1,15-04-2025 10:15:00,Executed\n"
        val tx = TabularParsers.parseCsv(
            csv.toByteArray(), forced = GrowwParser,
        ).transactions.single()
        assertNull(tx.price)
        assertEquals(
            0, BigDecimal("999999999999999").compareTo(tx.amount),
        )
        assertTrue(tx.warnings.any { "out of range" in it }, tx.warnings.toString())
    }

    @Test
    fun `column mapper derived amount and price out of range null warn`() {
        val amountData = table(
            listOf("Date", "Symbol", "Type", "Qty", "Price"),
            listOf("2024-04-01", "TCS", "BUY", "999999999999999", "10"),
        )
        val amountTx = ColumnMapper.parse(
            amountData,
            ColumnMapper.defaultMapping(amountData).copy(
                fileKind = MappedFileKind.SHARES_ETF, accountName = "Broker",
            ),
        ).transactions.single()
        assertNull(amountTx.amount)
        assertTrue(
            amountTx.warnings.any { "out of range" in it },
            amountTx.warnings.toString(),
        )

        val priceData = table(
            listOf("Date", "Symbol", "Type", "Qty", "Amount"),
            listOf(
                "2024-04-01", "TCS", "BUY", "0.00000001",
                "999999999999999",
            ),
        )
        val priceTx = ColumnMapper.parse(
            priceData,
            ColumnMapper.defaultMapping(priceData).copy(
                fileKind = MappedFileKind.SHARES_ETF, accountName = "Broker",
            ),
        ).transactions.single()
        assertNull(priceTx.price)
        assertTrue(
            priceTx.warnings.any { "out of range" in it },
            priceTx.warnings.toString(),
        )

        // Amount after charges is derived too: stated and charges
        // are each in bound, their sum is not.
        val basisData = table(
            listOf("Date", "Symbol", "Type", "Qty", "Amount", "Brokerage"),
            listOf(
                "2024-04-01", "TCS", "SELL", "1",
                "999999999999999", "999999999999999",
            ),
        )
        val basisTx = ColumnMapper.parse(
            basisData,
            ColumnMapper.defaultMapping(basisData).copy(
                fileKind = MappedFileKind.SHARES_ETF,
                accountName = "Broker",
                amountBasis = AmountBasis.AFTER_CHARGES,
            ),
        ).transactions.single()
        assertNull(basisTx.amount)
        assertTrue(
            basisTx.warnings.any { "out of range" in it },
            basisTx.warnings.toString(),
        )
    }

    @Test
    fun `statement derived amount out of range refuses`() {
        val json = """{"format":"statement-v1","events":[
            {"kind":"equity","name":"X","event_type":"BUY",
             "trade_date":"2024-04-01","quantity":"999999999999999",
             "price":"10"}]}"""
        val error = assertThrows(StatementValidationException::class.java) {
            StatementV1Parser.parse(json.toByteArray())
        }
        assertTrue(error.message!!.contains("events[0].amount"))
        assertTrue(error.message!!.contains("out of range"))
    }

    // M2: future-dated snapshots.

    @Test
    fun `statement future snapshot refuses`() {
        val json = """{"format":"statement-v1","events":[],
            "snapshots":[{"kind":"equity","name":"X",
             "as_of":"$future","reported_units":"10"}]}"""
        val error = assertThrows(StatementValidationException::class.java) {
            StatementV1Parser.parse(json.toByteArray())
        }
        assertTrue(error.message!!.contains("snapshots[0].as_of"))
        assertTrue(error.message!!.contains("after today"))
    }

    @Test
    fun `finish holding future as of nulls quantity keeps date`() {
        val holding = finishHolding(
            ParsedHolding(
                source = SourceKind.GENERIC_CSV,
                instrument = InstrumentRef(
                    isin = "INE002A01018", name = "Reliance",
                ),
                quantity = BigDecimal("10"),
                price = BigDecimal("100"),
                currentValue = BigDecimal("1000"),
                asOfDate = future,
            ),
        )
        assertNull(holding.quantity)
        assertEquals(future, holding.asOfDate)
        assertEquals(0, BigDecimal("100").compareTo(holding.price))
        assertTrue(holding.warnings.any { "after today" in it })
        assertTrue(holding.confidence <= 0.6)
    }

    // L1: ColumnMapper future row keeps date, unclassified.

    @Test
    fun `column mapper future row keeps date unclassified`() {
        val data = table(
            listOf("Date", "Symbol", "Type", "Qty", "Price"),
            listOf(future.toString(), "TCS", "BUY", "10", "100"),
        )
        val tx = ColumnMapper.parse(
            data,
            ColumnMapper.defaultMapping(data).copy(
                fileKind = MappedFileKind.SHARES_ETF, accountName = "Broker",
            ),
        ).transactions.single()
        assertEquals(future, tx.tradeDate)
        assertNull(tx.type)
        assertTrue(tx.warnings.any { "after today" in it }, tx.warnings.toString())
    }

    // L2: printed integer digits, leading zeros count.

    @Test
    fun `statement printed integer digit bound counts leading zeros`() {
        fun json(quantity: String) = """{"format":"statement-v1",
            "events":[{"kind":"equity","name":"X","event_type":"BUY",
             "trade_date":"2024-04-01","quantity":"$quantity",
             "price":"10","amount":"10"}]}"""
        // 16 printed digits, value 1: refused.
        assertThrows(StatementValidationException::class.java) {
            StatementV1Parser.parse(json("0000000000000001").toByteArray())
        }
        // 16 printed zeros: refused even though the value is zero.
        assertThrows(StatementValidationException::class.java) {
            StatementV1Parser.parse(json("0000000000000000").toByteArray())
        }
        // 15 printed digits imports.
        val ok = StatementV1Parser.parse(
            json("000000000000001").toByteArray(),
        )
        assertEquals(
            0, BigDecimal.ONE.compareTo(ok.transactions.single().quantity),
        )
    }

    // L3: head guard first 25 rows; UTF-16/cp1252 head decode.

    @Test
    fun `cdsl csv head guard reads first 25 rows only`() {
        val buried = (List(25) { "boid isin" } + "x,y,z")
            .joinToString("\n") + "\n"
        assertFalse(looksLikeCdslCsv(buried.toByteArray()))
        val claimed = "x,y,z\nboid isin\n"
        assertTrue(looksLikeCdslCsv(claimed.toByteArray()))
    }

    @Test
    fun `utf16 dpc9 claimed and parsed with and without bom`() {
        val text = "01~1200000087654321~ABCDE1234F~30042024\n" +
            "07~INE002A01018~RELIANCE INDUSTRIES LTD~120~147456.00\n"
        val noBom = text.toByteArray(Charsets.UTF_16LE)
        assertTrue(looksLikeDpc9(noBom))
        val parsed = TabularParsers.parseCsv(noBom)
        assertEquals(1, parsed.holdings.size)
        assertEquals(
            0, BigDecimal("120").compareTo(parsed.holdings.single().quantity),
        )
        val bom = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + noBom
        assertTrue(looksLikeDpc9(bom))
        assertEquals(1, TabularParsers.parseCsv(bom).holdings.size)
    }

    @Test
    fun `utf16 and cp1252 cdsl csv head claimed`() {
        val csv = "BO ID,ISIN,Holding\n1200000087654321,INE002A01018,10\n"
        assertTrue(looksLikeCdslCsv(csv.toByteArray(Charsets.UTF_16LE)))
        assertTrue(
            looksLikeCdslCsv(
                byteArrayOf(0xFF.toByte(), 0xFE.toByte()) +
                    csv.toByteArray(Charsets.UTF_16LE),
            ),
        )
        // cp1252 smart quote / e-acute bytes are not valid UTF-8;
        // the head decode reads them as Windows-1252, not U+FFFD.
        val cp1252 = "BO ID,ISIN,Holding,caf\u00E9\n"
            .toByteArray(Charset.forName("windows-1252"))
        assertTrue(looksLikeCdslCsv(cp1252))
        assertTrue(decodeHeadText(cp1252).contains("caf\u00E9"))
    }

    // L4: Unicode digits in a DPC9 BO ID.

    @Test
    fun `dpc9 boid in devanagari digits is recognised`() {
        // 16 Devanagari digits (U+0966..U+096F shapes): Python \d
        // matches them, Java \d needs UNICODE_CHARACTER_CLASS.
        val boid = "१२००००००८७६५४३२१"
        assertEquals(16, boid.length)
        val text = "01~x~y~z~w~$boid~ABCDE1234F~30042024\n" +
            "07~INE002A01018~RELIANCE INDUSTRIES LTD~120~147456.00\n"
        val holding = TabularParsers.parseCsv(text.toByteArray())
            .holdings.single()
        assertTrue(
            holding.accountMasked!!.endsWith(boid.takeLast(4)),
            holding.accountMasked,
        )
    }

    // L5: USD refusal only on supported kinds.

    @Test
    fun `usd unmodelled kind skipped counted supported refused`() {
        val unmodelled = """{"format":"statement-v1","events":[
            {"kind":"epf","name":"EPF","event_type":"CONTRIBUTION",
             "trade_date":"2024-04-01","amount":"100","currency":"USD"}],
            "snapshots":[{"kind":"ppf","name":"PPF",
             "as_of":"2024-04-30","reported_units":"10",
             "currency":"USD"}]}"""
        val result = StatementV1Parser.parse(unmodelled.toByteArray())
        assertTrue(result.transactions.isEmpty())
        assertTrue(result.holdings.isEmpty())
        assertEquals(2, result.skippedRows)

        val supported = """{"format":"statement-v1","events":[
            {"kind":"equity","name":"X","event_type":"BUY",
             "trade_date":"2024-04-01","quantity":"1","price":"10",
             "amount":"10","currency":"USD"}]}"""
        assertThrows(StatementValidationException::class.java) {
            StatementV1Parser.parse(supported.toByteArray())
        }

        // A currency Chavanni does not allow at all stays malformed
        // even on an unmodelled kind.
        val eur = """{"format":"statement-v1","events":[
            {"kind":"epf","name":"EPF","event_type":"CONTRIBUTION",
             "trade_date":"2024-04-01","amount":"100","currency":"EUR"}]}"""
        assertThrows(StatementValidationException::class.java) {
            StatementV1Parser.parse(eur.toByteArray())
        }
    }
}
