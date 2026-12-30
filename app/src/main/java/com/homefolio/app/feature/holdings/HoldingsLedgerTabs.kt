package com.homefolio.app.feature.holdings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.homefolio.app.data.model.PortfolioData
import com.homefolio.app.ui.components.EmptyState
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HfChip
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfIcon
import com.homefolio.app.ui.components.HfIcons
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.HfSpace
import com.homefolio.app.ui.components.HfTextStyles
import com.homefolio.app.ui.components.QuietAction
import com.homefolio.app.ui.components.UNKNOWN_VALUE
import com.homefolio.app.ui.state.dateText
import com.homefolio.app.ui.state.label
import com.homefolio.app.ui.state.moneyText
import com.homefolio.app.ui.state.quantityText
import com.homefolio.app.ui.state.signedMoneyText
import com.homefolio.ledger.Lot
import com.homefolio.model.AssetClass
import com.homefolio.model.Bonus
import com.homefolio.model.Buy
import com.homefolio.model.Dividend
import com.homefolio.model.DividendReinvest
import com.homefolio.model.Fee
import com.homefolio.model.Interest
import com.homefolio.model.LedgerEvent
import com.homefolio.model.Money
import com.homefolio.model.OpeningLot
import com.homefolio.model.Reversal
import com.homefolio.model.Sell
import com.homefolio.model.Split
import com.homefolio.model.TransferIn
import com.homefolio.model.TransferOut
import java.math.BigDecimal
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * Web Holdings tabs beyond Positions (docs/web-ui-map.md §5.3–5.4):
 * Open lots and Ledger events across every holding in scope, as
 * phone ledger rows over the same FIFO projection / event list the
 * Positions tab and holding detail already use. Unknown cost, date
 * or price renders "—" with the reason in words, never ₹0.
 */
internal enum class HoldingsTab(val label: String) {
    POSITIONS("Positions"),
    LOTS("Open lots"),
    EVENTS("Ledger events"),
}

/** Web Positions "Show holdings" filter (§5.2). */
internal enum class PositionsShowFilter(val label: String) {
    ALL("All"),
    IN_PROFIT("In profit"),
    IN_LOSS("In loss"),
    REGULAR_PLANS("Regular plans"),
}

/** Web Ledger events "Show transactions" filter (§5.4). */
internal enum class EventsShowFilter(val label: String) {
    ALL("All"),
    BUYS("Buys"),
    SELLS("Sells"),
    DIV_INT("Div & Int"),
    PF_OTHER("PF / Other"),
}

/** One open lot with display names resolved; market value null = unpriced. */
internal data class OpenLotUi(
    val lot: Lot,
    val instrumentName: String,
    val accountLabel: String?,
    val personName: String?,
    val assetClass: AssetClass,
    val marketValue: BigDecimal?,
    /** Instrument currency; cost/value keep it, never relabelled ₹. */
    val currency: String = Money.INR,
) {
    val key: String
        get() = "lot|${lot.sourceEventId}|${lot.key.accountId}|" +
            "${lot.key.instrumentId}|${lot.acquiredDate}"
}

/** One ledger event with display names resolved. */
internal data class LedgerEventUi(
    val event: LedgerEvent,
    val instrumentName: String,
    val accountLabel: String?,
    val personName: String?,
    val assetClass: AssetClass,
    /** Instrument currency for price display. */
    val currency: String = Money.INR,
) {
    val typeLabel: String get() = ledgerEventLabel(event)
    val amountMoney: Money? get() = ledgerEventAmountMoney(event)
    val quantity: BigDecimal? get() = ledgerEventQuantity(event)
    val pricePerUnit: BigDecimal? get() = ledgerEventPrice(event)
    val amount: BigDecimal? get() = ledgerEventAmount(event)
    val sourceLabel: String get() = ledgerEventSourceLabel(event)
}

internal fun ledgerEventLabel(event: LedgerEvent): String = when (event) {
    is Buy -> "Purchase"
    is Sell -> "Sale"
    is DividendReinvest -> "Dividend reinvested"
    is Dividend -> "Dividend"
    is Interest -> "Interest"
    is Fee -> "Fee"
    is OpeningLot -> "Opening lot"
    is TransferIn -> "Transfer in"
    is TransferOut -> "Transfer out"
    is Bonus -> "Bonus ${event.ratioNumerator}:${event.ratioDenominator}"
    is Split -> "Split ${event.ratioNumerator}:${event.ratioDenominator}"
    is Reversal -> "Reversal"
    else -> "Event"
}

internal fun ledgerEventQuantity(event: LedgerEvent): BigDecimal? = when (event) {
    is Buy -> event.quantity
    is Sell -> event.quantity
    is DividendReinvest -> event.quantity
    is OpeningLot -> event.quantity
    is TransferIn -> event.quantity
    is TransferOut -> event.quantity
    is Dividend -> event.quantityHeld
    else -> null
}

internal fun ledgerEventPrice(event: LedgerEvent): BigDecimal? = when (event) {
    is Buy -> event.pricePerUnit ?: event.unitCost
    is Sell -> event.pricePerUnit
    is DividendReinvest -> event.pricePerUnit ?: event.unitCost
    is OpeningLot -> event.unitCost
    is TransferIn -> event.unitCost
    else -> null
}

/** Signed cash amount where known; null (unknown) renders as "—". */
internal fun ledgerEventAmount(event: LedgerEvent): BigDecimal? =
    ledgerEventAmountMoney(event)?.amount

/**
 * Same, currency preserved: a USD dividend/buy stays USD in the
 * ledger instead of being relabelled rupees.
 */
internal fun ledgerEventAmountMoney(event: LedgerEvent): Money? = when (event) {
    is Buy -> event.resolvedTotalCost
    is DividendReinvest -> event.resolvedTotalCost
    is Sell -> event.resolvedProceeds
    is Dividend -> event.amount
    is Interest -> event.amount
    is Fee -> Money(event.amount.amount.negate(), event.amount.currency)
    is OpeningLot -> event.resolvedTotalCost
    is TransferIn -> event.resolvedTotalCost
    else -> null
}

internal fun ledgerEventSourceLabel(event: LedgerEvent): String =
    when (event.meta.source.name) {
        "CAS_IMPORT" -> "CAS import"
        "BROKER_IMPORT" -> "broker import"
        "BANK_IMPORT" -> "bank import"
        "OPENING_BALANCE" -> "opening balance"
        "MANUAL" -> "entered manually"
        "FEED" -> "price feed"
        else -> "sample / system"
    }

internal fun eventsFilterMatches(
    filter: EventsShowFilter,
    row: LedgerEventUi,
): Boolean = when (filter) {
    EventsShowFilter.ALL -> true
    EventsShowFilter.BUYS -> row.event is Buy || row.event is OpeningLot ||
        row.event is DividendReinvest || row.event is TransferIn
    EventsShowFilter.SELLS -> row.event is Sell || row.event is TransferOut
    EventsShowFilter.DIV_INT -> row.event is Dividend ||
        row.event is DividendReinvest || row.event is Interest
    EventsShowFilter.PF_OTHER ->
        row.assetClass in setOf(AssetClass.EPF, AssetClass.PPF, AssetClass.NPS) ||
            row.event is Fee || row.event is Bonus || row.event is Split
}

/** Term words for a lot; unknown date/cost say why, never a guess. */
internal fun lotTermText(lot: Lot, asOf: LocalDate): String {
    val acquired = lot.acquiredDate
        ?: return "Needs the purchase date"
    val days = ChronoUnit.DAYS.between(acquired, asOf)
    val held = when {
        days < 0 -> "dated after today"
        days == 0L -> "bought today"
        days == 1L -> "held 1 day"
        days < 365 -> "held $days days"
        else -> {
            val years = days / 365
            val rest = days % 365
            "held $years yr" + if (rest > 0) " $rest d" else ""
        }
    }
    return held + if (lot.totalCostRemaining == null) {
        " · needs a known cost"
    } else {
        ""
    }
}

internal fun openLotRows(
    data: PortfolioData,
    lots: List<Lot>,
): List<OpenLotUi> = lots.map { lot ->
    val instrument = data.instrumentsById[lot.key.instrumentId]
    val account = data.accountsById[lot.key.accountId]
    val personId = lot.personId ?: account?.personId
    val price = data.prices[lot.key.instrumentId]?.pricePerUnit
    OpenLotUi(
        lot = lot,
        instrumentName = instrument?.name ?: UNKNOWN_VALUE,
        accountLabel = account?.label,
        personName = personId?.let { data.peopleById[it]?.displayName },
        assetClass = instrument?.assetClass ?: AssetClass.OTHER,
        marketValue = price?.let { it * lot.quantityRemaining },
        currency = instrument?.currency ?: Money.INR,
    )
}.sortedWith(
    compareBy<OpenLotUi> { it.lot.acquiredDate == null }
        .thenBy { it.lot.acquiredDate }
        .thenBy { it.instrumentName.lowercase() },
)

internal fun ledgerEventRows(
    data: PortfolioData,
    events: List<LedgerEvent>,
): List<LedgerEventUi> = events.map { event ->
    val instrument = data.instrumentsById[event.meta.instrumentId]
    val account = data.accountsById[event.meta.accountId]
    val personId = event.meta.personId ?: account?.personId
    LedgerEventUi(
        event = event,
        instrumentName = instrument?.name ?: UNKNOWN_VALUE,
        accountLabel = account?.label,
        personName = personId?.let { data.peopleById[it]?.displayName },
        assetClass = instrument?.assetClass ?: AssetClass.OTHER,
        currency = instrument?.currency ?: Money.INR,
    )
}

/** Tab strip with counts, web labels/order: Positions · Open lots · Ledger events. */
@Composable
internal fun HoldingsTabStrip(
    selected: HoldingsTab,
    positionsCount: Int,
    lotsCount: Int,
    eventsCount: Int,
    onSelect: (HoldingsTab) -> Unit,
) {
    val counts = mapOf(
        HoldingsTab.POSITIONS to positionsCount,
        HoldingsTab.LOTS to lotsCount,
        HoldingsTab.EVENTS to eventsCount,
    )
    LazyRow(
        modifier = Modifier.padding(bottom = HfSpace.Sm),
        horizontalArrangement = Arrangement.spacedBy(HfSpace.Sm),
        contentPadding = PaddingValues(horizontal = HfShape.PageMargin),
    ) {
        items(HoldingsTab.entries, key = { it.name }) { tab ->
            HfChip(
                label = "${tab.label} (${counts[tab] ?: 0})",
                selected = tab == selected,
                contentDescription = "${tab.label} tab, ${counts[tab] ?: 0} rows",
                onClick = { onSelect(tab) },
            )
        }
    }
}

@Composable
internal fun ShowFilterStrip(
    label: String,
    options: List<Pair<String, Boolean>>,
    onSelect: (Int) -> Unit,
) {
    LazyRow(
        modifier = Modifier.padding(bottom = HfSpace.Md),
        horizontalArrangement = Arrangement.spacedBy(HfSpace.Sm),
        contentPadding = PaddingValues(horizontal = HfShape.PageMargin),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        item(key = "show-label") {
            Text(
                text = label,
                modifier = Modifier.padding(end = HfSpace.Xs),
                style = HfTextStyles.BodySmall.copy(color = HfColors.MutedSlate),
                maxLines = 1,
                softWrap = false,
            )
        }
        items(options.indices.toList(), key = { "show-$it" }) { index ->
            val (text, selected) = options[index]
            HfChip(
                label = text,
                selected = selected,
                contentDescription = "$label: $text",
                onClick = { onSelect(index) },
            )
        }
    }
}

/** Open lots tab body (§5.3): acq date, instrument, account, units, cost, value, term. */
internal fun LazyListScope.openLotsItems(
    rows: List<OpenLotUi>,
    totalCount: Int,
    amountsHidden: Boolean,
    asOf: LocalDate,
    onLotClick: (OpenLotUi) -> Unit,
    onClearSearch: () -> Unit,
) {
    item(key = "lots-count") {
        RowCountText(
            text = if (rows.size == totalCount) {
                "${rows.size} open lots · oldest first"
            } else {
                "Showing ${rows.size} of $totalCount open lots"
            },
        )
    }
    if (rows.isEmpty()) {
        item(key = "lots-empty") {
            if (totalCount == 0) {
                EmptyState(
                    title = "No open lots yet",
                    body = "Lots appear here once a purchase or opening lot " +
                        "is recorded. Add a holding or import a statement " +
                        "from the Inbox.",
                )
            } else {
                EmptyState(
                    title = "No lots match this filter",
                    body = "Try a different name, person or account.",
                    actionLabel = "Clear search",
                    onAction = onClearSearch,
                )
            }
        }
        return
    }
    items(rows, key = { it.key }) { row ->
        OpenLotRow(
            row = row,
            amountsHidden = amountsHidden,
            asOf = asOf,
            onClick = { onLotClick(row) },
        )
    }
}

@Composable
private fun OpenLotRow(
    row: OpenLotUi,
    amountsHidden: Boolean,
    asOf: LocalDate,
    onClick: () -> Unit,
) {
    val lot = row.lot
    val costText = lot.totalCostRemaining
        ?.let { Money(it, row.currency) }.moneyText(hidden = amountsHidden)
    val valueText = row.marketValue
        ?.let { Money(it, row.currency) }.moneyText(hidden = amountsHidden)
    val termText = lotTermText(lot, asOf)
    val meta = listOfNotNull(
        row.personName,
        row.accountLabel,
        row.assetClass.label(),
    ).joinToString(" · ")
    val spoken = buildString {
        append("${row.instrumentName}, $meta. ")
        append("Acquired ${lot.acquiredDate.dateText()}. ")
        if (amountsHidden) {
            append("Amounts hidden. ")
            // Unknown stays unknown spoken, never masked.
            if (lot.totalCostRemaining == null) append("Cost unknown. ")
            if (row.marketValue == null) {
                append("Market value unknown, needs a price. ")
            }
        } else {
            append("${lot.quantityRemaining.quantityText()} units open. ")
            append(
                if (lot.totalCostRemaining == null) {
                    "Cost unknown. "
                } else {
                    "Cost basis $costText. "
                },
            )
            append(
                if (row.marketValue == null) {
                    "Market value unknown, needs a price. "
                } else {
                    "Market value $valueText. "
                },
            )
        }
        append(termText)
        append(". Tap for holding details.")
    }
    Column {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = HfShape.MinTouchTarget)
                .clip(RoundedCornerShape(HfShape.ControlRadius))
                .clickable(role = Role.Button) { onClick() }
                .semantics(mergeDescendants = true) {
                    contentDescription = spoken
                }
                .padding(
                    horizontal = HfShape.PageMargin,
                    vertical = HfSpace.Lg,
                ),
        ) {
            Row(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = row.instrumentName,
                        style = HfTextStyles.CardTitle.copy(color = HfColors.Ivory),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(HfSpace.Xs))
                    Text(
                        text = meta,
                        style = HfTextStyles.BodySmall.copy(
                            color = HfColors.Secondary,
                        ),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(HfSpace.Lg))
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = valueText,
                        style = HfTextStyles.Figure.copy(color = HfColors.Ivory),
                        maxLines = 1,
                        softWrap = false,
                        textAlign = TextAlign.End,
                    )
                    Spacer(Modifier.height(HfSpace.Xs))
                    Text(
                        text = if (row.marketValue == null) {
                            "needs a price"
                        } else {
                            "market value"
                        },
                        style = HfTextStyles.Caption.copy(
                            color = HfColors.MutedSlate,
                        ),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
            Spacer(Modifier.height(HfSpace.Sm))
            Text(
                text = buildString {
                    append("Acquired ${lot.acquiredDate.dateText()}")
                    append(
                        " · " + if (amountsHidden) {
                            "••••• units"
                        } else {
                            "${lot.quantityRemaining.quantityText()} units"
                        },
                    )
                    append(" · cost $costText")
                    append(" · $termText")
                },
                style = HfTextStyles.BodySmall.copy(color = HfColors.MutedSlate),
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Hairline(modifier = Modifier.padding(horizontal = HfShape.PageMargin))
    }
}

/**
 * Ledger events tab body (§5.4): filter, bulk select/delete, and
 * per-row edit / duplicate / delete. Deletion is a reversal append
 * (the ledger is append-only); the confirm dialog in the caller
 * carries the shortfall warning.
 */
internal fun LazyListScope.ledgerEventsItems(
    rows: List<LedgerEventUi>,
    totalCount: Int,
    amountsHidden: Boolean,
    filter: EventsShowFilter,
    onFilterChange: (EventsShowFilter) -> Unit,
    selectedIds: Set<UUID>,
    onToggleSelected: (UUID) -> Unit,
    onSelectAllFiltered: () -> Unit,
    onClearSelection: () -> Unit,
    onBulkDelete: () -> Unit,
    onEdit: (LedgerEventUi) -> Unit,
    onDuplicate: (LedgerEventUi) -> Unit,
    onDelete: (LedgerEventUi) -> Unit,
    onClearSearch: () -> Unit,
) {
    item(key = "events-filter") {
        ShowFilterStrip(
            label = "Show transactions",
            options = EventsShowFilter.entries.map {
                it.label to (it == filter)
            },
            onSelect = { onFilterChange(EventsShowFilter.entries[it]) },
        )
    }
    item(key = "events-count") {
        RowCountText(
            text = if (rows.size == totalCount) {
                "${rows.size} ledger events · newest first"
            } else {
                "Showing ${rows.size} of $totalCount ledger events"
            },
        )
    }
    if (rows.isNotEmpty()) {
        item(key = "events-bulk") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = HfShape.PageMargin),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                QuietAction(
                    text = "Select all (${rows.size})",
                    contentDescription =
                        "Select all ${rows.size} filtered transactions",
                    onClick = onSelectAllFiltered,
                )
                if (selectedIds.isNotEmpty()) {
                    Spacer(Modifier.width(HfSpace.Md))
                    Text(
                        text = "${selectedIds.size} selected",
                        style = HfTextStyles.BodySmall.copy(
                            color = HfColors.Secondary,
                        ),
                        maxLines = 1,
                        softWrap = false,
                    )
                    Spacer(Modifier.width(HfSpace.Md))
                    QuietAction(
                        text = "Delete selected",
                        contentDescription =
                            "Delete ${selectedIds.size} selected transactions",
                        onClick = onBulkDelete,
                    )
                    Spacer(Modifier.width(HfSpace.Sm))
                    QuietAction(
                        text = "Clear",
                        contentDescription = "Clear selection",
                        onClick = onClearSelection,
                    )
                }
            }
        }
    }
    if (rows.isEmpty()) {
        item(key = "events-empty") {
            if (totalCount == 0) {
                EmptyState(
                    title = "No transactions yet",
                    body = "Purchases, sales, dividends and interest will " +
                        "appear here once recorded or imported.",
                )
            } else {
                EmptyState(
                    title = "No transactions match this filter",
                    body = "Try a different filter or search.",
                    actionLabel = "Clear search and filter",
                    onAction = onClearSearch,
                )
            }
        }
        return
    }
    items(rows, key = { "event|${it.event.id}" }) { row ->
        LedgerEventRow(
            row = row,
            amountsHidden = amountsHidden,
            selected = row.event.id in selectedIds,
            onToggleSelected = { onToggleSelected(row.event.id) },
            onEdit = { onEdit(row) },
            onDuplicate = { onDuplicate(row) },
            onDelete = { onDelete(row) },
        )
    }
}

@Composable
private fun LedgerEventRow(
    row: LedgerEventUi,
    amountsHidden: Boolean,
    selected: Boolean,
    onToggleSelected: () -> Unit,
    onEdit: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
) {
    val event = row.event
    val amountText = row.amountMoney.signedMoneyText(hidden = amountsHidden)
    val canEdit = event is Buy || event is Sell || event is OpeningLot ||
        event is Dividend || event is Interest || event is Fee
    val canDuplicate = canEdit
    val detail = buildString {
        append(event.meta.businessDate.dateText())
        row.quantity?.let { qty ->
            append(
                " · " + if (amountsHidden) {
                    "••••• units"
                } else {
                    "${qty.quantityText()} units"
                },
            )
        }
        row.pricePerUnit?.let { price ->
            append(" @ ${Money(price, row.currency).moneyText(hidden = amountsHidden, decimals = 2)}")
        }
        append(" · ${row.sourceLabel}")
    }
    val meta = listOfNotNull(
        row.personName,
        row.accountLabel,
        row.assetClass.label(),
    ).joinToString(" · ")
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = HfShape.PageMargin,
                    end = HfShape.PageMargin,
                    top = HfSpace.Lg,
                    bottom = HfSpace.Xs,
                ),
        ) {
            // Checkbox: 48dp target, tick drawn with tokens only.
            Box(
                modifier = Modifier
                    .size(HfShape.MinTouchTarget)
                    .clip(RoundedCornerShape(HfShape.ControlRadius))
                    .toggleable(
                        value = selected,
                        role = Role.Checkbox,
                    ) { onToggleSelected() }
                    .semantics {
                        contentDescription =
                            "Select ${row.typeLabel} for ${row.instrumentName} " +
                                "on ${event.meta.businessDate.dateText()}"
                    },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(RoundedCornerShape(HfShape.SmallRadius))
                        .background(
                            if (selected) {
                                HfColors.ChampagneTint
                            } else {
                                HfColors.Raised
                            },
                        )
                        .border(
                            1.dp,
                            if (selected) {
                                HfColors.Champagne
                            } else {
                                HfColors.Outline
                            },
                            RoundedCornerShape(HfShape.SmallRadius),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (selected) {
                        HfIcon(
                            icon = HfIcons.check,
                            contentDescription = null,
                            tint = HfColors.Champagne,
                        )
                    }
                }
            }
            Spacer(Modifier.width(HfSpace.Sm))
            Column(modifier = Modifier.weight(1f)) {
                Row(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${row.typeLabel} · ${row.instrumentName}",
                            style = HfTextStyles.CardTitle.copy(
                                color = HfColors.Ivory,
                            ),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(HfSpace.Xs))
                        Text(
                            text = meta,
                            style = HfTextStyles.BodySmall.copy(
                                color = HfColors.Secondary,
                            ),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(HfSpace.Md))
                    Text(
                        text = amountText,
                        style = HfTextStyles.Figure.copy(
                            color = when {
                                row.amount == null -> HfColors.MutedSlate
                                (row.amount?.signum() ?: 0) < 0 ->
                                    HfColors.LossRose
                                (row.amount?.signum() ?: 0) > 0 ->
                                    HfColors.Champagne
                                else -> HfColors.Ivory
                            },
                        ),
                        maxLines = 1,
                        softWrap = false,
                        textAlign = TextAlign.End,
                    )
                }
                Spacer(Modifier.height(HfSpace.Xs))
                Text(
                    text = detail,
                    style = HfTextStyles.BodySmall.copy(
                        color = HfColors.MutedSlate,
                    ),
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (canEdit) {
                        QuietAction(
                            text = "Edit",
                            contentDescription =
                                "Edit ${row.typeLabel} for ${row.instrumentName}",
                            onClick = onEdit,
                        )
                        Spacer(Modifier.width(HfSpace.Md))
                    }
                    if (canDuplicate) {
                        QuietAction(
                            text = "Duplicate",
                            contentDescription =
                                "Duplicate ${row.typeLabel} for " +
                                    row.instrumentName,
                            onClick = onDuplicate,
                        )
                        Spacer(Modifier.width(HfSpace.Md))
                    }
                    QuietAction(
                        text = "Delete",
                        contentDescription =
                            "Delete ${row.typeLabel} for ${row.instrumentName}",
                        onClick = onDelete,
                    )
                }
            }
        }
        Hairline(modifier = Modifier.padding(horizontal = HfShape.PageMargin))
    }
}

@Composable
internal fun RowCountText(text: String) {
    Text(
        text = text,
        modifier = Modifier.padding(
            start = HfShape.PageMargin,
            end = HfShape.PageMargin,
            bottom = HfSpace.Sm,
        ),
        style = HfTextStyles.BodySmall.copy(color = HfColors.MutedSlate),
    )
}
