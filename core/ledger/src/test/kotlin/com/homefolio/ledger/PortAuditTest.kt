package com.homefolio.ledger

import com.homefolio.model.AssetClass
import com.homefolio.model.Bonus
import com.homefolio.model.Buy
import com.homefolio.model.Dividend
import com.homefolio.model.EventMeta
import com.homefolio.model.Instrument
import com.homefolio.model.Interest
import com.homefolio.model.LedgerEvent
import com.homefolio.model.Money
import com.homefolio.model.OpeningLot
import com.homefolio.model.PanScope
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

/**
 * Stream A port audit: Chavanni family-gift / returns left-out /
 * overview / income rules mirrored as Homefolio core cases
 * (tests/tax/test_family_gift_matching.py, analytics/{returns,
 * overview,income,family_gifts}.py read as spec).
 */
class PortAuditTest {

    private val alice = UUID.randomUUID()
    private val bob = UUID.randomUUID()
    private val aliceAccount = UUID.randomUUID()
    private val bobAccount = UUID.randomUUID()
    private val aliceAccount2 = UUID.randomUUID()
    private val fund = UUID.randomUUID()
    private val otherFund = UUID.randomUUID()
    private var seq = 0L

    private fun meta(
        date: String?,
        accountId: UUID = aliceAccount,
        personId: UUID? = alice,
        instrumentId: UUID = fund,
    ) = EventMeta(
        accountId = accountId,
        instrumentId = instrumentId,
        personId = personId,
        businessDate = date?.let { LocalDate.parse(it) },
        recordedAt = Instant.ofEpochSecond(1_700_000_000 + seq++),
    )

    private fun buy(qty: String, price: String, date: String) =
        Buy(meta(date), BigDecimal(qty), BigDecimal(price))

    private fun giftOut(qty: String, date: String) =
        TransferOut(meta(date), BigDecimal(qty))

    private fun giftIn(qty: String, date: String, cost: String? = null, acquired: String? = null) =
        TransferIn(
            meta(date, bobAccount, bob), BigDecimal(qty),
            totalCost = cost?.let { Money.of(it) },
            acquiredDate = acquired?.let { LocalDate.parse(it) },
        )

    private fun assertBd(expected: String, actual: BigDecimal?) {
        assertTrue(
            actual != null && BigDecimal(expected).compareTo(actual) == 0,
            "expected $expected but was $actual",
        )
    }

    // ------------------------------------------------------ family gifts

    @Test
    fun `gift and return same day are inside family`() {
        val out = giftOut("10", "2024-05-01")
        val into = giftIn("10", "2024-05-01")
        val match = FamilyGifts.match(listOf(out, into))
        assertBd("10", match.insideUnitsOf(out.id))
        assertBd("10", match.insideUnitsOf(into.id))
        assertTrue(match.unclearEventIds.isEmpty())
        // No family cash flow for the pair.
        val extraction = Returns.cashFlows(
            listOf(buy("10", "100", "2023-01-01"), out, into),
            terminalValue = BigDecimal("1200"),
            terminalDate = LocalDate.parse("2024-12-31"),
        )
        assertEquals(0, extraction.skippedUnknownCount)
        assertEquals(2, extraction.flows.size) // buy + terminal only
    }

    @Test
    fun `split between debit and credit compares adjusted units`() {
        val out = giftOut("10", "2024-05-01")
        val split = Split(meta("2024-05-03"), 2, 1)
        val into = giftIn("20", "2024-05-05")
        val match = FamilyGifts.match(listOf(out, split, into))
        assertTrue(match.isFullyInside(out))
        assertTrue(match.isFullyInside(into))
    }

    @Test
    fun `bonus between debit and credit uses adjusted units`() {
        val out = giftOut("10", "2024-05-01")
        val bonus = Bonus(meta("2024-05-03"), 1, 1)
        val into = giftIn("20", "2024-05-05")
        val match = FamilyGifts.match(listOf(out, bonus, into))
        assertTrue(match.isFullyInside(out))
        assertTrue(match.isFullyInside(into))
    }

    @Test
    fun `equal units pair first even with nearby outsider leg`() {
        // Alice gives 10 to Bob; Bob also receives 7 from an outsider
        // (no matching debit). The equal pair resolves, the 7 is external.
        val out = giftOut("10", "2024-05-01")
        val into = giftIn("10", "2024-05-02")
        val outsider = giftIn("7", "2024-05-02")
        val match = FamilyGifts.match(listOf(out, into, outsider))
        assertTrue(match.isFullyInside(out))
        assertTrue(match.isFullyInside(into))
        assertBd("0", match.insideUnitsOf(outsider.id))
        assertTrue(outsider.id !in match.unclearEventIds)
    }

    @Test
    fun `one gave more than arrived is a partial gift`() {
        val out = giftOut("10", "2024-05-01")
        val into = giftIn("6", "2024-05-02", cost = "600", acquired = "2023-01-01")
        val match = FamilyGifts.match(listOf(out, into))
        assertBd("6", match.insideUnitsOf(out.id))
        assertTrue(match.isFullyInside(into))
        // The 4 units that left the family are unvalued: instrument left out.
        val extraction = Returns.cashFlows(listOf(out, into))
        assertEquals(
            setOf(ReturnLeftOutReason.UNVALUED_TRANSFER_OUT),
            extraction.leftOutReasons[fund],
        )
    }

    @Test
    fun `ambiguous gift legs are unclear and left out, never guessed`() {
        // Two debits of 10, one credit of 10, all in window: either
        // debit could be the gift, so no pair is unique.
        val outA = giftOut("10", "2024-05-01")
        val outB = TransferOut(meta("2024-05-01", bobAccount, bob), BigDecimal("10"))
        val into = TransferIn(
            meta("2024-05-02", aliceAccount2, alice), BigDecimal("10"),
        )
        val match = FamilyGifts.match(listOf(outA, outB, into))
        assertTrue(match.unclearEventIds.isNotEmpty())
        assertEquals(setOf(fund), match.ambiguousInstrumentIds)
    }

    @Test
    fun `own transfer credits within three days, not four`() {
        val out = TransferOut(meta("2024-05-01"), BigDecimal("10"))
        val into3 = TransferIn(
            meta("2024-05-04", aliceAccount2, alice), BigDecimal("10"),
        )
        assertTrue(FamilyGifts.match(listOf(out, into3)).isFullyInside(out))
        val into4 = TransferIn(
            meta("2024-05-05", aliceAccount2, alice), BigDecimal("10"),
        )
        val match = FamilyGifts.match(listOf(out, into4))
        assertBd("0", match.insideUnitsOf(out.id))
        // Unmatched own-account debit is an unvalued disposal for XIRR.
        val extraction = Returns.cashFlows(listOf(out, into4))
        assertTrue(fund in extraction.skippedInstrumentIds)
    }

    @Test
    fun `explicit account link pairs without person attribution`() {
        val out = TransferOut(
            meta("2024-05-01", aliceAccount, null), BigDecimal("10"),
            toAccountId = bobAccount,
        )
        val into = TransferIn(meta("2024-05-10", bobAccount, null), BigDecimal("10"))
        assertTrue(FamilyGifts.match(listOf(out, into)).isFullyInside(out))
    }

    @Test
    fun `gift outside amount is paisa exact`() {
        // Inside part rounded half-up, outside is the remainder.
        assertBd("33.33", FamilyGifts.outsideAmount(BigDecimal("100"), BigDecimal("2"), BigDecimal("3")))
        assertBd("0", FamilyGifts.outsideAmount(BigDecimal("100"), BigDecimal("3"), BigDecimal("3")))
        assertBd("100", FamilyGifts.outsideAmount(BigDecimal("100"), BigDecimal.ZERO, BigDecimal("3")))
    }

    // --------------------------------------------------- returns left-out

    @Test
    fun `external gift in with known cost and acquisition date counts as money in`() {
        val into = giftIn("10", "2024-05-01", cost = "1000", acquired = "2023-01-01")
        val extraction = Returns.cashFlows(
            listOf(into),
            terminalValue = BigDecimal("1200"),
            terminalDate = LocalDate.parse("2024-12-31"),
        )
        assertEquals(0, extraction.skippedUnknownCount)
        assertBd("-1000", extraction.flows.first().amount)
        assertEquals(LocalDate.parse("2023-01-01"), extraction.flows.first().date)
    }

    @Test
    fun `transfer credit without original date is left out, not dated at transfer`() {
        val into = giftIn("10", "2024-05-01", cost = "1000", acquired = null)
        val extraction = Returns.cashFlows(listOf(into))
        assertEquals(1, extraction.skippedUnknownCount)
        assertEquals(
            setOf(ReturnLeftOutReason.UNKNOWN_COST_OR_DATE),
            extraction.leftOutReasons[fund],
        )
        assertTrue(extraction.flows.isEmpty())
    }

    @Test
    fun `opening lot snapshot date is not a purchase date`() {
        val opening = OpeningLot(
            meta("2024-06-01"), BigDecimal("10"),
            costPerUnit = BigDecimal("100"), acquiredDate = null,
        )
        val extraction = Returns.cashFlows(listOf(opening))
        assertEquals(1, extraction.skippedUnknownCount)
        assertTrue(extraction.flows.isEmpty())
        // With the purchase date entered it counts, at that date.
        val known = OpeningLot(
            meta("2024-06-01"), BigDecimal("10"),
            costPerUnit = BigDecimal("100"),
            acquiredDate = LocalDate.parse("2022-01-01"),
        )
        val knownExtraction = Returns.cashFlows(listOf(known))
        assertBd("-1000", knownExtraction.flows.single().amount)
        assertEquals(LocalDate.parse("2022-01-01"), knownExtraction.flows.single().date)
    }

    @Test
    fun `non INR money is left out of returns and projection, never read as rupees`() {
        val usdBuy = Buy(
            meta("2024-01-01"), BigDecimal("10"),
            totalCost = Money.of("1000", "USD"),
        )
        val extraction = Returns.cashFlows(listOf(usdBuy))
        assertEquals(
            setOf(ReturnLeftOutReason.NON_INR_CURRENCY),
            extraction.leftOutReasons[fund],
        )
        val projection = HoldingsProjector.project(listOf(usdBuy))
        val holding = projection.holdings.single()
        assertBd("10", holding.quantity)
        assertNull(holding.totalInvested) // cost unknown in INR terms
        val usdDividend = Dividend(meta("2024-03-01"), Money.of("50", "USD"))
        val withIncome = HoldingsProjector.project(listOf(usdBuy, usdDividend))
        assertBd("0", withIncome.income.dividends)
        assertEquals(1, withIncome.income.nonInrEventCount)
    }

    // ------------------------------------------------------ undated asOf

    @Test
    fun `undated events count now but are not placed in history`() {
        val undatedBuy = Buy(meta(null), BigDecimal("10"), BigDecimal("100"))
        // Current holdings include it.
        assertBd(
            "10",
            HoldingsProjector.project(listOf(undatedBuy)).holdings.single().quantity,
        )
        // A historical as-of projection excludes it; undated opening lots stay.
        val historical = HoldingsProjector.project(
            listOf(undatedBuy),
            asOf = LocalDate.parse("2024-01-01"),
            undated = UndatedEventPolicy.EXCLUDE,
        )
        assertTrue(historical.holdings.isEmpty())
        val opening = OpeningLot(meta(null), BigDecimal("5"), costPerUnit = BigDecimal("100"))
        val withOpening = HoldingsProjector.project(
            listOf(opening),
            asOf = LocalDate.parse("2024-01-01"),
            undated = UndatedEventPolicy.EXCLUDE,
        )
        assertBd("5", withOpening.holdings.single().quantity)
    }

    @Test
    fun `value series counts undated holdings instead of backdating them`() {
        val events = listOf(
            buy("10", "100", "2024-01-10"),
            Buy(meta(null, instrumentId = otherFund), BigDecimal("5"), BigDecimal("50")),
        )
        val prices = listOf(
            DatedPrice(fund, LocalDate.parse("2024-02-01"), BigDecimal("120")),
            DatedPrice(otherFund, LocalDate.parse("2024-02-01"), BigDecimal("60")),
        )
        val series = PortfolioAnalytics.valueSeries(
            events, prices, PanScope.Family,
            LocalDate.parse("2024-01-01"), LocalDate.parse("2024-02-01"),
        )
        val last = series.last()
        assertBd("1200", last.knownValue) // undated fund not valued into history
        assertEquals(1, last.undatedHoldingCount)
    }

    @Test
    fun `twr excludes undated instrument and counts it`() {
        val events = listOf(
            buy("10", "100", "2023-01-01"),
            Buy(meta(null, instrumentId = otherFund), BigDecimal("5"), BigDecimal("50")),
        )
        val prices = listOf(
            DatedPrice(fund, LocalDate.parse("2023-01-01"), BigDecimal("100")),
            DatedPrice(fund, LocalDate.parse("2024-01-01"), BigDecimal("110")),
            DatedPrice(otherFund, LocalDate.parse("2024-01-01"), BigDecimal("60")),
        )
        val twr = PortfolioAnalytics.twr(
            events, prices, PanScope.Family,
            LocalDate.parse("2023-01-01"), LocalDate.parse("2024-01-01"),
        )
        assertEquals(1, twr.undatedExcludedCount)
        assertTrue(twr.rate != null)
        assertBd("0.1", twr.rate)
    }

    // ------------------------------------------- annualised TWR/benchmark

    @Test
    fun `twr annualises only at a year or more`() {
        val events = listOf(buy("10", "100", "2022-01-01"))
        val prices = listOf(
            DatedPrice(fund, LocalDate.parse("2022-01-01"), BigDecimal("100")),
            DatedPrice(fund, LocalDate.parse("2024-01-01"), BigDecimal("121")),
        )
        val twr = PortfolioAnalytics.twr(
            events, prices, PanScope.Family,
            LocalDate.parse("2022-01-01"), LocalDate.parse("2024-01-01"),
        )
        assertBd("0.21", twr.rate)
        assertTrue(twr.annualised)
        // sqrt(1.21) - 1 = 10% p.a. over two years.
        assertTrue(
            twr.annualisedRate != null &&
                (twr.annualisedRate - BigDecimal("0.1")).abs() < BigDecimal("0.001"),
            "annualised ${twr.annualisedRate}",
        )
        val short = PortfolioAnalytics.twr(
            events, prices, PanScope.Family,
            LocalDate.parse("2023-06-01"), LocalDate.parse("2024-01-01"),
        )
        assertTrue(!short.annualised)
        assertNull(short.annualisedRate)
    }

    @Test
    fun `benchmark annualises over its aligned span`() {
        val series = listOf(
            SeriesPoint(LocalDate.parse("2022-01-01"), BigDecimal("100")),
            SeriesPoint(LocalDate.parse("2024-01-01"), BigDecimal("121")),
        )
        val result = PortfolioAnalytics.benchmarkReturn(
            series, LocalDate.parse("2022-01-01"), LocalDate.parse("2024-01-01"),
        )
        assertBd("0.21", result.rate)
        assertTrue(result.annualised)
        assertTrue(
            result.annualisedRate != null &&
                (result.annualisedRate - BigDecimal("0.1")).abs() < BigDecimal("0.001"),
        )
    }

    @Test
    fun `transfer arrival is a market value flow, not a made up gain`() {
        // Transfer in on 2023-06-01, first stored price a month later:
        // TWR must not call the arrival a made-up gain or unavailable.
        val events = listOf(
            buy("10", "100", "2023-01-01"),
            TransferIn(meta("2023-06-01", bobAccount, bob), BigDecimal("10")),
        )
        val prices = listOf(
            DatedPrice(fund, LocalDate.parse("2023-01-01"), BigDecimal("100")),
            DatedPrice(fund, LocalDate.parse("2023-07-01"), BigDecimal("100")),
            DatedPrice(fund, LocalDate.parse("2024-01-01"), BigDecimal("110")),
        )
        val twr = PortfolioAnalytics.twr(
            events, prices, PanScope.Family,
            LocalDate.parse("2023-01-01"), LocalDate.parse("2024-01-01"),
        )
        assertTrue(twr.rate != null, "unavailable: ${twr.unavailableReason}")
        assertBd("0.1", twr.rate)
    }

    @Test
    fun `carried price adjusts across a split ex date`() {
        val events = listOf(
            buy("10", "200", "2023-01-01"),
            Split(meta("2023-06-01"), 2, 1),
        )
        val prices = listOf(
            DatedPrice(fund, LocalDate.parse("2023-01-01"), BigDecimal("200")),
        )
        val series = PortfolioAnalytics.valueSeries(
            events, prices, PanScope.Family,
            LocalDate.parse("2023-01-01"), LocalDate.parse("2023-12-01"),
        )
        // 20 post-split units x adjusted 100, never 20 x stale 200.
        assertBd("2000", series.last().knownValue)
    }

    // ------------------------------------------------------------ overview

    private fun valuationOf(events: List<LedgerEvent>, prices: Map<UUID, PriceQuote>): PortfolioValuation {
        val projection = HoldingsProjector.project(events)
        return Analytics.valueHoldings(projection.holdings, prices)
    }

    @Test
    fun `portfolio totals leave unpriced and unknown cost out of invested`() {
        val known = buy("10", "100", "2023-01-01")
        val unknownCost = OpeningLot(
            meta("2023-01-01", instrumentId = otherFund), BigDecimal("5"),
            costPerUnit = null, acquiredDate = LocalDate.parse("2022-01-01"),
        )
        val valuation = valuationOf(
            listOf(known, unknownCost),
            mapOf(
                fund to PriceQuote(fund, BigDecimal("120")),
                otherFund to PriceQuote(otherFund, BigDecimal("60")),
            ),
        )
        val totals = Overview.portfolioTotals(valuation)
        assertBd("1500", totals.netWorth) // 1200 + 300
        assertBd("1000", totals.invested) // priced known-cost only
        assertBd("200", totals.gain)
        assertBd("20", totals.gainPercent)
        assertEquals(1, totals.costUnknownCount)
        assertBd("300", totals.costUnknownValue)
        assertEquals(0, totals.unpricedCount)
    }

    @Test
    fun `portfolio totals net worth is null when nothing is priced`() {
        val valuation = valuationOf(listOf(buy("10", "100", "2023-01-01")), emptyMap())
        val totals = Overview.portfolioTotals(valuation)
        assertNull(totals.netWorth)
        assertNull(totals.invested)
        assertEquals(1, totals.unpricedCount)
    }

    @Test
    fun `allocation rows top holdings gainers and losers`() {
        val winner = buy("10", "100", "2023-01-01")
        val loser = Buy(
            meta("2023-01-01", instrumentId = otherFund),
            BigDecimal("10"), BigDecimal("100"),
        )
        val instruments = mapOf(
            fund to Instrument(fund, AssetClass.MUTUAL_FUND, "Fund"),
            otherFund to Instrument(otherFund, AssetClass.EQUITY, "Stock"),
        )
        val projection = HoldingsProjector.project(listOf(winner, loser))
        val valuation = Analytics.valueHoldings(
            projection.holdings,
            mapOf(
                fund to PriceQuote(fund, BigDecimal("150")),
                otherFund to PriceQuote(otherFund, BigDecimal("80")),
            ),
            instruments,
        )
        val rows = Overview.allocationRows(valuation, instruments)
        assertEquals(AssetClass.MUTUAL_FUND, rows.first().assetClass)
        assertBd("1500", rows.first().marketValue)
        assertBd("50", rows.first().gainPercent)
        assertEquals(fund, Overview.topHoldings(valuation).first().key.instrumentId)
        assertEquals(fund, Overview.topGainers(valuation).single().key.instrumentId)
        assertEquals(otherFund, Overview.topLosers(valuation).single().key.instrumentId)
        assertBd("-20", Overview.topLosers(valuation).single().gainPercent)
    }

    @Test
    fun `period start mirrors chavanni windows`() {
        val today = LocalDate.parse("2026-12-28")
        assertEquals(LocalDate.parse("2026-11-28"), Overview.periodStart("1M", today))
        assertEquals(LocalDate.parse("2026-04-01"), Overview.periodStart("FY", today))
        assertEquals(LocalDate.parse("2026-01-01"), Overview.periodStart("CY", today))
        assertEquals(LocalDate.parse("2021-12-29"), Overview.periodStart("5Y", today))
        assertEquals(LocalDate.parse("2000-01-01"), Overview.periodStart("ALL", today))
    }

    @Test
    fun `monthly cashflows net internal gifts and mark unmatched transfers unclear`() {
        val events = listOf(
            buy("10", "100", "2026-11-05"),
            Sell(meta("2026-12-10"), BigDecimal("5"), BigDecimal("120")),
            Dividend(meta("2026-12-15"), Money.of("50")),
            giftOut("5", "2026-12-20"),
            giftIn("5", "2026-12-21"),
            // Unmatched transfer out in November: unclear, amount left out.
            TransferOut(meta("2026-11-20", instrumentId = otherFund), BigDecimal("3")),
        )
        val result = Overview.monthlyCashflows(
            events, PanScope.Family, LocalDate.parse("2026-12-28"), months = 2,
        )
        assertEquals(listOf("2026-11", "2026-12"), result.months.map { it.monthKey })
        assertBd("1000", result.months[0].inflow)
        assertTrue(result.months[0].unclear)
        assertBd("0", result.months[1].inflow) // gift pair internal
        assertBd("650", result.months[1].outflow) // 600 sale + 50 dividend
        assertBd("-650", result.months[1].net)
        assertTrue(!result.months[1].unclear)
    }

    @Test
    fun `recent events newest first`() {
        val events = listOf(
            buy("1", "10", "2024-01-01"),
            buy("1", "10", "2024-03-01"),
            buy("1", "10", "2024-02-01"),
        )
        val recent = Overview.recentEvents(events, limit = 2)
        assertEquals(
            listOf(LocalDate.parse("2024-03-01"), LocalDate.parse("2024-02-01")),
            recent.map { it.meta.businessDate },
        )
    }

    // -------------------------------------------------------------- income

    @Test
    fun `income report fy monthly by instrument and dividend periods`() {
        val sgb = UUID.randomUUID()
        val instruments = mapOf(
            fund to Instrument(fund, AssetClass.EQUITY, "Stock"),
            sgb to Instrument(sgb, AssetClass.SGB, "SGB"),
        )
        val events = listOf(
            Dividend(meta("2026-06-15"), Money.of("1000")), // P1 boundary
            Dividend(meta("2026-06-16"), Money.of("500")), // P2
            Interest(meta("2026-10-01", instrumentId = sgb), Money.of("250")),
            Dividend(meta("2027-03-20"), Money.of("100")), // P5, still FY26-27
            Dividend(meta("2027-04-01"), Money.of("999")), // next FY
            Dividend(meta(null), Money.of("77")), // undated
            Dividend(meta("2026-08-01"), Money.of("10", "USD")), // non-INR
        )
        val report = IncomeAnalytics.report(events, 2026, instruments = instruments)
        assertEquals("FY 2026-27", report.financialYearLabel)
        assertBd("1600", report.totalDividend)
        assertBd("250", report.sgbInterest)
        assertBd("1850", report.totalIncome)
        assertEquals(1, report.undatedCount)
        assertEquals(1, report.nonInrCount)
        assertEquals(12, report.monthlySeries.size)
        assertEquals("2026-04", report.monthlySeries.first().monthKey)
        assertBd("1500", report.monthlySeries[2].dividend) // June
        assertBd("1000", report.dividendPeriods[0].totalDividend)
        assertBd("500", report.dividendPeriods[1].totalDividend)
        assertBd("100", report.dividendPeriods[4].totalDividend)
        assertEquals(fund, report.byInstrument.first().instrumentId)
        assertEquals(3, report.byInstrument.first().eventsCount)
    }

    @Test
    fun `critique explicit link to third account blocks gift pairing`() {
        val thirdAccount = UUID.randomUUID()
        val out = TransferOut(meta("2024-05-01"), BigDecimal("10"),
            toAccountId = thirdAccount)
        val into = giftIn("10", "2024-05-01")
        val match = FamilyGifts.match(listOf(out, into))
        assertBd("0", match.insideUnitsOf(out.id))
        assertBd("0", match.insideUnitsOf(into.id))
    }

    @Test
    fun `critique same split recorded per account applies factor once`() {
        val out = giftOut("10", "2024-05-01")
        val splitA = Split(meta("2024-05-03"), 2, 1)
        val splitB = Split(meta("2024-05-03", bobAccount, bob), 2, 1)
        val into = giftIn("20", "2024-05-05")
        val match = FamilyGifts.match(listOf(out, splitA, splitB, into))
        assertTrue(match.isFullyInside(out))
        assertTrue(match.isFullyInside(into))
    }

    @Test
    fun `critique acquisition date after terminal leaves instrument out`() {
        val opening = OpeningLot(
            meta("2024-01-01"), BigDecimal("10"),
            totalCost = Money.of("1000"),
            acquiredDate = LocalDate.parse("2025-06-01"),
        )
        val extraction = Returns.cashFlows(
            listOf(opening),
            terminalValue = BigDecimal("1200"),
            terminalDate = LocalDate.parse("2024-12-31"),
        )
        assertEquals(1, extraction.skippedUnknownCount)
        assertTrue(fund in extraction.skippedInstrumentIds)
    }

}
