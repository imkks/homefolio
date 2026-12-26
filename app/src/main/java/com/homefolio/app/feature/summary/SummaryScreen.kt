package com.homefolio.app.feature.summary

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.homefolio.app.ui.components.ArchMark
import com.homefolio.app.ui.components.DeltaText
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HeroCard
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfIcon
import com.homefolio.app.ui.components.HfIcons
import com.homefolio.app.ui.components.HfMotion
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.HfSpace
import com.homefolio.app.ui.components.HfTextStyles
import com.homefolio.app.ui.components.HideAmountsButton
import com.homefolio.app.ui.components.KeyValueRow
import com.homefolio.app.ui.components.LegendDot
import com.homefolio.app.ui.components.LineChart
import com.homefolio.app.ui.components.PrimaryButton
import com.homefolio.app.ui.components.QuietAction
import com.homefolio.app.ui.components.RangeSelector
import com.homefolio.app.ui.components.ScopeChips
import com.homefolio.app.ui.components.ScreenHeader
import com.homefolio.app.ui.components.SecondaryButton
import com.homefolio.app.ui.components.SectionCard
import com.homefolio.app.ui.components.SectionHeader
import com.homefolio.app.ui.components.hfEntrance
import com.homefolio.app.ui.state.HomefolioStateHolder
import com.homefolio.app.ui.state.dateShortText
import com.homefolio.app.ui.state.dateText
import com.homefolio.app.ui.state.label
import com.homefolio.app.ui.state.moneyText
import com.homefolio.app.ui.state.percentPointsText
import com.homefolio.app.ui.state.percentText
import com.homefolio.app.ui.state.toLongRupeesOrNull
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Summary, wired to the repository snapshot for the shared Family/PAN
 * scope. Every figure is derived (FIFO projection + valuation + XIRR);
 * unknown values render as "—" and hidden amounts as masked.
 *
 * This is the moment screen: the net-worth serif figure and the crafted
 * champagne chart carry the richness, everything around them stays quiet.
 */
@Composable
fun SummaryScreen(
    state: HomefolioStateHolder,
    onReviewIncomplete: () -> Unit,
    // Data Health centre entry from the quality row below. Defaults to
    // the holdings review so the row is never a dead button before the
    // shell wires the Data health route.
    onOpenDataHealth: () -> Unit = onReviewIncomplete,
) {
    val data by state.data.collectAsState()
    val snapshot by state.snapshot.collectAsState()
    val loaded by state.loaded.collectAsState()
    val scope by state.scope.collectAsState()
    val scopeId by state.scopeId.collectAsState()
    val amountsHidden by state.amountsHidden.collectAsState()
    val privacy by state.privacy.collectAsState()
    val refresh by state.priceRefresh.collectAsState()
    var showConsentDialog by remember { mutableStateOf(false) }
    var range by remember { mutableStateOf("1Y") }
    var showAddHolding by remember { mutableStateOf(false) }

    val scopeName = state.scopeName(data, scope)
    val series = remember(data, scope, range) { state.investedSeries(data, scope, range) }

    // Value history + TWR + benchmark, derived off the main thread.
    // Crash-safety: a failure leaves the previous analytics (or the
    // invested chart fallback) on screen, never a crashed Summary.
    var analytics by remember { mutableStateOf<SummaryAnalytics?>(null) }
    LaunchedEffect(data, scope, range, snapshot.asOf) {
        val built = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            runCatching {
                SummaryAnalyticsBuilder.build(data, scope, range, snapshot.asOf)
            }.getOrNull()
        }
        if (built != null) analytics = built
    }

    // The figure tweens between scopes in 300ms; first paint shows the
    // real value at once, and hidden amounts never animate.
    var displayedNetWorth by remember { mutableStateOf(snapshot.netWorth) }
    LaunchedEffect(snapshot.netWorth, amountsHidden) {
        if (amountsHidden) {
            displayedNetWorth = snapshot.netWorth
            return@LaunchedEffect
        }
        val start = displayedNetWorth
        val target = snapshot.netWorth
        if (start.compareTo(target) == 0) return@LaunchedEffect
        Animatable(0f).animateTo(
            targetValue = 1f,
            animationSpec = tween(300, easing = HfMotion.Easing),
        ) {
            displayedNetWorth =
                start + (target - start) * BigDecimal.valueOf(value.toDouble())
        }
        displayedNetWorth = target
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(HfColors.Background),
    ) {
        ScreenHeader(
            title = "Homefolio",
            showArchMark = true,
            trailing = {
                HideAmountsButton(
                    hidden = amountsHidden,
                    onToggle = { state.toggleAmountsHidden() },
                )
            },
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(vertical = HfSpace.Md),
            verticalArrangement = Arrangement.spacedBy(HfSpace.Lg),
        ) {
            ScopeChips(
                options = state.scopeOptions(data),
                selectedId = scopeId,
                onSelect = { state.selectScopeId(it) },
            )
            val pricesAsOf = state.pricesAsOf(data)
            val todayIst = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata"))
            val staleDays = pricesAsOf?.let {
                java.time.temporal.ChronoUnit.DAYS.between(it, todayIst)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = HfShape.PageMargin),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = buildString {
                        append(
                            if (pricesAsOf != null) {
                                "Prices as of ${pricesAsOf.dateShortText()}"
                            } else {
                                "Prices as of ${snapshot.asOf.dateShortText()}"
                            },
                        )
                        if (snapshot.isSample) {
                            append(" · Sample data")
                        } else if (staleDays != null && staleDays > 1) {
                            append(" · $staleDays days old")
                        }
                    },
                    modifier = Modifier.weight(1f),
                    style = HfTextStyles.BodySmall.copy(color = HfColors.MutedSlate),
                )
                QuietAction(
                    text = if (refresh.running) "Refreshing" else "Refresh",
                    icon = HfIcons.refresh,
                    enabled = !refresh.running,
                    contentDescription = "Refresh prices",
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
                    modifier = Modifier.padding(horizontal = HfShape.PageMargin),
                    style = HfTextStyles.BodySmall.copy(color = HfColors.Secondary),
                )
            }
            if (showConsentDialog) {
                AlertDialog(
                    onDismissRequest = { showConsentDialog = false },
                    containerColor = HfColors.Raised,
                    shape = RoundedCornerShape(HfShape.CardRadius),
                    title = {
                        Text(
                            text = "Allow price feeds?",
                            style = HfTextStyles.SectionTitle.copy(color = HfColors.Ivory),
                        )
                    },
                    text = {
                        Text(
                            text = "Homefolio downloads bulk public files — AMFI " +
                                "mutual fund NAVs and NSE closing prices — plus " +
                                "Nifty 50 benchmark history under one fixed public " +
                                "scheme code, the same for every user. Nothing " +
                                "about you is sent: no PAN, holdings or amounts. " +
                                "Every request is listed in Privacy centre. " +
                                "Per-holding lookups stay off unless you turn " +
                                "them on there.",
                            style = HfTextStyles.BodySmall.copy(color = HfColors.Secondary),
                        )
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                showConsentDialog = false
                                state.grantConsentAndRefresh()
                            },
                            modifier = Modifier.heightIn(min = HfShape.MinTouchTarget),
                        ) {
                            Text(
                                "Allow and refresh",
                                style = HfTextStyles.Label.copy(color = HfColors.Champagne),
                            )
                        }
                    },
                    dismissButton = {
                        TextButton(
                            onClick = { showConsentDialog = false },
                            modifier = Modifier.heightIn(min = HfShape.MinTouchTarget),
                        ) {
                            Text(
                                "Not now",
                                style = HfTextStyles.Label.copy(color = HfColors.Secondary),
                            )
                        }
                    },
                )
            }

            Column(
                modifier = Modifier.padding(horizontal = HfShape.PageMargin),
                verticalArrangement = Arrangement.spacedBy(HfSpace.Lg),
            ) {
                if (snapshot.holdings.isEmpty()) {
                    SectionCard(modifier = Modifier.hfEntrance()) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            ArchMark(modifier = Modifier.size(40.dp))
                            Spacer(Modifier.height(HfSpace.Lg))
                            Text(
                                text = if (loaded) "Nothing here yet" else "Loading your ledger",
                                style = HfTextStyles.SectionTitle.copy(color = HfColors.Ivory),
                            )
                            Spacer(Modifier.height(HfSpace.Sm))
                            Text(
                                text = "Add a holding by hand, import a statement from the " +
                                    "Inbox, or explore the sample family portfolio. " +
                                    "Everything stays on this phone.",
                                style = HfTextStyles.Body.copy(color = HfColors.Secondary),
                            )
                        }
                        Spacer(Modifier.height(HfSpace.Lg))
                        PrimaryButton(
                            text = "Add a holding manually",
                            onClick = { showAddHolding = true },
                        )
                        Spacer(Modifier.height(HfSpace.Md))
                        SecondaryButton(
                            text = "Explore sample data",
                            onClick = { state.loadSampleData() },
                        )
                    }
                } else {
                    // Net worth hero: double-arch top, serif figure, one chart.
                    HeroCard(modifier = Modifier.hfEntrance()) {
                        Text(
                            text = "Net worth · $scopeName",
                            style = HfTextStyles.BodySmall.copy(color = HfColors.Secondary),
                        )
                        Spacer(Modifier.height(HfSpace.Sm))
                        Text(
                            text = displayedNetWorth.moneyText(hidden = amountsHidden),
                            modifier = Modifier.semantics {
                                contentDescription = if (amountsHidden) {
                                    "Net worth hidden"
                                } else {
                                    "Net worth ${snapshot.netWorth.moneyText()}"
                                }
                            },
                            style = HfTextStyles.DisplayFigure.copy(color = HfColors.Ivory),
                        )
                        Spacer(Modifier.height(HfSpace.Sm))
                        if (snapshot.dayChangeAmount != null) {
                            DeltaText(
                                amount = snapshot.dayChangeAmount.toLongRupeesOrNull(),
                                percent = snapshot.dayChangePercent
                                    ?.multiply(BigDecimal(100))
                                    ?.toDouble(),
                                suffix = " today",
                                hidden = amountsHidden,
                            )
                        } else {
                            Text(
                                text = "Day change —",
                                style = HfTextStyles.Body.copy(color = HfColors.MutedSlate),
                            )
                        }
                        Spacer(Modifier.height(HfSpace.Xl))
                        // Never show another scope/range's figures while
                        // the current ones are being derived.
                        val currentAnalytics = analytics
                            ?.takeIf { it.scope == scope && it.range == range }
                        if (currentAnalytics != null && currentAnalytics.hasValueChart) {
                            ValueChart(
                                points = currentAnalytics.valuePoints,
                                benchmark = currentAnalytics.benchmarkScaled,
                                contentDescription = "Portfolio value over " +
                                    "${currentAnalytics.range}, " +
                                    if (amountsHidden) {
                                        "amounts hidden"
                                    } else {
                                        "now ${snapshot.netWorth.moneyText()}"
                                    } +
                                    if (currentAnalytics.hasGaps) {
                                        ". Gaps where no price was stored."
                                    } else {
                                        ""
                                    },
                            )
                            Spacer(Modifier.height(HfSpace.Sm))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                LegendDot(HfColors.Champagne)
                                Spacer(Modifier.width(HfSpace.Sm))
                                Text(
                                    text = "Your portfolio",
                                    style = HfTextStyles.Caption.copy(
                                        color = HfColors.Secondary,
                                    ),
                                )
                                if (currentAnalytics.benchmarkScaled.isNotEmpty()) {
                                    Spacer(Modifier.width(HfSpace.Lg))
                                    LegendDot(HfColors.SegmentSlate)
                                    Spacer(Modifier.width(HfSpace.Sm))
                                    Text(
                                        text = "Nifty 50 proxy",
                                        style = HfTextStyles.Caption.copy(
                                            color = HfColors.Secondary,
                                        ),
                                    )
                                }
                            }
                            Spacer(Modifier.height(HfSpace.Xs))
                            Text(
                                text = "Portfolio value from stored prices · " +
                                    "${currentAnalytics.from.dateShortText()} – " +
                                    "${currentAnalytics.to.dateShortText()}" +
                                    if (currentAnalytics.hasGaps) {
                                        " · gaps where no price was stored"
                                    } else {
                                        ""
                                    },
                                style = HfTextStyles.Caption.copy(color = HfColors.MutedSlate),
                            )
                        } else {
                            // Not enough stored price history yet: the
                            // invested line is the honest chart, labelled so.
                            LineChart(
                                points = series,
                                contentDescription = "Invested over $range, " +
                                    if (amountsHidden) {
                                        "amounts hidden"
                                    } else {
                                        "now ${snapshot.invested.moneyText()} invested"
                                    },
                            )
                            Spacer(Modifier.height(HfSpace.Sm))
                            Text(
                                text = "Invested over time · value history builds " +
                                    "as prices are stored",
                                style = HfTextStyles.Caption.copy(color = HfColors.MutedSlate),
                            )
                        }
                        Spacer(Modifier.height(HfSpace.Md))
                        Hairline()
                        RangeSelector(
                            options = SummaryAnalyticsBuilder.RANGES,
                            selected = range,
                            onSelect = { range = it },
                        )
                    }

                    // Invested / gain / returns, all derived from the ledger.
                    SectionCard(
                        modifier = Modifier.hfEntrance(delayMillis = 40),
                        contentPadding = PaddingValues(
                            horizontal = HfSpace.CardPadding,
                            vertical = HfSpace.Sm,
                        ),
                    ) {
                        KeyValueRow(
                            label = "Invested",
                            value = snapshot.invested.moneyText(hidden = amountsHidden),
                        )
                        Hairline()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = HfSpace.Md),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Gain",
                                modifier = Modifier.weight(1f),
                                style = HfTextStyles.Body.copy(color = HfColors.Secondary),
                            )
                            Spacer(Modifier.width(HfSpace.Lg))
                            if (snapshot.gain != null) {
                                DeltaText(
                                    amount = snapshot.gain.toLongRupeesOrNull(),
                                    percent = snapshot.gainPercent?.toDouble(),
                                    hidden = amountsHidden,
                                    fontSize = 16,
                                )
                            } else {
                                Text(
                                    text = "—",
                                    style = HfTextStyles.Figure.copy(color = HfColors.Ivory),
                                )
                            }
                        }
                        Hairline()
                        KeyValueRow(
                            label = "Your money (XIRR)",
                            value = snapshot.xirrPercent.percentText(
                                hidden = amountsHidden,
                                suffix = " p.a.",
                            ),
                        )
                        Hairline()
                        KeyValueRow(
                            label = "Holdings",
                            value = buildString {
                                append(snapshot.holdings.size)
                                if (snapshot.incompleteCount > 0) {
                                    append(" · ${snapshot.incompleteCount} incomplete")
                                }
                            },
                            valueSerif = false,
                        )
                    }

                    // Performance: TWR vs Nifty 50 proxy over the selected
                    // range, aligned to the same actual window. Unknown
                    // stays "—" with the reason in plain words below.
                    SectionCard(
                        modifier = Modifier.hfEntrance(delayMillis = 60),
                        contentPadding = PaddingValues(
                            horizontal = HfSpace.CardPadding,
                            vertical = HfSpace.Sm,
                        ),
                    ) {
                        val perf = analytics
                            ?.takeIf { it.scope == scope && it.range == range }
                        val twrRate = perf?.twr?.rate
                        val benchmarkRate = perf?.benchmark?.rate
                        val excessRate = perf?.excess
                        Spacer(Modifier.height(HfSpace.Md))
                        SectionHeader("Performance · ${perf?.range ?: range}")
                        KeyValueRow(
                            label = "Your portfolio (time-weighted)",
                            value = twrRate
                                ?.multiply(BigDecimal(100))
                                .percentPointsText(hidden = amountsHidden),
                            valueColor = when {
                                twrRate == null -> HfColors.Ivory
                                twrRate.signum() < 0 -> HfColors.LossRose
                                else -> HfColors.Champagne
                            },
                        )
                        Hairline()
                        KeyValueRow(
                            label = "Nifty 50 proxy",
                            value = benchmarkRate
                                ?.multiply(BigDecimal(100))
                                .percentPointsText(hidden = amountsHidden),
                            valueColor = when {
                                benchmarkRate == null -> HfColors.Ivory
                                benchmarkRate.signum() < 0 -> HfColors.LossRose
                                else -> HfColors.Champagne
                            },
                        )
                        Hairline()
                        KeyValueRow(
                            label = "Difference",
                            value = if (amountsHidden) {
                                "•••••"
                            } else {
                                excessRate
                                    ?.multiply(BigDecimal(100))
                                    .percentPointsText()
                                    .let { if (it == "—") it else it.removeSuffix("%") + " pts" }
                            },
                            valueColor = when {
                                excessRate == null -> HfColors.Ivory
                                excessRate.signum() < 0 -> HfColors.LossRose
                                else -> HfColors.Champagne
                            },
                        )
                        Spacer(Modifier.height(HfSpace.Sm))
                        Text(
                            text = performanceCaption(
                                perf = perf,
                                consentGranted = privacy.feedConsent.state ==
                                    com.homefolio.feeds.ConsentState.GRANTED,
                            ),
                            style = HfTextStyles.Caption.copy(color = HfColors.MutedSlate),
                        )
                        if (perf != null && perf.benchmark.rate == null &&
                            privacy.feedConsent.state !=
                            com.homefolio.feeds.ConsentState.GRANTED
                        ) {
                            Spacer(Modifier.height(HfSpace.Sm))
                            QuietAction(
                                text = "Allow price feeds",
                                contentDescription = "Allow price feeds to download " +
                                    "benchmark history",
                                onClick = { showConsentDialog = true },
                            )
                        }
                        Spacer(Modifier.height(HfSpace.Md))
                    }

                    // Asset mix: one stacked bar (ivory, champagne, slate,
                    // mauve) with a ranked legend, never a second chart.
                    if (snapshot.assetMix.isNotEmpty()) {
                        SectionCard(modifier = Modifier.hfEntrance(delayMillis = 80)) {
                            SectionHeader("Asset mix")
                            Spacer(Modifier.height(HfSpace.Lg))
                            val segmentColors = listOf(
                                HfColors.SegmentIvory,
                                HfColors.Champagne,
                                HfColors.SegmentSlate,
                                HfColors.SegmentMauve,
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(HfSpace.Md)
                                    .clip(RoundedCornerShape(HfSpace.Xs))
                                    .semantics {
                                        contentDescription = "Asset mix: " +
                                            snapshot.assetMix.joinToString(", ") { slice ->
                                                "${slice.label} " +
                                                    "${slice.sharePercent.setScale(0, RoundingMode.HALF_UP)} percent"
                                            }
                                    },
                                horizontalArrangement = Arrangement.spacedBy(HfSpace.Xs),
                            ) {
                                snapshot.assetMix.forEachIndexed { index, slice ->
                                    Box(
                                        modifier = Modifier
                                            .weight(slice.sharePercent.toFloat().coerceAtLeast(0.1f))
                                            .height(HfSpace.Md)
                                            .background(segmentColors[index % segmentColors.size]),
                                    )
                                }
                            }
                            Spacer(Modifier.height(HfSpace.Lg))
                            snapshot.assetMix.chunked(2).forEach { pair ->
                                Row(modifier = Modifier.fillMaxWidth()) {
                                    pair.forEach { slice ->
                                        val index = snapshot.assetMix.indexOf(slice)
                                        Row(
                                            modifier = Modifier
                                                .weight(1f)
                                                .padding(vertical = HfSpace.Xs),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            LegendDot(segmentColors[index % segmentColors.size])
                                            Spacer(Modifier.width(HfSpace.Sm))
                                            Text(
                                                text = slice.label,
                                                modifier = Modifier.weight(1f),
                                                style = HfTextStyles.BodySmall.copy(
                                                    color = HfColors.Secondary,
                                                ),
                                            )
                                            Text(
                                                text = slice.sharePercent
                                                    .percentPointsText(decimals = 0)
                                                    .removePrefix("+"),
                                                style = HfTextStyles.FigureSmall.copy(
                                                    color = HfColors.Ivory,
                                                    fontSize = HfTextStyles.BodySmall.fontSize,
                                                ),
                                            )
                                        }
                                    }
                                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }

                    // Data-quality note with a Data health action. Always
                    // shown: tax classification, identifiers and duplicates
                    // can need review even when every holding is complete.
                    SectionCard(modifier = Modifier.hfEntrance(delayMillis = 120)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            HfIcon(
                                icon = HfIcons.shield,
                                contentDescription = null,
                                tint = if (snapshot.incompleteCount > 0) {
                                    HfColors.LossRose
                                } else {
                                    HfColors.Champagne
                                },
                            )
                            Spacer(Modifier.width(HfSpace.Md))
                            Text(
                                text = if (snapshot.incompleteCount > 0) {
                                    val reasons = snapshot.holdings
                                        .filter { it.isIncomplete }
                                        .flatMap { it.quality.reasons }
                                        .distinct()
                                        .joinToString(", ") { it.label() }
                                    "Incomplete — ${snapshot.incompleteCount} " +
                                        if (snapshot.incompleteCount == 1) {
                                            "holding needs attention"
                                        } else {
                                            "holdings need attention"
                                        } +
                                        if (reasons.isNotEmpty()) " ($reasons)." else "." +
                                        " Totals exclude unknown values, never count them as ₹0."
                                } else {
                                    "Complete — every holding has a purchase date, cost and price."
                                },
                                modifier = Modifier.weight(1f),
                                style = HfTextStyles.BodySmall.copy(color = HfColors.Secondary),
                            )
                            Spacer(Modifier.width(HfSpace.Sm))
                            QuietAction(
                                text = "Data health",
                                contentDescription = "Open data health",
                                onClick = onOpenDataHealth,
                            )
                        }
                    }
                }

                Spacer(Modifier.height(HfSpace.Sm))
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

/** Shared dialog text field (also used by holding detail). */
@Composable
internal fun DialogField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    keyboardType: KeyboardType,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = {
            Text(
                label,
                style = HfTextStyles.BodySmall.copy(color = HfColors.Secondary),
            )
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .semantics { contentDescription = label },
        shape = RoundedCornerShape(HfShape.ControlRadius),
        textStyle = HfTextStyles.Body.copy(color = HfColors.Ivory),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = HfColors.Background,
            unfocusedContainerColor = HfColors.Background,
            focusedBorderColor = HfColors.Champagne,
            unfocusedBorderColor = HfColors.Hairline,
            focusedTextColor = HfColors.Ivory,
            unfocusedTextColor = HfColors.Ivory,
            cursorColor = HfColors.Champagne,
        ),
    )
}

internal fun String.toBigDecimalOrNull(): BigDecimal? =
    trim().replace(",", "").takeIf { it.isNotEmpty() }
        ?.let { runCatching { BigDecimal(it) }.getOrNull() }
