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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.TextFieldColors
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.delay

/**
 * The Homefolio design system: Chavanni web Passbook (khadi/indigo/
 * vermilion/marigold, 2dp corners, ledger rules, serif tabular
 * figures, uppercase mono eyebrows). Gains are web green; losses
 * vermilion. Everything sits on the 4dp grid. Touch targets stay
 * 48dp where web controls are smaller.
 */

// ---------------------------------------------------------------------------
// Motion: one entrance, fade and rise 8dp, FastOutSlowIn, once per screen.
// ---------------------------------------------------------------------------

/** Central haptics: one vocabulary. Nav/selection taps are silent;
 *  confirm = outcome accepted, reject = outcome refused/blocked. */
object HfHaptics {
    fun confirm(h: androidx.compose.ui.hapticfeedback.HapticFeedback) =
        h.performHapticFeedback(HapticFeedbackType.LongPress)
    fun reject(h: androidx.compose.ui.hapticfeedback.HapticFeedback) =
        h.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    fun scrubTick(h: androidx.compose.ui.hapticfeedback.HapticFeedback) =
        h.performHapticFeedback(HapticFeedbackType.TextHandleMove)
}

val LocalReducedMotion = androidx.compose.runtime.compositionLocalOf { false }

/** True when the system animator scale is 0 (reduced motion). */
@Composable
fun hfReducedMotion(): Boolean {
    if (LocalReducedMotion.current) return true
    val context = LocalContext.current
    return remember {
        android.provider.Settings.Global.getFloat(
            context.contentResolver,
            android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        ) == 0f
    }
}

@Composable
fun Modifier.hfEntrance(delayMillis: Int = 0): Modifier {
    val reduced = hfReducedMotion()
    var shown by remember { mutableStateOf(reduced) }
    LaunchedEffect(Unit) {
        if (reduced) { shown = true; return@LaunchedEffect }
        // Stagger is capped: hero/first block only, never a long cascade.
        val delay = delayMillis.coerceIn(0, 160)
        if (delay > 0) delay(delay.toLong())
        shown = true
    }
    val progress by animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = tween(
            if (reduced) 0 else HfMotion.EntranceMs,
            easing = HfMotion.Easing,
        ),
        label = "hfEntrance",
    )
    val risePx = with(LocalDensity.current) { HfSpace.Sm.toPx() }
    val gate = if (progress < 0.99f) {
        Modifier
            .clearAndSetSemantics { }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent().changes.forEach { it.consume() }
                    }
                }
            }
    } else {
        Modifier
    }
    return this.then(gate).then(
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
 * Passbook BrandMark (map §2.4): seal disc — fill-seal, seal-ring
 * stroke, seal-ink glyph. The glyph is the ledger arch, kept from
 * the app icon inside the web seal. Legacy name/API retained so
 * untouched screens keep compiling; [tint] is accepted for source
 * compatibility and no longer recolours the seal.
 */
@Composable
fun DoubleArchMark(modifier: Modifier = Modifier, tint: Color = HfColors.Champagne) {
    val palette = HfColors.palette
    Canvas(
        modifier = modifier
            .size(HfShape.ArchMarkSmall)
            .clearAndSetSemantics { }
    ) {
        val stroke = (size.minDimension * 0.055f).coerceAtLeast(1.dp.toPx())
        drawCircle(color = palette.seal, radius = size.minDimension / 2f)
        drawCircle(
            color = palette.sealRing,
            radius = size.minDimension / 2f - stroke,
            style = Stroke(width = stroke),
        )
        val inset = size.width * 0.28f
        val base = size.height * 0.72f
        val path = Path().apply {
            moveTo(inset, base)
            lineTo(inset, size.height * 0.48f)
            quadraticTo(inset, size.height * 0.28f, size.width / 2f, size.height * 0.28f)
            quadraticTo(size.width - inset, size.height * 0.28f, size.width - inset, size.height * 0.48f)
            lineTo(size.width - inset, base)
        }
        drawPath(
            path,
            color = palette.sealInk,
            style = Stroke(width = stroke, cap = StrokeCap.Round),
        )
        drawLine(
            color = palette.brandIcon,
            start = Offset(size.width * 0.24f, base),
            end = Offset(size.width * 0.76f, base),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}


// ---------------------------------------------------------------------------
// Cards and hairlines
// ---------------------------------------------------------------------------

/**
 * Open section, not a card (Ink & Marigold unboxed layout): sections
 * are separated by space + hairline ledger rules, never boxed.
 * The name/API is retained so every screen unboxes at once; the one
 * contained surface per screen is the arch hero or a sheet.
 */
@Composable
fun SectionCard(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(vertical = HfSpace.Sm),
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
            color = Color.Transparent,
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
            color = Color.Transparent
        ) {
            Column(modifier = Modifier.padding(contentPadding), content = content)
        }
    }
}

/**
 * The arch hero (SPEC-FIXES §3): identical geometry in both themes,
 * full content width, asymmetric arch radius, interior text
 * left-aligned with 24dp padding, never on the curve, never cropped.
 * The one contained surface on its screen.
 */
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
            topEnd = 28.dp,
            bottomStart = HfShape.HeroRadius,
            bottomEnd = HfShape.HeroRadius
        ),
        color = HfColors.Higher,
        border = BorderStroke(1.dp, HfColors.Hairline)
    ) {
        Column(modifier = Modifier.padding(contentPadding), content = content)
    }
}

/** Ledger hairline: the rule between entries in the book. */
@Composable
fun Hairline(modifier: Modifier = Modifier) {
    Box(modifier = modifier.fillMaxWidth().height(1.dp).background(HfColors.Hairline))
}

/**
 * Serif section heading, sentence case. Two lines at most: a heading is a
 * label, not a paragraph, and an unbounded one (long scope/person name
 * interpolated into a title) would push the section it names off-screen
 * at font_scale 1.3. TalkBack still reads the full string.
 */
@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier.semantics { heading() },
        style = HfTextStyles.SectionTitle.copy(color = HfColors.Ivory),
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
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
 * Label left, value right-aligned, first lines baseline-aligned. Label
 * [HfTextStyles.Body] 14, value [HfTextStyles.Figure] 15 serif tabular by
 * default ([valueSerif] = false or [valueStyle] for the sans/small
 * variants; [subRow] indents the label and drops it to BodySmall for
 * breakdown rows).
 *
 * The chevron slot (8dp gap + 20dp icon) is reserved on EVERY row,
 * chevron or not, so the figure column ends at one fixed coordinate
 * (28dp before the row's right edge) and never shifts between clickable
 * and plain rows in the same list.
 *
 * Overflow rule (v0.3.7): the figure never wraps mid-number and never
 * leaves the row. The value is measured first; if what remains for the
 * label would be under 96dp — ₹12,34,56,789.00 in a card on a 320dp
 * phone, or any crore figure at font_scale 1.3 — the row stacks: label
 * (with its supporting line) on its own line, figure right-aligned
 * below it on the same figure edge. Side by side, the label is capped
 * at three lines and the supporting line at two, both ellipsised, so a
 * 60-character label cannot tower beside a figure; TalkBack still reads
 * the full strings. A long [valueNote] is capped at 160dp wide so it
 * cannot widen the figure column and crush the label either.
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
    val rowModifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(HfShape.ControlRadius))
        .then(
            if (onClick != null) {
                Modifier.clickable(role = Role.Button) { onClick() }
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
        )
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        // Measure the figure column before laying out: the label gets
        // what is left, and if that is a sliver the row stacks instead
        // of crushing the label to a few characters per line.
        val measurer = rememberTextMeasurer()
        val density = LocalDensity.current
        fun measuredWidth(text: String, style: TextStyle) = with(density) {
            measurer.measure(text, style, softWrap = false, maxLines = 1)
                .size.width.toDp()
        }
        val figureColumnWidth = maxOf(
            measuredWidth(value, effectiveValueStyle),
            valueNote?.let {
                measuredWidth(it, HfTextStyles.Caption).coerceAtMost(160.dp)
            } ?: 0.dp,
        )
        val labelAvailable = maxWidth -
            (if (subRow) HfSpace.Lg else 0.dp) -
            HfSpace.Lg - figureColumnWidth - HfSpace.Sm - HfShape.IconSize
        val stacked = maxWidth.value.isFinite() && labelAvailable < 96.dp
        if (!stacked) {
            Row(modifier = rowModifier) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .alignByBaseline(),
                ) {
                    Text(
                        text = label,
                        style = effectiveLabelStyle.copy(color = HfColors.Secondary),
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (supporting != null) {
                        Spacer(Modifier.height(HfSpace.Xs))
                        Text(
                            text = supporting,
                            style = HfTextStyles.Caption.copy(color = HfColors.MutedSlate),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.width(HfSpace.Lg))
                Column(
                    modifier = Modifier.alignByBaseline(),
                    horizontalAlignment = Alignment.End,
                ) {
                    FitText(
                        text = value,
                        style = effectiveValueStyle.copy(color = valueColor),
                        textAlign = TextAlign.End,
                    )
                    if (valueNote != null) {
                        Spacer(Modifier.height(HfSpace.Xs))
                        Text(
                            text = valueNote,
                            modifier = Modifier.widthIn(max = 160.dp),
                            style = HfTextStyles.Caption.copy(color = HfColors.MutedSlate),
                            textAlign = TextAlign.End,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.width(HfSpace.Sm))
                ChevronSlot(chevron)
            }
        } else {
            Column(modifier = rowModifier) {
                Row(verticalAlignment = Alignment.Top) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = label,
                            style = effectiveLabelStyle.copy(color = HfColors.Secondary),
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (supporting != null) {
                            Spacer(Modifier.height(HfSpace.Xs))
                            Text(
                                text = supporting,
                                style = HfTextStyles.Caption.copy(
                                    color = HfColors.MutedSlate,
                                ),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Spacer(Modifier.width(HfSpace.Sm))
                    ChevronSlot(chevron)
                }
                Spacer(Modifier.height(HfSpace.Xs))
                // Same figure edge as the side-by-side row: the reserved
                // chevron slot (8 + 20) stays empty on the figure line.
                FitText(
                    text = value,
                    modifier = Modifier
                        .align(Alignment.End)
                        .padding(end = HfSpace.Sm + HfShape.IconSize),
                    style = effectiveValueStyle.copy(color = valueColor),
                    textAlign = TextAlign.End,
                )
                if (valueNote != null) {
                    Spacer(Modifier.height(HfSpace.Xs))
                    Text(
                        text = valueNote,
                        modifier = Modifier
                            .align(Alignment.End)
                            .padding(end = HfSpace.Sm + HfShape.IconSize),
                        style = HfTextStyles.Caption.copy(color = HfColors.MutedSlate),
                        textAlign = TextAlign.End,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * The reserved chevron slot shared by both KeyValueRow layouts. The
 * glyph is centred in its 20dp box and the title's cap centre sits
 * about 9dp below the row top, so one −1dp lift centres it on the cap
 * line — the same lift NavRow and MoreRow use, so every chevron in the
 * app sits on the same optical line relative to its title.
 */
@Composable
private fun ChevronSlot(chevron: Boolean) {
    Box(modifier = Modifier.size(HfShape.IconSize)) {
        if (chevron) {
            HfIcon(
                icon = HfIcons.chevronRight,
                contentDescription = null,
                modifier = Modifier.offset(y = (-1).dp),
                tint = HfColors.MutedSlate,
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Scope chips (Family / person + masked PAN), horizontally scrollable.
// Chips are the only pill in the system.
// ---------------------------------------------------------------------------

data class ScopeOption(
    val id: String,
    val name: String,
    val maskedPan: String? = null,
    /** Net-worth caption in the scope sheet, when known. */
    val caption: String? = null,
)

@Composable
fun ScopeChips(
    options: List<ScopeOption>,
    selectedId: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()
    LaunchedEffect(selectedId, options) {
        val idx = options.indexOfFirst { it.id == selectedId }
        if (idx >= 0) listState.animateScrollToItem(idx)
    }
    LazyRow(
        state = listState,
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
                        color = if (selected) HfColors.Champagne else HfColors.Outline,
                        shape = shape
                    )
                    .selectable(selected = selected, role = Role.RadioButton) { onSelect(option.id) }
                    .semantics(mergeDescendants = true) {
                        contentDescription =
                            if (option.maskedPan != null) {
                                "${option.name}, PAN ending ${option.maskedPan.takeLast(4)}"
                            } else {
                                option.name
                            }
                    }
                    .padding(horizontal = HfSpace.Lg, vertical = HfSpace.Md)
                    .heightIn(min = 24.dp),
            ) {
                // Baseline-aligned, and SemiBold in both states: selection
                // is carried by the container, so the chip never changes
                // width when selected. The name is capped and ellipsised:
                // a 60-character person name must not make a chip wider
                // than the phone, pushing the PAN and the next chip off
                // the row with no visible end. The PAN never wraps.
                Text(
                    text = option.name,
                    modifier = Modifier
                        .alignByBaseline()
                        .widthIn(max = 168.dp),
                    style = HfTextStyles.Body.copy(
                        color = if (selected) HfColors.OnChampagne else HfColors.Ivory,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (option.maskedPan != null) {
                    Spacer(Modifier.width(HfSpace.Sm))
                    Text(
                        text = option.maskedPan,
                        modifier = Modifier.alignByBaseline().widthIn(max = 96.dp),
                        style = HfTextStyles.MonoCaption.copy(
                            color = if (selected) HfColors.OnChampagne else HfColors.MutedSlate,
                        ),
                        softWrap = false,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Switch: vermilion check track + check-ink knob when on, rule outline + raised knob off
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
            checkedTrackColor = HfColors.palette.check,
            checkedThumbColor = HfColors.palette.checkInk,
            checkedBorderColor = HfColors.palette.checkEdge,
            uncheckedTrackColor = HfColors.Higher,
            uncheckedThumbColor = HfColors.Raised,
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
                HfHaptics.confirm(haptics)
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
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Spacer(Modifier.height(HfSpace.Xs))
                Text(
                    text = subtitle,
                    style = HfTextStyles.Caption.copy(color = HfColors.MutedSlate),
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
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
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Spacer(Modifier.height(HfSpace.Xs))
                Text(
                    text = subtitle,
                    style = HfTextStyles.Caption.copy(color = HfColors.MutedSlate),
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(HfSpace.Md))
        HfIcon(
            icon = HfIcons.chevronRight,
            contentDescription = null,
            // One −1dp lift to the title's cap line, as in KeyValueRow.
            modifier = Modifier.offset(y = (-1).dp),
            tint = HfColors.MutedSlate,
        )
    }
}

// ---------------------------------------------------------------------------
// Gain / loss text. Colour is never the only signal: ▲/▼ plus sign always.
// Gains web green, losses vermilion (Passbook; colour never alone).
// ---------------------------------------------------------------------------

/**
 * Gain/loss figure. The arrow, sign and amount are joined with
 * non-breaking spaces, so the number itself can never split across
 * lines or leave its arrow orphaned; the only wrap points are before
 * the parenthesised percent and before [suffix], which is where a
 * crore-scale delta at font_scale 1.3 should break. Callers placing
 * this in a right-aligned figure column pass [textAlign] = End so a
 * wrapped percent stays on the figure edge instead of ragging left.
 */
@Composable
fun DeltaText(
    amount: Long? = null,
    percent: Double? = null,
    suffix: String = "",
    hidden: Boolean = false,
    style: TextStyle = HfTextStyles.FigureSmall,
    modifier: Modifier = Modifier,
    textAlign: TextAlign = TextAlign.Start
) {
    val reference = amount?.toDouble() ?: percent
    val isZeroOrUnknown = reference == null || reference == 0.0
    val isGain = (reference ?: 0.0) > 0
    val nbsp = '\u00A0'
    val body = when {
        hidden && amount != null -> MASKED_AMOUNT.replace(' ', nbsp)
        hidden -> "•••••"
        amount != null && percent != null ->
            "${formatSignedRupees(amount)} (${formatSignedPercent(percent)})"
        amount != null -> formatSignedRupees(amount)
        percent != null -> formatSignedPercent(percent)
        else -> UNKNOWN_VALUE
    }
    // Hidden or exactly zero: ivory, no arrow — direction must not leak
    // through colour/arrow when amounts are hidden, and zero is not a gain.
    val neutral = hidden || isZeroOrUnknown
    val spoken = when {
        hidden -> "amount hidden"
        isZeroOrUnknown -> "no change $body$suffix"
        isGain -> "gain $body$suffix"
        else -> "loss $body$suffix"
    }
    Text(
        text = if (neutral) "$body$suffix" else "${if (isGain) "▲" else "▼"}$nbsp$body$suffix",
        modifier = modifier.semantics { contentDescription = spoken },
        style = style.copy(
            color = when {
                neutral -> HfColors.Ivory
                isGain -> HfColors.Gain
                else -> HfColors.LossRose
            },
        ),
        textAlign = textAlign,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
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
    // The label is the first thing to go when the header runs out of
    // room: on a 320dp phone, or at font_scale 1.3 on a 360dp one,
    // "Add" + "Hide amounts" beside the arch mark left the Holdings
    // title a 35-70dp sliver to wrap in. The eye icon plus the
    // semantics label carry the action on their own; the text returns
    // whenever there is width for it.
    val configuration = LocalConfiguration.current
    val showLabel = configuration.screenWidthDp >= 420 ||
        (configuration.screenWidthDp >= 340 && configuration.fontScale < 1.2f)
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(HfShape.ControlRadius))
            .clickable(role = Role.Button) {
                onToggle()
            }
            .semantics(mergeDescendants = true) {
                contentDescription = if (hidden) "Show amounts" else "Hide amounts"
            }
            .padding(vertical = HfSpace.Md, horizontal = HfSpace.Sm)
            .heightIn(min = 48.dp)
            .widthIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        HfIcon(
            icon = if (hidden) HfIcons.eye else HfIcons.eyeOff,
            contentDescription = null,
            tint = HfColors.Secondary,
        )
        if (showLabel) {
            Spacer(Modifier.width(HfSpace.Sm))
            Text(
                text = if (hidden) "Show amounts" else "Hide amounts",
                style = HfTextStyles.Label.copy(color = HfColors.Secondary),
                softWrap = false,
                maxLines = 1,
            )
        }
    }
}

/**
 * Icon-only hide/show-amounts toggle for screen headers where even the
 * label-less [HideAmountsButton] row is too wide beside other actions
 * (Summary, Holdings): a 48dp eye target keeps the title on one line at
 * 320dp / font_scale 1.3. The spoken label matches [HideAmountsButton].
 */
@Composable
fun HideAmountsIconButton(hidden: Boolean, onToggle: () -> Unit) {
    Box(
        modifier = Modifier
            .size(HfShape.MinTouchTarget)
            .clip(RoundedCornerShape(HfShape.ControlRadius))
            .clickable(role = Role.Button) { onToggle() }
            .semantics {
                contentDescription = if (hidden) "Show amounts" else "Hide amounts"
            },
        contentAlignment = Alignment.Center,
    ) {
        HfIcon(
            icon = if (hidden) HfIcons.eye else HfIcons.eyeOff,
            contentDescription = null,
            tint = HfColors.Secondary,
        )
    }
}

/**
 * Hero figure that never wraps mid-number and never leaves its card:
 * measured at the token size, scaled down only when the figure itself
 * (e.g. ₹12,34,56,789 at 320dp / font_scale 1.3) is wider than the
 * card's inner width. Normal figures render at the exact token size.
 */
/** Pure fitted-scale math. Floor never exceeds base size (MonoCaption
 * 11.5sp with a 12sp floor threw coerceIn min>max and crashed Summary). */
internal fun fittedScale(
    baseSp: Float,
    availablePx: Float,
    measuredPx: Int,
    minScale: Float = 0.62f,
): Float {
    if (baseSp <= 0f || measuredPx <= 0 || availablePx <= 0f) return 1f
    if (measuredPx <= availablePx) return 1f
    val floorSp = minOf(if (baseSp >= 24f) 18f else 12f, baseSp)
    val floorScale = (floorSp / baseSp).coerceIn(minOf(minScale, 1f), 1f)
    val rawScale = (availablePx / measuredPx).coerceIn(floorScale, 1f)
    val quantisedSp = kotlin.math.floor(baseSp * rawScale * 2f) / 2f
    return (quantisedSp / baseSp).coerceIn(floorScale, 1f)
}

@Composable
fun FitFigure(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    textAlign: TextAlign = TextAlign.Start,
) {
    BoxWithConstraints(modifier = modifier) {
        val measurer = rememberTextMeasurer()
        val maxWidthPx = with(LocalDensity.current) { maxWidth.toPx() }
        val measuredWidth = remember(text, style, maxWidthPx) {
            measurer.measure(
                text = AnnotatedString(text),
                style = style,
                softWrap = false,
                maxLines = 1,
            ).size.width
        }
        val rawScale = if (measuredWidth > maxWidthPx && measuredWidth > 0) {
            maxWidthPx / measuredWidth
        } else {
            1f
        }
        // Floor by role: never shrink below 11sp (hero) / 12sp (row
        // figures) — below that the row stacks instead. Quantise to
        // 0.5sp steps so neighbouring rows share sizes, and scale
        // tracking with size so tight figures stay tight.
        val baseSp = if (style.fontSize.isSpecified) style.fontSize.value else 15f
        val scale = fittedScale(baseSp, maxWidthPx, measuredWidth)
        val quantisedSp = baseSp * scale
        Text(
            text = text,
            style = if (scale < 1f) {
                style.copy(
                    fontSize = androidx.compose.ui.unit.TextUnit(
                        quantisedSp,
                        androidx.compose.ui.unit.TextUnitType.Sp,
                    ),
                    lineHeight = if (style.lineHeight.isSpecified) {
                        style.lineHeight * scale
                    } else {
                        style.lineHeight
                    },
                    letterSpacing = if (style.letterSpacing.isSpecified) {
                        style.letterSpacing * scale
                    } else {
                        style.letterSpacing
                    },
                )
            } else {
                style
            },
            textAlign = textAlign,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** Money/label text that fits by shrinking (quantised), never ellipsises. */
@Composable
fun FitText(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    textAlign: TextAlign = TextAlign.Start,
) = FitFigure(text = text, style = style, modifier = modifier, textAlign = textAlign)

/** Quiet accent text action, 48dp target, optional leading icon. */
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
                onClick()
            }
            .semantics(mergeDescendants = true) {
                this.contentDescription = contentDescription
            }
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
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Serif screen title with the arch mark and a trailing slot. The mark is
 * shown by default so every tab title sits at x=60 (20 margin + 28 mark
 * + 12 gap), and the header is 64dp tall whether or not a trailing
 * action is present, so titles never jump between tabs.
 *
 * Below 360dp wide the mark is dropped on every header alike: at 320dp
 * the mark plus a trailing action ("Add" + hide-amounts on Holdings,
 * "Private family ledger" on FirstRun) left the title too little room
 * and it wrapped mid-word. Dropping it everywhere keeps the title x
 * identical across tabs on that device, and the title itself is one
 * ellipsised line so the 64dp header height can never grow.
 */
@Composable
fun ScreenHeader(
    title: String,
    modifier: Modifier = Modifier,
    showArchMark: Boolean = true,
    trailing: @Composable (() -> Unit)? = null
) {
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val headerMaxWidth = maxWidth
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = HfShape.PageMargin, vertical = HfSpace.Sm)
                .heightIn(min = HfShape.MinTouchTarget),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (showArchMark && headerMaxWidth >= 360.dp) {
                DoubleArchMark()
                Spacer(Modifier.width(HfSpace.Md))
            }
            Text(
                text = title,
                modifier = Modifier.weight(1f).semantics { heading() },
                style = HfTextStyles.ScreenTitle.copy(color = HfColors.Ivory),
                softWrap = false,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            trailing?.invoke()
        }
    }
}

/**
 * Back arrow + serif title (+ optional subtitle / trailing text).
 * Always 64dp tall for a one-line title; with [onBack] = null the
 * back-button slot is still reserved, so the title sits at x=60 — the
 * same title column as [ScreenHeader] — either way and never jumps
 * between screens with and without a back button, or between a tab and
 * the detail screen pushed from it.
 *
 * The title is a holding name as often as a fixed string, so it is
 * capped at two ellipsised lines: a 60-character fund name at 24sp
 * previously grew the header to five lines and pushed the hero below
 * the fold. The subtitle is capped the same way, and [trailingText]
 * (e.g. "Step 2 of 2") never wraps or steals title width beyond its
 * one line.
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
            .padding(start = HfSpace.Md, end = HfShape.PageMargin, top = HfSpace.Sm, bottom = HfSpace.Sm)
            .heightIn(min = HfShape.MinTouchTarget),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onBack != null) {
            IconButton(
                onClick = {
                    onBack()
                },
                modifier = Modifier.size(HfShape.MinTouchTarget).clip(RoundedCornerShape(HfShape.ControlRadius)),
            ) {
                HfIcon(HfIcons.back, contentDescription = "Back", tint = HfColors.Ivory)
            }
        } else {
            Spacer(Modifier.width(HfShape.MinTouchTarget))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                modifier = Modifier.semantics { heading() },
                style = HfTextStyles.ScreenTitle.copy(color = HfColors.Ivory),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Spacer(Modifier.height(HfSpace.Xs))
                Text(
                    text = subtitle,
                    style = HfTextStyles.BodySmall.copy(color = HfColors.MutedSlate),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (trailingText != null) {
            Spacer(Modifier.width(HfSpace.Md))
            Text(
                text = trailingText,
                style = HfTextStyles.Caption.copy(color = HfColors.Secondary),
                softWrap = false,
                maxLines = 1,
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Buttons: vermilion primary (primary-ink text), raised secondary (hairline).
// Control radius 12, one height, haptic on the primary action.
// ---------------------------------------------------------------------------

@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    destructive: Boolean = false,
    // Second line in caption size (SPEC-FIXES §6.1: the import Add
    // button's clause — replaces/skips/still-waiting — so the button
    // never under-describes what it does at 320dp / font_scale 1.3).
    clause: String? = null
) {
    val haptics = LocalHapticFeedback.current
    Button(
        onClick = {
            HfHaptics.confirm(haptics)
            onClick()
        },
        enabled = enabled,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp),
        shape = RoundedCornerShape(HfShape.ControlRadius),
        contentPadding = PaddingValues(horizontal = HfSpace.Lg, vertical = HfSpace.Md),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (destructive) HfColors.LossRose else HfColors.Primary,
            contentColor = if (destructive) HfColors.LossInk else HfColors.OnPrimary,
            disabledContainerColor = HfColors.Higher,
            disabledContentColor = HfColors.MutedSlate
        ),
        elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp, pressedElevation = 0.dp, focusedElevation = 0.dp, hoveredElevation = 0.dp, disabledElevation = 0.dp)
    ) {
        // Centred when it wraps: a two-line label ("Preview Schedule
        // 112A worksheet" at font_scale 1.3) previously ragged left
        // inside a centred button. Two lines at most, then ellipsis —
        // a button label is an action, not a paragraph.
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = text,
                style = HfTextStyles.CardTitle.copy(
                    color = when {
                        !enabled -> HfColors.MutedSlate
                        destructive -> HfColors.LossInk
                        else -> HfColors.OnPrimary
                    },
                ),
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (clause != null) {
                Text(
                    text = clause,
                    style = HfTextStyles.Caption.copy(
                        color = when {
                            !enabled -> HfColors.MutedSlate
                            destructive -> HfColors.LossInk
                            else -> HfColors.OnPrimary
                        },
                    ),
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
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
        contentPadding = PaddingValues(horizontal = HfSpace.Lg, vertical = HfSpace.Md),
        colors = ButtonDefaults.buttonColors(
            containerColor = HfColors.Raised,
            contentColor = HfColors.Ivory,
            disabledContainerColor = HfColors.Raised,
            disabledContentColor = HfColors.MutedSlate
        ),
        border = BorderStroke(1.dp, HfColors.Outline),
        elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp, pressedElevation = 0.dp, focusedElevation = 0.dp, hoveredElevation = 0.dp, disabledElevation = 0.dp)
    ) {
        // Centred when it wraps: a two-line label ("Preview Schedule
        // 112A worksheet" at font_scale 1.3) previously ragged left
        // inside a centred button. Two lines at most, then ellipsis —
        // a button label is an action, not a paragraph.
        Text(
            text = text,
            style = HfTextStyles.CardTitle.copy(
                color = if (enabled) HfColors.Ivory else HfColors.MutedSlate,
            ),
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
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
 *
 * Overflow rules (v0.3.7): the surface always takes the full dialog
 * width (capped at 520dp on large screens) so title, content and
 * buttons share one pair of edges whatever the content is; the title
 * is capped at two lines; content scrolls past half the screen height
 * (480dp at most) so landscape and font_scale 1.3 cannot push the
 * buttons off-screen; and when either button label is too wide for a
 * half-width button — "Allow and refresh" already wrapped at
 * font_scale 1.0 on a 320dp phone — the buttons stack full-width in
 * the same order instead of wrapping inside equal-height halves.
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
    busy: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    Dialog(onDismissRequest = { if (!busy) onDismissRequest() }) {
        Surface(
            modifier = modifier
                .widthIn(max = HfShape.DialogMaxWidth)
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
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(HfSpace.CardPadding),
            ) {
                Text(
                    text = title,
                    modifier = Modifier.semantics { heading() },
                    style = HfTextStyles.SectionTitle.copy(color = HfColors.Ivory),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(HfSpace.Md))
                // One dialog rule for every call site: content scrolls
                // past half the screen (never more than 480dp) and the
                // surface rides above the keyboard, so the button row
                // is never pushed off-screen in landscape either.
                val screenHeightDp = LocalConfiguration.current.screenHeightDp
                Column(
                    modifier = Modifier
                        .heightIn(
                            max = (screenHeightDp / 2).dp.coerceIn(160.dp, 480.dp),
                        )
                        .verticalScroll(rememberScrollState()),
                ) {
                    content()
                }
                if (dismissText != null || (confirmText != null && onConfirm != null)) {
                    Spacer(Modifier.height(HfSpace.Xl))
                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        val measurer = rememberTextMeasurer()
                        val density = LocalDensity.current
                        fun labelWidth(text: String) = with(density) {
                            measurer.measure(
                                text,
                                HfTextStyles.CardTitle,
                                softWrap = false,
                                maxLines = 1,
                            ).size.width.toDp()
                        }
                        val bothButtons = dismissText != null &&
                            confirmText != null && onConfirm != null
                        // Half-width button text room: half the row,
                        // minus the gap share and the Lg side padding.
                        val halfTextRoom = (maxWidth - HfSpace.Sm) / 2 - HfSpace.Lg * 2
                        val stackButtons = bothButtons && (
                            labelWidth(dismissText!!) > halfTextRoom ||
                                labelWidth(confirmText!!) > halfTextRoom
                            )
                        if (stackButtons) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(HfSpace.Sm),
                            ) {
                                SecondaryButton(
                                    text = dismissText!!,
                                    onClick = onDismissRequest,
                                    enabled = !busy,
                                )
                                PrimaryButton(
                                    text = confirmText!!,
                                    onClick = onConfirm!!,
                                    enabled = confirmEnabled && !busy,
                                    destructive = destructive,
                                )
                            }
                        } else {
                            // Equal heights: a two-line confirm grows
                            // both buttons.
                            Row(
                                modifier = Modifier.height(IntrinsicSize.Min),
                                horizontalArrangement = Arrangement.spacedBy(HfSpace.Sm),
                            ) {
                                if (dismissText != null) {
                                    SecondaryButton(
                                        text = dismissText,
                                        onClick = onDismissRequest,
                                        enabled = !busy,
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
                                        enabled = confirmEnabled && !busy,
                                        destructive = destructive,
                                    )
                                }
                            }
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
    art: EmptyArt = EmptyArt.Ledger,
) {
    // v0.4.1 crash fix: EmptyState used to always verticalScroll, but
    // callers place it inside already-scrollable parents (Summary/Tax
    // verticalScroll columns, Holdings LazyColumn item). A vertically
    // scrollable measured with infinite max height throws
    // IllegalStateException — hit on device after a CAS import left a
    // scope/filter with no holdings to show. Only scroll when the
    // incoming height is bounded (full-screen callers, landscape /
    // large-font overflow); inside a scrolling parent the parent
    // already scrolls, so render a plain column.
    BoxWithConstraints(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        val boundedHeight = maxHeight != androidx.compose.ui.unit.Dp.Infinity
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (boundedHeight) {
                        Modifier.verticalScroll(rememberScrollState())
                    } else {
                        Modifier
                    },
                )
                .padding(horizontal = HfShape.PageMargin, vertical = HfSpace.Xxl),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
        EmptyArtImage(art = art)
        Spacer(Modifier.height(HfSpace.Lg))
        Text(
            text = title,
            modifier = Modifier.semantics { heading() },
            style = HfTextStyles.SectionTitle.copy(color = HfColors.Ivory),
            textAlign = TextAlign.Center,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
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
}

@Composable
fun LedgerLoadingState(message: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            // Same margin and rhythm as EmptyState: a long message
            // previously wrapped edge-to-edge with no page margin.
            .padding(horizontal = HfShape.PageMargin, vertical = HfSpace.Xxl)
            .semantics(mergeDescendants = true) { contentDescription = message; liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // No looping spinner (MOTION.md): the arch outline plus the
        // stage text is the progress indication; where a true
        // fraction exists the caller shows ImportArchFill instead.
        ArchMark(size = 72.dp)
        Spacer(Modifier.height(HfSpace.Lg))
        Text(
            text = message,
            style = HfTextStyles.Body.copy(color = HfColors.Secondary),
            textAlign = TextAlign.Center,
        )
    }
}

// ---------------------------------------------------------------------------
// Range selector (1M / 6M / 1Y / All) and the chart-main line chart
// ---------------------------------------------------------------------------

@Composable
fun RangeSelector(
    options: List<String>,
    selected: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    // One range-chip component everywhere (SPEC-FIXES §4): 36dp
    // visual pill inside a 48dp target, hairline outline, selected
    // = accent fill with on-accent-fill text.
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(HfSpace.Sm)
    ) {
        options.forEach { option ->
            val isSelected = option == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = HfShape.MinTouchTarget)
                    .selectable(selected = isSelected, role = Role.RadioButton) {
                        onSelect(option)
                    }
                    .semantics(mergeDescendants = true) {
                        contentDescription = "Range $option"
                    },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(36.dp)
                        .clip(RoundedCornerShape(HfShape.PillRadius))
                        .background(
                            if (isSelected) HfColors.AccentFill
                            else HfColors.Raised
                        )
                        .border(
                            1.dp,
                            if (isSelected) HfColors.AccentFill
                            else HfColors.Hairline,
                            RoundedCornerShape(HfShape.PillRadius),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = option,
                        style = HfTextStyles.Label.copy(
                            color = if (isSelected) {
                                HfColors.OnAccentFill
                            } else {
                                HfColors.Secondary
                            },
                        ),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

/**
 * The crafted chart: one chart-main line over a muted ledger grid, a very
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
            val sidePad = HfSpace.Sm.toPx()
            val usableHeight = size.height - topPad - bottomPad
            val usableWidth = size.width - sidePad * 2
            val stepX = usableWidth / (points.size - 1)
            fun pointAt(index: Int): Offset {
                val clamped = points[index].coerceIn(0f, 1f)
                return Offset(sidePad + stepX * index, topPad + (1f - clamped) * usableHeight)
            }
            // Muted ledger grid: three rules and the baseline, ending
            // on the same side edges as the data (and the range labels
            // below) instead of bleeding 4dp past them on both sides.
            listOf(0.25f, 0.5f, 0.75f).forEach { fraction ->
                val y = topPad + fraction * usableHeight
                drawLine(
                    color = HfColors.GridLine,
                    start = Offset(sidePad, y),
                    end = Offset(size.width - sidePad, y),
                    strokeWidth = 1.dp.toPx(),
                )
            }
            val baselineY = size.height - bottomPad / 2f
            drawLine(
                color = HfColors.Hairline,
                start = Offset(sidePad, baselineY),
                end = Offset(size.width - sidePad, baselineY),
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
                // Ring radius a half-stroke inside the dot, so its
                // outer edge lands on the canvas edge instead of being
                // clipped by it (the end point sits 4dp from the edge).
                drawCircle(
                    color = HfColors.Ivory,
                    radius = HfSpace.Xs.toPx() - 0.5.dp.toPx(),
                    center = end,
                    style = Stroke(width = 1.dp.toPx()),
                )
            }
        }
    }
}

/** Legend line sample: a short rule in the series colour, not a dot. */
@Composable
fun LegendDot(color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .width(HfSpace.Lg)
            .height(2.dp)
            .clip(RoundedCornerShape(HfShape.BarRadius))
            .background(color)
    )
}

// ---------------------------------------------------------------------------
// One chip, one field, one icon tile — feature screens do not copy these.
// ---------------------------------------------------------------------------

@Composable
fun HfChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentDescription: String = label,
) {
    val shape = RoundedCornerShape(HfShape.PillRadius)
    val container by animateColorAsState(
        targetValue = when {
            selected -> HfColors.AccentFill
            else -> HfColors.Raised
        },
        animationSpec = tween(HfMotion.DurationMs, easing = HfMotion.Easing),
        label = "hfChip",
    )
    Box(
        modifier = modifier
            .clip(shape)
            .background(container)
            .border(
                1.dp,
                if (selected) HfColors.Champagne else HfColors.Outline,
                shape,
            )
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton) { onClick() }
            .semantics(mergeDescendants = true) { this.contentDescription = contentDescription }
            .padding(horizontal = HfSpace.Lg, vertical = HfSpace.Md)
            .heightIn(min = 24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = HfTextStyles.Label.copy(
                color = when {
                    !enabled -> HfColors.MutedSlate
                    selected -> HfColors.OnAccentFill
                    else -> HfColors.Secondary
                },
            ),
            softWrap = false,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The one field colour set: Outline unfocused (1.4.11), accent focused. */
@Composable
fun hfFieldColors(): TextFieldColors = OutlinedTextFieldDefaults.colors(
    focusedContainerColor = HfColors.Background,
    unfocusedContainerColor = HfColors.Background,
    disabledContainerColor = HfColors.Background,
    errorContainerColor = HfColors.Background,
    focusedBorderColor = HfColors.Champagne,
    unfocusedBorderColor = HfColors.Outline,
    disabledBorderColor = HfColors.Hairline,
    errorBorderColor = HfColors.LossRose,
    focusedTextColor = HfColors.Ivory,
    unfocusedTextColor = HfColors.Ivory,
    disabledTextColor = HfColors.MutedSlate,
    errorTextColor = HfColors.Ivory,
    cursorColor = HfColors.Champagne,
    errorCursorColor = HfColors.LossRose,
    focusedLabelColor = HfColors.Champagne,
    unfocusedLabelColor = HfColors.MutedSlate,
    focusedPlaceholderColor = HfColors.MutedSlate,
    unfocusedPlaceholderColor = HfColors.MutedSlate,
    focusedSupportingTextColor = HfColors.MutedSlate,
    unfocusedSupportingTextColor = HfColors.MutedSlate,
    errorSupportingTextColor = HfColors.LossRose,
)

@Composable
fun HfTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String? = null,
    enabled: Boolean = true,
    isError: Boolean = false,
    singleLine: Boolean = true,
    keyboardOptions: androidx.compose.foundation.text.KeyboardOptions =
        androidx.compose.foundation.text.KeyboardOptions.Default,
    visualTransformation: androidx.compose.ui.text.input.VisualTransformation =
        androidx.compose.ui.text.input.VisualTransformation.None,
    supportingText: String? = null,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth().heightIn(min = 56.dp),
        enabled = enabled,
        isError = isError,
        singleLine = singleLine,
        label = label?.let { { Text(it, style = HfTextStyles.Label) } },
        placeholder = placeholder?.let {
            { Text(it, style = HfTextStyles.Input.copy(color = HfColors.MutedSlate)) }
        },
        supportingText = supportingText?.let {
            { Text(it, style = HfTextStyles.Caption) }
        },
        textStyle = HfTextStyles.Input.copy(color = HfColors.Ivory),
        keyboardOptions = keyboardOptions,
        visualTransformation = visualTransformation,
        shape = RoundedCornerShape(HfShape.ControlRadius),
        colors = hfFieldColors(),
    )
}

/** Icon tile, kept only where a door needs a mark (FirstRun). */
@Composable
fun HfIconTile(icon: ImageVector, modifier: Modifier = Modifier, tint: Color = HfColors.Secondary, tileColor: Color = HfColors.Higher) {
    Box(
        modifier = modifier
            .size(40.dp)
            .clip(RoundedCornerShape(HfShape.ControlRadius))
            .background(tileColor),
        contentAlignment = Alignment.Center,
    ) {
        HfIcon(icon = icon, contentDescription = null, tint = tint)
    }
}

/** Centred max-width content column for wide windows; safe-drawing insets. */
@Composable
fun HfContentWidth(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        Box(
            Modifier
                .widthIn(max = HfShape.ContentMaxWidth)
                .fillMaxWidth(),
        ) { content() }
    }
}
