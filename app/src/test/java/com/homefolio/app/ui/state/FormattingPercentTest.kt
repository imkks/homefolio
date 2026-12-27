package com.homefolio.app.ui.state

import com.homefolio.app.ui.components.formatSignedPercent
import java.math.BigDecimal
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertEquals

/** Bounded-width percent strings: absurd magnitudes cap, never widen rows. */
class FormattingPercentTest {
    @Test fun normalPercentsUnchanged() {
        assertEquals("+38.4%", formatSignedPercent(38.44))
        assertEquals("−4.2%", formatSignedPercent(-4.24))
        assertEquals("+1234.5%", BigDecimal("1234.5").percentPointsText())
        assertEquals("+38.4%", 38.44.percentText())
    }

    @Test fun absurdMagnitudesCap() {
        assertEquals(">+9,999.9%", formatSignedPercent(123456.7))
        assertEquals(">−9,999.9%", formatSignedPercent(-123456.7))
        assertEquals(">+9,999.9%", BigDecimal("123456.7").percentPointsText())
        assertEquals(">+9,999.9% p.a.", 123456.7.percentText(suffix = " p.a."))
    }

    @Test fun nonFiniteAndNullAreUnknown() {
        assertEquals("—", formatSignedPercent(Double.NaN))
        assertEquals("—", Double.POSITIVE_INFINITY.percentText())
        assertEquals("—", (null as Double?).percentText())
        assertEquals("—", (null as BigDecimal?).percentPointsText())
    }
}
