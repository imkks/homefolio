package com.homefolio.app.feature.tax

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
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
import androidx.compose.ui.unit.sp
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HeroCard
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfFigureStyles
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.HfType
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
import com.homefolio.tax.FiscalYear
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
                .padding(vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            ScopeChips(
                options = state.scopeOptions(data),
                selectedId = scopeId,
                onSelect = { state.selectScopeId(it) },
            )

            Column(
                modifier = Modifier.padding(horizontal = HfShape.PageMargin),
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box {
                        Row(
                            modifier = Modifier
                                .heightIn(min = HfShape.MinTouchTarget)
                                .clip(RoundedCornerShape(12.dp))
                                .background(HfColors.Raised)
                                .border(1.dp, HfColors.Hairline, RoundedCornerShape(12.dp))
                                .clickable(role = Role.Button) { yearMenuOpen = true }
                                .semantics {
                                    contentDescription =
                                        "Financial year FY ${financialYear.label}, change"
                                }
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "FY ${financialYear.label.replace("-", "–")}",
                                color = HfColors.Ivory,
                                style = HfFigureStyles.Sans.copy(
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 15.sp,
                                ),
                            )
                            Spacer(Modifier.width(8.dp))
                            ChevronDownIcon()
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
                                            color = if (selected) {
                                                HfColors.Champagne
                                            } else {
                                                HfColors.Ivory
                                            },
                                            style = HfFigureStyles.Sans.copy(
                                                fontWeight = if (selected) {
                                                    FontWeight.SemiBold
                                                } else {
                                                    FontWeight.Normal
                                                },
                                                fontSize = 15.sp,
                                            ),
                                        )
                                    },
                                    trailingIcon = if (selected) {
                                        { CheckIcon() }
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
                            .padding(start = 12.dp),
                        color = HfColors.MutedSlate,
                        style = HfFigureStyles.Sans.copy(fontSize = 13.sp),
                        textAlign = TextAlign.End,
                    )
                }

                if (tax.people.isEmpty()) {
                    EmptyTaxState()
                } else {
                    RealisedLedger(tax = tax, amountsHidden = amountsHidden)
                    HeadroomPanel(tax = tax, amountsHidden = amountsHidden)
                    HarvestingLedger(tax = tax, amountsHidden = amountsHidden)

                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
                    color = HfColors.MutedSlate,
                    fontFamily = HfType.Body,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                )
                Text(
                    text = "Estimate only, based on rules checked " +
                        "${tax.rulesCheckedDate.dateText()}. Not tax advice. " +
                        "Confirm with your CA before filing.",
                    color = HfColors.MutedSlate,
                    fontFamily = HfType.Body,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                )
                Spacer(Modifier.height(8.dp))
            }
        }
    }

    exportPreview?.let { (title, csv) ->
        AlertDialog(
            onDismissRequest = { exportPreview = null },
            containerColor = HfColors.Raised,
            shape = RoundedCornerShape(24.dp),
            title = {
                Text(
                    text = title,
                    modifier = Modifier.semantics { heading() },
                    color = HfColors.Ivory,
                    fontFamily = HfType.Display,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 20.sp,
                    lineHeight = 24.sp,
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        text = csv,
                        color = HfColors.Secondary,
                        style = HfFigureStyles.Mono.copy(
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                        ),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        shareText(context, title, csv)
                        exportPreview = null
                    },
                    modifier = Modifier.heightIn(min = HfShape.MinTouchTarget),
                ) {
                    Text(
                        "Share CSV",
                        color = HfColors.Champagne,
                        fontFamily = HfType.Body,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { exportPreview = null },
                    modifier = Modifier.heightIn(min = HfShape.MinTouchTarget),
                ) {
                    Text(
                        "Close",
                        color = HfColors.Secondary,
                        fontFamily = HfType.Body,
                        fontSize = 15.sp,
                    )
                }
            },
        )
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
private fun RealisedLedger(tax: TaxUiState, amountsHidden: Boolean) {
    Column {
        SectionTitle(
            if (tax.isFamilyScope) "Realised gains · family" else "Realised gains",
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "Booked in FY ${tax.financialYear.label.replace("-", "–")}",
            color = HfColors.MutedSlate,
            style = HfFigureStyles.Sans.copy(fontSize = 13.sp),
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = deltaText(tax.realisedTotal, amountsHidden),
            modifier = Modifier.semantics {
                contentDescription = if (amountsHidden) {
                    "Realised gains hidden"
                } else {
                    "Realised gains this year ${tax.realisedTotal.moneyText()}"
                }
            },
            color = deltaColor(tax.realisedTotal, amountsHidden),
            style = HfFigureStyles.Serif.copy(
                fontWeight = FontWeight.SemiBold,
                fontSize = 36.sp,
                lineHeight = 40.sp,
            ),
        )
        Spacer(Modifier.height(16.dp))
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
                    label = "  Taxable at slab",
                    value = tax.slabTaxableIncome.moneyText(hidden = amountsHidden),
                    valueColor = HfColors.Secondary,
                )
            }
            if (tax.exemptIncome.signum() > 0) {
                Hairline()
                LedgerRow(
                    label = "  Exempt (PPF)",
                    value = tax.exemptIncome.moneyText(hidden = amountsHidden),
                    valueColor = HfColors.Champagne,
                )
            }
            if (tax.conditionalIncome.signum() > 0) {
                Hairline()
                LedgerRow(
                    label = "  Conditional (EPF / NPS)",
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
                modifier = Modifier.padding(bottom = 12.dp),
                color = HfColors.MutedSlate,
                style = HfFigureStyles.Sans.copy(
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                ),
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
                modifier = Modifier.padding(vertical = 12.dp),
                color = HfColors.MutedSlate,
                style = HfFigureStyles.Sans.copy(
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                ),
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
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(vertical = 12.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = "$label, $spokenValue"
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            color = HfColors.Secondary,
            fontFamily = HfType.Body,
            fontSize = 15.sp,
            lineHeight = 20.sp,
        )
        Spacer(Modifier.width(16.dp))
        Text(
            text = value,
            color = valueColor,
            style = HfFigureStyles.Serif.copy(
                fontWeight = FontWeight.SemiBold,
                fontSize = 16.sp,
            ),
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
private fun HeadroomPanel(tax: TaxUiState, amountsHidden: Boolean) {
    HeroCard(contentPadding = androidx.compose.foundation.layout.PaddingValues(20.dp)) {
        SectionTitle("Section 112A headroom")
        Spacer(Modifier.height(4.dp))
        Text(
            text = if (tax.isFamilyScope && tax.people.size > 1) {
                "The exemption is per PAN, so each person has their own headroom"
            } else {
                "Long-term equity gains that can still be booked tax-free"
            },
            color = HfColors.MutedSlate,
            fontFamily = HfType.Body,
            fontSize = 13.sp,
            lineHeight = 20.sp,
        )
        tax.people.forEachIndexed { index, person ->
            if (index > 0) {
                Spacer(Modifier.height(20.dp))
                Hairline()
            }
            Spacer(Modifier.height(20.dp))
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
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = person.personName,
                modifier = Modifier.weight(1f),
                color = HfColors.Ivory,
                fontFamily = HfType.Body,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
            )
            person.maskedIdentifier?.let { masked ->
                Text(
                    text = masked,
                    color = HfColors.MutedSlate,
                    style = HfFigureStyles.Mono.copy(fontSize = 12.sp),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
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
            color = if (amountsHidden || estimate.exemptionHeadroom.signum() == 0) {
                HfColors.Ivory
            } else {
                HfColors.Champagne
            },
            style = HfFigureStyles.Serif.copy(
                fontWeight = FontWeight.SemiBold,
                fontSize = 40.sp,
                lineHeight = 44.sp,
            ),
        )
        Text(
            text = if (estimate.exemptionHeadroom.signum() == 0) {
                "Exemption fully used this year"
            } else {
                "still tax-free to book this year"
            },
            color = HfColors.Secondary,
            fontFamily = HfType.Body,
            fontSize = 14.sp,
            lineHeight = 20.sp,
        )
        Spacer(Modifier.height(16.dp))
        // Ledger rule: champagne length is what remains, hairline is spent.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp))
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
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(HfColors.Champagne),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "${estimate.exemptionUsed.moneyText(hidden = amountsHidden)} used",
                modifier = Modifier.weight(1f),
                color = HfColors.MutedSlate,
                style = HfFigureStyles.Sans.copy(fontSize = 13.sp),
            )
            Text(
                text = "of ${estimate.exemptionLimit.moneyText(hidden = amountsHidden)}",
                color = HfColors.MutedSlate,
                style = HfFigureStyles.Sans.copy(fontSize = 13.sp),
                textAlign = TextAlign.End,
            )
        }
    }
}

// -------------------------------------------------------------- harvesting

@Composable
private fun HarvestingLedger(tax: TaxUiState, amountsHidden: Boolean) {
    Column {
        SectionTitle("Harvesting candidates")
        Spacer(Modifier.height(12.dp))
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
            .padding(vertical = 12.dp)
            .semantics(mergeDescendants = true) { contentDescription = spoken },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = name,
                modifier = Modifier.weight(1f),
                color = HfColors.Ivory,
                fontFamily = HfType.Body,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
                lineHeight = 20.sp,
            )
            Spacer(Modifier.width(16.dp))
            Text(
                text = figure,
                color = figureColor,
                style = HfFigureStyles.Serif.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp,
                ),
                textAlign = TextAlign.End,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = detail,
            color = HfColors.Secondary,
            style = HfFigureStyles.Sans.copy(
                fontSize = 13.sp,
                lineHeight = 20.sp,
            ),
        )
    }
}

// ------------------------------------------------------------------- empty

@Composable
private fun EmptyTaxState() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        DoubleArchMark(modifier = Modifier.size(width = 44.dp, height = 52.dp))
        Spacer(Modifier.height(16.dp))
        Text(
            text = "No one in this scope yet",
            modifier = Modifier.semantics { heading() },
            color = HfColors.Ivory,
            fontFamily = HfType.Display,
            fontWeight = FontWeight.SemiBold,
            fontSize = 20.sp,
            lineHeight = 24.sp,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "Add holdings, or explore the sample data, and tax figures " +
                "will appear here — worked out per PAN.",
            color = HfColors.Secondary,
            fontFamily = HfType.Body,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun EmptyNote(title: String, body: String) {
    Column(modifier = Modifier.padding(vertical = 16.dp)) {
        Text(
            text = title,
            color = HfColors.Ivory,
            fontFamily = HfType.Display,
            fontWeight = FontWeight.SemiBold,
            fontSize = 17.sp,
            lineHeight = 24.sp,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = body,
            color = HfColors.Secondary,
            fontFamily = HfType.Body,
            fontSize = 14.sp,
            lineHeight = 20.sp,
        )
    }
}

// ------------------------------------------------- local thin-line marks

/** Signature double arch with a champagne lamp dot, drawn locally. */
@Composable
private fun DoubleArchMark(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val stroke = 2.dp.toPx()
        fun arch(inset: Float, color: Color) {
            val path = Path().apply {
                moveTo(inset, size.height - stroke)
                lineTo(inset, size.height * 0.44f)
                quadraticTo(inset, inset, size.width / 2f, inset)
                quadraticTo(size.width - inset, inset, size.width - inset, size.height * 0.44f)
                lineTo(size.width - inset, size.height - stroke)
            }
            drawPath(path, color = color, style = Stroke(width = stroke, cap = StrokeCap.Round))
        }
        arch(stroke, HfColors.Champagne)
        arch(size.width * 0.18f, HfColors.Hairline)
        drawCircle(
            color = HfColors.Champagne,
            radius = 3.dp.toPx(),
            center = Offset(size.width / 2f, size.height * 0.60f),
        )
    }
}

@Composable
private fun ChevronDownIcon() {
    Canvas(modifier = Modifier.size(16.dp)) {
        val stroke = 1.5.dp.toPx()
        drawLine(
            color = HfColors.Secondary,
            start = Offset(size.width * 0.20f, size.height * 0.36f),
            end = Offset(size.width * 0.50f, size.height * 0.64f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = HfColors.Secondary,
            start = Offset(size.width * 0.50f, size.height * 0.64f),
            end = Offset(size.width * 0.80f, size.height * 0.36f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
private fun CheckIcon() {
    Canvas(modifier = Modifier.size(16.dp)) {
        val stroke = 1.5.dp.toPx()
        drawLine(
            color = HfColors.Champagne,
            start = Offset(size.width * 0.16f, size.height * 0.54f),
            end = Offset(size.width * 0.42f, size.height * 0.78f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = HfColors.Champagne,
            start = Offset(size.width * 0.42f, size.height * 0.78f),
            end = Offset(size.width * 0.84f, size.height * 0.24f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}
