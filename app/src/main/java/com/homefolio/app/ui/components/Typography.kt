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
 * Bundled Passbook typefaces (web stack: Inter / Source Serif 4 / IBM Plex Mono) (see docs/fonts.md for sources,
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

/**
 * The type scale: eight steps (36 / 28 / 24 / 18 / 15 / 14 / 13 / 12,
 * mono 11.5), two weights in practice (400/500, 600 only for figures and
 * titles), hierarchy from size and colour. Sentence case everywhere; no
 * uppercase tracked labels, no italic, no negative tracking below display
 * size. Figures are serif and tabular — the ledger voice. [DisplayFigure]
 * is reserved for the Summary hero only;
 * Detail, Tax and FirstRun heroes use [FigureLarge] so the Summary figure
 * stays the biggest in the app. Colour is left to the call site via
 * [TextStyle.copy]. Never set a raw `fontSize` at a call site — pick the
 * nearest step here instead.
 *
 * Roles, so adjacent steps are not interchangeable: [Body] 14 is the
 * primary reading size (paragraphs, ledger labels); [BodySmall] 13 is
 * the dense/list body — de facto the most-used style — for supporting
 * lines and dense rows, not a smaller paragraph; [CardTitle] 15 SemiBold
 * is every row/card title, always SemiBold (never overridden to Medium,
 * which made the same role weigh differently per screen). Tabular
 * numerals are on in every style, not opt-in per figure.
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
        fontSize = 40.sp,
        lineHeight = 48.sp,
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
        fontSize = 32.sp,
        lineHeight = 40.sp,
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
        lineHeight = 32.sp,
        fontFeatureSettings = HfTabularFigures,
        platformStyle = HfPlatformTextStyle,
        lineHeightStyle = HfLineHeightStyle,
    )

    /** Serif section heading inside a card. */
    val SectionTitle: TextStyle = TextStyle(
        fontFamily = HomefolioSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 24.sp,
        fontFeatureSettings = HfTabularFigures,
        platformStyle = HfPlatformTextStyle,
        lineHeightStyle = HfLineHeightStyle,
    )

    /** Row and card titles in the interface voice. Always SemiBold. */
    val CardTitle: TextStyle = TextStyle(
        fontFamily = HomefolioSans,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 22.sp,
        fontFeatureSettings = HfTabularFigures,
        platformStyle = HfPlatformTextStyle,
        lineHeightStyle = HfLineHeightStyle,
    )

    /** Text entered in fields: CardTitle size, Normal weight — decided once. */
    val Input: TextStyle = TextStyle(
        fontFamily = HomefolioSans,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 22.sp,
        fontFeatureSettings = HfTabularFigures,
        platformStyle = HfPlatformTextStyle,
        lineHeightStyle = HfLineHeightStyle,
    )

    /** Primary reading size: paragraphs and ledger-row labels. */
    val Body: TextStyle = TextStyle(
        fontFamily = HomefolioSans,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 22.sp,
        fontFeatureSettings = HfTabularFigures,
        platformStyle = HfPlatformTextStyle,
        lineHeightStyle = HfLineHeightStyle,
    )

    /** Dense/list body: supporting lines and dense rows (de facto body). */
    val BodySmall: TextStyle = TextStyle(
        fontFamily = HomefolioSans,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 20.sp,
        fontFeatureSettings = HfTabularFigures,
        platformStyle = HfPlatformTextStyle,
        lineHeightStyle = HfLineHeightStyle,
    )

    /** Labels, buttons, selected states. SemiBold, decided once — no call-site weight overrides. */
    val Label: TextStyle = TextStyle(
        fontFamily = HomefolioSans,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 20.sp,
        fontFeatureSettings = HfTabularFigures,
        platformStyle = HfPlatformTextStyle,
        lineHeightStyle = HfLineHeightStyle,
    )

    val Caption: TextStyle = TextStyle(
        fontFamily = HomefolioSans,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.1.sp,
        fontFeatureSettings = HfTabularFigures,
        platformStyle = HfPlatformTextStyle,
        lineHeightStyle = HfLineHeightStyle,
    )

    /** Ledger figure in a row: serif, tabular, right-aligned by callers. */
    val Figure: TextStyle = TextStyle(
        fontFamily = HomefolioSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontFeatureSettings = HfTabularFigures,
        platformStyle = HfPlatformTextStyle,
        lineHeightStyle = HfLineHeightStyle,
    )

    /** Inline figure in body text: sans, tabular. */
    val FigureSmall: TextStyle = TextStyle(
        fontFamily = HomefolioSans,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 20.sp,
        fontFeatureSettings = HfTabularFigures,
        platformStyle = HfPlatformTextStyle,
        lineHeightStyle = HfLineHeightStyle,
    )

    /** Codes and masked identifiers. */
    val MonoCaption: TextStyle = TextStyle(
        fontFamily = HomefolioMono,
        fontWeight = FontWeight.Normal,
        fontSize = 11.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.1.sp,
        fontFeatureSettings = HfTabularFigures,
        platformStyle = HfPlatformTextStyle,
        lineHeightStyle = HfLineHeightStyle,
    )

    /**
     * Web `.cv-eyebrow`: label font (IBM Plex Mono), 2xs 10/14,
     * uppercase, tracking-caps 0.08em. Callers pass already-upper
     * text or rely on this style's casing via [String.uppercase]
     * at the call site — Compose TextStyle has no text-transform.
     */
    val Eyebrow: TextStyle = TextStyle(
        fontFamily = HomefolioMono,
        fontWeight = FontWeight.Medium,
        fontSize = 10.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.8.sp,
        fontFeatureSettings = HfTabularFigures,
        platformStyle = HfPlatformTextStyle,
        lineHeightStyle = HfLineHeightStyle,
    )
}
