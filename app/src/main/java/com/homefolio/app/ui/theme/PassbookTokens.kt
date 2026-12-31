package com.homefolio.app.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp

/**
 * Legacy palette role set, remapped onto Ink & Marigold semantic
 * tokens (InkMarigold.kt) for the default look: warm paper/ink,
 * marigold accent and gain, muted rose loss, no green anywhere.
 * The role names and constructor shape are unchanged so every
 * existing screen repaints without call-site changes; the mapping
 * table lives in InkMarigold.kt. New code reads LocalInkMarigold.
 *
 * Graphite and High contrast (LookThemes.kt) keep their exact web
 * palettes as alternate looks — a stated Phase 2A choice; their
 * semantic tokens derive via InkTokens.fromPalette.
 */
data class PassbookPalette(
    val dark: Boolean,
    val surface: Color,
    val rail: Color,
    val surfaceRaised: Color,
    val surfaceSunken: Color,
    val surfaceHover: Color,
    val surfaceTrack: Color,
    val scrim: Color,
    val ink: Color,
    val inkMuted: Color,
    val rule: Color,
    val ruleStrong: Color,
    val ruleControl: Color,
    val ruleButton: Color,
    val primary: Color,
    val primaryHover: Color,
    val primaryEdge: Color,
    val primaryInk: Color,
    val button: Color,
    val buttonHover: Color,
    val accent: Color,
    val accentHover: Color,
    val accentInk: Color,
    val accentSoft: Color,
    val indicator: Color,
    val focus: Color,
    val check: Color,
    val checkEdge: Color,
    val checkInk: Color,
    val highlight: Color,
    val highlightSoft: Color,
    val gain: Color,
    val gainSoft: Color,
    val loss: Color,
    val lossSoft: Color,
    val lossInk: Color,
    val warning: Color,
    val warningInk: Color,
    val warningSoft: Color,
    val error: Color,
    val errorSoft: Color,
    val chartMain: Color,
    val chartCompare: Color,
    val chart1: Color,
    val chart2: Color,
    val chart3: Color,
    val chart4: Color,
    val chart5: Color,
    val chart6: Color,
    val chartAreaFrom: Color,
    val chartAreaTo: Color,
    val brand: Color,
    val brandInk: Color,
    val brandInkMuted: Color,
    val brandInkSubtle: Color,
    val brandLine: Color,
    val brandIcon: Color,
    val seal: Color,
    val sealRing: Color,
    val sealInk: Color,
) {
    /**
     * Chart colours 7–10 are derived in the web `theme.css` as 55%
     * mixes of chart-3…6 toward surface-raised (map Appendix A).
     */
    val chart7: Color get() = lerp(chart3, surfaceRaised, 0.55f)
    val chart8: Color get() = lerp(chart4, surfaceRaised, 0.55f)
    val chart9: Color get() = lerp(chart5, surfaceRaised, 0.55f)
    val chart10: Color get() = lerp(chart6, surfaceRaised, 0.55f)

    /** Palette order for donut/bar segments: chart-1…10. */
    val chartPalette: List<Color>
        get() = listOf(
            chart1, chart2, chart3, chart4, chart5,
            chart6, chart7, chart8, chart9, chart10,
        )
}

object PassbookPalettes {
    val Light = PassbookPalette(
        dark = false,
        surface = Color(0xFFFAF6EE),
        rail = Color(0xFFF3EBDC),
        surfaceRaised = Color(0xFFFFFFFF),
        surfaceSunken = Color(0xFFF3EBDC),
        surfaceHover = Color(0xFFF3EBDC),
        surfaceTrack = Color(0xFFF3EBDC),
        scrim = Color(0x59221A12),
        ink = Color(0xFF221A12),
        inkMuted = Color(0xFF5C4F3E),
        rule = Color(0xFFE3D7C3),
        ruleStrong = Color(0xFFD8C6A8),
        ruleControl = Color(0xFF75654F),
        ruleButton = Color(0xFF75654F),
        primary = Color(0xFFE8A33D),
        primaryHover = Color(0xFFF0B45A),
        primaryEdge = Color(0xFF8F5808),
        primaryInk = Color(0xFF241503),
        button = Color(0xFFFFFFFF),
        buttonHover = Color(0xFFF3EBDC),
        accent = Color(0xFF8F5808),
        accentHover = Color(0xFF7A4A06),
        accentInk = Color(0xFFFFF8EC),
        accentSoft = Color(0xFFF7E7CE),
        indicator = Color(0xFFE8A33D),
        focus = Color(0xFF8F5808),
        check = Color(0xFFE8A33D),
        checkEdge = Color(0xFF8F5808),
        checkInk = Color(0xFF241503),
        highlight = Color(0xFF8F5808),
        highlightSoft = Color(0xFFF7E7CE),
        gain = Color(0xFF8F5808),
        gainSoft = Color(0xFFF7E7CE),
        loss = Color(0xFF9E3548),
        lossSoft = Color(0xFFEFDFDA),
        lossInk = Color(0xFFFFF8EC),
        warning = Color(0xFF8F5808),
        warningInk = Color(0xFFFFF8EC),
        warningSoft = Color(0xFFF7E7CE),
        error = Color(0xFF9E3548),
        errorSoft = Color(0xFFEFDFDA),
        chartMain = Color(0xFF8F5808),
        chartCompare = Color(0xFF75654F),
        chart1 = Color(0xFF8F5808),
        chart2 = Color(0xFFB07A2E),
        chart3 = Color(0xFF75654F),
        chart4 = Color(0xFF5C4F3E),
        chart5 = Color(0xFF9E3548),
        chart6 = Color(0xFFC9A86A),
        chartAreaFrom = Color(0x2EE8A33D),
        chartAreaTo = Color(0x00E8A33D),
        brand = Color(0xFF221A12),
        brandInk = Color(0xFFFAF6EE),
        brandInkMuted = Color(0xFFC9BBA6),
        brandInkSubtle = Color(0xFFA08E76),
        brandLine = Color(0xFFE8A33D),
        brandIcon = Color(0xFFE8A33D),
        seal = Color(0xFF221A12),
        sealRing = Color(0xFFE8A33D),
        sealInk = Color(0xFFFAF6EE),
    )

    val Dark = PassbookPalette(
        dark = true,
        surface = Color(0xFF161210),
        rail = Color(0xFF1B1511),
        surfaceRaised = Color(0xFF211A16),
        surfaceSunken = Color(0xFF120E0B),
        surfaceHover = Color(0xFF2A211B),
        surfaceTrack = Color(0xFF2A211B),
        scrim = Color(0xB3120E0B),
        ink = Color(0xFFF5EDE0),
        inkMuted = Color(0xFFC9BBA6),
        rule = Color(0xFF3A2E25),
        ruleStrong = Color(0xFF4A3A2E),
        ruleControl = Color(0xFFA08E76),
        ruleButton = Color(0xFFA08E76),
        primary = Color(0xFFE8A33D),
        primaryHover = Color(0xFFF0B45A),
        primaryEdge = Color(0xFFE8A33D),
        primaryInk = Color(0xFF241503),
        button = Color(0xFF211A16),
        buttonHover = Color(0xFF2A211B),
        accent = Color(0xFFF0B45A),
        accentHover = Color(0xFFF5C476),
        accentInk = Color(0xFF241503),
        accentSoft = Color(0xFF382917),
        indicator = Color(0xFFE8A33D),
        focus = Color(0xFFF0B45A),
        check = Color(0xFFE8A33D),
        checkEdge = Color(0xFFE8A33D),
        checkInk = Color(0xFF241503),
        highlight = Color(0xFFF0B45A),
        highlightSoft = Color(0xFF382917),
        gain = Color(0xFFF0B45A),
        gainSoft = Color(0xFF382917),
        loss = Color(0xFFE58A97),
        lossSoft = Color(0xFF3B2828),
        lossInk = Color(0xFF2A0E14),
        warning = Color(0xFFF0B45A),
        warningInk = Color(0xFF241503),
        warningSoft = Color(0xFF382917),
        error = Color(0xFFE58A97),
        errorSoft = Color(0xFF3B2828),
        chartMain = Color(0xFFF0B45A),
        chartCompare = Color(0xFFA08E76),
        chart1 = Color(0xFFF0B45A),
        chart2 = Color(0xFFE8A33D),
        chart3 = Color(0xFFC9BBA6),
        chart4 = Color(0xFFA08E76),
        chart5 = Color(0xFFE58A97),
        chart6 = Color(0xFF8A6D4B),
        chartAreaFrom = Color(0x29E8A33D),
        chartAreaTo = Color(0x00E8A33D),
        brand = Color(0xFF211A16),
        brandInk = Color(0xFFF5EDE0),
        brandInkMuted = Color(0xFFC9BBA6),
        brandInkSubtle = Color(0xFFA08E76),
        brandLine = Color(0xFFE8A33D),
        brandIcon = Color(0xFFE8A33D),
        seal = Color(0xFF211A16),
        sealRing = Color(0xFFE8A33D),
        sealInk = Color(0xFFF5EDE0),
    )
}

/**
 * Shared scales (Ink & Marigold): controls 12dp radius, sheets 24dp
 * top, arch hero asymmetric (see ArchHeroShape in Components),
 * 20dp page margins, 48dp touch targets, spacing on a 4dp grid.
 * Sentence case everywhere; no tracked uppercase labels.
 */
object PassbookScale {
    val Radius = 12.dp
    val FocusWidth = 2.dp
    val HeaderHeight = 56.dp
    val BottomNavHeight = 64.dp
    val RailWidthMd = 60.dp
    val RailWidthXl = 188.dp
    val MarginNotesWidth = 264.dp
    val ContentMaxWidth = 1600.dp
    val MinTouchTarget = 48.dp

    /** Motion (map §2.2): fast/base/slow, numbers never animate. */
    const val MotionFastMs = 120
    const val MotionBaseMs = 160
    const val MotionSlowMs = 220
}

/** Light-or-dark mode, independent of theme (map §2.3 `MODES`). */
enum class ThemeMode(val label: String) {
    System("System"),
    Light("Light"),
    Dark("Dark"),
}
