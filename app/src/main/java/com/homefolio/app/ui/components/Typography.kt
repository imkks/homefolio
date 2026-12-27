package com.homefolio.app.ui.components

import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.sp
import com.homefolio.app.R

/**
 * Bundled Midnight Champagne typefaces (see docs/fonts.md for sources,
 * versions, hashes and licences). Static weights instantiated from the
 * official variable fonts and subset to Latin + ₹▲▼—· etc., so screens get
 * deterministic rendering on every API level we ship (minSdk 26) with no
 * variable-font weight-selection quirks.
 *
 * Roles: [HomefolioSerif] display headlines and money figures,
 * [HomefolioSans] body/UI text, [HomefolioMono] codes, ISINs and labels.
 * Existing screens keep using HfType.Display/Body/Mono, which now delegate
 * to these families; new code may use either name.
 */

/** Source Serif 4 (opsz 24 instance): Regular + SemiBold. */
val HomefolioSerif: FontFamily = FontFamily(
    Font(R.font.source_serif_4_regular, FontWeight.Normal),
    Font(R.font.source_serif_4_semibold, FontWeight.SemiBold),
)

/** Inter (opsz 14 instance): Regular + Medium + SemiBold. */
val HomefolioSans: FontFamily = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
)

/**
 * IBM Plex Mono: Regular + Medium. Subsetting makes this a Modified Version
 * under the OFL and "Plex" is a Reserved Font Name, so the files' internal
 * font name is "Homefolio Mono" (see docs/fonts.md); the resource names keep
 * the upstream provenance.
 */
val HomefolioMono: FontFamily = FontFamily(
    Font(R.font.ibm_plex_mono_regular, FontWeight.Normal),
    Font(R.font.ibm_plex_mono_medium, FontWeight.Medium),
)

/**
 * OpenType tabular figures. Apply to any style that shows money, quantities
 * or percentages so digits align in columns and do not jitter while values
 * update. Source Serif 4 and Inter carry a real `tnum` feature (kept through
 * subsetting); IBM Plex Mono digits are fixed-width by design and the setting
 * is a harmless no-op there.
 */
const val HfTabularFigures: String = "tnum"

/**
 * Ready-made figure styles: family + tabular numbers, size/weight/colour left
 * to the call site via [TextStyle.copy]. Prefer these over hand-rolling
 * `fontFeatureSettings = "tnum"` so the feature string lives in one place.
 *
 * ```
 * Text(amount, style = HfFigureStyles.Serif.copy(
 *     fontSize = 34.sp, fontWeight = FontWeight.SemiBold, color = HfColors.Ivory))
 * ```
 */
/**
 * One line-box rule for every style in the app: no legacy font padding and
 * the first/last line trimmed to the font's own ascent/descent, so a text's
 * box is its glyphs, not glyphs plus air. This is what makes label/figure
 * rows baseline-align predictably and stops single-line text floating high
 * in chips, buttons and ledger rows. Line heights below are therefore
 * multiline leading only (~1.25–1.35x), never single-line box height.
 */
@OptIn(ExperimentalTextApi::class)
internal val HfPlatformTextStyle: PlatformTextStyle =
    PlatformTextStyle(includeFontPadding = false)

internal val HfLineHeightStyle: LineHeightStyle = LineHeightStyle(
    alignment = LineHeightStyle.Alignment.Center,
    trim = LineHeightStyle.Trim.Both,
)

object HfFigureStyles {
    /** Hero amounts and holding values. */
    val Serif: TextStyle = TextStyle(
        fontFamily = HomefolioSerif,
        fontFeatureSettings = HfTabularFigures,
        platformStyle = HfPlatformTextStyle,
        lineHeightStyle = HfLineHeightStyle,
    )

    /** Inline amounts, table cells, percentages in body text. */
    val Sans: TextStyle = TextStyle(
        fontFamily = HomefolioSans,
        fontFeatureSettings = HfTabularFigures,
        platformStyle = HfPlatformTextStyle,
        lineHeightStyle = HfLineHeightStyle,
    )

    /** Codes and labels with digits (ISINs, folio numbers, dates). */
    val Mono: TextStyle = TextStyle(
        fontFamily = HomefolioMono,
        fontFeatureSettings = HfTabularFigures,
        platformStyle = HfPlatformTextStyle,
        lineHeightStyle = HfLineHeightStyle,
    )
}

/**
 * The type scale: eight steps (36 / 28 / 24 / 18 / 15 / 14 / 13 / 12,
 * mono 11.5), two weights in practice (400/500, 600 only for figures and
 * titles), hierarchy from size and colour. Sentence case everywhere; no
 * uppercase tracked labels, no italic, no negative tracking below display
 * size. Figures are serif and tabular — the ledger voice. [DisplayFigure]
 * is reserved for the Summary hero (and Data Health's review count);
 * Detail, Tax and FirstRun heroes use [FigureLarge] so the Summary figure
 * stays the biggest in the app. Colour is left to the call site via
 * [TextStyle.copy]. Never set a raw `fontSize` at a call site — pick the
 * nearest step here instead.
 *
 * v0.3.4: the whole scale came down one notch after v0.3.3 felt oversized
 * on device. The unslop migration had collapsed the old hand-rolled
 * 12/13/14sp text up into 14/20 and 16/24 styles, so most rows grew in
 * both glyph size and line box. Sizes now sit at or below the pre-unslop
 * effective sizes, line heights are ~1.15x display, ~1.33–1.43x text (dark-surface leading), and every style trims
 * its line box (see [HfLineHeightStyle]) so alignment is by baseline,
 * not by accumulated padding.
 */
object HfTextStyles {
    /** The one big figure on a screen, e.g. net worth. Summary hero only. */
    val DisplayFigure: TextStyle = TextStyle(
        fontFamily = HomefolioSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 36.sp,
        lineHeight = 40.sp,
        letterSpacing = (-0.5).sp,
        fontFeatureSettings = HfTabularFigures,
        platformStyle = HfPlatformTextStyle,
        lineHeightStyle = HfLineHeightStyle,
    )

    /**
     * Hero figure for Detail, Tax and FirstRun screens: one step below
     * [DisplayFigure], serif and tabular like every ledger figure.
     */
    val FigureLarge: TextStyle = TextStyle(
        fontFamily = HomefolioSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 28.sp,
        lineHeight = 32.sp,
        letterSpacing = (-0.25).sp,
        fontFeatureSettings = HfTabularFigures,
        platformStyle = HfPlatformTextStyle,
        lineHeightStyle = HfLineHeightStyle,
    )

    /** Serif screen title. */
    val ScreenTitle: TextStyle = TextStyle(
        fontFamily = HomefolioSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 24.sp,
        lineHeight = 28.sp,
        platformStyle = HfPlatformTextStyle,
        lineHeightStyle = HfLineHeightStyle,
    )

    /** Serif section heading inside a card. */
    val SectionTitle: TextStyle = TextStyle(
        fontFamily = HomefolioSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 22.sp,
        platformStyle = HfPlatformTextStyle,
        lineHeightStyle = HfLineHeightStyle,
    )

    /** Row and card titles in the interface voice. */
    val CardTitle: TextStyle = TextStyle(
        fontFamily = HomefolioSans,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 20.sp,
        platformStyle = HfPlatformTextStyle,
        lineHeightStyle = HfLineHeightStyle,
    )

    val Body: TextStyle = TextStyle(
        fontFamily = HomefolioSans,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        platformStyle = HfPlatformTextStyle,
        lineHeightStyle = HfLineHeightStyle,
    )

    val BodySmall: TextStyle = TextStyle(
        fontFamily = HomefolioSans,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        platformStyle = HfPlatformTextStyle,
        lineHeightStyle = HfLineHeightStyle,
    )

    /** Labels, buttons, selected states. */
    val Label: TextStyle = TextStyle(
        fontFamily = HomefolioSans,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        platformStyle = HfPlatformTextStyle,
        lineHeightStyle = HfLineHeightStyle,
    )

    val Caption: TextStyle = TextStyle(
        fontFamily = HomefolioSans,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        platformStyle = HfPlatformTextStyle,
        lineHeightStyle = HfLineHeightStyle,
    )

    /** Ledger figure in a row: serif, tabular, right-aligned by callers. */
    val Figure: TextStyle = TextStyle(
        fontFamily = HomefolioSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 20.sp,
        fontFeatureSettings = HfTabularFigures,
        platformStyle = HfPlatformTextStyle,
        lineHeightStyle = HfLineHeightStyle,
    )

    /** Inline figure in body text: sans, tabular. */
    val FigureSmall: TextStyle = TextStyle(
        fontFamily = HomefolioSans,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 18.sp,
        fontFeatureSettings = HfTabularFigures,
        platformStyle = HfPlatformTextStyle,
        lineHeightStyle = HfLineHeightStyle,
    )

    /** Codes and masked identifiers. */
    val MonoCaption: TextStyle = TextStyle(
        fontFamily = HomefolioMono,
        fontWeight = FontWeight.Normal,
        fontSize = 11.5.sp,
        lineHeight = 16.sp,
        fontFeatureSettings = HfTabularFigures,
        platformStyle = HfPlatformTextStyle,
        lineHeightStyle = HfLineHeightStyle,
    )

    /**
     * Emphasised mono label: chart readouts, axis values that matter,
     * selected codes. Same size as [MonoCaption], one weight up.
     */
    val MonoLabel: TextStyle = TextStyle(
        fontFamily = HomefolioMono,
        fontWeight = FontWeight.Medium,
        fontSize = 11.5.sp,
        lineHeight = 16.sp,
        fontFeatureSettings = HfTabularFigures,
        platformStyle = HfPlatformTextStyle,
        lineHeightStyle = HfLineHeightStyle,
    )
}
