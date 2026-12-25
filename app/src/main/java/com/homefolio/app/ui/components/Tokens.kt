package com.homefolio.app.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp

/**
 * Midnight Champagne tokens (see DESIGN.md). Flat colour only, no gradients,
 * no green anywhere: gains are champagne with ▲/+, losses rose with ▼/−.
 * Defined here so feature screens do not depend on the shell theme stream;
 * values match the design system exactly.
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
}

/**
 * Bundled families (see Typography.kt and docs/fonts.md): Source Serif 4 for
 * display/figures, Inter for body, IBM Plex Mono for codes/labels. For money
 * and other figures use HfFigureStyles, which adds tabular numbers ("tnum").
 */
object HfType {
    val Display: FontFamily = HomefolioSerif
    val Body: FontFamily = HomefolioSans
    val Mono: FontFamily = HomefolioMono
}

object HfShape {
    val CardRadius = 22.dp
    val HeroRadius = 24.dp
    val ArchTopRadius = 36.dp
    val PageMargin = 20.dp
    val MinTouchTarget = 48.dp
}
