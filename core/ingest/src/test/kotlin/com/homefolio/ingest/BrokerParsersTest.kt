package com.homefolio.ingest

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate

class BrokerParsersTest {

    @Test
    fun `zerodha tradebook auto-detected and parsed`() {
        val result = TabularParsers.parseCsv(fixtureBytes("zerodha_tradebook.csv"))
        assertEquals(SourceKind.ZERODHA_TRADEBOOK, result.source)
        assertEquals(3, result.transactions.size)
        val first = result.transactions[0]
        assertEquals(TxType.BUY, first.type)
        assertEquals("RELIANCE", first.instrument.symbol)
        assertEquals("INE002A01018", first.instrument.isin)
        assertEquals(LocalDate.of(2024, 4, 1), first.tradeDate)
        assertEquals(0, BigDecimal("10").compareTo(first.quantity))
        assertEquals(0, BigDecimal("25005.00").compareTo(first.amount))
        assertEquals("T1001", first.externalId)
        assertEquals("INR", first.currency)
        // Tradebook has no charges: unknown is null, never zero.
        assertNull(first.charges)
        assertTrue(result.warnings.any { "charges" in it })
        // Auction row is flagged, not dropped.
        assertTrue(result.transactions[2].warnings.any { "Auction" in it })
    }

    @Test
    fun `groww stocks skips cancelled orders`() {
        val result = TabularParsers.parseCsv(fixtureBytes("groww_stocks.csv"), forced = GrowwParser)
        assertEquals(SourceKind.GROWW, result.source)
        assertEquals(2, result.transactions.size)
        assertEquals(1, result.skippedRows)
        assertEquals(TxType.SELL, result.transactions[1].type)
        assertEquals("GW1001", result.transactions[0].externalId)
    }

    @Test
    fun `groww mutual fund shape maps purchase and redemption`() {
        val result = TabularParsers.parseCsv(fixtureBytes("groww_mf.csv"), forced = GrowwParser)
        assertEquals(2, result.transactions.size)
        assertEquals(TxType.PURCHASE, result.transactions[0].type)
        assertEquals(TxType.REDEMPTION, result.transactions[1].type)
        assertEquals("XXXX5678", result.transactions[0].instrument.folioMasked)
        assertEquals(0, BigDecimal("50.000").compareTo(result.transactions[0].quantity))
    }

    @Test
    fun `kuvera mutual fund report`() {
        val result = TabularParsers.parseCsv(fixtureBytes("kuvera.csv"), forced = KuveraParser)
        assertEquals(SourceKind.KUVERA, result.source)
        assertEquals(2, result.transactions.size)
        assertTrue(result.transactions.all { it.type == TxType.PURCHASE })
        assertEquals(LocalDate.of(2024, 4, 1), result.transactions[0].tradeDate)
        assertEquals(0, BigDecimal("125.00").compareTo(result.transactions[0].price))
    }

    @Test
    fun `upstox tradebook`() {
        val result = TabularParsers.parseCsv(fixtureBytes("upstox.csv"), forced = UpstoxParser)
        assertEquals(SourceKind.UPSTOX, result.source)
        assertEquals(2, result.transactions.size)
        assertEquals("UT1001", result.transactions[0].externalId)
        assertEquals(0, BigDecimal("25005.00").compareTo(result.transactions[0].amount))
    }

    @Test
    fun `generic csv masks pan and account and keeps unknowns null`() {
        val result = TabularParsers.parseCsv(fixtureBytes("generic.csv"), forced = GenericCsvParser)
        assertEquals(2, result.transactions.size)
        assertEquals(SYNTHETIC_PAN_MASKED, result.panMasked)
        val first = result.transactions[0]
        assertEquals(SYNTHETIC_PAN_MASKED, first.panMasked)
        assertEquals("XXXXXXXX9012", first.accountMasked)
        assertEquals(LocalDate.of(2024, 4, 3), first.settlementDate)
        assertNull(result.transactions[1].charges)
        // Raw PAN must not survive anywhere in the output model.
        val rendered = result.toString()
        assertFalse(rendered.contains(SYNTHETIC_PAN), "raw PAN leaked into parse result")
    }

    @Test
    fun `header mapping tolerates case spaces and underscores`() {
        val csv = """
            Trade_Date , TRADE TYPE, Symbol , Quantity , Price , Trade Id
            2024-04-01,buy,RELIANCE,10,2500.50,T1
        """.trimIndent()
        val result = TabularParsers.parseCsv(csv.toByteArray(), forced = ZerodhaTradebookParser)
        assertEquals(1, result.transactions.size)
        assertEquals(TxType.BUY, result.transactions[0].type)
        assertEquals("T1", result.transactions[0].externalId)
    }

    @Test
    fun `preamble lines above header are skipped with warning`() {
        val csv = """
            Zerodha Tradebook for Synthetic User
            symbol,isin,trade_date,exchange,segment,series,trade_type,auction,quantity,price,trade_id,order_id,order_execution_time
            RELIANCE,INE002A01018,2024-04-01,NSE,EQ,EQ,buy,false,10,2500.50,T1001,O9001,2024-04-01 09:15:00
        """.trimIndent()
        val result = TabularParsers.parseCsv(csv.toByteArray())
        assertEquals(SourceKind.ZERODHA_TRADEBOOK, result.source)
        assertEquals(1, result.transactions.size)
        assertTrue(result.warnings.any { "preamble" in it })
    }

    @Test
    fun `unknown type and missing fields stay null with warnings`() {
        val csv = "date,type,symbol,quantity,price\n2024-04-01,mystery,RELIANCE,,\n"
        val result = TabularParsers.parseCsv(csv.toByteArray(), forced = GenericCsvParser)
        val tx = result.transactions.single()
        assertNull(tx.type)
        assertEquals("mystery", tx.rawType)
        assertNull(tx.quantity)
        assertNull(tx.amount)
        assertTrue(tx.warnings.isNotEmpty())
        assertTrue(tx.confidence < 1.0)
    }

    @Test
    fun `exact ordered heading recipes match and parse positionally`() {
        // Chavanni recipes/bundled/*.toml headings, verbatim and in order.
        val groww = TabularParsers.parseCsv(
            """
            Stock name,Symbol,ISIN,Type,Quantity,Value,Exchange,Exchange Order Id,Execution date and time,Order status
            Sample Alpha Motors Ltd,SAMPLEALPHA,INE000A01018,BUY,10,12505.00,NSE,GRW-ORD-1001,15-04-2025 10:15:00,Executed
            Sample Alpha Motors Ltd,SAMPLEALPHA,INE000A01018,SELL,4,5200.00,NSE,GRW-ORD-1002,20-05-2025 14:30:00,Executed
            Sample Beta Energy Ltd,SAMPLEBETA,INE000A01026,BUY,2,4800.00,NSE,GRW-ORD-1003,22-06-2025 11:00:00,Pending
            """.trimIndent().toByteArray(),
        )
        assertEquals(SourceKind.GROWW, groww.source)
        assertEquals(2, groww.transactions.size)
        assertEquals(1, groww.skippedRows)
        assertEquals("GRW-ORD-1001", groww.transactions[0].externalId)
        // No price column in the recipe: oracle mapped.py derives
        // price = amount/quantity at 8dp HALF_UP (12505/10).
        assertEquals(
            0, BigDecimal("1250.50000000").compareTo(groww.transactions[0].price),
        )
        assertEquals(0, BigDecimal("12505.00").compareTo(groww.transactions[0].amount))
        assertTrue(groww.warnings.any { "groww_stocks_order_history" in it })

        val kuvera = TabularParsers.parseCsv(
            """
            Date,Folio Number,Name of the Fund,ISIN,Order,Units,NAV,Amount (INR)
            15-04-2025,SAMPLE-FOL-01,Sample Flexi Cap Direct Growth,INF000A01017,buy,100,125.50,12550.00
            20-05-2025,SAMPLE-FOL-01,Sample Flexi Cap Direct Growth,INF000A01017,sell,25,132.00,3300.00
            """.trimIndent().toByteArray(),
        )
        assertEquals(SourceKind.KUVERA, kuvera.source)
        assertEquals(TxType.PURCHASE, kuvera.transactions[0].type)
        assertEquals(TxType.REDEMPTION, kuvera.transactions[1].type)
        // Folio column is the recipe account: masked + hashed, never raw.
        assertEquals(kuvera.transactions[0].instrument.folioMasked,
            kuvera.transactions[0].accountMasked)
        assertEquals(32, kuvera.transactions[0].rawFields["account_hash"]?.length)
        assertFalse(kuvera.toString().contains("SAMPLE-FOL-01"))

        val upstox = TabularParsers.parseCsv(
            """
            Trade Date,Trade Time,Scrip Name,ISIN,Exchange,Segment,Side,Quantity,Price,Trade Value,Trade Num
            15-04-2025,10:20:00,Sample Alpha Motors Ltd,INE000A01018,NSE,EQ,BUY,15,1200.00,18000.00,UPX-9001
            20-05-2025,15:10:00,Sample Alpha Motors Ltd,INE000A01018,NSE,NFO,SELL,5,1300.00,6500.00,UPX-9002
            """.trimIndent().toByteArray(),
        )
        assertEquals(SourceKind.UPSTOX, upstox.source)
        // Segment is recipe-ignore in Chavanni, but the F&O allowlist
        // still drops the NFO row here.
        assertEquals(1, upstox.transactions.size)
        assertEquals(1, upstox.skippedRows)
        assertEquals("UPX-9001", upstox.transactions[0].externalId)
        assertTrue(upstox.warnings.any { "upstox_equity_tradebook" in it })
    }

    @Test
    fun `reordered recipe headings are not an exact recipe match`() {
        val reordered = listOf(
            "Symbol", "Stock name", "ISIN", "Type", "Quantity", "Value",
            "Exchange", "Exchange Order Id", "Execution date and time",
            "Order status",
        )
        assertTrue(GrowwParser.headerConfidence(reordered) < 1.0)
        val exact = listOf(
            "Stock name", "Symbol", "ISIN", "Type", "Quantity", "Value",
            "Exchange", "Exchange Order Id", "Execution date and time",
            "Order status",
        )
        assertEquals(1.0, GrowwParser.headerConfidence(exact))
        // Case change also breaks exactness (schema.py preserves case).
        assertTrue(
            GrowwParser.headerConfidence(exact.map { it.lowercase() }) < 1.0,
        )
    }

    @Test
    fun `broker parsers refuse files missing required headers`() {
        assertThrows(CsvException::class.java) {
            TabularParsers.parseCsv(
                "symbol,trade_type,quantity\nRELIANCE,buy,10\n".toByteArray(),
                forced = ZerodhaTradebookParser,
            )
        }
        assertThrows(CsvException::class.java) {
            TabularParsers.parseCsv(
                "Stock Name,Symbol,Type,Quantity\nReliance,RELIANCE,Buy,10\n"
                    .toByteArray(),
                forced = GrowwParser,
            )
        }
        assertThrows(CsvException::class.java) {
            TabularParsers.parseCsv(
                "Date,Name of the Fund,Order,Units\n01-04-2024,Fund,buy,10\n"
                    .toByteArray(),
                forced = KuveraParser,
            )
        }
        assertThrows(CsvException::class.java) {
            TabularParsers.parseCsv(
                "Trade Date,Scrip Name,Side,Quantity\n01-04-2024,Reliance,BUY,10\n"
                    .toByteArray(),
                forced = UpstoxParser,
            )
        }
    }

    @Test
    fun `segment allowlist drops derivatives for every broker`() {
        val groww = TabularParsers.parseCsv(
            """
            Stock Name,Symbol,ISIN,Type,Quantity,Value,Date,Order Id,Status,Segment
            Reliance,RELIANCE,INE002A01018,Buy,10,25005.00,01-04-2024,GW1,Executed,EQ
            Nifty Future,NIFTYFUT,,Buy,50,100000.00,01-04-2024,GW2,Executed,NFO
            """.trimIndent().toByteArray(),
            forced = GrowwParser,
        )
        assertEquals(1, groww.transactions.size)
        assertEquals(1, groww.skippedRows)

        val kuvera = TabularParsers.parseCsv(
            """
            Date,Scheme Name,Folio Number,ISIN,Transaction Type,Amount,Units,NAV,Segment
            01/04/2024,Synthetic Fund,87654321,INF000B00002,Purchase,10000.00,80.000,125.00,MF
            02/04/2024,Synthetic Fund,87654321,INF000B00002,Purchase,10000.00,80.000,125.00,CDS
            """.trimIndent().toByteArray(),
            forced = KuveraParser,
        )
        assertEquals(1, kuvera.transactions.size)
        assertEquals(1, kuvera.skippedRows)
    }

    @Test
    fun `charges components summed and total plus components questioned`() {
        val summed = TabularParsers.parseCsv(
            """
            Symbol,Scrip Name,ISIN,Trade Date,Trade Type,Quantity,Price,Trade ID,Segment,Brokerage,STT,GST,Stamp Duty
            RELIANCE,Reliance,INE002A01018,01-Apr-2024,Buy,10,2500.50,UT1,EQ,20.00,25.00,3.60,0.75
            """.trimIndent().toByteArray(),
            forced = UpstoxParser,
        )
        assertEquals(
            0,
            BigDecimal("49.35").compareTo(summed.transactions.single().charges),
        )

        val total = TabularParsers.parseCsv(
            """
            Stock Name,Symbol,ISIN,Type,Quantity,Price,Amount,Date,Order Id,Status,Total Charges,Brokerage,STT
            Reliance,RELIANCE,INE002A01018,Buy,10,2500.50,25005.00,01-04-2024,GW1,Executed,49.35,20.00,25.00
            """.trimIndent().toByteArray(),
            forced = GrowwParser,
        )
        // Total + components: neither summed (double count) nor
        // total-alone (guess) - charges unknown with a question.
        assertNull(total.transactions.single().charges)
        assertTrue(
            total.transactions.single().warnings.any { "charges question" in it },
        )

        val negative = TabularParsers.parseCsv(
            """
            Symbol,Scrip Name,ISIN,Trade Date,Trade Type,Quantity,Price,Trade ID,Segment,Brokerage,STT
            RELIANCE,Reliance,INE002A01018,01-Apr-2024,Buy,10,2500.50,UT1,EQ,20.00,-25.00
            """.trimIndent().toByteArray(),
            forced = UpstoxParser,
        )
        // Negative component is not a credit: charges unknown, not  -5/20.
        assertNull(negative.transactions.single().charges)
    }

    @Test
    fun `trade id dedup is file level account and rows sort buy before sell`() {
        val result = TabularParsers.parseCsv(
            """
            symbol,isin,trade_date,exchange,segment,trade_type,quantity,price,trade_id,order_id,order_execution_time,client_id
            RELIANCE,INE002A01018,2024-04-02,NSE,EQ,sell,5,2600.00,T1,O1,2024-04-02 10:00:00,AB1234
            RELIANCE,INE002A01018,2024-04-01,NSE,EQ,buy,10,2500.50,T2,O2,2024-04-01 09:15:00,AB1234
            RELIANCE,INE002A01018,2024-04-01,NSE,EQ,buy,10,2500.50,T2,O2,2024-04-01 09:15:00,AB1234
            RELIANCE,INE002A01018,2024-04-01,NSE,EQ,buy,10,2500.50,T2,O2,2024-04-01 09:15:00,CD1234
            """.trimIndent().toByteArray(),
            forced = ZerodhaTradebookParser,
        )
        // Chavanni account is file-level (zerodha.py:537-543): a
        // client_id column is not identity, so both T2 repeats
        // drop and every row shares the one account.
        assertEquals(2, result.transactions.size)
        assertEquals(2, result.skippedRows)
        assertTrue(result.warnings.any { "duplicate" in it && "trade_id" in it })
        val hashes = result.transactions.map { it.rawFields["account_hash"] }
        assertEquals(1, hashes.toSet().size)
        assertEquals(
            setOf("ZERODHA-PRIMARY"),
            result.transactions.map { it.accountMasked }.toSet(),
        )
        assertFalse(result.toString().contains("AB1234"))
        // Chronological, buy leg before the later sell.
        assertEquals(TxType.BUY, result.transactions[0].type)
        assertEquals(TxType.SELL, result.transactions[1].type)
        assertEquals(LocalDate.of(2024, 4, 1), result.transactions[0].tradeDate)
    }

    @Test
    fun `round2 zerodha differing trade id dropped exchange kept`() {
        val result = TabularParsers.parseCsv(
            """
            symbol,isin,trade_date,exchange,segment,trade_type,quantity,price,trade_id,order_id,order_execution_time,client_id
            RELIANCE,INE002A01018,2024-04-01,NSE,EQ,buy,10,2500.50,T9,O1,2024-04-01 09:15:00,AB1234
            RELIANCE,INE002A01018,2024-04-01,NSE,EQ,buy,99,9999.00,T9,O1,2024-04-01 09:16:00,AB1234
            RELIANCE,INE002A01018,2024-04-01,BSE,EQ,buy,5,2501.00,T9,O2,2024-04-01 09:17:00,AB1234
            """.trimIndent().toByteArray(),
            forced = ZerodhaTradebookParser,
        )
        // Chavanni zerodha.py:767-778: repeat key dropped even when
        // fields differ (first wins); exchange is part of the key.
        assertEquals(2, result.transactions.size)
        assertEquals(1, result.skippedRows)
        assertEquals(0, BigDecimal("10").compareTo(result.transactions[0].quantity))
        assertTrue(result.warnings.any { "identical trade_id" in it })
    }

    @Test
    fun `round2 recipe brokers keep repeat ids and file order`() {
        val groww = TabularParsers.parseCsv(
            """
            Stock name,Symbol,ISIN,Type,Quantity,Value,Exchange,Exchange Order Id,Execution date and time,Order status
            Reliance,RELIANCE,INE002A01018,BUY,10,25005.00,NSE,GW9,02-04-2024 10:00:00,Executed
            Reliance,RELIANCE,INE002A01018,BUY,10,25005.00,NSE,GW9,01-04-2024 10:00:00,Executed
            """.trimIndent().toByteArray(),
        )
        // Mapped/recipe readers occurrence-index repeats and keep
        // file order; only Zerodha dedups and sorts.
        assertEquals(2, groww.transactions.size)
        assertEquals(0, groww.skippedRows)
        assertEquals(LocalDate.of(2024, 4, 2), groww.transactions[0].tradeDate)
        assertEquals(LocalDate.of(2024, 4, 1), groww.transactions[1].tradeDate)

        val upstox = TabularParsers.parseCsv(
            """
            Trade Date,Trade Time,Scrip Name,ISIN,Exchange,Segment,Side,Quantity,Price,Trade Value,Trade Num
            02-04-2024,10:00:00,Reliance,INE002A01018,NSE,EQ,BUY,10,2500.50,25005.00,UP9
            01-04-2024,10:00:00,Reliance,INE002A01018,NSE,EQ,BUY,10,2500.50,25005.00,UP9
            """.trimIndent().toByteArray(),
        )
        assertEquals(2, upstox.transactions.size)
        assertEquals(LocalDate.of(2024, 4, 2), upstox.transactions[0].tradeDate)
    }

    @Test
    fun `round2 generic charges components summed total questioned`() {
        val summed = TabularParsers.parseCsv(
            """
            date,type,symbol,quantity,price,amount,brokerage,stt,gst
            2024-04-01,buy,RELIANCE,10,2500.50,25005.00,20.00,25.00,3.60
            """.trimIndent().toByteArray(),
            forced = GenericCsvParser,
        )
        assertEquals(
            0,
            BigDecimal("48.60").compareTo(summed.transactions.single().charges),
        )
        val total = TabularParsers.parseCsv(
            """
            date,type,symbol,quantity,price,amount,total charges,brokerage,stt
            2024-04-01,buy,RELIANCE,10,2500.50,25005.00,48.60,20.00,25.00
            """.trimIndent().toByteArray(),
            forced = GenericCsvParser,
        )
        assertNull(total.transactions.single().charges)
        assertTrue(
            total.transactions.single().warnings.any { "charges question" in it },
        )
    }

    @Test
    fun `round2 unknown broker csv reaches column mapper`() {
        val result = TabularParsers.parseCsv(
            """
            Day,Scrip,Side,Qty,Rate,Net Amt,Brokerage,Order Status
            2024-04-01,RELIANCE,BUY,10,2500,25020,20,Completed
            2024-04-02,RELIANCE,SELL,5,2600,12990,10,Completed
            2024-04-03,TCS,BUY,2,4000,8000,0,Rejected
            """.trimIndent().toByteArray(),
        )
        // Mapper gate was dead for CSV (defaultMapping.typeSource
        // is always null); effective mapping proves COLUMN source.
        assertEquals(SourceKind.COLUMN_MAPPING, result.source)
        assertEquals(2, result.transactions.size)
        assertEquals(TxType.BUY, result.transactions[0].type)
        assertEquals(TxType.SELL, result.transactions[1].type)
    }

    @Test
    fun `kotak neo recipe matches exact ordered headings and charges are total charges alone`() {
        val csv = """
            Trade Date,Trade Time,Order Time,Security Name,ISIN,Exchange,Order Source,Transaction Type,Quantity,Market Rate,Total,GST,Brokerage,Misc.,Total Charges,STT/CTT
            15-04-2025,10:15:00,10:14:58,Sample Alpha Ltd,INE000A01018,NSE,NEO,BUY,10,1250.50,12505.00,3.60,20.00,1.40,25.00,12.50
            20-05-2025,14:30:00,14:29:55,Sample Beta Ltd,INE000A01026,NSE,NEO,SELL,5,800.00,4000.00,1.80,10.00,0.20,15.00,4.00
        """.trimIndent()
        val result = TabularParsers.parseCsv(csv.toByteArray())
        assertEquals(SourceKind.KOTAK_NEO, result.source)
        assertEquals(2, result.transactions.size)
        assertTrue(result.warnings.any { "kotak_neo_transaction_statement" in it })
        val first = result.transactions[0]
        assertEquals(TxType.BUY, first.type)
        assertEquals("INE000A01018", first.instrument.isin)
        assertEquals(0, BigDecimal("10").compareTo(first.quantity))
        assertEquals(0, BigDecimal("1250.50").compareTo(first.price))
        assertEquals(0, BigDecimal("12505.00").compareTo(first.amount))
        // Oracle fees = Total Charges alone (mapped.py:1897);
        // STT/CTT 12.50 is detail only, not added to charges.
        assertEquals(0, BigDecimal("25.00").compareTo(first.charges))
        assertTrue(first.warnings.none { "Total Charges" in it })
        // Second row: GST+Brokerage+Misc (12.00) and that plus
        // STT/CTT (16.00) both differ from Total Charges (15.00),
        // so charges are unknown with a question, never guessed.
        val second = result.transactions[1]
        assertEquals(TxType.SELL, second.type)
        assertNull(second.charges)
        assertTrue(second.warnings.any { "Charges question" in it })
    }

    @Test
    fun `kotak neo non-recipe headers skip non-delivery segments and cancelled orders`() {
        val csv = """
            Trade Date,Security Name,ISIN,Exchange,Order Source,Transaction Type,Quantity,Market Rate,Total,Total Charges,STT/CTT,Segment,Status
            15-04-2025,Sample Alpha Ltd,INE000A01018,NSE,NEO,BUY,10,100.00,1000.00,5.00,1.00,EQ,Executed
            16-04-2025,Nifty Fut,,NFO,NEO,BUY,50,200.00,10000.00,20.00,2.00,NFO,Executed
            17-04-2025,Sample Beta Ltd,INE000A01026,NSE,NEO,BUY,2,500.00,1000.00,0.00,0.00,EQ,Cancelled
        """.trimIndent()
        val result = TabularParsers.parseCsv(csv.toByteArray(), forced = KotakNeoParser)
        assertEquals(SourceKind.KOTAK_NEO, result.source)
        assertEquals(1, result.transactions.size)
        assertEquals(2, result.skippedRows)
        assertEquals("INE000A01018", result.transactions.single().instrument.isin)
    }
}
