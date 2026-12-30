package com.homefolio.app.feature.tax

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.homefolio.app.feature.scope.ScopeSelection
import com.homefolio.app.ui.components.AssetBucket
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HeroCard
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.FitText
import com.homefolio.app.ui.components.DeltaText
import com.homefolio.app.ui.components.EmptyState
import com.homefolio.app.ui.components.FitFigure
import com.homefolio.app.ui.components.HfDialog
import com.homefolio.app.ui.components.HfIcon
import com.homefolio.app.ui.components.HfIcons
import com.homefolio.app.ui.components.HfSpace
import com.homefolio.app.ui.components.HfTextStyles
import com.homefolio.app.ui.components.hfEntrance
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.HfMotion
import com.homefolio.app.ui.components.KeyValueRow
import com.homefolio.app.ui.components.PrimaryButton
import com.homefolio.app.ui.components.QuietAction
import com.homefolio.app.ui.components.SecondaryButton
import com.homefolio.app.ui.components.SectionCard
import com.homefolio.app.ui.components.SectionTitle
import com.homefolio.app.ui.state.HomefolioStateHolder
import com.homefolio.app.ui.state.PersonTaxState
import com.homefolio.app.ui.state.TaxUiState
import com.homefolio.app.ui.state.dateText
import com.homefolio.app.ui.state.moneyText
import com.homefolio.app.ui.state.toLongRupeesOrNull
import com.homefolio.app.ui.state.shareText
import com.homefolio.tax.FiscalYear
import com.homefolio.tax.SectionKind
import java.math.BigDecimal

/** Screen h1: the shell top bar carries scope/bucket, not the title. */
@Composable
private fun TaxTitle() {
    Text(
        text = "Tax",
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
}

/**
 * Tax, wired to core:tax through the ledger mapper. Scope is shared with
 * Summary/Holdings; the FY selector recomputes realised gains, 112A
 * headroom (per PAN — Family shows each person separately) and, for the
 * current FY, harvesting candidates. Exports generate real CSV from the
 * same state and share it via the Android share sheet.
 *
 * Unslop direction: a calm family ledger. Realised gains and harvesting
 * are hairline ledger rows on the background; the one bright moment is
 * the 112A headroom figure in its arch-topped panel. Gains are champagne
 * with ▲, losses muted rose with ▼, never green, never colour alone.
 */
@Composable
fun TaxScreen(
    state: HomefolioStateHolder,
    bucket: AssetBucket = AssetBucket.All,
    onBucket: (AssetBucket) -> Unit = {},
) {
    val data by state.data.collectAsState()
    val scope by state.scope.collectAsState()
    val amountsHidden by state.amountsHidden.collectAsState()
    val financialYear by state.financialYear.collectAsState()
    val taxOverrides by state.taxOverrides.collectAsState()
    var taxTabName by rememberSaveable { mutableStateOf(TaxTab.REALIZED.name) }
    val taxTab = TaxTab.entries.firstOrNull { it.name == taxTabName }
        ?: TaxTab.REALIZED
    var yearMenuOpen by remember { mutableStateOf(false) }
    var exportPreview by remember { mutableStateOf<Pair<String, String>?>(null) }
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current

    // Shell bucket scopes tax too: only events on instruments in
    // the bucket feed the estimate, sections and exports, so the
    // strip above can never contradict the figures below.
    val bucketData = remember(data, bucket) {
        if (bucket == AssetBucket.All) {
            data
        } else {
            val byId = data.instrumentsById
            data.copy(
                events = data.events.filter { event ->
                    val instrument = byId[event.meta.instrumentId]
                    instrument != null &&
                        bucket.includes(instrument.assetClass, instrument.name)
                },
            )
        }
    }
    // taxOverrides is a key so editing a fund's tax class or 2018 value
    // on its holding page recomputes these figures.
    // Off the main thread: tax projection over a large ledger must
    // not jank/crash composition. Null = loaded gate. The producer
    // clears first: produceState otherwise keeps the previous
    // scope/FY/bucket figures on screen while recomputing.
    val taxOrNull by produceState<TaxUiState?>(
        null, bucketData, scope, financialYear, taxOverrides,
    ) {
        value = null
        value = kotlinx.coroutines.withContext(
            kotlinx.coroutines.Dispatchers.Default,
        ) { state.taxState(bucketData, scope, financialYear) }
    }
    val tax = taxOrNull ?: run {
        Column(
            modifier = Modifier.fillMaxSize().background(HfColors.Background),
        ) {
            TaxTitle()
            com.homefolio.app.ui.components.LedgerLoadingState(
                message = "Working out your tax estimate",
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
        }
        return
    }

    // Foreign tab visibility is per PAN scope: another PAN's
    // foreign holding must not surface in this scope.
    val foreignHeld = remember(bucketData, scope) {
        val heldIds = ScopeSelection.scopedEvents(bucketData, scope)
            .map { it.meta.instrumentId }.toSet()
        bucketData.instruments.any { instrument ->
            instrument.id in heldIds &&
                (instrument.currency != "INR" ||
                    instrument.isin?.startsWith("IN") == false)
        }
    }
    val effectiveTaxTab = if (taxTab == TaxTab.FOREIGN && !foreignHeld) {
        TaxTab.REALIZED
    } else {
        taxTab
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(HfColors.Background),
    ) {
        // No ScopeChips / privacy eye: the shell top bar already
        // carries scope, bucket and masking. The h1 title is the
        // screen's own, since the shell bar shows scope, not "Tax".
        TaxTitle()
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(top = HfSpace.Sm, bottom = HfSpace.Xl),
            verticalArrangement = Arrangement.spacedBy(HfSpace.SectionGap),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = HfShape.PageMargin),
                verticalArrangement = Arrangement.spacedBy(HfSpace.SectionGap),
            ) {
                // Selector + prices side by side only when they fit:
                // at 320dp / font_scale 1.3 "Prices as of 27 Dec 2026"
                // was squeezed into ~118dp and wrapped over 3 ragged
                // right-aligned lines beside the selector.
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .hfEntrance(),
                ) {
                    val stacked = maxWidth < 340.dp ||
                        LocalDensity.current.fontScale >= 1.25f
                    val pricesText = state.pricesAsOf(data)?.let {
                        "Latest price: ${it.dateText()}"
                    } ?: "No prices stored yet"
                    if (stacked) {
                        Column {
                            FySelector(
                                financialYear = financialYear,
                                years = state.availableFinancialYears(data),
                                menuOpen = yearMenuOpen,
                                onMenuOpenChange = { yearMenuOpen = it },
                                onSelect = { year ->
                                    state.selectFinancialYear(year)
                                },
                            )
                            Spacer(Modifier.height(HfSpace.Sm))
                            Text(
                                text = pricesText,
                                style = HfTextStyles.BodySmall.copy(
                                    color = HfColors.MutedSlate,
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            FySelector(
                                financialYear = financialYear,
                                years = state.availableFinancialYears(data),
                                menuOpen = yearMenuOpen,
                                onMenuOpenChange = { yearMenuOpen = it },
                                onSelect = { year ->
                                    state.selectFinancialYear(year)
                                },
                            )
                            Text(
                                text = pricesText,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(start = HfSpace.Md),
                                style = HfTextStyles.BodySmall.copy(
                                    color = HfColors.MutedSlate,
                                ),
                                textAlign = TextAlign.End,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                // Scope pill (§7.1): PAN label + masked PAN, or
                // Family Scope. Masked only — raw PAN is never stored.
                Text(
                    text = if (tax.isFamilyScope) {
                        "Family Scope"
                    } else {
                        val person = tax.people.firstOrNull()
                        listOfNotNull(
                            person?.personName,
                            person?.maskedIdentifier,
                        ).joinToString(" · ").ifBlank { "Family Scope" }
                    } + " · FY ${financialYear.label.replace("-", "–")} (Apr–Mar)",
                    style = HfTextStyles.BodySmall.copy(
                        color = HfColors.Secondary,
                    ),
                )
                TaxTabStrip(
                    selected = effectiveTaxTab,
                    realizedCount = (tax.people +
                        listOfNotNull(tax.unattributed))
                        .sumOf { it.estimate.classified.size },
                    // Scoped count: another PAN's payouts must
                    // not inflate this scope's income tab.
                    incomeCount = ScopeSelection
                        .scopedEvents(bucketData, scope)
                        .count { event ->
                            event.meta.businessDate?.let {
                                it in financialYear
                            } == true &&
                                (event is com.homefolio.model.Dividend ||
                                    event is com.homefolio.model.Interest ||
                                    event is
                                    com.homefolio.model.DividendReinvest)
                        },
                    showForeign = foreignHeld,
                    familyScope = tax.isFamilyScope,
                    onSelect = { taxTabName = it.name },
                )

                // PAN picker (Chavanni TaxPanPicker): in family
                // scope on the gains tabs, pick one family member
                // to see their own worksheet — 112A exemption is
                // per PAN, so family totals can mislead. Picking a
                // person sets the shared scope; Whole family keeps
                // the aggregate view.
                if (tax.isFamilyScope && tax.people.isNotEmpty() &&
                    (effectiveTaxTab == TaxTab.REALIZED ||
                        effectiveTaxTab == TaxTab.HARVESTING)
                ) {
                    TaxPanPicker(
                        tax = tax,
                        financialYear = financialYear,
                        amountsHidden = amountsHidden,
                        onSelectPerson = { personId ->
                            state.selectScopeId(personId.toString())
                        },
                    )
                } else if (!tax.isFamilyScope) {
                    QuietAction(
                        text = "Back to family scope",
                        contentDescription = "Back to family scope " +
                            "for tax",
                        onClick = {
                            state.selectScopeId(
                                HomefolioStateHolder.FAMILY_SCOPE_ID,
                            )
                        },
                    )
                }

                if (bucket != AssetBucket.All && bucketData.events.isEmpty() &&
                    data.events.isNotEmpty()
                ) {
                    EmptyState(
                        title = "No ${bucket.emptyLabel} in this view yet",
                        body = "Tax figures for this bucket would be " +
                            "empty, not ₹0. Pick another bucket above.",
                        actionLabel = "Show all buckets",
                        onAction = { onBucket(AssetBucket.All) },
                        modifier = Modifier.layout { measurable, constraints ->
                            val extra = (HfShape.PageMargin * 2).roundToPx()
                            val placeable = measurable.measure(
                                constraints.copy(
                                    maxWidth = constraints.maxWidth + extra,
                                ),
                            )
                            layout(constraints.maxWidth, placeable.height) {
                                placeable.place(-extra / 2, 0)
                            }
                        },
                    )
                } else if (tax.people.isEmpty() && tax.unattributed == null) {
                    EmptyState(
                        title = "No people shown yet",
                        body = "Add holdings, or explore the sample data, and tax " +
                            "figures will appear here — worked out per PAN.",
                        // EmptyState owns a PageMargin; this column already
                        // pads by PageMargin, so expand back out or the
                        // empty state sits at double margin (40dp).
                        modifier = Modifier
                            
                            .layout { measurable, constraints ->
                                val extra = (HfShape.PageMargin * 2).roundToPx()
                                val placeable = measurable.measure(
                                    constraints.copy(
                                        maxWidth = constraints.maxWidth + extra,
                                    ),
                                )
                                layout(constraints.maxWidth, placeable.height) {
                                    placeable.place(-extra / 2, 0)
                                }
                            },
                    )
                } else {
                    ExemptionStrip(tax = tax, amountsHidden = amountsHidden)
                    when (effectiveTaxTab) {
                    TaxTab.REALIZED -> Column(
                        verticalArrangement =
                            Arrangement.spacedBy(HfSpace.SectionGap),
                    ) {
                    RealisedLedger(
                        tax = tax,
                        amountsHidden = amountsHidden,

                    )
                    // Family totals already include this bucket;
                    // show it as one quiet row so the figures
                    // reconcile visibly, never as a PAN with
                    // headroom of its own.
                    tax.unattributed?.let { bucket ->
                        UnattributedBucket(
                            bucket = bucket,
                            amountsHidden = amountsHidden,
                        )
                    }
                    Text(
                        text = "Estimate only, based on rules checked " +
                            "${tax.rulesCheckedDate.dateText()}. Not tax advice. " +
                            "Confirm with your CA before filing.",
                        style = HfTextStyles.BodySmall.copy(color = HfColors.MutedSlate),
                    )
                    // Per-PAN panels only when a person exists;
                    // a bucket-only family gets totals + the
                    // quiet row above, not empty panels.
                    if (tax.people.isNotEmpty()) {
                        HeadroomPanel(
                            tax = tax,
                            amountsHidden = amountsHidden,
                        )
                    }
                    TaxRealizedSections(
                        tax = tax,
                        data = bucketData,
                        scope = scope,
                        amountsHidden = amountsHidden,
                    )
                    }
                    TaxTab.HARVESTING -> Column(
                        verticalArrangement =
                            Arrangement.spacedBy(HfSpace.SectionGap),
                    ) {
                        TaxHarvestingIntro(
                            tax = tax,
                            amountsHidden = amountsHidden,
                        )
                        if (tax.people.isNotEmpty()) {
                            HarvestingLedger(
                                tax = tax,
                                amountsHidden = amountsHidden,
                            )
                        }
                    }
                    TaxTab.INCOME -> TaxIncomeSections(
                        tax = tax,
                        data = bucketData,
                        scope = scope,
                        amountsHidden = amountsHidden,
                    )
                    TaxTab.FOREIGN -> TaxForeignSection(
                        tax = tax,
                        data = bucketData,
                        scope = scope,
                        amountsHidden = amountsHidden,
                    )
                    }

                    Column(
                        
                        verticalArrangement = Arrangement.spacedBy(HfSpace.Md),
                    ) {
                        PrimaryButton(
                            text = if (effectiveTaxTab == TaxTab.INCOME) {
                                "Export Income CSV"
                            } else {
                                "Preview Schedule 112A worksheet"
                            },
                            onClick = {
                                exportPreview = if (
                                    effectiveTaxTab == TaxTab.INCOME
                                ) {
                                    "Homefolio income FY ${financialYear.label}" to
                                        incomeCsv(tax)
                                } else {
                                    "Schedule 112A worksheet FY ${financialYear.label}" to
                                        worksheetCsv(tax)
                                }
                            },
                        )
                        SecondaryButton(
                            text = "Download tax pack (share CSVs)",
                            onClick = {
                                // TaxPack bundle (capital gains, totals,
                                // 112A, dividends, left-out) per person,
                                // one CSV file with file markers.
                                val bundle = tax.people.joinToString("\n") { person ->
                                    val files = com.homefolio.tax.TaxPack.build(
                                        person.estimate, person.incomeSummary,
                                    )
                                    files.entries.joinToString("\n") { (name, csv) ->
                                        "# ${person.personName} / $name\n$csv"
                                    }
                                }
                                shareText(
                                    context,
                                    "Homefolio tax pack FY ${financialYear.label}",
                                    bundle,
                                )
                            },
                        )
                        SecondaryButton(
                            text = "Preview tax summary CSV",
                            onClick = {
                                exportPreview =
                                    "Homefolio tax summary FY ${financialYear.label}" to
                                        state.taxSummaryCsv(tax)
                            },
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Sm)) {
                    Text(
                        text = "Each fund's tax class is worked out from its AMFI " +
                            "category or scheme name, and 31 Jan 2018 values come " +
                            "from the exchange table. Anything not verified uses " +
                            "the class with more tax. Check or change a holding's " +
                            "tax details on its page.",
                        style = HfTextStyles.BodySmall.copy(color = HfColors.MutedSlate),
                    )
                }
            }
        }
    }

    exportPreview?.let { (title, csv) ->
        HfDialog(
            onDismissRequest = { exportPreview = null },
            title = title,
            confirmText = "Share " + title.removePrefix("Homefolio ").lowercase(),
            onConfirm = {
                shareText(context, title, csv)
                exportPreview = null
            },
            dismissText = "Close",
        ) {
            if (amountsHidden) {
                // Privacy masking is on: the raw CSV must not render
                // (or be read out) here. Share still sends the file
                // the user explicitly asked for.
                Text(
                    text = "Amounts are hidden, so this CSV is not " +
                        "previewed. Turn off privacy masking to " +
                        "preview it, or Share to send the full CSV.",
                    style = HfTextStyles.BodySmall.copy(
                        color = HfColors.Secondary,
                    ),
                )
            } else {
                Column(
                    // No verticalScroll here: HfDialog content already
                    // scrolls vertically (bounded); nesting a second
                    // vertical scrollable is the v0.4.0 crash class.
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState()),
                ) {
                    // CSV columns only line up unwrapped; wrapping broke
                    // every row mid-figure. Scroll sideways instead.
                    Text(
                        // Preview only: rendering a 5000-line CSV in a
                        // dialog janks/crashes; share sends the full file.
                        text = csv.lineSequence().take(80).joinToString("\n") +
                            if (csv.count { it == '\n' } > 80) {
                                "\n… preview only; Share sends the full CSV"
                            } else {
                                ""
                            },
                        style = HfTextStyles.MonoCaption.copy(
                            color = HfColors.Secondary,
                        ),
                        softWrap = false,
                    )
                }
            }
        }
    }
}

private fun worksheetCsv(tax: TaxUiState): String =
    if (tax.people.size == 1) {
        tax.people.first().worksheetCsv
    } else {
        tax.people.joinToString("\n") { person ->
            "# ${person.personName} ${person.maskedIdentifier ?: ""}\n${person.worksheetCsv}"
        }
    }

// ------------------------------------------------------------------ ledger

/**
 * (known, unknown) classified-gain counts for a section predicate.
 * A total over only-unknown gains is unknown ("—"), never ₹0; a
 * total with some unknowns is partial and must say so at the figure.
 */
private fun TaxUiState.gainCounts(
    predicate: (SectionKind) -> Boolean,
): Pair<Int, Int> {
    val rows = (people + listOfNotNull(unattributed))
        .flatMap { it.estimate.classified }
        .filter { predicate(it.sectionKind) }
    return rows.count { it.gain != null } to rows.count { it.gain == null }
}

@Composable
private fun RealisedLedger(
    tax: TaxUiState,
    amountsHidden: Boolean,
    modifier: Modifier = Modifier,
) {
    SectionCard(
        modifier = modifier,
        // Bottom Xs, not Xl: the last ledger row already carries 12dp
        // below its figure, so Xl made 32dp of dead space under it
        // (title sits 20dp from the top edge).
        contentPadding = PaddingValues(
            start = HfSpace.CardPadding,
            end = HfSpace.CardPadding,
            top = HfSpace.Xl,
            bottom = HfSpace.Xs,
        ),
    ) {
        SectionTitle(
            if (tax.isFamilyScope) "Realised gains · family" else "Realised gains",
        )
        Spacer(Modifier.height(HfSpace.Xs))
        Text(
            text = "Booked in FY ${tax.financialYear.label.replace("-", "–")}",
            style = HfTextStyles.Caption.copy(color = HfColors.MutedSlate),
        )
        Spacer(Modifier.height(HfSpace.Md))
        val (knownGains, unknownGains) = tax.gainCounts { true }
        DeltaText(
            amount = if (knownGains == 0 && unknownGains > 0) {
                null
            } else {
                tax.realisedTotal.toLongRupeesOrNull()
            },
            // Unknown is "—", never masked.
            hidden = amountsHidden && !(knownGains == 0 && unknownGains > 0),
            style = HfTextStyles.FigureLarge,
        )
        if (unknownGains > 0) {
            Text(
                text = if (knownGains == 0) {
                    "Unknown — $unknownGains sale" +
                        "${if (unknownGains == 1) "" else "s"} with " +
                        "unknown cost or date, none counted as ₹0."
                } else {
                    "Partial total — $unknownGains sale" +
                        "${if (unknownGains == 1) "" else "s"} with " +
                        "unknown gain left out."
                },
                style = HfTextStyles.Caption.copy(color = HfColors.MutedSlate),
            )
        }
        Spacer(Modifier.height(HfSpace.Md))
        Hairline()
        GainRow(
            "Long-term (equity)", tax.longTermEquity, amountsHidden,
            counts = tax.gainCounts { it == SectionKind.EQUITY_LTCG },
        )
        Hairline()
        GainRow(
            "Short-term (equity)", tax.shortTermEquity, amountsHidden,
            counts = tax.gainCounts { it == SectionKind.EQUITY_STCG },
        )
        Hairline()
        GainRow(
            "Other gains", tax.otherGains, amountsHidden,
            counts = tax.gainCounts {
                it != SectionKind.EQUITY_LTCG &&
                    it != SectionKind.EQUITY_STCG &&
                    it != SectionKind.UNKNOWN
            },
        )
        if (tax.speculativeMatchCount > 0) {
            Hairline()
            KeyValueRow(
                label = "Speculative (same-day) income",
                supporting = "Taxed at slab; a loss carries forward " +
                    "against speculation profit only",
                value = tax.speculativeNetGain
                    .moneyText(hidden = amountsHidden),
                valueColor = HfColors.Ivory,
            )
        }
        Hairline()
        val unknownIncome = (tax.people + listOfNotNull(tax.unattributed))
            .sumOf { it.incomeSummary.unknownAmountCount }
        KeyValueRow(
            label = "Dividends and interest",
            supporting = when {
                unknownIncome == 0 -> null
                tax.dividendsAndInterest.signum() == 0 ->
                    "Unknown — $unknownIncome entr" +
                        "${if (unknownIncome == 1) "y" else "ies"} " +
                        "with unknown amount, none counted as ₹0"
                else -> "Partial — $unknownIncome entr" +
                    "${if (unknownIncome == 1) "y" else "ies"} " +
                    "with unknown amount left out"
            },
            value = if (unknownIncome > 0 &&
                tax.dividendsAndInterest.signum() == 0
            ) {
                "—"
            } else {
                tax.dividendsAndInterest.moneyText(hidden = amountsHidden)
            },
            valueColor = HfColors.Ivory,
        )
        if (tax.exemptIncome.signum() > 0 || tax.conditionalIncome.signum() > 0) {
            if (tax.slabTaxableIncome.signum() > 0) {
                Hairline()
                KeyValueRow(
                    label = "Taxable at slab",
                    // subRow owns the indent + smaller label; the old
                    // manual padding kept the full-size label, so the
                    // breakdown read at the same weight as its parent.
                    subRow = true,
                    value = tax.slabTaxableIncome.moneyText(hidden = amountsHidden),
                    valueColor = HfColors.Secondary,
                )
            }
            if (tax.exemptIncome.signum() > 0) {
                Hairline()
                KeyValueRow(
                    label = "Exempt (PPF)",
                    // subRow owns the indent + smaller label; the old
                    // manual padding kept the full-size label, so the
                    // breakdown read at the same weight as its parent.
                    subRow = true,
                    value = tax.exemptIncome.moneyText(hidden = amountsHidden),
                    valueColor = HfColors.Ivory,
                )
            }
            if (tax.conditionalIncome.signum() > 0) {
                Hairline()
                KeyValueRow(
                    // ai-design-check-ignore-next-line sentence-case -- EPF/NPS are correct acronyms
                    label = "Conditional (EPF / NPS)",
                    // subRow owns the indent + smaller label; the old
                    // manual padding kept the full-size label, so the
                    // breakdown read at the same weight as its parent.
                    subRow = true,
                    value = tax.conditionalIncome.moneyText(hidden = amountsHidden),
                    valueColor = HfColors.Secondary,
                )
            }
        }
        if (true) {
            Hairline()
            KeyValueRow(
                label = "Estimated tax (special-rate gains)",
                supporting = "Excludes slab-rate tax and surcharge" +
                    if (tax.unknownGainCount > 0) {
                        " · partial: ${tax.unknownGainCount} sale(s) " +
                            "with unknown gain left out"
                    } else {
                        ""
                    },
                value = tax.estimatedKnownTax.moneyText(hidden = amountsHidden),
                valueColor = HfColors.Ivory,
            )
            Text(
                text = "Includes 4% cess on special-rate capital gains only; excludes surcharge and slab-rate tax.",
                modifier = Modifier.padding(bottom = HfSpace.Md),
                style = HfTextStyles.Caption.copy(color = HfColors.MutedSlate),
            )
        }
        if (tax.carryForwardShortTermLoss.signum() > 0) {
            Hairline()
            KeyValueRow(
                label = "Carry-forward loss",
                supporting = "short-term · up to 8 years",
                value = tax.carryForwardShortTermLoss.moneyText(hidden = amountsHidden),
                valueColor = HfColors.LossRose,
            )
        }
        if (tax.carryForwardLongTermLoss.signum() > 0) {
            Hairline()
            KeyValueRow(
                label = "Carry-forward loss",
                supporting = "long-term · up to 8 years, " +
                    "against long-term gains only",
                value = tax.carryForwardLongTermLoss.moneyText(hidden = amountsHidden),
                valueColor = HfColors.LossRose,
            )
        }
        val speculativeLoss = tax.carryForwardSpeculativeLoss
        if (speculativeLoss != null && speculativeLoss.signum() > 0) {
            Hairline()
            KeyValueRow(
                label = "Carry-forward loss",
                supporting = "speculation · up to 4 years, " +
                    "against speculation profit only",
                value = speculativeLoss.moneyText(hidden = amountsHidden),
                valueColor = HfColors.LossRose,
            )
        }
        if (tax.carryForwardUnknown &&
            (tax.carryForwardShortTermLoss.signum() > 0 ||
                tax.carryForwardLongTermLoss.signum() > 0 ||
                (speculativeLoss?.signum() ?: 0) > 0)
        ) {
            Text(
                text = "A sale this year was left out (unknown cost " +
                    "or date), so the carry-forward loss may change.",
                modifier = Modifier.padding(bottom = HfSpace.Md),
                style = HfTextStyles.Caption.copy(color = HfColors.MutedSlate),
            )
        }
        if (tax.dividendPeriodTotals.any { it.second.signum() > 0 }) {
            Hairline()
            Text(
                text = "Dividends by Schedule OS period",
                style = HfTextStyles.Caption.copy(color = HfColors.MutedSlate),
                modifier = Modifier.padding(top = HfSpace.Md),
            )
            for ((label, total) in tax.dividendPeriodTotals) {
                if (total.signum() > 0) {
                    KeyValueRow(
                        label = label,
                        value = total.moneyText(hidden = amountsHidden),
                        valueColor = HfColors.Secondary,
                        subRow = true,
                    )
                }
            }
        }
        if (tax.unknownGainCount > 0) {
            Hairline()
            Text(
                text = "${tax.unknownGainCount} sale" +
                    "${if (tax.unknownGainCount == 1) "" else "s"} with unknown cost " +
                    "or date are left out. Unknown is never counted as ₹0.",
                modifier = Modifier.padding(vertical = HfSpace.Md),
                style = HfTextStyles.BodySmall.copy(color = HfColors.MutedSlate),
            )
        }
    }
}

/**
 * The family-unattributed bucket: gains/income with no owner.
 * Already counted in every family total above; this quiet row
 * is the reconciliation, not another person — no 112A
 * headroom, no harvesting, muted ivory/slate only (never
 * green, never champagne-as-gain).
 */
@Composable
private fun UnattributedBucket(
    bucket: PersonTaxState,
    amountsHidden: Boolean,
) {
    SectionCard(
        contentPadding = PaddingValues(
            start = HfSpace.CardPadding,
            end = HfSpace.CardPadding,
            top = HfSpace.Md,
            bottom = HfSpace.Xs,
        ),
    ) {
        KeyValueRow(
            label = "Unattributed — assign to a person",
            supporting = "Included in family totals · " +
                "no 112A headroom until assigned",
            value = bucket.realisedTotal
                .moneyText(hidden = amountsHidden),
            valueColor = HfColors.Secondary,
            spokenValue = if (amountsHidden) {
                "Unattributed realised gains, amounts hidden, " +
                    "included in family totals"
            } else {
                "Unattributed realised gains " +
                    "${bucket.realisedTotal.moneyText()}, " +
                    "included in family totals, no section " +
                    "112A headroom until assigned to a person"
            },
        )
        if (bucket.dividendsAndInterest.signum() != 0) {
            Hairline()
            KeyValueRow(
                label = "Dividends and interest",
                subRow = true,
                value = bucket.dividendsAndInterest
                    .moneyText(hidden = amountsHidden),
                valueColor = HfColors.Secondary,
            )
        }
        if (bucket.unknownGainCount > 0) {
            Text(
                text = "${bucket.unknownGainCount} sale" +
                    "${if (bucket.unknownGainCount == 1) "" else "s"} " +
                    "with unknown cost or date left out.",
                modifier = Modifier.padding(bottom = HfSpace.Md),
                style = HfTextStyles.Caption.copy(
                    color = HfColors.MutedSlate,
                ),
            )
        }
    }
}

@Composable
private fun GainRow(
    label: String,
    amount: BigDecimal,
    amountsHidden: Boolean,
    counts: Pair<Int, Int> = 1 to 0,
) {
    val (known, unknown) = counts
    val allUnknown = known == 0 && unknown > 0
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = HfSpace.Md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label + when {
                allUnknown -> " (unknown)"
                unknown > 0 -> " (partial)"
                else -> ""
            },
            modifier = Modifier.weight(1f),
            style = HfTextStyles.Body.copy(color = HfColors.Secondary),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.width(HfSpace.Lg))
        DeltaText(
            amount = if (allUnknown) null else amount.toLongRupeesOrNull(),
            hidden = amountsHidden && !allUnknown,
            style = HfTextStyles.Figure,
            textAlign = TextAlign.End,
        )
        Spacer(Modifier.width(HfSpace.Sm + HfShape.IconSize))
    }
}


// ---------------------------------------------------------------- headroom

@Composable
private fun HeadroomPanel(
    tax: TaxUiState,
    amountsHidden: Boolean,
    modifier: Modifier = Modifier,
) {
    HeroCard(modifier = modifier) {
        SectionTitle("Section 112A headroom")
        Spacer(Modifier.height(HfSpace.Xs))
        Text(
            text = if (tax.isFamilyScope && tax.people.size > 1) {
                "The exemption is per PAN, so each person has their own headroom"
            } else {
                "Long-term equity gains still within this year's exemption"
            },
            style = HfTextStyles.BodySmall.copy(color = HfColors.MutedSlate),
        )
        tax.people.forEachIndexed { index, person ->
            if (index > 0) {
                Spacer(Modifier.height(HfSpace.Xl))
                Hairline()
            }
            Spacer(Modifier.height(HfSpace.Xl))
            PersonHeadroom(person = person, amountsHidden = amountsHidden)
        }
    }
}

@Composable
private fun PersonHeadroom(person: PersonTaxState, amountsHidden: Boolean) {
    val estimate = person.estimate
    val remainingFraction = if (estimate.exemptionLimit.signum() == 0) {
        0f
    } else {
        (estimate.exemptionHeadroom.toFloat() / estimate.exemptionLimit.toFloat())
            .coerceIn(0f, 1f)
    }
    val animatedFraction by animateFloatAsState(
        targetValue = remainingFraction,
        animationSpec = tween(durationMillis = if (com.homefolio.app.ui.components.hfReducedMotion()) 0 else HfMotion.DurationMs, easing = HfMotion.Easing),
        label = "headroom",
    )
    Column {
        Row {
            Text(
                text = person.personName,
                modifier = Modifier
                    .weight(1f)
                    .alignByBaseline()
                    .semantics { contentDescription = person.personName },
                style = HfTextStyles.CardTitle.copy(color = HfColors.Ivory),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            person.maskedIdentifier?.let { masked ->
                Spacer(Modifier.width(HfSpace.Sm))
                Text(
                    text = masked,
                    modifier = Modifier.alignByBaseline(),
                    style = HfTextStyles.MonoCaption.copy(color = HfColors.MutedSlate),
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        Spacer(Modifier.height(HfSpace.Sm))
        FitFigure(
            text = person.effectiveHeadroom.moneyText(hidden = amountsHidden),
            modifier = Modifier.semantics {
                contentDescription = if (amountsHidden) {
                    "${person.personName} headroom hidden"
                } else {
                    "${person.personName} can still book " +
                        "${person.effectiveHeadroom.moneyText()} of long-term " +
                        "gains within the exemption this year"
                }
            },
            style = HfTextStyles.SectionTitle.copy(
                color = if (amountsHidden || person.effectiveHeadroom.signum() == 0) {
                    HfColors.Ivory
                } else {
                    HfColors.Champagne
                },
            ),
        )
        Spacer(Modifier.height(HfSpace.Xs))
        Text(
            text = if (person.effectiveHeadroom.signum() == 0) {
                "No exemption headroom left this year"
            } else {
                "still within the exemption this year"
            },
            style = HfTextStyles.BodySmall.copy(color = HfColors.Secondary),
        )
        Spacer(Modifier.height(HfSpace.Lg))
        // Ledger rule: champagne length is what remains, hairline is spent.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(HfSpace.Sm)
                .clip(RoundedCornerShape(HfShape.BarRadius))
                .background(HfColors.Higher)
                .semantics {
                    contentDescription = if (amountsHidden) {
                        "${person.personName} section 112A exemption, amounts hidden"
                    } else {
                        "${person.personName} section 112A exemption " +
                            "${estimate.exemptionLimit.moneyText()}, " +
                            "${estimate.exemptionUsed.moneyText()} used, " +
                            "${estimate.exemptionHeadroom.moneyText()} remaining"
                    }
                },
        ) {
            if (animatedFraction > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(animatedFraction)
                        .height(HfSpace.Sm)
                        .clip(RoundedCornerShape(HfShape.BarRadius))
                        .background(HfColors.Champagne),
                )
            }
        }
        Spacer(Modifier.height(HfSpace.Sm))
        Row(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "${estimate.exemptionUsed.moneyText(hidden = amountsHidden)} used",
                modifier = Modifier
                    .weight(1f)
                    .alignByBaseline(),
                style = HfTextStyles.Caption.copy(color = HfColors.MutedSlate),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(HfSpace.Sm))
            Text(
                text = "of ${estimate.exemptionLimit.moneyText(hidden = amountsHidden)}",
                modifier = Modifier.alignByBaseline(),
                style = HfTextStyles.Caption.copy(color = HfColors.MutedSlate),
                textAlign = TextAlign.End,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

// -------------------------------------------------------------- harvesting

@Composable
private fun HarvestingLedger(
    tax: TaxUiState,
    amountsHidden: Boolean,
    modifier: Modifier = Modifier,
) {
    SectionCard(
        modifier = modifier,
        contentPadding = PaddingValues(
            start = HfSpace.CardPadding,
            end = HfSpace.CardPadding,
            top = HfSpace.Xl,
            bottom = HfSpace.Xs,
        ),
    ) {
        SectionTitle("Harvesting candidates")
        Spacer(Modifier.height(HfSpace.Md))
        Hairline()
        val reports = tax.people.mapNotNull { person ->
            person.harvesting?.let { person to it }
        }
        if (reports.isEmpty()) {
            EmptyNote(
                title = "Worked out for the current year",
                body = "Harvesting is a today decision, so it is only shown for " +
                    "FY ${tax.currentFinancialYear.label.replace("-", "–")}. " +
                    "Pick that year above to see candidates.",
            )
            return@SectionCard
        }
        var first = true
        reports.forEach { (person, report) ->
            report.gainCandidates.forEach { candidate ->
                if (!first) Hairline()
                first = false
                CandidateRow(
                    name = candidate.name,
                    figure = { DeltaText(amount = candidate.unrealisedGain.toLongRupeesOrNull(), hidden = amountsHidden, style = HfTextStyles.Figure, textAlign = TextAlign.End) },
                    detail = "Book " +
                        "${candidate.suggestedHarvestGain.moneyText(hidden = amountsHidden)} " +
                        "within ${person.personName}'s headroom",
                    spoken = if (amountsHidden) {
                        "${candidate.name}, harvesting candidate, amounts hidden"
                    } else {
                        "${candidate.name}, unrealised gain " +
                            "${candidate.unrealisedGain.moneyText()}, book " +
                            "${candidate.suggestedHarvestGain.moneyText()} within headroom"
                    },
                )
            }
            report.lossCandidates.forEach { candidate ->
                if (!first) Hairline()
                first = false
                CandidateRow(
                    name = candidate.name,
                    figure = { DeltaText(amount = candidate.unrealisedLoss.toLongRupeesOrNull(), hidden = amountsHidden, style = HfTextStyles.Figure, textAlign = TextAlign.End) },
                    detail = buildString {
                        append("Can offset ${candidate.canOffset}")
                        candidate.maxPotentialSaving?.let { saving ->
                            append(
                                " · harvesting saves about " +
                                    saving.moneyText(hidden = amountsHidden),
                            )
                        }
                    },
                    spoken = if (amountsHidden) {
                        "${candidate.name}, loss harvesting candidate, amounts hidden"
                    } else {
                        "${candidate.name}, unrealised loss " +
                            "${candidate.unrealisedLoss.abs().moneyText()}, " +
                            "can offset ${candidate.canOffset}"
                    },
                )
            }
            report.becomingLongTermSoon.forEach { soon ->
                if (!first) Hairline()
                first = false
                CandidateRow(
                    name = soon.name,
                    figure = {
                        FitText(
                            text = soon.longTermFrom.dateText(),
                            style = HfTextStyles.Figure.copy(color = HfColors.Secondary),
                            textAlign = TextAlign.End,
                        )
                    },
                    detail = "Becomes long-term in ${soon.daysUntilLongTerm} days",
                    spoken = "${soon.name} becomes long-term on " +
                        "${soon.longTermFrom.dateText()}, in " +
                        "${soon.daysUntilLongTerm} days",
                )
            }
        }
        if (first) {
            val excluded = reports.sumOf { it.second.excludedLotIdsWithReasons.size }
            EmptyNote(
                title = "No candidates right now",
                body = if (excluded > 0) {
                    "$excluded lots could not be assessed. Unknown cost, date or " +
                        "STT status is never assumed."
                } else {
                    "Nothing is worth booking against this year's headroom yet."
                },
            )
        }
    }
}

@Composable
private fun CandidateRow(
    name: String,
    figure: @Composable () -> Unit,
    detail: String,
    spoken: String,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = HfSpace.Md)
            .semantics(mergeDescendants = true) { contentDescription = spoken },
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            if (maxWidth < 300.dp) {
                Column {
                    Text(
                        text = name,
                        style = HfTextStyles.CardTitle.copy(color = HfColors.Ivory),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(HfSpace.Xs))
                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                        figure()
                    }
                }
            } else {
                Row {
                    Text(
                        text = name,
                        modifier = Modifier.weight(1f).alignByBaseline(),
                        style = HfTextStyles.CardTitle.copy(color = HfColors.Ivory),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.width(HfSpace.Lg))
                    Box(modifier = Modifier.alignByBaseline()) { figure() }
                }
            }
        }
        Spacer(Modifier.height(HfSpace.Xs))
        Text(
            text = detail,
            style = HfTextStyles.BodySmall.copy(color = HfColors.Secondary),
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

// ------------------------------------------------------------------- empty

@Composable
private fun EmptyNote(title: String, body: String) {
    Column(modifier = Modifier.padding(vertical = HfSpace.Md)) {
        Text(
            text = title,
            style = HfTextStyles.CardTitle.copy(color = HfColors.Ivory),
        )
        Spacer(Modifier.height(HfSpace.Xs))
        Text(
            text = body,
            style = HfTextStyles.BodySmall.copy(color = HfColors.Secondary),
        )
    }
}

/** FY pill + menu. The year never wraps or clips inside the pill. */
@Composable
private fun FySelector(
    financialYear: FiscalYear,
    years: List<FiscalYear>,
    menuOpen: Boolean,
    onMenuOpenChange: (Boolean) -> Unit,
    onSelect: (FiscalYear) -> Unit,
) {
    Box {
        Row(
            modifier = Modifier
                .heightIn(min = HfShape.MinTouchTarget)
                .clip(RoundedCornerShape(HfShape.ControlRadius))
                .background(HfColors.Raised)
                .border(
                    1.dp,
                    HfColors.Outline,
                    RoundedCornerShape(HfShape.ControlRadius),
                )
                .clickable(role = Role.Button) { onMenuOpenChange(true) }
                .semantics {
                    contentDescription =
                        "Financial year FY ${financialYear.label}, change"
                }
                .padding(horizontal = HfSpace.Lg, vertical = HfSpace.Md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "FY ${financialYear.label.replace("-", "–")}",
                style = HfTextStyles.FigureSmall.copy(color = HfColors.Ivory),
                maxLines = 1,
                softWrap = false,
            )
            Spacer(Modifier.width(HfSpace.Sm))
            HfIcon(
                icon = HfIcons.chevronDown,
                contentDescription = null,
                tint = HfColors.Secondary,
            )
        }
        DropdownMenu(
            expanded = menuOpen,
            onDismissRequest = { onMenuOpenChange(false) },
            shadowElevation = 0.dp,
            tonalElevation = 0.dp,
            modifier = Modifier
                .clip(RoundedCornerShape(HfShape.CardRadius))
                .background(HfColors.Higher)
                .border(
                    1.dp,
                    HfColors.Outline,
                    RoundedCornerShape(HfShape.CardRadius),
                ),
        ) {
            years.forEach { year ->
                val selected = year == financialYear
                DropdownMenuItem(
                    text = {
                        Text(
                            text = "FY ${year.label.replace("-", "–")}",
                            style = HfTextStyles.FigureSmall.copy(
                                color = if (selected) {
                                    HfColors.Champagne
                                } else {
                                    HfColors.Ivory
                                },
                            ),
                            maxLines = 1,
                            softWrap = false,
                        )
                    },
                    trailingIcon = if (selected) {
                        {
                            HfIcon(
                                icon = HfIcons.check,
                                contentDescription = null,
                                tint = HfColors.Champagne,
                            )
                        }
                    } else {
                        null
                    },
                    onClick = {
                        onSelect(year)
                        onMenuOpenChange(false)
                    },
                    modifier = Modifier.heightIn(min = HfShape.MinTouchTarget),
                    contentPadding = PaddingValues(
                        horizontal = HfSpace.Lg,
                        vertical = HfSpace.Md,
                    ),
                )
            }
        }
    }
}

/**
 * "Select a Family Member (PAN)" picker for family scope: each
 * person's exemption and headroom are their own, so the worksheet
 * is per PAN. Masked PAN only — raw PAN is never stored.
 */
@Composable
private fun TaxPanPicker(
    tax: TaxUiState,
    financialYear: FiscalYear,
    amountsHidden: Boolean,
    onSelectPerson: (java.util.UUID) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Md)) {
        SectionTitle("Select a Family Member (PAN)")
        Text(
            text = "Section 112A exemption is per PAN. Family " +
                "totals below add every person together; pick a " +
                "person to see their own FY ${financialYear.label} " +
                "worksheet and headroom.",
            style = HfTextStyles.BodySmall.copy(
                color = HfColors.Secondary,
            ),
        )
        SectionCard(
            contentPadding = PaddingValues(
                horizontal = HfSpace.Xl,
                vertical = HfSpace.Sm,
            ),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = HfSpace.Md)
                    .semantics(mergeDescendants = true) {
                        contentDescription =
                            "Whole family, currently selected"
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Whole family",
                        style = HfTextStyles.CardTitle.copy(
                            color = HfColors.Ivory,
                        ),
                    )
                    Spacer(Modifier.height(HfSpace.Xs))
                    Text(
                        text = "Family Scope · selected",
                        style = HfTextStyles.BodySmall.copy(
                            color = HfColors.Secondary,
                        ),
                    )
                }
            }
            tax.people.forEach { person ->
                Hairline()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(HfShape.ControlRadius))
                        .clickable(role = Role.Button) {
                            onSelectPerson(person.personId)
                        }
                        .semantics(mergeDescendants = true) {
                            contentDescription =
                                "View FY ${financialYear.label} tax " +
                                "worksheet for ${person.personName}"
                        }
                        .padding(vertical = HfSpace.Md),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = person.personName,
                            style = HfTextStyles.CardTitle.copy(
                                color = HfColors.Ivory,
                            ),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(HfSpace.Xs))
                        Text(
                            text = listOfNotNull(
                                person.maskedIdentifier
                                    ?.takeIf { !amountsHidden },
                                "112A room left " +
                                    person.effectiveHeadroom
                                        .moneyText(
                                            hidden = amountsHidden,
                                        ),
                            ).joinToString(" · "),
                            style = HfTextStyles.BodySmall.copy(
                                color = HfColors.Secondary,
                            ),
                        )
                    }
                    Spacer(Modifier.width(HfSpace.Md))
                    Text(
                        text = "View FY ${financialYear.label} " +
                            "worksheet",
                        style = HfTextStyles.Label.copy(
                            color = HfColors.Champagne,
                        ),
                        textAlign = TextAlign.End,
                    )
                }
            }
        }
    }
}
