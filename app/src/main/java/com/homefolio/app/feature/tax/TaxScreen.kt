package com.homefolio.app.feature.tax

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.homefolio.app.ui.components.ArchMark
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HeroCard
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfDialog
import com.homefolio.app.ui.components.HfIcon
import com.homefolio.app.ui.components.HfIcons
import com.homefolio.app.ui.components.HfSpace
import com.homefolio.app.ui.components.HfTabularFigures
import com.homefolio.app.ui.components.HfTextStyles
import com.homefolio.app.ui.components.hfEntrance
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.HideAmountsButton
import com.homefolio.app.ui.components.PrimaryButton
import com.homefolio.app.ui.components.ScopeChips
import com.homefolio.app.ui.components.ScreenHeader
import com.homefolio.app.ui.components.SecondaryButton
import com.homefolio.app.ui.components.SectionTitle
import com.homefolio.app.ui.state.HomefolioStateHolder
import com.homefolio.app.ui.state.PersonTaxState
import com.homefolio.app.ui.state.TaxUiState
import com.homefolio.app.ui.state.dateText
import com.homefolio.app.ui.state.moneyText
import com.homefolio.app.ui.state.shareText
import java.math.BigDecimal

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
fun TaxScreen(state: HomefolioStateHolder) {
    val data by state.data.collectAsState()
    val scope by state.scope.collectAsState()
    val scopeId by state.scopeId.collectAsState()
    val amountsHidden by state.amountsHidden.collectAsState()
    val financialYear by state.financialYear.collectAsState()
    val taxOverrides by state.taxOverrides.collectAsState()
    var yearMenuOpen by remember { mutableStateOf(false) }
    var exportPreview by remember { mutableStateOf<Pair<String, String>?>(null) }
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current

    // taxOverrides is a key so editing a fund's tax class or 2018 value
    // on its holding page recomputes these figures.
    val tax = remember(data, scope, financialYear, taxOverrides) {
        state.taxState(data, scope, financialYear)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(HfColors.Background),
    ) {
        ScreenHeader(
            title = "Tax",
            showArchMark = true,
            trailing = {
                HideAmountsButton(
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
                .padding(vertical = HfSpace.Lg),
            verticalArrangement = Arrangement.spacedBy(HfSpace.SectionGap),
        ) {
            ScopeChips(
                options = state.scopeOptions(data),
                selectedId = scopeId,
                onSelect = { state.selectScopeId(it) },
            )

            Column(
                modifier = Modifier.padding(horizontal = HfShape.PageMargin),
                verticalArrangement = Arrangement.spacedBy(HfSpace.SectionGap),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .hfEntrance(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box {
                        Row(
                            modifier = Modifier
                                .heightIn(min = HfShape.MinTouchTarget)
                                .clip(RoundedCornerShape(HfShape.ControlRadius))
                                .background(HfColors.Raised)
                                .border(
                                    1.dp,
                                    HfColors.Hairline,
                                    RoundedCornerShape(HfShape.ControlRadius),
                                )
                                .clickable(role = Role.Button) { yearMenuOpen = true }
                                .semantics {
                                    contentDescription =
                                        "Financial year FY ${financialYear.label}, change"
                                }
                                .padding(horizontal = HfSpace.Lg, vertical = HfSpace.Md),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "FY ${financialYear.label.replace("-", "–")}",
                                style = HfTextStyles.FigureSmall.copy(
                                    color = HfColors.Ivory,
                                ),
                            )
                            Spacer(Modifier.width(HfSpace.Sm))
                            HfIcon(
                                icon = HfIcons.chevronDown,
                                contentDescription = null,
                                tint = HfColors.Secondary,
                            )
                        }
                        val years = remember(data) { state.availableFinancialYears(data) }
                        DropdownMenu(
                            expanded = yearMenuOpen,
                            onDismissRequest = { yearMenuOpen = false },
                            modifier = Modifier.background(HfColors.Higher),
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
                                                fontWeight = if (selected) {
                                                    FontWeight.SemiBold
                                                } else {
                                                    FontWeight.Normal
                                                },
                                            ),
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
                                        haptics.performHapticFeedback(
                                            HapticFeedbackType.TextHandleMove,
                                        )
                                        state.selectFinancialYear(year)
                                        yearMenuOpen = false
                                    },
                                    modifier = Modifier.heightIn(min = HfShape.MinTouchTarget),
                                )
                            }
                        }
                    }
                    val pricesAsOf = state.pricesAsOf(data)
                    Text(
                        text = if (pricesAsOf != null) {
                            "Prices as of ${pricesAsOf.dateText()}"
                        } else {
                            "Prices as of ${state.effectiveAsOf(data.isSample).dateText()}"
                        },
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = HfSpace.Md),
                        style = HfTextStyles.Caption.copy(
                            color = HfColors.MutedSlate,
                            fontFeatureSettings = HfTabularFigures,
                        ),
                        textAlign = TextAlign.End,
                    )
                }

                if (tax.people.isEmpty()) {
                    EmptyTaxState(modifier = Modifier.hfEntrance(delayMillis = 40))
                } else {
                    RealisedLedger(
                        tax = tax,
                        amountsHidden = amountsHidden,
                        modifier = Modifier.hfEntrance(delayMillis = 40),
                    )
                    HeadroomPanel(
                        tax = tax,
                        amountsHidden = amountsHidden,
                        modifier = Modifier.hfEntrance(delayMillis = 80),
                    )
                    HarvestingLedger(
                        tax = tax,
                        amountsHidden = amountsHidden,
                        modifier = Modifier.hfEntrance(delayMillis = 120),
                    )

                    Column(
                        modifier = Modifier.hfEntrance(delayMillis = 160),
                        verticalArrangement = Arrangement.spacedBy(HfSpace.Md),
                    ) {
                        PrimaryButton(
                            text = "Preview Schedule 112A worksheet",
                            onClick = {
                                exportPreview =
                                    "Schedule 112A worksheet FY ${financialYear.label}" to
                                        worksheetCsv(tax)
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

                Text(
                    text = "Each fund's tax class is worked out from its AMFI " +
                        "category or scheme name, and 31 Jan 2018 values come " +
                        "from the exchange table. Anything not verified uses " +
                        "the class with more tax. Check or change a holding's " +
                        "tax details on its page.",
                    style = HfTextStyles.BodySmall.copy(color = HfColors.MutedSlate),
                )
                Text(
                    text = "Estimate only, based on rules checked " +
                        "${tax.rulesCheckedDate.dateText()}. Not tax advice. " +
                        "Confirm with your CA before filing.",
                    style = HfTextStyles.BodySmall.copy(color = HfColors.MutedSlate),
                )
                Spacer(Modifier.height(HfSpace.Sm))
            }
        }
    }

    exportPreview?.let { (title, csv) ->
        HfDialog(
            onDismissRequest = { exportPreview = null },
            title = title,
            confirmText = "Share CSV",
            onConfirm = {
                shareText(context, title, csv)
                exportPreview = null
            },
            dismissText = "Close",
        ) {
            Column(
                modifier = Modifier
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    text = csv,
                    style = HfTextStyles.MonoCaption.copy(color = HfColors.Secondary),
                )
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

@Composable
private fun RealisedLedger(
    tax: TaxUiState,
    amountsHidden: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        SectionTitle(
            if (tax.isFamilyScope) "Realised gains · family" else "Realised gains",
        )
        Spacer(Modifier.height(HfSpace.Xs))
        Text(
            text = "Booked in FY ${tax.financialYear.label.replace("-", "–")}",
            style = HfTextStyles.Caption.copy(
                color = HfColors.MutedSlate,
                fontFeatureSettings = HfTabularFigures,
            ),
        )
        Spacer(Modifier.height(HfSpace.Lg))
        Text(
            text = deltaText(tax.realisedTotal, amountsHidden),
            modifier = Modifier.semantics {
                contentDescription = if (amountsHidden) {
                    "Realised gains hidden"
                } else {
                    "Realised gains this year ${tax.realisedTotal.moneyText()}"
                }
            },
            style = HfTextStyles.FigureLarge.copy(
                color = deltaColor(tax.realisedTotal, amountsHidden),
            ),
        )
        Spacer(Modifier.height(HfSpace.Lg))
        Hairline()
        GainRow("Long-term (equity)", tax.longTermEquity, amountsHidden)
        Hairline()
        GainRow("Short-term (equity)", tax.shortTermEquity, amountsHidden)
        Hairline()
        GainRow("Other gains", tax.otherGains, amountsHidden)
        Hairline()
        LedgerRow(
            label = "Dividends and interest",
            value = tax.dividendsAndInterest.moneyText(hidden = amountsHidden),
            valueColor = HfColors.Ivory,
        )
        if (tax.exemptIncome.signum() > 0 || tax.conditionalIncome.signum() > 0) {
            if (tax.slabTaxableIncome.signum() > 0) {
                Hairline()
                LedgerRow(
                    label = "Taxable at slab",
                    subRow = true,
                    value = tax.slabTaxableIncome.moneyText(hidden = amountsHidden),
                    valueColor = HfColors.Secondary,
                )
            }
            if (tax.exemptIncome.signum() > 0) {
                Hairline()
                LedgerRow(
                    label = "Exempt (PPF)",
                    subRow = true,
                    value = tax.exemptIncome.moneyText(hidden = amountsHidden),
                    valueColor = HfColors.Champagne,
                )
            }
            if (tax.conditionalIncome.signum() > 0) {
                Hairline()
                LedgerRow(
                    label = "Conditional (EPF / NPS)",
                    subRow = true,
                    value = tax.conditionalIncome.moneyText(hidden = amountsHidden),
                    valueColor = HfColors.Secondary,
                )
            }
        }
        if (tax.estimatedKnownTax.signum() > 0) {
            Hairline()
            LedgerRow(
                label = "Estimated special-rate tax",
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
            LedgerRow(
                label = "Carry-forward short-term loss",
                value = tax.carryForwardShortTermLoss.moneyText(hidden = amountsHidden),
                valueColor = HfColors.LossRose,
            )
        }
        if (tax.carryForwardLongTermLoss.signum() > 0) {
            Hairline()
            LedgerRow(
                label = "Carry-forward long-term loss",
                value = tax.carryForwardLongTermLoss.moneyText(hidden = amountsHidden),
                valueColor = HfColors.LossRose,
            )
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
        Hairline()
    }
}

@Composable
private fun GainRow(label: String, amount: BigDecimal, amountsHidden: Boolean) {
    LedgerRow(
        label = label,
        value = deltaText(amount, amountsHidden),
        valueColor = deltaColor(amount, amountsHidden),
        spokenValue = if (amountsHidden) {
            "hidden"
        } else {
            amount.moneyText()
        },
    )
}

@Composable
private fun LedgerRow(
    label: String,
    value: String,
    valueColor: Color,
    spokenValue: String = value,
    subRow: Boolean = false,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = HfShape.MinTouchTarget)
            .padding(vertical = HfSpace.Md)
            .semantics(mergeDescendants = true) {
                contentDescription = "$label, $spokenValue"
            },
    ) {
        Text(
            text = label,
            modifier = Modifier
                .weight(1f)
                .then(if (subRow) Modifier.padding(start = HfSpace.Lg) else Modifier)
                .alignByBaseline(),
            style = if (subRow) {
                HfTextStyles.BodySmall.copy(color = HfColors.Secondary)
            } else {
                HfTextStyles.Body.copy(color = HfColors.Secondary)
            },
        )
        Spacer(Modifier.width(HfSpace.Lg))
        Text(
            text = value,
            modifier = Modifier.alignByBaseline(),
            style = HfTextStyles.Figure.copy(color = valueColor),
            textAlign = TextAlign.End,
        )
    }
}

/** ▲/▼ plus the signed figure; colour is never the only signal. */
private fun deltaText(amount: BigDecimal, hidden: Boolean): String {
    if (hidden) return amount.moneyText(hidden = true)
    val arrow = when {
        amount.signum() > 0 -> "▲ "
        amount.signum() < 0 -> "▼ "
        else -> ""
    }
    return arrow + amount.moneyText()
}

private fun deltaColor(amount: BigDecimal, hidden: Boolean): Color = when {
    hidden || amount.signum() == 0 -> HfColors.Ivory
    amount.signum() > 0 -> HfColors.Champagne
    else -> HfColors.LossRose
}

// ---------------------------------------------------------------- headroom

@Composable
private fun HeadroomPanel(
    tax: TaxUiState,
    amountsHidden: Boolean,
    modifier: Modifier = Modifier,
) {
    HeroCard(
        modifier = modifier,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(HfSpace.Xl),
    ) {
        SectionTitle("Section 112A headroom")
        Spacer(Modifier.height(HfSpace.Xs))
        Text(
            text = if (tax.isFamilyScope && tax.people.size > 1) {
                "The exemption is per PAN, so each person has their own headroom"
            } else {
                "Long-term equity gains that can still be booked tax-free"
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
        animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
        label = "headroom",
    )
    Column {
        Row {
            Text(
                text = person.personName,
                modifier = Modifier
                    .weight(1f)
                    .alignByBaseline(),
                style = HfTextStyles.CardTitle.copy(color = HfColors.Ivory),
            )
            person.maskedIdentifier?.let { masked ->
                Text(
                    text = masked,
                    modifier = Modifier.alignByBaseline(),
                    style = HfTextStyles.MonoCaption.copy(color = HfColors.MutedSlate),
                    textAlign = TextAlign.End,
                )
            }
        }
        Spacer(Modifier.height(HfSpace.Sm))
        Text(
            text = estimate.exemptionHeadroom.moneyText(hidden = amountsHidden),
            modifier = Modifier.semantics {
                contentDescription = if (amountsHidden) {
                    "${person.personName} headroom hidden"
                } else {
                    "${person.personName} can still book " +
                        "${estimate.exemptionHeadroom.moneyText()} of long-term " +
                        "gains tax-free this year"
                }
            },
            style = HfTextStyles.FigureLarge.copy(
                color = if (amountsHidden || estimate.exemptionHeadroom.signum() == 0) {
                    HfColors.Ivory
                } else {
                    HfColors.Champagne
                },
            ),
        )
        Text(
            text = if (estimate.exemptionHeadroom.signum() == 0) {
                "Exemption fully used this year"
            } else {
                "still tax-free to book this year"
            },
            style = HfTextStyles.BodySmall.copy(color = HfColors.Secondary),
        )
        Spacer(Modifier.height(HfSpace.Lg))
        // Ledger rule: champagne length is what remains, hairline is spent.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(HfSpace.Sm)
                .clip(RoundedCornerShape(HfSpace.Xs))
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
                        .clip(RoundedCornerShape(HfSpace.Xs))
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
                style = HfTextStyles.Caption.copy(
                    color = HfColors.MutedSlate,
                    fontFeatureSettings = HfTabularFigures,
                ),
            )
            Text(
                text = "of ${estimate.exemptionLimit.moneyText(hidden = amountsHidden)}",
                modifier = Modifier.alignByBaseline(),
                style = HfTextStyles.Caption.copy(
                    color = HfColors.MutedSlate,
                    fontFeatureSettings = HfTabularFigures,
                ),
                textAlign = TextAlign.End,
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
    Column(modifier = modifier) {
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
            Hairline()
            return@Column
        }
        var first = true
        reports.forEach { (person, report) ->
            report.gainCandidates.forEach { candidate ->
                if (!first) Hairline()
                first = false
                CandidateRow(
                    name = candidate.name,
                    figure = deltaText(candidate.unrealisedGain, amountsHidden),
                    figureColor = deltaColor(candidate.unrealisedGain, amountsHidden),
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
                    figure = deltaText(candidate.unrealisedLoss, amountsHidden),
                    figureColor = deltaColor(candidate.unrealisedLoss, amountsHidden),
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
                    figure = soon.longTermFrom.dateText(),
                    figureColor = HfColors.Secondary,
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
        Hairline()
    }
}

@Composable
private fun CandidateRow(
    name: String,
    figure: String,
    figureColor: Color,
    detail: String,
    spoken: String,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = HfSpace.Md)
            .semantics(mergeDescendants = true) { contentDescription = spoken },
    ) {
        Row {
            Text(
                text = name,
                modifier = Modifier
                    .weight(1f)
                    .alignByBaseline(),
                style = HfTextStyles.CardTitle.copy(color = HfColors.Ivory),
            )
            Spacer(Modifier.width(HfSpace.Lg))
            Text(
                text = figure,
                modifier = Modifier.alignByBaseline(),
                style = HfTextStyles.Figure.copy(color = figureColor),
                textAlign = TextAlign.End,
            )
        }
        Spacer(Modifier.height(HfSpace.Xs))
        Text(
            text = detail,
            style = HfTextStyles.BodySmall.copy(color = HfColors.Secondary),
        )
    }
}

// ------------------------------------------------------------------- empty

@Composable
private fun EmptyTaxState(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = HfSpace.Xxl),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ArchMark(modifier = Modifier.size(width = 44.dp, height = 52.dp))
        Spacer(Modifier.height(HfSpace.Lg))
        Text(
            text = "No one in this scope yet",
            modifier = Modifier.semantics { heading() },
            style = HfTextStyles.SectionTitle.copy(color = HfColors.Ivory),
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(HfSpace.Sm))
        Text(
            text = "Add holdings, or explore the sample data, and tax figures " +
                "will appear here — worked out per PAN.",
            style = HfTextStyles.BodySmall.copy(color = HfColors.Secondary),
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun EmptyNote(title: String, body: String) {
    Column(modifier = Modifier.padding(vertical = HfSpace.Lg)) {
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
