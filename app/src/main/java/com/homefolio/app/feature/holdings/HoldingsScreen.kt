package com.homefolio.app.feature.holdings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.homefolio.app.data.model.HoldingRow
import com.homefolio.app.feature.manual.AddHoldingFormDialog
import com.homefolio.app.ui.components.PrimaryButton
import com.homefolio.app.ui.components.DeltaText
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.HfType
import com.homefolio.app.ui.components.HideAmountsButton
import com.homefolio.app.ui.components.MASKED_AMOUNT
import com.homefolio.app.ui.components.QualityBadge
import com.homefolio.app.ui.components.QualityState
import com.homefolio.app.ui.components.ScopeChips
import com.homefolio.app.ui.components.ScreenHeader
import com.homefolio.app.ui.components.SectionCard
import com.homefolio.app.ui.components.UNKNOWN_VALUE
import com.homefolio.app.ui.state.HomefolioStateHolder
import com.homefolio.app.ui.state.dateShortText
import com.homefolio.app.ui.state.label
import com.homefolio.app.ui.state.moneyText
import com.homefolio.app.ui.state.percentPointsText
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
}

private enum class HoldingsSort(val label: String) {
    VALUE("Value"),
    GAIN("Gain %"),
    NAME("Name"),
}

/**
 * Holdings, wired to the shared scope snapshot. Search, asset-class
 * filter and sort all operate on the derived [HoldingRow]s; the footer
 * total is the sum of known market values shown (unknown excluded).
 */
@Composable
fun HoldingsScreen(
    state: HomefolioStateHolder,
    onHoldingClick: (String) -> Unit,
) {
    val data by state.data.collectAsState()
    val snapshot by state.snapshot.collectAsState()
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
            val inFilter = classes == null || row.assetClass in classes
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

        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                ScopeChips(
                    options = state.scopeOptions(data),
                    selectedId = scopeId,
                    onSelect = { state.selectScopeId(it) },
                )
            }
            item {
                PrimaryButton(
                    text = "Add holding",
                    onClick = { showAddHolding = true },
                    modifier = Modifier.padding(horizontal = HfShape.PageMargin),
                )
            }
            item {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = HfShape.PageMargin)
                        .heightIn(min = 56.dp)
                        .semantics { contentDescription = "Search holdings" },
                    placeholder = {
                        Text(
                            text = "Search holdings",
                            color = HfColors.MutedSlate,
                            fontFamily = HfType.Body,
                            fontSize = 15.sp,
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Filled.Search,
                            contentDescription = null,
                            tint = HfColors.MutedSlate,
                            modifier = Modifier.size(22.dp),
                        )
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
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
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(horizontal = HfShape.PageMargin),
                ) {
                    items(HoldingsFilter.entries, key = { it.name }) { option ->
                        Chip(
                            label = option.label,
                            selected = option == filter,
                            contentDescription = "Filter: ${option.label}",
                            onSelect = { filter = option },
                        )
                    }
                }
            }
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = HfShape.PageMargin),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "Sort",
                        color = HfColors.MutedSlate,
                        fontFamily = HfType.Body,
                        fontSize = 13.sp,
                    )
                    HoldingsSort.entries.forEach { option ->
                        Chip(
                            label = option.label,
                            selected = option == sort,
                            contentDescription = "Sort by ${option.label}",
                            onSelect = { sort = option },
                        )
                    }
                }
            }
            item {
                Text(
                    text = "Sorted by ${sort.label.lowercase()} · " +
                        "Prices as of ${snapshot.asOf.dateShortText()}" +
                        if (snapshot.isSample) " · Sample data" else "",
                    modifier = Modifier.padding(horizontal = HfShape.PageMargin),
                    color = HfColors.MutedSlate,
                    fontFamily = HfType.Body,
                    fontSize = 13.sp,
                )
            }

            if (shown.isEmpty()) {
                item {
                    SectionCard(modifier = Modifier.padding(horizontal = HfShape.PageMargin)) {
                        Text(
                            text = if (!loaded) {
                                "Loading your ledger…"
                            } else if (snapshot.holdings.isEmpty()) {
                                "No holdings yet. Add one with the button above, import " +
                                    "a statement from the Inbox, or explore the sample data."
                            } else {
                                "No holdings match. Try a different search or filter."
                            },
                            color = HfColors.Secondary,
                            fontFamily = HfType.Body,
                            fontSize = 15.sp,
                            lineHeight = 21.sp,
                        )
                    }
                }
            }

            items(shown, key = { "${it.instrumentId}|${it.accountId}" }) { row ->
                HoldingRowCard(
                    row = row,
                    amountsHidden = amountsHidden,
                    onClick = { onHoldingClick(state.holdingId(row)) },
                    modifier = Modifier.padding(horizontal = HfShape.PageMargin),
                )
            }

            item { Spacer(Modifier.height(4.dp)) }
        }

        Hairline()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = HfShape.PageMargin, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Total shown",
                    color = HfColors.Secondary,
                    fontFamily = HfType.Body,
                    fontSize = 15.sp,
                )
                if (unknownShown > 0) {
                    Text(
                        text = "$unknownShown with unknown value excluded",
                        color = HfColors.MutedSlate,
                        fontFamily = HfType.Body,
                        fontSize = 12.sp,
                    )
                }
            }
            Text(
                text = totalShown.moneyText(hidden = amountsHidden),
                modifier = Modifier.semantics {
                    contentDescription = if (amountsHidden) {
                        "Total shown hidden"
                    } else {
                        "Total shown ${totalShown.moneyText()}"
                    }
                },
                color = HfColors.Ivory,
                fontFamily = HfType.Display,
                fontWeight = FontWeight.SemiBold,
                fontSize = 20.sp,
                textAlign = TextAlign.End,
            )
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

@Composable
private fun Chip(
    label: String,
    selected: Boolean,
    contentDescription: String,
    onSelect: () -> Unit,
) {
    val shape = RoundedCornerShape(50)
    Text(
        text = label,
        modifier = Modifier
            .heightIn(min = HfShape.MinTouchTarget)
            .clip(shape)
            .background(HfColors.Raised)
            .border(
                width = 1.dp,
                color = if (selected) HfColors.Champagne else HfColors.Hairline,
                shape = shape,
            )
            .selectable(selected = selected, role = Role.Tab) { onSelect() }
            .semantics { this.contentDescription = contentDescription }
            .padding(horizontal = 18.dp, vertical = 13.dp),
        color = if (selected) HfColors.Champagne else HfColors.Secondary,
        fontFamily = HfType.Body,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        fontSize = 14.sp,
    )
}

@Composable
private fun HoldingRowCard(
    row: HoldingRow,
    amountsHidden: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val valueText = when {
        amountsHidden -> MASKED_AMOUNT
        row.marketValue == null -> UNKNOWN_VALUE
        else -> row.marketValue.moneyText()
    }
    val ownerText = listOfNotNull(
        row.personName,
        row.assetClass.label(),
        row.maskedIdentifier,
    ).joinToString(" · ")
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
        append("${row.name}, $ownerText. ")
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
    SectionCard(
        modifier = modifier,
        onClick = onClick,
        contentDescription = spoken,
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = row.name,
                    color = HfColors.Ivory,
                    fontFamily = HfType.Body,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 17.sp,
                    lineHeight = 22.sp,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = ownerText,
                    color = HfColors.Secondary,
                    fontFamily = HfType.Body,
                    fontSize = 13.sp,
                )
                if (reasonText != null) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = reasonText,
                        color = HfColors.MutedSlate,
                        fontFamily = HfType.Body,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                    )
                }
            }
            Spacer(Modifier.width(16.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = valueText,
                    color = HfColors.Ivory,
                    fontFamily = HfType.Display,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 17.sp,
                    textAlign = TextAlign.End,
                )
                Spacer(Modifier.height(4.dp))
                if (row.gainPercent != null) {
                    DeltaText(
                        percent = row.gainPercent?.toDouble(),
                        hidden = amountsHidden,
                        fontSize = 13,
                    )
                } else {
                    QualityBadge(
                        state = if (row.isIncomplete) {
                            QualityState.Incomplete
                        } else {
                            QualityState.Complete
                        },
                    )
                }
            }
        }
    }
}
