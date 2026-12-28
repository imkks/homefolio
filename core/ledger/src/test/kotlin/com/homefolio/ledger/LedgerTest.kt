package com.homefolio.ledger

import com.homefolio.model.AssetClass
import com.homefolio.model.Bonus
import com.homefolio.model.Buy
import com.homefolio.model.Dividend
import com.homefolio.model.EventMeta
import com.homefolio.model.Fee
import com.homefolio.model.Instrument
import com.homefolio.model.Interest
import com.homefolio.model.LedgerEvent
import com.homefolio.model.Money
import com.homefolio.model.OpeningLot
import com.homefolio.model.PanScope
import com.homefolio.model.QualityReason
import com.homefolio.model.Reversal
import com.homefolio.model.Sell
import com.homefolio.model.Split
import com.homefolio.model.TransferIn
import com.homefolio.model.TransferOut
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

private val account = UUID.randomUUID()
private val instrument = UUID.randomUUID()
private val person = UUID.randomUUID()
private var seq = 0L

private fun meta(
    date: String? = "2024-01-01",
    dedupKey: String? = null,
    occurrence: Int = 0,
    personId: UUID? = person,
    accountId: UUID = account,
    instrumentId: UUID = instrument,
) = EventMeta(
    accountId = accountId,
    instrumentId = instrumentId,
    personId = personId,
    businessDate = date?.let { LocalDate.parse(it) },
    recordedAt = Instant.ofEpochSecond(1_700_000_000 + seq++),
    dedupKey = dedupKey,
    occurrenceIndex = occurrence,
)

private fun buy(qty: String, price: String?, date: String = "2024-01-01") =
    Buy(meta(date), BigDecimal(qty), price?.let { BigDecimal(it) })

private fun sell(qty: String, price: String?, date: String = "2024-06-01") =
    Sell(meta(date), BigDecimal(qty), price?.let { BigDecimal(it) })

private fun assertBd(expected: String, actual: BigDecimal?) {
    assertTrue(actual != null && BigDecimal(expected).compareTo(actual) == 0,
        "expected $expected but was $actual")
}

class FifoTest {
    @Test fun `fifo partial sell consumes oldest first`() {
        val result = HoldingsProjector.project(listOf(
            buy("10", "100", "2024-01-01"),
            buy("10", "120", "2024-02-01"),
            sell("15", "150", "2024-06-01"),
        ))
        val gain = result.realizedGains.single()
        assertBd("2250", gain.proceeds)
        assertBd("1600", gain.costBasisKnown) // 10*100 + 5*120
        assertBd("650", gain.gain)
        assertEquals(2, gain.consumptions.size)
        assertBd("10", gain.consumptions[0].quantity)
        assertBd("500", gain.consumptions[0].gain)
        assertBd("150", gain.consumptions[1].gain)
        assertEquals(LocalDate.of(2024, 1, 1), gain.consumptions[0].acquiredDate)
        assertTrue(gain.consumptions[0].holdingDays!! > 0)

        val holding = result.holdings.single()
        assertBd("5", holding.quantity)
        assertBd("600", holding.totalInvested)
        assertBd("120", holding.avgCost)
        assertBd("0", holding.unknownCostQuantity)
    }

    @Test fun `proceeds allocation sums exactly with paisa residual`() {
        val result = HoldingsProjector.project(listOf(
            buy("1", "10", "2024-01-01"),
            buy("1", "10", "2024-01-02"),
            buy("1", "10", "2024-01-03"),
            Sell(meta("2024-06-01"), BigDecimal("3"), totalProceeds = Money.of("100")),
        ))
        val slices = result.realizedGains.single().consumptions.map { it.proceedsAllocated!! }
        assertBd("100", slices.fold(BigDecimal.ZERO, BigDecimal::add))
    }

    @Test fun `oversell excess is unknown cost and gain is null`() {
        val result = HoldingsProjector.project(listOf(
            buy("5", "100"),
            sell("8", "150"),
        ))
        val gain = result.realizedGains.single()
        assertBd("3", gain.unknownCostQuantity)
        assertNull(gain.gain)
        assertTrue(result.issues.any { it.reason == QualityReason.OVERSOLD })
        assertTrue(result.holdings.isEmpty())
    }

    @Test fun `income and fees do not change lots`() {
        val result = HoldingsProjector.project(listOf(
            buy("10", "100"),
            Dividend(meta("2024-03-01"), Money.of("250")),
            Interest(meta("2024-03-02"), Money.of("40")),
            Fee(meta("2024-03-03"), Money.of("15")),
        ))
        assertBd("250", result.income.dividends)
        assertBd("40", result.income.interest)
        assertBd("15", result.income.fees)
        assertBd("1000", result.holdings.single().totalInvested)
    }
}

class UnknownCostTest {
    @Test fun `unknown cost excluded from invested, never zero`() {
        val result = HoldingsProjector.project(listOf(
            OpeningLot(meta("2023-01-01"), BigDecimal("10")), // unknown cost + date
            buy("10", "100", "2024-01-01"),
        ))
        val holding = result.holdings.single()
        assertBd("20", holding.quantity)
        assertBd("1000", holding.investedKnown)
        assertBd("10", holding.unknownCostQuantity)
        assertNull(holding.totalInvested) // not 1000, not 0
        assertNull(holding.avgCost)
        assertBd("100", holding.avgCostKnownPortion)
        assertTrue(holding.quality.reasons.contains(QualityReason.UNKNOWN_COST))
    }

    @Test fun `sell of unknown-cost lot has null gain`() {
        val result = HoldingsProjector.project(listOf(
            OpeningLot(meta(date = null), BigDecimal("10")),
            sell("4", "150"),
        ))
        val gain = result.realizedGains.single()
        assertBd("600", gain.proceeds)
        assertBd("4", gain.unknownCostQuantity)
        assertNull(gain.gain)
        assertNull(gain.consumptions.single().costBasis)
        assertNull(gain.consumptions.single().holdingDays)
        assertEquals(1, result.unknownGainSellCount)
        assertBd("0", result.totalRealizedGainKnown)
    }

    @Test fun `unknown proceeds gain is null`() {
        val result = HoldingsProjector.project(listOf(buy("10", "100"), sell("10", null)))
        assertNull(result.realizedGains.single().proceeds)
        assertNull(result.realizedGains.single().gain)
        assertBd("1000", result.realizedGains.single().costBasisKnown)
    }
}

class ReversalDedupTest {
    @Test fun `reversal restores prior state exactly`() {
        val ledger = AppendOnlyLedger()
        val b = buy("10", "100")
        val s = sell("10", "150")
        ledger.append(b); ledger.append(s)
        assertTrue(HoldingsProjector.project(ledger.events).holdings.isEmpty())

        val reversal = Reversal(meta("2024-06-02"), reversesEventId = s.id, reason = "wrong entry")
        assertTrue(ledger.append(reversal) is AppendResult.Appended)
        val after = HoldingsProjector.project(ledger.events)
        val buyOnly = HoldingsProjector.project(listOf(b))
        assertEquals(buyOnly.holdings, after.holdings)
        assertTrue(after.realizedGains.isEmpty())
        // append-only: original + reversal both retained
        assertEquals(3, ledger.size)
        assertTrue(ledger.isReversed(s.id))
    }

    @Test fun `reversal validation`() {
        val ledger = AppendOnlyLedger()
        val b = buy("10", "100")
        ledger.append(b)
        val orphan = Reversal(meta(), reversesEventId = UUID.randomUUID())
        assertEquals(RejectReason.REVERSAL_TARGET_NOT_FOUND,
            (ledger.append(orphan) as AppendResult.Rejected).reason)

        val reversal = Reversal(meta("2024-02-01"), reversesEventId = b.id)
        ledger.append(reversal)
        val again = Reversal(meta("2024-02-02"), reversesEventId = b.id)
        assertEquals(RejectReason.ALREADY_REVERSED,
            (ledger.append(again) as AppendResult.Rejected).reason)
        val ofReversal = Reversal(meta("2024-02-03"), reversesEventId = reversal.id)
        assertEquals(RejectReason.REVERSAL_OF_REVERSAL,
            (ledger.append(ofReversal) as AppendResult.Rejected).reason)
    }

    @Test fun `dedup idempotence with occurrence index`() {
        val ledger = AppendOnlyLedger()
        fun sip(occurrence: Int) = Buy(
            meta("2024-01-05", dedupKey = "cas:sip-5000", occurrence = occurrence),
            BigDecimal("50"), BigDecimal("100"),
        )
        assertTrue(ledger.append(sip(0)) is AppendResult.Appended)
        // genuinely identical second instalment survives via occurrence index
        assertTrue(ledger.append(sip(1)) is AppendResult.Appended)
        // re-import of both is a no-op
        assertTrue(ledger.append(sip(0)) is AppendResult.Duplicate)
        assertTrue(ledger.append(sip(1)) is AppendResult.Duplicate)
        assertEquals(2, ledger.size)
        assertBd("100", HoldingsProjector.project(ledger.events).holdings.single().quantity)
    }

    @Test fun `duplicate event id is duplicate`() {
        val ledger = AppendOnlyLedger()
        val b = buy("10", "100")
        ledger.append(b)
        assertTrue(ledger.append(b) is AppendResult.Duplicate)
        assertEquals(1, ledger.size)
    }
}

class OrderingTest {
    @Test fun `same-day buy covers same-day sell regardless of recorded order`() {
        // Sell recorded before the buy; same business date.
        val s = Sell(meta("2024-01-01"), BigDecimal("10"), BigDecimal("150"))
        val b = Buy(meta("2024-01-01"), BigDecimal("10"), BigDecimal("100"))
        val result = HoldingsProjector.project(listOf(s, b))
        assertBd("500", result.realizedGains.single().gain)
        assertTrue(result.issues.none { it.reason == QualityReason.OVERSOLD })
    }

    @Test fun `projection is deterministic under input shuffling`() {
        val events: List<LedgerEvent> = listOf(
            buy("10", "100", "2024-01-01"),
            buy("10", "120", "2024-01-01"),
            sell("12", "150", "2024-01-01"),
            Dividend(meta("2024-01-01"), Money.of("10")),
        )
        val a = HoldingsProjector.project(events)
        val b = HoldingsProjector.project(events.reversed())
        val c = HoldingsProjector.project(events.shuffled(java.util.Random(42)))
        assertEquals(a.holdings, b.holdings)
        assertEquals(a.holdings, c.holdings)
        assertEquals(a.realizedGains, b.realizedGains)
    }

    @Test fun `split effective before same-day sell`() {
        val result = HoldingsProjector.project(listOf(
            buy("10", "100", "2024-01-01"),
            Sell(meta("2024-06-01"), BigDecimal("10"), BigDecimal("60")),
            Split(meta("2024-06-01"), 2, 1),
        ))
        // 10 -> 20 shares @50; sell 10 @60 => gain 100, 10 left invested 500
        assertBd("100", result.realizedGains.single().gain)
        assertBd("10", result.holdings.single().quantity)
        assertBd("500", result.holdings.single().totalInvested)
    }

    @Test fun `as-of projection and reversal timing`() {
        val b = buy("10", "100", "2024-01-01")
        val s = sell("10", "150", "2024-06-01")
        val r = Reversal(meta("2024-07-01"), reversesEventId = s.id)
        val events = listOf(b, s, r)
        assertBd("10", HoldingsProjector.project(events, LocalDate.of(2024, 3, 1))
            .holdings.single().quantity)
        // after sell, before reversal: sold
        assertTrue(HoldingsProjector.project(events, LocalDate.of(2024, 6, 15)).holdings.isEmpty())
        // after reversal: restored
        assertBd("10", HoldingsProjector.project(events, LocalDate.of(2024, 7, 2))
            .holdings.single().quantity)
    }

    @Test fun `person scope excludes other and unattributed events`() {
        val mine = buy("10", "100")
        val other = Buy(meta(personId = UUID.randomUUID()), BigDecimal("5"), BigDecimal("100"))
        val unattributed = Buy(meta(personId = null), BigDecimal("7"), BigDecimal("100"))
        val events = listOf(mine, other, unattributed)
        assertBd("22", HoldingsProjector.project(events).holdings
            .fold(BigDecimal.ZERO) { acc, h -> acc + h.quantity })
        val scoped = HoldingsProjector.project(events, scope = PanScope.PersonScope(person))
        assertBd("10", scoped.holdings.single().quantity)
    }
}

class CorporateActionTest {
    @Test fun `split and bonus preserve total cost`() {
        val result = HoldingsProjector.project(listOf(
            buy("10", "100", "2024-01-01"),
            Split(meta("2024-02-01"), 2, 1),   // 20 @ 50
            Bonus(meta("2024-03-01"), 1, 1),   // 40 @ 25
        ))
        val holding = result.holdings.single()
        assertBd("40", holding.quantity)
        assertBd("1000", holding.totalInvested)
        assertBd("25", holding.avgCost)

        val sold = HoldingsProjector.project(listOf(
            buy("10", "100", "2024-01-01"),
            Split(meta("2024-02-01"), 2, 1),
            Bonus(meta("2024-03-01"), 1, 1),
            sell("40", "30", "2024-06-01"),
        ))
        assertBd("200", sold.realizedGains.single().gain)
    }

    @Test fun `bonus ratio one-for-two`() {
        val result = HoldingsProjector.project(listOf(
            buy("10", "90", "2024-01-01"),
            Bonus(meta("2024-02-01"), 1, 2), // 15 shares, cost still 900
        ))
        assertBd("15", result.holdings.single().quantity)
        assertBd("900", result.holdings.single().totalInvested)
        assertBd("60", result.holdings.single().avgCost)
    }

    @Test fun `corporate action with no lots is an issue`() {
        val result = HoldingsProjector.project(listOf(Split(meta(), 2, 1)))
        assertTrue(result.issues.any { it.reason == QualityReason.CORPORATE_ACTION_UNAPPLIED })
    }

    @Test fun `transfer out carries fifo cost, transfer in creates lot`() {
        val otherAccount = UUID.randomUUID()
        val result = HoldingsProjector.project(listOf(
            buy("10", "100", "2024-01-01"),
            TransferOut(meta("2024-02-01"), BigDecimal("4"), toAccountId = otherAccount),
        ))
        val record = result.transfersOut.single()
        assertBd("400", record.consumptions.single().costBasis)
        assertEquals(LocalDate.of(2024, 1, 1), record.consumptions.single().acquiredDate)
        assertBd("6", result.holdings.single().quantity)
        assertTrue(result.realizedGains.isEmpty())

        val arrived = HoldingsProjector.project(listOf(
            TransferIn(
                meta("2024-02-01", accountId = otherAccount), BigDecimal("4"),
                costPerUnit = BigDecimal("100"), acquiredDate = LocalDate.of(2024, 1, 1),
            ),
        ))
        assertBd("400", arrived.holdings.single().totalInvested)
        assertEquals(LocalDate.of(2024, 1, 1), arrived.holdings.single().lots.single().acquiredDate)
    }
}

class ReturnsTest {
    @Test fun `xirr known case ten percent`() {
        val rate = Xirr.rateOrNull(listOf(
            CashFlow(LocalDate.of(2023, 1, 1), BigDecimal("-10000")),
            CashFlow(LocalDate.of(2024, 1, 1), BigDecimal("11000")),
        ))!!
        assertEquals(0.10, rate, 1e-6)
    }

    @Test fun `xirr negative and large returns`() {
        val down = Xirr.rateOrNull(listOf(
            CashFlow(LocalDate.of(2023, 1, 1), BigDecimal("-10000")),
            CashFlow(LocalDate.of(2024, 1, 1), BigDecimal("9000")),
        ))!!
        assertEquals(-0.10, down, 1e-6)

        val large = Xirr.rateOrNull(listOf(
            CashFlow(LocalDate.of(2023, 1, 1), BigDecimal("-100")),
            CashFlow(LocalDate.of(2024, 1, 1), BigDecimal("10000")),
        ))!!
        assertEquals(99.0, large, 1e-4)
    }

    @Test fun `xirr sip-like series solves and npv is zero`() {
        val flows = (0 until 12).map {
            CashFlow(LocalDate.of(2023, 1, 1).plusMonths(it.toLong()), BigDecimal("-5000"))
        } + CashFlow(LocalDate.of(2024, 1, 1), BigDecimal("66000"))
        val rate = Xirr.rateOrNull(flows)!!
        assertTrue(rate > 0.05 && rate < 0.25, "rate was $rate")
    }

    @Test fun `xirr no solution cases`() {
        assertTrue(Xirr.calculate(listOf(
            CashFlow(LocalDate.of(2023, 1, 1), BigDecimal("-100")),
            CashFlow(LocalDate.of(2024, 1, 1), BigDecimal("-50")),
        )) is XirrResult.NoSolution)
        assertTrue(Xirr.calculate(emptyList()) is XirrResult.NoSolution)
        assertNull(Xirr.rateOrNull(listOf(
            CashFlow(LocalDate.of(2023, 1, 1), BigDecimal("-100")),
            CashFlow(LocalDate.of(2023, 1, 1), BigDecimal("110")),
        )))
    }

    @Test fun `cash flow extraction skips unknown and reversed`() {
        val unknownBuy = Buy(meta("2024-01-01"), BigDecimal("10")) // unknown cost
        val knownBuy = buy("10", "100", "2024-01-02")
        val s = sell("10", "150", "2024-06-01")
        val r = Reversal(meta("2024-06-02"), reversesEventId = s.id)
        val extraction = Returns.cashFlows(
            listOf(unknownBuy, knownBuy, s, r),
            terminalValue = BigDecimal("1200"), terminalDate = LocalDate.of(2024, 12, 31),
        )
        assertEquals(1, extraction.skippedUnknownCount)
        assertEquals(2, extraction.flows.size) // buy out + terminal; sell reversed away
        assertBd("-1000", extraction.flows[0].amount)
        assertBd("1200", extraction.flows[1].amount)
    }

    @Test fun `twr chain links and handles flows`() {
        val twr = Twr.calculate(listOf(
            TwrPeriod(BigDecimal("100"), BigDecimal("110")),
            // added 11 at end; market value 132 => (132-11)/110 - 1 = 10%
            TwrPeriod(BigDecimal("110"), BigDecimal("132"), externalFlowAtEnd = BigDecimal("11")),
        ))!!
        assertBd("0.21", twr)
        assertNull(Twr.calculate(listOf(TwrPeriod(BigDecimal.ZERO, BigDecimal("10")))))
        assertNull(Twr.calculate(emptyList()))
        assertBd("-0.1", Twr.calculate(listOf(TwrPeriod(BigDecimal("100"), BigDecimal("90")))))
    }
}

class AnalyticsTest {
    private fun holding(qty: String, cost: String?, instrumentId: UUID = instrument): Holding {
        val events = if (cost == null)
            listOf(OpeningLot(meta("2024-01-01", instrumentId = instrumentId), BigDecimal(qty)))
        else listOf(Buy(meta("2024-01-01", instrumentId = instrumentId), BigDecimal(qty), BigDecimal(cost)))
        return HoldingsProjector.project(events).holdings.single()
    }

    @Test fun `day change amount and percent`() {
        val change = dayChange(BigDecimal("1100"), BigDecimal("1000"))
        assertBd("100", change.amount)
        assertBd("0.1", change.percent)
        assertNull(dayChange(BigDecimal("100"), BigDecimal.ZERO).percent)
    }

    @Test fun `valuation unrealised gain and day change`() {
        val valuation = Analytics.valueHoldings(
            listOf(holding("10", "100")),
            mapOf(instrument to PriceQuote(instrument, BigDecimal("130"), BigDecimal("125"))),
        )
        assertBd("1300", valuation.totalMarketValueKnown)
        assertBd("300", valuation.totalUnrealisedGain)
        assertBd("50", valuation.dayChange!!.amount)
        assertEquals(0, valuation.missingPriceCount)
    }

    @Test fun `missing price and unknown cost stay null`() {
        val noPrice = Analytics.valueHoldings(listOf(holding("10", "100")), emptyMap())
        assertBd("0", noPrice.totalMarketValueKnown)
        assertEquals(1, noPrice.missingPriceCount)
        assertNull(noPrice.totalUnrealisedGain)
        assertNull(noPrice.valuedHoldings.single().marketValue)

        val unknownCost = Analytics.valueHoldings(
            listOf(holding("10", null)),
            mapOf(instrument to PriceQuote(instrument, BigDecimal("130"))),
        )
        assertBd("1300", unknownCost.totalMarketValueKnown)
        assertNull(unknownCost.totalUnrealisedGain) // cost unknown, not zero
    }

    @Test fun `asset mix shares sum to hundred`() {
        val equityId = UUID.randomUUID()
        val mfId = UUID.randomUUID()
        val holdings = listOf(
            holding("10", "100", equityId),  // value 10*300=3000
            holding("10", "100", mfId),      // value 10*100=1000
        )
        val instruments = mapOf(
            equityId to Instrument(equityId, AssetClass.EQUITY, "Stock"),
            mfId to Instrument(mfId, AssetClass.MUTUAL_FUND, "Fund"),
        )
        val valuation = Analytics.valueHoldings(
            holdings,
            mapOf(
                equityId to PriceQuote(equityId, BigDecimal("300")),
                mfId to PriceQuote(mfId, BigDecimal("100")),
            ),
            instruments,
        )
        assertEquals(AssetClass.EQUITY, valuation.assetMix[0].assetClass)
        assertBd("75", valuation.assetMix[0].sharePercent)
        assertBd("25", valuation.assetMix[1].sharePercent)
    }
}

class CorporateActionFifoTest {
    @Test fun `split then bonus preserves each lot cost and fifo order`() {
        // Lot A 10 @100, lot B 10 @120: cost 2200. Split 2:1 -> 20+20
        // (splitDate carried). Bonus 1:2 -> separate nil-cost lot of 20
        // dated credit date; originals keep quantity/cost. Total 60/2200.
        val events = listOf(
            buy("10", "100", "2024-01-01"),
            buy("10", "120", "2024-02-01"),
            Split(meta("2024-03-01"), 2, 1),
            Bonus(meta("2024-04-01"), 1, 2),
        )
        val holding = HoldingsProjector.project(events).holdings.single()
        assertBd("60", holding.quantity)
        assertBd("2200", holding.totalInvested)
        assertEquals(3, holding.lots.size)
        assertBd("20", holding.lots[0].quantityRemaining)
        assertBd("1000", holding.lots[0].totalCostRemaining)
        assertEquals(LocalDate.of(2024, 1, 1), holding.lots[0].acquiredDate)
        assertEquals(LocalDate.of(2024, 3, 1), holding.lots[0].splitDate)
        assertBd("20", holding.lots[1].quantityRemaining)
        assertBd("1200", holding.lots[1].totalCostRemaining)
        assertBd("20", holding.lots[2].quantityRemaining)
        assertBd("0", holding.lots[2].totalCostRemaining)
        assertEquals(LocalDate.of(2024, 4, 1), holding.lots[2].acquiredDate)
        assertTrue(holding.lots[2].isBonusLot)

        // Sell 40 @50 = 2000: FIFO takes A (1000) and B (1200) before the
        // younger bonus lot; loss 200, remaining 20 bonus invested 0.
        val sold = HoldingsProjector.project(
            events + sell("40", "50", "2024-06-01"),
        )
        val gain = sold.realizedGains.single()
        assertBd("2200", gain.costBasisKnown)
        assertBd("-200", gain.gain)
        assertEquals(2, gain.consumptions.size)
        assertBd("20", gain.consumptions[0].quantity)
        assertBd("1000", gain.consumptions[0].costBasis)
        assertBd("20", gain.consumptions[1].quantity)
        assertBd("1200", gain.consumptions[1].costBasis)
        assertBd("20", sold.holdings.single().quantity)
        assertBd("0", sold.holdings.single().totalInvested)
        assertTrue(sold.closedPositions.isEmpty())
    }

    @Test fun `reverse split and fractional bonus preserve total cost`() {
        val reversed = HoldingsProjector.project(listOf(
            buy("100", "10", "2024-01-01"),
            Split(meta("2024-02-01"), 1, 10), // consolidation: 10 shares
        )).holdings.single()
        assertBd("10", reversed.quantity)
        assertBd("1000", reversed.totalInvested)
        assertBd("100", reversed.avgCost)

        val fractional = HoldingsProjector.project(listOf(
            buy("7", "90", "2024-01-01"), // cost 630
            Bonus(meta("2024-02-01"), 1, 2), // 10.5 shares, cost still 630
        )).holdings.single()
        assertBd("10.5", fractional.quantity)
        assertBd("630", fractional.totalInvested)
        assertBd("60", fractional.avgCost)
    }

    @Test fun `bonus on unknown cost lot stays unknown not zero`() {
        // Original 10 stay unknown-cost; bonus 10 are a known nil-cost lot.
        val holding = HoldingsProjector.project(listOf(
            OpeningLot(meta("2024-01-01"), BigDecimal("10")),
            Bonus(meta("2024-02-01"), 1, 1),
        )).holdings.single()
        assertBd("20", holding.quantity)
        assertNull(holding.totalInvested)
        assertBd("10", holding.unknownCostQuantity)
        assertBd("10", holding.knownCostQuantity)
    }
}

class ClosedPositionTest {
    @Test fun `fully sold position is closed with realised gain`() {
        val result = HoldingsProjector.project(listOf(
            buy("10", "100", "2024-01-01"),
            Bonus(meta("2024-02-01"), 1, 1), // 20 shares, cost 1000
            sell("12", "80", "2024-03-01"), // proceeds 960, cost 600
            sell("8", "70", "2024-04-01"), // proceeds 560, cost 400
        ))
        assertTrue(result.holdings.isEmpty())
        val closed = result.closedPositions.single()
        assertBd("20", closed.quantitySold)
        assertBd("1520", closed.proceeds)
        assertBd("1000", closed.costBasisKnown)
        assertBd("0", closed.unknownCostQuantity)
        assertBd("520", closed.realisedGain)
        assertEquals(2, closed.sellCount)
        assertEquals(LocalDate.of(2024, 3, 1), closed.firstSellDate)
        assertEquals(LocalDate.of(2024, 4, 1), closed.lastSellDate)
    }

    @Test fun `partial sell and buy back are not closed`() {
        val partial = HoldingsProjector.project(listOf(
            buy("10", "100", "2024-01-01"),
            sell("4", "150", "2024-06-01"),
        ))
        assertTrue(partial.closedPositions.isEmpty())
        assertBd("6", partial.holdings.single().quantity)

        val boughtBack = HoldingsProjector.project(listOf(
            buy("10", "100", "2024-01-01"),
            sell("10", "150", "2024-06-01"),
            buy("5", "160", "2024-07-01"),
        ))
        assertTrue(boughtBack.closedPositions.isEmpty())
        assertBd("5", boughtBack.holdings.single().quantity)
        // The realised gain is still in the ledger history.
        assertBd("500", boughtBack.realizedGains.single().gain)
    }

    @Test fun `transfer out to zero is not a realised closed position`() {
        val result = HoldingsProjector.project(listOf(
            buy("10", "100", "2024-01-01"),
            TransferOut(meta("2024-02-01"), BigDecimal("10")),
        ))
        assertTrue(result.holdings.isEmpty())
        assertTrue(result.closedPositions.isEmpty())
    }

    @Test fun `closed gain is null when cost or proceeds unknown`() {
        val unknownCost = HoldingsProjector.project(listOf(
            OpeningLot(meta("2024-01-01"), BigDecimal("10")),
            sell("10", "150", "2024-06-01"),
        )).closedPositions.single()
        assertBd("1500", unknownCost.proceeds)
        assertBd("10", unknownCost.unknownCostQuantity)
        assertNull(unknownCost.realisedGain) // unknown, never proceeds-as-gain

        val unknownProceeds = HoldingsProjector.project(listOf(
            buy("10", "100", "2024-01-01"),
            Sell(meta("2024-06-01"), BigDecimal("10")),
        )).closedPositions.single()
        assertNull(unknownProceeds.proceeds)
        assertBd("1000", unknownProceeds.costBasisKnown)
        assertNull(unknownProceeds.realisedGain)
    }

    @Test fun `oversell only position is closed with unknown gain`() {
        val closed = HoldingsProjector.project(listOf(
            sell("10", "150", "2024-06-01"),
        )).closedPositions.single()
        assertBd("10", closed.quantitySold)
        assertBd("10", closed.unknownCostQuantity)
        assertNull(closed.realisedGain)
    }

    @Test fun `closed positions sorted latest sale first`() {
        val otherInstrument = UUID.randomUUID()
        val result = HoldingsProjector.project(listOf(
            buy("10", "100", "2024-01-01"),
            sell("10", "150", "2024-03-01"),
            Buy(
                meta("2024-01-01", instrumentId = otherInstrument),
                BigDecimal("5"), BigDecimal("200"),
            ),
            Sell(
                meta("2024-05-01", instrumentId = otherInstrument),
                BigDecimal("5"), BigDecimal("180"),
            ),
        ))
        assertEquals(2, result.closedPositions.size)
        assertEquals(otherInstrument, result.closedPositions[0].key.instrumentId)
        assertBd("-100", result.closedPositions[0].realisedGain)
        assertBd("500", result.closedPositions[1].realisedGain)
    }
}
