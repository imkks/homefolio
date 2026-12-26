package com.homefolio.app.feature.manual

import java.math.BigDecimal
import java.time.LocalDate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ManualValidationTest {

    @Test
    fun `pan is masked before storage and raw pan is never returned`() {
        assertEquals("ABC****F", maskedPanOrNull("ABCDE1234F"))
        assertEquals("ABC****F", maskedPanOrNull(" abcde1234f "))
        assertNull(maskedPanOrNull(""))
        assertNull(maskedPanOrNull("not-a-pan"))
        assertTrue(isValidOptionalPan(""))
        assertTrue(isValidOptionalPan("ABCDE1234F"))
        assertFalse(isValidOptionalPan("ABC1234F"))
    }

    @Test
    fun `folio identifier keeps only last four characters`() {
        assertEquals("••••4821", maskIdentifier("1234567894821"))
        assertEquals("••••4821", maskIdentifier("4821"))
        assertEquals("••••4821", maskIdentifier("••••4821"))
        assertEquals("••••WXYZ", maskIdentifier("IN300214-WXYZ"))
    }

    @Test
    fun `unknown amount and date stay null never zero`() {
        assertNull(parseNonNegativeDecimal(""))
        assertNull(parseOptionalDate(""))
        assertTrue(isValidOptionalAmount(""))
        assertTrue(isValidOptionalDate(""))
        assertEquals(BigDecimal("125000.50"), parseNonNegativeDecimal("1,25,000.50"))
        assertEquals(LocalDate.of(2026, 12, 25), parseOptionalDate("2026-12-25"))
        assertFalse(isValidOptionalAmount("-5"))
        assertFalse(isValidOptionalAmount("abc"))
        assertFalse(isValidOptionalDate("25-12-2026"))
    }

    @Test
    fun `positive decimal rejects zero and negatives`() {
        assertNull(parsePositiveDecimal("0"))
        assertNull(parsePositiveDecimal("-1"))
        assertEquals(BigDecimal("10.5"), parsePositiveDecimal("10.5"))
    }

    @Test
    fun `bonus and split ratios read in the announced direction`() {
        val bonus = corporateActionRatioOrNull(
            CorporateActionKind.BONUS, "1", "2", "2026-01-15", BigDecimal("100"),
        )!!
        // 1 free per 2 held: 100 -> 150.
        assertEquals(0, BigDecimal("150").compareTo(bonus.resultingQuantity(BigDecimal("100"))))
        assertEquals("1:2", bonus.toString())

        val split = corporateActionRatioOrNull(
            CorporateActionKind.SPLIT, "2", "1", "2026-01-15", BigDecimal("100"),
        )!!
        assertEquals(0, BigDecimal("200").compareTo(split.resultingQuantity(BigDecimal("100"))))

        val reverse = corporateActionRatioOrNull(
            CorporateActionKind.SPLIT, "1", "10", "2026-01-15", BigDecimal("100"),
        )!!
        assertEquals(0, BigDecimal("10").compareTo(reverse.resultingQuantity(BigDecimal("100"))))

        val bonusOneForOne = corporateActionRatioOrNull(
            CorporateActionKind.BONUS, "1", "1", "2026-01-15", BigDecimal("7"),
        )!!
        assertEquals(0, BigDecimal("14").compareTo(bonusOneForOne.resultingQuantity(BigDecimal("7"))))
    }

    @Test
    fun `corporate action validation refuses bad ratios dates and closed holdings`() {
        // Split 1:1 changes nothing.
        assertNull(
            corporateActionRatioOrNull(
                CorporateActionKind.SPLIT, "1", "1", "2026-01-15", BigDecimal("100"),
            ),
        )
        // Blank, zero, fractional and absurd parts.
        assertNull(parseRatioPart(""))
        assertNull(parseRatioPart("0"))
        assertNull(parseRatioPart("1.5"))
        assertNull(parseRatioPart("-2"))
        assertNull(parseRatioPart("10001"))
        assertEquals(2, parseRatioPart(" 2 "))
        // Effective date is required and must be a real date.
        assertNull(
            corporateActionRatioOrNull(
                CorporateActionKind.BONUS, "1", "1", "", BigDecimal("100"),
            ),
        )
        assertNull(
            corporateActionRatioOrNull(
                CorporateActionKind.BONUS, "1", "1", "15-01-2026", BigDecimal("100"),
            ),
        )
        // Closed position: no lots to adjust.
        assertNull(
            corporateActionRatioOrNull(
                CorporateActionKind.BONUS, "1", "1", "2026-01-15", BigDecimal.ZERO,
            ),
        )
        assertTrue(
            corporateActionError(
                CorporateActionKind.SPLIT, "1", "1", "2026-01-15", BigDecimal("100"),
            )!!.contains("1:1"),
        )
        assertNull(
            corporateActionError(
                CorporateActionKind.BONUS, "3", "2", "2026-01-15", BigDecimal("100"),
            ),
        )
    }
}
