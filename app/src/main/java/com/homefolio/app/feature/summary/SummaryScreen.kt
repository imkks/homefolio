package com.homefolio.app.feature.summary

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.homefolio.app.data.model.AssetMixGroups
import com.homefolio.app.ui.components.AssetBucket
import com.homefolio.app.ui.components.DeltaText
import com.homefolio.app.ui.components.Eyebrow
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HfDialog
import com.homefolio.app.ui.components.HfIcon
import com.homefolio.app.ui.components.HfIcons
import com.homefolio.app.ui.components.HeroCard
import com.homefolio.app.ui.components.RangeSelector
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.HfSpace
import com.homefolio.app.ui.components.HfTextStyles
import com.homefolio.app.ui.components.KeyValueRow
import com.homefolio.app.ui.components.LedgerColumn
import com.homefolio.app.ui.components.LedgerRowData
import com.homefolio.app.ui.components.LedgerTable
import com.homefolio.app.ui.components.LegendDot
import com.homefolio.app.ui.components.LedgerLoadingState
import com.homefolio.app.ui.components.LineChart
import com.homefolio.app.ui.components.PrimaryButton
import com.homefolio.app.ui.components.QuietAction
import com.homefolio.app.ui.components.SecondaryButton
import com.homefolio.app.ui.components.SectionCard
import com.homefolio.app.ui.components.formatSignedPercent
import com.homefolio.app.ui.state.HomefolioStateHolder
import com.homefolio.app.ui.state.dateShortText
import com.homefolio.app.ui.state.label
import com.homefolio.app.ui.state.moneyText
import com.homefolio.app.ui.state.percentPointsText
import com.homefolio.app.ui.state.percentText
import com.homefolio.app.ui.state.toLongRupeesOrNull
import com.homefolio.app.ui.theme.LocalPassbook
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Summary (web Overview, map §4), Passbook. Section order is the
 * web's: hero → freshness → performance → allocation → top holdings
 * + monthly cashflows → movers → allocation table → recent activity,
 * with the margin-notes rail at wide widths. PAN scope and asset
 * bucket live in the shell top bar; this screen renders the scope it
 * is given. Unknown figures render "—", never ₹0; hidden amounts
 * mask every ₹ figure while percents stay visible (web privacy).
 *
 * Not ported here, by decision rather than omission: plugin cards
 * and the update notice are web-server surfaces (⚠ decision in the
 * map); the equity sector/market-cap breakdown needs the fund
 * disclosure pipeline that is not loaded on device yet.
 */
@Composable
fun SummaryScreen(
    state: HomefolioStateHolder,
    onReviewIncomplete: () -> Unit,
    onOpenDataHealth: () -> Unit = onReviewIncomplete,
    bucket: AssetBucket = AssetBucket.All,
    onHoldingClick: (String) -> Unit = {},
    onOpenHoldings: () -> Unit = onReviewIncomplete,
    onOpenTax: () -> Unit = {},
    onOpenLookThrough: () -> Unit = onOpenDataHealth,
    onOpenInbox: () -> Unit = {},
    onBucketChange: (AssetBucket) -> Unit = {},
    onGuide: (String?) -> Unit = {},
    onRestoreBackup: () -> Unit = onOpenInbox,
) {
    val p = LocalPassbook.current
    val data by state.data.collectAsState()
    val snapshot by state.snapshot.collectAsState()
    val loaded by state.loaded.collectAsState()
    val scope by state.scope.collectAsState()
    val amountsHidden by state.amountsHidden.collectAsState()
    val privacy by state.privacy.collectAsState()
    val refresh by state.priceRefresh.collectAsState()
    var showConsentDialog by remember { mutableStateOf(false) }
    var range by rememberSaveable { mutableStateOf("1Y") }
    var measure by rememberSaveable { mutableStateOf(1) } // 0 returns, 1 wealth
    var showAddHolding by remember { mutableStateOf(false) }
    var showBenchmark by rememberSaveable { mutableStateOf(true) }
    var showChartTable by rememberSaveable { mutableStateOf(false) }
    val importState by state.importState.collectAsState()
    val inboxWaiting = if (
        importState.phase ==
        com.homefolio.app.ui.state.ImportPhase.PREVIEW
    ) {
        maxOf(importState.needsReview.size, 1)
    } else {
        0
    }

    val scopeName = state.scopeName(data, scope)
    val holdings = remember(snapshot, bucket) {
        bucketHoldings(snapshot.holdings, bucket)
    }
    val events = remember(data, scope, bucket) {
        scopedBucketEvents(data, scope, bucket)
    }
    // Bucket figures derive from the same rows the rails show, so
    // hero and tables can never disagree. All = snapshot figures.
    val priced = holdings.filter { it.marketValue != null }
    val netWorth: BigDecimal? = if (bucket == AssetBucket.All) {
        snapshot.netWorth
    } else if (priced.isEmpty()) {
        null
    } else {
        priced.fold(BigDecimal.ZERO) { acc, r -> acc + r.marketValue!! }
    }
    val knownCost = priced.filter { it.invested != null }
    val invested: BigDecimal? = if (bucket == AssetBucket.All) {
        snapshot.invested
    } else if (knownCost.isEmpty()) {
        null
    } else {
        knownCost.fold(BigDecimal.ZERO) { acc, r -> acc + r.invested!! }
    }
    val gain: BigDecimal? = if (bucket == AssetBucket.All) {
        snapshot.gain
    } else if (knownCost.isEmpty()) {
        null
    } else {
        knownCost.fold(BigDecimal.ZERO) { acc, r -> acc + (r.gain ?: BigDecimal.ZERO) }
    }
    val gainPercent: BigDecimal? = if (bucket == AssetBucket.All) {
        snapshot.gainPercent
    } else if (gain != null && invested != null && invested.signum() > 0) {
        gain.divide(invested, 6, RoundingMode.HALF_UP).multiply(BigDecimal(100))
    } else {
        null
    }
    val incompleteCount = holdings.count { it.isIncomplete }
    val unpricedCount = holdings.count { it.marketValue == null }
    val unknownCostCount = holdings.count {
        it.invested == null || it.gain == null
    }
    val dayChangeAmount: BigDecimal? = if (bucket == AssetBucket.All) {
        snapshot.dayChangeAmount
    } else {
        holdings.mapNotNull { it.dayChangeAmount }
            .takeIf { it.isNotEmpty() }
            ?.fold(BigDecimal.ZERO, BigDecimal::add)
    }
    val dayChangePercent: BigDecimal? = if (bucket == AssetBucket.All) {
        snapshot.dayChangePercent
    } else if (dayChangeAmount != null && netWorth != null) {
        val previous = netWorth - dayChangeAmount
        if (previous.signum() > 0) {
            dayChangeAmount.divide(previous, 6, RoundingMode.HALF_UP)
        } else {
            null
        }
    } else {
        null
    }

    // Analytics over bucket-filtered events when a bucket is chosen,
    // so the chart scopes with the hero instead of contradicting it.
    val analyticsData = remember(data, bucket, events) {
        if (bucket == AssetBucket.All) data else data.copy(events = events)
    }
    // Keyed + cleared: changing bucket/scope/range/data must never
    // leave the previous figures on screen while rebuilding (or
    // forever, if the rebuild fails).
    val analyticsKey = remember(analyticsData, scope, range, snapshot.asOf) {
        Any()
    }
    var analytics by remember {
        mutableStateOf<Pair<Any, SummaryAnalytics>?>(null)
    }
    LaunchedEffect(analyticsKey) {
        analytics = null
        val built = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            runCatching {
                SummaryAnalyticsBuilder.build(analyticsData, scope, range, snapshot.asOf)
            }.getOrNull()
        }
        if (built != null) analytics = analyticsKey to built
    }
    val perf = analytics?.takeIf { it.first === analyticsKey }?.second
    // Series over the whole ledger: CPU, off Main like the
    // analytics build above (after-Add Summary freeze).
    var series by remember { mutableStateOf<List<Float>>(emptyList()) }
    LaunchedEffect(analyticsData, scope, range) {
        series = emptyList()
        series = kotlinx.coroutines.withContext(
            kotlinx.coroutines.Dispatchers.Default,
        ) {
            runCatching {
                state.investedSeries(analyticsData, scope, range)
            }.getOrDefault(emptyList())
        }
    }
    val pricesAsOf = state.pricesAsOf(data)
    val todayIst = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata"))
    val staleDays = pricesAsOf?.let {
        java.time.temporal.ChronoUnit.DAYS.between(it, todayIst)
    }

    // Margin notes: derived facts, dismiss/snooze kept on device
    // (saved state). Settings→General restore is a later part.
    // Encoded as plain strings so saved-state needs no custom saver:
    // dismissed = "id,id", snoozed = "id:epochDay,id:epochDay".
    var dismissedCsv by rememberSaveable { mutableStateOf("") }
    var snoozedCsv by rememberSaveable { mutableStateOf("") }
    val dismissed = dismissedCsv.split(",").filter { it.isNotEmpty() }.toSet()
    val snoozed = snoozedCsv.split(",").mapNotNull { entry ->
        val parts = entry.split(":")
        if (parts.size == 2) parts[0] to (parts[1].toLongOrNull() ?: 0L) else null
    }.toMap()
    val notes = remember(
        holdings, incompleteCount, staleDays, snapshot, bucket, dismissedCsv, snoozedCsv,
    ) {
        marginNotes(
            holdings = holdings,
            netWorth = netWorth,
            incompleteCount = incompleteCount,
            staleDays = staleDays,
            pricesKnown = pricesAsOf != null,
            xirrLeftOut = if (bucket == AssetBucket.All) snapshot.xirrLeftOut else emptyList(),
            todayEpochDay = todayIst.toEpochDay(),
        ).filter { note ->
            note.id !in dismissed &&
                (snoozed[note.id] ?: Long.MIN_VALUE) <= todayIst.toEpochDay()
        }
    }

    if (showConsentDialog) {
        ConsentDialog(
            onDismiss = { showConsentDialog = false },
            onConfirm = {
                showConsentDialog = false
                state.grantConsentAndRefresh()
            },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(p.surface)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = HfShape.PageMargin, vertical = HfSpace.Lg),
        verticalArrangement = Arrangement.spacedBy(HfSpace.SectionGap),
    ) {
        when {
            !loaded -> LedgerLoadingState("Loading your ledger")
            snapshot.holdings.isEmpty() && data.events.isEmpty() -> {
                // Empty Overview (§13.5): same arch, one primary,
                // quiet doors, no dead third.
                Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Lg)) {
                    HeroCard {
                        Text(
                            text = "Net worth",
                            style = HfTextStyles.BodySmall.copy(color = p.inkMuted),
                        )
                        Spacer(Modifier.height(HfSpace.Sm))
                        Text(
                            text = "—",
                            modifier = Modifier.semantics { heading() },
                            style = HfTextStyles.DisplayFigure.copy(color = p.ink),
                        )
                        Spacer(Modifier.height(HfSpace.Sm))
                        Text(
                            text = "Nothing here yet",
                            style = HfTextStyles.Body.copy(color = p.ink),
                        )
                    }
                    Text(
                        text = "Add a statement and your holdings appear " +
                            "here, priced and reconciled.",
                        style = HfTextStyles.Body.copy(color = p.inkMuted),
                    )
                    PrimaryButton(
                        text = "Add statements",
                        onClick = onOpenInbox,
                    )
                    QuietAction(
                        text = "Add manually",
                        onClick = { showAddHolding = true },
                    )
                    QuietAction(
                        text = "Restore backup",
                        onClick = onRestoreBackup,
                    )
                    QuietAction(
                        text = "Explore sample",
                        onClick = { state.loadSampleData() },
                    )
                }
            }
            holdings.isEmpty() -> {
                // Filtered-empty is a different state from true-empty.
                Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Lg)) {
                    Text(
                        text = "Nothing in $scopeName · ${bucket.label}",
                        modifier = Modifier.semantics { heading() },
                        style = HfTextStyles.ScreenTitle.copy(color = p.ink),
                    )
                    Text(
                        text = "Nothing here is counted as ₹0 — this " +
                            "scope is simply empty.",
                        style = HfTextStyles.Body.copy(color = p.inkMuted),
                    )
                    if (bucket != AssetBucket.All) {
                        PrimaryButton(
                            text = "Clear filter",
                            onClick = { onBucketChange(AssetBucket.All) },
                        )
                    }
                    if (bucket == AssetBucket.Nps) {
                        SecondaryButton(
                            text = "Open NPS in Holdings",
                            onClick = onOpenHoldings,
                        )
                    }
                    QuietAction(
                        text = "Import statements",
                        onClick = onOpenInbox,
                    )
                    QuietAction(
                        text = "Add manually",
                        onClick = { showAddHolding = true },
                    )
                }
            }
            else -> {
                @Composable
                fun MainColumn() {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(HfSpace.SectionGap),
                    ) {
                        // ---- Arch hero (§3): identical both themes,
                        // left-aligned, never cropped. Scope line,
                        // figure, delta, as-of with partial/stale flag.
                        HeroCard {
                            Text(
                                text = "Net worth · $scopeName" +
                                    if (bucket != AssetBucket.All) {
                                        " · ${bucket.label}"
                                    } else {
                                        ""
                                    },
                                style = HfTextStyles.BodySmall.copy(
                                    color = p.inkMuted,
                                ),
                            )
                            Spacer(Modifier.height(HfSpace.Sm))
                            BoxWithConstraints(Modifier.fillMaxWidth()) {
                                val heroText =
                                    netWorth.moneyText(hidden = amountsHidden)
                                // Rolling digits on scope change /
                                // first show only; price sync and
                                // hide-amounts crossfade (MOTION.md).
                                com.homefolio.app.ui.components.RollingFigureText(
                                    text = heroText,
                                    rollKey = "$scopeName|${bucket.name}",
                                    style = rememberFittedTextStyle(
                                        text = heroText,
                                        style = HfTextStyles.DisplayFigure
                                            .copy(color = p.ink),
                                        maxWidth = maxWidth,
                                    ),
                                    contentDescription = when {
                                        netWorth == null ->
                                            "Net worth unknown"
                                        amountsHidden -> "Net worth hidden"
                                        else ->
                                            "Net worth ${netWorth.moneyText()}"
                                    },
                                )
                            }
                            Spacer(Modifier.height(HfSpace.Sm))
                            if (dayChangeAmount != null) {
                                DeltaText(
                                    amount = if (amountsHidden &&
                                        dayChangePercent != null
                                    ) {
                                        null
                                    } else {
                                        dayChangeAmount.toLongRupeesOrNull()
                                    },
                                    percent = dayChangePercent
                                        ?.multiply(BigDecimal(100))?.toDouble(),
                                    suffix = " since previous prices",
                                    hidden = amountsHidden &&
                                        dayChangePercent == null,
                                    style = HfTextStyles.FigureSmall,
                                )
                            } else {
                                Text(
                                    text = "Change since previous prices —",
                                    style = HfTextStyles.BodySmall.copy(
                                        color = p.inkMuted,
                                    ),
                                )
                            }
                            Spacer(Modifier.height(HfSpace.Sm))
                            Text(
                                text = buildString {
                                    append(
                                        "Prices as of " +
                                            (pricesAsOf?.dateShortText()
                                                ?: "no prices stored yet"),
                                    )
                                    if (staleDays != null && staleDays > 1) {
                                        append(" · $staleDays days old")
                                    }
                                    if (unpricedCount > 0) {
                                        append(
                                            " · Partial — excludes " +
                                                "$unpricedCount " +
                                                if (unpricedCount == 1) {
                                                    "holding"
                                                } else {
                                                    "holdings"
                                                },
                                        )
                                    }
                                },
                                style = HfTextStyles.Caption.copy(
                                    color = p.inkMuted,
                                ),
                            )
                        }

                        // ---- Attention: Quality chip above the
                        // chart, then the Inbox line. Two separate
                        // specific lines, never fused (§1).
                        if (incompleteCount > 0 || inboxWaiting > 0) {
                            Column {
                                if (incompleteCount > 0) {
                                    val affected = holdings
                                        .filter { it.isIncomplete }
                                        .mapNotNull { it.marketValue }
                                        .takeIf { it.isNotEmpty() }
                                        ?.fold(
                                            BigDecimal.ZERO,
                                            BigDecimal::add,
                                        )
                                    AttentionRow(
                                        text = "$incompleteCount to fix" +
                                            (affected?.let {
                                                " · " + it.moneyText(
                                                    hidden = amountsHidden,
                                                ) + " affected"
                                            } ?: ""),
                                        onClick = onOpenDataHealth,
                                    )
                                    Hairline()
                                }
                                if (inboxWaiting > 0) {
                                    AttentionRow(
                                        text = if (inboxWaiting == 1) {
                                            "1 review waiting"
                                        } else {
                                            "$inboxWaiting reviews waiting"
                                        },
                                        onClick = onOpenInbox,
                                    )
                                    Hairline()
                                }
                            }
                        }

                        // ---- Chart: scrub readout, one range-chip
                        // component, benchmark in header overflow.
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "Performance",
                                    modifier = Modifier
                                        .weight(1f)
                                        .semantics { heading() },
                                    style = HfTextStyles.SectionTitle
                                        .copy(color = p.ink),
                                )
                                Box {
                                    var chartMenu by remember {
                                        mutableStateOf(false)
                                    }
                                    Box(
                                        modifier = Modifier
                                            .heightIn(
                                                min = HfShape.MinTouchTarget,
                                            )
                                            .clickable {
                                                chartMenu = true
                                            }
                                            .semantics {
                                                contentDescription =
                                                    "Chart options"
                                            }
                                            .padding(horizontal = HfSpace.Sm),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        HfIcon(
                                            icon = HfIcons.overflow,
                                            contentDescription = null,
                                            tint = p.inkMuted,
                                        )
                                    }
                                    DropdownMenu(
                                        expanded = chartMenu,
                                        onDismissRequest = {
                                            chartMenu = false
                                        },
                                    ) {
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    text = if (showBenchmark) {
                                                        "Hide Nifty 50 benchmark"
                                                    } else {
                                                        "Show Nifty 50 benchmark"
                                                    },
                                                    style = HfTextStyles.Body
                                                        .copy(color = p.ink),
                                                )
                                            },
                                            onClick = {
                                                chartMenu = false
                                                showBenchmark = !showBenchmark
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    text = if (measure == 0) {
                                                        "Show wealth growth (₹)"
                                                    } else {
                                                        "Show returns vs Nifty 50"
                                                    },
                                                    style = HfTextStyles.Body
                                                        .copy(color = p.ink),
                                                )
                                            },
                                            onClick = {
                                                chartMenu = false
                                                measure = if (measure == 0) {
                                                    1
                                                } else {
                                                    0
                                                }
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    text = if (showChartTable) {
                                                        "Show as chart"
                                                    } else {
                                                        "Show as table"
                                                    },
                                                    style = HfTextStyles.Body
                                                        .copy(color = p.ink),
                                                )
                                            },
                                            onClick = {
                                                chartMenu = false
                                                showChartTable =
                                                    !showChartTable
                                            },
                                        )
                                    }
                                }
                            }
                            Spacer(Modifier.height(HfSpace.Sm))
                            if (showChartTable) {
                                LedgerTable(
                                    columns = listOf(
                                        LedgerColumn("Date", 104.dp),
                                        LedgerColumn(
                                            "Portfolio value",
                                            128.dp,
                                            alignEnd = true,
                                        ),
                                        LedgerColumn(
                                            "Unpriced",
                                            84.dp,
                                            alignEnd = true,
                                        ),
                                    ),
                                    rows = (perf?.valuePoints ?: emptyList())
                                        .map { point ->
                                            LedgerRowData(
                                                cells = listOf(
                                                    point.date.dateShortText(),
                                                    point.knownValue.moneyText(
                                                        hidden = amountsHidden,
                                                    ),
                                                    point.unpricedHoldingCount
                                                        .toString(),
                                                ),
                                            )
                                        },
                                    compact = true,
                                    emptyText = "No data points available " +
                                        "for this period yet.",
                                    rowsAtOnce = 15,
                                )
                            } else if (measure == 0) {
                                val twr = perf?.twr?.rate
                                val bench = perf?.benchmark?.rate
                                val excess = perf?.excess
                                KeyValueRow(
                                    label = "Your portfolio (time-weighted)",
                                    value = twr?.multiply(BigDecimal(100))
                                        .percentPointsText(
                                            hidden = amountsHidden,
                                        ),
                                    valueColor = when {
                                        twr == null -> p.ink
                                        twr.signum() > 0 -> p.gain
                                        twr.signum() < 0 -> p.loss
                                        else -> p.ink
                                    },
                                )
                                Hairline()
                                if (showBenchmark) {
                                    KeyValueRow(
                                        label = "Nifty 50 proxy",
                                        value = bench
                                            ?.multiply(BigDecimal(100))
                                            .percentPointsText(
                                                hidden = amountsHidden,
                                            ),
                                        valueColor = when {
                                            bench == null -> p.ink
                                            bench.signum() > 0 -> p.gain
                                            bench.signum() < 0 -> p.loss
                                            else -> p.ink
                                        },
                                    )
                                    Hairline()
                                    KeyValueRow(
                                        label = "Difference",
                                        value = excess
                                            ?.multiply(BigDecimal(100))
                                            .percentPointsText()
                                            .let {
                                                if (it == "—") {
                                                    it
                                                } else {
                                                    it.removeSuffix("%") +
                                                        " percentage points"
                                                }
                                            },
                                        valueColor = when {
                                            excess == null -> p.ink
                                            excess.signum() > 0 -> p.gain
                                            excess.signum() < 0 -> p.loss
                                            else -> p.ink
                                        },
                                    )
                                }
                                if (perf != null && perf.hasValueChart) {
                                    Spacer(Modifier.height(HfSpace.Md))
                                    ValueChart(
                                        points = perf.valuePoints,
                                        benchmark = if (showBenchmark) {
                                            perf.benchmarkScaled
                                        } else {
                                            emptyList()
                                        },
                                        amountsHidden = amountsHidden,
                                        contentDescription = "Portfolio " +
                                            "value over ${perf.range}",
                                    )
                                }
                            } else if (perf != null && perf.hasValueChart) {
                                ValueChart(
                                    points = perf.valuePoints,
                                    benchmark = if (showBenchmark) {
                                        perf.benchmarkScaled
                                    } else {
                                        emptyList()
                                    },
                                    amountsHidden = amountsHidden,
                                    contentDescription = "Portfolio value " +
                                        "over ${perf.range}, " +
                                        if (amountsHidden) {
                                            "amounts hidden"
                                        } else {
                                            "now ${netWorth.moneyText()}"
                                        } +
                                        if (perf.hasGaps) {
                                            ". Gaps where no price was stored."
                                        } else {
                                            ""
                                        },
                                )
                                Spacer(Modifier.height(HfSpace.Sm))
                                Row(
                                    verticalAlignment =
                                        Alignment.CenterVertically,
                                ) {
                                    LegendDot(p.chartMain)
                                    Spacer(Modifier.width(HfSpace.Sm))
                                    Text(
                                        text = "Your portfolio",
                                        style = HfTextStyles.Caption
                                            .copy(color = p.inkMuted),
                                    )
                                    if (showBenchmark &&
                                        perf.benchmarkScaled.isNotEmpty()
                                    ) {
                                        Spacer(Modifier.width(HfSpace.Lg))
                                        LegendDot(p.chartCompare)
                                        Spacer(Modifier.width(HfSpace.Sm))
                                        Text(
                                            text = "Nifty 50 proxy",
                                            style = HfTextStyles.Caption
                                                .copy(color = p.inkMuted),
                                        )
                                    }
                                }
                            } else if (bucket == AssetBucket.All &&
                                range in listOf("1M", "6M", "1Y", "ALL")
                            ) {
                                LineChart(
                                    points = series,
                                    contentDescription = "Invested over " +
                                        "$range",
                                )
                                Spacer(Modifier.height(HfSpace.Sm))
                                Text(
                                    text = "Invested over time · value " +
                                        "history builds as prices are stored",
                                    style = HfTextStyles.Caption
                                        .copy(color = p.inkMuted),
                                )
                            } else {
                                Text(
                                    text = "Not enough stored price " +
                                        "history in this bucket yet. " +
                                        "History builds as prices are stored.",
                                    style = HfTextStyles.BodySmall
                                        .copy(color = p.inkMuted),
                                )
                            }
                            Spacer(Modifier.height(HfSpace.Md))
                            RangeSelector(
                                options = listOf("1M", "6M", "1Y", "All"),
                                selected = if (range == "ALL") {
                                    "All"
                                } else {
                                    range
                                },
                                onSelect = {
                                    range = if (it == "All") "ALL" else it
                                },
                            )
                            if (perf != null &&
                                perf.benchmark.rate == null &&
                                privacy.feedConsent.state !=
                                com.homefolio.feeds.ConsentState.GRANTED
                            ) {
                                QuietAction(
                                    text = "Allow price feeds",
                                    contentDescription = "Allow price " +
                                        "feeds to download benchmark history",
                                    onClick = { showConsentDialog = true },
                                )
                            }
                        }

                        // ---- Core four 2×2 (below the fold, §5).
                        val twrRate = perf?.twr?.rate
                        Column {
                            Hairline()
                            Row(Modifier.fillMaxWidth()) {
                                Box(Modifier.weight(1f)) {
                                    HeroStat(
                                        label = "Invested",
                                        value = invested.moneyText(
                                            hidden = amountsHidden,
                                        ),
                                        note = when {
                                            invested == null ->
                                                "Cost unknown"
                                            unknownCostCount > 0 ->
                                                "Partial — " +
                                                    "$unknownCostCount with " +
                                                    "unknown cost excluded"
                                            else -> "Cost of current holdings"
                                        },
                                        onClick = { onGuide("returns-methods") },
                                    )
                                }
                                Box(Modifier.weight(1f)) {
                                    HeroStat(
                                        label = "Unrealised",
                                        value = gain.moneyText(
                                            hidden = amountsHidden,
                                        ) + (gainPercent?.let {
                                            " (${formatSignedPercent(
                                                it.toDouble(),
                                            )})"
                                        } ?: ""),
                                        note = when {
                                            gain == null -> "Cost unknown"
                                            unknownCostCount > 0 ->
                                                "Partial — " +
                                                    "$unknownCostCount with " +
                                                    "unknown cost excluded"
                                            gain.signum() > 0 -> "Above cost"
                                            gain.signum() < 0 -> "Below cost"
                                            else -> "At cost"
                                        },
                                        valueColor = when {
                                            gain == null -> p.ink
                                            gain.signum() > 0 -> p.gain
                                            gain.signum() < 0 -> p.loss
                                            else -> p.ink
                                        },
                                        onClick = { onGuide("returns-methods") },
                                    )
                                }
                            }
                            Hairline()
                            Row(Modifier.fillMaxWidth()) {
                                Box(Modifier.weight(1f)) {
                                    HeroStat(
                                        label = "XIRR",
                                        value = if (
                                            bucket == AssetBucket.All
                                        ) {
                                            snapshot.xirrPercent.percentText(
                                                hidden = amountsHidden,
                                                suffix = if (
                                                    snapshot.xirrAnnualised
                                                ) {
                                                    " a year"
                                                } else {
                                                    ""
                                                },
                                            )
                                        } else {
                                            "—"
                                        },
                                        note = if (
                                            bucket == AssetBucket.All
                                        ) {
                                            if (snapshot.xirrAnnualised) {
                                                "Your money"
                                            } else {
                                                "Under a year"
                                            }
                                        } else {
                                            "Whole portfolio; see All assets"
                                        },
                                        onClick = { onGuide("returns-methods") },
                                    )
                                }
                                Box(Modifier.weight(1f)) {
                                    HeroStat(
                                        label = "TWR",
                                        value = twrRate
                                            ?.multiply(BigDecimal(100))
                                            .percentPointsText(
                                                hidden = amountsHidden,
                                            ) + if (twrRate != null) {
                                            " a year"
                                        } else {
                                            ""
                                        },
                                        note = "Portfolio · $range",
                                        valueColor = when {
                                            twrRate == null -> p.ink
                                            twrRate.signum() > 0 -> p.gain
                                            twrRate.signum() < 0 -> p.loss
                                            else -> p.ink
                                        },
                                        onClick = { onGuide("returns-methods") },
                                    )
                                }
                            }
                            Hairline()
                        }

                        // ---- Freshness + Sync.
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "Prices as of " +
                                    (pricesAsOf?.dateShortText()
                                        ?: "no prices stored yet") +
                                    if (staleDays != null && staleDays > 1) {
                                        " · $staleDays days old"
                                    } else {
                                        ""
                                    },
                                modifier = Modifier.weight(1f),
                                style = HfTextStyles.BodySmall
                                    .copy(color = p.inkMuted),
                            )
                            QuietAction(
                                text = when {
                                    snapshot.isSample ->
                                        "Feeds are off with sample data"
                                    refresh.running -> "Syncing…"
                                    else -> "Sync"
                                },
                                icon = HfIcons.refresh,
                                enabled = !refresh.running &&
                                    !snapshot.isSample,
                                contentDescription = "Sync prices",
                                onClick = {
                                    if (privacy.feedConsent.state ==
                                        com.homefolio.feeds.ConsentState.GRANTED
                                    ) {
                                        state.refreshPrices()
                                    } else {
                                        showConsentDialog = true
                                    }
                                },
                            )
                        }
                        if (refresh.message != null && !snapshot.isSample) {
                            Text(
                                text = refresh.message!!,
                                style = HfTextStyles.BodySmall
                                    .copy(color = p.inkMuted),
                            )
                        }

                        // ---- Allocation ranked rows.
                        val slices = allocationSlices(holdings, netWorth)
                        AllocationCard(
                            slices = slices,
                            total = netWorth,
                            amountsHidden = amountsHidden,
                            onSliceClick = { label ->
                                onBucketChange(
                                    when (label) {
                                        "Mutual funds" ->
                                            AssetBucket.MutualFunds
                                        "Stocks" -> AssetBucket.Stocks
                                        "NPS" -> AssetBucket.Nps
                                        "Fixed & gold" ->
                                            AssetBucket.FixedGold
                                        else -> AssetBucket.All
                                    },
                                )
                                onOpenHoldings()
                            },
                        )

                        // ---- Look-through row.
                        if (bucket == AssetBucket.All) {
                            Column {
                                Hairline()
                                val disclosures by state.mfDisclosures
                                    .collectAsState()
                                val sectorCaps by state.sectorCaps
                                    .collectAsState()
                                LaunchedEffect(Unit) {
                                    state.refreshBulkReferenceData()
                                }
                                LookThroughRow(
                                    data = data,
                                    snapshot = snapshot,
                                    amountsHidden = amountsHidden,
                                    onClick = onOpenLookThrough,
                                    disclosures = disclosures,
                                    sectorCaps = sectorCaps,
                                )
                                Hairline()
                            }
                        }

                        // ---- Movers, top holdings, recent,
                        // cashflows, income (below-fold order, §5).
                        MoversCards(
                            holdings = holdings,
                            amountsHidden = amountsHidden,
                            onHoldingClick = onHoldingClick,
                            onAllHoldings = onOpenHoldings,
                            onTaxHarvesting = onOpenTax,
                            onLookThrough = onOpenLookThrough,
                        )

                        TopHoldingsCard(
                            holdings = holdings,
                            netWorth = netWorth,
                            amountsHidden = amountsHidden,
                            onHoldingClick = onHoldingClick,
                            onAllHoldings = onOpenHoldings,
                        )

                        RecentActivityCard(
                            data = data,
                            events = events,
                            amountsHidden = amountsHidden,
                            onHoldingClick = onHoldingClick,
                            onOpenLedger = onOpenHoldings,
                        )

                        CashflowsCard(
                            events = events,
                            asOf = snapshot.asOf,
                            amountsHidden = amountsHidden,
                        )

                        IncomeCard(
                            data = if (bucket == AssetBucket.All) {
                                data
                            } else {
                                data.copy(events = events)
                            },
                            snapshot = snapshot,
                            scope = scope,
                            amountsHidden = amountsHidden,
                        )
                        QuietAction(
                            text = "Income and tax",
                            onClick = onOpenTax,
                        )
                    }
                }

                @Composable
                fun NotesRail() {
                    // Incomplete/stale live in the Quality chip;
                    // notes keep concentration and XIRR left-out.
                    MarginNotesCard(
                        notes = notes.filter {
                            it.id == "concentration" ||
                                it.id == "xirr-left-out"
                        },
                        onNoteLink = { note ->
                            when (note.id) {
                                "incomplete", "stale-prices", "no-prices" ->
                                    onOpenDataHealth()
                                "concentration" -> onOpenLookThrough()
                                else -> onOpenDataHealth()
                            }
                        },
                        onSnooze = { note ->
                            snoozedCsv = (snoozed +
                                (note.id to todayIst.toEpochDay() + 14))
                                .entries.joinToString(",") { "${it.key}:${it.value}" }
                        },
                        onDismiss = { note ->
                            dismissedCsv = (dismissed + note.id).joinToString(",")
                        },
                    )
                }

                Column(
                    verticalArrangement = Arrangement.spacedBy(
                        HfSpace.SectionGap,
                    ),
                ) {
                    MainColumn()
                    NotesRail()
                }
            }
        }
    }

    if (showAddHolding) {
        com.homefolio.app.feature.manual.AddHoldingFormDialog(
            state = state,
            data = data,
            onDismiss = { showAddHolding = false },
            onSaved = { showAddHolding = false },
        )
    }
}

@Composable
private fun HeroStat(
    label: String,
    value: String,
    note: String,
    valueColor: androidx.compose.ui.graphics.Color? = null,
    onClick: () -> Unit = {},
) {
    val p = LocalPassbook.current
    Column(
        Modifier
            .clickable { onClick() }
            .semantics(mergeDescendants = true) {
                contentDescription = "$label $value. $note. Open guide."
            }
            .padding(vertical = HfSpace.Md, horizontal = HfSpace.Sm),
    ) {
        Eyebrow(label)
        Spacer(Modifier.height(HfSpace.Xs))
        Text(
            text = value,
            style = HfTextStyles.Figure.copy(color = valueColor ?: p.ink),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = note,
            style = HfTextStyles.Caption.copy(color = p.inkMuted),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun allocationSlices(
    holdings: List<com.homefolio.app.data.model.HoldingRow>,
    netWorth: BigDecimal?,
): List<AllocationSlice> {
    val priced = holdings.filter { it.marketValue != null }
    if (priced.isEmpty() || netWorth == null || netWorth.signum() <= 0) {
        return emptyList()
    }
    val byLabel = priced.groupBy { AssetMixGroups.labelFor(it.assetClass) }
    return AssetMixGroups.groups.mapNotNull { (label, _) ->
        val rows = byLabel[label] ?: return@mapNotNull null
        val value = rows.fold(BigDecimal.ZERO) { acc, r -> acc + r.marketValue!! }
        val known = rows.filter { it.invested != null }
        AllocationSlice(
            label = label,
            value = value,
            sharePercent = value.divide(netWorth, 6, RoundingMode.HALF_UP)
                .multiply(BigDecimal(100)),
            invested = if (known.size == rows.size) {
                known.fold(BigDecimal.ZERO) { acc, r -> acc + r.invested!! }
            } else {
                null
            },
            gain = if (known.size == rows.size &&
                rows.all { it.gain != null }
            ) {
                rows.fold(BigDecimal.ZERO) { acc, r -> acc + r.gain!! }
            } else {
                null
            },
        )
    }.sortedByDescending { it.value }
}

private fun marginNotes(
    holdings: List<com.homefolio.app.data.model.HoldingRow>,
    netWorth: BigDecimal?,
    incompleteCount: Int,
    staleDays: Long?,
    pricesKnown: Boolean,
    xirrLeftOut: List<String>,
    todayEpochDay: Long,
): List<MarginNote> {
    val notes = mutableListOf<MarginNote>()
    if (incompleteCount > 0) {
        notes += MarginNote(
            id = "incomplete",
            title = "$incompleteCount holding${if (incompleteCount == 1) "" else "s"} incomplete",
            body = "Totals exclude unknown values, never count them as ₹0. " +
                "Fix price, cost or date gaps in Quality.",
            warning = true,
            linkLabel = "Fix in Quality →",
        )
    }
    if (!pricesKnown) {
        notes += MarginNote(
            id = "no-prices",
            title = "No prices stored yet",
            body = "Sync feeds to value holdings; until then figures show —.",
            warning = true,
            linkLabel = "Open Quality →",
        )
    } else if (staleDays != null && staleDays > 3) {
        notes += MarginNote(
            id = "stale-prices",
            title = "Prices are $staleDays days old",
            body = "Net worth uses the latest stored prices. Sync feeds " +
                "for current values.",
            warning = true,
            linkLabel = "Open Quality →",
        )
    }
    val top = holdings.filter { it.marketValue != null }
        .maxByOrNull { it.marketValue!! }
    if (top != null && netWorth != null && netWorth.signum() > 0) {
        val weight = top.marketValue!!.divide(netWorth, 4, RoundingMode.HALF_UP)
        if (weight >= BigDecimal("0.30")) {
            notes += MarginNote(
                id = "concentration",
                title = "One holding is ${weight.multiply(BigDecimal(100))
                    .percentPointsText(decimals = 0).removePrefix("+")} of net worth",
                body = "${top.name} dominates this scope. Look-through shows " +
                    "what sits underneath your funds.",
                warning = false,
                linkLabel = "Overlap & risk →",
            )
        }
    }
    xirrLeftOut.firstOrNull()?.let { reason ->
        notes += MarginNote(
            id = "xirr-left-out",
            title = "Left out of XIRR",
            body = reason,
            warning = false,
        )
    }
    return notes
}

internal fun String.toBigDecimalOrNull(): BigDecimal? =
    trim().replace(",", "").takeIf { it.isNotEmpty() }
        ?.let { runCatching { BigDecimal(it) }.getOrNull() }

/**
 * Dividend/interest income for the current FY (core:ledger
 * IncomeAnalytics). Shown only when income exists; undated and
 * non-rupee income is counted in the caption, never dropped.
 */
@Composable
private fun IncomeCard(
    data: com.homefolio.app.data.model.PortfolioData,
    snapshot: com.homefolio.app.data.model.PortfolioSnapshot,
    scope: com.homefolio.model.PanScope,
    amountsHidden: Boolean,
) {
    val p = LocalPassbook.current
    val fyStartYear = if (snapshot.asOf.monthValue >= 4) {
        snapshot.asOf.year
    } else {
        snapshot.asOf.year - 1
    }
    val report = remember(data, scope, fyStartYear) {
        runCatching {
            com.homefolio.ledger.IncomeAnalytics.report(
                events = data.events,
                fyStartYear = fyStartYear,
                scope = scope,
                instruments = data.instrumentsById,
            )
        }.getOrNull()
    } ?: return
    if (report.totalIncome.signum() == 0 &&
        report.undatedCount == 0 && report.nonInrCount == 0 &&
        report.unknownAmountCount == 0
    ) {
        return
    }
    SectionCard {
        Text(
            text = "Income · ${report.financialYearLabel}",
            modifier = Modifier.semantics { heading() },
            style = HfTextStyles.CardTitle.copy(color = p.ink),
        )
        Spacer(Modifier.height(HfSpace.Sm))
        val incomeLeftOut = report.undatedCount + report.nonInrCount +
            report.unknownAmountCount
        KeyValueRow(
            label = "Dividends",
            supporting = if (incomeLeftOut > 0 &&
                report.totalDividend.signum() != 0
            ) {
                "Partial — see note below"
            } else {
                null
            },
            value = if (incomeLeftOut > 0 &&
                report.totalDividend.signum() == 0
            ) {
                "—"
            } else {
                report.totalDividend.moneyText(hidden = amountsHidden)
            },
        )
        Hairline()
        KeyValueRow(
            label = "Interest",
            supporting = listOfNotNull(
                report.sgbInterest.takeIf { it.signum() > 0 }
                    ?.let { "SGB ${it.moneyText(hidden = amountsHidden)}" },
                report.ppfInterest.takeIf { it.signum() > 0 }
                    ?.let { "PPF ${it.moneyText(hidden = amountsHidden)}" },
                report.epfInterest.takeIf { it.signum() > 0 }
                    ?.let { "EPF ${it.moneyText(hidden = amountsHidden)}" },
                report.otherInterest.takeIf { it.signum() > 0 }
                    ?.let { "Other ${it.moneyText(hidden = amountsHidden)}" },
            ).joinToString(" · ").ifEmpty { null },
            value = if (incomeLeftOut > 0 &&
                report.grossInterest.signum() == 0
            ) {
                "—"
            } else {
                report.grossInterest.moneyText(hidden = amountsHidden)
            },
        )
        if (report.undatedCount > 0 || report.nonInrCount > 0 ||
            report.unknownAmountCount > 0
        ) {
            Spacer(Modifier.height(HfSpace.Sm))
            Text(
                text = listOfNotNull(
                    report.undatedCount.takeIf { it > 0 }
                        ?.let { "$it undated income entr${if (it == 1) "y" else "ies"} not in this FY" },
                    report.nonInrCount.takeIf { it > 0 }
                        ?.let { "$it non-rupee income entr${if (it == 1) "y" else "ies"} left out" },
                    report.unknownAmountCount.takeIf { it > 0 }
                        ?.let { "$it reinvested dividend${if (it == 1) "" else "s"} with unknown amount left out" },
                ).joinToString(" · "),
                style = HfTextStyles.Caption.copy(color = p.inkMuted),
            )
        }
    }
}

@Composable
private fun ConsentDialog(onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val p = LocalPassbook.current
    HfDialog(
        onDismissRequest = onDismiss,
        title = "Allow price feeds?",
        confirmText = "Allow and refresh",
        onConfirm = onConfirm,
        dismissText = "Not now",
    ) {
        Text(
            text = "Homefolio downloads public price files from AMFI, " +
                "NSE and BSE — those requests send nothing about you. " +
                "Only when a bulk file has no price for a holding you " +
                "own does it ask mfapi.in (mutual funds) or Yahoo " +
                "Finance (shares), sending only that fund or share " +
                "code — never your PAN, holdings or amounts. You can " +
                "switch those per-holding lookups off in Privacy " +
                "centre, where every request is listed (newest 500 " +
                "kept). NPS prices stay off unless you switch them on.",
            style = HfTextStyles.BodySmall.copy(color = p.inkMuted),
        )
    }
}
