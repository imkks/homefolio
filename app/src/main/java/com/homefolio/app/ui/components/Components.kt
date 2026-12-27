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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
// Signature double-arch mark, from the app icon.
// ---------------------------------------------------------------------------

@Composable
fun ArchMark(modifier: Modifier = Modifier, tint: Color = HfColors.Champagne) {
    Canvas(
        modifier = modifier
            .size(28.dp)
            .semantics { contentDescription = "Homefolio" }
    ) {
        val stroke = 1.5.dp.toPx()
        val w = size.width
        val h = size.height
        fun arch(inset: Float, top: Float): Path = Path().apply {
            moveTo(inset, h - stroke)
            lineTo(inset, h * 0.46f)
            cubicTo(inset, top + h * 0.10f, w * 0.30f, top, w / 2f, top)
            cubicTo(w * 0.70f, top, w - inset, top + h * 0.10f, w - inset, h * 0.46f)
            lineTo(w - inset, h - stroke)
        }
        val line = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawPath(arch(stroke, stroke), color = tint, style = line)
        drawPath(arch(w * 0.24f, h * 0.20f), color = tint, style = line)
        drawCircle(color = tint, radius = 2.dp.toPx(), center = Offset(w / 2f, h * 0.62f))
        drawLine(
            color = tint,
            start = Offset(0f, h - stroke),
            end = Offset(w, h - stroke),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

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

/** Hero card: the double-arch curve carried into its top corners. */
@Composable
fun HeroCard(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(HfSpace.Xxl),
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

@Composable
fun HairlineDivider(modifier: Modifier = Modifier) = Hairline(modifier)

/** Serif section heading, sentence case. */
@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier,
        style = HfTextStyles.SectionTitle.copy(color = HfColors.Ivory),
    )
}

/** Section heading with an optional quiet action on the same baseline. */
@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    actionText: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SectionTitle(title, modifier = Modifier.weight(1f))
        if (actionText != null && onAction != null) {
            QuietAction(text = actionText, onClick = onAction)
        }
    }
}

// ---------------------------------------------------------------------------
// Ledger rows and stat blocks: label left, tabular figure right, one column.
// ---------------------------------------------------------------------------

/** Label left (wraps, never clipped), value right-aligned. */
@Composable
fun KeyValueRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: Color = HfColors.Ivory,
    valueSerif: Boolean = true
) {
    // Baseline, not centre: the serif figure and sans label have different
    // cap heights, so centring their boxes leaves the figure sitting high.
    // Trimmed line boxes (Typography.kt) make the shared baseline exact,
    // including when the label wraps to a second line.
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = HfSpace.Md),
    ) {
        Text(
            text = label,
            modifier = Modifier
                .weight(1f)
                .alignByBaseline(),
            style = HfTextStyles.Body.copy(color = HfColors.Secondary),
        )
        Spacer(Modifier.width(HfSpace.Lg))
        Text(
            text = value,
            modifier = Modifier.alignByBaseline(),
            style = (if (valueSerif) HfTextStyles.Figure else HfTextStyles.FigureSmall)
                .copy(color = valueColor),
            textAlign = TextAlign.End
        )
    }
}

/**
 * A ledger entry: title and optional supporting line left, figure right,
 * chevron only when the row goes somewhere. 48dp minimum touch target.
 */
@Composable
fun LedgerRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    valueColor: Color = HfColors.Ivory,
    onClick: (() -> Unit)? = null,
) {
    val haptics = LocalHapticFeedback.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = HfShape.MinTouchTarget)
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
            .padding(vertical = HfSpace.Md),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = HfTextStyles.Body.copy(color = HfColors.Secondary),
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
        Text(
            text = value,
            style = HfTextStyles.Figure.copy(color = valueColor),
            textAlign = TextAlign.End
        )
        if (onClick != null) {
            Spacer(Modifier.width(HfSpace.Sm))
            HfIcon(HfIcons.chevron, contentDescription = null, tint = HfColors.MutedSlate)
        }
    }
}

/** A stat is a label, a figure, and at most one supporting line. Nothing else. */
@Composable
fun StatBlock(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: Color = HfColors.Ivory,
    supporting: String? = null,
) {
    Column(modifier = modifier) {
        Text(
            text = label,
            style = HfTextStyles.BodySmall.copy(color = HfColors.Secondary),
        )
        Spacer(Modifier.height(HfSpace.Xs))
        Text(
            text = value,
            style = HfTextStyles.SectionTitle.copy(
                color = valueColor,
                fontFeatureSettings = HfTabularFigures,
            ),
        )
        if (supporting != null) {
            Spacer(Modifier.height(HfSpace.Xs))
            Text(
                text = supporting,
                style = HfTextStyles.Caption.copy(color = HfColors.MutedSlate),
            )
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
                    .heightIn(min = HfShape.MinTouchTarget)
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
                    .padding(horizontal = HfSpace.Lg, vertical = HfSpace.Md),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = option.name,
                    style = HfTextStyles.Body.copy(
                        color = if (selected) HfColors.OnChampagne else HfColors.Ivory,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    ),
                )
                if (option.maskedPan != null) {
                    Spacer(Modifier.width(HfSpace.Sm))
                    Text(
                        text = option.maskedPan,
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
// Quality badge: Complete / Estimated / Incomplete, in plain words
// ---------------------------------------------------------------------------

enum class QualityState(val label: String) {
    Complete("Complete"),
    Estimated("Estimated"),
    Incomplete("Incomplete")
}

@Composable
fun QualityBadge(state: QualityState, modifier: Modifier = Modifier) {
    val accent = when (state) {
        QualityState.Complete -> HfColors.Champagne
        QualityState.Estimated -> HfColors.Secondary
        QualityState.Incomplete -> HfColors.LossRose
    }
    val shape = RoundedCornerShape(HfShape.PillRadius)
    Row(
        modifier = modifier
            .clip(shape)
            .border(1.dp, HfColors.Hairline, shape)
            .semantics { contentDescription = "Data quality: ${state.label}" }
            .padding(horizontal = HfSpace.Sm, vertical = HfSpace.Xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(4.dp)
                .clip(CircleShape)
                .background(accent)
        )
        Spacer(Modifier.width(HfSpace.Xs))
        Text(
            text = state.label,
            style = HfTextStyles.Caption.copy(
                color = accent,
                fontWeight = FontWeight.Medium,
            ),
        )
    }
}

// ---------------------------------------------------------------------------
// Switch: champagne track + dark knob when on, slate outline + ivory knob off
// ---------------------------------------------------------------------------

@Composable
fun HomefolioSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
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
// Gain / loss text. Colour is never the only signal: ▲/▼ plus sign always.
// Gains champagne, losses muted rose, never green.
// ---------------------------------------------------------------------------

@Composable
fun DeltaText(
    amount: Long? = null,
    percent: Double? = null,
    suffix: String = "",
    hidden: Boolean = false,
    fontSize: Int = 14,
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
        style = HfTextStyles.FigureSmall.copy(
            color = if (isGain) HfColors.Champagne else HfColors.LossRose,
            fontSize = fontSize.sp,
            lineHeight = (fontSize + 4).sp,
        ),
    )
}

// ---------------------------------------------------------------------------
// Headers, hide-amounts control, quiet text actions
// ---------------------------------------------------------------------------

@Composable
fun HideAmountsButton(hidden: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    val haptics = LocalHapticFeedback.current
    Row(
        modifier = modifier
            .heightIn(min = HfShape.MinTouchTarget)
            .clip(RoundedCornerShape(HfShape.ControlRadius))
            .clickable(role = Role.Button) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onToggle()
            }
            .semantics {
                contentDescription = if (hidden) "Show amounts" else "Hide amounts"
            }
            .padding(horizontal = HfSpace.Sm, vertical = HfSpace.Md),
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
            .heightIn(min = HfShape.MinTouchTarget)
            .clip(RoundedCornerShape(HfShape.ControlRadius))
            .clickable(role = Role.Button, enabled = enabled) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .semantics { this.contentDescription = contentDescription }
            .padding(horizontal = HfSpace.Md, vertical = HfSpace.Md),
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

/** Serif screen title with optional arch mark and a trailing slot. */
@Composable
fun ScreenHeader(
    title: String,
    modifier: Modifier = Modifier,
    showArchMark: Boolean = false,
    trailing: @Composable (() -> Unit)? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = HfShape.PageMargin, vertical = HfSpace.Sm),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (showArchMark) {
            ArchMark()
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

/** Back arrow + serif title (+ optional wrapping subtitle / trailing text). */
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
            .padding(start = HfSpace.Sm, end = HfShape.PageMargin, top = HfSpace.Sm, bottom = HfSpace.Sm),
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
            Spacer(Modifier.width(HfSpace.Md))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = HfTextStyles.ScreenTitle.copy(color = HfColors.Ivory),
            )
            if (subtitle != null) {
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
                content()
                if (dismissText != null || (confirmText != null && onConfirm != null)) {
                    Spacer(Modifier.height(HfSpace.Xl))
                    Row(horizontalArrangement = Arrangement.spacedBy(HfSpace.Sm)) {
                        if (dismissText != null) {
                            SecondaryButton(
                                text = dismissText,
                                onClick = onDismissRequest,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (confirmText != null && onConfirm != null) {
                            PrimaryButton(
                                text = confirmText,
                                onClick = onConfirm,
                                modifier = Modifier.weight(1f),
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
            .padding(vertical = HfSpace.Xxl),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ArchMark(modifier = Modifier.size(40.dp))
        Spacer(Modifier.height(HfSpace.Lg))
        Text(
            text = title,
            style = HfTextStyles.SectionTitle.copy(color = HfColors.Ivory),
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(HfSpace.Sm))
        Text(
            text = body,
            modifier = Modifier.padding(horizontal = HfSpace.Xxl),
            style = HfTextStyles.Body.copy(color = HfColors.Secondary),
            textAlign = TextAlign.Center,
        )
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(HfSpace.Xl))
            PrimaryButton(
                text = actionLabel,
                onClick = onAction,
                modifier = Modifier.padding(horizontal = HfSpace.Xxl),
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
        ArchMark(modifier = Modifier.size(40.dp))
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
        horizontalArrangement = Arrangement.SpaceEvenly
    ) {
        options.forEach { option ->
            val isSelected = option == selected
            val container by animateColorAsState(
                targetValue = if (isSelected) HfColors.Higher else Color.Transparent,
                animationSpec = tween(HfMotion.DurationMs, easing = HfMotion.Easing),
                label = "rangeSelector",
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = HfShape.MinTouchTarget)
                    .clip(RoundedCornerShape(HfShape.ControlRadius))
                    .background(container)
                    .selectable(selected = isSelected, role = Role.Tab) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSelect(option)
                    }
                    .semantics { contentDescription = "Range $option" },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = option,
                    style = HfTextStyles.Label.copy(
                        color = if (isSelected) HfColors.Champagne else HfColors.MutedSlate,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        fontFeatureSettings = HfTabularFigures,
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
 * knows no amounts or dates: callers that want axis labels pass them
 * already formatted ([minLabel] / [maxLabel], and [startLabel] /
 * [endLabel] for the first/last dates). Labels render in mono caption
 * above and below the plot; with no labels the layout is unchanged.
 * Prefer ValueChart when real dated values are available — it scrubs.
 */
@Composable
fun LineChart(
    points: List<Float>,
    contentDescription: String,
    modifier: Modifier = Modifier,
    minLabel: String? = null,
    maxLabel: String? = null,
    startLabel: String? = null,
    endLabel: String? = null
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
        if (maxLabel != null) {
            Text(
                text = maxLabel,
                style = HfTextStyles.MonoCaption.copy(color = HfColors.MutedSlate),
            )
            Spacer(Modifier.height(HfSpace.Xs))
        }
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
        if (minLabel != null || startLabel != null || endLabel != null) {
            Spacer(Modifier.height(HfSpace.Xs))
            Row(modifier = Modifier.fillMaxWidth()) {
                if (minLabel != null) {
                    Text(
                        text = minLabel,
                        style = HfTextStyles.MonoCaption.copy(color = HfColors.MutedSlate),
                    )
                }
                Spacer(Modifier.weight(1f))
                val dateLabel = listOfNotNull(startLabel, endLabel).joinToString(" – ")
                if (dateLabel.isNotEmpty()) {
                    Text(
                        text = dateLabel,
                        style = HfTextStyles.MonoCaption.copy(color = HfColors.MutedSlate),
                    )
                }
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

/** Eye / eye-with-slash from the Homefolio set, kept for existing callers. */
@Composable
fun EyeIcon(slashed: Boolean, tint: Color, modifier: Modifier = Modifier) {
    HfIcon(
        icon = if (slashed) HfIcons.eyeOff else HfIcons.eye,
        contentDescription = null,
        modifier = modifier,
        tint = tint,
    )
}
