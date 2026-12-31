package com.homefolio.app.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Exact web token spot-checks (graphite.css / contrast.css). */
class LookThemesTest {

    @Test
    fun graphiteLightMatchesWeb() {
        val p = ThemeLook.Graphite.palette(dark = false)
        assertFalse(p.dark)
        assertEquals(Color(0xFFFFFFFF), p.surface)
        assertEquals(Color(0xFF202020), p.ink)
        assertEquals(Color(0xFF2D2D2D), p.primary)
        assertEquals(Color(0xFFC2361A), p.accent)
        assertEquals(Color(0xFFFD4B23), p.chartMain)
        assertEquals(Color(0xFF2F7DF0), p.chartCompare)
        // rgba(0,0,0,0.08) rule keeps its alpha.
        assertEquals(0.08f, p.rule.alpha, 0.01f)
    }

    @Test
    fun graphiteDarkMatchesWeb() {
        val p = ThemeLook.Graphite.palette(dark = true)
        assertTrue(p.dark)
        assertEquals(Color(0xFF161616), p.surface)
        assertEquals(Color(0xFFEDEDED), p.primary)
        assertEquals(Color(0xFFF99B86), p.accent)
        assertEquals(Color(0xFF4ADE80), p.gain)
    }

    @Test
    fun highContrastMatchesWeb() {
        val light = ThemeLook.HighContrast.palette(dark = false)
        assertEquals(Color(0xFF000000), light.ink)
        assertEquals(Color(0xFF013DB0), light.primary)
        assertEquals(Color(0xFF000000), light.focus)
        val dark = ThemeLook.HighContrast.palette(dark = true)
        assertEquals(Color(0xFF000000), dark.surface)
        assertEquals(Color(0xFFFFFFFF), dark.ink)
        assertEquals(Color(0xFFFFD84D), dark.focus)
    }

    @Test
    fun nonColourTokensMatchWeb() {
        assertEquals(14.dp, ThemeLook.Graphite.tokens.radiusCard)
        assertEquals(999.dp, ThemeLook.Graphite.tokens.radiusControl)
        assertEquals(11.sp, ThemeLook.Graphite.tokens.text2xs)
        assertFalse(ThemeLook.Graphite.tokens.labelUppercase)
        assertEquals(3.dp, ThemeLook.HighContrast.tokens.focusWidth)
        assertEquals(12.sp, ThemeLook.HighContrast.tokens.text2xs)
        assertEquals(2.dp, ThemeLook.HighContrast.tokens.totalRuleWidth)
        assertFalse(ThemeLook.Passbook.tokens.labelUppercase)
    }
}
