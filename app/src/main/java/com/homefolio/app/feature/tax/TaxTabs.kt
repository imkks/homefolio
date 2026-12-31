package com.homefolio.app.feature.tax

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.homefolio.app.data.model.PortfolioData
import com.homefolio.app.ui.components.DeltaText
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HfChip
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfIcon
import com.homefolio.app.ui.components.HfIcons
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.HfSpace
import com.homefolio.app.ui.components.HfTextStyles
import com.homefolio.app.ui.components.KeyValueRow
import com.homefolio.app.ui.components.QuietAction
import com.homefolio.app.ui.components.SectionCard
import com.homefolio.app.ui.components.SectionTitle
import com.homefolio.app.ui.components.hfFieldColors
import com.homefolio.app.ui.state.PersonTaxState
import com.homefolio.app.ui.state.TaxUiState
import com.homefolio.app.ui.state.dateText
import com.homefolio.app.ui.state.moneyText
import com.homefolio.app.ui.state.quantityText
import com.homefolio.app.ui.state.signedMoneyText
import com.homefolio.app.ui.state.toLongRupeesOrNull
import com.homefolio.ledger.HoldingsProjector
import com.homefolio.model.Dividend
import com.homefolio.model.DividendReinvest
import com.homefolio.model.Interest
import com.homefolio.model.Money
import com.homefolio.model.PanScope
import com.homefolio.model.Reversal
import com.homefolio.tax.ClassifiedGain
import com.homefolio.tax.IncomeKind
import com.homefolio.tax.SectionKind
import java.math.BigDecimal
import java.time.LocalDate

/**
 * Web Tax tabs and sections (docs/web-ui-map.md §7): exemption
 * strip, realised disposals with rule details, incomplete sales,
 * speculative section, harvesting intro/exclusions, dividends &
 * interest breakdown, announced-dividends and foreign-assets
 * honest-unavailable states. Everything renders from the same
 * TaxUiState / ledger the existing Tax screen already computes;
 * unknown gain/cost/date stays "—" with the reason, never ₹0.
 */
internal enum class TaxTab(val label: String) {
    REALIZED("Realized gains"),
    HARVESTING("Tax harvesting"),
    INCOME("Dividends & Interest"),
    FOREIGN("Foreign assets"),
}

@Composable
internal fun TaxTabStrip(
    selected: TaxTab,
    realizedCount: Int,
    incomeCount: Int,
    showForeign: Boolean,
    familyScope: Boolean,
    onSelect: (TaxTab) -> Unit,
) {
    val tabs = TaxTab.entries.filter { it != TaxTab.FOREIGN || showForeign }
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(HfSpace.Sm),
    ) {
        items(tabs, key = { it.name }) { tab ->
            val label = when (tab) {
                TaxTab.REALIZED -> if (familyScope) {
                    "Realized gains & 112A ($realizedCount)"
                } else {
                    "Realized gains ($realizedCount)"
                }
                TaxTab.INCOME -> "Dividends & Interest ($incomeCount)"
                else -> tab.label
            }
            HfChip(
                label = label,
                selected = tab == selected,
                contentDescription = "$label tab",
                onClick = { onSelect(tab) },
            )
        }
    }
}

private fun allPeople(tax: TaxUiState): List<PersonTaxState> =
    tax.people + listOfNotNull(tax.unattributed)

/** Exemption summary strip (§7.2): four stat cards, stacked on phone. */
@Composable
internal fun ExemptionStrip(tax: TaxUiState, amountsHidden: Boolean) {
    val people = allPeople(tax)
    val headroom = people.filter { !it.isUnattributed }
        .fold(BigDecimal.ZERO) { acc, person -> acc + person.effectiveHeadroom }
    val exemptionLimit = tax.people
        .fold(BigDecimal.ZERO) { acc, person ->
            acc + person.estimate.exemptionLimit
        }
    val exemptionUsed = tax.people
        .fold(BigDecimal.ZERO) { acc, person ->
            acc + person.estimate.exemptionUsed
        }
    var showLeavesOut by remember { mutableStateOf(false) }
    val leavesOut = buildList {
        if (tax.unknownGainCount > 0) {
            add(
                "${tax.unknownGainCount} sale(s) with unknown cost or " +
                    "date are left out entirely.",
            )
        }
        add("Slab-rate tax on other gains and income (your slab is not known here).")
        add("Surcharge and marginal relief.")
        add("Basic-exemption shortfall and rebate.")
        if (tax.speculativeMatchCount > 0) {
            add("Speculative (same-day) profit is slab income, not in this estimate.")
        }
    }

    // Unknown gains are left out of every total: all-unknown is
    // "—", some-unknown is labelled partial at the figure.
    fun counts(predicate: (SectionKind) -> Boolean): Pair<Int, Int> {
        val rows = people.flatMap { it.estimate.classified }
            .filter { predicate(it.sectionKind) }
        return rows.count { it.gain != null } to
            rows.count { it.gain == null }
    }
    fun partialNote(counts: Pair<Int, Int>): String = when {
        counts.second == 0 -> ""
        counts.first == 0 -> " · unknown: ${counts.second} sale(s) " +
            "with unknown gain, none counted as ₹0"
        else -> " · partial: ${counts.second} sale(s) with " +
            "unknown gain left out"
    }
    fun gainValue(
        amount: BigDecimal,
        counts: Pair<Int, Int>,
    ): String = if (counts.first == 0 && counts.second > 0) {
        "—"
    } else {
        amount.signedMoneyText(hidden = amountsHidden)
    }
    val ltcgCounts = counts { it == SectionKind.EQUITY_LTCG }
    val stcgCounts = counts { it == SectionKind.EQUITY_STCG }
    val otherCounts = counts {
        it != SectionKind.EQUITY_LTCG && it != SectionKind.EQUITY_STCG &&
            it != SectionKind.UNKNOWN
    }

    Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Md)) {
        SectionCard(
            contentPadding = PaddingValues(
                horizontal = HfSpace.Xl,
                vertical = HfSpace.Xs,
            ),
        ) {
            KeyValueRow(
                label = "Equity LTCG (112A)",
                supporting = "Tax-free room left: " +
                    headroom.moneyText(hidden = amountsHidden) +
                    if (tax.isFamilyScope && tax.people.size > 1) {
                        " across PANs — the exemption is per PAN"
                    } else {
                        ""
                    } + partialNote(ltcgCounts),
                value = gainValue(tax.longTermEquity, ltcgCounts),
                valueColor = when {
                    tax.longTermEquity.signum() > 0 -> HfColors.Champagne
                    tax.longTermEquity.signum() < 0 -> HfColors.LossRose
                    else -> HfColors.Ivory
                },
            )
            if (exemptionLimit.signum() > 0) {
                val usedFraction = (exemptionUsed.toFloat() /
                    exemptionLimit.toFloat()).coerceIn(0f, 1f)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = HfSpace.Md)
                        .height(HfSpace.Sm)
                        .clip(RoundedCornerShape(HfShape.BarRadius))
                        .background(HfColors.Higher)
                        .semantics {
                            contentDescription = if (amountsHidden) {
                                "Section 112A exemption, amounts hidden"
                            } else {
                                "Section 112A exemption " +
                                    "${exemptionLimit.moneyText()}, " +
                                    "${exemptionUsed.moneyText()} used, " +
                                    "${headroom.moneyText()} tax-free " +
                                    "room left"
                            }
                        },
                ) {
                    if (usedFraction > 0f) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(usedFraction)
                                .height(HfSpace.Sm)
                                .clip(RoundedCornerShape(HfShape.BarRadius))
                                .background(
                                    if (usedFraction >= 1f) {
                                        HfColors.LossRose
                                    } else {
                                        HfColors.Champagne
                                    },
                                ),
                        )
                    }
                }
            }
            Hairline()
            KeyValueRow(
                label = "Equity STCG (111A)",
                supporting = "Exemption set against 10% gains first " +
                    "(the reading used here; not verified)" +
                    partialNote(stcgCounts),
                value = gainValue(tax.shortTermEquity, stcgCounts),
                valueColor = when {
                    tax.shortTermEquity.signum() > 0 -> HfColors.Champagne
                    tax.shortTermEquity.signum() < 0 -> HfColors.LossRose
                    else -> HfColors.Ivory
                },
            )
            Hairline()
            KeyValueRow(
                label = "Debt / specified funds & other gains",
                supporting = "Gains taxed at slab rates where the " +
                    "section says so" + partialNote(otherCounts),
                value = gainValue(tax.otherGains, otherCounts),
                valueColor = when {
                    tax.otherGains.signum() > 0 -> HfColors.Champagne
                    tax.otherGains.signum() < 0 -> HfColors.LossRose
                    else -> HfColors.Ivory
                },
            )
            Hairline()
            KeyValueRow(
                label = "Est. CG tax (all capital gains)",
                supporting = "Not verified · losses set off " +
                    "lowest-taxed first · includes 4% cess on " +
                    "special-rate gains" +
                    if (tax.unknownGainCount > 0) {
                        " · partial: ${tax.unknownGainCount} sale(s) " +
                            "with unknown gain left out"
                    } else {
                        ""
                    },
                value = tax.estimatedKnownTax.moneyText(
                    hidden = amountsHidden,
                ),
            )
            QuietAction(
                text = if (showLeavesOut) {
                    "Hide what this estimate leaves out"
                } else {
                    "What this estimate leaves out (${leavesOut.size})"
                },
                onClick = { showLeavesOut = !showLeavesOut },
            )
            if (showLeavesOut) {
                leavesOut.forEach { line ->
                    Text(
                        text = "• $line",
                        modifier = Modifier.padding(bottom = HfSpace.Sm),
                        style = HfTextStyles.BodySmall.copy(
                            color = HfColors.Secondary,
                        ),
                    )
                }
            }
        }
        Text(
            text = "Totals cover the selected scope and asset " +
                "bucket; the search below only filters rows.",
            style = HfTextStyles.Caption.copy(color = HfColors.MutedSlate),
        )
    }
}

/** Totals by section/rate, disposals, incomplete, speculative (§7.3). */
@Composable
internal fun TaxRealizedSections(
    tax: TaxUiState,
    data: PortfolioData,
    scope: PanScope,
    amountsHidden: Boolean,
) {
    val classified = remember(tax) {
        allPeople(tax).flatMap { person ->
            person.estimate.classified.map { person to it }
        }.sortedWith(
            compareByDescending<Pair<PersonTaxState, ClassifiedGain>> {
                it.second.lot.saleDate
            }.thenBy { it.second.lot.name.lowercase() },
        )
    }
    var query by rememberSaveable { mutableStateOf("") }
    val shown = remember(classified, query) {
        if (query.isBlank()) {
            classified
        } else {
            classified.filter { (_, gain) ->
                gain.lot.name.contains(query, ignoreCase = true) ||
                    gain.sectionLabel.contains(query, ignoreCase = true) ||
                    (gain.lot.isin?.contains(query, ignoreCase = true) == true)
            }
        }
    }
    val incomplete = classified.filter { it.second.gain == null }

    Column(verticalArrangement = Arrangement.spacedBy(HfSpace.SectionGap)) {
        // Totals by section and rate.
        Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Md)) {
            SectionTitle("Totals by section and rate")
            SectionCard(
                contentPadding = PaddingValues(
                    horizontal = HfSpace.Xl,
                    vertical = HfSpace.Xs,
                ),
            ) {
                val groups = classified.groupBy {
                    it.second.sectionLabel to it.second.specialRate
                }.entries.sortedBy { it.key.first }
                if (groups.isEmpty()) {
                    EmptyLine("No realised disposals in this year yet.")
                }
                groups.forEachIndexed { index, (key, rows) ->
                    if (index > 0) Hairline()
                    val (section, rate) = key
                    val saleValue = rows.fold(BigDecimal.ZERO) { acc, row ->
                        acc + row.second.lot.saleConsiderationTotal
                    }
                    val costKnown = rows.mapNotNull { it.second.effectiveCost }
                    val cost = if (costKnown.isEmpty()) {
                        null
                    } else {
                        costKnown.fold(BigDecimal.ZERO, BigDecimal::add)
                    }
                    val expenses = rows.fold(BigDecimal.ZERO) { acc, row ->
                        acc + row.second.lot.transferExpenses
                    }
                    val gainKnown = rows.mapNotNull { it.second.gain }
                    val gain = if (gainKnown.isEmpty()) {
                        null
                    } else {
                        gainKnown.fold(BigDecimal.ZERO, BigDecimal::add)
                    }
                    val unknown = rows.count { it.second.gain == null }
                    Column(modifier = Modifier.padding(vertical = HfSpace.Md)) {
                        Row(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = section + rate?.let {
                                    " · ${(it * BigDecimal(100))
                                        .stripTrailingZeros()
                                        .toPlainString()}%"
                                }.orEmpty(),
                                modifier = Modifier.weight(1f),
                                style = HfTextStyles.CardTitle.copy(
                                    color = HfColors.Ivory,
                                ),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.width(HfSpace.Md))
                            DeltaText(
                                amount = gain.toLongRupeesOrNull(),
                                // All-unknown group is "—", not masked/₹0.
                                hidden = amountsHidden && gain != null,
                                style = HfTextStyles.Figure,
                                textAlign = TextAlign.End,
                            )
                        }
                        Spacer(Modifier.height(HfSpace.Xs))
                        Text(
                            text = "${rows.size} rows · sale " +
                                "${saleValue.moneyText(hidden = amountsHidden)}" +
                                " · cost ${cost.moneyText(hidden = amountsHidden)}" +
                                " · expenses " +
                                expenses.moneyText(hidden = amountsHidden) +
                                if (unknown > 0) {
                                    " · partial: $unknown with unknown " +
                                        "gain left out"
                                } else {
                                    ""
                                },
                            style = HfTextStyles.BodySmall.copy(
                                color = HfColors.Secondary,
                            ),
                        )
                    }
                }
                // Loss carry-forward.
                val carryRows = buildList {
                    if (tax.carryForwardShortTermLoss.signum() > 0) {
                        add(
                            "Short-term loss" to
                                tax.carryForwardShortTermLoss,
                        )
                    }
                    if (tax.carryForwardLongTermLoss.signum() > 0) {
                        add(
                            "Long-term loss" to
                                tax.carryForwardLongTermLoss,
                        )
                    }
                    tax.carryForwardSpeculativeLoss
                        ?.takeIf { it.signum() > 0 }
                        ?.let { add("Speculation loss" to it) }
                }
                if (carryRows.isNotEmpty()) {
                    Hairline()
                    Text(
                        text = "Losses carried forward",
                        modifier = Modifier.padding(top = HfSpace.Md),
                        style = HfTextStyles.Caption.copy(
                            color = HfColors.MutedSlate,
                        ),
                    )
                    carryRows.forEach { (label, amount) ->
                        KeyValueRow(
                            label = label,
                            supporting = when (label) {
                                "Short-term loss" ->
                                    "STCL · up to 8 years"
                                "Long-term loss" ->
                                    "LTCL · up to 8 years, against " +
                                        "long-term gains only"
                                else ->
                                    "Speculation · up to 4 years, " +
                                        "against speculation profit only"
                            },
                            value = amount.moneyText(hidden = amountsHidden),
                            valueColor = HfColors.LossRose,
                            subRow = true,
                        )
                    }
                }
            }
        }

        // Realised disposals with expandable rule details.
        Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Md)) {
            SectionTitle("Realized disposals (${classified.size})")
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .semantics {
                        contentDescription = "Filter realized disposals"
                    },
                placeholder = {
                    Text(
                        text = "Filter realized disposals…",
                        style = HfTextStyles.Input.copy(
                            color = HfColors.MutedSlate,
                        ),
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
                singleLine = true,
                textStyle = HfTextStyles.Input.copy(color = HfColors.Ivory),
                shape = RoundedCornerShape(HfShape.ControlRadius),
                colors = hfFieldColors(),
            )
            SectionCard(
                contentPadding = PaddingValues(
                    horizontal = HfSpace.Xl,
                    vertical = HfSpace.Xs,
                ),
            ) {
                if (shown.isEmpty()) {
                    EmptyLine(
                        if (classified.isEmpty()) {
                            "No sales in FY ${tax.financialYear.label} yet."
                        } else {
                            "No disposals match this filter."
                        },
                    )
                }
                shown.forEachIndexed { index, (person, gain) ->
                    if (index > 0) Hairline()
                    DisposalRow(person, gain, amountsHidden)
                }
            }
        }

        // Bonus stripping (s.94(8)): ignored losses and the cost
        // added to bonus units still held, from the same
        // evaluation that adjusted the estimate above.
        val bonusNotes = allPeople(tax).flatMap { person ->
            person.bonusStrippingNotes.map { person to it }
        }
        if (bonusNotes.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Md)) {
                SectionTitle(
                    "Bonus stripping (${bonusNotes.size})",
                )
                Text(
                    text = "Bought within 3 months before a bonus " +
                        "record date, sold the originals at a loss " +
                        "within 9 months after it while keeping the " +
                        "bonus units: that loss is ignored and " +
                        "becomes cost of the bonus units (s.94(8), " +
                        "not verified). Record date is the bonus " +
                        "event date recorded in your ledger.",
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
                    bonusNotes.forEachIndexed { index, (person, note) ->
                        if (index > 0) Hairline()
                        Column(
                            modifier = Modifier
                                .padding(vertical = HfSpace.Md),
                        ) {
                            Text(
                                text = note.instrumentName,
                                style = HfTextStyles.CardTitle.copy(
                                    color = HfColors.Ivory,
                                ),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(HfSpace.Xs))
                            Text(
                                text = if (note.bonusCostUnknown) {
                                    "${person.personName} · sold " +
                                        "${note.saleDate.dateText()} · " +
                                        "bonus record date " +
                                        "${note.recordDate.dateText()} · " +
                                        "Loss ignored: unknown — " +
                                        "bonus cost is unknown, " +
                                        "never ₹0"
                                } else {
                                    "${person.personName} · sold " +
                                        "${note.saleDate.dateText()} · " +
                                        "bonus record date " +
                                        "${note.recordDate.dateText()} · " +
                                        "Loss ignored " +
                                        note.ignoredLoss.moneyText(
                                            hidden = amountsHidden,
                                        ) +
                                        " · Bonus cost + " +
                                        note.bonusCostAdded.moneyText(
                                            hidden = amountsHidden,
                                        )
                                },
                                style = HfTextStyles.BodySmall.copy(
                                    color = HfColors.Secondary,
                                ),
                            )
                            note.warnings.forEach { warning ->
                                Spacer(Modifier.height(HfSpace.Xs))
                                Text(
                                    text = warning,
                                    style = HfTextStyles.Caption.copy(
                                        color = HfColors.MutedSlate,
                                    ),
                                )
                            }
                        }
                    }
                }
            }
        }

        // Incomplete sales (§7.3): inline fix guidance, honest unknowns.
        if (incomplete.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Md)) {
                SectionTitle("Incomplete sales (${incomplete.size})")
                Text(
                    text = "These sales are left out of every total " +
                        "until the missing fact is recorded. Unknown " +
                        "is never counted as ₹0.",
                    style = HfTextStyles.BodySmall.copy(
                        color = HfColors.Secondary,
                    ),
                )
                SectionCard(
                    contentPadding = PaddingValues(
                        horizontal = HfSpace.Xl,
                        vertical = HfSpace.Xs,
                    ),
                ) {
                    incomplete.forEachIndexed { index, (person, gain) ->
                        if (index > 0) Hairline()
                        Column(
                            modifier = Modifier.padding(vertical = HfSpace.Md),
                        ) {
                            Text(
                                text = gain.lot.name,
                                style = HfTextStyles.CardTitle.copy(
                                    color = HfColors.Ivory,
                                ),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(HfSpace.Xs))
                            Text(
                                text = buildString {
                                    append(person.personName)
                                    append(
                                        " · sold ${gain.lot.saleDate.dateText()}",
                                    )
                                    append(" · ${gain.sectionLabel}")
                                    append(
                                        " · proceeds " + gain.lot
                                            .saleConsiderationTotal
                                            .moneyText(hidden = amountsHidden),
                                    )
                                },
                                style = HfTextStyles.BodySmall.copy(
                                    color = HfColors.Secondary,
                                ),
                            )
                            val missing = buildList {
                                if (gain.lot.costTotal == null) {
                                    add(
                                        "purchase cost unknown — enter " +
                                            "cost & date on the holding, or " +
                                            "import your broker's tradebook " +
                                            "for the price (Inbox)",
                                    )
                                }
                                if (gain.lot.acquisitionDate == null) {
                                    add(
                                        "purchase date unknown — enter " +
                                            "it on the holding (Holdings)",
                                    )
                                }
                                if (gain.effectiveCost == null &&
                                    gain.lot.costTotal != null
                                ) {
                                    add(
                                        "31 Jan 2018 value or STT status " +
                                            "needed — check tax details " +
                                            "on the holding",
                                    )
                                }
                            }
                            missing.forEach { line ->
                                Spacer(Modifier.height(HfSpace.Xs))
                                Text(
                                    text = "• $line",
                                    style = HfTextStyles.BodySmall.copy(
                                        color = HfColors.MutedSlate,
                                    ),
                                )
                            }
                            gain.warnings.forEach { warning ->
                                Spacer(Modifier.height(HfSpace.Xs))
                                Text(
                                    text = warning,
                                    style = HfTextStyles.Caption.copy(
                                        color = HfColors.MutedSlate,
                                    ),
                                )
                            }
                        }
                    }
                }
            }
        }

        SpeculativeSection(tax, data, scope, amountsHidden)
    }
}

@Composable
private fun DisposalRow(
    person: PersonTaxState,
    gain: ClassifiedGain,
    amountsHidden: Boolean,
) {
    var expanded by remember(gain.lot.id) { mutableStateOf(false) }
    val lot = gain.lot
    Column(modifier = Modifier.padding(vertical = HfSpace.Md)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(HfShape.ControlRadius))
                .clickable(role = Role.Button) { expanded = !expanded }
                .semantics {
                    contentDescription = "${lot.name}, ${gain.sectionLabel}, " +
                        "sold ${lot.saleDate.dateText()}. " +
                        if (expanded) {
                            "Hide rule details"
                        } else {
                            "Show rule details"
                        }
                },
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = lot.name,
                    style = HfTextStyles.CardTitle.copy(color = HfColors.Ivory),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(HfSpace.Xs))
                Text(
                    text = buildString {
                        append(person.personName)
                        append(" · sold ${lot.saleDate.dateText()}")
                        append(" · acquired ${lot.acquisitionDate.dateText()}")
                        append(" · ${gain.sectionLabel}")
                        lot.quantity?.let { qty ->
                            append(
                                " · " + if (amountsHidden) {
                                    "••••• units"
                                } else {
                                    "${qty.quantityText()} units"
                                },
                            )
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
                    text = "Cost ${gain.effectiveCost.moneyText(hidden = amountsHidden)}" +
                        " · proceeds " +
                        lot.saleConsiderationTotal.moneyText(
                            hidden = amountsHidden,
                        ),
                    style = HfTextStyles.BodySmall.copy(
                        color = HfColors.MutedSlate,
                    ),
                )
            }
            Spacer(Modifier.width(HfSpace.Md))
            Column(horizontalAlignment = Alignment.End) {
                if (gain.gain == null) {
                    Text(
                        text = "—",
                        style = HfTextStyles.Figure.copy(
                            color = HfColors.MutedSlate,
                        ),
                    )
                    Text(
                        text = "unknown",
                        style = HfTextStyles.Caption.copy(
                            color = HfColors.MutedSlate,
                        ),
                    )
                } else {
                    DeltaText(
                        amount = gain.gain.toLongRupeesOrNull(),
                        hidden = amountsHidden,
                        style = HfTextStyles.Figure,
                        textAlign = TextAlign.End,
                    )
                }
                Spacer(Modifier.height(HfSpace.Xs))
                Text(
                    text = if (expanded) "Hide rules" else "Rules",
                    style = HfTextStyles.Caption.copy(
                        color = HfColors.Champagne,
                    ),
                )
            }
        }
        if (expanded) {
            Spacer(Modifier.height(HfSpace.Sm))
            val details = buildList {
                add("Section: ${gain.sectionLabel}")
                gain.specialRate?.let { rate ->
                    add(
                        "Rate: ${(rate * BigDecimal(100))
                            .stripTrailingZeros().toPlainString()}%",
                    )
                }
                add(
                    "Term: " + when (gain.term.name) {
                        "LONG" -> "long-term"
                        "SHORT" -> "short-term"
                        "DEEMED_SHORT" -> "deemed short-term"
                        "EXEMPT_REDEMPTION" -> "exempt redemption"
                        else -> "unknown"
                    } + " (threshold ${gain.longTermThresholdMonths} months)",
                )
                if (gain.eligible112A) {
                    add("Eligible for the 112A exemption.")
                }
                if (gain.grandfatheringApplied) {
                    add(
                        "31 Jan 2018 grandfathering applied to the cost.",
                    )
                }
                if (gain.lossNotSetOff) {
                    add(
                        "This loss is reported but not set off or " +
                            "carried forward (not verified reading).",
                    )
                }
                lot.transferExpenses.takeIf { it.signum() > 0 }?.let {
                    add(
                        "Transfer expenses: " +
                            it.moneyText(hidden = amountsHidden),
                    )
                }
                person.bonusStrippingNotes
                    .filter { it.lotId == lot.id }
                    .forEach { note ->
                        if (note.bonusCostUnknown) {
                            add(
                                "Bonus stripping may apply (record " +
                                    "date ${note.recordDate.dateText()}): " +
                                    "ignored loss and bonus cost " +
                                    "unknown, never zero.",
                            )
                        } else {
                            add(
                                "Bonus stripping: loss ignored " +
                                    note.ignoredLoss.moneyText(
                                        hidden = amountsHidden,
                                    ) +
                                    ", added to bonus units' cost " +
                                    "(record date " +
                                    "${note.recordDate.dateText()}).",
                            )
                        }
                    }
                addAll(gain.warnings)
            }
            details.forEach { line ->
                Text(
                    text = "• $line",
                    modifier = Modifier.padding(bottom = HfSpace.Xs),
                    style = HfTextStyles.BodySmall.copy(
                        color = HfColors.Secondary,
                    ),
                )
            }
        }
    }
}

/** Speculative / intraday section (§7.3), from the FIFO projection. */
@Composable
private fun SpeculativeSection(
    tax: TaxUiState,
    data: PortfolioData,
    scope: PanScope,
    amountsHidden: Boolean,
) {
    val matches = remember(data, scope, tax.financialYear) {
        HoldingsProjector.project(
            data.events,
            scope = scope,
            context = data.projectionContext(),
        ).speculativeMatches.filter { it.tradeDate in tax.financialYear }
            .sortedByDescending { it.tradeDate }
    }
    Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Md)) {
        SectionTitle("Speculative / intraday (${matches.size})")
        Text(
            text = "Same-day buy and sell of the same share in the " +
                "same account is speculation income at slab, kept " +
                "out of capital gains. Not verified: no rule " +
                "prescribes matching same-day trades before FIFO. " +
                "STT is not recorded separately here, so it is not " +
                "shown or deducted again.",
            style = HfTextStyles.BodySmall.copy(color = HfColors.Secondary),
        )
        SectionCard(
            contentPadding = PaddingValues(
                horizontal = HfSpace.Xl,
                vertical = HfSpace.Xs,
            ),
        ) {
            if (matches.isEmpty()) {
                EmptyLine("No same-day trades in this year.")
            }
            matches.forEachIndexed { index, match ->
                if (index > 0) Hairline()
                val name = data.instrumentsById[match.instrumentId]?.name
                    ?: "—"
                val account = data.accountsById[match.accountId]?.label
                Column(modifier = Modifier.padding(vertical = HfSpace.Md)) {
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = name,
                                style = HfTextStyles.CardTitle.copy(
                                    color = HfColors.Ivory,
                                ),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(HfSpace.Xs))
                            Text(
                                text = buildString {
                                    append(match.tradeDate.dateText())
                                    account?.let { append(" · $it") }
                                    append(
                                        " · " + if (amountsHidden) {
                                            "••••• units"
                                        } else {
                                            "${match.quantity.quantityText()} units"
                                        },
                                    )
                                },
                                style = HfTextStyles.BodySmall.copy(
                                    color = HfColors.Secondary,
                                ),
                            )
                            Spacer(Modifier.height(HfSpace.Xs))
                            Text(
                                text = "Buy " +
                                    match.buyAmount.moneyText(
                                        hidden = amountsHidden,
                                    ) +
                                    " · sale " +
                                    match.sellAmount.moneyText(
                                        hidden = amountsHidden,
                                    ),
                                style = HfTextStyles.BodySmall.copy(
                                    color = HfColors.MutedSlate,
                                ),
                            )
                        }
                        Spacer(Modifier.width(HfSpace.Md))
                        if (match.gain == null) {
                            Text(
                                text = "—",
                                style = HfTextStyles.Figure.copy(
                                    color = HfColors.MutedSlate,
                                ),
                            )
                        } else {
                            DeltaText(
                                amount = match.gain.toLongRupeesOrNull(),
                                hidden = amountsHidden,
                                style = HfTextStyles.Figure,
                                textAlign = TextAlign.End,
                            )
                        }
                    }
                }
            }
            if (matches.isNotEmpty()) {
                Hairline()
                KeyValueRow(
                    label = "Net speculative gain",
                    supporting = "Taxed at slab; a loss carries " +
                        "forward against speculation profit only",
                    value = tax.speculativeNetGain.moneyText(
                        hidden = amountsHidden,
                    ),
                )
            }
        }
    }
}

/** Harvesting intro + excluded lots + notes (§7.4). */
@Composable
internal fun TaxHarvestingIntro(tax: TaxUiState, amountsHidden: Boolean) {
    val headroom = tax.people.fold(BigDecimal.ZERO) { acc, person ->
        acc + person.effectiveHeadroom
    }
    val excluded = tax.people.flatMap { person ->
        person.harvesting?.excludedLotIdsWithReasons.orEmpty()
            .map { person.personName to it.second }
    }
    val notes = tax.people.flatMap {
        it.harvesting?.notes.orEmpty()
    }.distinct()
    Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Md)) {
        SectionCard {
            SectionTitle("Tax harvesting and tax-free room")
            Spacer(Modifier.height(HfSpace.Sm))
            Text(
                text = if (headroom.signum() > 0) {
                    "Tax-free room left: " +
                        headroom.moneyText(hidden = amountsHidden) +
                        if (tax.isFamilyScope && tax.people.size > 1) {
                            " across PANs (per-PAN below). Realised " +
                                "losses are offset first."
                        } else {
                            ". Realised losses are offset first."
                        }
                } else {
                    "No tax-free room left this year. Loss harvesting " +
                        "can still offset gains already booked."
                },
                style = HfTextStyles.BodySmall.copy(
                    color = HfColors.Secondary,
                ),
            )
            val bonusCostAdded = tax.people.fold(BigDecimal.ZERO) {
                acc, person -> acc + person.bonusCostAddedToOpenLots
            }
            if (bonusCostAdded.signum() > 0) {
                Spacer(Modifier.height(HfSpace.Xs))
                Text(
                    text = "Bonus-stripping adjustment: " +
                        bonusCostAdded.moneyText(
                            hidden = amountsHidden,
                        ) +
                        " of ignored loss is included in the cost " +
                        "of bonus lots still held (s.94(8)).",
                    style = HfTextStyles.BodySmall.copy(
                        color = HfColors.Secondary,
                    ),
                )
            }
            Spacer(Modifier.height(HfSpace.Xs))
            Text(
                text = "Candidates, not advice. Candidates identify " +
                    "lots; they are not a recommendation to trade. " +
                    "Selling and repurchasing " +
                    "resets cost and holding period and incurs charges.",
                style = HfTextStyles.Caption.copy(color = HfColors.MutedSlate),
            )
        }
        if (excluded.isNotEmpty()) {
            SectionCard(
                contentPadding = PaddingValues(
                    horizontal = HfSpace.Xl,
                    vertical = HfSpace.Xs,
                ),
            ) {
                Text(
                    text = "Left out (${excluded.size} lots)",
                    modifier = Modifier.padding(top = HfSpace.Md),
                    style = HfTextStyles.CardTitle.copy(color = HfColors.Ivory),
                )
                excluded.forEach { (personName, reason) ->
                    Text(
                        text = "• $personName: $reason",
                        modifier = Modifier.padding(vertical = HfSpace.Xs),
                        style = HfTextStyles.BodySmall.copy(
                            color = HfColors.Secondary,
                        ),
                    )
                }
                Spacer(Modifier.height(HfSpace.Sm))
            }
        }
        notes.forEach { note ->
            Text(
                text = note,
                style = HfTextStyles.Caption.copy(color = HfColors.MutedSlate),
            )
        }
    }
}

private fun incomeKindLabel(kind: IncomeKind): String = when (kind) {
    IncomeKind.DIVIDEND_EQUITY -> "Dividends (shares)"
    IncomeKind.MF_IDCW -> "Mutual fund IDCW"
    IncomeKind.FD_INTEREST -> "Fixed deposit interest"
    IncomeKind.SAVINGS_INTEREST -> "Savings interest"
    IncomeKind.BOND_INTEREST -> "Bond interest"
    IncomeKind.SGB_INTEREST -> "SGB coupons"
    IncomeKind.PPF_INTEREST -> "PPF interest (exempt)"
    IncomeKind.EPF_INTEREST -> "EPF interest"
    IncomeKind.NPS_ANNUITY -> "NPS annuity"
    IncomeKind.NPS_LUMPSUM_WITHDRAWAL -> "NPS withdrawal"
    IncomeKind.NPS_INTEREST -> "NPS growth (taxed on withdrawal)"
    IncomeKind.OTHER -> "Other income"
}

/** Dividends & Interest tab (§7.5) + announced-dividends state. */
@Composable
internal fun TaxIncomeSections(
    tax: TaxUiState,
    data: PortfolioData,
    scope: PanScope,
    amountsHidden: Boolean,
) {
    val people = allPeople(tax)
    val byKind = remember(tax) {
        val totals = linkedMapOf<IncomeKind, BigDecimal>()
        people.forEach { person ->
            person.incomeSummary.totalsByKind.forEach { (kind, total) ->
                totals[kind] = (totals[kind] ?: BigDecimal.ZERO) + total
            }
        }
        totals.entries.filter { it.value.signum() != 0 }
            .sortedByDescending { it.value }
    }
    // Per-instrument payouts from the ledger itself, in scope + FY.
    val payouts = remember(data, scope, tax.financialYear) {
        val reversedIds = data.events.filterIsInstance<Reversal>()
            .map { it.reversesEventId }.toSet()
        val context = data.projectionContext()
        data.events.filter { event ->
            event !is Reversal && event.id !in reversedIds &&
                (event is Dividend || event is Interest ||
                    event is DividendReinvest) &&
                event.meta.businessDate?.let { it in tax.financialYear } ==
                true &&
                scope.includes(context.effectivePersonId(event))
        }.sortedByDescending { it.meta.businessDate }
    }
    val byInstrument = remember(payouts, data) {
        payouts.groupBy { it.meta.instrumentId }.entries
            .sortedByDescending { entry ->
                entry.value.mapNotNull { payoutMoney(it) }
                    .filter { it.currency == Money.INR }
                    .fold(BigDecimal.ZERO) { acc, money ->
                        acc + money.amount
                    }
            }
    }
    // Monthly Apr–Mar buckets for the cashflow strip. Rupee
    // buckets only: unknown amounts and non-INR payouts are
    // counted and labelled, never folded in as ₹0 / rupees.
    val monthly = remember(payouts, tax.financialYear) {
        val buckets = MutableList<BigDecimal?>(12) { null }
        payouts.forEach { event ->
            val date = event.meta.businessDate ?: return@forEach
            val money = payoutMoney(event) ?: return@forEach
            if (money.currency != Money.INR) return@forEach
            val index = (date.monthValue - 4 + 12) % 12
            buckets[index] = (buckets[index] ?: BigDecimal.ZERO) +
                money.amount
        }
        buckets
    }
    val monthlyLeftOut = payouts.count { event ->
        val money = payoutMoney(event)
        money == null || money.currency != Money.INR
    }
    val monthLabels = listOf(
        "Apr", "May", "Jun", "Jul", "Aug", "Sep",
        "Oct", "Nov", "Dec", "Jan", "Feb", "Mar",
    )

    val unknownIncomeTotal = people.sumOf {
        it.incomeSummary.unknownAmountCount
    }
    fun incomeValue(amount: BigDecimal): String =
        if (unknownIncomeTotal > 0 && amount.signum() == 0) {
            "—"
        } else {
            amount.moneyText(hidden = amountsHidden)
        }
    val incomePartialNote = if (unknownIncomeTotal > 0) {
        " · partial: $unknownIncomeTotal entr" +
            "${if (unknownIncomeTotal == 1) "y" else "ies"} with " +
            "unknown amount left out"
    } else {
        ""
    }

    Column(verticalArrangement = Arrangement.spacedBy(HfSpace.SectionGap)) {
        SectionCard(
            contentPadding = PaddingValues(
                horizontal = HfSpace.Xl,
                vertical = HfSpace.Xs,
            ),
        ) {
            KeyValueRow(
                label = "Taxable dividends & interest",
                supporting = "At slab, plus speculative profit where shown" +
                    incomePartialNote,
                value = incomeValue(tax.slabTaxableIncome),
            )
            Hairline()
            KeyValueRow(
                label = "Dividends and interest (total)",
                supporting = incomePartialNote.removePrefix(" · ")
                    .ifEmpty { null },
                value = incomeValue(tax.dividendsAndInterest),
            )
            if (tax.exemptIncome.signum() > 0) {
                Hairline()
                KeyValueRow(
                    label = "Exempt (PPF)",
                    value = tax.exemptIncome.moneyText(hidden = amountsHidden),
                    subRow = true,
                )
            }
            if (tax.conditionalIncome.signum() > 0) {
                Hairline()
                KeyValueRow(
                    label = "Conditional · EPF / NPS",
                    supporting = "Exempt only if conditions hold; " +
                        "never silently exempted",
                    value = tax.conditionalIncome.moneyText(
                        hidden = amountsHidden,
                    ),
                    subRow = true,
                )
            }
            val unknownIncome = people.sumOf {
                it.incomeSummary.unknownAmountCount
            }
            if (unknownIncome > 0) {
                Hairline()
                Text(
                    text = "$unknownIncome income entr" +
                        (if (unknownIncome == 1) "y" else "ies") +
                        " with unknown amount left out — never ₹0.",
                    modifier = Modifier.padding(vertical = HfSpace.Md),
                    style = HfTextStyles.BodySmall.copy(
                        color = HfColors.MutedSlate,
                    ),
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Md)) {
            SectionTitle("Income breakdown")
            SectionCard(
                contentPadding = PaddingValues(
                    horizontal = HfSpace.Xl,
                    vertical = HfSpace.Xs,
                ),
            ) {
                if (byKind.isEmpty()) {
                    EmptyLine("No dividends or interest yet.")
                }
                byKind.forEachIndexed { index, (kind, total) ->
                    if (index > 0) Hairline()
                    KeyValueRow(
                        label = incomeKindLabel(kind),
                        value = total.moneyText(hidden = amountsHidden),
                    )
                }
            }
            Text(
                text = "Dividends received on or after 1 Apr 2020 are " +
                    "taxable at slab in your hands; earlier domestic " +
                    "dividends were exempt within the old limits.",
                style = HfTextStyles.Caption.copy(color = HfColors.MutedSlate),
            )
        }

        if (tax.dividendPeriodTotals.any { it.second.signum() > 0 }) {
            Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Md)) {
                SectionTitle("Dividends by period (Schedule OS)")
                SectionCard(
                    contentPadding = PaddingValues(
                        horizontal = HfSpace.Xl,
                        vertical = HfSpace.Xs,
                    ),
                ) {
                    tax.dividendPeriodTotals
                        .filter { it.second.signum() > 0 }
                        .forEachIndexed { index, (label, total) ->
                            if (index > 0) Hairline()
                            KeyValueRow(
                                label = label,
                                value = total.moneyText(
                                    hidden = amountsHidden,
                                ),
                            )
                        }
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Md)) {
            SectionTitle("Monthly dividend & interest cashflow (Apr–Mar)")
            SectionCard {
                val max = monthly.filterNotNull().maxOrNull()
                if (max == null || max.signum() == 0) {
                    EmptyLine(
                        if (monthlyLeftOut > 0) {
                            "No rupee payouts with a known amount " +
                                "this year — $monthlyLeftOut entr" +
                                "${if (monthlyLeftOut == 1) "y" else "ies"} " +
                                "unknown or in another currency, " +
                                "left out rather than counted as ₹0."
                        } else {
                            "No payouts in this year yet."
                        },
                    )
                } else {
                    monthly.forEachIndexed { index, total ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = HfSpace.Xs)
                                .semantics(mergeDescendants = true) {
                                    contentDescription = "${monthLabels[index]}: " +
                                        when {
                                            total == null -> "unknown"
                                            amountsHidden -> "amount hidden"
                                            else -> total.moneyText()
                                        }
                                },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = monthLabels[index],
                                modifier = Modifier.width(HfSpace.Xxxl),
                                style = HfTextStyles.Caption.copy(
                                    color = HfColors.MutedSlate,
                                ),
                            )
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(HfSpace.Sm)
                                    .clip(
                                        RoundedCornerShape(HfShape.BarRadius),
                                    )
                                    .background(HfColors.Higher),
                            ) {
                                val fraction = ((total ?: BigDecimal.ZERO)
                                    .toFloat() / max.toFloat())
                                    .coerceIn(0f, 1f)
                                if (fraction > 0f) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(fraction)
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
                            Spacer(Modifier.width(HfSpace.Md))
                            Text(
                                text = total.moneyText(hidden = amountsHidden),
                                style = HfTextStyles.Caption.copy(
                                    color = HfColors.Secondary,
                                ),
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }

        if (monthlyLeftOut > 0) {
            Text(
                text = "Monthly strip is partial: $monthlyLeftOut " +
                    "entr${if (monthlyLeftOut == 1) "y" else "ies"} " +
                    "with unknown amount or in another currency " +
                    "left out, never counted as ₹0.",
                style = HfTextStyles.Caption.copy(
                    color = HfColors.MutedSlate,
                ),
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Md)) {
            SectionTitle("By instrument (${byInstrument.size})")
            SectionCard(
                contentPadding = PaddingValues(
                    horizontal = HfSpace.Xl,
                    vertical = HfSpace.Xs,
                ),
            ) {
                if (byInstrument.isEmpty()) {
                    EmptyLine("No dividends or interest yet.")
                }
                byInstrument.forEachIndexed { index, (instrumentId, events) ->
                    if (index > 0) Hairline()
                    InstrumentPayouts(
                        name = data.instrumentsById[instrumentId]?.name
                            ?: "—",
                        events = events,
                        amountsHidden = amountsHidden,
                    )
                }
            }
        }

        // Announced dividends (§7.3): the NSE announcement parser
        // exists in core:feeds, but announcements are not stored or
        // matched to holdings on this phone yet — say so plainly.
        SectionCard {
            SectionTitle("Dividends announced on shares you held")
            Spacer(Modifier.height(HfSpace.Sm))
            Text(
                text = "Not available yet: dividend announcements are " +
                    "not downloaded or matched to your holdings on " +
                    "this phone, so nothing is listed here rather " +
                    "than guessed. Dividends you record or import " +
                    "appear above and in the breakdown.",
                style = HfTextStyles.BodySmall.copy(
                    color = HfColors.Secondary,
                ),
            )
        }
    }
}

/** Payout with currency; null = unknown amount, never ₹0. */
private fun payoutMoney(event: com.homefolio.model.LedgerEvent): Money? =
    when (event) {
        is Dividend -> event.amount
        is Interest -> event.amount
        is DividendReinvest -> event.dividendAmount
        else -> null
    }

@Composable
private fun InstrumentPayouts(
    name: String,
    events: List<com.homefolio.model.LedgerEvent>,
    amountsHidden: Boolean,
) {
    var expanded by remember(name, events.size) { mutableStateOf(false) }
    // Per-currency totals: never sum across currencies into rupees.
    val totalsByCurrency = events.mapNotNull { payoutMoney(it) }
        .groupBy { it.currency }
        .mapValues { (_, monies) ->
            monies.fold(BigDecimal.ZERO) { acc, m -> acc + m.amount }
        }
    val unknownPayouts = events.count { payoutMoney(it) == null }
    val totalText = when {
        totalsByCurrency.isEmpty() -> "—"
        else -> totalsByCurrency.entries
            .sortedBy { it.key }
            .joinToString(" + ") { (currency, amount) ->
                Money(amount, currency).moneyText(hidden = amountsHidden)
            }
    }
    Column(modifier = Modifier.padding(vertical = HfSpace.Md)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(HfShape.ControlRadius))
                .clickable(role = Role.Button) { expanded = !expanded }
                .semantics {
                    contentDescription = "$name, ${events.size} payouts. " +
                        if (expanded) "Hide payouts" else "Show payouts"
                },
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = name,
                    style = HfTextStyles.CardTitle.copy(color = HfColors.Ivory),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(HfSpace.Xs))
                Text(
                    text = "${events.size} payout" +
                        (if (events.size == 1) "" else "s") +
                        if (unknownPayouts > 0) {
                            " · $unknownPayouts unknown amount" +
                                if (totalsByCurrency.isEmpty()) {
                                    ""
                                } else {
                                    " (partial total)"
                                }
                        } else {
                            ""
                        },
                    style = HfTextStyles.BodySmall.copy(
                        color = HfColors.Secondary,
                    ),
                )
            }
            Spacer(Modifier.width(HfSpace.Md))
            Text(
                text = totalText,
                style = HfTextStyles.Figure.copy(color = HfColors.Ivory),
                maxLines = 1,
                softWrap = false,
                textAlign = TextAlign.End,
            )
        }
        if (expanded) {
            events.forEach { event ->
                Spacer(Modifier.height(HfSpace.Sm))
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = buildString {
                            append(event.meta.businessDate.dateText())
                            append(
                                " · " + when (event) {
                                    is Dividend -> "Dividend"
                                    is Interest -> "Interest"
                                    is DividendReinvest ->
                                        "Dividend reinvested"
                                    else -> "Income"
                                },
                            )
                        },
                        modifier = Modifier.weight(1f),
                        style = HfTextStyles.BodySmall.copy(
                            color = HfColors.Secondary,
                        ),
                    )
                    Spacer(Modifier.width(HfSpace.Md))
                    Text(
                        text = payoutMoney(event).moneyText(
                            hidden = amountsHidden,
                        ),
                        style = HfTextStyles.BodySmall.copy(
                            color = HfColors.Ivory,
                        ),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

/**
 * Foreign assets (§7.6): holdings are listed from the ledger, but
 * Schedule FA computation (FX ledger, SBI TT rates, Table A3) has
 * no core logic yet — honest unavailable, never invented figures.
 */
@Composable
internal fun TaxForeignSection(
    tax: TaxUiState,
    data: PortfolioData,
    scope: PanScope,
    amountsHidden: Boolean,
) {
    // Per PAN scope: another PAN's foreign holdings/dividends
    // must never appear in this scope's tax tab.
    val scopedEvents = remember(data, scope) {
        com.homefolio.app.feature.scope.ScopeSelection
            .scopedEvents(data, scope)
    }
    val foreign = remember(data, scopedEvents) {
        val heldIds = scopedEvents.map { it.meta.instrumentId }.toSet()
        data.instruments.filter { instrument ->
            instrument.id in heldIds &&
                (instrument.currency != "INR" ||
                    instrument.isin?.startsWith("IN") == false)
        }.sortedBy { it.name.lowercase() }
    }
    val foreignDividends = remember(scopedEvents, foreign, tax.financialYear) {
        val foreignIds = foreign.map { it.id }.toSet()
        scopedEvents.filter { event ->
            event is Dividend &&
                event.meta.instrumentId in foreignIds &&
                event.meta.businessDate?.let { it in tax.financialYear } ==
                true
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(HfSpace.SectionGap)) {
        SectionCard {
            SectionTitle("Foreign Assets & Tax")
            Spacer(Modifier.height(HfSpace.Sm))
            Text(
                text = "Schedule FA cannot be worked out on this " +
                    "phone yet: there is no FX ledger, SBI TT rate " +
                    "table or Schedule FA computation in Homefolio, " +
                    "so no FA figures are shown rather than guessed. " +
                    "Not verified — ask your CA whether Schedule FA " +
                    "applies to your return for FY " +
                    "${tax.financialYear.label}.",
                style = HfTextStyles.BodySmall.copy(
                    color = HfColors.Secondary,
                ),
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Md)) {
            SectionTitle("Foreign holdings in your ledger (${foreign.size})")
            SectionCard(
                contentPadding = PaddingValues(
                    horizontal = HfSpace.Xl,
                    vertical = HfSpace.Xs,
                ),
            ) {
                if (foreign.isEmpty()) {
                    EmptyLine("No foreign holdings recorded.")
                }
                foreign.forEachIndexed { index, instrument ->
                    if (index > 0) Hairline()
                    KeyValueRow(
                        label = instrument.name,
                        supporting = listOfNotNull(
                            instrument.isin,
                            instrument.symbol,
                            instrument.currency,
                        ).joinToString(" · "),
                        value = instrument.currency,
                        valueSerif = false,
                    )
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Md)) {
            SectionTitle("Foreign dividends recorded")
            SectionCard(
                contentPadding = PaddingValues(
                    horizontal = HfSpace.Xl,
                    vertical = HfSpace.Xs,
                ),
            ) {
                if (foreignDividends.isEmpty()) {
                    EmptyLine("No foreign dividends in this year.")
                }
                foreignDividends.forEachIndexed { index, event ->
                    if (index > 0) Hairline()
                    val dividend = event as Dividend
                    KeyValueRow(
                        label = data.instrumentsById[
                            event.meta.instrumentId,
                        ]?.name ?: "—",
                        supporting = event.meta.businessDate.dateText() +
                            " · foreign tax withheld is not recorded " +
                            "on this entry",
                        value = dividend.amount.moneyText(
                            hidden = amountsHidden,
                        ),
                    )
                }
            }
        }
    }
}

/** Income CSV for the Dividends & Interest tab download (§7.1). */
internal fun incomeCsv(tax: TaxUiState): String = buildString {
    appendLine("person,kind,amount_inr")
    allPeople(tax).forEach { person ->
        person.incomeSummary.totalsByKind.entries
            .sortedBy { it.key.name }
            .forEach { (kind, total) ->
                appendLine(
                    "${person.personName},${kind.name}," +
                        total.stripTrailingZeros().toPlainString(),
                )
            }
    }
    appendLine("period,dividend_total_inr")
    tax.dividendPeriodTotals.forEach { (label, total) ->
        appendLine(
            "$label,${total.stripTrailingZeros().toPlainString()}",
        )
    }
}

@Composable
private fun EmptyLine(text: String) {
    Text(
        text = text,
        modifier = Modifier.padding(vertical = HfSpace.Md),
        style = HfTextStyles.BodySmall.copy(color = HfColors.Secondary),
    )
}

internal fun LocalDate?.inTaxYear(tax: TaxUiState): Boolean =
    this?.let { it in tax.financialYear } == true
