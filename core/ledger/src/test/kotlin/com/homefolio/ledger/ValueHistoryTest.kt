package com.homefolio.ledger

import com.homefolio.model.Buy
import com.homefolio.model.Dividend
import com.homefolio.model.DividendReinvest
import com.homefolio.model.EventMeta
import com.homefolio.model.Money
import com.homefolio.model.OpeningLot
import com.homefolio.model.PanScope
import com.homefolio.model.Sell
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

class ValueHistoryTest {

    private val account = UUID.randomUUID()
    private val fund = UUID.randomUUID()
    private val unpriced = UUID.randomUUID()
    private var seq = 0L

    private fun meta(date: String?, instrumentId: UUID = fund) = EventMeta(
        accountId = account,
        instrumentId = instrumentId,
        personId = null,
        businessDate = date?.let { LocalDate.parse(it) },
        recordedAt = Instant.ofEpochSecond(1_700_000_000 + seq++),
    )

    private fun buy(qty: String, price: String?, date: String, instrumentId: UUID = fund) =
        Buy(meta(date, instrumentId), BigDecimal(qty), price?.let { BigDecimal(it) })

    private fun price(date: String, value: String, instrumentId: UUID = fund) =
        DatedPrice(instrumentId, LocalDate.parse(date), BigDecimal(value))

    private fun assertRate(expected: String, actual: BigDecimal?, tolerance: String = "0.000001") {
        assertTrue(
            actual != null &&
                (actual - BigDecimal(expected)).abs() <= BigDecimal(tolerance),
            "expected ~$expected but was $actual",
        )
    }

    // ------------------------------------------------------------ value series

    @Test
    fun `value series gaps before first price and carries last price forward`() {
        val events = listOf(buy("10", "100", "2024-01-10"))
        val prices = listOf(price("2024-02-01", "120"))
        val series = PortfolioAnalytics.valueSeries(
            events, prices, PanScope.Family,
            LocalDate.parse("2024-01-01"), LocalDate.parse("2024-03-01"),
        )
        val byDate = series.associateBy { it.date }
        // Before the buy: nothing held, a gap — never fabricated history.
        assertNull(byDate.getValue(LocalDate.parse("2024-01-01")).knownValue)
        // Trade price anchors the buy date: 10 x 100.
        assertEquals(
            0,
            BigDecimal("1000").compareTo(
                byDate.getValue(LocalDate.parse("2024-01-10")).knownValue,
            ),
        )
        // Stored price takes over, then carries forward to the window end.
        assertEquals(
            0,
            BigDecimal("1200").compareTo(
                byDate.getValue(LocalDate.parse("2024-03-01")).knownValue,
            ),
        )
        assertEquals(
            LocalDate.parse("2024-02-01"),
            byDate.getValue(LocalDate.parse("2024-03-01")).oldestPriceDate,
        )
    }

    @Test
    fun `unpriced holding is excluded and counted, never valued at cost`() {
        val events = listOf(
            buy("10", "100", "2024-01-10"),
            OpeningLot(meta(null, unpriced), BigDecimal("5"), costPerUnit = null),
        )
        val series = PortfolioAnalytics.valueSeries(
            events, listOf(price("2024-02-01", "120")), PanScope.Family,
            LocalDate.parse("2024-01-01"), LocalDate.parse("2024-02-01"),
        )
        val last = series.last()
        assertEquals(0, BigDecimal("1200").compareTo(last.knownValue))
        assertEquals(1, last.unpricedHoldingCount)
    }

    @Test
    fun `stored price wins over trade-implied price on the same date`() {
        val events = listOf(buy("10", "100", "2024-01-10"))
        val series = PortfolioAnalytics.valueSeries(
            events, listOf(price("2024-01-10", "105")), PanScope.Family,
            LocalDate.parse("2024-01-10"), LocalDate.parse("2024-01-10"),
        )
        assertEquals(0, BigDecimal("1050").compareTo(series.single().knownValue))
    }

    // ------------------------------------------------------------------- TWR

    @Test
    fun `twr chain-links around a mid-period contribution`() {
        // Buy 10@100 on Jan 1 (base 1000). Price 110 on Feb 1, buy 10 more
        // @110 that day (flow +1100; value before 1100, after 2200).
        // Price 121 on Mar 1: value 2420. TWR = 1.1 * 1.1 - 1 = 21%,
        // independent of the contribution size.
        val events = listOf(
            buy("10", "100", "2024-01-01"),
            buy("10", "110", "2024-02-01"),
        )
        val prices = listOf(
            price("2024-01-01", "100"),
            price("2024-02-01", "110"),
            price("2024-03-01", "121"),
        )
        val result = PortfolioAnalytics.twr(
            events, prices, PanScope.Family,
            LocalDate.parse("2024-01-01"), LocalDate.parse("2024-03-01"),
        )
        assertRate("0.21", result.rate)
        assertEquals(LocalDate.parse("2024-01-01"), result.startDate)
        assertEquals(0, result.excludedUnpricedCount)
    }

    @Test
    fun `twr adds back dividends and sale proceeds as withdrawals`() {
        // 10@100 base. Dividend 50 on Feb 1 (ex-div price still 100 that
        // day, so wealth is 1000 holdings + 50 cash), sell 5@120 on
        // Mar 1, remaining 5 worth 600 at Mar 1 close 120.
        // Period 1: (1000 - (-50))/1000 - 1 = +5% (dividend counted
        // once, as return), after = 1000.
        // Period 2: (600 - (-600))/1000 - 1 = +20%.
        // TWR = 1.05 * 1.20 - 1 = 26%. (The old before/after split
        // subtracted the dividend from the next base as well and
        // reported 1200/950 - 1 = 26.32%.)
        val events = listOf(
            buy("10", "100", "2024-01-01"),
            Dividend(meta("2024-02-01"), Money(BigDecimal("50"))),
            Sell(meta("2024-03-01"), BigDecimal("5"), BigDecimal("120")),
        )
        val prices = listOf(
            price("2024-01-01", "100"),
            price("2024-02-01", "100"),
            price("2024-03-01", "120"),
        )
        val result = PortfolioAnalytics.twr(
            events, prices, PanScope.Family,
            LocalDate.parse("2024-01-01"), LocalDate.parse("2024-03-01"),
        )
        assertRate("0.26", result.rate, tolerance = "0.00001")
    }

    @Test
    fun `twr counts reinvested dividend as return not contribution`() {
        // 10@100 base. On Feb 1 a 50 dividend reinvests into 0.5
        // units at NAV 100 (no external flow); Mar 1 NAV 110 values
        // 10.5 units at 1155. TWR = 1155/1000 - 1 = 15.5%: the
        // reinvested dividend is return, exactly as a paid-out
        // dividend added back. Treating it as a +50 contribution
        // would report 10% instead.
        val events = listOf(
            buy("10", "100", "2024-01-01"),
            DividendReinvest(
                meta("2024-02-01"), BigDecimal("0.5"),
                pricePerUnit = BigDecimal("100"),
                totalCost = Money.of("50"),
            ),
        )
        val prices = listOf(
            price("2024-01-01", "100"),
            price("2024-02-01", "100"),
            price("2024-03-01", "110"),
        )
        val result = PortfolioAnalytics.twr(
            events, prices, PanScope.Family,
            LocalDate.parse("2024-01-01"), LocalDate.parse("2024-03-01"),
        )
        assertRate("0.155", result.rate, tolerance = "0.00001")
        assertEquals(0, result.unknownFlowCount)
    }

    @Test
    fun `twr starts at first contribution when portfolio was empty`() {
        val events = listOf(buy("10", "100", "2024-02-01"))
        val prices = listOf(price("2024-03-01", "110"))
        val result = PortfolioAnalytics.twr(
            events, prices, PanScope.Family,
            LocalDate.parse("2024-01-01"), LocalDate.parse("2024-03-01"),
        )
        assertRate("0.10", result.rate)
        assertEquals(LocalDate.parse("2024-02-01"), result.startDate)
    }

    @Test
    fun `twr unavailable when a flow amount is unknown`() {
        val events = listOf(
            buy("10", "100", "2024-01-01"),
            buy("5", null, "2024-02-01"), // cost unknown
        )
        val result = PortfolioAnalytics.twr(
            events, listOf(price("2024-03-01", "110")), PanScope.Family,
            LocalDate.parse("2024-01-01"), LocalDate.parse("2024-03-01"),
        )
        assertNull(result.rate)
        assertEquals(1, result.unknownFlowCount)
        assertTrue(result.unavailableReason!!.contains("unknown"))
    }

    @Test
    fun `twr excludes never-priced holding consistently and discloses it`() {
        val events = listOf(
            buy("10", "100", "2024-01-01"),
            OpeningLot(meta(null, unpriced), BigDecimal("5"), costPerUnit = null),
        )
        val result = PortfolioAnalytics.twr(
            events, listOf(price("2024-02-01", "110")), PanScope.Family,
            LocalDate.parse("2024-01-01"), LocalDate.parse("2024-02-01"),
        )
        assertRate("0.10", result.rate)
        assertEquals(1, result.excludedUnpricedCount)
    }

    @Test
    fun `twr unavailable when holding priced only after period start`() {
        // Opening lot with no price until February: January base is a gap.
        val events = listOf(
            OpeningLot(
                meta("2023-12-01"), BigDecimal("10"),
                costPerUnit = BigDecimal("90"),
            ),
        )
        val result = PortfolioAnalytics.twr(
            events, listOf(price("2024-02-01", "110")), PanScope.Family,
            LocalDate.parse("2024-01-01"), LocalDate.parse("2024-02-01"),
        )
        assertNull(result.rate)
        assertTrue(result.unavailableReason != null)
    }

    // -------------------------------------------------------------- benchmark

    private fun bench(vararg points: Pair<String, String>) =
        points.map { SeriesPoint(LocalDate.parse(it.first), BigDecimal(it.second)) }

    @Test
    fun `benchmark aligns to last trading day on or before each bound`() {
        // Window starts Sunday 2024-01-07, ends Sunday 2024-02-04:
        // aligns to Fri Jan 5 (100) and Fri Feb 2 (110) -> +10%.
        val result = PortfolioAnalytics.benchmarkReturn(
            bench(
                "2024-01-05" to "100",
                "2024-01-08" to "101",
                "2024-02-02" to "110",
                "2024-02-05" to "111",
            ),
            LocalDate.parse("2024-01-07"), LocalDate.parse("2024-02-04"),
        )
        assertRate("0.10", result.rate)
        assertEquals(LocalDate.parse("2024-01-05"), result.startDate)
        assertEquals(LocalDate.parse("2024-02-02"), result.endDate)
    }

    @Test
    fun `benchmark unavailable when stale or not downloaded`() {
        val stale = PortfolioAnalytics.benchmarkReturn(
            bench("2024-01-05" to "100", "2024-01-31" to "105"),
            LocalDate.parse("2024-01-01"), LocalDate.parse("2024-03-01"),
        )
        assertNull(stale.rate)
        assertTrue(stale.unavailableReason!!.contains("refresh"))

        val empty = PortfolioAnalytics.benchmarkReturn(
            emptyList(),
            LocalDate.parse("2024-01-01"), LocalDate.parse("2024-02-01"),
        )
        assertNull(empty.rate)
        assertTrue(empty.unavailableReason!!.contains("not downloaded"))
    }

    @Test
    fun `benchmark start after window start within tolerance is disclosed`() {
        val result = PortfolioAnalytics.benchmarkReturn(
            bench("2024-01-03" to "100", "2024-02-01" to "105"),
            LocalDate.parse("2024-01-01"), LocalDate.parse("2024-02-01"),
        )
        assertRate("0.05", result.rate)
        assertEquals(LocalDate.parse("2024-01-03"), result.startDate)
    }
}
