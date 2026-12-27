package com.homefolio.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.delay

/**
 * The Homefolio design system. Quiet chrome, one accent, richness only in
 * the moments: the serif figure and the crafted chart. Signature detail is
 * the double arch (from the app icon) with ledger hairlines and serif
 * tabular figures. Everything sits on the 4dp grid; cards 16, controls 12,
 * chips pill and only chips. Copy is sentence case, plain, no exclamation.
 */

// ---------------------------------------------------------------------------
// Motion: one entrance, fade and rise 8dp, FastOutSlowIn, once per screen.
// ---------------------------------------------------------------------------

@Composable
fun Modifier.hfEntrance(delayMillis: Int = 0): Modifier {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (delayMillis > 0) delay(delayMillis.toLong())
        shown = true
    }
    val progress by animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = tween(HfMotion.EntranceMs, easing = HfMotion.Easing),
        label = "hfEntrance",
    )
    val risePx = with(LocalDensity.current) { HfSpace.Sm.toPx() }
    return this.then(
        Modifier.graphicsLayer {
            alpha = progress
            translationY = (1f - progress) * risePx
        }
    )
}

// ---------------------------------------------------------------------------
// Signature double-arch mark, from the app icon. One mark, three token
// sizes (HfShape.ArchMarkSmall/Medium/Large = 28/40/48), one stroke.
// ---------------------------------------------------------------------------

/**
 * The double arch with its champagne lamp dot. This is the single
 * implementation (the Privacy/Settings/AppLockGate local copies and the
 * old ArchMark near-twin are merged into it); pass a token size via
 * [modifier], e.g. `Modifier.size(HfShape.ArchMarkMedium)`.
 */
@Composable
fun DoubleArchMark(modifier: Modifier = Modifier, tint: Color = HfColors.Champagne) {
    Canvas(
        modifier = modifier
            .size(HfShape.ArchMarkSmall)
            .semantics { contentDescription = "Homefolio" }
    ) {
        val stroke = 1.5.dp.toPx()
        fun arch(inset: Float, color: Color) {
            val path = Path().apply {
                moveTo(inset, size.height - stroke)
                lineTo(inset, size.height * 0.44f)
                quadraticTo(inset, inset, size.width / 2f, inset)
                quadraticTo(size.width - inset, inset, size.width - inset, size.height * 0.44f)
                lineTo(size.width - inset, size.height - stroke)
            }
            drawPath(path, color = color, style = Stroke(width = stroke, cap = StrokeCap.Round))
        }
        arch(stroke, tint)
        arch(size.width * 0.18f, HfColors.Hairline)
        drawCircle(
            color = tint,
            radius = size.minDimension * 0.07f,
            center = Offset(size.width / 2f, size.height * 0.60f),
        )
    }
}

/** Alias kept for existing callers; new code uses [DoubleArchMark]. */
@Composable
fun ArchMark(modifier: Modifier = Modifier, tint: Color = HfColors.Champagne) =
    DoubleArchMark(modifier = modifier, tint = tint)

// ---------------------------------------------------------------------------
// Cards and hairlines
// ---------------------------------------------------------------------------

/** Standard raised section card, 16dp radius, hairline border, no shadow. */
@Composable
fun SectionCard(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(HfSpace.CardPadding),
    onClick: (() -> Unit)? = null,
    contentDescription: String? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(HfShape.CardRadius)
    val semanticsModifier = if (contentDescription != null) {
        Modifier.semantics(mergeDescendants = true) { this.contentDescription = contentDescription }
    } else {
        Modifier
    }
    if (onClick != null) {
        Surface(
            modifier = modifier
                .fillMaxWidth()
                .then(semanticsModifier),
            shape = shape,
            color = HfColors.Raised,
            border = BorderStroke(1.dp, HfColors.Hairline),
            onClick = onClick
        ) {
            Column(modifier = Modifier.padding(contentPadding), content = content)
        }
    } else {
        Surface(
            modifier = modifier
                .fillMaxWidth()
                .then(semanticsModifier),
            shape = shape,
            color = HfColors.Raised,
            border = BorderStroke(1.dp, HfColors.Hairline)
        ) {
            Column(modifier = Modifier.padding(contentPadding), content = content)
        }
    }
}

/** Hero card: arch-top corners; content padding 20dp like every card. */
@Composable
fun HeroCard(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(HfSpace.Xl),
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(
            topStart = HfShape.ArchTopRadius,
            topEnd = HfShape.ArchTopRadius,
            bottomStart = HfShape.HeroRadius,
            bottomEnd = HfShape.HeroRadius
        ),
        color = HfColors.Raised,
        border = BorderStroke(1.dp, HfColors.Hairline)
    ) {
        Column(modifier = Modifier.padding(contentPadding), content = content)
    }
}

/** Ledger hairline: the rule between entries in the book. */
@Composable
fun Hairline(modifier: Modifier = Modifier) {
    HorizontalDivider(modifier = modifier, thickness = 1.dp, color = HfColors.Hairline)
}

/** Serif section heading, sentence case. */
@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier,
        style = HfTextStyles.SectionTitle.copy(color = HfColors.Ivory),
    )
}

/** Section heading on the page column. */
@Composable
fun SectionHeader(title: String, modifier: Modifier = Modifier) {
    Row(modifier = modifier.fillMaxWidth()) {
        SectionTitle(title, modifier = Modifier.weight(1f))
    }
}

/**
 * One section rhythm for every screen: 28dp ([HfSpace.SectionGap]) above
 * the section, 12dp from its title to its content. The block owns both
 * gaps, so a parent using SectionBlock must not also space its children
 * by SectionGap or stack spacers around it.
 */
@Composable
fun SectionBlock(
    title: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Column(modifier = modifier.padding(top = HfSpace.SectionGap)) {
        if (title != null) {
            SectionTitle(title)
            Spacer(Modifier.height(HfSpace.Md))
        }
        content()
    }
}

/** Supporting paragraph in the dense body size (merged from Settings/Backup). */
@Composable
fun BodyText(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier,
        style = HfTextStyles.BodySmall.copy(color = HfColors.Secondary),
    )
}

// ---------------------------------------------------------------------------
// Ledger row: label left, tabular figure right, one column. This is the
// only label/value row in the app (the Tax LedgerRow, Detail FactRow and
// TaxFactRow private copies are replaced by it).
// ---------------------------------------------------------------------------

/**
 * Label left (wraps, never clipped), value right-aligned, first lines
 * baseline-aligned. Label [HfTextStyles.Body] 14, value
 * [HfTextStyles.Figure] 15 serif tabular by default ([valueSerif] = false
 * or [valueStyle] for the sans/small variants; [subRow] indents the label
 * and drops it to BodySmall for breakdown rows).
 *
 * The chevron slot (8dp gap + 20dp icon) is reserved on EVERY row,
 * chevron or not, so the figure column ends at one fixed coordinate
 * (28dp before the row's right edge) and never shifts between clickable
 * and plain rows in the same list.
 *
 * One pitch: 12dp vertical padding, then a minimum content height
 * (padding-then-heightIn, so slack is centred in the content box, never
 * dumped below it). Interactive rows ([onClick]) reach the 48dp target.
 */
@Composable
fun KeyValueRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: Color = HfColors.Ivory,
    valueSerif: Boolean = true,
    chevron: Boolean = false,
    onClick: (() -> Unit)? = null,
    supporting: String? = null,
    valueNote: String? = null,
    subRow: Boolean = false,
    spokenValue: String? = null,
    labelStyle: TextStyle = HfTextStyles.Body,
    valueStyle: TextStyle? = null,
) {
    val haptics = LocalHapticFeedback.current
    val effectiveLabelStyle =
        if (subRow && labelStyle == HfTextStyles.Body) HfTextStyles.BodySmall else labelStyle
    val effectiveValueStyle = valueStyle
        ?: if (valueSerif) HfTextStyles.Figure else HfTextStyles.FigureSmall
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (onClick != null) {
                    Modifier.clickable(role = Role.Button) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onClick()
                    }
                } else {
                    Modifier
                }
            )
            .padding(
                start = if (subRow) HfSpace.Lg else 0.dp,
                top = HfSpace.Md,
                bottom = HfSpace.Md,
            )
            .heightIn(min = if (onClick != null) 24.dp else 20.dp)
            .then(
                if (spokenValue != null) {
                    Modifier.semantics(mergeDescendants = true) {
                        contentDescription = "$label, $spokenValue"
                    }
                } else {
                    Modifier
                }
            ),
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .alignByBaseline(),
        ) {
            Text(
                text = label,
                style = effectiveLabelStyle.copy(color = HfColors.Secondary),
            )
            if (supporting != null) {
                Spacer(Modifier.height(HfSpace.Xs))
                Text(
                    text = supporting,
                    style = HfTextStyles.Caption.copy(color = HfColors.MutedSlate),
                )
            }
        }
        Spacer(Modifier.width(HfSpace.Lg))
        Column(
            modifier = Modifier.alignByBaseline(),
            horizontalAlignment = Alignment.End,
        ) {
            Text(
                text = value,
                style = effectiveValueStyle.copy(color = valueColor),
                textAlign = TextAlign.End,
            )
            if (valueNote != null) {
                Spacer(Modifier.height(HfSpace.Xs))
                Text(
                    text = valueNote,
                    style = HfTextStyles.Caption.copy(color = HfColors.MutedSlate),
                    textAlign = TextAlign.End,
                )
            }
        }
        Spacer(Modifier.width(HfSpace.Sm))
        Box(
            modifier = Modifier
                .size(HfShape.IconSize)
                .align(Alignment.Top),
        ) {
            if (chevron) {
                HfIcon(
                    icon = HfIcons.chevronRight,
                    contentDescription = null,
                    modifier = Modifier.offset(y = (-2).dp),
                    tint = HfColors.MutedSlate,
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Scope chips (Family / person + masked PAN), horizontally scrollable.
// Chips are the only pill in the system.
// ---------------------------------------------------------------------------

data class ScopeOption(val id: String, val name: String, val maskedPan: String? = null)

@Composable
fun ScopeChips(
    options: List<ScopeOption>,
    selectedId: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = LocalHapticFeedback.current
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(HfSpace.Sm),
        contentPadding = PaddingValues(horizontal = HfShape.PageMargin)
    ) {
        items(options, key = { it.id }) { option ->
            val selected = option.id == selectedId
            val shape = RoundedCornerShape(HfShape.PillRadius)
            val container by animateColorAsState(
                targetValue = if (selected) HfColors.Champagne else HfColors.Raised,
                animationSpec = tween(HfMotion.DurationMs, easing = HfMotion.Easing),
                label = "scopeChip",
            )
            Row(
                modifier = Modifier
                    .clip(shape)
                    .background(container)
                    .border(
                        width = 1.dp,
                        color = if (selected) HfColors.Champagne else HfColors.Hairline,
                        shape = shape
                    )
                    .selectable(selected = selected, role = Role.Tab) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSelect(option.id)
                    }
                    .semantics {
                        contentDescription =
                            if (option.maskedPan != null) {
                                "Scope ${option.name}, PAN ending ${option.maskedPan.takeLast(4)}"
                            } else {
                                "Scope ${option.name}"
                            }
                    }
                    .padding(horizontal = HfSpace.Lg, vertical = HfSpace.Md)
                    .heightIn(min = 24.dp),
            ) {
                // Baseline-aligned, and SemiBold in both states: selection
                // is carried by the container, so the chip never changes
                // width when selected.
                Text(
                    text = option.name,
                    modifier = Modifier.alignByBaseline(),
                    style = HfTextStyles.Body.copy(
                        color = if (selected) HfColors.OnChampagne else HfColors.Ivory,
                        fontWeight = FontWeight.SemiBold,
                    ),
                )
                if (option.maskedPan != null) {
                    Spacer(Modifier.width(HfSpace.Sm))
                    Text(
                        text = option.maskedPan,
                        modifier = Modifier.alignByBaseline(),
                        style = HfTextStyles.MonoCaption.copy(
                            color = if (selected) HfColors.OnChampagne else HfColors.MutedSlate,
                        ),
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Switch: champagne track + dark knob when on, slate outline + ivory knob off
// ---------------------------------------------------------------------------

@Composable
fun HomefolioSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    contentDescription: String,
    modifier: Modifier = Modifier
) {
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier.semantics { this.contentDescription = contentDescription },
        colors = SwitchDefaults.colors(
            checkedTrackColor = HfColors.Champagne,
            checkedThumbColor = HfColors.Background,
            checkedBorderColor = HfColors.Champagne,
            uncheckedTrackColor = HfColors.Higher,
            uncheckedThumbColor = HfColors.Ivory,
            uncheckedBorderColor = HfColors.MutedSlate
        )
    )
}

// ---------------------------------------------------------------------------
// Menu rows (merged from the Privacy/Settings private copies): CardTitle
// label, caption subtitle, one 64dp-minimum pitch — 12dp vertical padding
// then a 40dp minimum content height (padding-then-heightIn).
// ---------------------------------------------------------------------------

/**
 * A settings switch row. The whole row toggles, like [NavRow] is wholly
 * tappable — hit behaviour is the same for every menu row.
 */
@Composable
fun SwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(HfShape.ControlRadius))
            .semantics(mergeDescendants = true) {
                contentDescription = if (subtitle != null) "$label. $subtitle" else label
            }
            .toggleable(value = checked, role = Role.Switch) { value ->
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onCheckedChange(value)
            }
            .padding(vertical = HfSpace.Md)
            .heightIn(min = 40.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = HfTextStyles.CardTitle.copy(color = HfColors.Ivory),
            )
            if (subtitle != null) {
                Spacer(Modifier.height(HfSpace.Xs))
                Text(
                    text = subtitle,
                    style = HfTextStyles.Caption.copy(color = HfColors.MutedSlate),
                )
            }
        }
        Spacer(Modifier.width(HfSpace.Lg))
        HomefolioSwitch(
            checked = checked,
            onCheckedChange = null,
            contentDescription = label,
        )
    }
}

/** A menu row that goes somewhere; chevron on the title's cap line. */
@Composable
fun NavRow(
    label: String,
    onClick: () -> Unit,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(HfShape.ControlRadius))
            .clickable(role = Role.Button) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .semantics(mergeDescendants = true) {
                contentDescription = if (subtitle != null) "$label. $subtitle" else label
            }
            .padding(vertical = HfSpace.Md)
            .heightIn(min = 40.dp),
        // Chevron aligns to the title line, not the title+subtitle stack,
        // so it stays put when the subtitle wraps.
        verticalAlignment = Alignment.Top,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = HfTextStyles.CardTitle.copy(color = HfColors.Ivory),
            )
            if (subtitle != null) {
                Spacer(Modifier.height(HfSpace.Xs))
                Text(
                    text = subtitle,
                    style = HfTextStyles.Caption.copy(color = HfColors.MutedSlate),
                )
            }
        }
        Spacer(Modifier.width(HfSpace.Md))
        HfIcon(
            icon = HfIcons.chevronRight,
            contentDescription = null,
            // The glyph sits low in its 20dp box; lift it to the cap line.
            modifier = Modifier.offset(y = (-3).dp),
            tint = HfColors.MutedSlate,
        )
    }
}

// ---------------------------------------------------------------------------
// Gain / loss text. Colour is never the only signal: ▲/▼ plus sign always.
// Gains champagne, losses muted rose, never green.
// ---------------------------------------------------------------------------

@Composable
fun DeltaText(
    amount: Long? = null,
    percent: Double? = null,
    suffix: String = "",
    hidden: Boolean = false,
    style: TextStyle = HfTextStyles.FigureSmall,
    modifier: Modifier = Modifier
) {
    val reference = amount?.toDouble() ?: percent ?: 0.0
    val isGain = reference >= 0
    val arrow = if (isGain) "▲" else "▼"
    val body = when {
        hidden && amount != null -> MASKED_AMOUNT
        hidden -> "•••••"
        amount != null && percent != null ->
            "${formatSignedRupees(amount)} (${formatSignedPercent(percent)})"
        amount != null -> formatSignedRupees(amount)
        percent != null -> formatSignedPercent(percent)
        else -> UNKNOWN_VALUE
    }
    val spoken = when {
        hidden -> "amount hidden"
        isGain -> "gain $body$suffix"
        else -> "loss $body$suffix"
    }
    Text(
        text = "$arrow $body$suffix",
        modifier = modifier.semantics { contentDescription = spoken },
        style = style.copy(
            color = if (isGain) HfColors.Champagne else HfColors.LossRose,
        ),
    )
}

// ---------------------------------------------------------------------------
// Headers, hide-amounts control, quiet text actions. Edge actions carry
// no horizontal padding, so their text edge lands on the same column as
// the figures below them; the 48dp target height is kept.
// ---------------------------------------------------------------------------

@Composable
fun HideAmountsButton(hidden: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    val haptics = LocalHapticFeedback.current
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(HfShape.ControlRadius))
            .clickable(role = Role.Button) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onToggle()
            }
            .semantics {
                contentDescription = if (hidden) "Show amounts" else "Hide amounts"
            }
            .padding(vertical = HfSpace.Md)
            .heightIn(min = 24.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        HfIcon(
            icon = if (hidden) HfIcons.eye else HfIcons.eyeOff,
            contentDescription = null,
            tint = HfColors.Secondary,
        )
        Spacer(Modifier.width(HfSpace.Sm))
        Text(
            text = if (hidden) "Show amounts" else "Hide amounts",
            style = HfTextStyles.Label.copy(color = HfColors.Secondary),
        )
    }
}

/** Quiet champagne text action, 48dp target, optional leading icon. */
@Composable
fun QuietAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    contentDescription: String = text,
) {
    val haptics = LocalHapticFeedback.current
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(HfShape.ControlRadius))
            .clickable(role = Role.Button, enabled = enabled) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .semantics { this.contentDescription = contentDescription }
            .padding(vertical = HfSpace.Md)
            .heightIn(min = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            HfIcon(
                icon = icon,
                contentDescription = null,
                tint = if (enabled) HfColors.Champagne else HfColors.MutedSlate,
            )
            Spacer(Modifier.width(HfSpace.Sm))
        }
        Text(
            text = text,
            style = HfTextStyles.Label.copy(
                color = if (enabled) HfColors.Champagne else HfColors.MutedSlate,
                fontWeight = FontWeight.SemiBold,
            ),
        )
    }
}

/**
 * Serif screen title with the arch mark and a trailing slot. The mark is
 * shown by default so every tab title sits at x=60 (20 margin + 28 mark
 * + 12 gap), and the header is 64dp tall whether or not a trailing
 * action is present, so titles never jump between tabs.
 */
@Composable
fun ScreenHeader(
    title: String,
    modifier: Modifier = Modifier,
    showArchMark: Boolean = true,
    trailing: @Composable (() -> Unit)? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = HfShape.PageMargin, vertical = HfSpace.Sm)
            .heightIn(min = HfShape.MinTouchTarget),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (showArchMark) {
            DoubleArchMark()
            Spacer(Modifier.width(HfSpace.Md))
        }
        Text(
            text = title,
            modifier = Modifier.weight(1f),
            style = HfTextStyles.ScreenTitle.copy(color = HfColors.Ivory),
        )
        trailing?.invoke()
    }
}

/**
 * Back arrow + serif title (+ optional wrapping subtitle / trailing
 * text). Always 64dp tall; with [onBack] = null the back-button slot is
 * still reserved, so the title sits at x=56 either way and never jumps
 * between screens with and without a back button.
 */
@Composable
fun BackHeader(
    title: String,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailingText: String? = null
) {
    val haptics = LocalHapticFeedback.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = HfSpace.Sm, end = HfShape.PageMargin, top = HfSpace.Sm, bottom = HfSpace.Sm)
            .heightIn(min = HfShape.MinTouchTarget),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onBack != null) {
            IconButton(
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onBack()
                },
                modifier = Modifier.size(HfShape.MinTouchTarget),
            ) {
                HfIcon(HfIcons.back, contentDescription = "Back", tint = HfColors.Ivory)
            }
        } else {
            Spacer(Modifier.width(HfShape.MinTouchTarget))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = HfTextStyles.ScreenTitle.copy(color = HfColors.Ivory),
            )
            if (subtitle != null) {
                Spacer(Modifier.height(HfSpace.Xs))
                Text(
                    text = subtitle,
                    style = HfTextStyles.BodySmall.copy(color = HfColors.MutedSlate),
                )
            }
        }
        if (trailingText != null) {
            Spacer(Modifier.width(HfSpace.Md))
            Text(
                text = trailingText,
                style = HfTextStyles.Caption.copy(color = HfColors.Secondary),
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Buttons: champagne primary (dark text), raised secondary (hairline).
// Control radius 12, one height, haptic on the primary action.
// ---------------------------------------------------------------------------

@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    destructive: Boolean = false
) {
    val haptics = LocalHapticFeedback.current
    Button(
        onClick = {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            onClick()
        },
        enabled = enabled,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp),
        shape = RoundedCornerShape(HfShape.ControlRadius),
        contentPadding = PaddingValues(horizontal = HfSpace.Xl, vertical = HfSpace.Md),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (destructive) HfColors.LossRose else HfColors.Champagne,
            contentColor = HfColors.OnChampagne,
            disabledContainerColor = HfColors.Higher,
            disabledContentColor = HfColors.MutedSlate
        )
    ) {
        Text(
            text = text,
            style = HfTextStyles.CardTitle.copy(
                color = if (enabled) HfColors.OnChampagne else HfColors.MutedSlate,
            ),
        )
    }
}

@Composable
fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp),
        shape = RoundedCornerShape(HfShape.ControlRadius),
        contentPadding = PaddingValues(horizontal = HfSpace.Xl, vertical = HfSpace.Md),
        colors = ButtonDefaults.buttonColors(
            containerColor = HfColors.Raised,
            contentColor = HfColors.Ivory,
            disabledContainerColor = HfColors.Raised,
            disabledContentColor = HfColors.MutedSlate
        ),
        border = BorderStroke(1.dp, HfColors.Hairline)
    ) {
        Text(
            text = text,
            style = HfTextStyles.CardTitle.copy(
                color = if (enabled) HfColors.Ivory else HfColors.MutedSlate,
            ),
        )
    }
}

// ---------------------------------------------------------------------------
// Dialog: a ledger leaf lifted off the page — arch top, hairline, flat.
// The one dialog treatment; feature code never builds a raw AlertDialog.
// ---------------------------------------------------------------------------

/**
 * Homefolio dialog. Arch-top shape (32 top / 16 bottom), Raised surface,
 * hairline border, serif [HfTextStyles.SectionTitle] title, then
 * [content], then the button row: [SecondaryButton] to dismiss,
 * [PrimaryButton] to confirm (muted-rose when [destructive]). Both keep
 * the 56dp button height, so targets stay above the 48dp minimum.
 *
 * Pass [confirmText] = null for a single-button dialog (dismiss only,
 * e.g. "Done" via [dismissText]), or [dismissText] = null when there is
 * nothing to cancel. Content is the trailing lambda, as everywhere.
 */
@Composable
fun HfDialog(
    onDismissRequest: () -> Unit,
    title: String,
    modifier: Modifier = Modifier,
    confirmText: String? = null,
    onConfirm: (() -> Unit)? = null,
    confirmEnabled: Boolean = true,
    destructive: Boolean = false,
    dismissText: String? = "Cancel",
    content: @Composable ColumnScope.() -> Unit
) {
    Dialog(onDismissRequest = onDismissRequest) {
        Surface(
            modifier = modifier
                .fillMaxWidth()
                .imePadding()
                .padding(horizontal = HfSpace.Lg),
            shape = RoundedCornerShape(
                topStart = HfShape.ArchTopRadius,
                topEnd = HfShape.ArchTopRadius,
                bottomStart = HfShape.DialogRadius,
                bottomEnd = HfShape.DialogRadius
            ),
            color = HfColors.Raised,
            border = BorderStroke(1.dp, HfColors.Hairline)
        ) {
            Column(modifier = Modifier.padding(HfSpace.CardPadding)) {
                Text(
                    text = title,
                    style = HfTextStyles.SectionTitle.copy(color = HfColors.Ivory),
                )
                Spacer(Modifier.height(HfSpace.Md))
                // One dialog rule for every call site: content scrolls
                // past 480dp and the surface rides above the keyboard,
                // so the button row is never pushed off-screen.
                Column(
                    modifier = Modifier
                        .heightIn(max = 480.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    content()
                }
                if (dismissText != null || (confirmText != null && onConfirm != null)) {
                    Spacer(Modifier.height(HfSpace.Xl))
                    // Equal heights: a two-line confirm grows both buttons.
                    Row(
                        modifier = Modifier.height(IntrinsicSize.Min),
                        horizontalArrangement = Arrangement.spacedBy(HfSpace.Sm),
                    ) {
                        if (dismissText != null) {
                            SecondaryButton(
                                text = dismissText,
                                onClick = onDismissRequest,
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight(),
                            )
                        }
                        if (confirmText != null && onConfirm != null) {
                            PrimaryButton(
                                text = confirmText,
                                onClick = onConfirm,
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight(),
                                enabled = confirmEnabled,
                                destructive = destructive,
                            )
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Empty and loading states: the arch, a plain sentence, one way forward.
// ---------------------------------------------------------------------------

/**
 * Empty state: owns its margin (page margin horizontally, 24dp
 * vertically) and centres its content, so the arch, text and action land
 * on the same coordinates wherever it is used. Callers must not pad it.
 */
@Composable
fun EmptyState(
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = HfShape.PageMargin, vertical = HfSpace.Xxl),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        DoubleArchMark(modifier = Modifier.size(HfShape.ArchMarkMedium))
        Spacer(Modifier.height(HfSpace.Lg))
        Text(
            text = title,
            style = HfTextStyles.SectionTitle.copy(color = HfColors.Ivory),
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(HfSpace.Sm))
        Text(
            text = body,
            style = HfTextStyles.Body.copy(color = HfColors.Secondary),
            textAlign = TextAlign.Center,
        )
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(HfSpace.Xl))
            PrimaryButton(
                text = actionLabel,
                onClick = onAction,
            )
        }
    }
}

@Composable
fun LedgerLoadingState(message: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = HfSpace.Xxxl)
            .semantics { contentDescription = message },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        DoubleArchMark(modifier = Modifier.size(HfShape.ArchMarkMedium))
        Spacer(Modifier.height(HfSpace.Lg))
        Text(
            text = message,
            style = HfTextStyles.Body.copy(color = HfColors.Secondary),
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(HfSpace.Lg))
        LinearProgressIndicator(
            modifier = Modifier
                .width(128.dp)
                .height(HfSpace.Xs)
                .clip(RoundedCornerShape(HfShape.PillRadius)),
            color = HfColors.Champagne,
            trackColor = HfColors.Hairline,
        )
    }
}

// ---------------------------------------------------------------------------
// Range selector (1M / 6M / 1Y / All) and the champagne line chart
// ---------------------------------------------------------------------------

@Composable
fun RangeSelector(
    options: List<String>,
    selected: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = LocalHapticFeedback.current
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(HfSpace.Sm)
    ) {
        options.forEachIndexed { index, option ->
            val isSelected = option == selected
            val container by animateColorAsState(
                targetValue = if (isSelected) HfColors.Higher else Color.Transparent,
                animationSpec = tween(HfMotion.DurationMs, easing = HfMotion.Easing),
                label = "rangeSelector",
            )
            // First label starts where the chart starts, last label ends
            // where it ends (4dp inset = the chart's side padding);
            // middle labels centre in their cells.
            val alignment = when (index) {
                0 -> Alignment.CenterStart
                options.lastIndex -> Alignment.CenterEnd
                else -> Alignment.Center
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(HfShape.ControlRadius))
                    .background(container)
                    .selectable(selected = isSelected, role = Role.Tab) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSelect(option)
                    }
                    .semantics { contentDescription = "Range $option" }
                    .padding(horizontal = HfSpace.Xs, vertical = HfSpace.Md)
                    .heightIn(min = 24.dp),
                contentAlignment = alignment
            ) {
                Text(
                    text = option,
                    style = HfTextStyles.Label.copy(
                        color = if (isSelected) HfColors.Champagne else HfColors.MutedSlate,
                        fontWeight = FontWeight.SemiBold,
                    ),
                )
            }
        }
    }
}

/**
 * The crafted chart: one champagne line over a muted ledger grid, a very
 * subtle neutral wash beneath it, an ivory-ringed end dot, no glow and no
 * gradient. Draws itself in once, left to right, when the series changes.
 * [points] are normalised 0f..1f values, oldest first, so the chart itself
 * knows no amounts or dates. Prefer ValueChart when real dated values
 * are available — it scrubs.
 */
@Composable
fun LineChart(
    points: List<Float>,
    contentDescription: String,
    modifier: Modifier = Modifier,
) {
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(points) {
        reveal.snapTo(0f)
        reveal.animateTo(
            targetValue = 1f,
            animationSpec = tween(HfMotion.EntranceMs, easing = HfMotion.Easing),
        )
    }
    Column(modifier = modifier.fillMaxWidth()) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(120.dp)
                .semantics { this.contentDescription = contentDescription }
        ) {
            if (points.size < 2) return@Canvas
            val topPad = HfSpace.Md.toPx()
            val bottomPad = HfSpace.Md.toPx()
            val sidePad = HfSpace.Xs.toPx()
            val usableHeight = size.height - topPad - bottomPad
            val usableWidth = size.width - sidePad * 2
            val stepX = usableWidth / (points.size - 1)
            fun pointAt(index: Int): Offset {
                val clamped = points[index].coerceIn(0f, 1f)
                return Offset(sidePad + stepX * index, topPad + (1f - clamped) * usableHeight)
            }
            // Muted ledger grid: three rules and the baseline.
            listOf(0.25f, 0.5f, 0.75f).forEach { fraction ->
                val y = topPad + fraction * usableHeight
                drawLine(
                    color = HfColors.GridLine,
                    start = Offset(0f, y),
                    end = Offset(size.width, y),
                    strokeWidth = 1.dp.toPx(),
                )
            }
            val baselineY = size.height - bottomPad / 2f
            drawLine(
                color = HfColors.Hairline,
                start = Offset(0f, baselineY),
                end = Offset(size.width, baselineY),
                strokeWidth = 1.dp.toPx(),
            )
            val line = Path().apply {
                val first = pointAt(0)
                moveTo(first.x, first.y)
                for (i in 1 until points.size) {
                    val previous = pointAt(i - 1)
                    val current = pointAt(i)
                    val midX = (previous.x + current.x) / 2f
                    cubicTo(midX, previous.y, midX, current.y, current.x, current.y)
                }
            }
            val wash = Path().apply {
                addPath(line)
                lineTo(pointAt(points.lastIndex).x, baselineY)
                lineTo(pointAt(0).x, baselineY)
                close()
            }
            clipRect(right = size.width * reveal.value) {
                drawPath(wash, color = HfColors.IvoryWash)
                drawPath(
                    line,
                    color = HfColors.Champagne,
                    style = Stroke(
                        width = 2.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                    ),
                )
            }
            // Start point, quiet; end point, the one bright detail.
            drawCircle(
                color = HfColors.MutedSlate,
                radius = 2.dp.toPx(),
                center = pointAt(0),
            )
            if (reveal.value > 0.9f) {
                val end = pointAt(points.lastIndex)
                drawCircle(
                    color = HfColors.Champagne,
                    radius = HfSpace.Xs.toPx(),
                    center = end,
                )
                drawCircle(
                    color = HfColors.Ivory,
                    radius = HfSpace.Xs.toPx(),
                    center = end,
                    style = Stroke(width = 1.dp.toPx()),
                )
            }
        }
    }
}

/** Small filled dot used in legends. */
@Composable
fun LegendDot(color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(8.dp)
            .clip(CircleShape)
            .background(color)
    )
}
