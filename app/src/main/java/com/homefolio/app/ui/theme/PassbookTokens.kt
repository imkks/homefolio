package com.homefolio.app.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp

/**
 * Chavanni web "Passbook" theme tokens, ported exactly from
 * docs/web-ui-map.md Appendix A.1 (generated from
 * `styles/themes/passbook.css`): khadi paper ground, indigo ink,
 * vermilion primary/accent/loss, marigold highlight/warning — and,
 * following the web exactly per Keshav's direction superseding
 * Midnight Champagne, a GREEN gain role (#1f5d43 light / #64c99a
 * dark). That deliberately breaks the old no-green rule; the web
 * wins and the conflict is recorded here rather than silently
 * re-tokenised.
 *
 * Layering mirrors the web (map §2.1): this file is layer 1 (theme
 * roles, light + dark) plus the shared scales of layer 2 that are
 * theme-independent. Components read roles only and never branch on
 * light/dark. Graphite and High contrast live in LookThemes.kt;
 * the four kit themes (Quartz, Glaze, Lime, Sodium) are not ported
 * yet. Passbook is the web default.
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
        surface = Color(0xFFF3EAD8),
        rail = Color(0xFFEFE4CF),
        surfaceRaised = Color(0xFFF8F2E4),
        surfaceSunken = Color(0xFFEADFC8),
        surfaceHover = Color(0xFFEADFC8),
        surfaceTrack = Color(0xFFEADFC8),
        scrim = Color(0x521B2748), // rgba(27,39,72,0.32)
        ink = Color(0xFF1B2748),
        inkMuted = Color(0xFF5A5244),
        rule = Color(0xFFD3C3A5),
        ruleStrong = Color(0xFFB3A07E),
        ruleControl = Color(0xFF8B7B5F),
        ruleButton = Color(0xFF8B7B5F),
        primary = Color(0xFFA83424),
        primaryHover = Color(0xFF8C291C),
        primaryEdge = Color(0xFFA83424),
        primaryInk = Color(0xFFFFF8EC),
        button = Color(0xFFF8F2E4),
        buttonHover = Color(0xFFEADFC8),
        accent = Color(0xFFA83424),
        accentHover = Color(0xFF8C291C),
        accentInk = Color(0xFFFFF8EC),
        accentSoft = Color(0xFFF0DDD3),
        indicator = Color(0xFFA83424),
        focus = Color(0xFFA83424),
        check = Color(0xFFA83424),
        checkEdge = Color(0xFFA83424),
        checkInk = Color(0xFFFFF8EC),
        highlight = Color(0xFF7C4E06),
        highlightSoft = Color(0xFFF4E5C8),
        gain = Color(0xFF1F5D43),
        gainSoft = Color(0xFFE2EDE4),
        loss = Color(0xFFA83424),
        lossSoft = Color(0xFFF4DFD8),
        lossInk = Color(0xFFFFF8EC),
        warning = Color(0xFF7C4E06),
        warningInk = Color(0xFFFFF8EC),
        warningSoft = Color(0xFFF7EACD),
        error = Color(0xFFA83424),
        errorSoft = Color(0xFFF4DFD8),
        chartMain = Color(0xFFA83424),
        chartCompare = Color(0xFF7C4E06),
        chart1 = Color(0xFF1B2748),
        chart2 = Color(0xFFA83424),
        chart3 = Color(0xFF9C6510),
        chart4 = Color(0xFF3F6B5A),
        chart5 = Color(0xFF5B6F96),
        chart6 = Color(0xFF7A5A86),
        chartAreaFrom = Color(0x291B2748), // rgba(27,39,72,0.16)
        chartAreaTo = Color(0x001B2748),
        brand = Color(0xFF17223F),
        brandInk = Color(0xFFF4ECDC),
        brandInkMuted = Color(0xFFCFC7B4),
        brandInkSubtle = Color(0xFFA7A08F),
        brandLine = Color(0xFFC08A2A),
        brandIcon = Color(0xFFDFA74B),
        seal = Color(0xFF17223F),
        sealRing = Color(0xFFC08A2A),
        sealInk = Color(0xFFF4ECDC),
    )

    val Dark = PassbookPalette(
        dark = true,
        surface = Color(0xFF10131C),
        rail = Color(0xFF131724),
        surfaceRaised = Color(0xFF171C2A),
        surfaceSunken = Color(0xFF0D1018),
        surfaceHover = Color(0xFF0D1018),
        surfaceTrack = Color(0xFF0D1018),
        scrim = Color(0x9904060C), // rgba(4,6,12,0.6)
        ink = Color(0xFFECE6D8),
        inkMuted = Color(0xFF9A9586),
        rule = Color(0xFF2B3245),
        ruleStrong = Color(0xFF3E475C),
        ruleControl = Color(0xFF626E8A),
        ruleButton = Color(0xFF626E8A),
        primary = Color(0xFFE0836C),
        primaryHover = Color(0xFFEB9B87),
        primaryEdge = Color(0xFFE0836C),
        primaryInk = Color(0xFF1C0F0B),
        button = Color(0xFF171C2A),
        buttonHover = Color(0xFF0D1018),
        accent = Color(0xFFE0836C),
        accentHover = Color(0xFFEB9B87),
        accentInk = Color(0xFF1C0F0B),
        accentSoft = Color(0xFF33201D),
        indicator = Color(0xFFE0836C),
        focus = Color(0xFFE0836C),
        check = Color(0xFFE0836C),
        checkEdge = Color(0xFFE0836C),
        checkInk = Color(0xFF1C0F0B),
        highlight = Color(0xFFDFA74B),
        highlightSoft = Color(0xFF2E2515),
        gain = Color(0xFF64C99A),
        gainSoft = Color(0xFF142B23),
        loss = Color(0xFFE0836C),
        lossSoft = Color(0xFF321D19),
        lossInk = Color(0xFF1C0F0B),
        warning = Color(0xFFE0AA50),
        warningInk = Color(0xFF161816),
        warningSoft = Color(0xFF2C2414),
        error = Color(0xFFF08D7F),
        errorSoft = Color(0xFF331D1A),
        chartMain = Color(0xFFE0836C),
        chartCompare = Color(0xFFDFA74B),
        chart1 = Color(0xFFECE6D8),
        chart2 = Color(0xFFE0836C),
        chart3 = Color(0xFFDFA74B),
        chart4 = Color(0xFF64C99A),
        chart5 = Color(0xFF8AA4D6),
        chart6 = Color(0xFFC5A3D4),
        chartAreaFrom = Color(0x24ECE6D8), // rgba(236,230,216,0.14)
        chartAreaTo = Color(0x00ECE6D8),
        brand = Color(0xFF17223F),
        brandInk = Color(0xFFF4ECDC),
        brandInkMuted = Color(0xFFCFC7B4),
        brandInkSubtle = Color(0xFFA7A08F),
        brandLine = Color(0xFFC08A2A),
        brandIcon = Color(0xFFDFA74B),
        seal = Color(0xFF17223F),
        sealRing = Color(0xFFC08A2A),
        sealInk = Color(0xFFF4ECDC),
    )
}

/**
 * Shared Passbook scales (map §2.2/§2.3): every radius is 2px, the
 * total rule is 3px double, labels are uppercase mono with spread 1
 * (tracking-caps 0.08em), focus ring 2px, header 52px, spacing on a
 * 4px grid. Touch targets stay 48dp on Android even where the web
 * control is 28–40px — accessibility wins over pixel parity there.
 */
object PassbookScale {
    val Radius = 2.dp
    val FocusWidth = 2.dp
    val HeaderHeight = 52.dp
    val BottomNavHeight = 56.dp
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
