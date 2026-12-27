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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.homefolio.app.data.model.HoldingRow
import com.homefolio.app.feature.manual.AddHoldingFormDialog
import com.homefolio.app.ui.components.DeltaText
import com.homefolio.app.ui.components.EmptyState
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.hfEntrance
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfIcon
import com.homefolio.app.ui.components.HfIcons
import com.homefolio.app.ui.components.HfSpace
import com.homefolio.app.ui.components.HfTabularFigures
import com.homefolio.app.ui.components.HfTextStyles
import com.homefolio.app.ui.components.QuietAction
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.HideAmountsButton
import com.homefolio.app.ui.components.LedgerLoadingState
import com.homefolio.app.ui.components.MASKED_AMOUNT
import com.homefolio.app.ui.components.ScopeChips
import com.homefolio.app.ui.components.ScreenHeader
import com.homefolio.app.ui.components.SectionTitle
import com.homefolio.app.ui.components.UNKNOWN_VALUE
import com.homefolio.app.ui.state.HomefolioStateHolder
import com.homefolio.app.ui.state.dateShortText
import com.homefolio.app.ui.state.label
import com.homefolio.app.ui.state.moneyText
import com.homefolio.app.ui.state.percentPointsText
import com.homefolio.app.ui.state.quantityText
import com.homefolio.app.ui.state.signedMoneyText
import com.homefolio.ledger.ClosedPosition
import com.homefolio.model.AssetClass
import java.math.BigDecimal

private enum class HoldingsFilter(val label: String, val classes: Set<AssetClass>?) {
    ALL("All", null),
    MUTUAL_FUNDS("Mutual funds", setOf(AssetClass.MUTUAL_FUND)),
    STOCKS("Stocks", setOf(AssetClass.EQUITY)),
    NPS("NPS", setOf(AssetClass.NPS)),
    FIXED_AND_GOLD(
        "Fixed & gold",
        setOf(AssetClass.SGB, AssetClass.FIXED_DEPOSIT, AssetClass.PPF, AssetClass.EPF),
    ),
    CLOSED("Closed", null),
}

/** Closed position with its display names resolved from portfolio data. */
private data class ClosedRowUi(
    val position: ClosedPosition,
    val name: String,
    val ownerText: String,
    val maskedIdentifier: String?,
)

private enum class HoldingsSort(val label: String) {
    VALUE("Value"),
    GAIN("Gain %"),
    NAME("Name"),
}

/**
 * Holdings, wired to the shared scope snapshot. Search, asset-class
 * filter and sort all operate on the derived [HoldingRow]s; the total
 * strip is the sum of known market values shown (unknown excluded).
 *
 * Unslop direction: a calm family ledger. Quiet chrome, one bright
 * moment (the total figure under a double ledger rule), holdings as
 * hairline ledger rows rather than a card per row, serif tabular
 * figures, sentence case throughout.
 */
@Composable
fun HoldingsScreen(
    state: HomefolioStateHolder,
    onHoldingClick: (String) -> Unit,
) {
    val data by state.data.collectAsState()
    val snapshot by state.snapshot.collectAsState()
    val scope by state.scope.collectAsState()
    val scopeId by state.scopeId.collectAsState()
    val amountsHidden by state.amountsHidden.collectAsState()
    val loaded by state.loaded.collectAsState()
    var showAddHolding by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(HoldingsFilter.ALL) }
    var sort by remember { mutableStateOf(HoldingsSort.VALUE) }

    val shown = remember(snapshot, query, filter, sort) {
        val filtered = snapshot.holdings.filter { row ->
            val classes = filter.classes
            val inFilter = when {
                filter == HoldingsFilter.CLOSED -> false
                classes == null -> true
                else -> row.assetClass in classes
            }
            val inQuery = query.isBlank() ||
                row.name.contains(query, ignoreCase = true) ||
                (row.personName?.contains(query, ignoreCase = true) == true) ||
                (row.accountLabel?.contains(query, ignoreCase = true) == true) ||
                row.assetClass.label().contains(query, ignoreCase = true)
            inFilter && inQuery
        }
        when (sort) {
            HoldingsSort.VALUE -> filtered.sortedWith(
                compareBy<HoldingRow> { it.marketValue == null }
                    .thenByDescending { it.marketValue ?: BigDecimal.ZERO }
                    .thenBy { it.name },
            )
            HoldingsSort.GAIN -> filtered.sortedWith(
                compareBy<HoldingRow> { it.gainPercent == null }
                    .thenByDescending { it.gainPercent ?: BigDecimal.ZERO }
                    .thenBy { it.name },
            )
            HoldingsSort.NAME -> filtered.sortedBy { it.name.lowercase() }
        }
    }
    val totalShown = shown.mapNotNull { it.marketValue }
        .fold(BigDecimal.ZERO, BigDecimal::add)
    val unknownShown = shown.count { it.marketValue == null }

    // Closed positions come from the same FIFO projection, in the
    // selected scope. They appear under the Closed filter and as a
    // section below open holdings in All; asset-class filters are
    // about what is held now, so they do not include closed rows.
    val closedAll = remember(data, scope) { state.closedPositions(data, scope) }
    val closedShown = remember(closedAll, data, query, filter) {
        if (filter != HoldingsFilter.ALL && filter != HoldingsFilter.CLOSED) {
            emptyList()
        } else {
            closedAll.mapNotNull { position ->
                val instrument = data.instrumentsById[position.key.instrumentId]
                val account = data.accountsById[position.key.accountId]
                val personId = position.key.personId ?: account?.personId
                val name = instrument?.name ?: "—"
                val personName = personId?.let { data.peopleById[it]?.displayName }
                val assetClass = instrument?.assetClass ?: AssetClass.OTHER
                val inQuery = query.isBlank() ||
                    name.contains(query, ignoreCase = true) ||
                    (personName?.contains(query, ignoreCase = true) == true) ||
                    (account?.label?.contains(query, ignoreCase = true) == true) ||
                    assetClass.label().contains(query, ignoreCase = true)
                if (!inQuery) {
                    null
                } else {
                    ClosedRowUi(
                        position = position,
                        name = name,
                        ownerText = listOfNotNull(personName, assetClass.label())
                            .joinToString(" · "),
                        maskedIdentifier = account?.identifierMasked,
                    )
                }
            }
        }
    }
    val realisedShown = closedShown.mapNotNull { it.position.realisedGain }
        .fold(BigDecimal.ZERO, BigDecimal::add)
    val realisedUnknownShown = closedShown.count { it.position.realisedGain == null }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(HfColors.Background),
    ) {
        ScreenHeader(
            title = "Holdings",
            trailing = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    QuietAction(
                        text = "Add",
                        icon = HfIcons.add,
                        contentDescription = "Add holding",
                        onClick = { showAddHolding = true },
                    )
                    HideAmountsButton(
                        hidden = amountsHidden,
                        onToggle = { state.toggleAmountsHidden() },
                    )
                }
            },
        )
        Hairline()

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .hfEntrance(),
            contentPadding = PaddingValues(top = HfSpace.Lg, bottom = HfSpace.Xxl),
        ) {
            item {
                ScopeChips(
                    modifier = Modifier.padding(bottom = HfSpace.Lg),
                    options = state.scopeOptions(data),
                    selectedId = scopeId,
                    onSelect = { state.selectScopeId(it) },
                )
            }
            item {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            start = HfShape.PageMargin,
                            end = HfShape.PageMargin,
                            bottom = HfSpace.Lg,
                        )
                        .heightIn(min = 52.dp)
                        .semantics { contentDescription = "Search holdings" },
                    placeholder = {
                        Text(
                            text = "Search holdings",
                            style = HfTextStyles.Body.copy(color = HfColors.MutedSlate),
                        )
                    },
                    leadingIcon = {
                        HfIcon(
                            icon = HfIcons.search,
                            contentDescription = null,
                            tint = HfColors.MutedSlate,
                        )
                    },
                    trailingIcon = if (query.isNotEmpty()) {
                        {
                            Box(
                                modifier = Modifier
                                    .size(HfShape.MinTouchTarget)
                                    .clip(RoundedCornerShape(HfShape.ControlRadius))
                                    .clickable(role = Role.Button) { query = "" }
                                    .semantics { contentDescription = "Clear search" },
                                contentAlignment = Alignment.Center,
                            ) {
                                HfIcon(
                                    icon = HfIcons.x,
                                    contentDescription = null,
                                    tint = HfColors.MutedSlate,
                                )
                            }
                        }
                    } else {
                        null
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(HfShape.ControlRadius),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = HfColors.Raised,
                        unfocusedContainerColor = HfColors.Raised,
                        focusedBorderColor = HfColors.Champagne,
                        unfocusedBorderColor = HfColors.Hairline,
                        focusedTextColor = HfColors.Ivory,
                        unfocusedTextColor = HfColors.Ivory,
                        cursorColor = HfColors.Champagne,
                    ),
                )
            }
            item {
                LazyRow(
                    modifier = Modifier.padding(bottom = HfSpace.Lg),
                    horizontalArrangement = Arrangement.spacedBy(HfSpace.Sm),
                    contentPadding = PaddingValues(horizontal = HfShape.PageMargin),
                ) {
                    items(HoldingsFilter.entries, key = { it.name }) { option ->
                        FilterChip(
                            label = option.label,
                            selected = option == filter,
                            contentDescription = "Filter: ${option.label}",
                            onSelect = { filter = option },
                        )
                    }
                    if (filter != HoldingsFilter.CLOSED) {
                        item(key = "sort-label") {
                            Box(
                                modifier = Modifier
                                    .heightIn(min = HfShape.MinTouchTarget)
                                    .padding(start = HfSpace.Sm),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "Sort",
                                    style = HfTextStyles.BodySmall.copy(
                                        color = HfColors.MutedSlate,
                                    ),
                                )
                            }
                        }
                        items(HoldingsSort.entries, key = { "sort-" + it.name }) { option ->
                            SortChip(
                                label = option.label,
                                selected = option == sort,
                                contentDescription = "Sort by ${option.label}",
                                onSelect = { sort = option },
                            )
                        }
                    }
                }
            }

            if (filter == HoldingsFilter.CLOSED) {
                if (closedShown.isNotEmpty()) {
                    item {
                        TotalStrip(
                            label = "Realised gain shown",
                            totalText = realisedShown
                                .signedMoneyText(hidden = amountsHidden),
                            totalSpoken = if (amountsHidden) {
                                "Realised gain shown hidden"
                            } else {
                                "Realised gain shown " +
                                    realisedShown.signedMoneyText()
                            },
                            countText = "${closedShown.size} closed " +
                                if (closedShown.size == 1) "position" else "positions",
                            metaText = buildString {
                                append("Fully sold, FIFO")
                                if (snapshot.isSample) append(" · Sample data")
                                if (realisedUnknownShown > 0) {
                                    append(
                                        " · $realisedUnknownShown with unknown " +
                                            "gain excluded",
                                    )
                                }
                            },
                        )
                    }
                }
            } else if (snapshot.holdings.isNotEmpty()) {
                item {
                    TotalStrip(
                        totalText = totalShown.moneyText(hidden = amountsHidden),
                        totalSpoken = if (amountsHidden) {
                            "Total shown hidden"
                        } else {
                            "Total shown ${totalShown.moneyText()}"
                        },
                        countText = if (shown.size == snapshot.holdings.size) {
                            "${shown.size} holdings"
                        } else {
                            "${shown.size} of ${snapshot.holdings.size} holdings"
                        },
                        metaText = buildString {
                            append("Prices as of ${snapshot.asOf.dateShortText()}")
                            if (snapshot.isSample) append(" · Sample data")
                            if (unknownShown > 0) {
                                append(" · $unknownShown with unknown value excluded")
                            }
                        },
                    )
                }
            }

            if (shown.isEmpty() && closedShown.isEmpty()) {
                item {
                    when {
                        !loaded -> LedgerLoadingState(
                            message = "Loading your ledger",
                        )
                        filter == HoldingsFilter.CLOSED -> EmptyState(
                            title = "No closed positions",
                            body = "Positions you sell in full will appear " +
                                "here with their realised gain.",
                            actionLabel = "Show all holdings",
                            onAction = { filter = HoldingsFilter.ALL },
                        )
                        snapshot.holdings.isEmpty() -> EmptyState(
                            title = "No holdings yet",
                            body = "Add one by hand, import a statement from " +
                                "the Inbox, or explore the sample data.",
                            actionLabel = "Add holding",
                            onAction = { showAddHolding = true },
                        )
                        else -> EmptyState(
                            title = "Nothing matches",
                            body = "No holdings match this search and filter. " +
                                "Try a different name, person or account.",
                            actionLabel = "Clear search and filters",
                            onAction = {
                                query = ""
                                filter = HoldingsFilter.ALL
                            },
                        )
                    }
                }
            }

            items(shown, key = { "${it.instrumentId}|${it.accountId}" }) { row ->
                HoldingLedgerRow(
                    row = row,
                    amountsHidden = amountsHidden,
                    onClick = { onHoldingClick(state.holdingId(row)) },
                )
            }

            if (closedShown.isNotEmpty()) {
                item {
                    Column(
                        modifier = Modifier.padding(
                            start = HfShape.PageMargin,
                            end = HfShape.PageMargin,
                            top = HfSpace.Xxl,
                            bottom = HfSpace.Sm,
                        ),
                    ) {
                        SectionTitle("Closed positions")
                        Spacer(Modifier.height(HfSpace.Xs))
                        Text(
                            text = "Fully sold. Realised gain uses FIFO; " +
                                "unknown gain shows as —, never ₹0.",
                            style = HfTextStyles.BodySmall.copy(
                                color = HfColors.MutedSlate,
                            ),
                        )
                    }
                }
                items(
                    closedShown,
                    key = {
                        "closed|${it.position.key.instrumentId}|" +
                            "${it.position.key.accountId}|${it.position.key.personId}"
                    },
                ) { row ->
                    ClosedLedgerRow(
                        row = row,
                        amountsHidden = amountsHidden,
                        onClick = {
                            onHoldingClick(
                                "${row.position.key.instrumentId}|" +
                                    "${row.position.key.accountId}",
                            )
                        },
                    )
                }
            }
        }
    }
    if (showAddHolding) {
        AddHoldingFormDialog(
            state = state,
            data = data,
            onDismiss = { showAddHolding = false },
            onSaved = { showAddHolding = false },
        )
    }
}

/** The one bright moment: total figure under a double ledger rule. */
@Composable
private fun TotalStrip(
    label: String = "Total shown",
    totalText: String,
    totalSpoken: String,
    countText: String,
    metaText: String,
) {
    Column(
        modifier = Modifier.padding(
            start = HfShape.PageMargin,
            end = HfShape.PageMargin,
            bottom = HfSpace.Sm,
        ),
    ) {
        Hairline()
        Spacer(Modifier.height(HfSpace.Xs))
        Hairline()
        Spacer(Modifier.height(HfSpace.Lg))
        // Top-aligned stacks: label and count share the first line
        // (same style), figure and meta start together below it.
        Row(verticalAlignment = Alignment.Top) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = HfTextStyles.BodySmall.copy(color = HfColors.MutedSlate),
                )
                Spacer(Modifier.height(HfSpace.Xs))
                Text(
                    text = totalText,
                    modifier = Modifier.semantics { contentDescription = totalSpoken },
                    style = HfTextStyles.FigureLarge.copy(color = HfColors.Ivory),
                )
            }
            Spacer(Modifier.width(HfSpace.Lg))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = countText,
                    style = HfTextStyles.BodySmall.copy(
                        color = HfColors.Secondary,
                        fontFeatureSettings = HfTabularFigures,
                    ),
                    textAlign = TextAlign.End,
                )
                Spacer(Modifier.height(HfSpace.Xs))
                Text(
                    text = metaText,
                    style = HfTextStyles.Caption.copy(color = HfColors.MutedSlate),
                    textAlign = TextAlign.End,
                )
            }
        }
    }
}

/** Pill filter chip; selection is the champagne fill, as in scope chips. */
@Composable
private fun FilterChip(
    label: String,
    selected: Boolean,
    contentDescription: String,
    onSelect: () -> Unit,
) {
    val shape = RoundedCornerShape(HfShape.PillRadius)
    Box(
        modifier = Modifier
            .heightIn(min = HfShape.MinTouchTarget)
            .clip(shape)
            .background(if (selected) HfColors.Champagne else HfColors.Raised)
            .border(
                width = 1.dp,
                color = if (selected) HfColors.Champagne else HfColors.Hairline,
                shape = shape,
            )
            .selectable(selected = selected, role = Role.Tab) { onSelect() }
            .semantics { this.contentDescription = contentDescription }
            .padding(horizontal = HfSpace.Lg, vertical = HfSpace.Md),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = HfTextStyles.Label.copy(
                color = if (selected) HfColors.OnChampagne else HfColors.Secondary,
                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            ),
        )
    }
}

/** Sort chip in the filter row: rectangular, distinct from filter pills. */
@Composable
private fun SortChip(
    label: String,
    selected: Boolean,
    contentDescription: String,
    onSelect: () -> Unit,
) {
    val shape = RoundedCornerShape(HfShape.SmallRadius)
    Box(
        modifier = Modifier
            .heightIn(min = HfShape.MinTouchTarget)
            .clip(shape)
            .background(if (selected) HfColors.Higher else HfColors.Background)
            .border(
                width = 1.dp,
                color = if (selected) HfColors.Champagne else HfColors.Hairline,
                shape = shape,
            )
            .selectable(selected = selected, role = Role.Tab) { onSelect() }
            .semantics { this.contentDescription = contentDescription }
            .padding(horizontal = HfSpace.Md, vertical = HfSpace.Md),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = HfTextStyles.Label.copy(
                color = if (selected) HfColors.Champagne else HfColors.Secondary,
                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            ),
        )
    }
}

/**
 * One ledger row: name and owner on the left, value and gain in a
 * right-aligned tabular column, hairline below. No card per row.
 */
@Composable
private fun HoldingLedgerRow(
    row: HoldingRow,
    amountsHidden: Boolean,
    onClick: () -> Unit,
) {
    val valueText = when {
        amountsHidden -> MASKED_AMOUNT
        row.marketValue == null -> UNKNOWN_VALUE
        else -> row.marketValue.moneyText()
    }
    val ownerText = listOfNotNull(row.personName, row.assetClass.label())
        .joinToString(" · ")
    val reasonText = if (row.isIncomplete) {
        val reasons = row.quality.reasons.joinToString(", ") { it.label() }
        if (reasons.isNotEmpty()) {
            "Incomplete — $reasons. Excluded from totals where unknown."
        } else {
            "Incomplete — some details are unknown."
        }
    } else {
        null
    }
    val spoken = buildString {
        append("${row.name}, $ownerText")
        row.maskedIdentifier?.let { append(", $it") }
        append(". ")
        append(if (amountsHidden) "Amount hidden. " else "Value $valueText. ")
        if (row.gainPercent != null && !amountsHidden) {
            append(
                if ((row.gainPercent?.signum() ?: 0) >= 0) {
                    "Gain ${row.gainPercent.percentPointsText()}. "
                } else {
                    "Loss ${row.gainPercent.percentPointsText()}. "
                },
            )
        }
        if (reasonText != null) append(reasonText)
    }
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = HfShape.MinTouchTarget)
                .clickable(role = Role.Button) { onClick() }
                .semantics(mergeDescendants = true) { contentDescription = spoken }
                .padding(horizontal = HfShape.PageMargin, vertical = HfSpace.Lg),
            verticalAlignment = Alignment.Top,
        ) {
            // 2dp offset: the 15sp title's baseline sits that much
            // higher than the 18sp figure's, so first lines meet.
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(top = 2.dp),
            ) {
                Text(
                    text = row.name,
                    style = HfTextStyles.CardTitle.copy(
                        color = HfColors.Ivory,
                        fontWeight = FontWeight.Medium,
                    ),
                )
                Spacer(Modifier.height(HfSpace.Xs))
                Text(
                    text = buildAnnotatedString {
                        append(ownerText)
                        if (row.maskedIdentifier != null) {
                            append(" · ")
                            withStyle(HfTextStyles.MonoCaption.toSpanStyle()) {
                                append(row.maskedIdentifier)
                            }
                        }
                    },
                    style = HfTextStyles.BodySmall.copy(color = HfColors.Secondary),
                )
                if (reasonText != null) {
                    Spacer(Modifier.height(HfSpace.Sm))
                    Text(
                        text = reasonText,
                        style = HfTextStyles.BodySmall.copy(color = HfColors.MutedSlate),
                    )
                }
            }
            Spacer(Modifier.width(HfSpace.Lg))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = valueText,
                    style = HfTextStyles.SectionTitle.copy(
                        color = HfColors.Ivory,
                        fontFeatureSettings = HfTabularFigures,
                    ),
                    textAlign = TextAlign.End,
                )
                Spacer(Modifier.height(HfSpace.Xs))
                if (row.gainPercent != null) {
                    DeltaText(
                        percent = row.gainPercent?.toDouble(),
                        hidden = amountsHidden,
                        fontSize = HfTextStyles.BodySmall.fontSize.value.toInt(),
                    )
                } else {
                    // Quiet status text, not a badge pill.
                    Text(
                        text = if (row.isIncomplete) "Incomplete" else "Complete",
                        style = HfTextStyles.BodySmall.copy(
                            color = if (row.isIncomplete) {
                                HfColors.LossRose
                            } else {
                                HfColors.MutedSlate
                            },
                        ),
                        textAlign = TextAlign.End,
                    )
                }
            }
        }
        Hairline(modifier = Modifier.padding(start = HfShape.PageMargin))
    }
}

/**
 * One closed-position ledger row: name and owner on the left, realised
 * gain (champagne ▲ / rose ▼, never green) in the right column.
 * Unknown gain is "—" with the reason in words, never ₹0.
 */
@Composable
private fun ClosedLedgerRow(
    row: ClosedRowUi,
    amountsHidden: Boolean,
    onClick: () -> Unit,
) {
    val position = row.position
    val gain = position.realisedGain
    val gainText = when {
        amountsHidden -> MASKED_AMOUNT
        gain == null -> UNKNOWN_VALUE
        gain.signum() >= 0 -> "▲ " + gain.signedMoneyText()
        else -> "▼ " + gain.signedMoneyText()
    }
    val metaText = buildString {
        append("Realised")
        if (!amountsHidden) {
            append(" · sold ${position.quantitySold.quantityText()}")
        }
        position.lastSellDate?.let { append(" · ${it.dateShortText()}") }
        if (gain == null) append(" · gain unknown")
    }
    val spoken = buildString {
        append("${row.name}, ${row.ownerText}")
        row.maskedIdentifier?.let { append(", $it") }
        append(". Closed position. ")
        append(
            when {
                amountsHidden -> "Amount hidden. "
                gain == null -> "Realised gain unknown. "
                gain.signum() >= 0 -> "Realised gain ${gain.signedMoneyText()}. "
                else -> "Realised loss ${gain.signedMoneyText()}. "
            },
        )
        if (!amountsHidden) {
            append("Sold ${position.quantitySold.quantityText()}. ")
        }
        position.lastSellDate?.let { append("Last sold ${it.dateShortText()}.") }
    }
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = HfShape.MinTouchTarget)
                .clickable(role = Role.Button) { onClick() }
                .semantics(mergeDescendants = true) { contentDescription = spoken }
                .padding(horizontal = HfShape.PageMargin, vertical = HfSpace.Lg),
            verticalAlignment = Alignment.Top,
        ) {
            // 2dp offset, as in HoldingLedgerRow: title and figure
            // first-line baselines meet despite the size difference.
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(top = 2.dp),
            ) {
                Text(
                    text = row.name,
                    style = HfTextStyles.CardTitle.copy(
                        color = HfColors.Ivory,
                        fontWeight = FontWeight.Medium,
                    ),
                )
                Spacer(Modifier.height(HfSpace.Xs))
                Text(
                    text = buildAnnotatedString {
                        append(row.ownerText)
                        if (row.maskedIdentifier != null) {
                            append(" · ")
                            withStyle(HfTextStyles.MonoCaption.toSpanStyle()) {
                                append(row.maskedIdentifier)
                            }
                        }
                    },
                    style = HfTextStyles.BodySmall.copy(color = HfColors.Secondary),
                )
            }
            Spacer(Modifier.width(HfSpace.Lg))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = gainText,
                    style = HfTextStyles.SectionTitle.copy(
                        color = when {
                            gain == null -> HfColors.MutedSlate
                            gain.signum() >= 0 -> HfColors.Champagne
                            else -> HfColors.LossRose
                        },
                        fontFeatureSettings = HfTabularFigures,
                    ),
                    textAlign = TextAlign.End,
                )
                Spacer(Modifier.height(HfSpace.Xs))
                Text(
                    text = metaText,
                    style = HfTextStyles.BodySmall.copy(color = HfColors.MutedSlate),
                    textAlign = TextAlign.End,
                )
            }
        }
        Hairline(modifier = Modifier.padding(start = HfShape.PageMargin))
    }
}
