package com.homefolio.app.feature.summary

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.homefolio.app.ui.components.DeltaText
import com.homefolio.app.ui.components.EmptyState
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HeroCard
import com.homefolio.app.ui.components.HideAmountsIconButton
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfDialog
import com.homefolio.app.ui.components.HfIcon
import com.homefolio.app.ui.components.HfIcons
import com.homefolio.app.ui.components.HfMotion
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.HfSpace
import com.homefolio.app.ui.components.HfTextStyles
import com.homefolio.app.ui.components.KeyValueRow
import com.homefolio.app.ui.components.LegendDot
import com.homefolio.app.ui.components.LedgerLoadingState
import com.homefolio.app.ui.components.LineChart
import com.homefolio.app.ui.components.PrimaryButton
import com.homefolio.app.ui.components.QuietAction
import com.homefolio.app.ui.components.RangeSelector
import com.homefolio.app.ui.components.ScopeChips
import com.homefolio.app.ui.components.ScreenHeader
import com.homefolio.app.ui.components.SecondaryButton
import com.homefolio.app.ui.components.SectionCard
import com.homefolio.app.ui.components.SectionHeader
import com.homefolio.app.ui.components.formatSignedPercent
import com.homefolio.app.ui.components.formatSignedRupees
import com.homefolio.app.ui.components.hfEntrance
import com.homefolio.app.ui.state.HomefolioStateHolder
import com.homefolio.app.ui.state.dateShortText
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

    // The figure tweens between scopes in 240ms; first paint shows the
    // real value at once, and hidden amounts never animate.
    val reducedMotion = com.homefolio.app.ui.components.hfReducedMotion()
    var displayedNetWorth by remember { mutableStateOf(snapshot.netWorth) }
    var hasSnapped by remember { mutableStateOf(false) }
    LaunchedEffect(snapshot.netWorth, amountsHidden) {
        if (!hasSnapped) {
            // First real value snaps in; never count up from zero/empty.
            displayedNetWorth = snapshot.netWorth
            if (loaded) hasSnapped = true
            return@LaunchedEffect
        }
        if (amountsHidden) {
            displayedNetWorth = snapshot.netWorth
            return@LaunchedEffect
        }
        val start = displayedNetWorth
        val target = snapshot.netWorth
        if (start.compareTo(target) == 0) return@LaunchedEffect
        Animatable(0f).animateTo(
            targetValue = 1f,
            animationSpec = tween(if (reducedMotion) 0 else HfMotion.DurationMs, easing = HfMotion.Easing),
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
            trailing = {
                HideAmountsIconButton(
                    hidden = amountsHidden,
                    onToggle = { state.toggleAmountsHidden() },
                )
            },
        )
        Hairline()

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(top = HfSpace.Lg, bottom = HfSpace.Xl),
        ) {
            ScopeChips(
                options = state.scopeOptions(data),
                selectedId = scopeId,
                onSelect = { state.selectScopeId(it) },
            )
            Spacer(Modifier.height(HfSpace.Sm))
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
                                "Latest price: ${pricesAsOf.dateShortText()}"
                            } else {
                                "No prices stored yet"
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
                Spacer(Modifier.width(HfSpace.Md))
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
                Spacer(Modifier.height(HfSpace.Xs))
                Text(
                    text = refresh.message!!,
                    modifier = Modifier.padding(horizontal = HfShape.PageMargin),
                    style = HfTextStyles.BodySmall.copy(color = HfColors.Secondary),
                )
            }
            if (showConsentDialog) {
                HfDialog(
                    onDismissRequest = { showConsentDialog = false },
                    title = "Allow price feeds?",
                    confirmText = "Allow and refresh",
                    onConfirm = {
                        showConsentDialog = false
                        state.grantConsentAndRefresh()
                    },
                    dismissText = "Not now",
                ) {
                    Text(
                        text = "Homefolio downloads public price files from AMFI, " +
                            "NSE and BSE, and asks mfapi.in for mutual fund prices " +
                            "and Yahoo Finance for share prices. It sends only " +
                            "the fund or share codes being priced — never your " +
                            "PAN, holdings or amounts. Every request is listed " +
                            "in Privacy centre (newest 500 kept).",
                        style = HfTextStyles.BodySmall.copy(color = HfColors.Secondary),
                    )
                }
            }

            Spacer(Modifier.height(HfSpace.Md))
            if (!loaded) {
                LedgerLoadingState("Loading your ledger")
            } else if (snapshot.holdings.isEmpty()) {
                Column(modifier = Modifier.hfEntrance()) {
                    EmptyState(
                        title = "Nothing here yet",
                        body = "Add a holding by hand, import a statement from the " +
                            "Inbox, or explore the sample family portfolio. " +
                            "Everything stays on this phone.",
                    )
                    Column(
                        modifier = Modifier.padding(horizontal = HfShape.PageMargin),
                    ) {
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
                }
            } else {
                Column(
                    modifier = Modifier.padding(horizontal = HfShape.PageMargin),
                    verticalArrangement = Arrangement.spacedBy(HfSpace.SectionGap),
                ) {
                    // Net worth hero: double-arch top, serif figure, one chart.
                    HeroCard(modifier = Modifier.hfEntrance()) {
                        Text(
                            text = "Portfolio value · $scopeName",
                            style = HfTextStyles.BodySmall.copy(color = HfColors.Secondary),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(HfSpace.Sm))
                        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                            val heroText =
                                displayedNetWorth.moneyText(hidden = amountsHidden)
                            Text(
                                text = heroText,
                                modifier = Modifier.semantics {
                                    contentDescription = if (amountsHidden) {
                                        "Portfolio value hidden"
                                    } else {
                                        "Portfolio value ${snapshot.netWorth.moneyText()}"
                                    }
                                },
                                style = rememberFittedTextStyle(
                                    text = heroText,
                                    style = HfTextStyles.DisplayFigure.copy(
                                        color = HfColors.Ivory,
                                    ),
                                    maxWidth = maxWidth,
                                ),
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                        if (snapshot.incompleteCount > 0) {
                            Spacer(Modifier.height(HfSpace.Xs))
                            Text(
                                text = "Excludes ${snapshot.incompleteCount} " +
                                    if (snapshot.incompleteCount == 1) {
                                        "holding with no price yet"
                                    } else {
                                        "holdings with no price yet"
                                    },
                                style = HfTextStyles.Caption.copy(color = HfColors.MutedSlate),
                            )
                        }
                        Spacer(Modifier.height(HfSpace.Sm))
                        if (snapshot.dayChangeAmount != null) {
                            // Fitted: "▲ +₹98,76,543 (+1234.5%) today"
                            // is ~240dp at 14sp and ~312dp at
                            // font_scale 1.3 in a 240dp card.
                            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                                val dayAmount =
                                    snapshot.dayChangeAmount.toLongRupeesOrNull()
                                val dayPercent = snapshot.dayChangePercent
                                    ?.multiply(BigDecimal(100))
                                    ?.toDouble()
                                DeltaText(
                                    amount = dayAmount,
                                    percent = dayPercent,
                                    suffix = " since previous prices",
                                    hidden = amountsHidden,
                                    style = rememberFittedTextStyle(
                                        text = deltaPlainText(
                                            amount = dayAmount,
                                            percent = dayPercent,
                                            suffix = " since previous prices",
                                            hidden = amountsHidden,
                                        ),
                                        style = HfTextStyles.FigureSmall,
                                        maxWidth = maxWidth,
                                    ),
                                )
                            }
                        } else {
                            Text(
                                text = "Change since previous prices —",
                                style = HfTextStyles.Body.copy(color = HfColors.MutedSlate),
                            )
                        }
                        Spacer(Modifier.height(HfSpace.Md))
                        // Never show another scope/range's figures while
                        // the current ones are being derived.
                        val currentAnalytics = analytics
                            ?.takeIf { it.scope == scope && it.range == range }
                        if (currentAnalytics != null && currentAnalytics.hasValueChart) {
                            ValueChart(
                                points = currentAnalytics.valuePoints,
                                benchmark = currentAnalytics.benchmarkScaled,
                                amountsHidden = amountsHidden,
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
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    LegendDot(HfColors.Champagne)
                                    Spacer(Modifier.width(HfSpace.Sm))
                                    Text(
                                        text = "Your portfolio",
                                        modifier = Modifier.weight(1f),
                                        style = HfTextStyles.Caption.copy(
                                            color = HfColors.Secondary,
                                        ),
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (currentAnalytics.benchmarkScaled.isNotEmpty()) {
                                    Spacer(Modifier.width(HfSpace.Lg))
                                    Row(
                                        modifier = Modifier.weight(1f),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        LegendDot(HfColors.SegmentSlate)
                                        Spacer(Modifier.width(HfSpace.Sm))
                                        Text(
                                            text = "Nifty 50 proxy",
                                            modifier = Modifier.weight(1f),
                                            style = HfTextStyles.Caption.copy(
                                                color = HfColors.Secondary,
                                            ),
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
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

                    // One ledger sheet: invested/gain/returns, performance
                    // and asset mix as hairline-separated sections. The
                    // hero above stays the only arch card; data health
                    // below keeps its own card (it is an action row).
                    SectionCard(
                        
                        contentPadding = PaddingValues(
                            horizontal = HfSpace.CardPadding,
                            vertical = HfSpace.Sm,
                        ),
                    ) {
                        KeyValueRow(
                            label = "Invested",
                            supporting = "What you put in, at purchase cost",
                            value = snapshot.invested.moneyText(hidden = amountsHidden),
                        )
                        Hairline()
                        // Label (sans) and figure (serif) share a baseline,
                        // not a centre line: their sizes differ. The
                        // figure ends on the same column as every
                        // KeyValueRow figure (chevron slot reserved:
                        // Sm gap + 20dp), and the delta shrinks to fit
                        // what remains instead of hogging the row and
                        // squeezing "Gain" to a sliver or wrapping the
                        // amount: "▲ +₹12,34,56,789 (+1234.5%)" is
                        // ~190dp at 15sp, ~246dp at font_scale 1.3.
                        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                            val gainLabelWidth = rememberMeasuredTextWidth(
                                text = "Gain",
                                style = HfTextStyles.Body,
                            )
                            val gainAmount = snapshot.gain?.toLongRupeesOrNull()
                            val gainPercent = snapshot.gainPercent?.toDouble()
                            val gainStyle = rememberFittedTextStyle(
                                text = deltaPlainText(
                                    amount = gainAmount,
                                    percent = gainPercent,
                                    suffix = "",
                                    hidden = amountsHidden,
                                ),
                                style = HfTextStyles.Figure.copy(
                                    textAlign = TextAlign.End,
                                ),
                                maxWidth = maxWidth - gainLabelWidth -
                                    HfSpace.Lg - HfSpace.Sm - HfShape.IconSize,
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = HfSpace.Md),
                            ) {
                                Text(
                                    text = "Gain",
                                    modifier = Modifier.alignByBaseline(),
                                    style = HfTextStyles.Body.copy(
                                        color = HfColors.Secondary,
                                    ),
                                    maxLines = 1,
                                    softWrap = false,
                                )
                                Spacer(Modifier.width(HfSpace.Lg))
                                if (snapshot.gain != null) {
                                    DeltaText(
                                        amount = gainAmount,
                                        percent = gainPercent,
                                        hidden = amountsHidden,
                                        style = gainStyle,
                                        modifier = Modifier
                                            .weight(1f)
                                            .alignByBaseline(),
                                    )
                                } else {
                                    Text(
                                        text = "—",
                                        modifier = Modifier
                                            .weight(1f)
                                            .alignByBaseline(),
                                        style = HfTextStyles.Figure.copy(
                                            color = HfColors.Ivory,
                                        ),
                                        textAlign = TextAlign.End,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                                Spacer(Modifier.width(HfSpace.Sm))
                                Box(
                                    modifier = Modifier
                                        .size(HfShape.IconSize)
                                        .align(Alignment.Top),
                                )
                            }
                        }
                        Hairline()
                        KeyValueRow(
                            label = "Your money (XIRR)",
                            supporting = listOfNotNull(
                                if (!snapshot.xirrAnnualised &&
                                    snapshot.xirrPercent != null
                                ) {
                                    "Return so far — under a year, not annualised"
                                } else {
                                    null
                                },
                                snapshot.xirrLeftOut.firstOrNull()?.let {
                                    if (snapshot.xirrLeftOut.size > 1) {
                                        "$it (+${snapshot.xirrLeftOut.size - 1} more)"
                                    } else {
                                        it
                                    }
                                },
                            ).joinToString(" · ").ifEmpty { null },
                            value = snapshot.xirrPercent.percentText(
                                hidden = amountsHidden,
                                suffix = if (snapshot.xirrAnnualised) {
                                    " a year"
                                } else {
                                    ""
                                },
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
                        )

                        // Performance: TWR vs Nifty 50 proxy over the
                        // selected range, aligned to the same actual
                        // window. Unknown stays "—" with the reason in
                        // plain words below.
                        Hairline()
                        val perf = analytics
                            ?.takeIf { it.scope == scope && it.range == range }
                        val twrRate = perf?.twr?.rate
                        val benchmarkRate = perf?.benchmark?.rate
                        val excessRate = perf?.excess
                        Spacer(Modifier.height(HfSpace.Md))
                        SectionHeader("Performance · ${perf?.range ?: range}")
                        KeyValueRow(
                            label = "Your portfolio (time-weighted)",
                            supporting = perf?.twr?.annualisedRate?.let {
                                "${it.multiply(BigDecimal(100))
                                    .percentPointsText(hidden = amountsHidden)} a year"
                            },
                            value = twrRate
                                ?.multiply(BigDecimal(100))
                                .percentPointsText(hidden = amountsHidden),
                            valueColor = when {
                                twrRate == null -> HfColors.Ivory
                                twrRate.signum() < 0 -> HfColors.LossRose
                                twrRate.signum() == 0 -> HfColors.Ivory
                                else -> HfColors.Champagne
                            },
                        )
                        Hairline()
                        KeyValueRow(
                            label = "Nifty 50 proxy",
                            supporting = perf?.benchmark?.annualisedRate?.let {
                                "${it.multiply(BigDecimal(100))
                                    .percentPointsText(hidden = amountsHidden)} a year"
                            },
                            value = benchmarkRate
                                ?.multiply(BigDecimal(100))
                                .percentPointsText(hidden = amountsHidden),
                            valueColor = when {
                                benchmarkRate == null -> HfColors.Ivory
                                benchmarkRate.signum() < 0 -> HfColors.LossRose
                                benchmarkRate.signum() == 0 -> HfColors.Ivory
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
                                    .let { if (it == "—") it else it.removeSuffix("%") + " percentage points" }
                            },
                            valueColor = when {
                                excessRate == null -> HfColors.Ivory
                                excessRate.signum() < 0 -> HfColors.LossRose
                                excessRate.signum() == 0 -> HfColors.Ivory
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

                        // Asset mix: one stacked bar (ivory, champagne,
                        // slate, mauve) with a ranked legend, never a
                        // second chart.
                        if (snapshot.assetMix.isNotEmpty()) {
                            Hairline()
                            Spacer(Modifier.height(HfSpace.Md))
                            // Same rhythm as Performance above: hairline,
                            // 12dp, title, 12dp, content. SectionBlock
                            // added its own 28dp section gap on top of
                            // the spacer, putting this title 40dp below
                            // its hairline against Performance's 12dp.
                            SectionHeader("Asset mix")
                            Spacer(Modifier.height(HfSpace.Md))
                            val segmentColors = listOf(
                                HfColors.SegmentIvory,
                                HfColors.Champagne,
                                HfColors.SegmentSlate,
                                HfColors.SegmentMauve,
                                HfColors.SegmentRose,
                                HfColors.SegmentPlum,
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(HfSpace.Md)
                                    .clip(RoundedCornerShape(HfShape.BarRadius))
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
                            Spacer(Modifier.height(HfSpace.Md))
                            // Two legend columns only when each half
                            // can hold a label: at 320dp the halves
                            // are ~112dp and dot + gaps + % column
                            // left ~48dp for "Mutual fund", which
                            // wrapped to two lines and misaligned
                            // the pair. Narrow / large-font gets
                            // one column, % on one right edge.
                            val legendColumns =
                                if (LocalDensity.current.fontScale > 1.15f) 1 else 2
                            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                                val columns =
                                    if (maxWidth < 260.dp) 1 else legendColumns
                                Column {
                                    snapshot.assetMix.chunked(columns).forEach { pair ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement =
                                                Arrangement.spacedBy(HfSpace.Lg),
                                        ) {
                                            pair.forEach { slice ->
                                                val index =
                                                    snapshot.assetMix.indexOf(slice)
                                                Row(
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .padding(vertical = HfSpace.Xs),
                                                    verticalAlignment =
                                                        Alignment.CenterVertically,
                                                ) {
                                                    LegendDot(
                                                        segmentColors[
                                                            index % segmentColors.size
                                                        ],
                                                    )
                                                    Spacer(Modifier.width(HfSpace.Sm))
                                                    Text(
                                                        text = slice.label,
                                                        modifier = Modifier.weight(1f),
                                                        style = HfTextStyles.BodySmall
                                                            .copy(
                                                                color = HfColors.Secondary,
                                                            ),
                                                        maxLines = 1,
                                                        softWrap = false,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                    Spacer(Modifier.width(HfSpace.Sm))
                                                    Text(
                                                        text = slice.sharePercent
                                                            .percentPointsText(decimals = 0)
                                                            .removePrefix("+"),
                                                        // Minimum-width % column:
                                                        // the right edge never
                                                        // raggeds, and the column
                                                        // grows at large font
                                                        // scales instead of
                                                        // wrapping "100%" (46dp
                                                        // at font_scale 1.3)
                                                        // inside a fixed 40dp.
                                                        modifier = Modifier
                                                            .widthIn(min = 40.dp),
                                                        style = HfTextStyles.Label.copy(
                                                            color = HfColors.Ivory,
                                                        ),
                                                        maxLines = 1,
                                                        softWrap = false,
                                                        textAlign = TextAlign.End,
                                                    )
                                                }
                                            }
                                            if (pair.size < columns) {
                                                Spacer(Modifier.weight(1f))
                                            }
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.height(HfSpace.Md))
                        }
                    }

                    // Data-quality note with a Data health action. Always
                    // shown: tax classification, identifiers and duplicates
                    // can need review even when every holding is complete.
                    SectionCard(
                        
                        contentPadding = PaddingValues(
                            horizontal = HfSpace.CardPadding,
                            vertical = HfSpace.Sm,
                        ),
                    ) {
                        // Narrow / large-font: the action stacks under
                        // the text, indented to the text edge. Side by
                        // side at 320dp / font_scale 1.3 the reasons
                        // text was squeezed into ~107dp beside a
                        // vertically-centred action floating mid-paragraph.
                        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                            val stackAction = maxWidth < 260.dp ||
                                LocalDensity.current.fontScale > 1.15f
                            val qualityText = if (snapshot.incompleteCount > 0) {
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
                            }
                            if (stackAction) {
                                Column {
                                    Row {
                                        HfIcon(
                                            icon = HfIcons.shield,
                                            contentDescription = null,
                                            tint = if (snapshot.incompleteCount > 0) {
                                                HfColors.LossRose
                                            } else {
                                                HfColors.Secondary
                                            },
                                        )
                                        Spacer(Modifier.width(HfSpace.Md))
                                        Text(
                                            text = qualityText,
                                            modifier = Modifier.weight(1f),
                                            style = HfTextStyles.BodySmall.copy(
                                                color = HfColors.Secondary,
                                            ),
                                        )
                                    }
                                    Row(
                                        modifier = Modifier.padding(
                                            start = HfShape.IconSize + HfSpace.Md,
                                        ),
                                    ) {
                                        QuietAction(
                                            text = "Data health",
                                            contentDescription = "Open data health",
                                            onClick = onOpenDataHealth,
                                        )
                                    }
                                }
                            } else {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    HfIcon(
                                        icon = HfIcons.shield,
                                        contentDescription = null,
                                        tint = if (snapshot.incompleteCount > 0) {
                                            HfColors.LossRose
                                        } else {
                                            HfColors.Secondary
                                        },
                                    )
                                    Spacer(Modifier.width(HfSpace.Md))
                                    Text(
                                        text = qualityText,
                                        modifier = Modifier.weight(1f),
                                        style = HfTextStyles.BodySmall.copy(
                                            color = HfColors.Secondary,
                                        ),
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
                    }
                    // Look-through & fees: engine ported, disclosure
                    // pipeline not loaded yet — the card says so plainly
                    // instead of showing invented overlap figures.
                    LookThroughCard(
                        data = data,
                        snapshot = snapshot,
                        amountsHidden = amountsHidden,
                    )
                    IncomeCard(
                        data = data,
                        snapshot = snapshot,
                        scope = scope,
                        amountsHidden = amountsHidden,
                    )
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

internal fun String.toBigDecimalOrNull(): BigDecimal? =
    trim().replace(",", "").takeIf { it.isNotEmpty() }
        ?.let { runCatching { BigDecimal(it) }.getOrNull() }

/**
 * The exact string DeltaText will render, for measuring/fitting its
 * style. Mirrors DeltaText's body rules; if those change, this must
 * change with them or the fitted size drifts.
 */
private fun deltaPlainText(
    amount: Long?,
    percent: Double?,
    suffix: String,
    hidden: Boolean,
): String {
    val reference = amount?.toDouble() ?: percent
    val neutral = hidden || reference == null || reference == 0.0
    val arrow = if (neutral) "" else if ((reference ?: 0.0) > 0) "▲ " else "▼ "
    val body = when {
        hidden && amount != null -> "₹ •••••"
        hidden -> "•••••"
        amount != null && percent != null ->
            "${formatSignedRupees(amount)} (${formatSignedPercent(percent)})"
        amount != null -> formatSignedRupees(amount)
        percent != null -> formatSignedPercent(percent)
        else -> "—"
    }
    return "$arrow$body$suffix"
}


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
        report.undatedCount == 0 && report.nonInrCount == 0
    ) {
        return
    }
    Spacer(Modifier.height(HfSpace.Md))
    SectionCard {
        SectionHeader("Income · ${report.financialYearLabel}")
        Spacer(Modifier.height(HfSpace.Sm))
        KeyValueRow(
            label = "Dividends",
            value = report.totalDividend.moneyText(hidden = amountsHidden),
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
            value = report.grossInterest.moneyText(hidden = amountsHidden),
        )
        if (report.undatedCount > 0 || report.nonInrCount > 0) {
            Spacer(Modifier.height(HfSpace.Sm))
            Text(
                text = listOfNotNull(
                    report.undatedCount.takeIf { it > 0 }
                        ?.let { "$it undated income entr${if (it == 1) "y" else "ies"} not in this FY" },
                    report.nonInrCount.takeIf { it > 0 }
                        ?.let { "$it non-rupee income entr${if (it == 1) "y" else "ies"} left out" },
                ).joinToString(" · "),
                style = HfTextStyles.Caption.copy(color = HfColors.MutedSlate),
            )
        }
    }
}
