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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.homefolio.app.feature.manual.TransactionFormDialog
import com.homefolio.app.ui.components.BackHeader
import com.homefolio.app.ui.components.DeltaText
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.HfType
import com.homefolio.app.ui.components.KeyValueRow
import com.homefolio.app.ui.components.LineChart
import com.homefolio.app.ui.components.PrimaryButton
import com.homefolio.app.ui.components.QualityBadge
import com.homefolio.app.ui.components.QualityState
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
import com.homefolio.model.Buy
import com.homefolio.model.Dividend
import com.homefolio.model.Fee
import com.homefolio.model.Interest
import com.homefolio.model.LedgerEvent
import com.homefolio.model.OpeningLot
import com.homefolio.model.PanScope
import com.homefolio.model.Sell
import com.homefolio.model.TransferIn
import com.homefolio.model.TransferOut
import java.math.BigDecimal
import java.time.LocalDate

/**
 * Holding detail, wired to the family snapshot row + FIFO lots + ledger
 * events for the selected instrument/account. Unknown cost/date/price
 * render as "—"; the shared hide-amounts state masks every amount here.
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
    var range by remember { mutableStateOf("1Y") }
    var showAddTransaction by remember { mutableStateOf(false) }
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
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = HfShape.PageMargin, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                SectionCard {
                    Text(
                        text = "This holding is no longer in your ledger. " +
                            "It may have been removed by an undo or a delete.",
                        color = HfColors.Secondary,
                        fontFamily = HfType.Body,
                        fontSize = 15.sp,
                        lineHeight = 22.sp,
                    )
                }
                PrimaryButton(text = "Back to holdings", onClick = onBack)
            }
            return@Column
        }

        val row = detail.row
        val series = remember(data, range, row.instrumentId, row.accountId) {
            state.investedSeries(
                data = data,
                scope = PanScope.Family,
                range = range,
                instrumentId = row.instrumentId,
                accountId = row.accountId,
            )
        }

        BackHeader(title = row.name, onBack = onBack)
        // Owner · masked identifier · type · account, codes in mono.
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
            modifier = Modifier.padding(start = 60.dp, end = HfShape.PageMargin, bottom = 12.dp),
            color = HfColors.MutedSlate,
            fontFamily = HfType.Body,
            fontSize = 13.sp,
        )
        Hairline()

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = HfShape.PageMargin, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SectionCard {
                Text(
                    text = "Current value",
                    color = HfColors.MutedSlate,
                    fontFamily = HfType.Body,
                    fontSize = 14.sp,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = row.marketValue.moneyText(hidden = amountsHidden),
                    modifier = Modifier.semantics {
                        contentDescription = if (amountsHidden) {
                            "Current value hidden"
                        } else {
                            "Current value ${row.marketValue.moneyText()}"
                        }
                    },
                    color = HfColors.Ivory,
                    fontFamily = HfType.Display,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 36.sp,
                )
                if (row.gain != null || row.gainPercent != null) {
                    Spacer(Modifier.height(6.dp))
                    DeltaText(
                        amount = row.gain.toLongRupeesOrNull(),
                        percent = row.gainPercent?.toDouble(),
                        hidden = amountsHidden,
                    )
                }
                Spacer(Modifier.height(14.dp))
                Hairline()
                KeyValueRow(
                    label = "Invested",
                    value = row.invested.moneyText(hidden = amountsHidden),
                )
                Hairline()
                KeyValueRow(
                    label = if (row.assetClass == AssetClass.MUTUAL_FUND) "Units" else "Quantity",
                    value = if (amountsHidden) "•••••" else row.quantity.quantityText(),
                )
                Hairline()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (row.assetClass == AssetClass.MUTUAL_FUND) "NAV" else "Price",
                        modifier = Modifier.weight(1f),
                        color = HfColors.Secondary,
                        fontFamily = HfType.Body,
                        fontSize = 15.sp,
                    )
                    Spacer(Modifier.width(16.dp))
                    Text(
                        text = buildAnnotatedString {
                            append(row.currentPrice.moneyText(hidden = amountsHidden, decimals = 2))
                            if (row.currentPrice != null && !amountsHidden) {
                                withStyle(
                                    SpanStyle(
                                        color = HfColors.MutedSlate,
                                        fontFamily = HfType.Body,
                                        fontWeight = FontWeight.Normal,
                                        fontSize = 13.sp,
                                    ),
                                ) {
                                    append(" as of ${familySnapshot.asOf.dateShortText()}")
                                }
                            }
                        },
                        color = HfColors.Ivory,
                        fontFamily = HfType.Display,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 16.sp,
                        textAlign = TextAlign.End,
                    )
                }
                Hairline()
                KeyValueRow(
                    label = "Average cost",
                    value = row.avgCost.moneyText(hidden = amountsHidden, decimals = 2),
                )
                Hairline()
                KeyValueRow(
                    label = "Your money (XIRR)",
                    value = detail.xirrPercent.percentText(hidden = amountsHidden, suffix = " p.a."),
                    valueColor = if (detail.xirrPercent != null) {
                        HfColors.Champagne
                    } else {
                        HfColors.Ivory
                    },
                )
            }

            SectionCard {
                LineChart(
                    points = series,
                    contentDescription = "${row.name} invested over $range",
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Invested over time",
                    color = HfColors.MutedSlate,
                    fontFamily = HfType.Body,
                    fontSize = 12.sp,
                )
                Spacer(Modifier.height(12.dp))
                Hairline()
                RangeSelector(
                    options = listOf("1M", "6M", "1Y", "All"),
                    selected = range,
                    onSelect = { range = it },
                )
            }

            if (detail.lots.isNotEmpty()) {
                SectionTitle("Lots")
                SectionCard(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp)) {
                    detail.lots.forEachIndexed { index, lot ->
                        if (index > 0) Hairline()
                        val term = termLabel(lot.acquiredDate, state.asOf)
                        val lotText = buildString {
                            append(lot.acquiredDate.dateText())
                            append(" · ${lot.quantityRemaining.quantityText()} units")
                            append(" · cost ${lot.totalCostRemaining.moneyText(hidden = amountsHidden)}")
                            append(" · $term")
                        }
                        Text(
                            text = lotText,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 16.dp)
                                .semantics {
                                    contentDescription = if (amountsHidden) {
                                        "Lot bought ${lot.acquiredDate.dateText()}, amounts hidden, $term"
                                    } else {
                                        "Lot bought ${lot.acquiredDate.dateText()}, " +
                                            "${lot.quantityRemaining.quantityText()} units, " +
                                            "cost ${lot.totalCostRemaining.moneyText()}, $term"
                                    }
                                },
                            color = HfColors.Ivory,
                            fontFamily = HfType.Body,
                            fontSize = 15.sp,
                            lineHeight = 21.sp,
                        )
                    }
                }
            }

            if (detail.events.isNotEmpty()) {
                SectionTitle("Recent events")
                SectionCard(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp)) {
                    detail.events.take(10).forEachIndexed { index, event ->
                        if (index > 0) Hairline()
                        val amount = eventAmount(event)
                        Column {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = buildAnnotatedString {
                                    append("${eventLabel(event)} · ")
                                    withStyle(SpanStyle(color = HfColors.MutedSlate)) {
                                        append(event.meta.businessDate.dateText())
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                color = HfColors.Ivory,
                                fontFamily = HfType.Body,
                                fontSize = 15.sp,
                                lineHeight = 21.sp,
                            )
                            Spacer(Modifier.width(16.dp))
                            Text(
                                text = amount.signedMoneyText(hidden = amountsHidden),
                                modifier = Modifier.semantics {
                                    contentDescription = if (amountsHidden) {
                                        "amount hidden"
                                    } else {
                                        "${eventLabel(event)} ${amount.signedMoneyText()}"
                                    }
                                },
                                color = if (amount != null && amount.signum() < 0) {
                                    HfColors.LossRose
                                } else {
                                    HfColors.Champagne
                                },
                                fontFamily = HfType.Body,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 15.sp,
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            if (event is Buy || event is Sell || event is OpeningLot) {
                            TextButton(
                                onClick = { editingEvent = event },
                                modifier = Modifier.heightIn(min = HfShape.MinTouchTarget),
                            ) {
                                Text(
                                    "Edit",
                                    color = HfColors.Champagne,
                                    fontFamily = HfType.Body,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 14.sp,
                                )
                            }
                            }
                            TextButton(
                                onClick = { deletingEvent = event },
                                modifier = Modifier.heightIn(min = HfShape.MinTouchTarget),
                            ) {
                                Text(
                                    "Remove",
                                    color = HfColors.LossRose,
                                    fontFamily = HfType.Body,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 14.sp,
                                )
                            }
                        }
                        }
                    }
                }
            }

            SectionCard {
                Row(verticalAlignment = Alignment.Top) {
                    Text(
                        text = if (!row.isIncomplete) {
                            "Complete — every lot has a purchase date and cost. " +
                                "Gains and tax use FIFO."
                        } else {
                            val reasons = row.quality.reasons.joinToString(", ") { it.label() }
                            "Incomplete" +
                                if (reasons.isNotEmpty()) " — $reasons." else "." +
                                " Unknown values show as — and are excluded from totals, never counted as ₹0."
                        },
                        modifier = Modifier.weight(1f),
                        color = HfColors.Secondary,
                        fontFamily = HfType.Body,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                    )
                    Spacer(Modifier.width(12.dp))
                    QualityBadge(
                        state = if (row.isIncomplete) {
                            QualityState.Incomplete
                        } else {
                            QualityState.Complete
                        },
                    )
                }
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
                initialDate = state.asOf.toString(),
                onDismiss = { showAddTransaction = false },
                onConfirm = { type, quantity, amount, date ->
                    val ok = state.addManualTransaction(row, type, quantity, amount, date)
                    if (ok) showAddTransaction = false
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
            TransactionFormDialog(
                title = "Edit transaction",
                holdingName = row.name,
                heldQuantity = row.quantity,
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
                    if (ok) editingEvent = null
                    ok
                },
            )
        }
        deletingEvent?.let { event ->
            AlertDialog(
                onDismissRequest = { deletingEvent = null },
                containerColor = HfColors.Raised,
                title = {
                    Text(
                        text = "Remove this entry?",
                        color = HfColors.Ivory,
                        fontFamily = HfType.Display,
                        fontWeight = FontWeight.SemiBold,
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
                            state.reverseEvent(event)
                            deletingEvent = null
                        },
                        modifier = Modifier.heightIn(min = HfShape.MinTouchTarget),
                    ) {
                        Text("Remove", color = HfColors.LossRose)
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = { deletingEvent = null },
                        modifier = Modifier.heightIn(min = HfShape.MinTouchTarget),
                    ) {
                        Text("Keep", color = HfColors.Secondary)
                    }
                },
            )
        }
        if (showSource) {
            AlertDialog(
                onDismissRequest = { showSource = false },
                containerColor = HfColors.Raised,
                title = {
                    Text(
                        text = "Statement source",
                        color = HfColors.Ivory,
                        fontFamily = HfType.Display,
                        fontWeight = FontWeight.SemiBold,
                    )
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
                        if (detail.events.isEmpty()) {
                            Text(
                                text = "No ledger events recorded for this holding yet.",
                                color = HfColors.Secondary,
                                fontFamily = HfType.Body,
                                fontSize = 14.sp,
                            )
                        } else {
                            detail.events.take(10).forEach { event ->
                                Text(
                                    text = "${eventLabel(event)} · " +
                                        "${event.meta.businessDate.dateText()} · " +
                                        sourceLabel(event),
                                    color = HfColors.Secondary,
                                    fontFamily = HfType.Body,
                                    fontSize = 14.sp,
                                    lineHeight = 20.sp,
                                )
                            }
                        }
                        Text(
                            text = "Original statement files are not kept by Homefolio; " +
                                "the ledger events above are the record.",
                            color = HfColors.MutedSlate,
                            fontFamily = HfType.Body,
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                        )
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = { showSource = false },
                        modifier = Modifier.heightIn(min = HfShape.MinTouchTarget),
                    ) {
                        Text("Close", color = HfColors.Champagne)
                    }
                },
            )
        }
    }
}

private fun termLabel(acquiredDate: LocalDate?, asOf: LocalDate): String {
    if (acquiredDate == null) return "date unknown"
    return if (!acquiredDate.plusYears(1).isAfter(asOf)) "long-term" else "short-term"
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
    else -> "Event"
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

