package com.homefolio.app.ui.theme

import androidx.compose.ui.graphics.Color
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Ink & Marigold token contract (SPEC-FIXES §0): exact spec values
 * and WCAG contrast ≥ 4.5:1 for every text role on background and
 * surface, in both themes. Gain is marigold, never green.
 */
class InkMarigoldContrastTest {

    private fun assertContrast(
        label: String,
        foreground: Color,
        background: Color,
    ) {
        val ratio = contrastRatio(foreground, background)
        assertTrue(ratio >= 4.5) {
            "$label contrast $ratio is below 4.5"
        }
    }

    private fun checkTheme(name: String, t: InkTokens) {
        val textRoles = listOf(
            "text" to t.text,
            "secondary" to t.secondary,
            "muted" to t.muted,
            "accentText" to t.accentText,
            "loss" to t.loss,
            "info" to t.info,
            "gain" to t.gain,
        )
        for ((role, color) in textRoles) {
            assertContrast("$name $role on background", color, t.background)
            assertContrast("$name $role on surface", color, t.surface)
        }
        assertContrast("$name onAccent on accent", t.onAccent, t.accent)
        assertContrast(
            "$name onAccentFill on accentFill",
            t.onAccentFill,
            t.accentFill,
        )
    }

    @Test
    fun darkContrast() = checkTheme("dark", InkTokens.Dark)

    @Test
    fun lightContrast() = checkTheme("light", InkTokens.Light)

    @Test
    fun darkMatchesSpec() {
        val t = InkTokens.Dark
        assertEquals(Color(0xFF161210), t.background)
        assertEquals(Color(0xFF211A16), t.surface)
        assertEquals(Color(0xFFF5EDE0), t.text)
        assertEquals(Color(0xFFC9BBA6), t.secondary)
        assertEquals(Color(0xFFA08E76), t.muted)
        assertEquals(Color(0xFFE8A33D), t.accentFill)
        assertEquals(Color(0xFFF0B45A), t.accentText)
        assertEquals(Color(0xFF241503), t.onAccentFill)
        assertEquals(Color(0xFFE58A97), t.loss)
        assertEquals(Color(0xFFA9B6E8), t.info)
    }

    @Test
    fun lightMatchesSpec() {
        val t = InkTokens.Light
        assertEquals(Color(0xFFFAF6EE), t.background)
        assertEquals(Color(0xFFFFFFFF), t.surface)
        assertEquals(Color(0xFFF3EBDC), t.raised)
        assertEquals(Color(0xFF221A12), t.text)
        assertEquals(Color(0xFF5C4F3E), t.secondary)
        assertEquals(Color(0xFF75654F), t.muted)
        assertEquals(Color(0xFF8F5808), t.accent)
        assertEquals(Color(0xFFE8A33D), t.accentFill)
        assertEquals(Color(0xFF9E3548), t.loss)
        assertEquals(Color(0xFF35477E), t.info)
    }

    @Test
    fun gainIsMarigoldNotGreen() {
        assertEquals(InkTokens.Dark.accentText, InkTokens.Dark.gain)
        assertEquals(InkTokens.Light.accentText, InkTokens.Light.gain)
    }
}
