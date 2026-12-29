package com.homefolio.tax

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal

/**
 * Carry-forward completion (Chavanni gains.py #197): speculation
 * leftover, unknown-when-a-sale-was-left-out, years left.
 */
class CarryForwardCompletionTest {

    private fun money(expected: String, actual: BigDecimal?) =
        assertEquals(
            0, BigDecimal(expected).compareTo(actual),
            "expected $expected got $actual",
        )

    @Test
    fun `speculative leftover carries forward and profit leaves none`() {
        val loss = TaxEstimator.estimate(
            emptyList(), FiscalYear(2025),
            speculativeNetGain = BigDecimal("-5000"),
        )
        money("5000", loss.carryForwardSpeculativeLoss)
        val profit = TaxEstimator.estimate(
            emptyList(), FiscalYear(2025),
            speculativeNetGain = BigDecimal("3000"),
        )
        money("0", profit.carryForwardSpeculativeLoss)
    }

    @Test
    fun `speculative unknown when not computed never zero`() {
        val e = TaxEstimator.estimate(emptyList(), FiscalYear(2025))
        assertNull(e.carryForwardSpeculativeLoss)
        assertFalse(e.carryForwardUnknown)
    }

    @Test
    fun `carry forward unknown when a sale was excluded`() {
        val e = TaxEstimator.estimate(
            emptyList(), FiscalYear(2025), excludedSaleCount = 1,
        )
        assertTrue(e.carryForwardUnknown)
    }

    @Test
    fun `years left and last usable year by kind`() {
        val capital = LossVintage(
            FiscalYear(2025),
            CarryForwardKind.CAPITAL_LONG_TERM,
            BigDecimal("1000"),
        )
        assertEquals(8, CarryForward.yearsLeft(capital, FiscalYear(2025)))
        assertEquals(1, CarryForward.yearsLeft(capital, FiscalYear(2032)))
        assertEquals(0, CarryForward.yearsLeft(capital, FiscalYear(2033)))
        assertEquals(
            FiscalYear(2033),
            CarryForward.lastUsableFinancialYear(capital),
        )
        val speculation = LossVintage(
            FiscalYear(2025),
            CarryForwardKind.SPECULATION,
            BigDecimal("1000"),
        )
        assertEquals(4, CarryForward.yearsLeft(speculation, FiscalYear(2025)))
        assertEquals(
            FiscalYear(2029),
            CarryForward.lastUsableFinancialYear(speculation),
        )
        assertTrue(CarryForward.isLive(speculation, FiscalYear(2029)))
        assertFalse(CarryForward.isLive(speculation, FiscalYear(2030)))
    }
}
