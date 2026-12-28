package com.homefolio.ingest

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate

/** Mirrors Chavanni settlement.py rules (issue #14 there). */
class SettlementTest {

    private fun dep(
        key: Int,
        date: String,
        qty: String,
        side: SettlementSide = SettlementSide.IN,
        kind: DepositoryNarrationKind = DepositoryNarrationKind.MARKET,
    ) = DepositoryRow(key, LocalDate.parse(date), BigDecimal(qty), side, kind, key)

    private fun trade(date: String, qty: String, side: BrokerSide) =
        BrokerTrade("t-$date-$qty-$side", LocalDate.parse(date), BigDecimal(qty), side)

    @Test
    fun `fills net per day and settle one credit`() {
        val matches = matchSettlements(
            listOf(dep(1, "2024-04-03", "10")),
            listOf(
                trade("2024-04-01", "4", BrokerSide.BUY),
                trade("2024-04-01", "6", BrokerSide.BUY),
            ),
        )
        assertEquals(BigDecimal("10"), matches.single().settled)
        assertEquals(BigDecimal.ZERO, matches.single().remainder)
        assertEquals(2, matches.single().allocations.single().refs.size)
    }

    @Test
    fun `window is five days and never settles a future trade`() {
        val within = matchSettlements(
            listOf(dep(1, "2024-04-06", "10")),
            listOf(trade("2024-04-01", "10", BrokerSide.BUY)),
        )
        assertEquals(BigDecimal("10"), within.single().settled)
        val outside = matchSettlements(
            listOf(dep(1, "2024-04-07", "10")),
            listOf(trade("2024-04-01", "10", BrokerSide.BUY)),
        )
        assertEquals(BigDecimal.ZERO, outside.single().settled)
        val future = matchSettlements(
            listOf(dep(1, "2024-04-01", "10")),
            listOf(trade("2024-04-02", "10", BrokerSide.BUY)),
        )
        assertEquals(BigDecimal.ZERO, future.single().settled)
    }

    @Test
    fun `earliest trade day first and capacity used once`() {
        val matches = matchSettlements(
            listOf(dep(1, "2024-04-05", "10"), dep(2, "2024-04-05", "10")),
            listOf(
                trade("2024-04-02", "10", BrokerSide.BUY),
                trade("2024-04-01", "10", BrokerSide.BUY),
            ),
        )
        assertEquals(
            LocalDate.parse("2024-04-01"),
            matches[0].allocations.single().tradeDate,
        )
        assertEquals(
            LocalDate.parse("2024-04-02"),
            matches[1].allocations.single().tradeDate,
        )
    }

    @Test
    fun `sell net settles debit, buy day does not`() {
        val matches = matchSettlements(
            listOf(dep(1, "2024-04-03", "5", SettlementSide.OUT)),
            listOf(
                trade("2024-04-01", "10", BrokerSide.BUY),
                trade("2024-04-01", "5", BrokerSide.SELL),
            ),
        )
        // Net +5 buy day: a debit cannot settle against it.
        assertEquals(BigDecimal.ZERO, matches.single().settled)
        val sellDay = matchSettlements(
            listOf(dep(1, "2024-04-03", "5", SettlementSide.OUT)),
            listOf(trade("2024-04-01", "5", BrokerSide.SELL)),
        )
        assertEquals(BigDecimal("5"), sellDay.single().settled)
    }

    @Test
    fun `off market and unclear narrations never settle`() {
        for (kind in listOf(
            DepositoryNarrationKind.OFF_MARKET,
            DepositoryNarrationKind.UNCLEAR,
        )) {
            val matches = matchSettlements(
                listOf(dep(1, "2024-04-03", "10", kind = kind)),
                listOf(trade("2024-04-01", "10", BrokerSide.BUY)),
            )
            assertEquals(BigDecimal.ZERO, matches.single().settled, "$kind")
        }
    }

    @Test
    fun `narration classification and cdsl codes`() {
        assertEquals(
            DepositoryNarrationKind.OFF_MARKET,
            classifyDepositoryNarration("Off Market Transfer - Gift"),
        )
        assertEquals(
            DepositoryNarrationKind.MARKET,
            classifyDepositoryNarration("Market Purchase"),
        )
        assertEquals(
            DepositoryNarrationKind.MARKET,
            classifyDepositoryNarration("ON-CR 2024001"),
        )
        assertEquals(
            DepositoryNarrationKind.OFF_MARKET,
            classifyDepositoryNarration("OF-DR 123"),
        )
        // Ordinary words are never codes.
        assertEquals(
            DepositoryNarrationKind.UNKNOWN,
            classifyDepositoryNarration("on credit"),
        )
        assertEquals(
            DepositoryNarrationKind.UNKNOWN,
            classifyDepositoryNarration("MDR Pharma"),
        )
        assertTrue(depositoryNarrationSaysMarketSale("ON-DR 2024001"))
        assertTrue(depositoryNarrationSaysMarketSale("Market Sale"))
    }

    @Test
    fun `preview reclassifies depository credit settling broker buy`() {
        val existing = listOf(
            ExistingTransaction(
                id = "ledger-1",
                source = SourceKind.ZERODHA_TRADEBOOK,
                instrument = InstrumentRef(isin = "INE002A01018", symbol = "RELIANCE"),
                type = TxType.BUY,
                tradeDate = LocalDate.parse("2024-04-01"),
                quantity = BigDecimal("10"),
                price = BigDecimal("2500"),
                amount = BigDecimal("25000"),
            ),
        )
        val credit = ParsedTransaction(
            source = SourceKind.CDSL_CAS,
            instrument = InstrumentRef(isin = "INE002A01018", name = "Reliance"),
            type = TxType.TRANSFER_IN,
            tradeDate = LocalDate.parse("2024-04-03"),
            quantity = BigDecimal("10"), notes = "Market Purchase",
        )
        val preview = buildPreview(
            ParseResult(SourceKind.CDSL_CAS, listOf(credit)),
            existing = existing,
        )
        assertEquals(1, preview.settlesCount)
        val settled = preview.transactions.single().classification
            as Classification.Settled
        assertTrue(settled.fullySettled)
        val plan = buildCommitPlan(preview, existing)
        assertTrue(plan.entries.isEmpty())
        assertEquals(1, plan.skipped.size)
    }

    @Test
    fun `partial settlement remainder needs answer, importable on request`() {
        val existing = listOf(
            ExistingTransaction(
                id = "ledger-1",
                source = SourceKind.ZERODHA_TRADEBOOK,
                instrument = InstrumentRef(isin = "INE002A01018"),
                type = TxType.BUY,
                tradeDate = LocalDate.parse("2024-04-01"),
                quantity = BigDecimal("6"),
            ),
        )
        val credit = ParsedTransaction(
            source = SourceKind.CDSL_CAS,
            instrument = InstrumentRef(isin = "INE002A01018"),
            type = TxType.TRANSFER_IN,
            tradeDate = LocalDate.parse("2024-04-03"),
            quantity = BigDecimal("10"), notes = "Market Purchase",
        )
        val preview = buildPreview(
            ParseResult(SourceKind.CDSL_CAS, listOf(credit)),
            existing = existing,
        )
        val settled = preview.transactions.single().classification
            as Classification.Settled
        assertEquals(BigDecimal("4"), settled.remainderQuantity)
        assertTrue(buildCommitPlan(preview, existing).entries.isEmpty())
        val plan = buildCommitPlan(
            preview, existing,
            CommitOptions(includeSettledRemainder = true),
        )
        assertEquals(
            BigDecimal("4"),
            plan.entries.single().transaction.quantity,
        )
        assertEquals(null, plan.entries.single().transaction.amount)
    }

    @Test
    fun `gift credit does not settle`() {
        val existing = listOf(
            ExistingTransaction(
                id = "ledger-1",
                source = SourceKind.ZERODHA_TRADEBOOK,
                instrument = InstrumentRef(isin = "INE002A01018"),
                type = TxType.BUY,
                tradeDate = LocalDate.parse("2024-04-01"),
                quantity = BigDecimal("10"),
            ),
        )
        val gift = ParsedTransaction(
            source = SourceKind.CDSL_CAS,
            instrument = InstrumentRef(isin = "INE002A01018"),
            type = TxType.TRANSFER_IN,
            rawType = "Gift",
            notes = "Off market gift credit",
            tradeDate = LocalDate.parse("2024-04-03"),
            quantity = BigDecimal("10"),
        )
        val preview = buildPreview(
            ParseResult(SourceKind.CDSL_CAS, listOf(gift)),
            existing = existing,
        )
        assertEquals(1, preview.newCount)
    }
}
