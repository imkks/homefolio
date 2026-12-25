package com.homefolio.ingest

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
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
}
