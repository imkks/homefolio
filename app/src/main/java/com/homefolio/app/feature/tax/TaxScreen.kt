package com.homefolio.app.feature.tax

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.HfType
import com.homefolio.app.ui.components.HideAmountsButton
import com.homefolio.app.ui.components.KeyValueRow
import com.homefolio.app.ui.components.PrimaryButton
import com.homefolio.app.ui.components.ScopeChips
import com.homefolio.app.ui.components.ScreenHeader
import com.homefolio.app.ui.components.SecondaryButton
import com.homefolio.app.ui.components.SectionCard
import com.homefolio.app.ui.components.SectionTitle
import com.homefolio.app.ui.state.HomefolioStateHolder
import com.homefolio.app.ui.state.PersonTaxState
import com.homefolio.app.ui.state.TaxUiState
import com.homefolio.app.ui.state.dateText
import com.homefolio.app.ui.state.moneyText
import com.homefolio.app.ui.state.shareText
import com.homefolio.app.ui.state.signedMoneyText
import com.homefolio.tax.FiscalYear

/**
 * Tax, wired to core:tax through the ledger mapper. Scope is shared with
 * Summary/Holdings; the FY selector recomputes realised gains, 112A
 * headroom (per PAN — Family shows each person separately) and, for the
 * current FY, harvesting candidates. Exports generate real CSV from the
 * same state and share it via the Android share sheet.
 */
@Composable
fun TaxScreen(state: HomefolioStateHolder) {
    val data by state.data.collectAsState()
    val scope by state.scope.collectAsState()
    val scopeId by state.scopeId.collectAsState()
    val amountsHidden by state.amountsHidden.collectAsState()
    val financialYear by state.financialYear.collectAsState()
    var yearMenuOpen by remember { mutableStateOf(false) }
    var exportPreview by remember { mutableStateOf<Pair<String, String>?>(null) }
    val context = LocalContext.current

    val tax = remember(data, scope, financialYear) {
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
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            ScopeChips(
                options = state.scopeOptions(data),
                selectedId = scopeId,
                onSelect = { state.selectScopeId(it) },
            )

            Column(
                modifier = Modifier.padding(horizontal = HfShape.PageMargin),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box {
                        Row(
                            modifier = Modifier
                                .heightIn(min = HfShape.MinTouchTarget)
                                .clip(RoundedCornerShape(14.dp))
                                .background(HfColors.Raised)
                                .border(1.dp, HfColors.Hairline, RoundedCornerShape(14.dp))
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
                                fontFamily = HfType.Body,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 15.sp,
                            )
                            Spacer(Modifier.width(8.dp))
                            Icon(
                                imageVector = Icons.Filled.KeyboardArrowDown,
                                contentDescription = null,
                                tint = HfColors.Secondary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        DropdownMenu(
                            expanded = yearMenuOpen,
                            onDismissRequest = { yearMenuOpen = false },
                            modifier = Modifier.background(HfColors.Higher),
                        ) {
                            state.availableFinancialYears.forEach { year ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = "FY ${year.label.replace("-", "–")}",
                                            color = if (year == financialYear) {
                                                HfColors.Champagne
                                            } else {
                                                HfColors.Ivory
                                            },
                                            fontFamily = HfType.Body,
                                            fontSize = 15.sp,
                                        )
                                    },
                                    onClick = {
                                        state.selectFinancialYear(year)
                                        yearMenuOpen = false
                                    },
                                )
                            }
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = "Prices as of ${state.asOf.dateText()}",
                        color = HfColors.MutedSlate,
                        fontFamily = HfType.Body,
                        fontSize = 13.sp,
                    )
                }

                if (tax.people.isEmpty()) {
                    SectionCard {
                        Text(
                            text = "No people in this scope yet. Add holdings or explore " +
                                "the sample data and tax figures will appear here, per PAN.",
                            color = HfColors.Secondary,
                            fontFamily = HfType.Body,
                            fontSize = 15.sp,
                            lineHeight = 22.sp,
                        )
                    }
                } else {
                    RealisedCard(tax = tax, amountsHidden = amountsHidden)
                    HeadroomCard(tax = tax, amountsHidden = amountsHidden)
                    HarvestingSection(tax = tax, amountsHidden = amountsHidden)

                    PrimaryButton(
                        text = "Download Schedule 112A worksheet",
                        onClick = {
                            exportPreview =
                                "Schedule 112A worksheet FY ${financialYear.label}" to
                                    worksheetCsv(tax)
                        },
                    )
                    SecondaryButton(
                        text = "Export CSV",
                        onClick = {
                            exportPreview =
                                "Homefolio tax summary FY ${financialYear.label}" to
                                    state.taxSummaryCsv(tax)
                        },
                    )
                }

                Text(
                    text = "Estimate only, based on rules checked " +
                        "${tax.rulesCheckedDate.dateText()}. Not tax advice. " +
                        "Confirm with your CA before filing.",
                    color = HfColors.MutedSlate,
                    fontFamily = HfType.Body,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                )
                Spacer(Modifier.height(8.dp))
            }
        }
    }

    exportPreview?.let { (title, csv) ->
        AlertDialog(
            onDismissRequest = { exportPreview = null },
            containerColor = HfColors.Raised,
            title = {
                Text(
                    text = title,
                    color = HfColors.Ivory,
                    fontFamily = HfType.Display,
                    fontWeight = FontWeight.SemiBold,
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
                        fontFamily = HfType.Mono,
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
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
                    Text("Share CSV", color = HfColors.Champagne)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { exportPreview = null },
                    modifier = Modifier.heightIn(min = HfShape.MinTouchTarget),
                ) {
                    Text("Close", color = HfColors.Secondary)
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

@Composable
private fun RealisedCard(tax: TaxUiState, amountsHidden: Boolean) {
    SectionCard {
        Text(
            text = "Realized gains this year" +
                if (tax.isFamilyScope) " · family total" else "",
            color = HfColors.Secondary,
            fontFamily = HfType.Body,
            fontSize = 14.sp,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = tax.realisedTotal.moneyText(hidden = amountsHidden),
            modifier = Modifier.semantics {
                contentDescription = if (amountsHidden) {
                    "Realized gains hidden"
                } else {
                    "Realized gains this year ${tax.realisedTotal.moneyText()}"
                }
            },
            color = HfColors.Ivory,
            fontFamily = HfType.Display,
            fontWeight = FontWeight.SemiBold,
            fontSize = 36.sp,
        )
        Spacer(Modifier.height(14.dp))
        Hairline()
        KeyValueRow(
            label = "Long-term (equity)",
            value = tax.longTermEquity.moneyText(hidden = amountsHidden),
        )
        Hairline()
        KeyValueRow(
            label = "Short-term (equity)",
            value = tax.shortTermEquity.moneyText(hidden = amountsHidden),
        )
        Hairline()
        KeyValueRow(
            label = "Other gains",
            value = tax.otherGains.moneyText(hidden = amountsHidden),
        )
        Hairline()
        KeyValueRow(
            label = "Dividends and interest",
            value = tax.dividendsAndInterest.moneyText(hidden = amountsHidden),
        )
        if (tax.unknownGainCount > 0) {
            Hairline()
            Text(
                text = "${tax.unknownGainCount} sale${if (tax.unknownGainCount == 1) "" else "s"} " +
                    "with unknown cost or date are excluded — unknown is never counted as ₹0.",
                modifier = Modifier.padding(vertical = 14.dp),
                color = HfColors.MutedSlate,
                fontFamily = HfType.Body,
                fontSize = 13.sp,
                lineHeight = 19.sp,
            )
        }
    }
}

@Composable
private fun HeadroomCard(tax: TaxUiState, amountsHidden: Boolean) {
    SectionCard {
        SectionTitle("Section 112A headroom")
        if (tax.isFamilyScope && tax.people.size > 1) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = "The exemption is per PAN, so each person has their own headroom.",
                color = HfColors.MutedSlate,
                fontFamily = HfType.Body,
                fontSize = 13.sp,
                lineHeight = 19.sp,
            )
        }
        tax.people.forEach { person ->
            Spacer(Modifier.height(16.dp))
            PersonHeadroom(person = person, amountsHidden = amountsHidden)
        }
    }
}

@Composable
private fun PersonHeadroom(person: PersonTaxState, amountsHidden: Boolean) {
    val estimate = person.estimate
    Column {
        Text(
            text = buildString {
                append(person.personName)
                person.maskedIdentifier?.let { append(" · $it") }
                append(
                    " — ${estimate.exemptionLimit.moneyText(hidden = amountsHidden)} exemption · " +
                        "${estimate.exemptionUsed.moneyText(hidden = amountsHidden)} used",
                )
            },
            color = HfColors.Secondary,
            fontFamily = HfType.Body,
            fontSize = 14.sp,
            lineHeight = 20.sp,
        )
        Spacer(Modifier.height(12.dp))
        val usedFraction = if (estimate.exemptionLimit.signum() == 0) {
            0f
        } else {
            (estimate.exemptionUsed.toFloat() / estimate.exemptionLimit.toFloat())
                .coerceIn(0f, 1f)
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(10.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(HfColors.Higher)
                .semantics {
                    contentDescription =
                        "${person.personName} section 112A exemption " +
                            "${estimate.exemptionLimit.moneyText()}, " +
                            "${estimate.exemptionUsed.moneyText()} used, " +
                            "${estimate.exemptionHeadroom.moneyText()} remaining"
                },
        ) {
            if (usedFraction > 0f) {
                Box(
                    modifier = Modifier
                        .weight(usedFraction)
                        .height(10.dp)
                        .background(HfColors.Champagne),
                )
            }
            if (usedFraction < 1f) {
                Spacer(Modifier.weight(1f - usedFraction))
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text = "${estimate.exemptionHeadroom.moneyText(hidden = amountsHidden)} of " +
                "long-term gains can still be booked tax-free this year.",
            color = HfColors.Ivory,
            fontFamily = HfType.Body,
            fontSize = 15.sp,
            lineHeight = 21.sp,
        )
    }
}

@Composable
private fun HarvestingSection(tax: TaxUiState, amountsHidden: Boolean) {
    SectionTitle("Harvesting candidates")
    val reports = tax.people.mapNotNull { person ->
        person.harvesting?.let { person to it }
    }
    if (reports.isEmpty()) {
        SectionCard {
            Text(
                text = "Harvesting is worked out for the current financial year. " +
                    "Pick FY ${FiscalYear.of(tax.rulesCheckedDate).label.replace("-", "–")} " +
                    "to see candidates.",
                color = HfColors.Secondary,
                fontFamily = HfType.Body,
                fontSize = 14.sp,
                lineHeight = 20.sp,
            )
        }
        return
    }
    SectionCard(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp)) {
        var first = true
        reports.forEach { (person, report) ->
            report.gainCandidates.forEach { candidate ->
                if (!first) Hairline()
                first = false
                Text(
                    text = "${candidate.name} · unrealized " +
                        "${candidate.unrealisedGain.signedMoneyText(hidden = amountsHidden)} · " +
                        "book ${candidate.suggestedHarvestGain.moneyText(hidden = amountsHidden)} " +
                        "within ${person.personName}'s headroom",
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 16.dp)
                        .semantics {
                            contentDescription =
                                "${candidate.name}, unrealized gain " +
                                    "${candidate.unrealisedGain.moneyText()}, book " +
                                    "${candidate.suggestedHarvestGain.moneyText()} within headroom"
                        },
                    color = HfColors.Ivory,
                    fontFamily = HfType.Body,
                    fontSize = 15.sp,
                    lineHeight = 21.sp,
                )
            }
            report.lossCandidates.forEach { candidate ->
                if (!first) Hairline()
                first = false
                Text(
                    text = buildString {
                        append("${candidate.name} · unrealized ")
                        append(candidate.unrealisedLoss.signedMoneyText(hidden = amountsHidden))
                        append(" · can offset ${candidate.canOffset}")
                        candidate.maxPotentialSaving?.let { saving ->
                            append(
                                " · harvesting saves about " +
                                    saving.moneyText(hidden = amountsHidden),
                            )
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 16.dp)
                        .semantics {
                            contentDescription =
                                "${candidate.name}, unrealized loss " +
                                    "${candidate.unrealisedLoss.abs().moneyText()}, " +
                                    "can offset ${candidate.canOffset}"
                        },
                    color = HfColors.Ivory,
                    fontFamily = HfType.Body,
                    fontSize = 15.sp,
                    lineHeight = 21.sp,
                )
            }
            report.becomingLongTermSoon.forEach { soon ->
                if (!first) Hairline()
                first = false
                Text(
                    text = "${soon.name} · becomes long-term on ${soon.longTermFrom.dateText()} " +
                        "(${soon.daysUntilLongTerm} days)",
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 16.dp),
                    color = HfColors.Secondary,
                    fontFamily = HfType.Body,
                    fontSize = 15.sp,
                    lineHeight = 21.sp,
                )
            }
        }
        if (first) {
            val excluded = reports.sumOf { it.second.excludedLotIdsWithReasons.size }
            Text(
                text = buildString {
                    append("No harvesting candidates right now. ")
                    if (excluded > 0) {
                        append(
                            "$excluded lots could not be assessed (unknown cost, date " +
                                "or STT status is never assumed).",
                        )
                    }
                },
                modifier = Modifier.padding(vertical = 16.dp),
                color = HfColors.Secondary,
                fontFamily = HfType.Body,
                fontSize = 14.sp,
                lineHeight = 20.sp,
            )
        }
    }
}
