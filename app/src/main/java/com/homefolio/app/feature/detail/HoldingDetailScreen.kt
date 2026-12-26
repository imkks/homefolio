package com.homefolio.app.feature.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.homefolio.app.feature.manual.TransactionFormDialog
import com.homefolio.app.ui.components.BackHeader
import com.homefolio.app.ui.components.DeltaText
import com.homefolio.app.ui.components.EmptyState
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.hfEntrance
import com.homefolio.app.ui.components.HeroCard
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfFigureStyles
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.HfType
import com.homefolio.app.ui.components.LineChart
import com.homefolio.app.ui.components.PrimaryButton
import com.homefolio.app.ui.components.RangeSelector
import com.homefolio.app.ui.components.SecondaryButton
import com.homefolio.app.ui.components.SectionCard
import com.homefolio.app.ui.components.SectionTitle
import com.homefolio.app.ui.state.HomefolioStateHolder
import com.homefolio.app.ui.state.dateShortText
import com.homefolio.app.ui.state.dateText
import com.homefolio.app.ui.state.label
import com.homefolio.app.ui.state.moneyText
import com.homefolio.app.ui.state.percentText
import com.homefolio.app.ui.state.quantityText
import com.homefolio.app.ui.state.signedMoneyText
import com.homefolio.app.ui.state.toLongRupeesOrNull
import com.homefolio.model.AssetClass
import com.homefolio.model.Bonus
import com.homefolio.model.Buy
import com.homefolio.model.Dividend
import com.homefolio.model.Fee
import com.homefolio.model.Interest
import com.homefolio.model.LedgerEvent
import com.homefolio.model.OpeningLot
import com.homefolio.model.PanScope
import com.homefolio.model.Sell
import com.homefolio.model.Split
import com.homefolio.model.TransferIn
import com.homefolio.model.TransferOut
import java.math.BigDecimal
import java.time.LocalDate

/**
 * Holding detail, wired to the family snapshot row + FIFO lots + ledger
 * events for the selected instrument/account. Unknown cost/date/price
 * render as "—"; the shared hide-amounts state masks every amount here.
 *
 * Unslop direction: one bright moment — the value figure and its chart
 * together in the arch-topped hero. Everything below is a quiet ledger:
 * facts, FIFO lots and events as hairline rows with tabular figures.
 */
@Composable
fun HoldingDetailScreen(
    state: HomefolioStateHolder,
    holdingId: String,
    onBack: () -> Unit,
) {
    val data by state.data.collectAsState()
    val familySnapshot by state.familySnapshot.collectAsState()
    val amountsHidden by state.amountsHidden.collectAsState()
    val taxOverrides by state.taxOverrides.collectAsState()
    val haptics = LocalHapticFeedback.current
    var range by remember { mutableStateOf("1Y") }
    var showAddTransaction by remember { mutableStateOf(false) }
    var showAllEvents by remember(holdingId) { mutableStateOf(false) }
    var editingEvent by remember { mutableStateOf<LedgerEvent?>(null) }
    var deletingEvent by remember { mutableStateOf<LedgerEvent?>(null) }
    var showSource by remember { mutableStateOf(false) }

    val detail = remember(data, familySnapshot, holdingId) {
        state.holdingDetail(data, familySnapshot, holdingId)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(HfColors.Background),
    ) {
        if (detail == null) {
            BackHeader(title = "Holding", onBack = onBack)
            Hairline()
            EmptyState(
                title = "This holding is no longer here",
                body = "It may have been removed by an undo or a delete. " +
                    "Your other holdings are unchanged.",
                modifier = Modifier
                    .fillMaxSize()
                    .hfEntrance()
                    .padding(top = 24.dp),
                actionLabel = "Back to holdings",
                onAction = onBack,
            )
            return@Column
        }

        val row = detail.row
        val closed = detail.closed
        val realisedGain = closed?.realisedGain
        val effectiveAsOf = state.effectiveAsOf(data.isSample)
        val valueSeries = remember(data, range, row.instrumentId, row.accountId) {
            state.holdingValueSeries(
                data = data,
                instrumentId = row.instrumentId,
                accountId = row.accountId,
                range = range,
            )
        }
        val series = remember(data, range, row.instrumentId, row.accountId) {
            state.investedSeries(
                data = data,
                scope = PanScope.Family,
                range = range,
                instrumentId = row.instrumentId,
                accountId = row.accountId,
            )
        }
        val resolvedTaxClass = remember(detail.instrument, taxOverrides, effectiveAsOf) {
            detail.instrument?.let { inst ->
                com.homefolio.app.data.mapper.LedgerTaxMapper.resolve(
                    com.homefolio.app.data.mapper.TaxInstrumentInfo.from(
                        inst,
                        override = taxOverrides[com.homefolio.app.data.mapper.TaxOverride.keyFor(inst)],
                    ),
                    saleDate = effectiveAsOf,
                ).taxAssetClass
            }
        }

        BackHeader(title = row.name, onBack = onBack)
        // Owner · masked identifier · type · account, codes in mono.
        // Indent aligns with the title, past the back button.
        Text(
            text = buildAnnotatedString {
                append("${row.personName ?: "Family"} ")
                if (row.maskedIdentifier != null) {
                    withStyle(SpanStyle(fontFamily = HfType.Mono, fontSize = 12.sp)) {
                        append(row.maskedIdentifier)
                    }
                    append(" · ")
                }
                append(row.assetClass.label())
                detail.account?.institution?.let { append(" · $it") }
                detail.instrument?.symbol?.let { symbol ->
                    append(" · ")
                    withStyle(SpanStyle(fontFamily = HfType.Mono, fontSize = 12.sp)) {
                        append(symbol)
                    }
                }
                detail.instrument?.schemeCode?.let { schemeCode ->
                    append(" · Scheme ")
                    withStyle(SpanStyle(fontFamily = HfType.Mono, fontSize = 12.sp)) {
                        append(schemeCode)
                    }
                }
            },
            modifier = Modifier.padding(
                start = 56.dp,
                end = HfShape.PageMargin,
                bottom = 12.dp,
            ),
            color = HfColors.MutedSlate,
            fontFamily = HfType.Body,
            fontSize = 14.sp,
            lineHeight = 20.sp,
        )
        Hairline()

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .hfEntrance()
                .padding(horizontal = HfShape.PageMargin, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // The bright moment: value figure and chart in one hero.
            HeroCard(contentPadding = PaddingValues(20.dp)) {
                Text(
                    text = if (closed != null) {
                        "Closed position — current value"
                    } else {
                        "Current value"
                    },
                    color = HfColors.MutedSlate,
                    fontFamily = HfType.Body,
                    fontSize = 14.sp,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = row.marketValue.moneyText(hidden = amountsHidden),
                    modifier = Modifier.semantics {
                        contentDescription = if (amountsHidden) {
                            "Current value hidden"
                        } else {
                            "Current value ${row.marketValue.moneyText()}"
                        }
                    },
                    style = HfFigureStyles.Serif.copy(
                        color = HfColors.Ivory,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 36.sp,
                        lineHeight = 40.sp,
                    ),
                )
                if (row.gain != null || row.gainPercent != null) {
                    Spacer(Modifier.height(4.dp))
                    DeltaText(
                        amount = row.gain.toLongRupeesOrNull(),
                        percent = row.gainPercent?.toDouble(),
                        hidden = amountsHidden,
                        fontSize = 14,
                    )
                }
                Spacer(Modifier.height(16.dp))
                if (valueSeries.isNotEmpty()) {
                    val hasGaps = valueSeries.any { it.knownValue == null }
                    com.homefolio.app.feature.summary.ValueChart(
                        points = valueSeries,
                        benchmark = emptyList(),
                        contentDescription = "${row.name} value over $range" +
                            if (hasGaps) ". Gaps where no price was stored." else "",
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "Value from stored prices" +
                            if (hasGaps) " · gaps where no price was stored" else "",
                        color = HfColors.MutedSlate,
                        fontFamily = HfType.Body,
                        fontSize = 12.sp,
                    )
                } else {
                    LineChart(
                        points = series,
                        contentDescription = "${row.name} invested over $range",
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "Invested over time · value history builds as prices are stored",
                        color = HfColors.MutedSlate,
                        fontFamily = HfType.Body,
                        fontSize = 12.sp,
                    )
                }
                Spacer(Modifier.height(12.dp))
                Hairline()
                RangeSelector(
                    options = listOf("1M", "6M", "1Y", "All"),
                    selected = range,
                    onSelect = { range = it },
                )
            }

            // Facts as ledger rows, figures tabular and right-aligned.
            SectionCard(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 4.dp)) {
                FactRow(
                    label = if (closed != null) "Cost basis" else "Invested",
                    value = row.invested.moneyText(hidden = amountsHidden),
                )
                Hairline()
                FactRow(
                    label = if (row.assetClass == AssetClass.MUTUAL_FUND) {
                        "Units"
                    } else {
                        "Quantity"
                    },
                    value = if (amountsHidden) "•••••" else row.quantity.quantityText(),
                )
                Hairline()
                FactRow(
                    label = if (row.assetClass == AssetClass.MUTUAL_FUND) "NAV" else "Price",
                    value = row.currentPrice.moneyText(hidden = amountsHidden, decimals = 2),
                    valueNote = if (row.currentPrice != null && !amountsHidden) {
                        val priceDate = data.prices[row.instrumentId]?.asOfDate ?: familySnapshot.asOf
                        "as of ${priceDate.dateShortText()}"
                    } else {
                        null
                    },
                )
                Hairline()
                FactRow(
                    label = "Average cost",
                    value = row.avgCost.moneyText(hidden = amountsHidden, decimals = 2),
                )
                if (closed != null) {
                    Hairline()
                    FactRow(
                        label = "Sale proceeds",
                        value = closed.proceeds
                            .moneyText(hidden = amountsHidden),
                    )
                    Hairline()
                    FactRow(
                        label = "Realised gain",
                        value = when {
                            amountsHidden || realisedGain == null ->
                                realisedGain
                                    .signedMoneyText(hidden = amountsHidden)
                            realisedGain.signum() >= 0 ->
                                "▲ " + realisedGain.signedMoneyText()
                            else ->
                                "▼ " + realisedGain.signedMoneyText()
                        },
                        valueColor = when {
                            realisedGain == null -> HfColors.Ivory
                            realisedGain.signum() >= 0 ->
                                HfColors.Champagne
                            else -> HfColors.LossRose
                        },
                        valueNote = if (realisedGain == null &&
                            !amountsHidden
                        ) {
                            "unknown — cost or proceeds missing"
                        } else {
                            null
                        },
                    )
                    Hairline()
                    FactRow(
                        label = "Quantity sold",
                        value = if (amountsHidden) {
                            "•••••"
                        } else {
                            closed.quantitySold.quantityText()
                        },
                        valueNote = closed.lastSellDate?.let {
                            "last sold ${it.dateShortText()}"
                        },
                    )
                }
                Hairline()
                val xirr = detail.xirrPercent
                FactRow(
                    label = "Your money (XIRR)",
                    value = when {
                        amountsHidden || xirr == null ->
                            xirr.percentText(hidden = amountsHidden, suffix = " p.a.")
                        xirr >= 0 -> "▲ " + xirr.percentText(suffix = " p.a.")
                        else -> "▼ " + xirr.percentText(suffix = " p.a.")
                    },
                    valueColor = when {
                        xirr == null -> HfColors.Ivory
                        xirr >= 0 -> HfColors.Champagne
                        else -> HfColors.LossRose
                    },
                )
            }

            HoldingTaxSection(
                instrument = detail.instrument,
                lots = detail.lots,
                asOf = effectiveAsOf,
                amountsHidden = amountsHidden,
                taxOverrides = taxOverrides,
                onSaveOverride = { state.saveTaxOverride(it) },
            )

            if (detail.lots.isNotEmpty()) {
                SectionTitle("Lots, oldest first")
                SectionCard(
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 4.dp),
                ) {
                    LotHeaderRow(
                        quantityLabel = if (row.assetClass == AssetClass.MUTUAL_FUND) {
                            "Units"
                        } else {
                            "Quantity"
                        },
                    )
                    detail.lots.forEach { lot ->
                        val term = termLabel(lot.acquiredDate, effectiveAsOf, resolvedTaxClass)
                        Hairline()
                        LotRow(
                            acquiredText = lot.acquiredDate.dateText(),
                            quantityText = if (amountsHidden) {
                                "•••••"
                            } else {
                                lot.quantityRemaining.quantityText()
                            },
                            costText = lot.totalCostRemaining.moneyText(
                                hidden = amountsHidden,
                            ),
                            termText = term,
                            spoken = if (amountsHidden) {
                                "Lot bought ${lot.acquiredDate.dateText()}, " +
                                    "amounts hidden, $term"
                            } else {
                                "Lot bought ${lot.acquiredDate.dateText()}, " +
                                    "${lot.quantityRemaining.quantityText()} units, " +
                                    "cost ${lot.totalCostRemaining.moneyText()}, $term"
                            },
                        )
                    }
                }
            }

            if (detail.events.isNotEmpty()) {
                SectionTitle(if (showAllEvents) "All events" else "Recent events")
                SectionCard(
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 4.dp),
                ) {
                    val displayed = if (showAllEvents) detail.events else detail.events.take(10)
                    displayed.forEachIndexed { index, event ->
                        if (index > 0) Hairline()
                        EventRow(
                            label = eventLabel(event),
                            dateText = event.meta.businessDate.dateText(),
                            amountText = eventRatioText(event)
                                ?: eventAmount(event)
                                    .signedMoneyText(hidden = amountsHidden),
                            amountColor = when {
                                eventRatioText(event) != null -> HfColors.Ivory
                                eventAmount(event) == null -> HfColors.MutedSlate
                                eventAmount(event)!!.signum() < 0 -> HfColors.LossRose
                                else -> HfColors.Champagne
                            },
                            amountSpoken = when {
                                eventRatioText(event) != null ->
                                    "${eventLabel(event)}, quantity adjusted, " +
                                        "total cost unchanged"
                                amountsHidden -> "amount hidden"
                                else -> "${eventLabel(event)} " +
                                    eventAmount(event).signedMoneyText()
                            },
                            canEdit = event is Buy || event is Sell ||
                                event is OpeningLot,
                            onEdit = { editingEvent = event },
                            onRemove = { deletingEvent = event },
                        )
                    }
                    if (detail.events.size > 10) {
                        Hairline()
                        TextButton(
                            onClick = { showAllEvents = !showAllEvents },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = HfShape.MinTouchTarget),
                        ) {
                            Text(
                                text = if (showAllEvents) {
                                    "Show fewer events"
                                } else {
                                    "Show all ${detail.events.size} events"
                                },
                                color = HfColors.Champagne,
                                fontFamily = HfType.Body,
                                fontWeight = FontWeight.Medium,
                                fontSize = 14.sp,
                            )
                        }
                    }
                }
            }

            // Data-quality note: quiet status word, no badge pill.
            SectionCard {
                Text(
                    text = if (row.isIncomplete) "Incomplete" else "Complete",
                    color = if (row.isIncomplete) {
                        HfColors.LossRose
                    } else {
                        HfColors.Champagne
                    },
                    fontFamily = HfType.Body,
                    fontWeight = FontWeight.Medium,
                    fontSize = 14.sp,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = if (closed != null && !row.isIncomplete) {
                        "This position is fully sold. The realised gain " +
                            "above uses FIFO; the events below are its history."
                    } else if (!row.isIncomplete) {
                        "Every lot has a purchase date and cost. " +
                            "Gains and tax use FIFO."
                    } else {
                        val reasons = row.quality.reasons.joinToString(", ") {
                            it.label()
                        }
                        (if (reasons.isNotEmpty()) {
                            "Some details are missing — $reasons. "
                        } else {
                            "Some details are unknown. "
                        }) +
                            "Unknown values show as — and are excluded from " +
                            "totals, never counted as ₹0."
                    },
                    color = HfColors.Secondary,
                    fontFamily = HfType.Body,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                )
            }

            PrimaryButton(
                text = "Add transaction",
                onClick = { showAddTransaction = true },
            )
            SecondaryButton(
                text = "View statement source",
                onClick = { showSource = true },
            )
            Spacer(Modifier.height(8.dp))
        }

        if (showAddTransaction) {
            TransactionFormDialog(
                title = "Add transaction",
                holdingName = row.name,
                heldQuantity = row.quantity,
                initialDate = effectiveAsOf.toString(),
                allowCorporateAction = true,
                onDismiss = { showAddTransaction = false },
                onConfirm = { type, quantity, amount, date ->
                    val ok = state.addManualTransaction(row, type, quantity, amount, date)
                    if (ok) {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        showAddTransaction = false
                    }
                    ok
                },
                onConfirmCorporateAction = { kind, numerator, denominator, date ->
                    val ok = state.addCorporateAction(
                        row, kind, numerator, denominator, date,
                    )
                    if (ok) {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        showAddTransaction = false
                    }
                    ok
                },
            )
        }
        editingEvent?.let { event ->
            val (initialType, initialQty, initialAmount) = when (event) {
                is Buy -> Triple(
                    HomefolioStateHolder.ManualTxType.BUY,
                    event.quantity,
                    event.resolvedTotalCost?.amount,
                )
                is Sell -> Triple(
                    HomefolioStateHolder.ManualTxType.SELL,
                    event.quantity,
                    event.resolvedProceeds?.amount,
                )
                is OpeningLot -> Triple(
                    HomefolioStateHolder.ManualTxType.OPENING_LOT,
                    event.quantity,
                    event.resolvedTotalCost?.amount,
                )
                else -> Triple(
                    HomefolioStateHolder.ManualTxType.BUY,
                    BigDecimal.ZERO,
                    null,
                )
            }
            val editHeldQuantity = if (event is Sell) {
                row.quantity + event.quantity
            } else {
                row.quantity
            }
            TransactionFormDialog(
                title = "Edit transaction",
                holdingName = row.name,
                heldQuantity = editHeldQuantity,
                initialType = initialType,
                initialQuantity = initialQty.stripTrailingZeros().toPlainString(),
                initialAmount = initialAmount?.stripTrailingZeros()?.toPlainString() ?: "",
                initialDate = event.meta.businessDate?.toString() ?: "",
                confirmText = "Save correction",
                note = "Saving appends a reversal of the original plus this " +
                    "corrected entry. History is never rewritten.",
                onDismiss = { editingEvent = null },
                onConfirm = { type, quantity, amount, date ->
                    val ok = state.editManualEvent(row, event, type, quantity, amount, date)
                    if (ok) {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        editingEvent = null
                    }
                    ok
                },
            )
        }
        deletingEvent?.let { event ->
            AlertDialog(
                onDismissRequest = { deletingEvent = null },
                containerColor = HfColors.Raised,
                shape = RoundedCornerShape(16.dp),
                title = {
                    Text(
                        text = "Remove this entry?",
                        color = HfColors.Ivory,
                        fontFamily = HfType.Display,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 20.sp,
                        lineHeight = 24.sp,
                    )
                },
                text = {
                    Text(
                        text = "${eventLabel(event)} · ${event.meta.businessDate.dateText()} " +
                            "will be reversed in your ledger. The original entry " +
                            "stays in history; totals update immediately.",
                        color = HfColors.Secondary,
                        fontFamily = HfType.Body,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            state.reverseEvent(event)
                            deletingEvent = null
                        },
                        modifier = Modifier.heightIn(min = HfShape.MinTouchTarget),
                    ) {
                        Text(
                            text = "Remove",
                            color = HfColors.LossRose,
                            fontFamily = HfType.Body,
                            fontWeight = FontWeight.Medium,
                            fontSize = 14.sp,
                        )
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = { deletingEvent = null },
                        modifier = Modifier.heightIn(min = HfShape.MinTouchTarget),
                    ) {
                        Text(
                            text = "Keep",
                            color = HfColors.Secondary,
                            fontFamily = HfType.Body,
                            fontSize = 14.sp,
                        )
                    }
                },
            )
        }
        if (showSource) {
            AlertDialog(
                onDismissRequest = { showSource = false },
                containerColor = HfColors.Raised,
                shape = RoundedCornerShape(16.dp),
                title = {
                    Text(
                        text = "Statement source",
                        color = HfColors.Ivory,
                        fontFamily = HfType.Display,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 20.sp,
                        lineHeight = 24.sp,
                    )
                },
                text = {
                    Column {
                        Text(
                            text = buildString {
                                append("Account: ${detail.account?.label ?: "—"}")
                                detail.account?.institution?.let { append(" · $it") }
                                row.maskedIdentifier?.let { append(" · $it") }
                            },
                            color = HfColors.Secondary,
                            fontFamily = HfType.Body,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                        )
                        Spacer(Modifier.height(12.dp))
                        if (detail.events.isEmpty()) {
                            Text(
                                text = "No ledger events recorded for this holding yet.",
                                color = HfColors.Secondary,
                                fontFamily = HfType.Body,
                                fontSize = 14.sp,
                                lineHeight = 20.sp,
                            )
                        } else {
                            detail.events.take(10).forEachIndexed { index, event ->
                                if (index > 0) Hairline()
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 12.dp),
                                    verticalAlignment = Alignment.Top,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = eventLabel(event),
                                            color = HfColors.Ivory,
                                            fontFamily = HfType.Body,
                                            fontWeight = FontWeight.Medium,
                                            fontSize = 14.sp,
                                            lineHeight = 20.sp,
                                        )
                                        Text(
                                            text = event.meta.businessDate.dateText(),
                                            style = HfFigureStyles.Sans.copy(
                                                color = HfColors.MutedSlate,
                                                fontSize = 12.sp,
                                                lineHeight = 16.sp,
                                            ),
                                        )
                                    }
                                    Spacer(Modifier.width(16.dp))
                                    Text(
                                        text = sourceLabel(event),
                                        color = HfColors.Secondary,
                                        fontFamily = HfType.Body,
                                        fontSize = 14.sp,
                                        lineHeight = 20.sp,
                                        textAlign = TextAlign.End,
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = "Original statement files are not kept by Homefolio; " +
                                "the ledger events above are the record.",
                            color = HfColors.MutedSlate,
                            fontFamily = HfType.Body,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                        )
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = { showSource = false },
                        modifier = Modifier.heightIn(min = HfShape.MinTouchTarget),
                    ) {
                        Text(
                            text = "Close",
                            color = HfColors.Champagne,
                            fontFamily = HfType.Body,
                            fontWeight = FontWeight.Medium,
                            fontSize = 14.sp,
                        )
                    }
                },
            )
        }
    }
}

/** Label left (wraps), tabular serif value in the right column. */
@Composable
private fun FactRow(
    label: String,
    value: String,
    valueNote: String? = null,
    valueColor: androidx.compose.ui.graphics.Color = HfColors.Ivory,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 16.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            color = HfColors.Secondary,
            fontFamily = HfType.Body,
            fontSize = 14.sp,
            lineHeight = 20.sp,
        )
        Spacer(Modifier.width(16.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = value,
                style = HfFigureStyles.Serif.copy(
                    color = valueColor,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp,
                    lineHeight = 20.sp,
                ),
                textAlign = TextAlign.End,
            )
            if (valueNote != null) {
                Text(
                    text = valueNote,
                    color = HfColors.MutedSlate,
                    fontFamily = HfType.Body,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    textAlign = TextAlign.End,
                )
            }
        }
    }
}

/** FIFO lot table header, sentence case, same columns as [LotRow]. */
@Composable
private fun LotHeaderRow(quantityLabel: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
    ) {
        LotCell(text = "Bought", weight = 1.2f, header = true)
        Spacer(Modifier.width(8.dp))
        LotCell(text = quantityLabel, weight = 0.9f, header = true, end = true)
        Spacer(Modifier.width(8.dp))
        LotCell(text = "Cost", weight = 1.1f, header = true, end = true)
        Spacer(Modifier.width(8.dp))
        LotCell(text = "Term", weight = 0.9f, header = true, end = true)
    }
}

@Composable
private fun LotRow(
    acquiredText: String,
    quantityText: String,
    costText: String,
    termText: String,
    spoken: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 16.dp)
            .semantics(mergeDescendants = true) { contentDescription = spoken },
        verticalAlignment = Alignment.Top,
    ) {
        LotCell(text = acquiredText, weight = 1.2f)
        Spacer(Modifier.width(8.dp))
        LotCell(text = quantityText, weight = 0.9f, end = true)
        Spacer(Modifier.width(8.dp))
        LotCell(text = costText, weight = 1.1f, end = true, strong = true)
        Spacer(Modifier.width(8.dp))
        LotCell(
            text = termText,
            weight = 0.9f,
            end = true,
            color = if (termText == "long-term") {
                HfColors.Champagne
            } else {
                HfColors.Secondary
            },
        )
    }
}

/** One table cell; figures tabular, text wraps at large font sizes. */
@Composable
private fun androidx.compose.foundation.layout.RowScope.LotCell(
    text: String,
    weight: Float,
    header: Boolean = false,
    end: Boolean = false,
    strong: Boolean = false,
    color: androidx.compose.ui.graphics.Color =
        if (header) HfColors.MutedSlate else HfColors.Ivory,
) {
    Text(
        text = text,
        modifier = Modifier.weight(weight),
        style = HfFigureStyles.Sans.copy(
            color = color,
            fontWeight = if (strong) FontWeight.Medium else FontWeight.Normal,
            fontSize = if (header) 12.sp else 14.sp,
            lineHeight = if (header) 16.sp else 20.sp,
        ),
        textAlign = if (end) TextAlign.End else TextAlign.Start,
    )
}

/** One ledger event with its quiet edit/remove actions. */
@Composable
private fun EventRow(
    label: String,
    dateText: String,
    amountText: String,
    amountColor: androidx.compose.ui.graphics.Color,
    amountSpoken: String,
    canEdit: Boolean,
    onEdit: () -> Unit,
    onRemove: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 16.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    color = HfColors.Ivory,
                    fontFamily = HfType.Body,
                    fontWeight = FontWeight.Medium,
                    fontSize = 16.sp,
                    lineHeight = 20.sp,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = dateText,
                    style = HfFigureStyles.Sans.copy(
                        color = HfColors.MutedSlate,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                    ),
                )
            }
            Spacer(Modifier.width(16.dp))
            Text(
                text = amountText,
                modifier = Modifier.semantics { contentDescription = amountSpoken },
                style = HfFigureStyles.Serif.copy(
                    color = amountColor,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp,
                    lineHeight = 20.sp,
                ),
                textAlign = TextAlign.End,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (canEdit) {
                TextButton(
                    onClick = onEdit,
                    modifier = Modifier.heightIn(min = HfShape.MinTouchTarget),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = "Edit",
                        color = HfColors.Secondary,
                        fontFamily = HfType.Body,
                        fontWeight = FontWeight.Medium,
                        fontSize = 14.sp,
                    )
                }
            }
            TextButton(
                onClick = onRemove,
                modifier = Modifier.heightIn(min = HfShape.MinTouchTarget),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Text(
                    text = "Remove",
                    color = HfColors.LossRose,
                    fontFamily = HfType.Body,
                    fontWeight = FontWeight.Medium,
                    fontSize = 14.sp,
                )
            }
        }
        Spacer(Modifier.height(4.dp))
    }
}


internal fun termLabel(
    acquiredDate: LocalDate?,
    asOf: LocalDate,
    taxClass: com.homefolio.tax.AssetClass?,
): String {
    if (acquiredDate == null) return "date unknown"
    if (taxClass == null) return "—"
    if (taxClass == com.homefolio.tax.AssetClass.DEBT_MF_SPECIFIED &&
        !acquiredDate.isBefore(com.homefolio.tax.TaxRulesCatalog.SPECIFIED_MF_DEEMED_ST_ACQUIRED_FROM)
    ) {
        return "short-term"
    }
    val threshold = com.homefolio.tax.TaxRulesCatalog.forTransferDate(asOf).thresholdMonths(taxClass)
    return if (com.homefolio.tax.GainsClassifier.isLongTerm(acquiredDate, asOf, threshold)) {
        "long-term"
    } else {
        "short-term"
    }
}

private fun eventLabel(event: LedgerEvent): String = when (event) {
    is Buy -> "Purchase"
    is Sell -> "Sale"
    is Dividend -> "Dividend"
    is Interest -> "Interest"
    is Fee -> "Fee"
    is OpeningLot -> "Opening lot"
    is TransferIn -> "Transfer in"
    is TransferOut -> "Transfer out"
    is Bonus -> "Bonus ${event.ratioNumerator}:${event.ratioDenominator}"
    is Split -> "Split ${event.ratioNumerator}:${event.ratioDenominator}"
    else -> "Event"
}

/** Ratio shown in the amount column for bonus/split; null otherwise. */
private fun eventRatioText(event: LedgerEvent): String? = when (event) {
    is Bonus -> "${event.ratioNumerator}:${event.ratioDenominator}"
    is Split -> "${event.ratioNumerator}:${event.ratioDenominator}"
    else -> null
}

/** Signed cash amount where known; null (unknown) renders as "—". */
private fun eventAmount(event: LedgerEvent): BigDecimal? = when (event) {
    is Buy -> event.resolvedTotalCost?.amount
    is Sell -> event.resolvedProceeds?.amount
    is Dividend -> event.amount.amount
    is Interest -> event.amount.amount
    is Fee -> event.amount.amount.negate()
    is OpeningLot -> event.resolvedTotalCost?.amount
    is TransferIn -> event.resolvedTotalCost?.amount
    else -> null
}

private fun sourceLabel(event: LedgerEvent): String = when (event.meta.source.name) {
    "CAS_IMPORT" -> "CAS import"
    "BROKER_IMPORT" -> "broker import"
    "BANK_IMPORT" -> "bank import"
    "OPENING_BALANCE" -> "opening balance"
    "MANUAL" -> "entered manually"
    "FEED" -> "price feed"
    else -> "sample / system"
}
