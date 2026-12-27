package com.homefolio.app.ui.components

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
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
object HfFigureStyles {
    /** Hero amounts and holding values. */
    val Serif: TextStyle = TextStyle(
        fontFamily = HomefolioSerif,
        fontFeatureSettings = HfTabularFigures,
    )

    /** Inline amounts, table cells, percentages in body text. */
    val Sans: TextStyle = TextStyle(
        fontFamily = HomefolioSans,
        fontFeatureSettings = HfTabularFigures,
    )

    /** Codes and labels with digits (ISINs, folio numbers, dates). */
    val Mono: TextStyle = TextStyle(
        fontFamily = HomefolioMono,
        fontFeatureSettings = HfTabularFigures,
    )
}

/**
 * The type scale: eight steps (40 / 32 / 28 / 20 / 16 / 15 / 14 / 12),
 * two weights in practice (400/500, 600 only for figures and titles),
 * hierarchy from size and colour. Sentence case everywhere; no uppercase
 * tracked labels, no italic, no negative tracking below display size.
 * Figures are serif and tabular — the ledger voice. [DisplayFigure] is
 * reserved for the one Summary hero; Detail, Tax and FirstRun heroes use
 * [FigureLarge] so the Summary figure stays the biggest in the app.
 * Colour is left to the call site via [TextStyle.copy]. Never set a raw
 * `fontSize` at a call site — pick the nearest step here instead.
 */
object HfTextStyles {
    /** The one big figure on a screen, e.g. net worth. Summary hero only. */
    val DisplayFigure: TextStyle = TextStyle(
        fontFamily = HomefolioSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 40.sp,
        lineHeight = 44.sp,
        letterSpacing = (-0.5).sp,
        fontFeatureSettings = HfTabularFigures,
    )

    /**
     * Hero figure for Detail, Tax and FirstRun screens: one step below
     * [DisplayFigure], serif and tabular like every ledger figure.
     */
    val FigureLarge: TextStyle = TextStyle(
        fontFamily = HomefolioSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 32.sp,
        lineHeight = 36.sp,
        letterSpacing = (-0.25).sp,
        fontFeatureSettings = HfTabularFigures,
    )

    /** Serif screen title. */
    val ScreenTitle: TextStyle = TextStyle(
        fontFamily = HomefolioSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 28.sp,
        lineHeight = 32.sp,
    )

    /** Serif section heading inside a card. */
    val SectionTitle: TextStyle = TextStyle(
        fontFamily = HomefolioSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 24.sp,
    )

    /** Row and card titles in the interface voice. */
    val CardTitle: TextStyle = TextStyle(
        fontFamily = HomefolioSans,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 24.sp,
    )

    val Body: TextStyle = TextStyle(
        fontFamily = HomefolioSans,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp,
    )

    val BodySmall: TextStyle = TextStyle(
        fontFamily = HomefolioSans,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    )

    /** Labels, buttons, selected states. */
    val Label: TextStyle = TextStyle(
        fontFamily = HomefolioSans,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    )

    val Caption: TextStyle = TextStyle(
        fontFamily = HomefolioSans,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    )

    /** Ledger figure in a row: serif, tabular, right-aligned by callers. */
    val Figure: TextStyle = TextStyle(
        fontFamily = HomefolioSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 24.sp,
        fontFeatureSettings = HfTabularFigures,
    )

    /** Inline figure in body text: sans, tabular. */
    val FigureSmall: TextStyle = TextStyle(
        fontFamily = HomefolioSans,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 20.sp,
        fontFeatureSettings = HfTabularFigures,
    )

    /** Codes and masked identifiers. */
    val MonoCaption: TextStyle = TextStyle(
        fontFamily = HomefolioMono,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontFeatureSettings = HfTabularFigures,
    )

    /**
     * Emphasised mono label: chart readouts, axis values that matter,
     * selected codes. Same size as [MonoCaption], one weight up.
     */
    val MonoLabel: TextStyle = TextStyle(
        fontFamily = HomefolioMono,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontFeatureSettings = HfTabularFigures,
    )
}
