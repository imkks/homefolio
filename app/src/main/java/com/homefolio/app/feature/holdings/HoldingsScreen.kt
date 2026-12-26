package com.homefolio.app.feature.holdings

import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.homefolio.app.data.model.HoldingRow
import com.homefolio.app.feature.manual.AddHoldingFormDialog
import com.homefolio.app.ui.components.DeltaText
import com.homefolio.app.ui.components.EmptyState
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.hfEntrance
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfFigureStyles
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.HfType
import com.homefolio.app.ui.components.HideAmountsButton
import com.homefolio.app.ui.components.LedgerLoadingState
import com.homefolio.app.ui.components.MASKED_AMOUNT
import com.homefolio.app.ui.components.ScopeChips
import com.homefolio.app.ui.components.ScreenHeader
import com.homefolio.app.ui.components.SectionTitle
import com.homefolio.app.ui.components.SecondaryButton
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
                HideAmountsButton(
                    hidden = amountsHidden,
                    onToggle = { state.toggleAmountsHidden() },
                )
            },
        )
        Hairline()

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .hfEntrance(),
            contentPadding = PaddingValues(top = 16.dp, bottom = 24.dp),
        ) {
            item {
                ScopeChips(
                    modifier = Modifier.padding(bottom = 16.dp),
                    options = state.scopeOptions(data),
                    selectedId = scopeId,
                    onSelect = { state.selectScopeId(it) },
                )
            }
            item {
                // Quiet chrome: the total figure below is the bright
                // moment, so adding a holding is a secondary action.
                SecondaryButton(
                    text = "Add holding",
                    onClick = { showAddHolding = true },
                    modifier = Modifier.padding(
                        start = HfShape.PageMargin,
                        end = HfShape.PageMargin,
                        bottom = 16.dp,
                    ),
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
                            bottom = 16.dp,
                        )
                        .heightIn(min = 52.dp)
                        .semantics { contentDescription = "Search holdings" },
                    placeholder = {
                        Text(
                            text = "Search holdings",
                            color = HfColors.MutedSlate,
                            fontFamily = HfType.Body,
                            fontSize = 16.sp,
                        )
                    },
                    leadingIcon = { SearchIcon() },
                    trailingIcon = if (query.isNotEmpty()) {
                        {
                            Box(
                                modifier = Modifier
                                    .size(HfShape.MinTouchTarget)
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable(role = Role.Button) { query = "" }
                                    .semantics { contentDescription = "Clear search" },
                                contentAlignment = Alignment.Center,
                            ) {
                                ClearIcon()
                            }
                        }
                    } else {
                        null
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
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
                    modifier = Modifier.padding(bottom = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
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
                }
            }
            if (filter != HoldingsFilter.CLOSED) item {
                SortSelector(
                    selected = sort,
                    onSelect = { sort = it },
                    modifier = Modifier.padding(
                        start = HfShape.PageMargin,
                        end = HfShape.PageMargin,
                        bottom = 16.dp,
                    ),
                )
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
                            top = 24.dp,
                            bottom = 8.dp,
                        ),
                    ) {
                        SectionTitle("Closed positions")
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Fully sold. Realised gain uses FIFO; " +
                                "unknown gain shows as —, never ₹0.",
                            color = HfColors.MutedSlate,
                            fontFamily = HfType.Body,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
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
            bottom = 8.dp,
        ),
    ) {
        Hairline()
        Spacer(Modifier.height(4.dp))
        Hairline()
        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    color = HfColors.MutedSlate,
                    fontFamily = HfType.Body,
                    fontSize = 14.sp,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = totalText,
                    modifier = Modifier.semantics { contentDescription = totalSpoken },
                    style = HfFigureStyles.Serif.copy(
                        color = HfColors.Ivory,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 32.sp,
                        lineHeight = 36.sp,
                    ),
                )
            }
            Spacer(Modifier.width(16.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = countText,
                    style = HfFigureStyles.Sans.copy(
                        color = HfColors.Secondary,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                    ),
                    textAlign = TextAlign.End,
                )
                Text(
                    text = metaText,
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

/** Pill filter chip; selection is the champagne fill, as in scope chips. */
@Composable
private fun FilterChip(
    label: String,
    selected: Boolean,
    contentDescription: String,
    onSelect: () -> Unit,
) {
    val shape = RoundedCornerShape(50)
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
            .padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (selected) HfColors.OnChampagne else HfColors.Secondary,
            fontFamily = HfType.Body,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            fontSize = 14.sp,
        )
    }
}

/** Sort as one segmented control, distinct in kind from filter pills. */
@Composable
private fun SortSelector(
    selected: HoldingsSort,
    onSelect: (HoldingsSort) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "Sort by",
            color = HfColors.MutedSlate,
            fontFamily = HfType.Body,
            fontSize = 14.sp,
        )
        Spacer(Modifier.width(12.dp))
        Row(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(12.dp))
                .border(1.dp, HfColors.Hairline, RoundedCornerShape(12.dp))
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            HoldingsSort.entries.forEach { option ->
                val isSelected = option == selected
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = HfShape.MinTouchTarget)
                        .clip(RoundedCornerShape(8.dp))
                        .background(
                            if (isSelected) HfColors.Higher else HfColors.Background,
                        )
                        .selectable(selected = isSelected, role = Role.Tab) {
                            onSelect(option)
                        }
                        .semantics { contentDescription = "Sort by ${option.label}" }
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = option.label,
                        color = if (isSelected) HfColors.Champagne else HfColors.Secondary,
                        fontFamily = HfType.Body,
                        fontWeight = if (isSelected) {
                            FontWeight.Medium
                        } else {
                            FontWeight.Normal
                        },
                        fontSize = 14.sp,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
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
                .padding(horizontal = HfShape.PageMargin, vertical = 16.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = row.name,
                    color = HfColors.Ivory,
                    fontFamily = HfType.Body,
                    fontWeight = FontWeight.Medium,
                    fontSize = 16.sp,
                    lineHeight = 20.sp,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = buildAnnotatedString {
                        append(ownerText)
                        if (row.maskedIdentifier != null) {
                            append(" · ")
                            withStyle(
                                SpanStyle(fontFamily = HfType.Mono, fontSize = 12.sp),
                            ) {
                                append(row.maskedIdentifier)
                            }
                        }
                    },
                    color = HfColors.Secondary,
                    fontFamily = HfType.Body,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                )
                if (reasonText != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = reasonText,
                        color = HfColors.MutedSlate,
                        fontFamily = HfType.Body,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                    )
                }
            }
            Spacer(Modifier.width(16.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = valueText,
                    style = HfFigureStyles.Serif.copy(
                        color = HfColors.Ivory,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 20.sp,
                        lineHeight = 24.sp,
                    ),
                    textAlign = TextAlign.End,
                )
                Spacer(Modifier.height(4.dp))
                if (row.gainPercent != null) {
                    DeltaText(
                        percent = row.gainPercent?.toDouble(),
                        hidden = amountsHidden,
                        fontSize = 14,
                    )
                } else {
                    // Quiet status text, not a badge pill.
                    Text(
                        text = if (row.isIncomplete) "Incomplete" else "Complete",
                        color = if (row.isIncomplete) {
                            HfColors.LossRose
                        } else {
                            HfColors.MutedSlate
                        },
                        fontFamily = HfType.Body,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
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
                .padding(horizontal = HfShape.PageMargin, vertical = 16.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = row.name,
                    color = HfColors.Ivory,
                    fontFamily = HfType.Body,
                    fontWeight = FontWeight.Medium,
                    fontSize = 16.sp,
                    lineHeight = 20.sp,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = buildAnnotatedString {
                        append(row.ownerText)
                        if (row.maskedIdentifier != null) {
                            append(" · ")
                            withStyle(
                                SpanStyle(fontFamily = HfType.Mono, fontSize = 12.sp),
                            ) {
                                append(row.maskedIdentifier)
                            }
                        }
                    },
                    color = HfColors.Secondary,
                    fontFamily = HfType.Body,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                )
            }
            Spacer(Modifier.width(16.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = gainText,
                    style = HfFigureStyles.Serif.copy(
                        color = when {
                            gain == null -> HfColors.MutedSlate
                            gain.signum() >= 0 -> HfColors.Champagne
                            else -> HfColors.LossRose
                        },
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 20.sp,
                        lineHeight = 24.sp,
                    ),
                    textAlign = TextAlign.End,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = metaText,
                    color = HfColors.MutedSlate,
                    fontFamily = HfType.Body,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    textAlign = TextAlign.End,
                )
            }
        }
        Hairline(modifier = Modifier.padding(start = HfShape.PageMargin))
    }
}

/** Thin-line search icon, 20dp at 1.5dp stroke, drawn locally. */
@Composable
private fun SearchIcon() {
    Canvas(modifier = Modifier.size(20.dp)) {
        val stroke = 1.5.dp.toPx()
        val radius = size.minDimension * 0.32f
        val center = Offset(size.width * 0.42f, size.height * 0.42f)
        drawCircle(
            color = HfColors.MutedSlate,
            radius = radius,
            center = center,
            style = Stroke(width = stroke),
        )
        drawLine(
            color = HfColors.MutedSlate,
            start = Offset(
                center.x + radius * 0.72f,
                center.y + radius * 0.72f,
            ),
            end = Offset(size.width * 0.88f, size.height * 0.88f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

/** Thin-line clear icon, same size and stroke as [SearchIcon]. */
@Composable
private fun ClearIcon() {
    Canvas(modifier = Modifier.size(20.dp)) {
        val stroke = 1.5.dp.toPx()
        val inset = size.minDimension * 0.28f
        drawLine(
            color = HfColors.MutedSlate,
            start = Offset(inset, inset),
            end = Offset(size.width - inset, size.height - inset),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = HfColors.MutedSlate,
            start = Offset(size.width - inset, inset),
            end = Offset(inset, size.height - inset),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}
