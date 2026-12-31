package com.homefolio.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfTextStyles

/** Live Passbook palette for new code (web role names). */
val LocalPassbook = compositionLocalOf { PassbookPalettes.Light }

/** Live look (Passbook / Graphite / High contrast) for pickers. */
val LocalThemeLook = compositionLocalOf { ThemeLook.Passbook }

/**
 * Passbook theme root (map §2.1 layer 3): resolves System/Light/Dark
 * to a palette, publishes it as [LocalPassbook], bridges it into the
 * legacy [HfColors] getters so untouched screens repaint in the same
 * mode, and maps roles onto Material3 so dialogs/menus/fields speak
 * Passbook instead of Material defaults. Card/button shadows are
 * `none` in Passbook; raised/overlay shadows exist on web but
 * Compose elevation is left flat here — borders carry separation.
 */
@Composable
fun PassbookTheme(
    mode: ThemeMode = ThemeMode.System,
    look: ThemeLook = ThemeLook.Passbook,
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val dark = when (mode) {
        ThemeMode.System -> systemDark
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
    }
    val palette = look.palette(dark)
    SideEffect { HfColors.applyPalette(palette) }
    val colorScheme = remember(palette) {
        if (palette.dark) {
            darkColorScheme(
                primary = palette.primary,
                onPrimary = palette.primaryInk,
                primaryContainer = palette.accentSoft,
                onPrimaryContainer = palette.ink,
                inversePrimary = palette.primaryInk,
                secondary = palette.highlight,
                onSecondary = palette.highlightSoft,
                secondaryContainer = palette.highlightSoft,
                onSecondaryContainer = palette.ink,
                tertiary = palette.chart5,
                onTertiary = palette.surfaceRaised,
                tertiaryContainer = palette.surfaceSunken,
                onTertiaryContainer = palette.ink,
                background = palette.surface,
                onBackground = palette.ink,
                surface = palette.surfaceRaised,
                onSurface = palette.ink,
                surfaceVariant = palette.surfaceSunken,
                onSurfaceVariant = palette.inkMuted,
                surfaceTint = palette.surfaceRaised,
                inverseSurface = palette.ink,
                inverseOnSurface = palette.surface,
                surfaceDim = palette.surfaceSunken,
                surfaceBright = palette.surfaceRaised,
                surfaceContainerLowest = palette.surfaceSunken,
                surfaceContainerLow = palette.surface,
                surfaceContainer = palette.surfaceRaised,
                surfaceContainerHigh = palette.surfaceRaised,
                surfaceContainerHighest = palette.surfaceRaised,
                outline = palette.ruleControl,
                outlineVariant = palette.rule,
                error = palette.error,
                onError = palette.lossInk,
                errorContainer = palette.errorSoft,
                onErrorContainer = palette.ink,
                scrim = palette.scrim,
            )
        } else {
            lightColorScheme(
                primary = palette.primary,
                onPrimary = palette.primaryInk,
                primaryContainer = palette.accentSoft,
                onPrimaryContainer = palette.ink,
                inversePrimary = palette.primaryInk,
                secondary = palette.highlight,
                onSecondary = palette.highlightSoft,
                secondaryContainer = palette.highlightSoft,
                onSecondaryContainer = palette.ink,
                tertiary = palette.chart5,
                onTertiary = palette.surfaceRaised,
                tertiaryContainer = palette.surfaceSunken,
                onTertiaryContainer = palette.ink,
                background = palette.surface,
                onBackground = palette.ink,
                surface = palette.surfaceRaised,
                onSurface = palette.ink,
                surfaceVariant = palette.surfaceSunken,
                onSurfaceVariant = palette.inkMuted,
                surfaceTint = palette.surfaceRaised,
                inverseSurface = palette.ink,
                inverseOnSurface = palette.surface,
                surfaceDim = palette.surfaceSunken,
                surfaceBright = palette.surfaceRaised,
                surfaceContainerLowest = palette.surfaceRaised,
                surfaceContainerLow = palette.surface,
                surfaceContainer = palette.surfaceRaised,
                surfaceContainerHigh = palette.surfaceSunken,
                surfaceContainerHighest = palette.surfaceSunken,
                outline = palette.ruleControl,
                outlineVariant = palette.rule,
                error = palette.error,
                onError = palette.lossInk,
                errorContainer = palette.errorSoft,
                onErrorContainer = palette.ink,
                scrim = palette.scrim,
            )
        }
    }
    val typography = remember(palette) {
        Typography(
            displayLarge = HfTextStyles.DisplayFigure.copy(color = palette.ink),
            displayMedium = HfTextStyles.FigureLarge.copy(color = palette.ink),
            displaySmall = HfTextStyles.ScreenTitle.copy(color = palette.ink),
            headlineLarge = HfTextStyles.ScreenTitle.copy(color = palette.ink),
            headlineMedium = HfTextStyles.ScreenTitle.copy(color = palette.ink),
            headlineSmall = HfTextStyles.SectionTitle.copy(color = palette.ink),
            titleLarge = HfTextStyles.SectionTitle.copy(color = palette.ink),
            titleMedium = HfTextStyles.CardTitle.copy(color = palette.ink),
            titleSmall = HfTextStyles.Input.copy(color = palette.ink),
            bodyLarge = HfTextStyles.Body.copy(color = palette.ink),
            bodyMedium = HfTextStyles.Body.copy(color = palette.ink),
            bodySmall = HfTextStyles.BodySmall.copy(color = palette.inkMuted),
            labelLarge = HfTextStyles.Label.copy(color = palette.ink),
            labelMedium = HfTextStyles.Label.copy(color = palette.ink),
            labelSmall = HfTextStyles.Caption.copy(color = palette.inkMuted),
        )
    }
    val shapes = remember(look) {
        val tokens = look.tokens
        Shapes(
            extraSmall = RoundedCornerShape(tokens.radiusItem),
            small = RoundedCornerShape(tokens.radiusField),
            medium = RoundedCornerShape(tokens.radiusBox),
            large = RoundedCornerShape(tokens.radiusCard),
            extraLarge = RoundedCornerShape(tokens.radiusPopup),
        )
    }
    // Semantic Ink & Marigold tokens: exact for the default look,
    // derived from the palette for Graphite / High contrast.
    val inkTokens = remember(look, dark, palette) {
        when (look) {
            ThemeLook.Passbook -> if (dark) InkTokens.Dark else InkTokens.Light
            else -> InkTokens.fromPalette(palette)
        }
    }
    CompositionLocalProvider(
        LocalPassbook provides palette,
        LocalThemeLook provides look,
        LocalInkMarigold provides inkTokens,
    ) {
        MaterialTheme(colorScheme = colorScheme, typography = typography, shapes = shapes) {
            content()
        }
    }
}
