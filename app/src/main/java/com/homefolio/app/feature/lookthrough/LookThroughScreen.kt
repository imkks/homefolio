package com.homefolio.app.feature.lookthrough

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.homefolio.app.data.model.AssetMixGroups
import com.homefolio.app.data.model.PortfolioData
import com.homefolio.app.data.model.PortfolioSnapshot
import com.homefolio.app.ui.components.BodyText
import com.homefolio.app.ui.components.QuietAction
import com.homefolio.app.ui.components.LedgerTable
import com.homefolio.app.ui.components.LedgerRowData
import com.homefolio.app.ui.components.LedgerColumn
import com.homefolio.app.ui.components.ChartCard
import com.homefolio.app.ui.components.EmptyState
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HfChip
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.HfSpace
import com.homefolio.app.ui.components.HfTextField
import com.homefolio.app.ui.components.HfTextStyles
import com.homefolio.app.ui.components.KeyValueRow
import com.homefolio.app.ui.components.LedgerLoadingState
import com.homefolio.app.ui.components.AssetBucket
import com.homefolio.app.ui.components.SectionCard
import com.homefolio.app.ui.components.SectionTitle
import com.homefolio.app.ui.components.hfEntrance
import com.homefolio.app.ui.state.HomefolioStateHolder
import com.homefolio.app.ui.state.moneyText
import com.homefolio.feeds.BreakdownSlice
import com.homefolio.feeds.FundCoverageStatus
import com.homefolio.feeds.FundLookThrough
import com.homefolio.feeds.LookThroughHolding
import com.homefolio.feeds.MfDisclosureRow
import com.homefolio.feeds.LookThroughKind
import com.homefolio.feeds.LookThroughReport
import com.homefolio.feeds.PlanType
import com.homefolio.feeds.UncoveredHolding
import com.homefolio.feeds.UnderlyingExposure
import com.homefolio.feeds.computeLookThrough
import com.homefolio.feeds.computeRiskNotes
import com.homefolio.feeds.isFundIsin
import com.homefolio.model.AssetClass
import java.math.BigDecimal
import java.util.Locale

/**
 * Look-through (web "Overlap & Risk"), in web section order: coverage,
 * stat cards, uncovered holdings, fund look-through, sector + market-cap
 * exposure, overlap, underlying stocks, plan audit.
 *
 * Honest state: disclosures come from the bulk-download pipeline
 * (or a Chavanni copy) via the holder's StateFlow; until they exist
 * direct shares are looked through, funds count as uncovered with
 * their reason, and the overlap matrix is withheld — never
 * estimated. When disclosure rows exist the same report fills
 * every section, including the matrix/top-pairs.
 * Unknown values render "—", never ₹0; amounts mask with privacy mode.
 */
@Composable
fun LookThroughScreen(
    state: HomefolioStateHolder,
    onBack: () -> Unit,
    onHoldingClick: (String) -> Unit,
    onImportStatements: () -> Unit,
    bucket: AssetBucket = AssetBucket.All,
) {
    val data by state.data.collectAsState()
    val rawSnapshot by state.snapshot.collectAsState()
    // The shell owns the header, scope and bucket controls; this
    // screen only honours the bucket it is handed.
    val snapshot = remember(rawSnapshot, bucket) {
        if (bucket == AssetBucket.All) {
            rawSnapshot
        } else {
            rawSnapshot.copy(
                holdings = rawSnapshot.holdings.filter {
                    bucket.includes(it.assetClass, it.name)
                },
            )
        }
    }
    val amountsHidden by state.amountsHidden.collectAsState()
    val loaded by state.loaded.collectAsState()

    // Disclosures + sector/caps are StateFlows in the holder,
    // refreshed after a bulk sync lands and on entry here, so a
    // sync finishing while this screen is open updates it.
    val disclosures by state.mfDisclosures.collectAsState()
    val sectorCaps by state.sectorCaps.collectAsState()
    androidx.compose.runtime.LaunchedEffect(Unit) {
        state.refreshBulkReferenceData()
    }
    val report = remember(data, snapshot, disclosures, sectorCaps) {
        runCatching {
            buildReport(data, snapshot, disclosures, sectorCaps)
        }.getOrNull()
    }

    Column(
        modifier = Modifier.fillMaxSize().background(HfColors.Background),
    ) {
        // H1 title: the shell top bar shows scope/bucket, not the
        // destination, so the screen names itself — in loading and
        // empty states too.
        Text(
            text = "Look-through",
            modifier = Modifier
                .padding(
                    start = HfShape.PageMargin,
                    end = HfShape.PageMargin,
                    top = HfSpace.Xl,
                    bottom = HfSpace.Md,
                )
                .semantics { heading() },
            style = HfTextStyles.ScreenTitle.copy(color = HfColors.Ivory),
            maxLines = 1,
            softWrap = false,
        )
        when {
            !loaded -> LedgerLoadingState(
                message = "Loading your ledger",
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
            report == null -> EmptyState(
                title = "Look-through could not be worked out",
                body = "Your ledger is unchanged. Holdings and prices " +
                    "still show on Summary and Holdings.",
                modifier = Modifier.weight(1f).fillMaxWidth().hfEntrance(),
            )
            report.totalValue == null && report.planAudit.isEmpty() &&
                report.uncoveredHoldings.isEmpty() -> EmptyState(
                title = if (bucket == AssetBucket.All) {
                    "Nothing to look through yet"
                } else {
                    "Nothing in ${bucket.label} to look through"
                },
                body = if (bucket == AssetBucket.All) {
                    "Import a statement or add a holding with a " +
                        "price, and company exposure underneath " +
                        "your funds will be worked out here."
                } else {
                    "No ${bucket.emptyLabel} in this scope. Switch " +
                        "the bucket above to All to see the whole " +
                        "portfolio."
                },
                modifier = Modifier.weight(1f).fillMaxWidth().hfEntrance(),
                actionLabel = "Import statements",
                onAction = onImportStatements,
            )
            else -> LookThroughBody(
                state = state,
                report = report,
                data = data,
                snapshot = snapshot,
                amountsHidden = amountsHidden,
                onHoldingClick = onHoldingClick,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun LookThroughBody(
    state: HomefolioStateHolder,
    report: LookThroughReport,
    data: PortfolioData,
    snapshot: PortfolioSnapshot,
    amountsHidden: Boolean,
    onHoldingClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var uncoveredQuery by remember { mutableStateOf("") }
    var fundQuery by remember { mutableStateOf("") }
    var stockQuery by remember { mutableStateOf("") }
    var overlapTopPairs by remember { mutableStateOf(false) }
    var expandedFundId by remember { mutableStateOf<String?>(null) }
    var expandedStockKey by remember { mutableStateOf<String?>(null) }
    var showAllStocks by remember { mutableStateOf(false) }

    val notes = remember(report, snapshot.asOf) {
        runCatching { computeRiskNotes(report, snapshot.asOf) }
            .getOrDefault(emptyList())
            .map { note ->
                // The core note prices Regular-plan drag from an
                // assumed spread. Expense ratios are not loaded, so
                // that figure is invented: say unknown instead.
                if (note.noteKey.startsWith("plan:regular_drag")) {
                    note.copy(
                        body = "Regular plans are held. Their extra " +
                            "cost over Direct is unknown — expense " +
                            "ratios are not loaded on this phone, so " +
                            "no spread is assumed. See the plan audit " +
                            "below.",
                    )
                } else {
                    note
                }
            }
    }
    // holdingId ("instrumentId|accountId") for a report row, when the
    // instrument is directly held in this scope.
    fun holdingIdFor(instrumentId: String): String? =
        snapshot.holdings.firstOrNull { it.instrumentId.toString() == instrumentId }
            ?.let { "${it.instrumentId}|${it.accountId}" }
    fun holdingIdForIsin(isin: String?): String? {
        if (isin.isNullOrBlank()) return null
        val instrument = data.instruments.firstOrNull { it.isin == isin }
            ?: return null
        return holdingIdFor(instrument.id.toString())
    }

    val uncovered = report.uncoveredHoldings.filter { row ->
        uncoveredQuery.isBlank() || listOfNotNull(
            row.name, row.isin, row.assetClass, row.reason.label,
            row.reasonDetail, row.disclosureMonth,
        ).any { it.contains(uncoveredQuery.trim(), ignoreCase = true) }
    }
    val funds = report.funds.filter { row ->
        fundQuery.isBlank() || listOfNotNull(
            row.name, row.isin, row.assetClass.name, row.disclosureMonth,
            row.reason?.label, row.reasonDetail,
        ).any { it.contains(fundQuery.trim(), ignoreCase = true) }
    }
    val stocks = report.underlyingStocks.filter { row ->
        stockQuery.isBlank() || listOfNotNull(
            row.name, row.isin, row.sector, row.marketCap,
        ).any { it.contains(stockQuery.trim(), ignoreCase = true) } ||
            row.viaNames.any {
                it.contains(stockQuery.trim(), ignoreCase = true)
            }
    }
    val shownStocks = if (showAllStocks) stocks else stocks.take(STOCK_PREVIEW)

    LazyColumn(
        modifier = modifier.fillMaxWidth().hfEntrance(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = HfShape.PageMargin,
            end = HfShape.PageMargin,
            // H1 title above already carries the top margin.
            top = HfSpace.Md,
            bottom = HfSpace.Xl,
        ),
        verticalArrangement = Arrangement.spacedBy(HfSpace.SectionGap),
    ) {
        item(key = "coverage") {
            CoverageCard(report, amountsHidden)
        }
        // Sync sits with coverage when anything is uncovered
        // (§7: coverage hero + Sync when uncovered > 0).
        val noDisclosureFunds = report.funds.count {
            it.reason ==
                com.homefolio.feeds.UncoveredReason.NO_DISCLOSURE
        }
        if (noDisclosureFunds > 0) {
            item(key = "sync-mf-holdings") {
                SyncMfHoldingsCallout(
                    state = state,
                    uncoveredFundCount = noDisclosureFunds,
                    isSample = data.isSample,
                )
            }
        }
        item(key = "stats") {
            StatCards(report, amountsHidden)
        }
        if (notes.isNotEmpty()) {
            item(key = "risk-notes") {
                Column {
                    SectionTitle("Worth knowing")
                    Spacer(Modifier.height(HfSpace.Md))
                    Hairline()
                    notes.forEach { note ->
                        Column(modifier = Modifier.padding(vertical = HfSpace.Md)) {
                            Text(
                                text = note.title,
                                style = HfTextStyles.CardTitle
                                    .copy(color = HfColors.Ivory),
                            )
                            if (!amountsHidden) {
                                Spacer(Modifier.height(HfSpace.Xs))
                                BodyText(note.body)
                            }
                        }
                        Hairline()
                    }
                }
            }
        }
        item(key = "uncovered-head") {
            Column {
                SectionTitle("Uncovered holdings")
                Spacer(Modifier.height(HfSpace.Sm))
                BodyText(
                    "Left out of covered value; still in the total base.",
                )
                Spacer(Modifier.height(HfSpace.Md))
                if (report.uncoveredHoldings.isEmpty()) {
                    BodyText(
                        "Everything in the base is covered — no holding " +
                            "is left out.",
                    )
                } else {
                    HfTextField(
                        value = uncoveredQuery,
                        onValueChange = { uncoveredQuery = it },
                        label = "Search uncovered holdings",
                        placeholder = "Search uncovered holdings, reasons, " +
                            "or disclosure month…",
                    )
                    Spacer(Modifier.height(HfSpace.Sm))
                    CountLine(uncovered.size, report.uncoveredHoldings.size)
                    Hairline()
                }
            }
        }
        items(uncovered, key = { "uncovered:${it.holdingId}" }) { row ->
            UncoveredRow(row, amountsHidden) {
                holdingIdFor(row.holdingId)?.let(onHoldingClick)
            }
        }
        if (uncovered.isEmpty() && report.uncoveredHoldings.isNotEmpty()) {
            item(key = "uncovered-empty") {
                BodyText("No uncovered holdings match this search.")
            }
        }

        if (report.funds.isNotEmpty()) {
            item(key = "funds-head") {
                Column {
                    SectionTitle("Fund look-through")
                    Spacer(Modifier.height(HfSpace.Sm))
                    BodyText(
                        "Disclosure month is the portfolio month the " +
                            "figures come from. “Not in shares” is the " +
                            "listed part that is cash, debt or other " +
                            "non-share rows.",
                    )
                    Spacer(Modifier.height(HfSpace.Md))
                    HfTextField(
                        value = fundQuery,
                        onValueChange = { fundQuery = it },
                        label = "Search funds",
                        placeholder = "Search fund, class, disclosure " +
                            "month or reason…",
                    )
                    Spacer(Modifier.height(HfSpace.Sm))
                    CountLine(funds.size, report.funds.size)
                    Hairline()
                }
            }
            items(funds, key = { "fund:${it.holdingId}" }) { row ->
                FundRow(
                    row = row,
                    amountsHidden = amountsHidden,
                    expanded = expandedFundId == row.holdingId,
                    onToggle = {
                        expandedFundId =
                            if (expandedFundId == row.holdingId) {
                                null
                            } else {
                                row.holdingId
                            }
                    },
                    onOpen = {
                        holdingIdFor(row.holdingId)?.let(onHoldingClick)
                    },
                )
            }
            if (funds.isEmpty()) {
                item(key = "funds-empty") {
                    BodyText("No funds match this search.")
                }
            }
        }

        item(key = "exposure") {
            Column(verticalArrangement = Arrangement.spacedBy(HfSpace.SectionGap)) {
                ExposureSection(
                    title = "Look-through sector exposure",
                    slices = report.sectorAllocation,
                    amountsHidden = amountsHidden,
                    emptyText = "No sector exposure yet — direct shares " +
                        "have no sector recorded on this phone, and fund " +
                        "disclosures are not loaded yet.",
                )
                ExposureSection(
                    title = "Market cap allocation",
                    slices = report.marketCapAllocation,
                    amountsHidden = amountsHidden,
                    emptyText = "No market-cap exposure yet — direct " +
                        "shares have no market cap recorded on this " +
                        "phone, and fund disclosures are not loaded yet.",
                )
            }
        }


        item(key = "overlap") {
            OverlapSection(
                report = report,
                amountsHidden = amountsHidden,
                topPairs = overlapTopPairs,
                onViewChange = { overlapTopPairs = it },
            )
        }

        item(key = "stocks-head") {
            Column {
                SectionTitle("Underlying stocks")
                Spacer(Modifier.height(HfSpace.Sm))
                BodyText(
                    "Company exposure combining direct shares with what " +
                        "funds and ETFs hold underneath.",
                )
                Spacer(Modifier.height(HfSpace.Md))
                if (report.underlyingStocks.isEmpty()) {
                    BodyText(
                        "No company exposure worked out yet. Direct " +
                            "shares appear here as soon as they are priced; " +
                            "fund holdings need portfolio disclosures, " +
                            "which are not loaded on this phone yet.",
                    )
                } else {
                    HfTextField(
                        value = stockQuery,
                        onValueChange = { stockQuery = it },
                        label = "Search underlying stocks",
                        placeholder = "Search company, ISIN, sector, " +
                            "or fund…",
                    )
                    Spacer(Modifier.height(HfSpace.Sm))
                    CountLine(shownStocks.size, stocks.size)
                    Hairline()
                }
            }
        }
        items(
            shownStocks,
            key = { "stock:${it.isin ?: it.name}" },
        ) { row ->
            val key = row.isin ?: row.name
            StockRow(
                row = row,
                amountsHidden = amountsHidden,
                expanded = expandedStockKey == key,
                onToggle = {
                    expandedStockKey = if (expandedStockKey == key) null else key
                },
                onOpen = {
                    holdingIdForIsin(row.isin)?.let(onHoldingClick)
                },
            )
        }
        if (stocks.isEmpty() && report.underlyingStocks.isNotEmpty()) {
            item(key = "stocks-empty") {
                BodyText("No companies match this search.")
            }
        }
        if (stocks.size > STOCK_PREVIEW) {
            item(key = "stocks-more") {
                ToggleRow(
                    expanded = showAllStocks,
                    label = if (showAllStocks) {
                        "Show fewer companies"
                    } else {
                        "Show all ${stocks.size} companies"
                    },
                    onToggle = { showAllStocks = !showAllStocks },
                )
            }
        }

        item(key = "plan-audit") {
            PlanAuditSection(report, amountsHidden)
        }
        item(key = "footer") {
            BodyText(
                "Unknown values stay out of these figures. They are " +
                    "never counted as ₹0." +
                    if (snapshot.isSample) " This is sample data." else "",
            )
        }
    }
}

private const val STOCK_PREVIEW = 15

@Composable
private fun CoverageCard(report: LookThroughReport, amountsHidden: Boolean) {
    SectionCard {
        SectionTitle("Look-through coverage")
        Spacer(Modifier.height(HfSpace.Md))
        Text(
            text = if (amountsHidden) {
                "Coverage ${report.coveragePct?.let { "$it%" } ?: "—"}"
            } else {
                "Covers ${report.coveredValue.moneyText()} of " +
                    "${report.totalValue.moneyText()} " +
                    "(${report.coveragePct?.let { "$it%" } ?: "—"})"
            },
            modifier = Modifier.semantics(mergeDescendants = true) {
                contentDescription = if (amountsHidden) {
                    "Look-through coverage " +
                        (report.coveragePct?.let { "$it percent" } ?: "unknown")
                } else {
                    "Covers ${report.coveredValue.moneyText()} of " +
                        "${report.totalValue.moneyText()}, " +
                        (report.coveragePct?.let { "$it percent" } ?: "unknown")
                }
            },
            style = HfTextStyles.FigureLarge.copy(color = HfColors.Ivory),
        )
        Spacer(Modifier.height(HfSpace.Md))
        FractionBar(
            fraction = report.coveragePct
                ?.divide(BigDecimal(100), 6, java.math.RoundingMode.HALF_UP)
                ?.toFloat(),
            contentDescription = "Coverage bar: " +
                (report.coveragePct?.let { "$it percent covered" }
                    ?: "coverage unknown"),
        )
        Spacer(Modifier.height(HfSpace.Md))
        KeyValueRow(
            label = "Covered",
            supporting = "Direct shares + disclosed fund share rows",
            value = report.coveredValue.moneyText(hidden = amountsHidden),
        )
        Hairline()
        KeyValueRow(
            label = "Not in shares",
            supporting = "Listed fund rows that are not company shares",
            value = report.notInSharesValue.moneyText(hidden = amountsHidden),
        )
        Hairline()
        KeyValueRow(
            label = "Uncovered",
            supporting = "Partial or missing disclosure, gold or debt, " +
                "or no price",
            value = report.uncoveredValue.moneyText(hidden = amountsHidden),
        )
        Spacer(Modifier.height(HfSpace.Md))
        BodyText(report.baseDescription)
        Spacer(Modifier.height(HfSpace.Sm))
        BodyText(report.coverageDescription)
        Spacer(Modifier.height(HfSpace.Sm))
        val months = report.funds.mapNotNull { it.disclosureMonth }.distinct()
        BodyText(
            if (months.isEmpty()) {
                "Disclosure freshness: no fund portfolio disclosures " +
                    "are loaded on this phone yet, so there is no " +
                    "disclosure month to show. Funds above are " +
                    "uncovered for that reason, not estimated."
            } else {
                "Disclosure months in use: ${months.sorted().joinToString(", ")}."
            },
        )
    }
}

@Composable
private fun StatCards(report: LookThroughReport, amountsHidden: Boolean) {
    Column {
        SectionTitle("At a glance")
        Spacer(Modifier.height(HfSpace.Md))
        Hairline()
        KeyValueRow(
            label = "Covered value",
            supporting = "Direct shares + fund share rows",
            value = report.coveredValue.moneyText(hidden = amountsHidden),
        )
        Hairline()
        val effective = report.effectiveStocks
        KeyValueRow(
            label = "Effective stocks",
            supporting = "1 / Σw² of company exposure" +
                (effective?.let { " · ${diversificationLabel(it)}" } ?: ""),
            value = effective?.toPlainString() ?: "—",
            spokenValue = effective?.let {
                "${it.toPlainString()}, ${diversificationLabel(it)}"
            },
        )
        Hairline()
        KeyValueRow(
            label = "Top-10 concentration",
            supporting = "Of company exposure",
            value = report.top10ConcentrationPct?.let { "$it%" } ?: "—",
        )
        report.top10ConcentrationPct?.let { pct ->
            FractionBar(
                fraction = pct.divide(
                    BigDecimal(100), 6, java.math.RoundingMode.HALF_UP,
                ).toFloat(),
                contentDescription = "Top-10 concentration bar: $pct percent",
            )
            Spacer(Modifier.height(HfSpace.Sm))
        }
        Hairline()
        when {
            report.planAudit.isEmpty() -> KeyValueRow(
                label = "Regular-plan extra cost/yr",
                supporting = "No mutual funds",
                value = "—",
            )
            report.regularPlanValue.signum() > 0 -> KeyValueRow(
                label = "Regular-plan extra cost/yr",
                supporting = "Unknown — expense ratios are not " +
                    "loaded on this phone, so no spread over Direct " +
                    "is assumed",
                value = "—",
            )
            else -> KeyValueRow(
                label = "Regular-plan extra cost/yr",
                supporting = "No Regular plans detected from " +
                    "scheme names",
                value = "—",
            )
        }
        if (report.unknownPlanValue.signum() > 0) {
            Spacer(Modifier.height(HfSpace.Sm))
            BodyText(
                "Plan type could not be read for " +
                    (if (amountsHidden) {
                        "some funds"
                    } else {
                        "${report.unknownPlanValue.moneyText()} of funds"
                    }) +
                    "; their extra cost is unknown, not zero.",
            )
        }
        Hairline()
    }
}

/** UI label for effective-stocks breadth (web health badge). */
private fun diversificationLabel(effective: BigDecimal): String = when {
    effective < BigDecimal(10) -> "Concentrated"
    effective < BigDecimal(25) -> "Moderate"
    else -> "Diversified"
}

@Composable
private fun UncoveredRow(
    row: UncoveredHolding,
    amountsHidden: Boolean,
    onOpen: () -> Unit,
) {
    Column {
        Column(
            modifier = Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(HfShape.ControlRadius))
                .clickable(role = Role.Button, onClick = onOpen)
                .semantics(mergeDescendants = true) {
                    contentDescription = listOfNotNull(
                        row.name,
                        row.assetClass,
                        "value " + row.value.moneyText(hidden = amountsHidden),
                        row.reason.label,
                        row.reasonDetail,
                        row.disclosureMonth?.let { "disclosure $it" },
                        "Open holding",
                    ).joinToString(". ")
                }
                .padding(vertical = HfSpace.Md),
        ) {
            Row(verticalAlignment = Alignment.Top) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = row.name,
                        style = HfTextStyles.CardTitle
                            .copy(color = HfColors.Ivory),
                    )
                    Spacer(Modifier.height(HfSpace.Xs))
                    Text(
                        text = listOfNotNull(
                            row.assetClass,
                            row.isin ?: "No ISIN",
                            row.disclosureMonth?.let { "Disclosure $it" },
                        ).joinToString(" · "),
                        style = HfTextStyles.Caption
                            .copy(color = HfColors.MutedSlate),
                    )
                }
                Spacer(Modifier.width(HfSpace.Md))
                Text(
                    text = row.value.moneyText(hidden = amountsHidden),
                    style = HfTextStyles.Figure.copy(color = HfColors.Ivory),
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    softWrap = false,
                )
            }
            Spacer(Modifier.height(HfSpace.Sm))
            Text(
                text = row.reason.label +
                    (row.reasonDetail?.let { " — $it" } ?: ""),
                style = HfTextStyles.BodySmall.copy(color = HfColors.LossRose),
            )
        }
        Hairline()
    }
}

@Composable
private fun FundRow(
    row: FundLookThrough,
    amountsHidden: Boolean,
    expanded: Boolean,
    onToggle: () -> Unit,
    onOpen: () -> Unit,
) {
    val statusLabel = when (row.status) {
        FundCoverageStatus.COVERED -> "Covered"
        FundCoverageStatus.PARTIAL -> "Partly covered"
        FundCoverageStatus.UNCOVERED -> "Uncovered"
    }
    Column {
        Column(
            modifier = Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(HfShape.ControlRadius))
                .clickable(role = Role.Button, onClick = onToggle)
                .semantics(mergeDescendants = true) {
                    contentDescription = listOfNotNull(
                        row.name, statusLabel,
                        "market value " +
                            row.marketValue.moneyText(hidden = amountsHidden),
                        row.reason?.label,
                    ).joinToString(". ")
                    stateDescription = if (expanded) "Expanded" else "Collapsed"
                }
                .heightIn(min = HfShape.MinTouchTarget)
                .padding(vertical = HfSpace.Md),
        ) {
            Row(verticalAlignment = Alignment.Top) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = row.name,
                        style = HfTextStyles.CardTitle
                            .copy(color = HfColors.Ivory),
                    )
                    Spacer(Modifier.height(HfSpace.Xs))
                    Text(
                        text = listOfNotNull(
                            row.isin ?: "No ISIN",
                            row.assetClass.name.lowercase(Locale.ROOT)
                                .replace('_', ' '),
                            statusLabel,
                            row.disclosureMonth?.let { "Disclosure $it" },
                        ).joinToString(" · "),
                        style = HfTextStyles.Caption
                            .copy(color = HfColors.MutedSlate),
                    )
                }
                Spacer(Modifier.width(HfSpace.Md))
                Text(
                    text = row.marketValue.moneyText(hidden = amountsHidden),
                    style = HfTextStyles.Figure.copy(color = HfColors.Ivory),
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    softWrap = false,
                )
            }
            Spacer(Modifier.height(HfSpace.Sm))
            Text(
                text = if (expanded) "Hide details" else "Show details",
                style = HfTextStyles.BodySmall.copy(color = HfColors.Champagne),
            )
        }
        if (expanded) {
            Column(modifier = Modifier.padding(bottom = HfSpace.Md)) {
                KeyValueRow(
                    label = "Looks through",
                    value = row.coveredValue.moneyText(hidden = amountsHidden),
                )
                Hairline()
                KeyValueRow(
                    label = "Listed %",
                    value = row.listedWeightPct?.let { "$it%" } ?: "—",
                )
                Hairline()
                KeyValueRow(
                    label = "Shares %",
                    value = row.shareWeightPct?.let { "$it%" } ?: "—",
                )
                Hairline()
                KeyValueRow(
                    label = "Not in shares (listed)",
                    supporting = row.notInSharesWeightPct?.let { "$it% listed" },
                    value = row.notInSharesValue.moneyText(hidden = amountsHidden),
                )
                Hairline()
                KeyValueRow(
                    label = "Stocks listed",
                    value = if (row.stocksCount > 0) {
                        row.stocksCount.toString()
                    } else {
                        "—"
                    },
                )
                row.reason?.let { reason ->
                    Spacer(Modifier.height(HfSpace.Sm))
                    BodyText(
                        reason.label +
                            (row.reasonDetail?.let { " — $it" } ?: ""),
                    )
                }
                if (row.disclosureMonth == null) {
                    Spacer(Modifier.height(HfSpace.Sm))
                    BodyText(
                        "No disclosure month: portfolio disclosures " +
                            "are not loaded on this phone yet, so this " +
                            "fund's sector mix and top holdings cannot " +
                            "be shown.",
                    )
                }
                Spacer(Modifier.height(HfSpace.Md))
                ToggleRow(
                    expanded = false,
                    label = "Open holding",
                    onToggle = onOpen,
                )
            }
        }
        Hairline()
    }
}

@Composable
private fun ExposureSection(
    title: String,
    slices: List<BreakdownSlice>,
    amountsHidden: Boolean,
    emptyText: String,
) {
    if (slices.isEmpty()) {
        Column {
            SectionTitle(title)
            Spacer(Modifier.height(HfSpace.Md))
            BodyText(emptyText)
        }
        return
    }
    // Web LedgerChart contract: horizontal bars with a
    // Show-as-table toggle over the same rows, privacy-masked.
    ChartCard(
        title = title,
        subtitle = "Share of covered value",
        table = {
            LedgerTable(
                columns = listOf(
                    LedgerColumn(
                        if (title.contains("sector", ignoreCase = true)) {
                            "Sector"
                        } else {
                            "Market Cap"
                        },
                        width = 170.dp,
                    ),
                    LedgerColumn("Value (₹)", width = 120.dp, alignEnd = true),
                    LedgerColumn("Weight %", width = 90.dp, alignEnd = true),
                ),
                rows = slices.map { slice ->
                    LedgerRowData(
                        cells = listOf(
                            slice.label,
                            slice.value.moneyText(hidden = amountsHidden),
                            "${slice.pct}%",
                        ),
                        contentDescription = "${slice.label}: " +
                            "${slice.pct} percent" +
                            if (amountsHidden) {
                                ""
                            } else {
                                ", ${slice.value.moneyText()}"
                            },
                    )
                },
                footer = listOf(
                    "Total",
                    slices.fold(BigDecimal.ZERO) { acc, s -> acc + s.value }
                        .moneyText(hidden = amountsHidden),
                    slices.fold(BigDecimal.ZERO) { acc, s -> acc + s.pct }
                        .stripTrailingZeros().toPlainString() + "%",
                ),
                compact = true,
            )
        },
        chart = {
            Column {
                slices.forEach { slice ->
                    Column(
                        modifier = Modifier.fillMaxWidth()
                            .semantics(mergeDescendants = true) {
                                contentDescription =
                                    "${slice.label}: ${slice.pct} percent" +
                                        if (amountsHidden) {
                                            ""
                                        } else {
                                            ", ${slice.value.moneyText()}"
                                        }
                            }
                            .padding(vertical = HfSpace.Md),
                    ) {
                        Row(verticalAlignment = Alignment.Top) {
                            Text(
                                text = slice.label,
                                modifier = Modifier.weight(1f),
                                style = HfTextStyles.Body.copy(
                                    color = HfColors.Ivory,
                                ),
                            )
                            Spacer(Modifier.width(HfSpace.Md))
                            Text(
                                text = "${slice.pct}%" +
                                    if (amountsHidden) {
                                        ""
                                    } else {
                                        " · ${slice.value.moneyText()}"
                                    },
                                style = HfTextStyles.FigureSmall
                                    .copy(color = HfColors.Ivory),
                                textAlign = TextAlign.End,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                        Spacer(Modifier.height(HfSpace.Sm))
                        FractionBar(
                            fraction = slice.pct.divide(
                                BigDecimal(100), 6,
                                java.math.RoundingMode.HALF_UP,
                            ).toFloat(),
                            contentDescription = null,
                        )
                    }
                    Hairline()
                }
            }
        },
    )
}

@Composable
private fun OverlapSection(
    report: LookThroughReport,
    amountsHidden: Boolean,
    topPairs: Boolean,
    onViewChange: (Boolean) -> Unit,
) {
    var showTable by remember { mutableStateOf(false) }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                SectionTitle("Fund & ETF pairwise overlap (Σ min(wA, wB))")
            }
            if (report.overlapMatrix.isNotEmpty()) {
                QuietAction(
                    text = if (showTable) "Chart" else "Show as table",
                    contentDescription = if (showTable) {
                        "Show overlap as chart"
                    } else {
                        "Show overlap as table"
                    },
                    onClick = { showTable = !showTable },
                )
            }
        }
        Spacer(Modifier.height(HfSpace.Sm))
        BodyText(
            "For each pair of funds, the share of the smaller weight " +
                "in every company both hold, added up.",
        )
        Spacer(Modifier.height(HfSpace.Md))
        if (report.overlapMatrix.isEmpty()) {
            BodyText(
                "Overlap is not shown yet. It needs monthly fund " +
                    "portfolio disclosures, which are not loaded on " +
                    "this phone — showing a figure without them would " +
                    "be invented. Direct-share exposure above is real; " +
                    "fund overlap waits for disclosure data.",
            )
            return@Column
        }
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(HfSpace.Sm),
        ) {
            HfChip(
                label = "Matrix",
                selected = !topPairs,
                onClick = { onViewChange(false) },
                contentDescription = "Overlap view: Matrix",
            )
            HfChip(
                label = "Top pairs",
                selected = topPairs,
                onClick = { onViewChange(true) },
                contentDescription = "Overlap view: Top pairs",
            )
        }
        Spacer(Modifier.height(HfSpace.Md))
        Hairline()
        val pairs = if (topPairs) {
            report.overlapMatrix.sortedByDescending { it.overlapPct }
        } else {
            report.overlapMatrix
        }
        if (showTable) {
            LedgerTable(
                columns = listOf(
                    LedgerColumn("Fund / ETF A", width = 170.dp),
                    LedgerColumn("Fund / ETF B", width = 170.dp),
                    LedgerColumn("Overlap %", width = 100.dp, alignEnd = true),
                    LedgerColumn(
                        "Common stocks", width = 110.dp, alignEnd = true,
                    ),
                ),
                rows = pairs.map { cell ->
                    LedgerRowData(
                        cells = listOf(
                            cell.schemeAName,
                            cell.schemeBName,
                            "${cell.overlapPct}%",
                            cell.commonStocks.toString(),
                        ),
                        contentDescription = "${cell.schemeAName} and " +
                            "${cell.schemeBName}: overlap " +
                            "${cell.overlapPct} percent, " +
                            "${cell.commonStocks} common stocks",
                    )
                },
                compact = true,
            )
        } else pairs.forEach { cell ->
            Column(
                modifier = Modifier.fillMaxWidth()
                    .semantics(mergeDescendants = true) {
                        contentDescription = "${cell.schemeAName} and " +
                            "${cell.schemeBName}: overlap ${cell.overlapPct} " +
                            "percent, ${cell.commonStocks} common stocks"
                    }
                    .padding(vertical = HfSpace.Md),
            ) {
                Row(verticalAlignment = Alignment.Top) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${cell.schemeAName} × ${cell.schemeBName}",
                            style = HfTextStyles.Body
                                .copy(color = HfColors.Ivory),
                        )
                        Spacer(Modifier.height(HfSpace.Xs))
                        Text(
                            text = "${cell.commonStocks} common stocks",
                            style = HfTextStyles.Caption
                                .copy(color = HfColors.MutedSlate),
                        )
                    }
                    Spacer(Modifier.width(HfSpace.Md))
                    Text(
                        text = "${cell.overlapPct}%",
                        style = HfTextStyles.Figure
                            .copy(color = HfColors.Ivory),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                Spacer(Modifier.height(HfSpace.Sm))
                FractionBar(
                    fraction = cell.overlapPct.divide(
                        BigDecimal(100), 6, java.math.RoundingMode.HALF_UP,
                    ).toFloat(),
                    contentDescription = null,
                )
            }
            Hairline()
        }
        if (amountsHidden) {
            Spacer(Modifier.height(HfSpace.Sm))
            BodyText("Overlap percentages stay visible while amounts are hidden.")
        }
    }
}

@Composable
private fun StockRow(
    row: UnderlyingExposure,
    amountsHidden: Boolean,
    expanded: Boolean,
    onToggle: () -> Unit,
    onOpen: () -> Unit,
) {
    Column {
        Column(
            modifier = Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(HfShape.ControlRadius))
                .clickable(role = Role.Button, onClick = onToggle)
                .semantics(mergeDescendants = true) {
                    contentDescription = listOfNotNull(
                        row.name,
                        row.sector.takeIf { it.isNotBlank() },
                        row.marketCap.takeIf { it.isNotBlank() },
                        "total ${row.totalPct} percent of companies",
                        "direct ${row.directPct} percent",
                        "via funds and ETFs ${row.fundPct} percent",
                    ).joinToString(". ")
                    stateDescription = if (expanded) "Expanded" else "Collapsed"
                }
                .heightIn(min = HfShape.MinTouchTarget)
                .padding(vertical = HfSpace.Md),
        ) {
            Row(verticalAlignment = Alignment.Top) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = row.name,
                        style = HfTextStyles.CardTitle
                            .copy(color = HfColors.Ivory),
                    )
                    Spacer(Modifier.height(HfSpace.Xs))
                    Text(
                        text = listOfNotNull(
                            row.isin ?: "No ISIN",
                            row.sector.takeIf { it.isNotBlank() },
                            row.marketCap.takeIf { it.isNotBlank() },
                        ).joinToString(" · "),
                        style = HfTextStyles.Caption
                            .copy(color = HfColors.MutedSlate),
                    )
                }
                Spacer(Modifier.width(HfSpace.Md))
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "${row.totalPct}%",
                        style = HfTextStyles.Figure
                            .copy(color = HfColors.Ivory),
                        maxLines = 1,
                        softWrap = false,
                    )
                    Text(
                        text = row.totalValue.moneyText(hidden = amountsHidden),
                        style = HfTextStyles.Caption
                            .copy(color = HfColors.MutedSlate),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
            Spacer(Modifier.height(HfSpace.Sm))
            FractionBar(
                fraction = row.totalPct.divide(
                    BigDecimal(100), 6, java.math.RoundingMode.HALF_UP,
                ).toFloat(),
                contentDescription = null,
            )
            Spacer(Modifier.height(HfSpace.Sm))
            Text(
                text = "Direct ${row.directPct}% · Via funds & ETFs " +
                    "${row.fundPct}% · " +
                    if (expanded) "Hide sources" else "Show sources",
                style = HfTextStyles.BodySmall.copy(color = HfColors.Secondary),
            )
        }
        if (expanded) {
            Column(modifier = Modifier.padding(bottom = HfSpace.Md)) {
                KeyValueRow(
                    label = "Direct value",
                    value = row.directValue.moneyText(hidden = amountsHidden),
                )
                Hairline()
                KeyValueRow(
                    label = "Via funds & ETFs",
                    value = row.fundValue.moneyText(hidden = amountsHidden),
                )
                Spacer(Modifier.height(HfSpace.Sm))
                BodyText(
                    when {
                        row.viaNames.isNotEmpty() ->
                            "Held via: ${row.viaNames.joinToString(", ")}."
                        row.directValue.signum() > 0 -> "Direct only."
                        else -> "Source fund not named in the disclosure."
                    },
                )
                row.note?.let {
                    Spacer(Modifier.height(HfSpace.Sm))
                    BodyText(it)
                }
                if (row.directValue.signum() > 0) {
                    Spacer(Modifier.height(HfSpace.Md))
                    ToggleRow(
                        expanded = false,
                        label = "Open holding",
                        onToggle = onOpen,
                    )
                }
            }
        }
        Hairline()
    }
}

@Composable
private fun PlanAuditSection(report: LookThroughReport, amountsHidden: Boolean) {
    Column {
        SectionTitle("Direct vs Regular plan audit")
        Spacer(Modifier.height(HfSpace.Sm))
        if (report.planAudit.isEmpty()) {
            BodyText("No mutual funds in this scope to audit.")
            return@Column
        }
        val directValue = report.planAudit
            .filter { it.planType == PlanType.DIRECT }
            .fold(BigDecimal.ZERO) { acc, row -> acc + row.marketValue }
        BodyText(
            if (amountsHidden) {
                "Regular and Direct totals are hidden with amounts. " +
                    "Extra cost is unknown — expense ratios are not " +
                    "loaded, so no spread is assumed."
            } else {
                "Regular ${report.regularPlanValue.moneyText()} · " +
                    "Direct ${directValue.moneyText()}" +
                    if (report.unknownPlanValue.signum() > 0) {
                        " · Unknown ${report.unknownPlanValue.moneyText()}"
                    } else {
                        ""
                    } +
                    ". Extra cost is unknown — expense ratios are " +
                    "not loaded, so no spread is assumed."
            },
        )
        Spacer(Modifier.height(HfSpace.Md))
        Hairline()
        report.planAudit.forEach { row ->
            val planLabel = when (row.planType) {
                PlanType.REGULAR -> "Regular"
                PlanType.DIRECT -> "Direct"
                PlanType.UNKNOWN -> "Unknown"
            }
            Column(
                modifier = Modifier.fillMaxWidth()
                    .semantics(mergeDescendants = true) {
                        contentDescription = listOfNotNull(
                            row.schemeName,
                            "$planLabel plan",
                            "market value " +
                                row.marketValue.moneyText(hidden = amountsHidden),
                            if (row.planType == PlanType.REGULAR) {
                                "extra cost unknown, expense ratio " +
                                    "not loaded"
                            } else {
                                null
                            },
                            row.terPct?.let { "expense ratio $it percent" },
                        ).joinToString(". ")
                    }
                    .padding(vertical = HfSpace.Md),
            ) {
                Row(verticalAlignment = Alignment.Top) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = row.schemeName,
                            style = HfTextStyles.CardTitle
                                .copy(color = HfColors.Ivory),
                        )
                        Spacer(Modifier.height(HfSpace.Xs))
                        Text(
                            text = listOfNotNull(
                                "$planLabel plan",
                                row.isin ?: "No ISIN",
                                row.terPct?.let { "TER $it%" }
                                    ?: "TER not loaded",
                            ).joinToString(" · "),
                            style = HfTextStyles.Caption
                                .copy(color = if (row.planType == PlanType.REGULAR) {
                                    HfColors.LossRose
                                } else {
                                    HfColors.MutedSlate
                                }),
                        )
                    }
                    Spacer(Modifier.width(HfSpace.Md))
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = row.marketValue.moneyText(hidden = amountsHidden),
                            style = HfTextStyles.Figure
                                .copy(color = HfColors.Ivory),
                            maxLines = 1,
                            softWrap = false,
                        )
                        Text(
                            // Unknown, never an assumed spread.
                            text = "—",
                            style = HfTextStyles.Caption
                                .copy(color = HfColors.MutedSlate),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
            Hairline()
        }
    }
}

@Composable
private fun CountLine(shown: Int, total: Int) {
    Text(
        text = if (shown == total) "$total rows" else "Showing $shown of $total",
        style = HfTextStyles.Caption.copy(color = HfColors.MutedSlate),
    )
}

@Composable
private fun ToggleRow(expanded: Boolean, label: String, onToggle: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .heightIn(min = HfShape.MinTouchTarget)
            .clip(RoundedCornerShape(HfShape.ControlRadius))
            .clickable(role = Role.Button, onClick = onToggle)
            .semantics(mergeDescendants = true) {
                contentDescription = label
                stateDescription = if (expanded) "Expanded" else "Collapsed"
            }
            .padding(vertical = HfSpace.Md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = HfTextStyles.BodySmall.copy(color = HfColors.Champagne),
        )
    }
}

@Composable
private fun FractionBar(fraction: Float?, contentDescription: String?) {
    val clamped = (fraction ?: 0f).coerceIn(0f, 1f)
    Box(
        modifier = Modifier.fillMaxWidth().height(6.dp)
            .clip(RoundedCornerShape(HfShape.BarRadius))
            .background(HfColors.Higher)
            .then(
                if (contentDescription != null) {
                    Modifier.semantics {
                        this.contentDescription = contentDescription
                    }
                } else {
                    Modifier
                },
            ),
    ) {
        if (clamped > 0f) {
            Box(
                modifier = Modifier.fillMaxWidth(clamped).height(6.dp)
                    .clip(RoundedCornerShape(HfShape.BarRadius))
                    .background(HfColors.Champagne),
            )
        }
    }
}

/**
 * Entry row for More / Settings. The shell wires [onClick] to the
 * Look-through route.
 */
@Composable
fun LookThroughEntryRow(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth()
                .heightIn(min = 64.dp)
                .clip(RoundedCornerShape(HfShape.ControlRadius))
                .clickable(role = Role.Button, onClick = onClick)
                .semantics(mergeDescendants = true) {
                    contentDescription = "Look-through. Company exposure " +
                        "underneath your funds, overlap and plan audit"
                }
                .padding(vertical = HfSpace.Md),
            verticalAlignment = Alignment.Top,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Look-through",
                    style = HfTextStyles.CardTitle.copy(color = HfColors.Ivory),
                )
                Spacer(Modifier.height(HfSpace.Xs))
                Text(
                    text = "Company exposure underneath your funds, " +
                        "overlap and plan audit",
                    style = HfTextStyles.Caption
                        .copy(color = HfColors.MutedSlate),
                )
            }
        }
        Hairline()
    }
}

private fun buildReport(
    data: PortfolioData,
    snapshot: PortfolioSnapshot,
    disclosures: Map<String, List<MfDisclosureRow>> = emptyMap(),
    sectorCaps: Map<java.util.UUID, Pair<String?, String?>> = emptyMap(),
): LookThroughReport {
    // Same mapping as summary/LookThroughCard: merge the same instrument
    // across accounts/people in scope; one unpriced row makes the merged
    // value unknown.
    val byInstrument = snapshot.holdings.groupBy { it.instrumentId }
    val holdings = byInstrument.map { (instrumentId, rows) ->
        val first = rows.first()
        val instrument = data.instrumentsById[instrumentId]
        val marketValue = if (rows.any { it.marketValue == null }) {
            null
        } else {
            rows.fold(BigDecimal.ZERO) { acc, r ->
                acc + (r.marketValue ?: BigDecimal.ZERO)
            }
        }
        val kind = when (first.assetClass) {
            AssetClass.MUTUAL_FUND -> LookThroughKind.MUTUAL_FUND
            AssetClass.EQUITY ->
                if (isFundIsin(instrument?.isin)) {
                    LookThroughKind.ETF
                } else {
                    LookThroughKind.EQUITY
                }
            else -> LookThroughKind.OTHER
        }
        LookThroughHolding(
            id = instrumentId.toString(),
            name = first.name,
            isin = instrument?.isin,
            symbol = instrument?.symbol,
            kind = kind,
            marketValue = marketValue,
            sector = sectorCaps[instrumentId]?.first,
            marketCap = sectorCaps[instrumentId]?.second,
            amfiCategory = data.amfiCategories[instrumentId],
            units = rows.fold(BigDecimal.ZERO) { acc, r -> acc + r.quantity },
            allocationLabel = AssetMixGroups.labelFor(first.assetClass),
        )
    }
    return computeLookThrough(
        holdings,
        disclosures = disclosures,
        asOf = snapshot.asOf,
    )
}
