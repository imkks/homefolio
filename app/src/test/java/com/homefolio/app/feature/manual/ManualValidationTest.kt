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
}
