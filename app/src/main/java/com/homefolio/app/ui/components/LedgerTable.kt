package com.homefolio.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.homefolio.app.ui.theme.LocalPassbook

/**
 * Passbook primitives from the web design system (map §2.4/§2.5):
 * eyebrow, badge, segmented control, the one LedgerTable pattern,
 * chart card with mandatory Show-as-table toggle, weight bar and
 * InfoTip. Sizes follow the web except touch targets, which stay
 * 48dp on Android (web rows are 40px, compact 32px).
 */

/** Web `.cv-eyebrow`: mono, 10sp, uppercase, tracking-caps, muted. */
@Composable
fun Eyebrow(text: String, modifier: Modifier = Modifier, color: Color? = null) {
    val palette = LocalPassbook.current
    Text(
        text = text.uppercase(),
        modifier = modifier,
        style = HfTextStyles.Eyebrow.copy(color = color ?: palette.inkMuted),
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
    )
}

enum class BadgeTone { Neutral, Accent, Gain, Loss, Warning, Highlight, Error }

/** Web Badge: 20px, 2dp radius, soft tint or outline, caps label. */
@Composable
fun PassbookBadge(
    text: String,
    tone: BadgeTone = BadgeTone.Neutral,
    outline: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val p = LocalPassbook.current
    val (fg, soft) = when (tone) {
        BadgeTone.Neutral -> p.inkMuted to p.surfaceSunken
        BadgeTone.Accent -> p.accent to p.accentSoft
        BadgeTone.Gain -> p.gain to p.gainSoft
        BadgeTone.Loss -> p.loss to p.lossSoft
        BadgeTone.Warning -> p.warning to p.warningSoft
        BadgeTone.Highlight -> p.highlight to p.highlightSoft
        BadgeTone.Error -> p.error to p.errorSoft
    }
    Box(
        modifier = modifier
            .heightIn(min = 20.dp)
            .clip(RoundedCornerShape(HfShape.SmallRadius))
            .background(if (outline) Color.Transparent else soft)
            .border(1.dp, fg.copy(alpha = if (outline) 0.6f else 0.35f), RoundedCornerShape(HfShape.SmallRadius))
            .padding(horizontal = 6.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text.uppercase(),
            style = HfTextStyles.Eyebrow.copy(color = fg, letterSpacing = HfTextStyles.Eyebrow.letterSpacing),
            maxLines = 1,
            softWrap = false,
        )
    }
}

/**
 * Web SegmentedControl: surface-track, rule border, 2dp radius,
 * 2px padding/gap, pressed = surface-raised + ink semibold.
 * Horizontally scrollable; segments are 48dp tall for touch.
 */
@Composable
fun LedgerSegmented(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
) {
    val p = LocalPassbook.current
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(HfShape.SmallRadius))
            .background(p.surfaceTrack)
            .border(1.dp, p.rule, RoundedCornerShape(HfShape.SmallRadius))
            .horizontalScroll(rememberScrollState())
            .padding(2.dp)
            .then(
                if (contentDescription != null) {
                    Modifier.semantics { this.contentDescription = contentDescription }
                } else {
                    Modifier
                },
            ),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            Box(
                modifier = Modifier
                    .heightIn(min = HfShape.MinTouchTarget)
                    .clip(RoundedCornerShape(HfShape.SmallRadius))
                    .background(if (selected) p.surfaceRaised else Color.Transparent)
                    .then(
                        if (selected) {
                            Modifier.border(1.dp, p.ruleStrong, RoundedCornerShape(HfShape.SmallRadius))
                        } else {
                            Modifier
                        },
                    )
                    .selectable(selected = selected, role = Role.Tab) { onSelect(index) }
                    .padding(horizontal = HfSpace.Md),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    style = HfTextStyles.BodySmall.copy(
                        color = if (selected) p.ink else p.inkMuted,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    ),
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

/** Inline weight/coverage bar: pill track, indicator fill (map §3.4). */
@Composable
fun WeightBar(fraction: Float, modifier: Modifier = Modifier, color: Color? = null) {
    val p = LocalPassbook.current
    Box(
        modifier = modifier
            .height(6.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(p.surfaceTrack),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .height(6.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(color ?: p.indicator),
        )
    }
}

/** InfoTip (map §3.3): ? button opening the plain-words explanation. */
@Composable
fun PassbookInfoTip(term: String, explanation: String, modifier: Modifier = Modifier) {
    val p = LocalPassbook.current
    var open by remember { mutableStateOf(false) }
    Box(
        modifier = modifier
            .size(HfShape.MinTouchTarget)
            .clip(RoundedCornerShape(HfShape.SmallRadius))
            .clickable(role = Role.Button) { open = true }
            .semantics { contentDescription = "Explain $term" },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "?",
            style = HfTextStyles.Label.copy(color = p.inkMuted),
        )
    }
    if (open) {
        HfDialog(
            onDismissRequest = { open = false },
            title = term,
            confirmText = "Close",
            onConfirm = { open = false },
            dismissText = null,
        ) {
            Text(
                text = explanation,
                style = HfTextStyles.Body.copy(color = p.inkMuted),
            )
        }
    }
}

// ---------------------------------------------------------------------------
// LedgerTable (map §2.5) — the one table pattern everywhere.
// ---------------------------------------------------------------------------

data class LedgerColumn(
    val label: String,
    val width: Dp = 104.dp,
    val alignEnd: Boolean = false,
)

data class LedgerRowData(
    val cells: List<String>,
    /** Per-cell text colour; null entries use ink (first) / ink. */
    val cellColors: List<Color?> = emptyList(),
    val selected: Boolean = false,
    /** Chart-palette swatch before the first cell (allocation rows). */
    val swatch: Color? = null,
    val contentDescription: String? = null,
)

/**
 * Card-wrapped ledger table: sunken caps header, rule-separated
 * rows, optional double-rule total footer, toolbar search + row
 * count, click-header sort, incremental reveal. Filter/sort/totals
 * semantics follow the web: filter and sort run over all rows, the
 * footer is the caller's all-rows total. Horizontally scrollable
 * when columns exceed the phone; the same rows, never a different
 * dataset. Sticky first column / sticky header (web) are not yet
 * ported — the table is inside the page scroll on Android.
 */
@Composable
fun LedgerTable(
    columns: List<LedgerColumn>,
    rows: List<LedgerRowData>,
    modifier: Modifier = Modifier,
    footer: List<String>? = null,
    compact: Boolean = false,
    emptyText: String = "Nothing here yet.",
    searchable: Boolean = false,
    searchHint: String = "Filter…",
    rowsAtOnce: Int = Int.MAX_VALUE,
    onRowClick: ((Int) -> Unit)? = null,
) {
    val p = LocalPassbook.current
    var query by remember(columns) { mutableStateOf("") }
    var sortColumn by remember(columns) { mutableIntStateOf(-1) }
    var sortAscending by remember(columns) { mutableStateOf(true) }
    var shown by remember(columns, rows.size) { mutableIntStateOf(rowsAtOnce) }

    val indexed = rows.withIndex().toList()
    val filtered = if (query.isBlank()) {
        indexed
    } else {
        indexed.filter { (_, row) ->
            row.cells.any { it.contains(query.trim(), ignoreCase = true) }
        }
    }
    val sorted = if (sortColumn in columns.indices) {
        val comparator = compareBy<IndexedValue<LedgerRowData>> { entry ->
            ledgerSortKey(entry.value.cells.getOrElse(sortColumn) { "" })
        }
        if (sortAscending) filtered.sortedWith(comparator)
        else filtered.sortedWith(comparator.reversed())
    } else {
        filtered
    }
    val visible = sorted.take(shown.coerceAtLeast(0))
    val tableWidth = columns.fold(0.dp) { acc, c -> acc + c.width }

    Column(modifier = modifier.fillMaxWidth()) {
        if (searchable) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f)) {
                    HfTextField(
                        value = query,
                        onValueChange = { query = it; shown = rowsAtOnce },
                        label = searchHint,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (query.isNotEmpty()) {
                    Spacer(Modifier.width(HfSpace.Sm))
                    QuietAction(text = "Clear", onClick = { query = "" })
                }
            }
            Spacer(Modifier.height(HfSpace.Sm))
            Text(
                text = if (filtered.size == rows.size) {
                    "${rows.size} rows"
                } else {
                    "Showing ${filtered.size} of ${rows.size}"
                },
                style = HfTextStyles.Caption.copy(color = p.inkMuted),
            )
            Spacer(Modifier.height(HfSpace.Sm))
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(HfShape.CardRadius))
                .border(1.dp, p.rule, RoundedCornerShape(HfShape.CardRadius))
                .background(p.surfaceRaised)
                .horizontalScroll(rememberScrollState())
                .semantics { contentDescription = "Scrollable table" },
        ) {
            Column(Modifier.width(tableWidth)) {
                // Header: sunken, label font caps, rule-strong bottom.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(p.surfaceSunken),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    columns.forEachIndexed { index, column ->
                        val arrow = when {
                            sortColumn != index -> ""
                            sortAscending -> " ▲"
                            else -> " ▼"
                        }
                        Box(
                            modifier = Modifier
                                .width(column.width)
                                .heightIn(min = HfShape.MinTouchTarget)
                                .clickable(role = Role.Button) {
                                    if (sortColumn == index) {
                                        sortAscending = !sortAscending
                                    } else {
                                        sortColumn = index
                                        sortAscending = true
                                    }
                                }
                                .semantics {
                                    contentDescription =
                                        "Sort by ${column.label}" +
                                            if (sortColumn == index) {
                                                if (sortAscending) ", ascending" else ", descending"
                                            } else {
                                                ""
                                            }
                                }
                                .padding(horizontal = if (compact) HfSpace.Sm else HfSpace.Md),
                            contentAlignment = if (column.alignEnd) {
                                Alignment.CenterEnd
                            } else {
                                Alignment.CenterStart
                            },
                        ) {
                            Text(
                                text = (column.label + arrow).uppercase(),
                                style = HfTextStyles.Eyebrow.copy(
                                    color = if (sortColumn == index) p.accent else p.inkMuted,
                                ),
                                textAlign = if (column.alignEnd) TextAlign.End else TextAlign.Start,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(p.ruleStrong))
                if (visible.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(HfSpace.Xxl),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = emptyText,
                            style = HfTextStyles.BodySmall.copy(color = p.inkMuted),
                            textAlign = TextAlign.Center,
                        )
                    }
                }
                visible.forEach { (originalIndex, row) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(if (row.selected) p.accentSoft else Color.Transparent)
                            .then(
                                if (onRowClick != null) {
                                    Modifier
                                        .heightIn(min = HfShape.MinTouchTarget)
                                        .clickable(role = Role.Button) {
                                            onRowClick(originalIndex)
                                        }
                                } else {
                                    Modifier.heightIn(min = if (compact) 40.dp else 48.dp)
                                },
                            )
                            .then(
                                if (row.contentDescription != null) {
                                    Modifier.semantics(mergeDescendants = true) {
                                        contentDescription = row.contentDescription
                                    }
                                } else {
                                    Modifier
                                },
                            )
                            .padding(vertical = if (compact) HfSpace.Xs else HfSpace.Sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (row.selected) {
                            Box(Modifier.width(3.dp).height(24.dp).background(p.indicator))
                        }
                        columns.forEachIndexed { index, column ->
                            Row(
                                modifier = Modifier
                                    .width(
                                        if (index == 0 && row.selected) {
                                            column.width - 3.dp
                                        } else {
                                            column.width
                                        },
                                    )
                                    .padding(
                                        horizontal = if (compact) HfSpace.Sm else HfSpace.Md,
                                    ),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = if (column.alignEnd) {
                                    Arrangement.End
                                } else {
                                    Arrangement.Start
                                },
                            ) {
                                if (index == 0 && row.swatch != null) {
                                    Box(
                                        Modifier
                                            .size(10.dp)
                                            .clip(RoundedCornerShape(HfShape.SmallRadius))
                                            .background(row.swatch),
                                    )
                                    Spacer(Modifier.width(HfSpace.Sm))
                                }
                                Text(
                                    text = row.cells.getOrElse(index) { "" },
                                    style = HfTextStyles.BodySmall.copy(
                                        color = row.cellColors.getOrNull(index) ?: p.ink,
                                        fontWeight = if (index == 0) {
                                            FontWeight.SemiBold
                                        } else {
                                            FontWeight.Normal
                                        },
                                    ),
                                    textAlign = if (column.alignEnd) {
                                        TextAlign.End
                                    } else {
                                        TextAlign.Start
                                    },
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    Box(Modifier.fillMaxWidth().height(1.dp).background(p.rule))
                }
                if (footer != null) {
                    // Total footer: rule-strong + Passbook 3px double rule.
                    Box(Modifier.fillMaxWidth().height(1.dp).background(p.ruleStrong))
                    Spacer(Modifier.height(2.dp))
                    Box(Modifier.fillMaxWidth().height(1.dp).background(p.ruleStrong))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(p.surfaceSunken)
                            .heightIn(min = 48.dp)
                            .padding(vertical = HfSpace.Sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        columns.forEachIndexed { index, column ->
                            Text(
                                text = footer.getOrElse(index) { "" },
                                modifier = Modifier
                                    .width(column.width)
                                    .padding(horizontal = if (compact) HfSpace.Sm else HfSpace.Md),
                                style = HfTextStyles.BodySmall.copy(
                                    color = p.ink,
                                    fontWeight = FontWeight.SemiBold,
                                ),
                                textAlign = if (column.alignEnd) TextAlign.End else TextAlign.Start,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
        if (sorted.size > visible.size) {
            Spacer(Modifier.height(HfSpace.Sm))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "${visible.size} of ${sorted.size} rows shown",
                    modifier = Modifier.weight(1f),
                    style = HfTextStyles.Caption.copy(color = p.inkMuted),
                )
                QuietAction(
                    text = "Show ${minOf(rowsAtOnce, sorted.size - visible.size)} more",
                    onClick = { shown += rowsAtOnce },
                )
            }
        }
    }
}

/** Numeric-aware sort key: ₹/%/commas stripped; text sorts after numbers. */
private fun ledgerSortKey(cell: String): Comparable<*> {
    val cleaned = cell.replace("₹", "").replace(",", "").replace("%", "")
        .replace("+", "").replace("−", "-").trim()
    val number = cleaned.toDoubleOrNull()
    return if (number != null) {
        LedgerSortKey(0, number, "")
    } else {
        LedgerSortKey(1, 0.0, cell.lowercase())
    }
}

private data class LedgerSortKey(
    val kind: Int,
    val number: Double,
    val text: String,
) : Comparable<LedgerSortKey> {
    override fun compareTo(other: LedgerSortKey): Int =
        compareValuesBy(this, other, { it.kind }, { it.number }, { it.text })
}

/**
 * Chart card (map §3.4): title, subtitle, and the mandatory
 * [Show as table] / [Chart] toggle — no chart without its table.
 */
@Composable
fun ChartCard(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    table: @Composable () -> Unit,
    chart: @Composable () -> Unit,
) {
    val p = LocalPassbook.current
    var showTable by remember(title) { mutableStateOf(false) }
    SectionCard(modifier = modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    modifier = Modifier.semantics { heading() },
                    style = HfTextStyles.CardTitle.copy(color = p.ink),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = HfTextStyles.Caption.copy(color = p.inkMuted),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            QuietAction(
                text = if (showTable) "Chart" else "Show as table",
                contentDescription = if (showTable) {
                    "Show $title as chart"
                } else {
                    "Show $title as table"
                },
                onClick = { showTable = !showTable },
            )
        }
        Spacer(Modifier.height(HfSpace.Md))
        if (showTable) table() else chart()
    }
}
