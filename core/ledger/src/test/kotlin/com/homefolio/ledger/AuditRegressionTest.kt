package com.homefolio.ledger

import com.homefolio.model.Buy
import com.homefolio.model.Dividend
import com.homefolio.model.EventMeta
import com.homefolio.model.Fee
import com.homefolio.model.Money
import com.homefolio.model.OpeningLot
import com.homefolio.model.PanScope
import com.homefolio.model.Sell
import com.homefolio.model.Split
import com.homefolio.model.TransferIn
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * Regression tests for the Stream A ledger/valuation audit (v0.3.7).
 * Each test names the bug it pins; several encode Chavanni semantics
 * (returns.py / engine.py) where Homefolio had diverged.
 */
class AuditRegressionTest {

    private val account = UUID.randomUUID()
    private val instrument = UUID.randomUUID()
    private var seq = 0L

    private fun meta(
        date: String?,
        personId: UUID? = null,
        dedupKey: String? = null,
        occurrence: Int = 0,
        id: UUID = UUID.randomUUID(),
    ) = EventMeta(
        id = id,
        accountId = account,
        instrumentId = instrument,
        personId = personId,
        businessDate = date?.let { LocalDate.parse(it) },
        recordedAt = Instant.ofEpochSecond(1_700_000_000 + seq++),
        dedupKey = dedupKey,
        occurrenceIndex = occurrence,
    )

    private fun buy(qty: String, price: String?, date: String) =
        Buy(meta(date), BigDecimal(qty), price?.let { BigDecimal(it) })

    private fun assertBd(expected: String, actual: BigDecimal?) {
        assertTrue(
            actual != null && BigDecimal(expected).compareTo(actual) == 0,
            "expected $expected but was $actual",
        )
    }

    // ------------------------------------------------------------ FIFO

    @Test
    fun `fifo consumes transfer-in by acquisition date not arrival`() {
        // Gift lot acquired 2020 arrives Feb 2024; a Jan 2024 buy is
        // already queued. FIFO (and holding period) is by acquisition:
        // the 2020 lot must be consumed first.
        val result = HoldingsProjector.project(
            listOf(
                buy("10", "200", "2024-01-01"),
                TransferIn(
                    meta("2024-02-01"), BigDecimal("10"),
                    costPerUnit = BigDecimal("50"),
                    acquiredDate = LocalDate.of(2020, 1, 1),
                ),
                Sell(meta("2024-06-01"), BigDecimal("10"), BigDecimal("300")),
            ),
        )
        val gain = result.realizedGains.single()
        assertBd("500", gain.costBasisKnown)
        assertEquals(LocalDate.of(2020, 1, 1), gain.consumptions.single().acquiredDate)
        assertBd("2000", result.holdings.single().totalInvested)
    }

    @Test
    fun `partial sells allocate cost paisa-exactly with residual on last slice`() {
        // Cost 100 over 3 units, sold singly: 33.33 + 33.33 + 33.34.
        val events = listOf(
            Buy(
                meta("2024-01-01"), BigDecimal("3"),
                totalCost = Money.of("100"),
            ),
            Sell(meta("2024-02-01"), BigDecimal("1"), BigDecimal("50")),
            Sell(meta("2024-03-01"), BigDecimal("1"), BigDecimal("50")),
            Sell(meta("2024-04-01"), BigDecimal("1"), BigDecimal("50")),
        )
        val result = HoldingsProjector.project(events)
        val bases = result.realizedGains.map { it.costBasisKnown }
        assertEquals(
            listOf("33.33", "33.33", "33.34").map { BigDecimal(it) },
            bases,
        )
        assertBd("50", result.totalRealizedGainKnown)
        assertBd("50", result.closedPositions.single().realisedGain)
    }

    @Test
    fun `projector never double counts duplicate id or dedup identity`() {
        val original = Buy(
            meta("2024-01-01", dedupKey = "cas:sip", occurrence = 0),
            BigDecimal("10"), BigDecimal("100"),
        )
        val sameIdAgain = original.copy()
        val sameIdentityNewId = Buy(
            meta("2024-01-01", dedupKey = "cas:sip", occurrence = 0),
            BigDecimal("10"), BigDecimal("100"),
        )
        val genuineSecond = Buy(
            meta("2024-01-01", dedupKey = "cas:sip", occurrence = 1),
            BigDecimal("10"), BigDecimal("100"),
        )
        val result = HoldingsProjector.project(
            listOf(original, sameIdAgain, sameIdentityNewId, genuineSecond),
        )
        // Two genuine instalments (occurrence 0 and 1), duplicates dropped.
        assertBd("20", result.holdings.single().quantity)
        assertBd("2000", result.holdings.single().totalInvested)
    }

    // ------------------------------------------------- corporate actions

    @Test
    fun `reverse split one for three sums exactly across lots`() {
        // 10 + 20 shares at 1:3 are exactly 10; selling 10 must not
        // leave a 1e-7 oversell sliver (Chavanni residual rule).
        val events = listOf(
            buy("10", "90", "2024-01-01"),
            buy("20", "90", "2024-02-01"),
            Split(meta("2024-03-01"), 1, 3),
        )
        val holding = HoldingsProjector.project(events).holdings.single()
        assertBd("10", holding.quantity)
        assertBd("2700", holding.totalInvested)

        val sold = HoldingsProjector.project(
            events + Sell(meta("2024-06-01"), BigDecimal("10"), BigDecimal("300")),
        )
        assertBd("300", sold.realizedGains.single().gain)
        assertBd("0", sold.realizedGains.single().unknownCostQuantity)
        assertTrue(sold.holdings.isEmpty())
    }

    @Test
    fun `corporate action scales unattributed lots in the account`() {
        // Manual split recorded under the account owner; imported lots
        // carry no person. The action is instrument-level and must
        // still apply (previously CORPORATE_ACTION_UNAPPLIED).
        val owner = UUID.randomUUID()
        val result = HoldingsProjector.project(
            listOf(
                buy("10", "100", "2024-01-01"), // personId = null
                Split(meta("2024-02-01", personId = owner), 2, 1),
            ),
        )
        assertBd("20", result.holdings.single().quantity)
        assertBd("1000", result.holdings.single().totalInvested)
        assertTrue(result.issues.isEmpty())
    }

    @Test
    fun `split scales original quantity as well as remaining`() {
        val holding = HoldingsProjector.project(
            listOf(
                buy("10", "100", "2024-01-01"),
                Sell(meta("2024-02-01"), BigDecimal("4"), BigDecimal("120")),
                Split(meta("2024-03-01"), 2, 1),
            ),
        ).holdings.single()
        val lot = holding.lots.single()
        assertBd("12", lot.quantityRemaining)
        assertBd("20", lot.originalQuantity)
        assertBd("600", lot.totalCostRemaining)
    }

    // ------------------------------------------------------------ XIRR

    @Test
    fun `xirr under a year is simple return not annualised`() {
        // +1% in a day annualises to ~3778%; Chavanni reports the
        // simple return and flags it non-annualised.
        val result = Xirr.calculate(
            listOf(
                CashFlow(LocalDate.of(2024, 1, 1), BigDecimal("-10000")),
                CashFlow(LocalDate.of(2024, 1, 2), BigDecimal("10100")),
            ),
        ) as XirrResult.Success
        assertEquals(0.01, result.rate, 1e-9)
        assertFalse(result.annualised)
    }

    @Test
    fun `xirr multi root stream picks root closest to twelve percent and warns`() {
        // -100, +250 after 1y, -150 after 2y has roots at 0% and 50%.
        val result = Xirr.calculate(
            listOf(
                CashFlow(LocalDate.of(2022, 1, 1), BigDecimal("-100")),
                CashFlow(LocalDate.of(2023, 1, 1), BigDecimal("250")),
                CashFlow(LocalDate.of(2024, 1, 1), BigDecimal("-150")),
            ),
        ) as XirrResult.Success
        assertEquals(0.0, result.rate, 1e-6)
        assertTrue(result.annualised)
        assertTrue(result.multiRootWarning)
    }

    @Test
    fun `xirr scales huge and tiny amounts instead of overflowing`() {
        val huge = Xirr.rateOrNull(
            listOf(
                CashFlow(LocalDate.of(2023, 1, 1), BigDecimal("-1E+400")),
                CashFlow(LocalDate.of(2024, 1, 1), BigDecimal("1.1E+400")),
            ),
        )!!
        assertEquals(0.10, huge, 1e-6)
        val tiny = Xirr.rateOrNull(
            listOf(
                CashFlow(LocalDate.of(2023, 1, 1), BigDecimal("-1E-400")),
                CashFlow(LocalDate.of(2024, 1, 1), BigDecimal("1.1E-400")),
            ),
        )!!
        assertEquals(0.10, tiny, 1e-6)
    }

    @Test
    fun `cash flows count opening lot at acquisition and skip unknown`() {
        val opening = OpeningLot(
            meta("2024-06-01"), BigDecimal("10"),
            costPerUnit = BigDecimal("100"),
            acquiredDate = LocalDate.of(2022, 1, 1),
        )
        val unknownOpening = OpeningLot(meta("2024-06-01"), BigDecimal("5"))
        val extraction = Returns.cashFlows(
            listOf(opening, unknownOpening),
            terminalValue = BigDecimal("1500"),
            terminalDate = LocalDate.of(2024, 12, 31),
        )
        // Known opening cost enters at its acquisition date; the
        // unknown-cost lot is a disclosed skip naming its instrument.
        assertEquals(2, extraction.flows.size)
        assertEquals(LocalDate.of(2022, 1, 1), extraction.flows[0].date)
        assertBd("-1000", extraction.flows[0].amount)
        assertEquals(1, extraction.skippedUnknownCount)
        assertEquals(setOf(instrument), extraction.skippedInstrumentIds)
    }

    @Test
    fun `cash flows ignore events after the terminal date`() {
        val extraction = Returns.cashFlows(
            listOf(
                buy("10", "100", "2024-01-01"),
                buy("10", "100", "2025-06-01"), // future-dated
            ),
            terminalValue = BigDecimal("1200"),
            terminalDate = LocalDate.of(2024, 12, 31),
        )
        assertEquals(2, extraction.flows.size)
        assertBd("-1000", extraction.flows[0].amount)
        assertEquals(0, extraction.skippedUnknownCount)
    }

    // ------------------------------------------------------------- TWR

    @Test
    fun `twr fee is a drag counted once`() {
        // 10@100 base, fee 50 on Feb 1 (holdings unchanged at 1000),
        // price 110 on Mar 1. Period 1: (1000-50)/1000 = -5%;
        // period 2: 1100/1000 = +10%. TWR = 0.95*1.10-1 = 4.5%.
        val events = listOf(
            buy("10", "100", "2024-01-01"),
            Fee(meta("2024-02-01"), Money.of("50")),
        )
        val prices = listOf(
            DatedPrice(instrument, LocalDate.of(2024, 1, 1), BigDecimal("100")),
            DatedPrice(instrument, LocalDate.of(2024, 2, 1), BigDecimal("100")),
            DatedPrice(instrument, LocalDate.of(2024, 3, 1), BigDecimal("110")),
        )
        val result = PortfolioAnalytics.twr(
            events, prices, PanScope.Family,
            LocalDate.of(2024, 1, 1), LocalDate.of(2024, 3, 1),
        )
        assertTrue(
            result.rate != null &&
                (result.rate - BigDecimal("0.045")).abs() <= BigDecimal("0.000001"),
            "rate was ${result.rate}",
        )
    }

    @Test
    fun `twr after full exit before period end is still measurable`() {
        val events = listOf(
            buy("10", "100", "2024-01-01"),
            Sell(meta("2024-02-01"), BigDecimal("10"), BigDecimal("120")),
        )
        val prices = listOf(
            DatedPrice(instrument, LocalDate.of(2024, 1, 1), BigDecimal("100")),
            DatedPrice(instrument, LocalDate.of(2024, 2, 1), BigDecimal("120")),
        )
        val result = PortfolioAnalytics.twr(
            events, prices, PanScope.Family,
            LocalDate.of(2024, 1, 1), LocalDate.of(2024, 3, 1),
        )
        assertTrue(
            result.rate != null &&
                (result.rate - BigDecimal("0.20")).abs() <= BigDecimal("0.000001"),
            "rate was ${result.rate} (${result.unavailableReason})",
        )
    }

    @Test
    fun `twr period guards reject negative base and below minus hundred`() {
        assertNull(
            Twr.calculate(
                listOf(TwrPeriod(BigDecimal("-100"), BigDecimal("-50"))),
            ),
        )
        assertNull(Twr.linkReturns(listOf(BigDecimal("-1.5"))))
        assertBd("-1", Twr.linkReturns(listOf(BigDecimal("-1"))))
    }

    @Test
    fun `trade prices aggregate same day quantity weighted`() {
        val prices = PortfolioAnalytics.tradePrices(
            listOf(
                buy("10", "100", "2024-01-10"),
                buy("30", "200", "2024-01-10"),
            ),
        )
        assertEquals(1, prices.size)
        assertBd("175", prices.single().pricePerUnit)
    }

    // -------------------------------------------------------- valuation

    private fun holdingOf(events: List<com.homefolio.model.LedgerEvent>): Holding =
        HoldingsProjector.project(events).holdings.single()

    @Test
    fun `day change covers contributors only with their own denominator`() {
        val other = UUID.randomUUID()
        val h1 = holdingOf(listOf(buy("10", "100", "2024-01-01")))
        val h2 = HoldingsProjector.project(
            listOf(
                Buy(
                    EventMeta(
                        accountId = account, instrumentId = other,
                        businessDate = LocalDate.of(2024, 1, 1),
                        recordedAt = Instant.ofEpochSecond(1_700_000_000 + seq++),
                    ),
                    BigDecimal("10"), BigDecimal("100"),
                ),
            ),
        ).holdings.single()
        val valuation = Analytics.valueHoldings(
            listOf(h1, h2),
            mapOf(
                instrument to PriceQuote(
                    instrument, BigDecimal("110"), BigDecimal("100"),
                ),
                // Priced but no previous price: must not hide or
                // dilute the known day change of the first holding.
                other to PriceQuote(other, BigDecimal("500")),
            ),
        )
        assertBd("100", valuation.dayChange!!.amount)
        assertBd("0.1", valuation.dayChange!!.percent)
    }

    @Test
    fun `non positive price is missing not a zero valuation`() {
        val holding = holdingOf(listOf(buy("10", "100", "2024-01-01")))
        val valuation = Analytics.valueHoldings(
            listOf(holding),
            mapOf(instrument to PriceQuote(instrument, BigDecimal.ZERO)),
        )
        assertNull(valuation.valuedHoldings.single().marketValue)
        assertEquals(1, valuation.missingPriceCount)
        assertNull(valuation.dayChange)
        assertTrue(valuation.assetMix.isEmpty())
    }

    @Test
    fun `day change percent uses exact difference`() {
        val change = dayChange(BigDecimal("100.004"), BigDecimal("100"))
        assertBd("0", change.amount)
        assertBd("0.00004", change.percent)
        assertNull(dayChange(BigDecimal("50"), BigDecimal("-100")).percent)
    }

    @Test
    fun `dividend income still flows to xirr extraction`() {
        val extraction = Returns.cashFlows(
            listOf(
                buy("10", "100", "2023-01-01"),
                Dividend(meta("2023-07-01"), Money.of("50")),
            ),
            terminalValue = BigDecimal("1100"),
            terminalDate = LocalDate.of(2024, 1, 1),
        )
        assertEquals(3, extraction.flows.size)
        assertBd("50", extraction.flows[1].amount)
    }
}
