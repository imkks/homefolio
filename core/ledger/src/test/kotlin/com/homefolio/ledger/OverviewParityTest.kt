package com.homefolio.ledger

import com.homefolio.model.Buy
import com.homefolio.model.EventMeta
import com.homefolio.model.EventSource
import com.homefolio.model.Money
import com.homefolio.model.OpeningLot
import com.homefolio.model.PanScope
import com.homefolio.model.Sell
import com.homefolio.model.Split
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * Synthetic Homefolio↔Chavanni overview/ledger parity tests:
 * portfolio_totals inclusion rules, compute_holdings per-instrument
 * aggregation, match_same_day_trades intraday netting, day-change
 * denominator, dust threshold, PAN replay-then-filter.
 */
class OverviewParityTest {

    private val person = UUID.randomUUID()
    private val accountA = UUID.randomUUID()
    private val accountB = UUID.randomUUID()
    private val fund = UUID.randomUUID()
    private val stock = UUID.randomUUID()
    private var seq = 0L

    private fun meta(
        date: String,
        accountId: UUID = accountA,
        instrumentId: UUID = fund,
        personId: UUID? = person,
        source: EventSource = EventSource.BROKER_IMPORT,
    ) = EventMeta(
        accountId = accountId,
        instrumentId = instrumentId,
        personId = personId,
        businessDate = LocalDate.parse(date),
        recordedAt = Instant.ofEpochSecond(1_700_000_000 + seq++),
        source = source,
    )

    private fun buy(
        qty: String,
        price: String?,
        date: String = "2024-01-01",
        accountId: UUID = accountA,
        instrumentId: UUID = fund,
        personId: UUID? = person,
        source: EventSource = EventSource.BROKER_IMPORT,
    ) = Buy(
        meta(date, accountId, instrumentId, personId, source),
        BigDecimal(qty),
        price?.let { BigDecimal(it) },
    )

    private fun sell(
        qty: String,
        price: String?,
        date: String = "2024-06-01",
        accountId: UUID = accountA,
        instrumentId: UUID = fund,
        source: EventSource = EventSource.BROKER_IMPORT,
    ) = Sell(
        meta(date, accountId, instrumentId, person, source),
        BigDecimal(qty),
        price?.let { BigDecimal(it) },
    )

    private fun assertBd(expected: String, actual: BigDecimal?) {
        assertTrue(
            actual != null && BigDecimal(expected).compareTo(actual) == 0,
            "expected $expected but was $actual",
        )
    }

    private fun valuationOf(
        events: List<com.homefolio.model.LedgerEvent>,
        prices: Map<UUID, PriceQuote>,
    ): PortfolioValuation = Analytics.valueHoldings(
        HoldingsProjector.project(events).holdings, prices,
    )

    @Test fun `unpriced holding cost stays out of invested and gain`() {
        // Priced fund: 10 @100 -> price 130. Unpriced stock: 5 @200.
        // Chavanni: invested/gain cover priced known-cost only.
        val valuation = valuationOf(
            listOf(
                buy("10", "100"),
                buy("5", "200", instrumentId = stock),
            ),
            mapOf(fund to PriceQuote(fund, BigDecimal("130"))),
        )
        val totals = Overview.portfolioTotals(valuation)
        assertBd("1300", totals.netWorth)
        assertBd("1000", totals.invested)
        assertBd("300", totals.gain)
        assertEquals(1, totals.unpricedCount)
    }

    @Test fun `nothing priced means null net worth and invested, not zero`() {
        val valuation = valuationOf(listOf(buy("10", "100")), emptyMap())
        val totals = Overview.portfolioTotals(valuation)
        assertNull(totals.netWorth)
        assertNull(totals.invested)
        assertNull(totals.gain)
        // No holdings at all is a genuine zero.
        val empty = Overview.portfolioTotals(valuationOf(emptyList(), emptyMap()))
        assertBd("0", empty.netWorth)
        assertBd("0", empty.invested)
    }

    @Test fun `priced unknown cost does not null gain, it is reported`() {
        val valuation = valuationOf(
            listOf(
                buy("10", "100"),
                OpeningLot(
                    meta("2024-01-01", accountB, stock),
                    BigDecimal("5"),
                ),
            ),
            mapOf(
                fund to PriceQuote(fund, BigDecimal("130")),
                stock to PriceQuote(stock, BigDecimal("200")),
            ),
        )
        val totals = Overview.portfolioTotals(valuation)
        assertBd("2300", totals.netWorth)
        assertBd("1000", totals.invested)
        assertBd("300", totals.gain)
        assertEquals(1, totals.costUnknownCount)
        assertBd("1000", totals.costUnknownValue)
    }

    @Test fun `multi folio same instrument merges into one holding`() {
        // Same fund in two folios: 10 @100 + 5 @120, price 150/prev 140.
        val valuation = valuationOf(
            listOf(
                buy("10", "100", accountId = accountA),
                buy("5", "120", accountId = accountB),
            ),
            mapOf(fund to PriceQuote(fund, BigDecimal("150"), BigDecimal("140"))),
        )
        val merged = Overview.mergedByInstrument(valuation)
        val row = merged.valuedHoldings.single()
        assertBd("15", row.holding.quantity)
        assertBd("1600", row.holding.totalInvested)
        assertBd("2250", row.marketValue)
        assertBd("650", row.unrealisedGain)
        assertBd("150", row.dayChange!!.amount)
        assertEquals(2, row.holding.lots.size)
        assertEquals(1, Overview.portfolioTotals(valuation).holdingsCount)
        assertEquals(1, Overview.topHoldings(valuation).size)
    }

    @Test fun `one unknown cost folio makes merged cost unknown`() {
        val valuation = valuationOf(
            listOf(
                buy("10", "100", accountId = accountA),
                OpeningLot(meta("2024-01-01", accountB, fund), BigDecimal("5")),
            ),
            mapOf(fund to PriceQuote(fund, BigDecimal("150"))),
        )
        val row = Overview.mergedByInstrument(valuation).valuedHoldings.single()
        assertBd("15", row.holding.quantity)
        assertNull(row.holding.totalInvested)
        assertNull(row.unrealisedGain)
        val totals = Overview.portfolioTotals(valuation)
        assertBd("2250", totals.netWorth)
        assertNull(totals.invested)
        assertEquals(1, totals.costUnknownCount)
    }

    @Test fun `dust at or below held units min drops out`() {
        val valuation = valuationOf(
            listOf(buy("0.0001", "100"), buy("1", "100", instrumentId = stock)),
            mapOf(
                fund to PriceQuote(fund, BigDecimal("130")),
                stock to PriceQuote(stock, BigDecimal("130")),
            ),
        )
        val merged = Overview.mergedByInstrument(valuation)
        assertEquals(listOf(stock), merged.valuedHoldings.map { it.holding.key.instrumentId })
    }

    @Test fun `day change unrounded and denominator is contributors only`() {
        // Fund 3 units 10.005 -> 10.015: exact change 0.03.
        // Stock priced with no previous price must not dilute.
        val valuation = valuationOf(
            listOf(buy("3", "10"), buy("100", "10", instrumentId = stock)),
            mapOf(
                fund to PriceQuote(fund, BigDecimal("10.015"), BigDecimal("10.005")),
                stock to PriceQuote(stock, BigDecimal("50")),
            ),
        )
        val change = Overview.mergedByInstrument(valuation).dayChange!!
        assertBd("0.03", change.amount)
        // 0.03 / (3 * 10.005) = 0.000999...
        assertTrue(change.percent!!.compareTo(BigDecimal("0.0009")) > 0)
        assertTrue(change.percent!!.compareTo(BigDecimal("0.0011")) < 0)
    }

    @Test fun `same day buy sell nets intraday and leaves older lots alone`() {
        val events = listOf(
            buy("10", "100", date = "2024-01-01", instrumentId = stock),
            buy("10", "110", date = "2024-06-01", instrumentId = stock),
            sell("10", "120", date = "2024-06-01", instrumentId = stock),
        )
        val result = HoldingsProjector.project(events, intradayInstrumentIds = setOf(stock))
        // Older lot untouched; no realised FIFO gain; one speculative match.
        assertBd("10", result.holdings.single().quantity)
        assertBd("1000", result.holdings.single().totalInvested)
        assertTrue(result.realizedGains.isEmpty())
        val match = result.speculativeMatches.single()
        assertBd("10", match.quantity)
        assertBd("1100", match.buyAmount)
        assertBd("1200", match.sellAmount)
        assertBd("100", match.gain)
    }

    @Test fun `partial intraday match leaves net buy lot at remaining cost`() {
        // Buy 10 @110 (=1100), sell 4 @120 same day: 4 speculative,
        // remainder lot 6 with cost 660 (paisa split of 1100).
        val events = listOf(
            buy("10", "110", date = "2024-06-01", instrumentId = stock),
            sell("4", "120", date = "2024-06-01", instrumentId = stock),
        )
        val result = HoldingsProjector.project(events, intradayInstrumentIds = setOf(stock))
        assertBd("6", result.holdings.single().quantity)
        assertBd("660", result.holdings.single().totalInvested)
        assertBd("4", result.speculativeMatches.single().quantity)
        assertBd("440", result.speculativeMatches.single().buyAmount)
    }

    @Test fun `net sell after intraday match consumes oldest lots`() {
        // Old 10 @100; same day buy 4 @110, sell 10 @120:
        // 4 speculative, net sell 6 consumes old lot.
        val events = listOf(
            buy("10", "100", date = "2024-01-01", instrumentId = stock),
            buy("4", "110", date = "2024-06-01", instrumentId = stock),
            sell("10", "120", date = "2024-06-01", instrumentId = stock),
        )
        val result = HoldingsProjector.project(events, intradayInstrumentIds = setOf(stock))
        assertBd("4", result.holdings.single().quantity)
        assertBd("400", result.holdings.single().totalInvested)
        val gain = result.realizedGains.single()
        assertBd("6", gain.quantity)
        assertBd("720", gain.proceeds)
        assertBd("120", gain.gain)
    }

    @Test fun `depository row and non equity never net`() {
        val depository = listOf(
            buy("10", "100", date = "2024-01-01", instrumentId = stock),
            buy("10", "110", date = "2024-06-01", instrumentId = stock),
            sell(
                "10", "120", date = "2024-06-01", instrumentId = stock,
                source = EventSource.CAS_IMPORT,
            ),
        )
        val result = HoldingsProjector.project(depository, intradayInstrumentIds = setOf(stock))
        assertTrue(result.speculativeMatches.isEmpty())
        assertBd("10", result.holdings.single().quantity)

        // Fund (not passed as intraday) stays plain FIFO.
        val fundEvents = listOf(
            buy("10", "110", date = "2024-06-01"),
            sell("10", "120", date = "2024-06-01"),
        )
        val fundResult = HoldingsProjector.project(fundEvents, intradayInstrumentIds = setOf(stock))
        assertTrue(fundResult.speculativeMatches.isEmpty())
        assertEquals(1, fundResult.realizedGains.size)
    }

    @Test fun `intraday paisa split loses nothing`() {
        // Buy 3 for total 100.00, sell 1 same day, remainder 2.
        // Split: intraday 33.33, remainder 66.67 (sum 100.00).
        val events = listOf(
            Buy(
                meta("2024-06-01", accountA, stock),
                BigDecimal("3"),
                totalCost = Money(BigDecimal("100.00")),
            ),
            sell("1", "40", date = "2024-06-01", instrumentId = stock),
        )
        val result = HoldingsProjector.project(events, intradayInstrumentIds = setOf(stock))
        assertBd("33.33", result.speculativeMatches.single().buyAmount)
        assertBd("66.67", result.holdings.single().totalInvested)
    }

    @Test fun `pan scope replays whole ledger then filters lots`() {
        // Alice and Bob hold the same account+instrument; the split is
        // recorded under Alice only. Replay-then-filter scales Bob's
        // lots too; filtering events by person first would not.
        val alice = UUID.randomUUID()
        val bob = UUID.randomUUID()
        val events = listOf(
            buy("10", "100", personId = alice),
            buy("10", "100", personId = bob),
            Split(meta("2024-02-01", accountA, fund, alice), 2, 1),
        )
        val bobScoped = HoldingsProjector.project(
            events, scope = PanScope.PersonScope(bob),
        )
        assertBd("20", bobScoped.holdings.single().quantity)
        assertBd("1000", bobScoped.holdings.single().totalInvested)
        val aliceScoped = HoldingsProjector.project(
            events, scope = PanScope.PersonScope(alice),
        )
        assertBd("20", aliceScoped.holdings.single().quantity)
    }
}
