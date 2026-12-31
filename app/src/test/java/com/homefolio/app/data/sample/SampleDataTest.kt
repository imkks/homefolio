package com.homefolio.app.data.sample

import com.homefolio.app.data.model.UNKNOWN_DISPLAY
import com.homefolio.app.data.model.displayMoneyOrUnknown
import com.homefolio.model.QualityState
import java.math.BigDecimal
import kotlin.math.abs
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SampleDataTest {

    private val snapshot = SampleData.snapshot()

    private fun assertMoney(expected: String, actual: BigDecimal?) {
        assertNotNull(actual, "expected $expected but was unknown (null)")
        assertEquals(
            0, BigDecimal(expected).compareTo(actual!!),
            "expected $expected but was $actual",
        )
    }

    @Test
    fun `headline totals match design figures exactly`() {
        assertMoney("18426540", snapshot.netWorth)
        assertMoney("13240000", snapshot.invested)
        assertMoney("5186540", snapshot.gain)
        assertEquals(0, SampleData.DESIGN_NET_WORTH.compareTo(
            checkNotNull(snapshot.netWorth) { "sample net worth unknown" },
        ))
        assertTrue(snapshot.isSample)
    }

    @Test
    fun `xirr is approximately 14 point 8 percent`() {
        val xirrPercent = snapshot.xirrPercent
        assertNotNull(xirrPercent)
        assertTrue(
            abs(xirrPercent!! - SampleData.DESIGN_XIRR_PERCENT) < 0.15,
            "XIRR was $xirrPercent%, expected ~14.8%",
        )
        // The sample's deliberately incomplete opening lot (unknown
        // cost/date) is skipped by XIRR and its instrument excluded
        // from the terminal value (left-out rule), never zero-filled.
        assertEquals(1, snapshot.xirrSkippedCount)
    }

    @Test
    fun `day change matches design approximately`() {
        assertNotNull(snapshot.dayChangeAmount)
        assertTrue(
            snapshot.dayChangeAmount!!.subtract(BigDecimal("86420")).abs() <
                BigDecimal("5"),
            "day change was ${snapshot.dayChangeAmount}",
        )
    }

    @Test
    fun `asset mix is 58 24 9 9`() {
        val byLabel = snapshot.assetMix.associateBy { it.label }
        assertEquals(
            setOf("Mutual funds", "Stocks", "NPS", "Fixed & gold"), byLabel.keys,
        )
        fun share(label: String) = byLabel.getValue(label).sharePercent
        assertEquals(0, BigDecimal("58").compareTo(share("Mutual funds")))
        assertEquals(0, BigDecimal("24").compareTo(share("Stocks")))
        assertEquals(0, BigDecimal("9").compareTo(share("NPS")))
        assertEquals(0, BigDecimal("9").compareTo(share("Fixed & gold")))
        val mixTotal = snapshot.assetMix.map { it.marketValue }
            .fold(BigDecimal.ZERO, BigDecimal::add)
        assertEquals(0, checkNotNull(snapshot.netWorth) { "sample net worth unknown" }
            .compareTo(mixTotal))
    }

    @Test
    fun `people are keshav and meera with masked identifiers`() {
        val byName = snapshot.people.associateBy { it.displayName }
        assertEquals("••••••4821", byName.getValue("Keshav").maskedIdentifier)
        assertEquals("••••••7390", byName.getValue("Meera").maskedIdentifier)
        val peopleTotal = snapshot.people.map {
            checkNotNull(it.netWorth) { "${it.displayName} net worth unknown" }
        }.fold(BigDecimal.ZERO, BigDecimal::add)
        assertEquals(0, checkNotNull(snapshot.netWorth) { "sample net worth unknown" }
            .compareTo(peopleTotal))
    }

    @Test
    fun `one incomplete holding has unknown values shown as dash`() {
        val incomplete = snapshot.holdings.filter { it.isIncomplete }
        assertEquals(1, incomplete.size)
        assertEquals(1, snapshot.incompleteCount)
        val row = incomplete.single()
        assertEquals("Incomplete", row.statusLabel)
        assertNull(row.invested)
        assertNull(row.avgCost)
        assertNull(row.marketValue)
        assertNull(row.gain)
        assertEquals(UNKNOWN_DISPLAY, row.invested.displayMoneyOrUnknown())
        assertEquals(UNKNOWN_DISPLAY, row.gain.displayMoneyOrUnknown())
        // Excluded from totals, and the snapshot says so via quality.
        assertEquals(QualityState.PARTIAL, snapshot.quality.state)
        assertEquals(1, snapshot.missingPriceCount)
        // Incomplete row sorts last.
        assertEquals(row.instrumentId, snapshot.holdings.last().instrumentId)
    }

    @Test
    fun `complete holdings reconcile invested plus gain to net worth`() {
        val complete = snapshot.holdings.filter { !it.isIncomplete }
        assertEquals(9, complete.size)
        for (row in complete) {
            assertNotNull(row.invested)
            assertNotNull(row.marketValue)
            assertNotNull(row.gain)
            assertEquals(
                0,
                row.invested!!.add(row.gain!!).compareTo(row.marketValue),
                "${row.name} does not reconcile",
            )
        }
        assertEquals(
            0,
            checkNotNull(snapshot.invested) { "sample invested unknown" }
                .add(snapshot.gain!!)
                .compareTo(
                    checkNotNull(snapshot.netWorth) { "sample net worth unknown" },
                ),
        )
    }

    @Test
    fun `sample is deterministic and as-of shifts preserve totals`() {
        val again = SampleData.snapshot()
        assertEquals(snapshot.netWorth, again.netWorth)
        assertEquals(
            snapshot.holdings.map { it.instrumentId },
            again.holdings.map { it.instrumentId },
        )
        val later = SampleData.snapshot(SampleData.DEFAULT_AS_OF.plusMonths(6))
        assertMoney("18426540", later.netWorth)
        assertTrue(abs(later.xirrPercent!! - 14.8) < 0.15)
    }

    @Test
    fun `known money displays in indian grouping`() {
        assertEquals("₹1,84,26,540", snapshot.netWorth.displayMoneyOrUnknown())
        assertEquals("—", null.displayMoneyOrUnknown())
    }
}
