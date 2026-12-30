package com.homefolio.app.feature.datahealth

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import com.homefolio.app.data.model.PortfolioData
import com.homefolio.app.data.repository.ImportBatch
import com.homefolio.app.data.repository.ImportBatchStatus
import com.homefolio.app.feature.healthdepth.Alerts
import com.homefolio.app.feature.healthdepth.ChangeSets
import com.homefolio.app.feature.healthdepth.CorporateActions
import com.homefolio.app.feature.healthdepth.Reconcile
import com.homefolio.app.feature.inbox.alertDisplayBody
import com.homefolio.app.feature.inbox.alertDisplayTitle
import com.homefolio.app.feature.manual.ChoiceChips
import com.homefolio.app.feature.manual.CorporateActionKind
import com.homefolio.app.feature.manual.FormField
import com.homefolio.app.feature.manual.parseNonNegativeDecimal
import com.homefolio.app.feature.manual.parseOptionalDate
import com.homefolio.app.ui.components.BodyText
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfSpace
import com.homefolio.app.ui.components.HfTextStyles
import com.homefolio.app.ui.components.PrimaryButton
import com.homefolio.app.ui.components.SecondaryButton
import com.homefolio.app.ui.components.SectionTitle
import com.homefolio.app.ui.state.HomefolioStateHolder
import com.homefolio.ingest.SourceKind
import com.homefolio.ledger.HoldingsProjector
import com.homefolio.model.AssetClass
import com.homefolio.model.PanScope
import com.homefolio.model.QualityReason
import java.util.Locale
import java.math.BigDecimal
import java.time.LocalDate
import java.time.ZoneId

/** Statement facts for DataHealth/alerts, from committed import batches. */
fun statementFactsFrom(batches: List<ImportBatch>): List<Alerts.StatementFact> =
    batches
        .filter { it.status == ImportBatchStatus.COMMITTED }
        .groupBy { sourceKindKey(it.source) }
        .map { (kind, group) ->
            val dates = group.map {
                it.createdAt.atZone(ZoneId.of("Asia/Kolkata")).toLocalDate()
            }
            Alerts.StatementFact(
                sourceKind = kind,
                latestImportDate = dates.maxOrNull(),
                // Real statement periods persisted on the import
                // row. Import dates are NOT coverage: mapping
                // each import day to a 1-day interval fabricated
                // a gap between every pair of imports, so a
                // batch with no stated period contributes no
                // interval and gaps are only claimed between
                // periods the statements themselves printed.
                coverage = group.mapNotNull { batch ->
                    // Only a period with both bounds is an
                    // interval; a single bound ("up to 31 Mar")
                    // must not become a fabricated 1-day cover.
                    val start = batch.periodStart ?: return@mapNotNull null
                    val end = batch.periodEnd ?: return@mapNotNull null
                    if (start <= end) start to end else end to start
                },
            )
        }

private fun sourceKindKey(source: SourceKind): String = when (source) {
    SourceKind.CAMS_CAS -> "cas_cams"
    SourceKind.KFINTECH_CAS -> "cas_kfintech"
    SourceKind.MFCENTRAL_CAS -> "cas_mfcentral"
    SourceKind.NSDL_CAS -> "cas_nsdl"
    SourceKind.CDSL_CAS -> "cas_cdsl"
    SourceKind.ZERODHA_TRADEBOOK -> "zerodha_tradebook"
    SourceKind.GENERIC_CSV, SourceKind.COLUMN_MAPPING -> "chavanni_csv"
    else -> source.name.lowercase(Locale.ROOT)
}

/**
 * Stream E depth section under Data health: offline alerts (concentration,
 * statement/price staleness), a statement-balance reconciliation check, an
 * exchange-announcement corporate-action proposal with approval, and the
 * corporate-action coverage summary. Nothing here leaves the phone;
 * dismissals persist on-device, proposals apply only on approval.
 */
@Composable
fun HealthDepthSection(
    state: HomefolioStateHolder,
    data: PortfolioData,
    scope: PanScope,
    today: LocalDate,
    amountsHidden: Boolean,
) {
    val snapshot by state.snapshot.collectAsState()
    val batches by state.importBatches.collectAsState()
    val dismissed by state.dismissedAlertKeys.collectAsState()
    val concentrationLimit by state.concentrationLimitPct.collectAsState()
    val concentrationPct = BigDecimal(concentrationLimit)
    val snoozedRaw by state.snoozedAlerts.collectAsState()
    val snoozedUntil = snoozedRaw.mapNotNull { (key, date) ->
        runCatching { key to LocalDate.parse(date) }.getOrNull()
    }.toMap()

    val thresholds by state.freshnessThresholds.collectAsState()
    val statementFacts = remember(batches) { statementFactsFrom(batches) }
    val alerts = remember(
        snapshot, statementFacts, concentrationPct, dismissed, snoozedUntil,
        today, thresholds,
    ) {
        val config = Alerts.Config(
            concentrationMaxPct = concentrationPct,
            thresholds = thresholds,
        )
        val evaluated = Alerts.evaluate(
            config,
            Alerts.Inputs(
                today = today,
                holdings = snapshot.holdings.map { row ->
                    Alerts.HoldingWeight(
                        instrumentId = row.instrumentId,
                        name = row.name,
                        marketValue = row.marketValue,
                        personId = row.personId,
                        personName = row.personName,
                        // Balance may be incomplete (units not
                        // trustworthy) even when a price exists:
                        // unreconciled / oversold / unapplied
                        // corporate action. Unknown cost/date do
                        // not distort weights and are excluded.
                        balanceIncomplete = row.quality.reasons.any {
                            it == QualityReason.UNRECONCILED ||
                                it == QualityReason.OVERSOLD ||
                                it == QualityReason.CORPORATE_ACTION_UNAPPLIED
                        },
                    )
                },
                statements = statementFacts,
                feedDataDates = mapOf(
                    "sync-nav" to data.prices.values.mapNotNull { it.asOfDate }
                        .maxOrNull(),
                ),
            ),
        )
        Alerts.visible(evaluated, dismissed, snoozedUntil, today)
    }

    Column(
        modifier = Modifier.fillMaxWidth().semantics {
            liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite
        },
    ) {
        Spacer(Modifier.height(HfSpace.SectionGap))
        SectionTitle("Alerts")
        Spacer(Modifier.height(HfSpace.Sm))
        BodyText(
            "Checked on this phone only — no notification leaves it. " +
                "Dismissed alerts stay dismissed; an alert whose " +
                "condition clears resolves itself.",
        )
        Spacer(Modifier.height(HfSpace.Md))
        ChoiceChips(
            label = "Concentration limit",
            options = listOf(
                BigDecimal(25) to "25%",
                BigDecimal(40) to "40%",
                BigDecimal(60) to "60%",
            ),
            selected = concentrationPct,
            onSelect = { state.setConcentrationLimitPct(it.toInt()) },
        )
        Hairline()
        if (alerts.isEmpty()) {
            Column(modifier = Modifier.padding(vertical = HfSpace.Md)) {
                BodyText("No alerts at these limits.")
            }
        } else {
            alerts.forEach { alert ->
                Column(modifier = Modifier.padding(vertical = HfSpace.Md)) {
                    // Same privacy masking as the Inbox Alerts tab:
                    // concentration titles carry the holding name and
                    // bodies carry name + weight, so neither rides
                    // along while amounts are hidden (percentages
                    // stay visible). One implementation, so the two
                    // placements can never disagree.
                    Text(
                        text = alertDisplayTitle(alert, amountsHidden),
                        style = HfTextStyles.CardTitle.copy(color = HfColors.Ivory),
                    )
                    Spacer(Modifier.height(HfSpace.Xs))
                    BodyText(alertDisplayBody(alert, amountsHidden))
                    Spacer(Modifier.height(HfSpace.Sm))
                    SecondaryButton(
                        text = "Dismiss",
                        onClick = { state.dismissAlert(alert.dedupKey) },
                    )
                    Spacer(Modifier.height(HfSpace.Sm))
                    SecondaryButton(
                        text = "Snooze 30 days",
                        onClick = {
                            state.snoozeAlert(
                                alert.dedupKey, today.plusDays(30),
                            )
                        },
                    )
                }
                Hairline()
            }
        }
        if (dismissed.isNotEmpty()) {
            Spacer(Modifier.height(HfSpace.Md))
            SecondaryButton(
                text = "Reopen ${dismissed.size} dismissed alert" +
                    if (dismissed.size == 1) "" else "s",
                onClick = { state.reopenAllAlerts() },
            )
        }

        ReconcileCheck(
            state = state, data = data, scope = scope, today = today,
            amountsHidden = amountsHidden,
        )
        CorporateProposal(
            state = state, data = data, today = today,
            amountsHidden = amountsHidden,
        )

        Spacer(Modifier.height(HfSpace.SectionGap))
        SectionTitle("Corporate-action coverage")
        Spacer(Modifier.height(HfSpace.Sm))
        val equities = remember(data.instruments, snapshot) {
            val heldIds = snapshot.holdings.map { it.instrumentId }.toSet()
            data.instruments.filter {
                it.id in heldIds && it.assetClass == AssetClass.EQUITY
            }
        }
        BodyText(
            CorporateActions.coverageSummary(
                heldEquityIsins = equities.map { it.isin },
                heldEquitySymbols = equities.map { it.symbol },
            ).summaryText,
        )
    }
}

@Composable
private fun ReconcileCheck(
    state: HomefolioStateHolder,
    data: PortfolioData,
    scope: PanScope,
    today: LocalDate,
    amountsHidden: Boolean,
) {
    val snapshot by state.snapshot.collectAsState()
    var holdingId by remember { mutableStateOf<String?>(null) }
    var quantityText by remember { mutableStateOf("") }
    var dateText by remember { mutableStateOf(today.toString()) }
    var result by remember { mutableStateOf<Reconcile.Row?>(null) }
    var checkFailed by remember { mutableStateOf(false) }

    Spacer(Modifier.height(HfSpace.SectionGap))
    SectionTitle("Check against a statement")
    Spacer(Modifier.height(HfSpace.Sm))
    BodyText(
        "Quick check for one currently held holding: enter a " +
            "statement closing quantity and the ledger quantity on " +
            "that date is compared with it — match, mismatch, or " +
            "can't compare. Nothing is changed. For several " +
            "balances at once, or a sold-out holding, use the " +
            "Reconcile screen.",
    )
    Spacer(Modifier.height(HfSpace.Md))
    if (snapshot.holdings.isEmpty()) {
        BodyText("Add or import a holding first.")
        return
    }
    ChoiceChips(
        label = "Holding",
        options = snapshot.holdings.map {
            "${it.instrumentId}|${it.accountId}" to it.name
        },
        selected = holdingId,
        onSelect = { holdingId = it; result = null },
    )
    FormField(
        value = quantityText,
        onValueChange = { quantityText = it; result = null },
        label = "Statement closing quantity",
        keyboardType = KeyboardType.Decimal,
    )
    FormField(
        value = dateText,
        onValueChange = { dateText = it; result = null; checkFailed = false },
        label = "Statement date",
        supportingText = "Format yyyy-MM-dd",
        placeholder = "yyyy-MM-dd",
        errorText = when {
            dateText.isNotBlank() && parseOptionalDate(dateText) == null ->
                "Use a real date as yyyy-MM-dd"
            parseOptionalDate(dateText)?.isAfter(today) == true ->
                "Statement date cannot be in the future"
            else -> null
        },
    )
    val row = snapshot.holdings.firstOrNull {
        "${it.instrumentId}|${it.accountId}" == holdingId
    }
    val reported = parseNonNegativeDecimal(quantityText)
    val statementDate = parseOptionalDate(dateText)
    val dateInFuture = statementDate?.isAfter(today) == true
    PrimaryButton(
        text = "Compare",
        enabled = row != null && reported != null &&
            statementDate != null && !dateInFuture,
        onClick = {
            if (row == null || reported == null ||
                statementDate == null || statementDate.isAfter(today)
            ) {
                return@PrimaryButton
            }
            checkFailed = false
            result = runCatching {
                Reconcile.compute(
                balances = listOf(
                    Reconcile.StatementBalance(
                        accountId = row.accountId,
                        instrumentId = row.instrumentId,
                        asOf = statementDate,
                        reportedUnits = reported,
                    ),
                ),
                accountsById = data.accountsById,
                instrumentNames = data.instruments.associate { it.id to it.name },
                computedUnitsAt = { accountId, instrumentId, asOf ->
                    HoldingsProjector.project(
                        data.events, asOf = asOf, scope = scope,
                        context = data.projectionContext(),
                    )
                        .holdings
                        .filter {
                            it.key.accountId == accountId &&
                                it.key.instrumentId == instrumentId
                        }
                        .fold(BigDecimal.ZERO) { acc, h -> acc + h.quantity }
                },
                    corporateActions = data.events,
                ).firstOrNull()
            }.onFailure { checkFailed = true }.getOrNull()
        },
    )
    if (checkFailed) {
        Spacer(Modifier.height(HfSpace.Md))
        BodyText(
            "That balance could not be checked. Nothing was " +
                "changed; try Compare again.",
        )
    }
    result?.let { reconcileRow ->
        Spacer(Modifier.height(HfSpace.Md))
        Text(
            text = when (reconcileRow.status) {
                Reconcile.Status.MATCH -> "Matches the statement"
                Reconcile.Status.MISMATCH -> "Does not match yet"
                Reconcile.Status.CANT_COMPARE -> "Can't compare"
            },
            style = HfTextStyles.CardTitle.copy(
                color = if (reconcileRow.status == Reconcile.Status.MATCH) {
                    HfColors.Ivory
                } else {
                    HfColors.LossRose
                },
            ),
        )
        Spacer(Modifier.height(HfSpace.Xs))
        BodyText(reconcileRow.note)
        reconcileRow.corporateActionHint?.let { hint ->
            Spacer(Modifier.height(HfSpace.Xs))
            BodyText(hint)
        }
        for (part in reconcileRow.breakdown) {
            Spacer(Modifier.height(HfSpace.Xs))
            BodyText(
                if (amountsHidden) {
                    "${part.accountLabel}: quantities hidden"
                } else {
                    "${part.accountLabel}: ledger " +
                        part.computedUnits.stripTrailingZeros()
                            .toPlainString() +
                        " vs statement " +
                        (part.reportedUnits?.stripTrailingZeros()
                            ?.toPlainString() ?: "—")
                },
            )
        }
    }
}

@Composable
private fun CorporateProposal(
    state: HomefolioStateHolder,
    data: PortfolioData,
    today: LocalDate,
    amountsHidden: Boolean,
) {
    val snapshot by state.snapshot.collectAsState()
    var holdingId by remember { mutableStateOf<String?>(null) }
    var purpose by remember { mutableStateOf("") }
    var exDateText by remember { mutableStateOf(today.toString()) }
    var message by remember { mutableStateOf<String?>(null) }

    Spacer(Modifier.height(HfSpace.SectionGap))
    SectionTitle("Corporate-action proposal")
    Spacer(Modifier.height(HfSpace.Sm))
    BodyText(
        "Paste an exchange announcement purpose, for example " +
            "“BONUS 1:1” or “Face value split from Rs 10 to Re 1”. " +
            "Only a strict ratio becomes a proposal; anything else is " +
            "shown as a notice and changes nothing. Approval is yours.",
    )
    Spacer(Modifier.height(HfSpace.Md))
    val equityRows = snapshot.holdings.filter { it.assetClass == AssetClass.EQUITY }
    if (equityRows.isEmpty()) {
        BodyText("No shares held, so no proposal can be applied.")
        return
    }
    ChoiceChips(
        label = "Share",
        options = equityRows.map {
            "${it.instrumentId}|${it.accountId}" to it.name
        },
        selected = holdingId,
        onSelect = { holdingId = it; message = null },
    )
    FormField(
        value = purpose,
        onValueChange = { purpose = it; message = null },
        label = "Announcement purpose",
        placeholder = "BONUS 1:1",
    )
    FormField(
        value = exDateText,
        onValueChange = { exDateText = it; message = null },
        label = "Ex-date",
        supportingText = "Format yyyy-MM-dd",
        placeholder = "yyyy-MM-dd",
    )
    val row = equityRows.firstOrNull {
        "${it.instrumentId}|${it.accountId}" == holdingId
    }
    val parsed = remember(purpose) {
        if (purpose.isBlank()) null else CorporateActions.parsePurpose(purpose)
    }
    val exDate = parseOptionalDate(exDateText)
    val proposal: ChangeSets.Op.CorporateAction? = when {
        row == null || parsed == null || exDate == null -> null
        parsed.bonusRatio != null -> ChangeSets.Op.CorporateAction(
            instrumentId = row.instrumentId,
            instrumentName = row.name,
            isBonus = true,
            numerator = parsed.bonusRatio.first,
            denominator = parsed.bonusRatio.second,
            exDate = exDate,
            evidence = purpose.trim(),
        )
        parsed.splitRatio != null -> ChangeSets.Op.CorporateAction(
            instrumentId = row.instrumentId,
            instrumentName = row.name,
            isBonus = false,
            numerator = parsed.splitRatio.first,
            denominator = parsed.splitRatio.second,
            exDate = exDate,
            evidence = purpose.trim(),
        )
        else -> null
    }
    if (parsed != null && proposal == null && purpose.isNotBlank()) {
        BodyText(
            ChangeSets.describe(
                ChangeSets.Op.Notice(
                    instrumentName = row?.name ?: "Share",
                    kind = parsed.notice
                        ?: CorporateActions.NoticeKind.UNPARSEABLE,
                    detail = purpose.trim(),
                ),
            ) + ". Record this by hand from the holding if it applies.",
        )
        Spacer(Modifier.height(HfSpace.Md))
    }
    if (proposal != null && row != null) {
        val errors = ChangeSets.validate(listOf(proposal))
        val already = ChangeSets.alreadyRecorded(proposal, data.events)
        val fraction = CorporateActions.fractionPreview(
            heldQuantity = row.quantity,
            numerator = proposal.numerator,
            denominator = proposal.denominator,
            isBonus = proposal.isBonus,
        )
        BodyText(
            if (amountsHidden) {
                ChangeSets.describe(proposal) +
                    ". Quantities are hidden while amounts are " +
                    "hidden. Total cost is unchanged."
            } else {
                ChangeSets.describe(proposal) +
                    ". Held now: " +
                    row.quantity.stripTrailingZeros().toPlainString() +
                    " → " +
                    fraction.wholeUnitsAfter.stripTrailingZeros()
                        .toPlainString() +
                    " whole units. Total cost is unchanged."
            },
        )
        fraction.note?.let {
            Spacer(Modifier.height(HfSpace.Xs))
            BodyText(
                if (amountsHidden) {
                    "A fractional remainder note applies; unhide " +
                        "amounts to read its quantities."
                } else {
                    it
                },
            )
        }
        CorporateActions.unusualWarning(
            proposal.numerator, proposal.denominator, proposal.isBonus,
        )?.let {
            Spacer(Modifier.height(HfSpace.Xs))
            BodyText(it)
        }
        if (already) {
            Spacer(Modifier.height(HfSpace.Xs))
            BodyText(
                "This looks already recorded within 45 days of the " +
                    "ex-date, so approving would double-count it.",
            )
        }
        Spacer(Modifier.height(HfSpace.Md))
        PrimaryButton(
            text = "Approve and apply",
            enabled = errors.isEmpty() && !already,
            onClick = {
                val ok = state.addCorporateAction(
                    row = row,
                    kind = if (proposal.isBonus) {
                        CorporateActionKind.BONUS
                    } else {
                        CorporateActionKind.SPLIT
                    },
                    ratioNumerator = proposal.numerator,
                    ratioDenominator = proposal.denominator,
                    date = proposal.exDate,
                )
                message = if (ok) {
                    "Applied. The quantity change is in your ledger."
                } else {
                    "That could not be applied. Check the ex-date and " +
                        "that the holding is still open."
                }
            },
        )
    }
    message?.let {
        Spacer(Modifier.height(HfSpace.Md))
        BodyText(it)
    }
}
