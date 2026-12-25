package com.homefolio.app.ui.components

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// ---------------------------------------------------------------------------
// Signature arch mark: courtyard doorway outline with a champagne lamp dot.
// ---------------------------------------------------------------------------

@Composable
fun ArchMark(modifier: Modifier = Modifier, tint: Color = HfColors.Champagne) {
    Canvas(
        modifier = modifier
            .size(28.dp)
            .semantics { contentDescription = "Homefolio" }
    ) {
        val stroke = 2.dp.toPx()
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(stroke, h - stroke)
            lineTo(stroke, h * 0.42f)
            quadraticTo(stroke, stroke, w / 2f, stroke)
            quadraticTo(w - stroke, stroke, w - stroke, h * 0.42f)
            lineTo(w - stroke, h - stroke)
        }
        drawPath(path, color = tint, style = Stroke(width = stroke))
        drawCircle(color = tint, radius = 2.6.dp.toPx(), center = Offset(w / 2f, h * 0.58f))
        drawLine(
            color = tint,
            start = Offset(w * 0.30f, h - stroke),
            end = Offset(w * 0.70f, h - stroke),
            strokeWidth = stroke
        )
    }
}

// ---------------------------------------------------------------------------
// Cards
// ---------------------------------------------------------------------------

/** Standard raised section card, 22dp radius, hairline border, no shadow. */
@Composable
fun SectionCard(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(20.dp),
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

/** Hero card with the subtle arch curve on its top corners. */
@Composable
fun HeroCard(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(24.dp),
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
        color = HfColors.Ivory,
        fontFamily = HfType.Display,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp
    )
}

/** Label left (wraps, never clipped), value right-aligned. */
@Composable
fun KeyValueRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: Color = HfColors.Ivory,
    valueSerif: Boolean = true
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            color = HfColors.Secondary,
            fontFamily = HfType.Body,
            fontSize = 15.sp
        )
        Spacer(Modifier.width(16.dp))
        Text(
            text = value,
            color = valueColor,
            fontFamily = if (valueSerif) HfType.Display else HfType.Body,
            fontWeight = FontWeight.SemiBold,
            fontSize = 16.sp,
            textAlign = TextAlign.End
        )
    }
}

// ---------------------------------------------------------------------------
// Scope chips (Family / person + masked PAN), horizontally scrollable
// ---------------------------------------------------------------------------

data class ScopeOption(val id: String, val name: String, val maskedPan: String? = null)

@Composable
fun ScopeChips(
    options: List<ScopeOption>,
    selectedId: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(horizontal = HfShape.PageMargin)
    ) {
        items(options, key = { it.id }) { option ->
            val selected = option.id == selectedId
            val shape = RoundedCornerShape(50)
            Row(
                modifier = Modifier
                    .heightIn(min = HfShape.MinTouchTarget)
                    .clip(shape)
                    .background(if (selected) HfColors.Champagne else HfColors.Raised)
                    .border(
                        width = 1.dp,
                        color = if (selected) HfColors.Champagne else HfColors.Hairline,
                        shape = shape
                    )
                    .selectable(selected = selected, role = Role.Tab) { onSelect(option.id) }
                    .semantics {
                        contentDescription =
                            if (option.maskedPan != null) {
                                "Scope ${option.name}, PAN ending ${option.maskedPan.takeLast(4)}"
                            } else {
                                "Scope ${option.name}"
                            }
                    }
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = option.name,
                    color = if (selected) HfColors.OnChampagne else HfColors.Ivory,
                    fontFamily = HfType.Body,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    fontSize = 15.sp
                )
                if (option.maskedPan != null) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = option.maskedPan,
                        color = if (selected) HfColors.OnChampagne else HfColors.MutedSlate,
                        fontFamily = HfType.Mono,
                        fontSize = 12.sp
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
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .border(1.dp, HfColors.Hairline, RoundedCornerShape(8.dp))
            .semantics { contentDescription = "Data quality: ${state.label}" }
            .padding(horizontal = 10.dp, vertical = 5.dp)
    ) {
        Text(
            text = state.label,
            color = accent,
            fontFamily = HfType.Body,
            fontSize = 12.sp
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
// ---------------------------------------------------------------------------

@Composable
fun DeltaText(
    amount: Long? = null,
    percent: Double? = null,
    suffix: String = "",
    hidden: Boolean = false,
    fontSize: Int = 15,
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
        color = if (isGain) HfColors.Champagne else HfColors.LossRose,
        fontFamily = HfType.Body,
        fontWeight = FontWeight.SemiBold,
        fontSize = fontSize.sp
    )
}

// ---------------------------------------------------------------------------
// Headers and hide-amounts control
// ---------------------------------------------------------------------------

@Composable
fun HideAmountsButton(hidden: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .heightIn(min = HfShape.MinTouchTarget)
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button) { onToggle() }
            .semantics {
                contentDescription = if (hidden) "Show amounts" else "Hide amounts"
            }
            .padding(horizontal = 8.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        EyeIcon(slashed = !hidden, tint = HfColors.Secondary, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(
            text = if (hidden) "Show amounts" else "Hide amounts",
            color = HfColors.Secondary,
            fontFamily = HfType.Body,
            fontSize = 14.sp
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
            .padding(horizontal = HfShape.PageMargin, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (showArchMark) {
            ArchMark()
            Spacer(Modifier.width(12.dp))
        }
        Text(
            text = title,
            modifier = Modifier.weight(1f),
            color = HfColors.Ivory,
            fontFamily = HfType.Display,
            fontWeight = FontWeight.SemiBold,
            fontSize = 28.sp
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
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 8.dp, end = HfShape.PageMargin, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onBack != null) {
            IconButton(onClick = onBack, modifier = Modifier.size(HfShape.MinTouchTarget)) {
                Icon(
                    imageVector = Icons.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = HfColors.Ivory
                )
            }
        } else {
            Spacer(Modifier.width(12.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = HfColors.Ivory,
                fontFamily = HfType.Display,
                fontWeight = FontWeight.SemiBold,
                fontSize = 26.sp
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    color = HfColors.MutedSlate,
                    fontFamily = HfType.Body,
                    fontSize = 13.sp
                )
            }
        }
        if (trailingText != null) {
            Spacer(Modifier.width(12.dp))
            Text(
                text = trailingText,
                color = HfColors.Secondary,
                fontFamily = HfType.Body,
                fontSize = 13.sp
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Buttons: champagne primary (dark text), raised secondary (hairline)
// ---------------------------------------------------------------------------

@Composable
fun PrimaryButton(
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
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = HfColors.Champagne,
            contentColor = HfColors.OnChampagne,
            disabledContainerColor = HfColors.Higher,
            disabledContentColor = HfColors.MutedSlate
        )
    ) {
        Text(
            text = text,
            fontFamily = HfType.Body,
            fontWeight = FontWeight.SemiBold,
            fontSize = 16.sp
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
        shape = RoundedCornerShape(16.dp),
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
            fontFamily = HfType.Body,
            fontWeight = FontWeight.SemiBold,
            fontSize = 16.sp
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
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly
    ) {
        options.forEach { option ->
            val isSelected = option == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = HfShape.MinTouchTarget)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (isSelected) HfColors.Higher else Color.Transparent)
                    .selectable(selected = isSelected, role = Role.Tab) { onSelect(option) }
                    .semantics { contentDescription = "Range $option" },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = option,
                    color = if (isSelected) HfColors.Champagne else HfColors.MutedSlate,
                    fontFamily = HfType.Body,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                    fontSize = 14.sp
                )
            }
        }
    }
}

/**
 * Flat champagne line over a dashed baseline, end dot, no fill, no gradient.
 * [points] are normalised 0f..1f values, oldest first.
 */
@Composable
fun LineChart(
    points: List<Float>,
    contentDescription: String,
    modifier: Modifier = Modifier
) {
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(120.dp)
            .semantics { this.contentDescription = contentDescription }
    ) {
        if (points.size < 2) return@Canvas
        val topPad = 10.dp.toPx()
        val bottomPad = 14.dp.toPx()
        val usableHeight = size.height - topPad - bottomPad
        val stepX = size.width / (points.size - 1)
        fun pointAt(index: Int): Offset {
            val clamped = points[index].coerceIn(0f, 1f)
            return Offset(stepX * index, topPad + (1f - clamped) * usableHeight)
        }
        // Dashed baseline.
        drawLine(
            color = HfColors.Hairline,
            start = Offset(0f, size.height - bottomPad / 2f),
            end = Offset(size.width, size.height - bottomPad / 2f),
            strokeWidth = 1.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 6.dp.toPx()))
        )
        val path = Path().apply {
            val first = pointAt(0)
            moveTo(first.x, first.y)
            for (i in 1 until points.size) {
                val previous = pointAt(i - 1)
                val current = pointAt(i)
                val midX = (previous.x + current.x) / 2f
                cubicTo(midX, previous.y, midX, current.y, current.x, current.y)
            }
        }
        drawPath(path, color = HfColors.Champagne, style = Stroke(width = 2.dp.toPx()))
        drawCircle(
            color = HfColors.Champagne,
            radius = 4.dp.toPx(),
            center = pointAt(points.lastIndex)
        )
    }
}

/** Small filled dot used in legends. */
@Composable
fun LegendDot(color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(10.dp)
            .clip(CircleShape)
            .background(color)
    )
}

/** Eye / eye-with-slash drawn directly, so no extended-icons dependency. */
@Composable
fun EyeIcon(slashed: Boolean, tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val stroke = 1.8.dp.toPx()
        val w = size.width
        val h = size.height
        val outline = Path().apply {
            moveTo(0f, h / 2f)
            quadraticTo(w / 2f, -h * 0.15f, w, h / 2f)
            quadraticTo(w / 2f, h * 1.15f, 0f, h / 2f)
        }
        drawPath(outline, color = tint, style = Stroke(width = stroke))
        drawCircle(color = tint, radius = h * 0.16f, center = Offset(w / 2f, h / 2f))
        if (slashed) {
            drawLine(
                color = tint,
                start = Offset(w * 0.12f, h * 0.92f),
                end = Offset(w * 0.88f, h * 0.08f),
                strokeWidth = stroke
            )
        }
    }
}
