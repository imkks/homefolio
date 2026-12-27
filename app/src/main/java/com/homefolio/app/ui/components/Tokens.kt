package com.homefolio.app.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp

/**
 * Midnight Champagne design tokens. Direction: a private family wealth
 * ledger kept at home on the phone — calm, exact, warm; ink, ledger paper
 * at night, brass. Flat colour only, no gradients, no green anywhere:
 * gains are champagne with ▲/+, losses muted rose with ▼/−.
 *
 * One tinted neutral ramp (ink-navy → raised → higher → hairline), three
 * text roles (ivory, secondary, muted slate) and one accent (champagne),
 * used rarely: primary action, selection, the figure that matters.
 * Contrast on Raised: ivory 15.1:1, secondary 6.8:1, muted slate 4.7:1,
 * champagne 7.6:1, loss rose 5.3:1 — all pass WCAG AA for text.
 */
object HfColors {
    val Background = Color(0xFF0B1020)
    val Raised = Color(0xFF141A2E)
    val Higher = Color(0xFF1A2138)
    val Ivory = Color(0xFFF4EFE6)
    val Secondary = Color(0xFFA8A29A)
    val MutedSlate = Color(0xFF7E8698)
    val Champagne = Color(0xFFC9A86A)
    val ChampagneTint = Color(0xFF2A2438)
    val Hairline = Color(0xFF262E47)
    val LossRose = Color(0xFFC47A7A)
    val OnChampagne = Color(0xFF14100A)

    // Chart / asset-mix segments. Never green, teal, mint, lime or sage.
    val SegmentIvory = Color(0xFFEDE6D6)
    val SegmentSlate = Color(0xFF5E6880)
    val SegmentMauve = Color(0xFF8A7A8C)

    // Named alpha colours. Use these instead of ad-hoc `.copy(alpha = …)`
    // at call sites, so every translucent surface is a deliberate token.
    /** Chart ledger grid rules, quieter than a [Hairline] divider. */
    val GridLine = Hairline.copy(alpha = 0.55f)

    /** Behind dialogs and sheets: the page ink, dimmed further. */
    val Scrim = Background.copy(alpha = 0.72f)

    /** Champagne wash for selected rows and chart scrub highlights. */
    val ChampagneSoft = Champagne.copy(alpha = 0.12f)

    /** Barely-there ivory wash under the LineChart line. Flat, no gradient. */
    val IvoryWash = Ivory.copy(alpha = 0.04f)

    /** Muted-rose wash behind destructive confirmations and warnings. */
    val LossRoseSoft = LossRose.copy(alpha = 0.16f)
}

/**
 * Bundled families (see Typography.kt and docs/fonts.md): Source Serif 4 for
 * display/figures, Inter for body, IBM Plex Mono for codes. For money and
 * other figures use HfFigureStyles / HfTextStyles, which add tabular
 * numbers ("tnum") so ledger columns align.
 */
object HfType {
    val Display: FontFamily = HomefolioSerif
    val Body: FontFamily = HomefolioSans
    val Mono: FontFamily = HomefolioMono
}

/**
 * Spacing on a strict 4dp grid. Space inside a group is smaller than space
 * between groups; page edges are 20dp, card padding 20dp, rows 12dp.
 * [SectionGap] separates sections on a screen, [HeroGap] gives the one
 * hero figure its air — use these instead of stacking spacers.
 */
object HfSpace {
    val Xs = 4.dp
    val Sm = 8.dp
    val Md = 12.dp
    val Lg = 16.dp
    val Xl = 20.dp
    val Xxl = 24.dp
    val Xxxl = 32.dp
    val Page = 20.dp
    val CardPadding = 20.dp

    /** Between major sections on a screen. */
    val SectionGap = 28.dp

    /** Around the hero figure / arch mark at the top of a screen. */
    val HeroGap = 40.dp
}

/**
 * Nested radii: cards 16, controls 12, small insets 8, chips pill (and
 * only chips). The hero card and dialogs keep the signature double-arch
 * top corners at 32 over a 16 bottom.
 */
object HfShape {
    val CardRadius = 16.dp
    val HeroRadius = 16.dp
    val ArchTopRadius = 32.dp
    val ControlRadius = 12.dp

    /** Small insets: thumbnails, inline fields, nested wells. */
    val SmallRadius = 8.dp

    /** Chips and progress tracks only — never cards or buttons. */
    val PillRadius = 999.dp

    /** Dialog bottom corners; the top corners use [ArchTopRadius]. */
    val DialogRadius = 16.dp
    val PageMargin = 20.dp
    val MinTouchTarget = 48.dp
    val IconSize = 20.dp
}

/** One easing, two durations. Motion explains; it never loops or bounces. */
object HfMotion {
    val Easing = FastOutSlowInEasing
    const val DurationMs = 240
    const val EntranceMs = 280
}

/** Single entry point to the token set for new code. */
object HfTokens {
    val colors = HfColors
    val type = HfType
    val space = HfSpace
    val shape = HfShape
    val motion = HfMotion
}
