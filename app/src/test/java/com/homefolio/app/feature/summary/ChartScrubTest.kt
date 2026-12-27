package com.homefolio.app.feature.summary

import com.homefolio.ledger.SeriesPoint
import com.homefolio.ledger.ValuePoint
import java.math.BigDecimal
import java.time.LocalDate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ChartScrubTest {

    private fun point(date: String, value: String?): ValuePoint = ValuePoint(
        date = LocalDate.parse(date),
        knownValue = value?.let { BigDecimal(it) },
        unpricedHoldingCount = if (value == null) 1 else 0,
        oldestPriceDate = if (value == null) null else LocalDate.parse(date),
    )

    private val points = listOf(
        point("2026-01-01", "100"),
        point("2026-01-11", "110"),
        point("2026-01-21", null),
        point("2026-01-31", "130"),
    )

    @Test
    fun `empty series has no scrub point`() {
        assertNull(nearestPointIndex(emptyList(), 0.5f))
        assertNull(nearestDateIndex(emptyList(), LocalDate.parse("2026-01-01")))
        assertNull(nearestBenchmarkPoint(emptyList(), LocalDate.parse("2026-01-01")))
        assertNull(knownExtremes(emptyList()))
        assertNull(steppedScrubIndex(emptyList(), null, forward = true))
    }

    @Test
    fun `single point is always selected`() {
        val single = listOf(point("2026-06-15", "42"))
        assertEquals(0, nearestPointIndex(single, 0f))
        assertEquals(0, nearestPointIndex(single, 0.5f))
        assertEquals(0, nearestPointIndex(single, 1f))
    }

    @Test
    fun `fraction selects by date and clamps outside the plot`() {
        assertEquals(0, nearestPointIndex(points, 0f))
        assertEquals(3, nearestPointIndex(points, 1f))
        assertEquals(0, nearestPointIndex(points, -0.4f))
        assertEquals(3, nearestPointIndex(points, 1.7f))
        // 10 of 30 days in is the second point, not the middle index.
        assertEquals(1, nearestPointIndex(points, 10f / 30f))
    }

    @Test
    fun `uneven spacing selects nearest date, not nearest index`() {
        val uneven = listOf(
            point("2026-01-01", "100"),
            point("2026-01-02", "101"),
            point("2026-12-31", "200"),
        )
        // Halfway across the year is far closer to January than December,
        // even though index 1 of 3 sits at the left edge.
        assertEquals(1, nearestPointIndex(uneven, 0.5f))
        assertEquals(2, nearestPointIndex(uneven, 0.9f))
    }

    @Test
    fun `gap points are selectable so scrubbing can report no price stored`() {
        val index = nearestPointIndex(points, 20f / 30f)
        assertEquals(2, index)
        assertNull(points[index!!].knownValue)
    }

    @Test
    fun `ties resolve to the earlier date`() {
        val dates = listOf(LocalDate.parse("2026-01-01"), LocalDate.parse("2026-01-11"))
        assertEquals(0, nearestDateIndex(dates, LocalDate.parse("2026-01-06")))
        assertEquals(1, nearestDateIndex(dates, LocalDate.parse("2026-01-07")))
    }

    @Test
    fun `benchmark readout uses the nearest stored observation`() {
        val benchmark = listOf(
            SeriesPoint(LocalDate.parse("2026-01-01"), BigDecimal("1000")),
            SeriesPoint(LocalDate.parse("2026-01-21"), BigDecimal("1050")),
        )
        assertEquals(
            BigDecimal("1000"),
            nearestBenchmarkPoint(benchmark, LocalDate.parse("2026-01-09"))?.value,
        )
        assertEquals(
            BigDecimal("1050"),
            nearestBenchmarkPoint(benchmark, LocalDate.parse("2026-01-31"))?.value,
        )
    }

    @Test
    fun `extremes ignore gaps`() {
        val extremes = knownExtremes(points)
        assertEquals(BigDecimal("100"), extremes?.first?.knownValue)
        assertEquals(BigDecimal("130"), extremes?.second?.knownValue)
        assertNull(knownExtremes(listOf(point("2026-01-01", null))))
        val single = knownExtremes(listOf(point("2026-01-01", "7")))
        assertEquals(single?.first, single?.second)
    }

    @Test
    fun `fraction for date round-trips the span`() {
        val min = LocalDate.parse("2026-01-01")
        val max = LocalDate.parse("2026-01-31")
        assertEquals(0f, fractionForDate(min, min, max))
        assertEquals(1f, fractionForDate(max, min, max))
        assertEquals(0.5f, fractionForDate(LocalDate.parse("2026-01-16"), min, max), 0.001f)
        assertEquals(0f, fractionForDate(min, min, min))
        assertEquals(
            LocalDate.parse("2026-01-16"),
            dateAtFraction(listOf(min, max), 0.5f),
        )
    }

    @Test
    fun `accessibility stepping starts from the ends and clamps`() {
        assertEquals(0, steppedScrubIndex(points, null, forward = true))
        assertEquals(3, steppedScrubIndex(points, null, forward = false))
        assertEquals(2, steppedScrubIndex(points, 1, forward = true))
        assertEquals(0, steppedScrubIndex(points, 1, forward = false))
        assertEquals(3, steppedScrubIndex(points, 3, forward = true))
        assertEquals(0, steppedScrubIndex(points, 0, forward = false))
    }
}
