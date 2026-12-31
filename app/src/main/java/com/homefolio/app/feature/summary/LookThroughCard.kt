package com.homefolio.app.feature.summary

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.homefolio.app.data.model.AssetMixGroups
import com.homefolio.app.data.model.PortfolioData
import com.homefolio.app.data.model.PortfolioSnapshot
import com.homefolio.app.ui.components.BodyText
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfSpace
import com.homefolio.app.ui.components.HfTextStyles
import com.homefolio.app.ui.components.KeyValueRow
import com.homefolio.app.ui.components.SectionCard
import com.homefolio.app.ui.components.SectionHeader
import com.homefolio.app.ui.state.moneyText
import com.homefolio.feeds.LookThroughHolding
import com.homefolio.feeds.MfDisclosureRow
import com.homefolio.feeds.LookThroughKind
import com.homefolio.feeds.LookThroughReport
import com.homefolio.feeds.computeLookThrough
import com.homefolio.feeds.computeRiskNotes
import com.homefolio.feeds.isFundIsin
import com.homefolio.model.AssetClass
import java.math.BigDecimal

/**
 * Look-through, overlap, sector/market-cap and fee-audit summary.
 *
 * Honest state (Dec 2026): the core engine is ported and tested, but the
 * monthly fund-portfolio disclosure pipeline is not loaded on device yet
 * (Chavanni's source is a multi-GB third-party bulk database — see
 * docs/port-matrix-parts/D-feeds-lookthrough.md). So direct shares are
 * looked through, every fund counts as uncovered with its reason, and no
 * overlap figure is shown until real disclosures exist. The fee audit
 * runs today from scheme names; expense ratios are not loaded (no
 * feed fills them), so Regular-plan extra cost is unknown — no
 * spread over Direct is assumed or shown.
 */
@Composable
fun LookThroughCard(
    data: PortfolioData,
    snapshot: PortfolioSnapshot,
    amountsHidden: Boolean,
    disclosures: Map<String, List<MfDisclosureRow>> = emptyMap(),
    sectorCaps: Map<java.util.UUID, Pair<String?, String?>> = emptyMap(),
) {
    val report = remember(data, snapshot, disclosures, sectorCaps) {
        runCatching {
            buildReport(data, snapshot, disclosures, sectorCaps)
        }.getOrNull()
    } ?: return
    if (report.totalValue == null && report.planAudit.isEmpty()) {
        Spacer(Modifier.height(HfSpace.Md))
        SectionCard {
            SectionHeader("Look-through & fees")
            Spacer(Modifier.height(HfSpace.Sm))
            BodyText(
                "No priced holdings yet, so company exposure cannot " +
                    "be worked out and Regular-plan extra cost is " +
                    "unknown. Add prices or import a statement first.",
            )
        }
        return
    }

    val notes = remember(report, snapshot.asOf) {
        runCatching { computeRiskNotes(report, snapshot.asOf) }
            .getOrDefault(emptyList())
            .map { note ->
                // The core note prices Regular-plan drag from an
                // assumed spread. Expense ratios are not loaded, so
                // that figure is invented: say unknown instead
                // (same rewrite as the Look-through screen). The
                // rewritten body carries no amount, so it stays
                // readable while amounts are hidden.
                if (note.noteKey.startsWith("plan:regular_drag")) {
                    note.copy(
                        body = "Regular plans are held. Their extra " +
                            "cost over Direct is unknown — expense " +
                            "ratios are not loaded on this phone, so " +
                            "no spread is assumed. See the plan audit " +
                            "in Look-through.",
                    )
                } else {
                    note
                }
            }
    }

    Spacer(Modifier.height(HfSpace.Md))
    SectionCard {
        SectionHeader("Look-through & fees")
        Spacer(Modifier.height(HfSpace.Sm))
        BodyText(report.coverageDescription)
        Spacer(Modifier.height(HfSpace.Sm))

        KeyValueRow(
            label = "Coverage",
            supporting = if (amountsHidden) {
                null
            } else {
                "${report.coveredValue.moneyText()} of " +
                    "${report.totalValue.moneyText()} covered"
            },
            // Percentages stay visible while amounts are hidden.
            value = report.coveragePct?.let { "$it%" } ?: "—",
        )

        if (report.underlyingStocks.isNotEmpty()) {
            Hairline()
            KeyValueRow(
                label = "Largest company exposure",
                supporting = report.underlyingStocks.first().name,
                value = "${report.underlyingStocks.first().totalPct}%",
            )
            report.sectorAllocation.firstOrNull()?.let { sector ->
                Hairline()
                KeyValueRow(
                    label = "Largest sector",
                    supporting = sector.label,
                    value = "${sector.pct}%",
                )
            }
            report.marketCapAllocation.firstOrNull()?.let { cap ->
                Hairline()
                KeyValueRow(
                    label = "Largest market cap",
                    supporting = cap.label,
                    value = "${cap.pct}%",
                )
            }
            report.effectiveStocks?.let { effective ->
                Hairline()
                KeyValueRow(
                    label = "Effective stocks",
                    supporting = "Diversification of company exposure",
                    value = effective.toPlainString(),
                )
            }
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
                supporting = if (amountsHidden) {
                    "Unknown — expense ratios are not loaded on " +
                        "this phone, so no spread over Direct is assumed"
                } else {
                    "${report.regularPlanValue.moneyText()} in " +
                        "Regular plans · extra cost unknown — expense " +
                        "ratios are not loaded, so no spread over " +
                        "Direct is assumed"
                },
                // Unknown, not hidden and not zero: "—" either way.
                value = "—",
            )
            else -> KeyValueRow(
                label = "Regular-plan extra cost/yr",
                supporting = "No Regular plans detected from scheme names",
                value = "—",
            )
        }
        if (report.unknownPlanValue.signum() > 0) {
            val unknownPlanText = if (amountsHidden) {
                "some funds"
            } else {
                "${report.unknownPlanValue.moneyText()} of funds"
            }
            BodyText(
                "Plan type could not be read for $unknownPlanText; " +
                    "their extra cost is unknown, not zero.",
            )
            Spacer(Modifier.height(HfSpace.Sm))
        }

        val uncoveredFunds = report.funds.count {
            it.status != com.homefolio.feeds.FundCoverageStatus.COVERED
        }
        if (uncoveredFunds > 0) {
            BodyText(
                "Fund portfolio disclosures are not loaded on this phone yet, " +
                    "so $uncoveredFunds fund${if (uncoveredFunds == 1) "" else "s"} " +
                    "count as uncovered above and fund overlap is not shown. " +
                    "Direct shares are already looked through.",
            )
            Spacer(Modifier.height(HfSpace.Sm))
        }

        notes.take(2).forEach { note ->
            Hairline()
            Spacer(Modifier.height(HfSpace.Sm))
            Text(
                text = note.title,
                style = HfTextStyles.BodySmall.copy(color = HfColors.Ivory),
            )
            // Other note bodies carry amounts/names and stay hidden
            // with amounts; the rewritten Regular-plan body above
            // carries neither, so it can always be read.
            if (!amountsHidden ||
                note.noteKey.startsWith("plan:regular_drag")
            ) {
                BodyText(note.body)
            }
            Spacer(Modifier.height(HfSpace.Sm))
        }
    }
}

private fun buildReport(
    data: PortfolioData,
    snapshot: PortfolioSnapshot,
    disclosures: Map<String, List<MfDisclosureRow>> = emptyMap(),
    sectorCaps: Map<java.util.UUID, Pair<String?, String?>> = emptyMap(),
): LookThroughReport {
    // Merge the same instrument across accounts/people in scope: values
    // sum, and one unpriced row makes the merged value unknown.
    val byInstrument = snapshot.holdings.groupBy { it.instrumentId }
    val holdings = byInstrument.map { (instrumentId, rows) ->
        val first = rows.first()
        val instrument = data.instrumentsById[instrumentId]
        val marketValue = if (rows.any { it.marketValue == null }) {
            null
        } else {
            rows.fold(BigDecimal.ZERO) { acc, r -> acc + (r.marketValue ?: BigDecimal.ZERO) }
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
    // Disclosure rows come from the bulk-download pipeline
    // (india-mutual-funds-info); empty until the user syncs them.
    return computeLookThrough(holdings, disclosures = disclosures, asOf = snapshot.asOf)
}


/**
 * Overview look-through door (SPEC-FIXES §5): one row naming the
 * covered value and the stocks underneath; the full coverage,
 * sectors and overlap live on the Look-through screen.
 */
@Composable
fun LookThroughRow(
    data: PortfolioData,
    snapshot: PortfolioSnapshot,
    amountsHidden: Boolean,
    onClick: () -> Unit,
    disclosures: Map<String, List<MfDisclosureRow>> = emptyMap(),
    sectorCaps: Map<java.util.UUID, Pair<String?, String?>> = emptyMap(),
) {
    val report = remember(data, snapshot, disclosures, sectorCaps) {
        runCatching {
            buildReport(data, snapshot, disclosures, sectorCaps)
        }.getOrNull()
    } ?: return
    val label = if (amountsHidden) {
        "Look-through"
    } else {
        "Look-through · covers ${report.coveredValue.moneyText()} of " +
            "${report.totalValue.moneyText()}" +
            if (report.underlyingStocks.isNotEmpty()) {
                " · ${report.underlyingStocks.size} stocks underneath"
            } else {
                ""
            }
    }
    KeyValueRow(
        label = label,
        value = report.coveragePct?.let { "$it%" } ?: "—",
        chevron = true,
        onClick = onClick,
    )
}
