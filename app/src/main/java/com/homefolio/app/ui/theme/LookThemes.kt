package com.homefolio.app.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.TextUnit

/**
 * Token-only web themes beyond Passbook (parity inventory D §2):
 * Graphite and High contrast share the web `components/ui` kit, so
 * they port as exact `--cv-*` colour roles plus the non-colour
 * tokens below — no component-body swap. Colour values are
 * generated from `styles/themes/graphite.css` / `contrast.css`
 * (Chavanni v0.7.0) role for role; alpha roles keep the web rgba
 * in a comment. Primary-finish is `none` in both; shadows are not
 * reproduced (Compose surfaces stay flat, borders carry depth —
 * High contrast's 1px outline shadows are approximated by its
 * strong rule colours).
 *
 * Fonts: High contrast is Inter / IBM Plex Mono, already bundled.
 * Graphite's Geist / Geist Mono are NOT bundled yet, so Graphite
 * currently renders in Inter / IBM Plex Mono — a stated gap, not a
 * silent substitution (bundling Geist is an APK-size decision).
 * The four kit themes (Quartz, Glaze, Lime, Sodium) are not here:
 * they swap component bodies and icon sets, which needs a Compose
 * kit contract first (inventory D §6).
 */
enum class ThemeLook(
    val webId: String,
    val label: String,
    val description: String,
) {
    Passbook("passbook", "Ink & Marigold", "Warm paper, ink and marigold"),
    Graphite("graphite", "Graphite", "Plain greys and orange"),
    HighContrast("contrast", "High contrast", "Strongest text and edges"),
    ;

    fun palette(dark: Boolean): PassbookPalette = when (this) {
        Passbook -> if (dark) PassbookPalettes.Dark else PassbookPalettes.Light
        Graphite -> if (dark) LookPalettes.GraphiteDark else LookPalettes.GraphiteLight
        HighContrast -> if (dark) LookPalettes.ContrastDark else LookPalettes.ContrastLight
    }

    val tokens: LookTokens get() = when (this) {
        Passbook -> LookTokens.Passbook
        Graphite -> LookTokens.Graphite
        HighContrast -> LookTokens.HighContrast
    }
}

/**
 * Non-colour `--cv-*` tokens per look (inventory D §2.3, exact):
 * radii, focus width, smallest text steps, label case/spread,
 * weights, display tracking and the total-rule width.
 */
data class LookTokens(
    val radiusControl: Dp,
    val radiusField: Dp,
    val radiusCard: Dp,
    val radiusBox: Dp,
    val radiusPopup: Dp,
    val radiusItem: Dp,
    val radiusTrack: Dp,
    val radiusBadge: Dp,
    val focusWidth: Dp,
    val text2xs: TextUnit,
    val textXs: TextUnit,
    val labelUppercase: Boolean,
    val labelSpread: Float,
    val weightStrong: Int,
    val weightDisplay: Int,
    val trackingDisplayEm: Float,
    val totalRuleWidth: Dp,
) {
    companion object {
        // Ink & Marigold: controls 12, sheets 24 top, sentence case.
        val Passbook = LookTokens(
            radiusControl = 12.dp, radiusField = 12.dp, radiusCard = 16.dp,
            radiusBox = 12.dp, radiusPopup = 24.dp, radiusItem = 12.dp,
            radiusTrack = 999.dp, radiusBadge = 999.dp,
            focusWidth = 2.dp, text2xs = 11.sp, textXs = 12.sp,
            labelUppercase = false, labelSpread = 0f,
            weightStrong = 600, weightDisplay = 600,
            trackingDisplayEm = -0.015f, totalRuleWidth = 3.dp,
        )
        // Web radius-control/badge are 9999px (pill).
        val Graphite = LookTokens(
            radiusControl = 999.dp, radiusField = 8.dp, radiusCard = 14.dp,
            radiusBox = 10.dp, radiusPopup = 12.dp, radiusItem = 6.dp,
            radiusTrack = 8.dp, radiusBadge = 999.dp,
            focusWidth = 2.dp, text2xs = 11.sp, textXs = 12.sp,
            labelUppercase = false, labelSpread = 0f,
            weightStrong = 550, weightDisplay = 600,
            trackingDisplayEm = -0.025f, totalRuleWidth = 1.dp,
        )
        val HighContrast = LookTokens(
            radiusControl = 6.dp, radiusField = 6.dp, radiusCard = 8.dp,
            radiusBox = 6.dp, radiusPopup = 8.dp, radiusItem = 4.dp,
            radiusTrack = 6.dp, radiusBadge = 4.dp,
            focusWidth = 3.dp, text2xs = 12.sp, textXs = 12.sp,
            labelUppercase = false, labelSpread = 0f,
            weightStrong = 600, weightDisplay = 600,
            trackingDisplayEm = -0.02f, totalRuleWidth = 2.dp,
        )
    }
}

object LookPalettes {
    val GraphiteLight = PassbookPalette(
        dark = false,
        surface = Color(0xFFFFFFFF),
        rail = Color(0xFFF5F5F5),
        surfaceRaised = Color(0xFFFFFFFF),
        surfaceSunken = Color(0xFFFAFAFA),
        surfaceHover = Color(0xFFF4F4F5),
        surfaceTrack = Color(0xFFEFEFF0),
        scrim = Color(0x520D0D12) /* rgba(13, 13, 18, 0.32) */,
        ink = Color(0xFF202020),
        inkMuted = Color(0xFF696969),
        rule = Color(0x14000000) /* rgba(0, 0, 0, 0.08) */,
        ruleStrong = Color(0x24000000) /* rgba(0, 0, 0, 0.14) */,
        ruleControl = Color(0xFF8A8A8A),
        ruleButton = Color(0x24000000) /* rgba(0, 0, 0, 0.14) */,
        primary = Color(0xFF2D2D2D),
        primaryHover = Color(0xFF454545),
        primaryEdge = Color(0xFF2D2D2D),
        primaryInk = Color(0xFFFFFFFF),
        button = Color(0xFFFFFFFF),
        buttonHover = Color(0xFFF4F4F5),
        accent = Color(0xFFC2361A),
        accentHover = Color(0xFFA52C14),
        accentInk = Color(0xFFFFFFFF),
        accentSoft = Color(0xFFFFF1ED),
        indicator = Color(0xFFFD4B23),
        focus = Color(0xFFC2361A),
        check = Color(0xFFC2361A),
        checkEdge = Color(0xFFC2361A),
        checkInk = Color(0xFFFFFFFF),
        highlight = Color(0xFF8A6000),
        highlightSoft = Color(0xFFFDF6E3),
        gain = Color(0xFF0F7D4F),
        gainSoft = Color(0xFFEBF8F2),
        loss = Color(0xFFC4282E),
        lossSoft = Color(0xFFFDEEEE),
        lossInk = Color(0xFFFFFFFF),
        warning = Color(0xFF8A6000),
        warningInk = Color(0xFFFFFFFF),
        warningSoft = Color(0xFFFDF6E3),
        error = Color(0xFFC4282E),
        errorSoft = Color(0xFFFDEEEE),
        chartMain = Color(0xFFFD4B23),
        chartCompare = Color(0xFF2F7DF0),
        chart1 = Color(0xFFFD4B23),
        chart2 = Color(0xFF2F7DF0),
        chart3 = Color(0xFFB17F00),
        chart4 = Color(0xFF12935C),
        chart5 = Color(0xFFE0468A),
        chart6 = Color(0xFF7D63EA),
        chartAreaFrom = Color(0x2EFD4B23) /* rgba(253, 75, 35, 0.18) */,
        chartAreaTo = Color(0x00FD4B23) /* rgba(253, 75, 35, 0) */,
        brand = Color(0xFF1C1C1C),
        brandInk = Color(0xFFF5F5F5),
        brandInkMuted = Color(0xFFB8B8B8),
        brandInkSubtle = Color(0xFF969696),
        brandLine = Color(0xFFFD6A48),
        brandIcon = Color(0xFFFD6A48),
        seal = Color(0xFFD93A16),
        sealRing = Color(0xFFFFC9BB),
        sealInk = Color(0xFFFFFFFF),
    )

    val GraphiteDark = PassbookPalette(
        dark = true,
        surface = Color(0xFF161616),
        rail = Color(0xFF101010),
        surfaceRaised = Color(0xFF1C1C1C),
        surfaceSunken = Color(0xFF121212),
        surfaceHover = Color(0xFF262626),
        surfaceTrack = Color(0xFF262626),
        scrim = Color(0x99000000) /* rgba(0, 0, 0, 0.6) */,
        ink = Color(0xFFEDEDED),
        inkMuted = Color(0xFFA0A0A0),
        rule = Color(0x14FFFFFF) /* rgba(255, 255, 255, 0.08) */,
        ruleStrong = Color(0x26FFFFFF) /* rgba(255, 255, 255, 0.15) */,
        ruleControl = Color(0xFF707070),
        ruleButton = Color(0x26FFFFFF) /* rgba(255, 255, 255, 0.15) */,
        primary = Color(0xFFEDEDED),
        primaryHover = Color(0xFFFFFFFF),
        primaryEdge = Color(0xFFEDEDED),
        primaryInk = Color(0xFF161616),
        button = Color(0xFF1C1C1C),
        buttonHover = Color(0xFF262626),
        accent = Color(0xFFF99B86),
        accentHover = Color(0xFFFBB3A2),
        accentInk = Color(0xFF1C0F0B),
        accentSoft = Color(0xFF3D1F18),
        indicator = Color(0xFFFD6A48),
        focus = Color(0xFFF99B86),
        check = Color(0xFFF99B86),
        checkEdge = Color(0xFFF99B86),
        checkInk = Color(0xFF1C0F0B),
        highlight = Color(0xFFF1AD41),
        highlightSoft = Color(0xFF362A14),
        gain = Color(0xFF4ADE80),
        gainSoft = Color(0xFF162A22),
        loss = Color(0xFFF87171),
        lossSoft = Color(0xFF371A18),
        lossInk = Color(0xFF1C0F0B),
        warning = Color(0xFFF1AD41),
        warningInk = Color(0xFF161616),
        warningSoft = Color(0xFF362A14),
        error = Color(0xFFF87171),
        errorSoft = Color(0xFF371A18),
        chartMain = Color(0xFFFD6A48),
        chartCompare = Color(0xFF69A7FB),
        chart1 = Color(0xFFFD6A48),
        chart2 = Color(0xFF69A7FB),
        chart3 = Color(0xFFF1CD58),
        chart4 = Color(0xFF1EC47E),
        chart5 = Color(0xFFFC75AC),
        chart6 = Color(0xFFA593F7),
        chartAreaFrom = Color(0x33FD6A48) /* rgba(253, 106, 72, 0.2) */,
        chartAreaTo = Color(0x00FD6A48) /* rgba(253, 106, 72, 0) */,
        brand = Color(0xFF101010),
        brandInk = Color(0xFFF5F5F5),
        brandInkMuted = Color(0xFFB8B8B8),
        brandInkSubtle = Color(0xFF969696),
        brandLine = Color(0xFFFD6A48),
        brandIcon = Color(0xFFFD6A48),
        seal = Color(0xFFD93A16),
        sealRing = Color(0xFFFFC9BB),
        sealInk = Color(0xFFFFFFFF),
    )

    val ContrastLight = PassbookPalette(
        dark = false,
        surface = Color(0xFFFFFFFF),
        rail = Color(0xFFFFFFFF),
        surfaceRaised = Color(0xFFFFFFFF),
        surfaceSunken = Color(0xFFF0F0F0),
        surfaceHover = Color(0xFFE4E4E4),
        surfaceTrack = Color(0xFFE4E4E4),
        scrim = Color(0x99000000) /* rgba(0, 0, 0, 0.6) */,
        ink = Color(0xFF000000),
        inkMuted = Color(0xFF393939),
        rule = Color(0xFF888888),
        ruleStrong = Color(0xFF595959),
        ruleControl = Color(0xFF1A1A1A),
        ruleButton = Color(0xFF1A1A1A),
        primary = Color(0xFF013DB0),
        primaryHover = Color(0xFF012A7A),
        primaryEdge = Color(0xFF013DB0),
        primaryInk = Color(0xFFFFFFFF),
        button = Color(0xFFFFFFFF),
        buttonHover = Color(0xFFE4E4E4),
        accent = Color(0xFF013DB0),
        accentHover = Color(0xFF012A7A),
        accentInk = Color(0xFFFFFFFF),
        accentSoft = Color(0xFFE3ECFF),
        indicator = Color(0xFF013DB0),
        focus = Color(0xFF000000),
        check = Color(0xFF013DB0),
        checkEdge = Color(0xFF013DB0),
        checkInk = Color(0xFFFFFFFF),
        highlight = Color(0xFF634103),
        highlightSoft = Color(0xFFFFF3DA),
        gain = Color(0xFF05532E),
        gainSoft = Color(0xFFE2F5EA),
        loss = Color(0xFF950107),
        lossSoft = Color(0xFFFFECEB),
        lossInk = Color(0xFFFFFFFF),
        warning = Color(0xFF634103),
        warningInk = Color(0xFFFFFFFF),
        warningSoft = Color(0xFFFFF3DA),
        error = Color(0xFF950107),
        errorSoft = Color(0xFFFFECEB),
        chartMain = Color(0xFF013DB0),
        chartCompare = Color(0xFFB53E20),
        chart1 = Color(0xFF013DB0),
        chart2 = Color(0xFFB53E20),
        chart3 = Color(0xFF047554),
        chart4 = Color(0xFF875F02),
        chart5 = Color(0xFFB0377B),
        chart6 = Color(0xFF7D4DBE),
        chartAreaFrom = Color(0x24013DB0) /* rgba(1, 61, 176, 0.14) */,
        chartAreaTo = Color(0x00013DB0) /* rgba(1, 61, 176, 0) */,
        brand = Color(0xFF000000),
        brandInk = Color(0xFFFFFFFF),
        brandInkMuted = Color(0xFFE0E0E0),
        brandInkSubtle = Color(0xFFC7C7C7),
        brandLine = Color(0xFFFFFFFF),
        brandIcon = Color(0xFFFFD84D),
        seal = Color(0xFF000000),
        sealRing = Color(0xFFFFD84D),
        sealInk = Color(0xFFFFFFFF),
    )

    val ContrastDark = PassbookPalette(
        dark = true,
        surface = Color(0xFF000000),
        rail = Color(0xFF000000),
        surfaceRaised = Color(0xFF0C0C0C),
        surfaceSunken = Color(0xFF1C1C1C),
        surfaceHover = Color(0xFF2B2B2B),
        surfaceTrack = Color(0xFF2B2B2B),
        scrim = Color(0xBF000000) /* rgba(0, 0, 0, 0.75) */,
        ink = Color(0xFFFFFFFF),
        inkMuted = Color(0xFFD0D0D0),
        rule = Color(0xFF696969),
        ruleStrong = Color(0xFF9A9A9A),
        ruleControl = Color(0xFFD0D0D0),
        ruleButton = Color(0xFFD0D0D0),
        primary = Color(0xFFA9C7FF),
        primaryHover = Color(0xFFD3E2FF),
        primaryEdge = Color(0xFFA9C7FF),
        primaryInk = Color(0xFF000000),
        button = Color(0xFF0C0C0C),
        buttonHover = Color(0xFF2B2B2B),
        accent = Color(0xFFA9C7FF),
        accentHover = Color(0xFFD3E2FF),
        accentInk = Color(0xFF000000),
        accentSoft = Color(0xFF10254F),
        indicator = Color(0xFFA9C7FF),
        focus = Color(0xFFFFD84D),
        check = Color(0xFFA9C7FF),
        checkEdge = Color(0xFFA9C7FF),
        checkInk = Color(0xFF000000),
        highlight = Color(0xFFFFD27A),
        highlightSoft = Color(0xFF33260A),
        gain = Color(0xFF7BE0A0),
        gainSoft = Color(0xFF0C2E1A),
        loss = Color(0xFFFFB0A6),
        lossSoft = Color(0xFF431210),
        lossInk = Color(0xFF000000),
        warning = Color(0xFFFFD27A),
        warningInk = Color(0xFF000000),
        warningSoft = Color(0xFF33260A),
        error = Color(0xFFFFB0A6),
        errorSoft = Color(0xFF431210),
        chartMain = Color(0xFF89B2FE),
        chartCompare = Color(0xFFFFA07A),
        chart1 = Color(0xFF89B2FE),
        chart2 = Color(0xFFFFA07A),
        chart3 = Color(0xFF7AC193),
        chart4 = Color(0xFFE0BD6A),
        chart5 = Color(0xFFF29CC6),
        chart6 = Color(0xFFC3A8F5),
        chartAreaFrom = Color(0x3889B2FE) /* rgba(137, 178, 254, 0.22) */,
        chartAreaTo = Color(0x0089B2FE) /* rgba(137, 178, 254, 0) */,
        brand = Color(0xFF000000),
        brandInk = Color(0xFFFFFFFF),
        brandInkMuted = Color(0xFFE0E0E0),
        brandInkSubtle = Color(0xFFC7C7C7),
        brandLine = Color(0xFFFFFFFF),
        brandIcon = Color(0xFFFFD84D),
        seal = Color(0xFF000000),
        sealRing = Color(0xFFFFD84D),
        sealInk = Color(0xFFFFFFFF),
    )
}
