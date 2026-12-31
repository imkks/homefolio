package com.homefolio.app.ui.components

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.homefolio.app.ui.theme.PassbookPalette
import com.homefolio.app.ui.theme.PassbookPalettes
import com.homefolio.app.ui.theme.PassbookScale

/**
 * Design tokens: Chavanni web **Passbook** (khadi / indigo /
 * vermilion / marigold), light + dark, exact values in
 * `ui/theme/PassbookTokens.kt` (map Appendix A.1). Midnight
 * Champagne is superseded. Following the web exactly means gains
 * are GREEN (`--cv-gain` #1f5d43 / #64c99a) — the old no-green rule
 * is deliberately dropped, recorded here so nobody "fixes" it back
 * without a new direction from Keshav.
 *
 * [HfColors] keeps the legacy role names every existing screen
 * already reads, but each is a getter onto the live [PassbookPalette]
 * held in snapshot state: reading a colour in composition (or in a
 * draw lambda) subscribes that scope, so flipping System/Light/Dark
 * repaints untouched screens too, with no call-site changes outside
 * this part's ownership. New code should read the palette directly
 * via `LocalPassbook.current` and use web role names.
 *
 * Legacy role mapping (web has exactly two ink roles, so Secondary
 * and MutedSlate both land on ink-muted; size/weight carry the
 * hierarchy the old ramp carried by colour):
 * Background=surface, Raised=surface-raised, Higher=surface-sunken,
 * Ivory=ink, Champagne=accent (vermilion), ChampagneTint=accent-soft,
 * Hairline=rule, LossRose=loss, Segment*=chart-1…6.
 */
object HfColors {
    private val paletteState = mutableStateOf(PassbookPalettes.Light)

    /** The live palette. Snapshot-backed; safe to read anywhere. */
    val palette: PassbookPalette get() = paletteState.value

    /** Called by PassbookTheme (and once pre-composition by the shell). */
    fun applyPalette(next: PassbookPalette) {
        if (paletteState.value != next) paletteState.value = next
    }

    val Background: Color get() = palette.surface
    val Raised: Color get() = palette.surfaceRaised
    val Higher: Color get() = palette.surfaceSunken
    val Ivory: Color get() = palette.ink
    val Secondary: Color get() = palette.inkMuted
    val MutedSlate: Color get() = palette.inkMuted
    val Champagne: Color get() = palette.accent
    val ChampagneTint: Color get() = palette.accentSoft
    val Hairline: Color get() = palette.rule
    val LossRose: Color get() = palette.loss
    val LossInk: Color get() = palette.lossInk
    val OnChampagne: Color get() = palette.accentInk

    // Ink & Marigold semantic roles (see ui/theme/InkMarigold.kt).
    // Primary is the bright marigold fill; Champagne/accent is the
    // text-safe accent. Never use the fill as text on paper.
    val Primary: Color get() = palette.primary
    val OnPrimary: Color get() = palette.primaryInk
    val AccentText: Color get() = palette.accent
    val AccentFill: Color get() = palette.primary
    val OnAccentFill: Color get() = palette.primaryInk

    // Web semantic tones, named as on the web for new code.
    val Gain: Color get() = palette.gain
    val GainSoft: Color get() = palette.gainSoft
    val Loss: Color get() = palette.loss
    val LossSoft: Color get() = palette.lossSoft
    val Warning: Color get() = palette.warning
    val WarningSoft: Color get() = palette.warningSoft
    val Highlight: Color get() = palette.highlight
    val HighlightSoft: Color get() = palette.highlightSoft
    val AccentSoft: Color get() = palette.accentSoft
    val RuleStrong: Color get() = palette.ruleStrong
    val Sunken: Color get() = palette.surfaceSunken
    val Track: Color get() = palette.surfaceTrack
    val Indicator: Color get() = palette.indicator
    val ChartMain: Color get() = palette.chartMain
    val ChartCompare: Color get() = palette.chartCompare

    // Chart / asset-mix segments: web chart-1…6 (chart-4 is green).
    val SegmentIvory: Color get() = palette.chart1
    val SegmentSlate: Color get() = palette.chart5
    val SegmentMauve: Color get() = palette.chart6
    val SegmentRose: Color get() = palette.chart2
    val SegmentSand: Color get() = palette.chart3
    val SegmentPlum: Color get() = palette.chart4

    /** Interactive outline (WCAG 1.4.11): web rule-control. */
    val Outline: Color get() = palette.ruleControl

    /** Text/icons on an accent-soft wash. */
    val OnChampagneWash: Color get() = palette.ink

    /** Chart ledger grid rules, quieter than a [Hairline] divider. */
    val GridLine: Color get() = palette.rule.copy(alpha = 0.55f)

    /** Barely-there ink wash under a chart line (web chart-area). */
    val IvoryWash: Color get() = palette.chartAreaFrom
}

/**
 * Bundled families, identical to the web Passbook stack (map §2.3):
 * Inter text, Source Serif 4 display, IBM Plex Mono code/label.
 * For text use HfTextStyles: every style carries tabular numbers
 * ("tnum") by default, so figures align in ledger columns.
 */
object HfType {
    val Display: FontFamily = HomefolioSerif
    val Body: FontFamily = HomefolioSans
    val Mono: FontFamily = HomefolioMono
}

/** Spacing on the web 4px grid; page padding 16 phone / 24 sm+. */
object HfSpace {
    val Xs = 4.dp
    val Sm = 8.dp
    val Md = 12.dp
    val Lg = 16.dp
    val Xl = 20.dp
    val Xxl = 24.dp
    val Xxxl = 32.dp
    val CardPadding = 16.dp

    /** Between major sections on a screen (web space-y-5 = 20). */
    val SectionGap = 20.dp
}

/**
 * Passbook corners: everything 2dp (control/field/card/box/popup/
 * item/track/badge), total rule 3px double. The old double-arch
 * radii are gone; the arch mark itself remains only as the brand
 * seal glyph until the BrandMark port replaces it.
 */
object HfShape {
    val CardRadius = 16.dp
    val HeroRadius = 16.dp

    /** Arch hero top radius; the arch itself is ArchHeroShape. */
    val ArchTopRadius = 72.dp
    val ControlRadius = PassbookScale.Radius
    val SmallRadius = PassbookScale.Radius

    /** Range/filter chips are pills (one component, SPEC-FIXES §4). */
    val PillRadius = 999.dp
    val DialogRadius = 24.dp
    val DialogMaxWidth = 520.dp
    val BarRadius = 999.dp

    /** Reading column for non-Summary screens; Summary widens in shell. */
    val ContentMaxWidth = 640.dp
    val PageMargin = 20.dp
    val MinTouchTarget = PassbookScale.MinTouchTarget
    val IconSize = 20.dp
    val ArchMarkSmall = 28.dp
    val ArchMarkMedium = 40.dp
    val ArchMarkLarge = 48.dp
}

/**
 * Motion (MOTION.md): EaseOutQuint enter, EaseInOut move, EaseIn
 * exit (exit faster than enter). Frequency gate: frequent actions
 * are near-instant; sheets standard; nothing loops or pulses.
 */
object HfMotion {
    val Easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
    val MoveEasing = CubicBezierEasing(0.42f, 0f, 0.2f, 1f)
    val ExitEasing = CubicBezierEasing(0.4f, 0f, 1f, 1f)
    const val FastMs = PassbookScale.MotionFastMs
    const val DurationMs = PassbookScale.MotionBaseMs
    const val EntranceMs = PassbookScale.MotionBaseMs
    const val SlowMs = PassbookScale.MotionSlowMs
}
