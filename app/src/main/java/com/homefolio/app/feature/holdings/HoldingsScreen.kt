package com.homefolio.app.feature.holdings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.homefolio.app.data.model.HoldingRow
import com.homefolio.app.data.model.knownMoneyTotal
import com.homefolio.app.feature.manual.AddHoldingFormDialog
import com.homefolio.app.feature.manual.TransactionFormDialog
import com.homefolio.app.feature.scope.FundSelection
import com.homefolio.app.feature.summary.rememberFittedTextStyle
import com.homefolio.app.ui.components.DeltaText
import com.homefolio.app.ui.components.EmptyState
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HfDialog
import com.homefolio.app.ui.components.hfEntrance
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.FitText
import com.homefolio.app.ui.components.hfFieldColors
import com.homefolio.app.ui.components.HfChip
import com.homefolio.app.ui.components.HfIcon
import com.homefolio.app.ui.components.HfIcons
import com.homefolio.app.ui.components.HfSpace
import com.homefolio.app.ui.components.HfTextStyles
import com.homefolio.app.ui.components.QuietAction
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.LedgerLoadingState
import com.homefolio.app.ui.components.MASKED_AMOUNT
import com.homefolio.app.ui.components.AssetBucket
import com.homefolio.app.ui.components.SectionTitle
import com.homefolio.app.ui.components.UNKNOWN_VALUE
import com.homefolio.app.ui.state.HomefolioStateHolder
import com.homefolio.app.ui.state.dateShortText
import com.homefolio.app.ui.state.label
import com.homefolio.app.ui.state.moneyText
import com.homefolio.app.ui.state.percentPointsText
import com.homefolio.app.ui.state.quantityText
import com.homefolio.app.ui.state.shareText
import com.homefolio.app.ui.state.signedMoneyText
import com.homefolio.ledger.ClosedPosition
import com.homefolio.ledger.HoldingsProjector
import com.homefolio.model.AssetClass
import com.homefolio.model.Buy
import com.homefolio.model.DataQuality
import com.homefolio.model.Dividend
import com.homefolio.model.Fee
import com.homefolio.model.Interest
import com.homefolio.model.OpeningLot
import com.homefolio.model.Reversal
import com.homefolio.model.Sell
import java.math.BigDecimal
import java.util.UUID

/**
 * Asset-class filtering is the shell bucket's job (All · MFs ·
 * Stocks · ETFs · NPS · Fixed/Gold); a second local asset filter
 * only produced contradictory empty lists. Locally only the
 * open/fully-sold distinction remains.
 */
private enum class HoldingsFilter(val label: String) {
    ALL("All holdings"),
    CLOSED("Fully sold"),
}

/** Closed position with its display names resolved from portfolio data. */
private data class ClosedRowUi(
    val position: ClosedPosition,
    val name: String,
    val ownerText: String,
    val maskedIdentifier: String?,
)

/**
 * Web phone "Sort holdings by" (§5.2): default order, then each
 * numeric column high-to-low and low-to-high. Unknown values sort
 * last in both directions — unknown is never treated as zero.
 */
private enum class HoldingsSort(val label: String) {
    DEFAULT("Default order"),
    WEIGHT_DESC("Weight (high to low)"),
    WEIGHT_ASC("Weight (low to high)"),
    UNITS_DESC("Units (high to low)"),
    UNITS_ASC("Units (low to high)"),
    AVG_COST_DESC("Avg cost (high to low)"),
    AVG_COST_ASC("Avg cost (low to high)"),
    PRICE_DESC("Price/NAV (high to low)"),
    PRICE_ASC("Price/NAV (low to high)"),
    INVESTED_DESC("Invested (high to low)"),
    INVESTED_ASC("Invested (low to high)"),
    VALUE_DESC("Market value (high to low)"),
    VALUE_ASC("Market value (low to high)"),
    PNL_DESC("Unrealized P&L (high to low)"),
    PNL_ASC("Unrealized P&L (low to high)"),
    NAME("Name"),
}

private fun sortHoldings(
    rows: List<HoldingRow>,
    sort: HoldingsSort,
): List<HoldingRow> {
    fun byValue(
        descending: Boolean,
        value: (HoldingRow) -> BigDecimal?,
    ): List<HoldingRow> = rows.sortedWith(
        compareBy<HoldingRow> { value(it) == null }
            .thenComparator { a, b ->
                val av = value(a)
                val bv = value(b)
                when {
                    av == null && bv == null -> a.name.compareTo(b.name)
                    av == null -> 1
                    bv == null -> -1
                    descending -> bv.compareTo(av)
                    else -> av.compareTo(bv)
                }
            }
            .thenBy { it.name.lowercase() },
    )
    return when (sort) {
        HoldingsSort.DEFAULT -> rows
        HoldingsSort.WEIGHT_DESC -> byValue(true) { it.marketValue }
        HoldingsSort.WEIGHT_ASC -> byValue(false) { it.marketValue }
        HoldingsSort.UNITS_DESC -> byValue(true) { it.quantity }
        HoldingsSort.UNITS_ASC -> byValue(false) { it.quantity }
        HoldingsSort.AVG_COST_DESC -> byValue(true) { it.avgCost }
        HoldingsSort.AVG_COST_ASC -> byValue(false) { it.avgCost }
        HoldingsSort.PRICE_DESC -> byValue(true) { it.currentPrice }
        HoldingsSort.PRICE_ASC -> byValue(false) { it.currentPrice }
        HoldingsSort.INVESTED_DESC -> byValue(true) { it.invested }
        HoldingsSort.INVESTED_ASC -> byValue(false) { it.invested }
        HoldingsSort.VALUE_DESC -> byValue(true) { it.marketValue }
        HoldingsSort.VALUE_ASC -> byValue(false) { it.marketValue }
        HoldingsSort.PNL_DESC -> byValue(true) { it.gain }
        HoldingsSort.PNL_ASC -> byValue(false) { it.gain }
        HoldingsSort.NAME -> rows.sortedBy { it.name.lowercase() }
    }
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
    bucket: AssetBucket = AssetBucket.All,
    onBucket: (AssetBucket) -> Unit = {},
    onHoldingClick: (String) -> Unit,
) {
    val data by state.data.collectAsState()
    val snapshot by state.snapshot.collectAsState()
    val scope by state.scope.collectAsState()
    val amountsHidden by state.amountsHidden.collectAsState()
    val loaded by state.loaded.collectAsState()
    var showAddHolding by remember { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var filterName by rememberSaveable { mutableStateOf(HoldingsFilter.ALL.name) }
    val filter = HoldingsFilter.entries.firstOrNull { it.name == filterName }
        ?: HoldingsFilter.ALL
    var sortName by rememberSaveable { mutableStateOf(HoldingsSort.DEFAULT.name) }
    val sort = HoldingsSort.entries.firstOrNull { it.name == sortName }
        ?: HoldingsSort.DEFAULT
    var tabName by rememberSaveable { mutableStateOf(HoldingsTab.POSITIONS.name) }
    val tab = HoldingsTab.entries.firstOrNull { it.name == tabName }
        ?: HoldingsTab.POSITIONS
    var showFilterName by rememberSaveable {
        mutableStateOf(PositionsShowFilter.ALL.name)
    }
    val showFilter = PositionsShowFilter.entries
        .firstOrNull { it.name == showFilterName } ?: PositionsShowFilter.ALL
    var eventsFilterName by rememberSaveable {
        mutableStateOf(EventsShowFilter.ALL.name)
    }
    val eventsFilter = EventsShowFilter.entries
        .firstOrNull { it.name == eventsFilterName } ?: EventsShowFilter.ALL
    // Choose-fund filter: one mutual fund in the current PAN
    // scope + bucket, or "" for All funds. Resolved against the
    // scope's own funds below, so switching PAN can never leave
    // another PAN's fund filtering this list to empty.
    var selectedFundIdText by rememberSaveable { mutableStateOf("") }
    var selectedEventIds by remember { mutableStateOf<Set<UUID>>(emptySet()) }
    var editingEvent by remember { mutableStateOf<LedgerEventUi?>(null) }
    var duplicatingEvent by remember { mutableStateOf<LedgerEventUi?>(null) }
    var deletingEvents by remember { mutableStateOf<List<LedgerEventUi>>(emptyList()) }
    val context = LocalContext.current
    val searchFocus = remember { FocusRequester() }

    // Shell bucket scopes every tab (positions, lots, events,
    // closed) so the strip above can never contradict the rows.
    val bucketHoldings = remember(snapshot, bucket) {
        snapshot.holdings.filter { bucket.includes(it.assetClass, it.name) }
    }
    // Fund chooser options come from the scoped snapshot itself:
    // only funds this PAN (or Family) actually holds in this
    // bucket can be chosen.
    val fundOptions = remember(bucketHoldings) {
        FundSelection.options(bucketHoldings)
    }
    val selectedFundId = FundSelection.resolved(
        selectedFundIdText.takeIf { it.isNotEmpty() }?.let {
            runCatching { UUID.fromString(it) }.getOrNull()
        },
        fundOptions,
    )
    LaunchedEffect(selectedFundId, fundOptions, bucket, loaded) {
        // Only clear once loaded, in a bucket that can contain
        // funds: switching to Stocks and back must not lose the
        // fund choice, while switching PAN (fund not held there)
        // must.
        if (loaded && selectedFundId == null &&
            selectedFundIdText.isNotEmpty() &&
            (bucket == AssetBucket.All || bucket == AssetBucket.MutualFunds)
        ) {
            selectedFundIdText = ""
        }
    }
    val fundHoldings = remember(bucketHoldings, selectedFundId) {
        FundSelection.filter(bucketHoldings, selectedFundId)
    }
    // A selection made under one PAN/bucket/fund must never act
    // under another.
    LaunchedEffect(scope, bucket, selectedFundId) {
        selectedEventIds = emptySet()
    }
    val shown = remember(fundHoldings, query, filter, sort, showFilter) {
        val filtered = fundHoldings.filter { row ->
            val inFilter = filter != HoldingsFilter.CLOSED
            // Web "Show holdings" (§5.2). Regular-plan detection is
            // the same scheme-name rule core:feeds LookThrough uses;
            // HoldingRow carries no AMFI plan field.
            val inShowFilter = when (showFilter) {
                PositionsShowFilter.ALL -> true
                PositionsShowFilter.IN_PROFIT ->
                    (row.gain?.signum() ?: 0) > 0
                PositionsShowFilter.IN_LOSS ->
                    (row.gain?.signum() ?: 0) < 0
                PositionsShowFilter.REGULAR_PLANS ->
                    row.assetClass == AssetClass.MUTUAL_FUND &&
                        Regex("\\bregular\\b", RegexOption.IGNORE_CASE)
                            .containsMatchIn(row.name)
            }
            val inQuery = query.isBlank() ||
                row.name.contains(query, ignoreCase = true) ||
                (row.personName?.contains(query, ignoreCase = true) == true) ||
                (row.accountLabel?.contains(query, ignoreCase = true) == true) ||
                row.assetClass.label().contains(query, ignoreCase = true)
            inFilter && inShowFilter && inQuery
        }
        sortHoldings(filtered, sort)
    }
    // Null (rendered —) when every shown holding is unpriced:
    // an all-unknown total is unknown, never ₹0.
    val totalShown = knownMoneyTotal(shown.map { it.marketValue })
    val unknownShown = shown.count { it.marketValue == null }

    // Closed positions come from the same FIFO projection, in the
    // selected scope. They appear under the Closed filter and as a
    // section below open holdings in All; asset-class filters are
    // about what is held now, so they do not include closed rows.
    // FIFO projection over the whole ledger is CPU work: it
    // ran twice on Main per data change (closed + lots tabs).
    // Build both on Default; sections fill in when ready
    // instead of freezing the first frame after an import.
    var projectionState by remember {
        mutableStateOf<
            Pair<List<ClosedPosition>, com.homefolio.ledger.ProjectionResult?>,
        >(emptyList<ClosedPosition>() to null)
    }
    LaunchedEffect(data, scope) {
        projectionState = emptyList<ClosedPosition>() to null
        projectionState = kotlinx.coroutines.withContext(
            kotlinx.coroutines.Dispatchers.Default,
        ) {
            val built = HoldingsProjector.project(
                data.events,
                asOf = state.effectiveAsOf(data.isSample),
                scope = scope,
                context = data.projectionContext(),
            )
            built.closedPositions to built
        }
    }
    val closedAll = projectionState.first
    val closedShown = remember(closedAll, data, query, bucket, selectedFundId) {
        run {
            closedAll.mapNotNull { position ->
                val instrument = data.instrumentsById[position.key.instrumentId]
                val account = data.accountsById[position.key.accountId]
                val personId = position.key.personId ?: account?.personId
                val name = instrument?.name ?: "—"
                val personName = personId?.let { data.peopleById[it]?.displayName }
                val assetClass = instrument?.assetClass ?: AssetClass.OTHER
                if (!bucket.includes(assetClass, name)) return@mapNotNull null
                if (selectedFundId != null &&
                    position.key.instrumentId != selectedFundId
                ) {
                    return@mapNotNull null
                }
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
    val realisedShown = knownMoneyTotal(
        closedShown.map { it.position.realisedGain },
    )
    val realisedUnknownShown = closedShown.count { it.position.realisedGain == null }

    // Open lots + ledger events tabs (§5.3–5.4) read the same FIFO
    // projection and scope as Positions, so the three tabs can
    // never disagree about what is held.
    val projection = projectionState.second
    val lotsAll = remember(data, projection, bucket, selectedFundId) {
        openLotRows(
            data,
            projection?.holdings.orEmpty().flatMap { it.lots },
        )
            .filter { bucket.includes(it.assetClass, it.instrumentName) }
            .filter {
                selectedFundId == null ||
                    it.lot.key.instrumentId == selectedFundId
            }
    }
    val lotsShown = remember(lotsAll, query) {
        if (query.isBlank()) {
            lotsAll
        } else {
            lotsAll.filter { row ->
                row.instrumentName.contains(query, ignoreCase = true) ||
                    (row.personName?.contains(query, ignoreCase = true) == true) ||
                    (row.accountLabel?.contains(query, ignoreCase = true) == true) ||
                    row.assetClass.label().contains(query, ignoreCase = true)
            }
        }
    }
    // Sorting/mapping the whole ledger for the events tab:
    // CPU, off Main; the tab fills in when ready.
    var eventsAll by remember {
        mutableStateOf<List<LedgerEventUi>>(emptyList())
    }
    LaunchedEffect(data, scope, bucket, selectedFundId) {
        eventsAll = emptyList()
        eventsAll = kotlinx.coroutines.withContext(
            kotlinx.coroutines.Dispatchers.Default,
        ) {
            val reversedIds = data.events.filterIsInstance<Reversal>()
                .map { it.reversesEventId }.toSet()
            val context = data.projectionContext()
            val scoped = data.events.filter { event ->
                event !is Reversal && event.id !in reversedIds &&
                    scope.includes(context.effectivePersonId(event))
            }.sortedWith(
                compareByDescending<com.homefolio.model.LedgerEvent> {
                    it.meta.businessDate
                }.thenByDescending { it.meta.recordedAt },
            )
            ledgerEventRows(data, scoped)
                .filter { bucket.includes(it.assetClass, it.instrumentName) }
                .filter {
                    selectedFundId == null ||
                        it.event.meta.instrumentId == selectedFundId
                }
        }
    }
    val eventsShown = remember(eventsAll, query, eventsFilter) {
        eventsAll.filter { row ->
            eventsFilterMatches(eventsFilter, row) &&
                (query.isBlank() ||
                    row.instrumentName.contains(query, ignoreCase = true) ||
                    row.typeLabel.contains(query, ignoreCase = true) ||
                    row.sourceLabel.contains(query, ignoreCase = true) ||
                    (row.personName?.contains(query, ignoreCase = true) == true) ||
                    (row.accountLabel?.contains(query, ignoreCase = true) == true) ||
                    row.assetClass.label().contains(query, ignoreCase = true))
        }
    }
    // Weight denominator: known market value in scope (unknown excluded,
    // disclosed in the summary strip, never counted as zero).
    val scopeKnownValue = knownMoneyTotal(bucketHoldings.map { it.marketValue })

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(HfColors.Background)
            // Web '/' focuses the active ledger filter. Ancestor
            // onKeyEvent runs after the focused field, so typing
            // '/' inside a field never steals focus.
            .onKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown &&
                    event.key == Key.Slash &&
                    !event.isShiftPressed &&
                    !event.isCtrlPressed &&
                    !event.isMetaPressed &&
                    !event.isAltPressed
                ) {
                    runCatching { searchFocus.requestFocus() }
                    true
                } else {
                    false
                }
            },
    ) {
        // No screen header / ScopeChips: the shell top bar already
        // carries PAN scope, bucket and the privacy eye.
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .hfEntrance(),
            contentPadding = PaddingValues(top = HfSpace.Lg, bottom = HfSpace.Xl),
        ) {
            item {
                HoldingsTabStrip(
                    selected = tab,
                    positionsCount = fundHoldings.size,
                    lotsCount = lotsAll.size,
                    eventsCount = eventsAll.size,
                    onSelect = { tabName = it.name },
                )
            }
            item {
                // Web header actions (§5.1). Import CAS / Excel lives
                // in the Inbox (this screen has no navigation callback
                // to it); the full ledger archive is the encrypted
                // backup in Settings, not a second export format here.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = HfShape.PageMargin),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    QuietAction(
                        text = "Add transaction / asset",
                        icon = HfIcons.add,
                        contentDescription = "Add transaction or asset",
                        onClick = { showAddHolding = true },
                    )
                    Spacer(Modifier.width(HfSpace.Md))
                    QuietAction(
                        text = "Export CSV",
                        contentDescription = "Export ledger events as CSV",
                        onClick = {
                            shareText(
                                context,
                                "Homefolio ledger" +
                                    if (snapshot.isSample) " sample" else "",
                                // Web export is PAN-scoped: never
                                // export another PAN's events from
                                // a person scope.
                                state.ledgerCsv(data, scope),
                            )
                        },
                    )
                }
            }
            item {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(searchFocus)
                        .padding(
                            start = HfShape.PageMargin,
                            end = HfShape.PageMargin,
                            bottom = HfSpace.Sm,
                        )
                        .heightIn(min = 56.dp)
                        .semantics {
                            contentDescription = when (tab) {
                                HoldingsTab.POSITIONS -> "Search holdings"
                                HoldingsTab.LOTS -> "Search open lots"
                                HoldingsTab.EVENTS -> "Search ledger events"
                            }
                        },
                    placeholder = {
                        Text(
                            text = when (tab) {
                                HoldingsTab.POSITIONS -> "Search holdings"
                                HoldingsTab.LOTS -> "Search open lots"
                                HoldingsTab.EVENTS ->
                                    "Filter ledger events…"
                            },
                            style = HfTextStyles.Input.copy(color = HfColors.MutedSlate),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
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
                    textStyle = HfTextStyles.Input.copy(color = HfColors.Ivory),
                    shape = RoundedCornerShape(HfShape.ControlRadius),
                    colors = hfFieldColors(),
                )
            }
            if (fundOptions.isNotEmpty()) {
                item(key = "fund-chooser") {
                    FundChooser(
                        options = fundOptions,
                        selectedFundId = selectedFundId,
                        onSelect = { fundId ->
                            selectedFundIdText = fundId?.toString() ?: ""
                        },
                    )
                }
            }
            if (tab == HoldingsTab.POSITIONS) {
            item {
                ShowFilterStrip(
                    label = "Show holdings",
                    options = PositionsShowFilter.entries.map {
                        it.label to (it == showFilter)
                    },
                    onSelect = {
                        showFilterName = PositionsShowFilter.entries[it].name
                    },
                )
            }
            item {
                LazyRow(
                    modifier = Modifier.padding(bottom = HfSpace.Md),
                    horizontalArrangement = Arrangement.spacedBy(HfSpace.Sm),
                    contentPadding = PaddingValues(horizontal = HfShape.PageMargin),
                ) {
                    items(HoldingsFilter.entries, key = { it.name }) { option ->
                        HfChip(
                            label = option.label,
                            selected = option == filter,
                            contentDescription = "Filter: ${option.label}",
                            onClick = { filterName = option.name },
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
                                    text = "Sort holdings by",
                                    style = HfTextStyles.BodySmall.copy(
                                        color = HfColors.MutedSlate,
                                    ),
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                        items(HoldingsSort.entries, key = { "sort-" + it.name }) { option ->
                            HfChip(
                                label = option.label,
                                selected = option == sort,
                                contentDescription = "Sort holdings by ${option.label}",
                                onClick = { sortName = option.name },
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
                            countText = "${closedShown.size} fully sold " +
                                if (closedShown.size == 1) "holding" else "holdings",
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
            } else if (fundHoldings.isNotEmpty()) {
                item {
                    TotalStrip(
                        totalText = totalShown.moneyText(hidden = amountsHidden),
                        totalSpoken = if (amountsHidden) {
                            "Total shown hidden"
                        } else {
                            "Total shown ${totalShown.moneyText()}"
                        },
                        countText = if (shown.size == fundHoldings.size) {
                            "${shown.size} holdings"
                        } else {
                            "${shown.size} of ${fundHoldings.size} holdings"
                        },
                        metaText = buildString {
                            append(
                                "Invested " + knownMoneyTotal(
                                    shown.map { it.invested },
                                ).moneyText(hidden = amountsHidden),
                            )
                            append(
                                " · Unrealized P&L " + knownMoneyTotal(
                                    shown.map { it.gain },
                                ).signedMoneyText(hidden = amountsHidden),
                            )
                            append(" · ")
                            append(
                                state.pricesAsOf(data)?.let {
                                    "Latest price: ${it.dateShortText()}"
                                } ?: "No prices stored yet",
                            )
                            if (snapshot.isSample) append(" · Sample data")
                            if (unknownShown > 0) {
                                append(
                                    " · partial total: $unknownShown with " +
                                        "unknown value excluded",
                                )
                            }
                            val unknownCostShown =
                                shown.count { it.invested == null || it.gain == null }
                            if (unknownCostShown > 0) {
                                append(
                                    " · invested/P&L partial: " +
                                        "$unknownCostShown with unknown " +
                                        "cost excluded",
                                )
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
                            title = "No fully sold holdings",
                            body = "Holdings you sell in full will appear " +
                                "here with their realised gain.",
                            actionLabel = "Show all holdings",
                            onAction = { filterName = HoldingsFilter.ALL.name },
                        )
                        bucket != AssetBucket.All &&
                            bucketHoldings.isEmpty() &&
                            snapshot.holdings.isNotEmpty() -> EmptyState(
                            title = "No ${bucket.emptyLabel} in this view yet",
                            body = "Nothing here is counted as ₹0 — " +
                                "this bucket is simply empty for the " +
                                "selected scope.",
                            actionLabel = "Show all buckets",
                            onAction = { onBucket(AssetBucket.All) },
                        )
                        snapshot.holdings.isEmpty() -> EmptyState(
                            title = "No holdings yet",
                            body = "Add one by hand, import a statement from " +
                                "the Inbox, or explore the sample data.",
                            actionLabel = "Add holding",
                            onAction = { showAddHolding = true },
                        )
                        else -> EmptyState(
                            title = "No holdings match this filter",
                            body = "Try a different name, person or account.",
                            actionLabel = "Clear search and filters",
                            onAction = {
                                query = ""
                                selectedFundIdText = ""
                                filterName = HoldingsFilter.ALL.name
                                showFilterName = PositionsShowFilter.ALL.name
                            },
                        )
                    }
                }
            }

            if ((bucket == AssetBucket.All || bucket == AssetBucket.Nps) &&
                selectedFundId == null &&
                filter != HoldingsFilter.CLOSED &&
                snapshot.accountRows.any {
                    it.assetClass == AssetClass.NPS
                }
            ) {
                item(key = "nps-panel") {
                    NpsPanel(
                        state = state,
                        data = data,
                        snapshot = snapshot,
                        scope = scope,
                        amountsHidden = amountsHidden,
                        onHoldingClick = onHoldingClick,
                        modifier = Modifier.padding(bottom = HfSpace.Md),
                    )
                }
            }

            items(shown, key = { "${it.instrumentId}|${it.accountId}" }) { row ->
                val instrument = data.instrumentsById[row.instrumentId]
                HoldingLedgerRow(
                    row = row,
                    amountsHidden = amountsHidden,
                    identifierText = instrument?.isin ?: instrument?.symbol
                        ?: instrument?.schemeCode,
                    weightFraction = if (
                        row.marketValue != null && scopeKnownValue != null &&
                        scopeKnownValue.signum() > 0
                    ) {
                        (row.marketValue.toDouble() /
                            scopeKnownValue.toDouble()).toFloat()
                            .coerceIn(0f, 1f)
                    } else {
                        null
                    },
                    onClick = { onHoldingClick(state.holdingId(row)) },
                )
            }

            if (closedShown.isNotEmpty()) {
                item {
                    Column(
                        modifier = Modifier.padding(
                            start = HfShape.PageMargin,
                            end = HfShape.PageMargin,
                            top = HfSpace.SectionGap,
                        ),
                    ) {
                        SectionTitle("Fully sold holdings")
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
            if ((bucket == AssetBucket.All || bucket == AssetBucket.Nps) &&
                selectedFundId == null &&
                filter != HoldingsFilter.CLOSED &&
                snapshot.accountRows.none {
                    it.assetClass == AssetClass.NPS
                }
            ) {
                item(key = "nps-panel") {
                    NpsPanel(
                        state = state,
                        data = data,
                        snapshot = snapshot,
                        scope = scope,
                        amountsHidden = amountsHidden,
                        onHoldingClick = onHoldingClick,
                        modifier = Modifier.padding(top = HfSpace.Md),
                    )
                }
            }
            } else if (tab == HoldingsTab.LOTS) {
                openLotsItems(
                    rows = lotsShown,
                    totalCount = lotsAll.size,
                    amountsHidden = amountsHidden,
                    asOf = state.effectiveAsOf(data.isSample),
                    onLotClick = { lotRow ->
                        onHoldingClick(
                            "${lotRow.lot.key.instrumentId}|" +
                                "${lotRow.lot.key.accountId}",
                        )
                    },
                    onClearSearch = { query = "" },
                )
            } else {
                ledgerEventsItems(
                    rows = eventsShown,
                    totalCount = eventsAll.size,
                    amountsHidden = amountsHidden,
                    filter = eventsFilter,
                    onFilterChange = { eventsFilterName = it.name },
                    selectedIds = selectedEventIds,
                    onToggleSelected = { id ->
                        selectedEventIds = if (id in selectedEventIds) {
                            selectedEventIds - id
                        } else {
                            selectedEventIds + id
                        }
                    },
                    onSelectAllFiltered = {
                        selectedEventIds = eventsShown.map { it.event.id }.toSet()
                    },
                    onClearSelection = { selectedEventIds = emptySet() },
                    onBulkDelete = {
                        deletingEvents = eventsShown.filter {
                            it.event.id in selectedEventIds
                        }
                    },
                    onEdit = { editingEvent = it },
                    onDuplicate = { duplicatingEvent = it },
                    onDelete = { deletingEvents = listOf(it) },
                    onClearSearch = {
                        query = ""
                        eventsFilterName = EventsShowFilter.ALL.name
                    },
                )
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

    // Ledger-event edit / duplicate (§5.4): same form and append-only
    // correction path as holding detail. The row handed to the state
    // holder is the event's own account row when held, else a
    // synthesised row for a fully-sold instrument.
    fun rowForEvent(row: LedgerEventUi): HoldingRow =
        snapshot.accountRows.firstOrNull {
            it.instrumentId == row.event.meta.instrumentId &&
                it.accountId == row.event.meta.accountId
        } ?: HoldingRow(
            instrumentId = row.event.meta.instrumentId,
            accountId = row.event.meta.accountId,
            personId = row.event.meta.personId,
            name = row.instrumentName,
            assetClass = row.assetClass,
            accountLabel = row.accountLabel,
            personName = row.personName,
            maskedIdentifier = null,
            quantity = BigDecimal.ZERO,
            avgCost = null,
            invested = null,
            currentPrice = null,
            marketValue = null,
            gain = null,
            gainPercent = null,
            dayChangeAmount = null,
            dayChangePercent = null,
            quality = DataQuality.COMPLETE,
        )

    fun eventFormSeed(row: LedgerEventUi): Triple<
        HomefolioStateHolder.ManualTxType, BigDecimal, BigDecimal?,
        > = when (val event = row.event) {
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
        is Dividend -> Triple(
            HomefolioStateHolder.ManualTxType.DIVIDEND,
            event.amount.amount,
            event.amount.amount,
        )
        is Interest -> Triple(
            HomefolioStateHolder.ManualTxType.INTEREST,
            event.amount.amount,
            event.amount.amount,
        )
        is Fee -> Triple(
            HomefolioStateHolder.ManualTxType.FEE,
            event.amount.amount,
            event.amount.amount,
        )
        else -> Triple(
            HomefolioStateHolder.ManualTxType.BUY,
            BigDecimal.ZERO,
            null,
        )
    }

    editingEvent?.let { row ->
        val (initialType, initialQty, initialAmount) = eventFormSeed(row)
        val holdingRow = rowForEvent(row)
        TransactionFormDialog(
            title = "Edit transaction",
            holdingName = row.instrumentName,
            heldQuantity = if (row.event is Sell) {
                holdingRow.quantity + row.event.quantity
            } else {
                holdingRow.quantity
            },
            initialType = initialType,
            initialQuantity = initialQty.stripTrailingZeros().toPlainString(),
            initialAmount = initialAmount?.stripTrailingZeros()
                ?.toPlainString() ?: "",
            initialDate = row.event.meta.businessDate?.toString() ?: "",
            confirmText = "Save correction",
            note = "Saving appends a reversal of the original plus this " +
                "corrected entry. History is never rewritten.",
            onDismiss = { editingEvent = null },
            onConfirm = { type, quantity, amount, date ->
                val ok = state.editManualEvent(
                    holdingRow, row.event, type, quantity, amount, date,
                )
                if (ok) editingEvent = null
                ok
            },
        )
    }
    duplicatingEvent?.let { row ->
        val (initialType, initialQty, initialAmount) = eventFormSeed(row)
        val holdingRow = rowForEvent(row)
        TransactionFormDialog(
            title = "Duplicate transaction",
            holdingName = row.instrumentName,
            heldQuantity = holdingRow.quantity,
            initialType = initialType,
            initialQuantity = initialQty.stripTrailingZeros().toPlainString(),
            initialAmount = initialAmount?.stripTrailingZeros()
                ?.toPlainString() ?: "",
            initialDate = row.event.meta.businessDate?.toString() ?: "",
            confirmText = "Save transaction",
            note = "Adds a dated transaction you can edit or reverse later.",
            onDismiss = { duplicatingEvent = null },
            onConfirm = { type, quantity, amount, date ->
                val ok = state.addManualTransaction(
                    holdingRow, type, quantity, amount, date,
                )
                if (ok) duplicatingEvent = null
                ok
            },
        )
    }
    if (deletingEvents.isNotEmpty()) {
        val rows = deletingEvents
        val mayShortfall = rows.any {
            it.event is Buy || it.event is OpeningLot
        }
        HfDialog(
            onDismissRequest = { deletingEvents = emptyList() },
            title = if (rows.size == 1) {
                "Remove this entry?"
            } else {
                "Remove ${rows.size} entries?"
            },
            confirmText = if (mayShortfall) "Delete anyway" else "Remove entry",
            onConfirm = {
                rows.forEach { state.reverseEvent(it.event) }
                selectedEventIds = selectedEventIds -
                    rows.map { it.event.id }.toSet()
                deletingEvents = emptyList()
            },
            destructive = true,
            dismissText = "Keep entry",
        ) {
            Text(
                text = buildString {
                    append(
                        if (rows.size == 1) {
                            "${rows.first().typeLabel} · " +
                                "${rows.first().instrumentName} will be " +
                                "reversed in your ledger. "
                        } else {
                            "${rows.size} entries will be reversed in " +
                                "your ledger. "
                        },
                    )
                    append(
                        "The original entries stay in history; totals " +
                            "update immediately.",
                    )
                    if (mayShortfall) {
                        append(
                            " Removing a purchase can leave a later sale " +
                                "sold more than held (a shortfall); that " +
                                "sale's gain then shows as unknown until " +
                                "the purchase is restored.",
                        )
                    }
                },
                style = HfTextStyles.BodySmall.copy(color = HfColors.Secondary),
            )
        }
    }
}

/**
 * Choose fund: All funds, or one mutual fund held in the current
 * PAN scope + bucket. The choice filters positions, lots, events
 * and closed rows together, so the tabs can never disagree.
 */
@Composable
private fun FundChooser(
    options: List<com.homefolio.app.feature.scope.FundOption>,
    selectedFundId: UUID?,
    onSelect: (UUID?) -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val selectedName = options
        .firstOrNull { it.instrumentId == selectedFundId }?.name
        ?: "All funds"
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = HfShape.PageMargin,
                end = HfShape.PageMargin,
                bottom = HfSpace.Sm,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "Choose fund",
            style = HfTextStyles.BodySmall.copy(color = HfColors.MutedSlate),
            maxLines = 1,
            softWrap = false,
        )
        Spacer(Modifier.width(HfSpace.Md))
        Box(Modifier.weight(1f)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = HfShape.MinTouchTarget)
                    .clip(RoundedCornerShape(HfShape.ControlRadius))
                    .border(
                        width = 1.dp,
                        color = HfColors.Outline,
                        shape = RoundedCornerShape(HfShape.ControlRadius),
                    )
                    .clickable(role = Role.Button) { menuOpen = true }
                    .semantics {
                        contentDescription =
                            "Choose fund, $selectedName. Change fund."
                    }
                    .padding(horizontal = HfSpace.Md),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = selectedName,
                    modifier = Modifier.weight(1f),
                    style = HfTextStyles.Body.copy(color = HfColors.Ivory),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(HfSpace.Sm))
                HfIcon(
                    icon = HfIcons.chevronDown,
                    contentDescription = null,
                    tint = HfColors.MutedSlate,
                )
            }
            DropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
            ) {
                DropdownMenuItem(
                    text = {
                        Text(
                            text = "All funds" +
                                if (selectedFundId == null) "  ✓" else "",
                            style = HfTextStyles.Body.copy(
                                color = HfColors.Ivory,
                            ),
                        )
                    },
                    onClick = {
                        menuOpen = false
                        onSelect(null)
                    },
                )
                options.forEach { option ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = option.name +
                                    if (option.instrumentId ==
                                        selectedFundId
                                    ) {
                                        "  ✓"
                                    } else {
                                        ""
                                    },
                                style = HfTextStyles.Body.copy(
                                    color = HfColors.Ivory,
                                ),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        onClick = {
                            menuOpen = false
                            onSelect(option.instrumentId)
                        },
                    )
                }
            }
        }
        if (selectedFundId != null) {
            Spacer(Modifier.width(HfSpace.Sm))
            QuietAction(
                text = "Clear",
                contentDescription = "Clear fund choice, show all funds",
                onClick = { onSelect(null) },
            )
        }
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
    BoxWithConstraints(
        modifier = Modifier.padding(
            start = HfShape.PageMargin,
            end = HfShape.PageMargin,
            bottom = HfSpace.Sm,
        ),
    ) {
        // Narrow / large-font: meta stacks under the figure on the
        // text edge. Side by side at 320dp, a crore total
        // ("₹12,34,56,789", ~166dp at 28sp, ~216dp at font_scale 1.3)
        // left the meta caption 82dp, then 27dp — narrower than the
        // word "Prices", so it broke mid-word beside the figure.
        // The figure itself shrinks to its share instead of wrapping.
        val stackMeta = maxWidth < 300.dp ||
            LocalDensity.current.fontScale > 1.15f
        val figureStyle = rememberFittedTextStyle(
            text = totalText,
            style = HfTextStyles.FigureLarge.copy(color = HfColors.Ivory),
            maxWidth = if (stackMeta) maxWidth else maxWidth * 0.62f,
        )
        Column {
            Hairline()
            Spacer(Modifier.height(HfSpace.Xs))
            Hairline()
            Spacer(Modifier.height(HfSpace.Lg))
            // Baseline rows, not top-aligned stacks: label/count share
            // a baseline, and the meta caption's first line sits on
            // the figure's baseline when they share a row.
            Row(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = label,
                    modifier = Modifier
                        .weight(1f)
                        .alignByBaseline(),
                    style = HfTextStyles.BodySmall.copy(color = HfColors.MutedSlate),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(HfSpace.Lg))
                Text(
                    text = countText,
                    modifier = Modifier.alignByBaseline(),
                    style = HfTextStyles.BodySmall.copy(color = HfColors.Secondary),
                    maxLines = 1,
                    softWrap = false,
                    textAlign = TextAlign.End,
                )
            }
            Spacer(Modifier.height(HfSpace.Xs))
            if (stackMeta) {
                Text(
                    text = totalText,
                    modifier = Modifier.semantics {
                        contentDescription = totalSpoken
                    },
                    style = figureStyle,
                    maxLines = 1,
                    softWrap = false,
                )
                Spacer(Modifier.height(HfSpace.Xs))
                Text(
                    text = metaText,
                    style = HfTextStyles.Caption.copy(color = HfColors.MutedSlate),
                )
            } else {
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = totalText,
                        modifier = Modifier
                            .alignByBaseline()
                            .semantics { contentDescription = totalSpoken },
                        style = figureStyle,
                        maxLines = 1,
                        softWrap = false,
                    )
                    Spacer(Modifier.width(HfSpace.Lg))
                    Text(
                        text = metaText,
                        modifier = Modifier
                            .weight(1f)
                            .alignByBaseline(),
                        style = HfTextStyles.Caption.copy(
                            color = HfColors.MutedSlate,
                        ),
                        textAlign = TextAlign.End,
                    )
                }
            }
        }
    }
}

/**
 * One ledger row: name and owner on the left, value and gain in a
 * right-aligned tabular column, hairline below. No card per row.
 *
 * The figure column is capped at 44% of the row and the value shrinks
 * to fit it: uncapped, "₹12,34,56,789" at 18sp (~109dp, ~142dp at
 * font_scale 1.3) was measured first and left a 60-character fund
 * name ~95dp, so the name wrapped to six lines. The name now gets at
 * least ~55% of the row and ellipsises after two lines; the full
 * name is in the spoken description and on the detail screen.
 */
@Composable
private fun HoldingLedgerRow(
    row: HoldingRow,
    amountsHidden: Boolean,
    identifierText: String? = null,
    weightFraction: Float? = null,
    onClick: () -> Unit,
) {
    val valueText = when {
        row.marketValue == null -> UNKNOWN_VALUE
        amountsHidden -> MASKED_AMOUNT
        else -> row.marketValue.moneyText()
    }
    val ownerText = listOfNotNull(
        row.personName,
        row.assetClass.label(),
        identifierText,
    ).joinToString(" · ")
    // Web Positions columns as a phone meta line (§5.2): units, avg
    // cost, price/NAV, invested. Unknown stays "—".
    val metaText = buildString {
        append(
            if (amountsHidden) {
                "••••• units"
            } else {
                "${row.quantity.quantityText()} units"
            },
        )
        append(
            " · avg ${row.avgCost.moneyText(hidden = amountsHidden, decimals = 2)}",
        )
        append(
            " · " + if (row.assetClass == AssetClass.MUTUAL_FUND) {
                "NAV"
            } else {
                "price"
            } + " ${row.currentPrice.moneyText(hidden = amountsHidden, decimals = 2)}",
        )
        append(" · invested ${row.invested.moneyText(hidden = amountsHidden)}")
        if (weightFraction != null) {
            append(
                " · weight " +
                    "${(weightFraction * 100f).let { "%.1f".format(it) }}%",
            )
        }
    }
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
        append(
            when {
                row.marketValue == null -> "Value unknown. "
                amountsHidden -> "Amount hidden. "
                else -> "Value $valueText. "
            },
        )
        // Percentages stay visible/spoken while amounts are hidden.
        if (row.gainPercent != null) {
            append(
                if ((row.gainPercent?.signum() ?: 0) == 0) {
                    "No change. "
                } else if ((row.gainPercent?.signum() ?: 0) > 0) {
                    "Gain ${row.gainPercent.percentPointsText()}. "
                } else {
                    "Loss ${row.gainPercent.percentPointsText()}. "
                },
            )
        }
        if (reasonText != null) append(reasonText)
    }
    Column {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            // 44% of the content width inside the page margins.
            val figureColumnMax = (maxWidth - HfShape.PageMargin * 2f) * 0.44f
            val valueStyle = rememberFittedTextStyle(
                text = valueText,
                style = HfTextStyles.Figure.copy(color = HfColors.Ivory),
                maxWidth = figureColumnMax,
            )
            Row(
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
                // First-line baselines meet (15sp name, 18sp figure)
                // at any font scale — no fixed offset.
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .alignByBaseline(),
                ) {
                    Text(
                        text = row.name,
                        style = HfTextStyles.CardTitle.copy(color = HfColors.Ivory),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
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
                        style = HfTextStyles.BodySmall.copy(
                            color = HfColors.Secondary,
                        ),
                        // 3 lines: at font_scale 1.3 the masked
                        // identifier at the end must not ellipsise away.
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(HfSpace.Xs))
                    Text(
                        text = metaText,
                        style = HfTextStyles.Caption.copy(
                            color = HfColors.MutedSlate,
                        ),
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (weightFraction != null) {
                        Spacer(Modifier.height(HfSpace.Sm))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(HfSpace.Sm)
                                .clip(RoundedCornerShape(HfShape.BarRadius))
                                .background(HfColors.Higher)
                                .semantics {
                                    contentDescription = "Weight " +
                                        "${(weightFraction * 100f).let {
                                            "%.1f".format(it)
                                        }} percent of known value"
                                },
                        ) {
                            if (weightFraction > 0f) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(weightFraction)
                                        .height(HfSpace.Sm)
                                        .clip(
                                            RoundedCornerShape(
                                                HfShape.BarRadius,
                                            ),
                                        )
                                        .background(HfColors.Champagne),
                                )
                            }
                        }
                    }
                    if (reasonText != null) {
                        Spacer(Modifier.height(HfSpace.Sm))
                        Text(
                            text = reasonText,
                            style = HfTextStyles.BodySmall.copy(
                                color = HfColors.MutedSlate,
                            ),
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.width(HfSpace.Lg))
                Column(
                    modifier = Modifier
                        .widthIn(max = figureColumnMax)
                        .alignByBaseline(),
                    horizontalAlignment = Alignment.End,
                ) {
                    Text(
                        text = valueText,
                        style = valueStyle,
                        maxLines = 1,
                        softWrap = false,
                        textAlign = TextAlign.End,
                    )
                    Spacer(Modifier.height(HfSpace.Xs))
                    if (row.gainPercent != null) {
                        DeltaText(
                            percent = row.gainPercent?.toDouble(),
                            // Percent-only: visible under privacy masking.
                            hidden = false,
                            style = HfTextStyles.BodySmall,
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
                            maxLines = 1,
                            softWrap = false,
                            textAlign = TextAlign.End,
                        )
                    }
                }
            }
        }
        Hairline(modifier = Modifier.padding(horizontal = HfShape.PageMargin))
    }
}

/**
 * One closed-position ledger row: name and owner on the left, realised
 * gain (champagne ▲ / rose ▼, never green) in the right column.
 * Unknown gain is "—" with the reason in words, never ₹0.
 *
 * The meta line ("Realised · sold … · date") sits under the owner on
 * the text edge, as the incomplete-reason line does in
 * [HoldingLedgerRow]. In the right column it was measured before the
 * weighted name and could take the whole row width, squeezing the
 * name to a sliver; right-aligned wrapping also ragged against the
 * gain figure above it.
 */
@Composable
private fun ClosedLedgerRow(
    row: ClosedRowUi,
    amountsHidden: Boolean,
    onClick: () -> Unit,
) {
    val position = row.position
    val gain = position.realisedGain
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
        append(". Fully sold holding. ")
        append(
            when {
                gain == null -> "Realised gain unknown. "
                amountsHidden -> "Amount hidden. "
                gain.signum() == 0 -> "No realised gain or loss. "
                gain.signum() > 0 -> "Realised gain ${gain.signedMoneyText()}. "
                else -> "Realised loss ${gain.signedMoneyText()}. "
            },
        )
        if (!amountsHidden) {
            append("Sold ${position.quantitySold.quantityText()}. ")
        }
        position.lastSellDate?.let { append("Last sold ${it.dateShortText()}.") }
    }
    Column {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            // 44% of the content width inside the page margins.
            val figureColumnMax = (maxWidth - HfShape.PageMargin * 2f) * 0.44f
            Row(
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
                // First-line baselines meet, as in HoldingLedgerRow.
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .alignByBaseline(),
                ) {
                    Text(
                        text = row.name,
                        style = HfTextStyles.CardTitle.copy(color = HfColors.Ivory),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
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
                        style = HfTextStyles.BodySmall.copy(
                            color = HfColors.Secondary,
                        ),
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(HfSpace.Xs))
                    Text(
                        text = metaText,
                        style = HfTextStyles.BodySmall.copy(
                            color = HfColors.MutedSlate,
                        ),
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(HfSpace.Lg))
                Column(
                    modifier = Modifier
                        .widthIn(max = figureColumnMax)
                        .alignByBaseline(),
                    horizontalAlignment = Alignment.End,
                ) {
                    if (gain == null) {
                        Text(
                            text = UNKNOWN_VALUE,
                            style = HfTextStyles.Figure.copy(color = HfColors.MutedSlate),
                            maxLines = 1,
                            softWrap = false,
                            textAlign = TextAlign.End,
                        )
                    } else {
                        DeltaText(
                            amount = gain?.let {
                                runCatching { it.longValueExact() }.getOrNull()
                            },
                            hidden = amountsHidden,
                            style = HfTextStyles.Figure,
                            textAlign = TextAlign.End,
                        )
                    }
                }
            }
        }
        Hairline(modifier = Modifier.padding(horizontal = HfShape.PageMargin))
    }
}
