package com.homefolio.app.feature.summary

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.homefolio.app.data.model.HoldingRow
import com.homefolio.app.data.model.PortfolioData
import com.homefolio.app.ui.components.AssetBucket
import com.homefolio.app.ui.components.BadgeTone
import com.homefolio.app.ui.components.ChartCard
import com.homefolio.app.ui.components.Eyebrow
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.HfSpace
import com.homefolio.app.ui.components.HfTextStyles
import com.homefolio.app.ui.components.LedgerColumn
import com.homefolio.app.ui.components.LedgerRowData
import com.homefolio.app.ui.components.LedgerTable
import com.homefolio.app.ui.components.PassbookBadge
import com.homefolio.app.ui.components.QuietAction
import com.homefolio.app.ui.components.SectionCard
import com.homefolio.app.ui.components.WeightBar
import com.homefolio.app.ui.components.formatSignedPercent
import com.homefolio.app.ui.state.dateShortText
import com.homefolio.app.ui.state.moneyText
import com.homefolio.app.ui.state.percentPointsText
import com.homefolio.app.ui.state.quantityText
import com.homefolio.app.ui.theme.LocalPassbook
import com.homefolio.model.Bonus
import com.homefolio.model.Buy
import com.homefolio.model.Dividend
import com.homefolio.model.DividendReinvest
import com.homefolio.model.Fee
import com.homefolio.model.Interest
import com.homefolio.model.LedgerEvent
import com.homefolio.model.Money
import com.homefolio.model.OpeningLot
import com.homefolio.model.PanScope
import com.homefolio.model.Reversal
import com.homefolio.model.Sell
import com.homefolio.model.Split
import com.homefolio.model.TransferIn
import com.homefolio.model.TransferOut
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Summary secondary rails (map §4): freshness strip, allocation,
 * top holdings, monthly cashflows, movers, allocation table, recent
 * activity, margin notes. Every figure derives from the existing
 * snapshot/events — unknown stays "—", never ₹0. Plugin cards and
 * the update notice are web-server surfaces with no on-device
 * equivalent yet (decision needed, not faked here).
 */

/** Events in PAN scope + asset bucket, reversals and reversed removed. */
internal fun scopedBucketEvents(
    data: PortfolioData,
    scope: PanScope,
    bucket: AssetBucket,
): List<LedgerEvent> {
    val reversedIds = data.events.filterIsInstance<Reversal>()
        .map { it.reversesEventId }.toSet()
    val context = data.projectionContext()
    return data.events.filter { event ->
        if (event is Reversal || event.id in reversedIds) return@filter false
        if (!scope.includes(context.effectivePersonId(event))) return@filter false
        if (bucket == AssetBucket.All) return@filter true
        val instrument = data.instrumentsById[event.meta.instrumentId]
            ?: return@filter false
        bucket.includes(instrument.assetClass, instrument.name)
    }
}

internal fun bucketHoldings(
    holdings: List<HoldingRow>,
    bucket: AssetBucket,
): List<HoldingRow> =
    if (bucket == AssetBucket.All) holdings
    else holdings.filter { bucket.includes(it.assetClass, it.name) }

// ---------------------------------------------------------------------------
// Freshness strip
// ---------------------------------------------------------------------------

data class FreshnessChip(
    val label: String,
    val detail: String,
    val stale: Boolean,
    val onClick: () -> Unit,
)

@Composable
internal fun FreshnessStrip(chips: List<FreshnessChip>) {
    val p = LocalPassbook.current
    if (chips.isEmpty()) return
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, p.rule, RoundedCornerShape(HfShape.CardRadius))
            .background(p.surfaceRaised)
            .padding(horizontal = HfSpace.Lg, vertical = HfSpace.Sm),
    ) {
        Eyebrow("Freshness")
        Spacer(Modifier.height(HfSpace.Xs))
        chips.forEach { chip ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = HfShape.MinTouchTarget)
                    .clip(RoundedCornerShape(HfShape.SmallRadius))
                    .clickable(role = Role.Button) { chip.onClick() }
                    .semantics(mergeDescendants = true) {
                        contentDescription =
                            "${chip.label}: ${chip.detail}. Open the fix."
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(if (chip.stale) p.warning else p.gain),
                )
                Spacer(Modifier.width(HfSpace.Sm))
                Text(
                    text = chip.label,
                    style = HfTextStyles.BodySmall.copy(
                        color = p.ink,
                        fontWeight = if (chip.stale) FontWeight.SemiBold else FontWeight.Normal,
                    ),
                    maxLines = 1,
                    softWrap = false,
                )
                Spacer(Modifier.width(HfSpace.Sm))
                Text(
                    text = chip.detail,
                    modifier = Modifier.weight(1f),
                    style = HfTextStyles.BodySmall.copy(
                        color = if (chip.stale) p.warning else p.inkMuted,
                        fontWeight = if (chip.stale) FontWeight.SemiBold else FontWeight.Normal,
                    ),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Allocation donut + legend (chart card with table toggle)
// ---------------------------------------------------------------------------

data class AllocationSlice(
    val label: String,
    val value: BigDecimal,
    val sharePercent: BigDecimal,
    val invested: BigDecimal?,
    val gain: BigDecimal?,
)

@Composable
internal fun AllocationCard(
    slices: List<AllocationSlice>,
    total: BigDecimal?,
    amountsHidden: Boolean,
) {
    val p = LocalPassbook.current
    if (slices.isEmpty()) {
        SectionCard {
            Text(
                text = "Asset Mix",
                modifier = Modifier.semantics { heading() },
                style = HfTextStyles.CardTitle.copy(color = p.ink),
            )
            Spacer(Modifier.height(HfSpace.Sm))
            Text(
                text = "No priced holdings in this scope yet.",
                style = HfTextStyles.BodySmall.copy(color = p.inkMuted),
            )
        }
        return
    }
    ChartCard(
        title = "Asset Mix",
        subtitle = "Share of priced holdings in this scope",
        table = {
            LedgerTable(
                columns = listOf(
                    LedgerColumn("Category", 150.dp),
                    LedgerColumn("Value", 110.dp, alignEnd = true),
                    LedgerColumn("Share", 76.dp, alignEnd = true),
                ),
                rows = slices.mapIndexed { index, slice ->
                    LedgerRowData(
                        cells = listOf(
                            slice.label,
                            slice.value.moneyText(hidden = amountsHidden),
                            slice.sharePercent.percentPointsText(decimals = 1)
                                .removePrefix("+"),
                        ),
                        swatch = p.chartPalette[index % p.chartPalette.size],
                    )
                },
                footer = listOf(
                    "Total",
                    total.moneyText(hidden = amountsHidden),
                    "100.0%",
                ),
                compact = true,
            )
        },
        chart = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(132.dp)
                        .semantics {
                            contentDescription = "Asset mix: " + slices.joinToString(", ") {
                                "${it.label} ${it.sharePercent.setScale(0, RoundingMode.HALF_UP)} percent"
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(Modifier.size(132.dp)) {
                        val stroke = 20.dp.toPx()
                        val inset = stroke / 2f + 2.dp.toPx()
                        val arcSize = Size(size.width - inset * 2, size.height - inset * 2)
                        var start = -90f
                        slices.forEachIndexed { index, slice ->
                            val sweep = slice.sharePercent.toFloat() / 100f * 360f
                            drawArc(
                                color = p.chartPalette[index % p.chartPalette.size],
                                startAngle = start,
                                sweepAngle = sweep.coerceAtLeast(0.5f),
                                useCenter = false,
                                topLeft = Offset(inset, inset),
                                size = arcSize,
                                style = Stroke(width = stroke, cap = StrokeCap.Butt),
                            )
                            start += sweep
                        }
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Eyebrow("Total")
                        Text(
                            text = total.moneyText(hidden = amountsHidden),
                            style = HfTextStyles.Figure.copy(color = p.ink),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
                Spacer(Modifier.width(HfSpace.Lg))
                Column(Modifier.weight(1f)) {
                    slices.forEachIndexed { index, slice ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = HfSpace.Xs),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier
                                    .size(10.dp)
                                    .clip(RoundedCornerShape(HfShape.SmallRadius))
                                    .background(p.chartPalette[index % p.chartPalette.size]),
                            )
                            Spacer(Modifier.width(HfSpace.Sm))
                            Text(
                                text = slice.label,
                                modifier = Modifier.weight(1f),
                                style = HfTextStyles.BodySmall.copy(color = p.inkMuted),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = slice.sharePercent.percentPointsText(decimals = 1)
                                    .removePrefix("+"),
                                style = HfTextStyles.Label.copy(color = p.ink),
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        },
    )
}

/** "Asset allocation summary" ledger table with double-rule total. */
@Composable
internal fun AllocationTableCard(
    slices: List<AllocationSlice>,
    amountsHidden: Boolean,
) {
    if (slices.isEmpty()) return
    val p = LocalPassbook.current
    val totalInvested = slices.mapNotNull { it.invested }
        .takeIf { it.size == slices.size }
        ?.fold(BigDecimal.ZERO, BigDecimal::add)
    val totalValue = slices.fold(BigDecimal.ZERO) { acc, s -> acc + s.value }
    val totalGain = slices.mapNotNull { it.gain }
        .takeIf { it.size == slices.size }
        ?.fold(BigDecimal.ZERO, BigDecimal::add)
    SectionCard {
        Text(
            text = "Asset allocation summary",
            modifier = Modifier.semantics { heading() },
            style = HfTextStyles.CardTitle.copy(color = p.ink),
        )
        Spacer(Modifier.height(HfSpace.Md))
        LedgerTable(
            columns = listOf(
                LedgerColumn("Bucket", 132.dp),
                LedgerColumn("Invested", 104.dp, alignEnd = true),
                LedgerColumn("Current value", 116.dp, alignEnd = true),
                LedgerColumn("Weight", 72.dp, alignEnd = true),
                LedgerColumn("Unrealized gain", 116.dp, alignEnd = true),
            ),
            rows = slices.mapIndexed { index, slice ->
                LedgerRowData(
                    cells = listOf(
                        slice.label,
                        slice.invested.moneyText(hidden = amountsHidden),
                        slice.value.moneyText(hidden = amountsHidden),
                        slice.sharePercent.percentPointsText(decimals = 1)
                            .removePrefix("+"),
                        slice.gain.moneyText(hidden = amountsHidden),
                    ),
                    cellColors = listOf(
                        null, null, null, null,
                        when {
                            slice.gain == null -> p.inkMuted
                            slice.gain.signum() > 0 -> p.gain
                            slice.gain.signum() < 0 -> p.loss
                            else -> p.ink
                        },
                    ),
                    swatch = p.chartPalette[index % p.chartPalette.size],
                )
            },
            footer = listOf(
                "Total",
                totalInvested.moneyText(hidden = amountsHidden),
                totalValue.moneyText(hidden = amountsHidden),
                "100.0%",
                totalGain.moneyText(hidden = amountsHidden),
            ),
            compact = true,
        )
        if (totalInvested == null || totalGain == null) {
            Spacer(Modifier.height(HfSpace.Sm))
            Text(
                text = "Invested and gain show — where purchase cost is unknown; " +
                    "unknown is never counted as ₹0.",
                style = HfTextStyles.Caption.copy(color = p.inkMuted),
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Top holdings by weight
// ---------------------------------------------------------------------------

@Composable
internal fun TopHoldingsCard(
    holdings: List<HoldingRow>,
    netWorth: BigDecimal?,
    amountsHidden: Boolean,
    onHoldingClick: (String) -> Unit,
    onAllHoldings: () -> Unit,
) {
    val p = LocalPassbook.current
    val top = holdings.filter { it.marketValue != null }
        .sortedByDescending { it.marketValue }
        .take(10)
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = "Top Holdings by Weight",
                    modifier = Modifier.semantics { heading() },
                    style = HfTextStyles.CardTitle.copy(color = p.ink),
                )
                Text(
                    text = "Click any row to inspect lots & transactions",
                    style = HfTextStyles.Caption.copy(color = p.inkMuted),
                )
            }
            QuietAction(
                text = "All →",
                contentDescription = "All holdings",
                onClick = onAllHoldings,
            )
        }
        Spacer(Modifier.height(HfSpace.Sm))
        if (top.isEmpty()) {
            Text(
                text = "No priced holdings yet.",
                style = HfTextStyles.BodySmall.copy(color = p.inkMuted),
            )
            return@SectionCard
        }
        top.forEachIndexed { index, row ->
            val weight = if (netWorth != null && netWorth.signum() > 0) {
                row.marketValue!!.divide(netWorth, 6, RoundingMode.HALF_UP)
            } else {
                null
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = HfShape.MinTouchTarget)
                    .clip(RoundedCornerShape(HfShape.SmallRadius))
                    .clickable(role = Role.Button) {
                        onHoldingClick(row.instrumentId.toString())
                    }
                    .semantics(mergeDescendants = true) {
                        contentDescription = "${row.name}, " +
                            (weight?.multiply(BigDecimal(100))
                                ?.percentPointsText(decimals = 1)?.removePrefix("+")
                                ?: "weight unknown") +
                            ", value ${row.marketValue.moneyText(hidden = amountsHidden)}"
                    }
                    .padding(vertical = HfSpace.Sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1.4f)) {
                    Text(
                        text = row.name,
                        style = HfTextStyles.BodySmall.copy(
                            color = p.ink,
                            fontWeight = FontWeight.SemiBold,
                        ),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(HfSpace.Xs))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        WeightBar(
                            fraction = weight?.toFloat() ?: 0f,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(HfSpace.Sm))
                        Text(
                            text = weight?.multiply(BigDecimal(100))
                                ?.percentPointsText(decimals = 1)?.removePrefix("+")
                                ?: "—",
                            style = HfTextStyles.Caption.copy(color = p.inkMuted),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
                Spacer(Modifier.width(HfSpace.Md))
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.End,
                ) {
                    Text(
                        text = row.marketValue.moneyText(hidden = amountsHidden),
                        style = HfTextStyles.FigureSmall.copy(color = p.ink),
                        maxLines = 1,
                        softWrap = false,
                    )
                    Text(
                        text = row.gainPercent?.let {
                            formatSignedPercent(it.toDouble())
                        } ?: "—",
                        style = HfTextStyles.Caption.copy(
                            color = when {
                                row.gainPercent == null -> p.inkMuted
                                row.gainPercent.signum() > 0 -> p.gain
                                row.gainPercent.signum() < 0 -> p.loss
                                else -> p.inkMuted
                            },
                        ),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
            if (index < top.lastIndex) Hairline()
        }
    }
}

// ---------------------------------------------------------------------------
// Monthly cashflows (last 12M)
// ---------------------------------------------------------------------------

data class CashflowMonth(
    val month: YearMonth,
    val inflow: BigDecimal,
    val outflow: BigDecimal,
    val unknownCount: Int,
)

internal fun monthlyCashflows(
    events: List<LedgerEvent>,
    asOf: LocalDate,
): List<CashflowMonth> {
    val months = (11 downTo 0).map { YearMonth.from(asOf).minusMonths(it.toLong()) }
    val byMonth = months.associateWith {
        CashflowMonth(it, BigDecimal.ZERO, BigDecimal.ZERO, 0)
    }.toMutableMap()
    for (event in events) {
        val date = event.meta.businessDate ?: continue
        val key = YearMonth.from(date)
        val current = byMonth[key] ?: continue
        // External cash only: buys in; sells/dividends/interest/fees
        // out. Dividend reinvestment is neither (core model note);
        // transfers and opening lots move units, not cash.
        val (amount, isInflow) = when (event) {
            is Buy -> event.resolvedTotalCost to true
            is Sell -> event.resolvedProceeds to false
            is Dividend -> event.amount to false
            is Interest -> event.amount to false
            is Fee -> event.amount to false
            else -> continue
        }
        byMonth[key] = when {
            amount == null || amount.currency != Money.INR ->
                current.copy(unknownCount = current.unknownCount + 1)
            isInflow -> current.copy(inflow = current.inflow + amount.amount)
            else -> current.copy(outflow = current.outflow + amount.amount)
        }
    }
    return months.map { byMonth.getValue(it) }
}

@Composable
internal fun CashflowsCard(
    events: List<LedgerEvent>,
    asOf: LocalDate,
    amountsHidden: Boolean,
) {
    val p = LocalPassbook.current
    val months = remember(events, asOf) { monthlyCashflows(events, asOf) }
    val net = months.fold(BigDecimal.ZERO) { acc, m -> acc + m.inflow - m.outflow }
    val unknownFlows = months.sumOf { it.unknownCount }
    val hasKnownFlow = months.any {
        it.inflow.signum() != 0 || it.outflow.signum() != 0
    }
    val monthLabel = DateTimeFormatter.ofPattern("MMM yy", Locale.ENGLISH)
    ChartCard(
        title = "Monthly Cashflows (Last 12M)",
        subtitle = "Net 12M flow " + when {
            unknownFlows > 0 && !hasKnownFlow ->
                "— (unknown or non-rupee entries only)"
            amountsHidden -> "₹ •••••"
            unknownFlows > 0 -> "${net.moneyText()} (partial)"
            else -> net.moneyText()
        },
        table = {
            LedgerTable(
                columns = listOf(
                    LedgerColumn("Month", 96.dp),
                    LedgerColumn("Inflows", 104.dp, alignEnd = true),
                    LedgerColumn("Outflows", 104.dp, alignEnd = true),
                    LedgerColumn("Net", 104.dp, alignEnd = true),
                ),
                rows = months.map { m ->
                    LedgerRowData(
                        cells = listOf(
                            m.month.format(monthLabel) +
                                if (m.unknownCount > 0) " *" else "",
                            // Unknown/non-rupee-only month is "—",
                            // never ₹0 in/out/net.
                            if (m.unknownCount > 0 &&
                                m.inflow.signum() == 0 &&
                                m.outflow.signum() == 0
                            ) {
                                "—"
                            } else {
                                m.inflow.moneyText(hidden = amountsHidden)
                            },
                            if (m.unknownCount > 0 &&
                                m.inflow.signum() == 0 &&
                                m.outflow.signum() == 0
                            ) {
                                "—"
                            } else {
                                m.outflow.moneyText(hidden = amountsHidden)
                            },
                            if (m.unknownCount > 0 &&
                                m.inflow.signum() == 0 &&
                                m.outflow.signum() == 0
                            ) {
                                "—"
                            } else {
                                (m.inflow - m.outflow)
                                    .moneyText(hidden = amountsHidden)
                            },
                        ),
                        cellColors = listOf(null, p.gain, p.loss, null),
                    )
                },
                compact = true,
                emptyText = "No cashflows in the last 12 months.",
            )
        },
        chart = {
            val maxAbs = months.maxOfOrNull {
                maxOf(it.inflow, it.outflow)
            }?.takeIf { it.signum() > 0 }
            if (maxAbs == null) {
                Text(
                    text = "No cashflows in the last 12 months.",
                    style = HfTextStyles.BodySmall.copy(color = p.inkMuted),
                )
            } else {
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(160.dp)
                        .semantics {
                            contentDescription =
                                "Monthly cashflows, last 12 months. " +
                                    "Net flow " +
                                    (if (unknownFlows > 0 && !hasKnownFlow) {
                                        "unknown"
                                    } else {
                                        net.moneyText(hidden = amountsHidden)
                                    }) + "." +
                                    if (months.any { it.unknownCount > 0 }) {
                                        " Some months have entries with unknown amounts."
                                    } else {
                                        ""
                                    }
                        },
                ) {
                    val slot = size.width / months.size
                    val barWidth = minOf(16.dp.toPx(), slot * 0.55f)
                    val midY = size.height / 2f
                    drawLine(
                        color = p.ruleStrong,
                        start = Offset(0f, midY),
                        end = Offset(size.width, midY),
                        strokeWidth = 1.dp.toPx(),
                    )
                    months.forEachIndexed { index, m ->
                        val x = slot * index + (slot - barWidth) / 2f
                        val inH = (m.inflow.toFloat() / maxAbs.toFloat()) * (midY - 4.dp.toPx())
                        val outH = (m.outflow.toFloat() / maxAbs.toFloat()) * (midY - 4.dp.toPx())
                        if (inH > 0f) {
                            drawRect(
                                color = p.gain,
                                topLeft = Offset(x, midY - inH),
                                size = Size(barWidth, inH),
                            )
                        }
                        if (outH > 0f) {
                            drawRect(
                                color = p.loss,
                                topLeft = Offset(x, midY),
                                size = Size(barWidth, outH),
                            )
                        }
                    }
                }
                Row(Modifier.fillMaxWidth()) {
                    months.forEach { m ->
                        Text(
                            text = m.month.format(
                                DateTimeFormatter.ofPattern("MMM", Locale.ENGLISH),
                            ).take(1) + if (m.unknownCount > 0) "*" else "",
                            modifier = Modifier.weight(1f),
                            style = HfTextStyles.Caption.copy(color = p.inkMuted),
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
                Spacer(Modifier.height(HfSpace.Sm))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).background(p.gain))
                    Spacer(Modifier.width(HfSpace.Sm))
                    Text(
                        "Inflows",
                        style = HfTextStyles.Caption.copy(color = p.inkMuted),
                    )
                    Spacer(Modifier.width(HfSpace.Lg))
                    Box(Modifier.size(10.dp).background(p.loss))
                    Spacer(Modifier.width(HfSpace.Sm))
                    Text(
                        "Outflows",
                        style = HfTextStyles.Caption.copy(color = p.inkMuted),
                    )
                    if (months.any { it.unknownCount > 0 }) {
                        Spacer(Modifier.width(HfSpace.Lg))
                        Text(
                            "* amount unknown for some entries",
                            style = HfTextStyles.Caption.copy(color = p.warning),
                        )
                    }
                }
            }
        },
    )
}

// ---------------------------------------------------------------------------
// Movers
// ---------------------------------------------------------------------------

@Composable
internal fun MoversCards(
    holdings: List<HoldingRow>,
    amountsHidden: Boolean,
    onHoldingClick: (String) -> Unit,
    onAllHoldings: () -> Unit,
    onTaxHarvesting: () -> Unit,
    onLookThrough: () -> Unit,
) {
    val priced = holdings.filter { it.marketValue != null && it.gainPercent != null }
    val gainers = priced.filter { it.gainPercent!!.signum() > 0 }
        .sortedByDescending { it.gainPercent }.take(5)
    val losers = priced.filter { it.gainPercent!!.signum() < 0 }
        .sortedBy { it.gainPercent }.take(5)
    Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Lg)) {
        MoverCard(
            title = "Top Gainers",
            rows = gainers,
            emptyText = "No priced holdings with gains yet.",
            amountsHidden = amountsHidden,
            onHoldingClick = onHoldingClick,
        )
        MoverCard(
            title = "Losers · Laggards",
            rows = losers,
            emptyText = "No holding is below its cost",
            amountsHidden = amountsHidden,
            onHoldingClick = onHoldingClick,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(HfSpace.Lg),
        ) {
            QuietAction(text = "All holdings →", onClick = onAllHoldings)
            QuietAction(text = "Tax harvesting →", onClick = onTaxHarvesting)
            QuietAction(text = "Overlap & risk →", onClick = onLookThrough)
        }
        val leftOut = holdings.count { it.marketValue == null || it.gainPercent == null }
        if (leftOut > 0) {
            Text(
                text = "$leftOut holding${if (leftOut == 1) "" else "s"} left out — " +
                    "price or cost unknown, never counted as ₹0.",
                style = HfTextStyles.Caption.copy(color = HfColors.MutedSlate),
            )
        }
    }
}

@Composable
private fun MoverCard(
    title: String,
    rows: List<HoldingRow>,
    emptyText: String,
    amountsHidden: Boolean,
    onHoldingClick: (String) -> Unit,
) {
    val p = LocalPassbook.current
    SectionCard {
        Text(
            text = title,
            modifier = Modifier.semantics { heading() },
            style = HfTextStyles.CardTitle.copy(color = p.ink),
        )
        Spacer(Modifier.height(HfSpace.Sm))
        if (rows.isEmpty()) {
            Text(
                text = emptyText,
                style = HfTextStyles.BodySmall.copy(color = p.inkMuted),
            )
            return@SectionCard
        }
        rows.forEachIndexed { index, row ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = HfShape.MinTouchTarget)
                    .clip(RoundedCornerShape(HfShape.SmallRadius))
                    .clickable(role = Role.Button) {
                        onHoldingClick(row.instrumentId.toString())
                    }
                    .padding(vertical = HfSpace.Sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = row.name,
                    modifier = Modifier.weight(1f),
                    style = HfTextStyles.BodySmall.copy(
                        color = p.ink,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(HfSpace.Md))
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = row.marketValue.moneyText(hidden = amountsHidden),
                        style = HfTextStyles.FigureSmall.copy(color = p.ink),
                        maxLines = 1,
                        softWrap = false,
                    )
                    Text(
                        text = row.gain.moneyText(hidden = amountsHidden) +
                            (row.gainPercent?.let {
                                " (${formatSignedPercent(it.toDouble())})"
                            } ?: ""),
                        style = HfTextStyles.Caption.copy(
                            color = when {
                                row.gainPercent == null -> p.inkMuted
                                row.gainPercent.signum() > 0 -> p.gain
                                row.gainPercent.signum() < 0 -> p.loss
                                else -> p.inkMuted
                            },
                        ),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
            if (index < rows.lastIndex) Hairline()
        }
    }
}

// ---------------------------------------------------------------------------
// Recent activity
// ---------------------------------------------------------------------------

internal fun eventTypeLabel(event: LedgerEvent): String = when (event) {
    is Buy -> "Buy"
    is Sell -> "Sell"
    is Dividend -> "Dividend"
    is DividendReinvest -> "Dividend reinvest"
    is Interest -> "Interest"
    is OpeningLot -> "Opening"
    is TransferIn -> "Transfer in"
    is TransferOut -> "Transfer out"
    is Fee -> "Fee"
    is Split -> "Split"
    is Bonus -> "Bonus"
    is Reversal -> "Reversal"
}

internal fun eventAmount(event: LedgerEvent): Money? = when (event) {
    is Buy -> event.resolvedTotalCost
    is Sell -> event.resolvedProceeds
    is Dividend -> event.amount
    is DividendReinvest -> event.dividendAmount
    is Interest -> event.amount
    is OpeningLot -> event.resolvedTotalCost
    is TransferIn -> event.resolvedTotalCost
    is Fee -> event.amount
    else -> null
}

internal fun eventUnits(event: LedgerEvent): BigDecimal? = when (event) {
    is Buy -> event.quantity
    is Sell -> event.quantity
    is DividendReinvest -> event.quantity
    is OpeningLot -> event.quantity
    is TransferIn -> event.quantity
    is TransferOut -> event.quantity
    is Dividend -> event.quantityHeld
    else -> null
}

@Composable
internal fun RecentActivityCard(
    data: PortfolioData,
    events: List<LedgerEvent>,
    amountsHidden: Boolean,
    onHoldingClick: (String) -> Unit,
    onOpenLedger: () -> Unit,
) {
    val p = LocalPassbook.current
    val recent = remember(events) {
        events.sortedWith(
            compareByDescending<LedgerEvent> { it.meta.businessDate ?: LocalDate.MIN }
                .thenByDescending { it.meta.recordedAt },
        )
    }
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "Recent activity",
                modifier = Modifier
                    .weight(1f)
                    .semantics { heading() },
                style = HfTextStyles.CardTitle.copy(color = p.ink),
            )
            QuietAction(
                text = "Open full ledger →",
                contentDescription = "Open full ledger in Holdings",
                onClick = onOpenLedger,
            )
        }
        Spacer(Modifier.height(HfSpace.Md))
        LedgerTable(
            columns = listOf(
                LedgerColumn("Date", 76.dp),
                LedgerColumn("Type", 104.dp),
                LedgerColumn("Instrument", 168.dp),
                LedgerColumn("Account", 120.dp),
                LedgerColumn("Units", 84.dp, alignEnd = true),
                LedgerColumn("Amount", 104.dp, alignEnd = true),
            ),
            rows = recent.map { event ->
                val instrument = data.instrumentsById[event.meta.instrumentId]
                val account = data.accountsById[event.meta.accountId]
                LedgerRowData(
                    cells = listOf(
                        event.meta.businessDate?.dateShortText() ?: "—",
                        eventTypeLabel(event),
                        instrument?.name ?: "Unknown instrument",
                        account?.label ?: "—",
                        eventUnits(event)?.quantityText() ?: "—",
                        eventAmount(event).moneyText(hidden = amountsHidden),
                    ),
                    cellColors = listOf(
                        p.inkMuted,
                        when (event) {
                            is Buy, is OpeningLot, is TransferIn, is DividendReinvest ->
                                p.gain
                            is Sell, is TransferOut -> p.loss
                            is Dividend, is Interest -> p.highlight
                            else -> p.inkMuted
                        },
                        null,
                        p.inkMuted,
                        null,
                        null,
                    ),
                    contentDescription = "${eventTypeLabel(event)}, " +
                        "${instrument?.name ?: "unknown instrument"}, " +
                        (event.meta.businessDate?.dateShortText() ?: "date unknown"),
                )
            },
            compact = true,
            emptyText = "No activity yet. Import a statement or add a holding manually.",
            searchable = true,
            searchHint = "Filter activity…",
            rowsAtOnce = 10,
            onRowClick = { index ->
                recent.getOrNull(index)?.let {
                    onHoldingClick(it.meta.instrumentId.toString())
                }
            },
        )
    }
}

// ---------------------------------------------------------------------------
// Margin notes
// ---------------------------------------------------------------------------

data class MarginNote(
    val id: String,
    val title: String,
    val body: String,
    val warning: Boolean,
    val linkLabel: String? = null,
)

@Composable
internal fun MarginNotesCard(
    notes: List<MarginNote>,
    onNoteLink: (MarginNote) -> Unit,
    onSnooze: (MarginNote) -> Unit,
    onDismiss: (MarginNote) -> Unit,
) {
    val p = LocalPassbook.current
    SectionCard {
        Eyebrow("Worth knowing")
        Spacer(Modifier.height(HfSpace.Xs))
        Text(
            text = "Margin notes",
            modifier = Modifier.semantics { heading() },
            style = HfTextStyles.SectionTitle.copy(color = p.ink),
        )
        Spacer(Modifier.height(HfSpace.Sm))
        if (notes.isEmpty()) {
            Text(
                text = "Nothing needs attention in this scope.",
                style = HfTextStyles.BodySmall.copy(color = p.inkMuted),
            )
            return@SectionCard
        }
        notes.forEachIndexed { index, note ->
            Column(Modifier.padding(vertical = HfSpace.Sm)) {
                Row(verticalAlignment = Alignment.Top) {
                    Box(
                        Modifier
                            .padding(top = 6.dp)
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(if (note.warning) p.warning else p.indicator),
                    )
                    Spacer(Modifier.width(HfSpace.Sm))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = note.title,
                            style = HfTextStyles.BodySmall.copy(
                                color = p.ink,
                                fontWeight = FontWeight.SemiBold,
                            ),
                        )
                        Text(
                            text = note.body,
                            style = HfTextStyles.BodySmall.copy(color = p.inkMuted),
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(HfSpace.Lg),
                        ) {
                            if (note.linkLabel != null) {
                                QuietAction(
                                    text = note.linkLabel,
                                    onClick = { onNoteLink(note) },
                                )
                            }
                            QuietAction(
                                text = "Snooze 14d",
                                contentDescription = "Snooze note: ${note.title}",
                                onClick = { onSnooze(note) },
                            )
                            QuietAction(
                                text = "Dismiss",
                                contentDescription = "Dismiss note: ${note.title}",
                                onClick = { onDismiss(note) },
                            )
                        }
                    }
                }
            }
            if (index < notes.lastIndex) Hairline()
        }
    }
}

/** Quality badge beside a figure (map §3.2), compact form. */
@Composable
internal fun QualityBadge(incompleteCount: Int, onFix: () -> Unit) {
    if (incompleteCount <= 0) return
    Row(verticalAlignment = Alignment.CenterVertically) {
        PassbookBadge(text = "Incomplete", tone = BadgeTone.Warning)
        Spacer(Modifier.width(HfSpace.Sm))
        QuietAction(
            text = "Fix in Quality →",
            contentDescription = "Fix incomplete data in Quality",
            onClick = onFix,
        )
    }
}
