package com.homefolio.app.feature.summary

import com.homefolio.app.data.model.PortfolioData
import com.homefolio.ledger.DatedPrice
import com.homefolio.ledger.SeriesPoint
import com.homefolio.model.Buy
import com.homefolio.model.EventMeta
import com.homefolio.model.PanScope
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SummaryAnalyticsTest {

    private val account = UUID.randomUUID()
    private val fund = UUID.randomUUID()
    private val asOf: LocalDate = LocalDate.parse("2026-12-25")

    private fun data(benchmark: List<SeriesPoint>): PortfolioData {
        val buy = Buy(
            meta = EventMeta(
                accountId = account,
                instrumentId = fund,
                personId = null,
                businessDate = LocalDate.parse("2025-12-25"),
                recordedAt = Instant.parse("2025-12-25T00:00:00Z"),
            ),
            quantity = BigDecimal("10"),
            pricePerUnit = BigDecimal("100"),
        )
        return PortfolioData(
            events = listOf(buy),
            priceHistory = listOf(
                DatedPrice(fund, LocalDate.parse("2025-12-25"), BigDecimal("100")),
                DatedPrice(fund, LocalDate.parse("2026-12-24"), BigDecimal("121")),
            ),
            benchmarkHistory = benchmark,
        )
    }

    @Test
    fun `1Y twr benchmark and excess align on the same window`() {
        val analytics = SummaryAnalyticsBuilder.build(
            data(
                listOf(
                    SeriesPoint(LocalDate.parse("2025-12-24"), BigDecimal("200")),
                    SeriesPoint(LocalDate.parse("2026-12-24"), BigDecimal("220")),
                ),
            ),
            PanScope.Family, "1Y", asOf,
        )
        // Portfolio 100 -> 121 = +21%; benchmark 200 -> 220 = +10%.
        assertTrue(
            (analytics.twr.rate!! - BigDecimal("0.21")).abs() < BigDecimal("0.000001"),
            "twr was ${analytics.twr.rate}",
        )
        assertTrue(
            (analytics.benchmark.rate!! - BigDecimal("0.10")).abs() < BigDecimal("0.000001"),
            "benchmark was ${analytics.benchmark.rate}",
        )
        assertTrue(
            (analytics.excess!! - BigDecimal("0.11")).abs() < BigDecimal("0.000001"),
            "excess was ${analytics.excess}",
        )
        assertTrue(analytics.hasValueChart)
        // Overlay scaled to the portfolio's first known value (1000).
        assertEquals(
            0,
            BigDecimal("1000").compareTo(analytics.benchmarkScaled.first().value),
        )
    }

    @Test
    fun `benchmark unavailable without downloaded history, twr still shown`() {
        val analytics = SummaryAnalyticsBuilder.build(
            data(emptyList()), PanScope.Family, "1Y", asOf,
        )
        assertTrue(analytics.twr.rate != null)
        assertNull(analytics.benchmark.rate)
        assertNull(analytics.excess)
        assertTrue(analytics.benchmarkScaled.isEmpty())
        val caption = performanceCaption(analytics, consentGranted = false)
        assertTrue(caption.contains("allow price feeds"), caption)
    }

    @Test
    fun `all range starts at first dated event`() {
        val analytics = SummaryAnalyticsBuilder.build(
            data(emptyList()), PanScope.Family, "All", asOf,
        )
        assertEquals(LocalDate.parse("2025-12-25"), analytics.from)
    }

    @Test
    fun `empty portfolio yields gaps and unavailable reasons, never zeros`() {
        val analytics = SummaryAnalyticsBuilder.build(
            PortfolioData(), PanScope.Family, "1Y", asOf,
        )
        assertTrue(!analytics.hasValueChart)
        assertNull(analytics.twr.rate)
        assertNull(analytics.benchmark.rate)
        assertTrue(analytics.valuePoints.all { it.knownValue == null })
    }

    @Test
    fun `all range ignores reversed events when choosing start date`() {
        val reversedOldBuy = Buy(
            meta = EventMeta(
                accountId = account,
                instrumentId = fund,
                personId = null,
                businessDate = LocalDate.parse("2020-01-01"),
                recordedAt = Instant.parse("2025-12-25T00:00:00Z"),
            ),
            quantity = BigDecimal("5"),
            pricePerUnit = BigDecimal("100"),
        )
        val reversal = com.homefolio.model.Reversal(
            meta = EventMeta(
                accountId = account,
                instrumentId = fund,
                personId = null,
                businessDate = LocalDate.parse("2025-12-25"),
                recordedAt = Instant.parse("2025-12-25T00:01:00Z"),
            ),
            reversesEventId = reversedOldBuy.id,
        )
        val base = data(emptyList())
        val withReversed = base.copy(events = base.events + listOf(reversedOldBuy, reversal))
        val analytics = SummaryAnalyticsBuilder.build(withReversed, PanScope.Family, "All", asOf)
        assertEquals(LocalDate.parse("2025-12-25"), analytics.from)
    }
}
