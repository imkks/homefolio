package com.homefolio.app.ui.theme

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import kotlin.math.pow

/**
 * Ink & Marigold semantic tokens (redesign 31 Dec 2026, SPEC-FIXES.md
 * hierarchy: SPEC-FIXES > DESIGN > MOTION > mocks). The household
 * bahi-khata ledger: warm ink on paper, one marigold lamp. No green
 * anywhere in this look — gains are marigold with ▲, losses muted
 * rose with ▼, rose reserved for loss / destructive / reconciliation
 * mismatch, warnings are a marigold dot or outline with ink text.
 *
 * This is the semantic layer new code reads ([LocalInkMarigold]).
 * The legacy [PassbookPalette] role set is mapped onto these tokens
 * in PassbookTokens.kt so every existing screen repaints without
 * call-site changes:
 *
 *   surface = background, surfaceRaised = surface,
 *   surfaceSunken/surfaceTrack = raised, ink = text,
 *   inkMuted = secondary, rule = hairline,
 *   primary/indicator = accentFill, primaryInk = onAccentFill,
 *   accent/highlight/gain/warning = accentText, loss/error = loss,
 *   chartMain = chartLine, chartCompare = muted (never indigo).
 *
 * Graphite and High contrast keep their exact web palettes (stated
 * choice, Phase 2A): they are alternate looks, and for them the
 * semantic tokens derive from their palette via [fromPalette] so
 * new components still work. Whether the alternate looks survive
 * past Phase 2 is a product call, not silently decided here.
 */
data class InkTokens(
    val dark: Boolean,
    val background: Color,
    val surface: Color,
    val raised: Color,
    val hairline: Color,
    val text: Color,
    val secondary: Color,
    val muted: Color,
    /** Text-safe accent (links, selected labels, gain figures). */
    val accent: Color,
    /** Accent as text on background/surface; same family as [accent]. */
    val accentText: Color,
    /** Bright marigold fill (primary buttons, selected chips, ticks). */
    val accentFill: Color,
    /** Text on [accent]. */
    val onAccent: Color,
    /** Text on [accentFill]. */
    val onAccentFill: Color,
    val loss: Color,
    /** Information text only — never a chart series. */
    val info: Color,
    /** Gain is accentText with ▲; kept named so call sites say why. */
    val gain: Color,
    val chartLine: Color,
    /** Area wash under the chart line, as a solid alpha colour. */
    val chartWash: Color,
    val chartGrid: Color,
) {
    companion object {
        val Dark = InkTokens(
            dark = true,
            background = Color(0xFF161210),
            surface = Color(0xFF211A16),
            raised = Color(0xFF2A211B),
            hairline = Color(0xFF3A2E25),
            text = Color(0xFFF5EDE0),
            secondary = Color(0xFFC9BBA6),
            muted = Color(0xFFA08E76),
            accent = Color(0xFFE8A33D),
            accentText = Color(0xFFF0B45A),
            accentFill = Color(0xFFE8A33D),
            onAccent = Color(0xFF241503),
            onAccentFill = Color(0xFF241503),
            loss = Color(0xFFE58A97),
            info = Color(0xFFA9B6E8),
            gain = Color(0xFFF0B45A),
            chartLine = Color(0xFFF0B45A),
            // accentFill at 16% over background (SPEC-FIXES §4).
            chartWash = Color(0x29E8A33D),
            chartGrid = Color(0xFF3A2E25),
        )

        val Light = InkTokens(
            dark = false,
            background = Color(0xFFFAF6EE),
            surface = Color(0xFFFFFFFF),
            raised = Color(0xFFF3EBDC),
            hairline = Color(0xFFE3D7C3),
            text = Color(0xFF221A12),
            secondary = Color(0xFF5C4F3E),
            muted = Color(0xFF75654F),
            accent = Color(0xFF8F5808),
            accentText = Color(0xFF8F5808),
            accentFill = Color(0xFFE8A33D),
            onAccent = Color(0xFFFFF8EC),
            onAccentFill = Color(0xFF241503),
            loss = Color(0xFF9E3548),
            info = Color(0xFF35477E),
            gain = Color(0xFF8F5808),
            chartLine = Color(0xFF8F5808),
            // accentFill at 18% over paper (SPEC-FIXES §4).
            chartWash = Color(0x2EE8A33D),
            chartGrid = Color(0xFFE3D7C3),
        )

        /**
         * Semantic view of a non-Ink palette (Graphite / High
         * contrast), so components reading [LocalInkMarigold] never
         * need a look branch. Accent-as-text and accent-as-fill are
         * the palette's accent/primary split.
         */
        fun fromPalette(palette: PassbookPalette): InkTokens = InkTokens(
            dark = palette.dark,
            background = palette.surface,
            surface = palette.surfaceRaised,
            raised = palette.surfaceSunken,
            hairline = palette.rule,
            text = palette.ink,
            secondary = palette.inkMuted,
            muted = palette.inkMuted,
            accent = palette.accent,
            accentText = palette.accent,
            accentFill = palette.primary,
            onAccent = palette.accentInk,
            onAccentFill = palette.primaryInk,
            loss = palette.loss,
            info = palette.chart5,
            gain = palette.gain,
            chartLine = palette.chartMain,
            chartWash = palette.chartAreaFrom,
            chartGrid = palette.rule,
        )
    }
}

/** Live Ink & Marigold semantic tokens for new code. */
val LocalInkMarigold = compositionLocalOf { InkTokens.Light }

/**
 * Type scale (SPEC-FIXES §3): hero 34 / title 22 / section 16 /
 * body 14 / caption 12 / micro 11 minimum. Serif is for the hero
 * figure and screen titles only; section titles are sans semibold.
 * Sentence case everywhere, no tracked uppercase.
 *
 * Named exception: the dense 13sp step ([Dense]) is retained for
 * list body / labels / inline figures. Collapsing it into body 14
 * in the same change as the shell would reflow every dense screen
 * at once (the big-fonts complaint); it is one named step, not
 * call-site sizes, and Phase 2B decides whether it survives.
 */
object HfTypeScale {
    val Hero: TextUnit = 34.sp
    val HeroLine: TextUnit = 42.sp
    val Title: TextUnit = 22.sp
    val TitleLine: TextUnit = 30.sp
    val Section: TextUnit = 16.sp
    val SectionLine: TextUnit = 24.sp
    val Body: TextUnit = 14.sp
    val BodyLine: TextUnit = 22.sp
    val Dense: TextUnit = 13.sp
    val DenseLine: TextUnit = 20.sp
    val Caption: TextUnit = 12.sp
    val CaptionLine: TextUnit = 18.sp
    val Micro: TextUnit = 11.sp
    val MicroLine: TextUnit = 16.sp
}

/**
 * Motion tokens (MOTION.md round-3): frequency gate first — tab
 * switches, scroll, scope taps, range chips and the eye are
 * near-instant; sheets/dialogs standard; onboarding and import
 * success are the only delight budget. Nothing loops or pulses.
 * Rolling digits: scope change and first show only, 400ms ceiling;
 * price sync crossfades once and never rolls.
 */
object HfMotionTokens {
    const val MicroMs: Int = 140
    const val SheetEnterMs: Int = 280
    const val SheetExitMs: Int = 190
    const val HeroFigureMs: Int = 400
    const val ChartDrawMs: Int = 600
    const val CrossfadeMs: Int = 180
}

/** WCAG relative luminance of an sRGB colour (alpha ignored). */
fun relativeLuminance(color: Color): Double {
    fun channel(value: Float): Double {
        val c = value.toDouble()
        return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    }
    return 0.2126 * channel(color.red) +
        0.7152 * channel(color.green) +
        0.0722 * channel(color.blue)
}

/** WCAG contrast ratio between two colours, 1.0..21.0. */
fun contrastRatio(foreground: Color, background: Color): Double {
    val a = relativeLuminance(foreground)
    val b = relativeLuminance(background)
    val lighter = maxOf(a, b)
    val darker = minOf(a, b)
    return (lighter + 0.05) / (darker + 0.05)
}
