package com.homefolio.app.feature.inbox

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import com.homefolio.app.data.repository.ImportBatch
import com.homefolio.app.data.repository.ImportBatchStatus
import com.homefolio.app.feature.datahealth.statementFactsFrom
import com.homefolio.app.data.importing.maskMapperText
import com.homefolio.app.feature.healthdepth.Alerts
import com.homefolio.app.feature.manual.ChoiceChips
import com.homefolio.app.ui.components.BodyText
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HfChip
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfSpace
import com.homefolio.app.ui.components.HfTextStyles
import com.homefolio.app.ui.components.PrimaryButton
import com.homefolio.app.ui.components.QuietAction
import com.homefolio.app.ui.components.SecondaryButton
import com.homefolio.app.ui.components.SectionCard
import com.homefolio.app.ui.components.SectionTitle
import com.homefolio.app.ui.components.hfFieldColors
import com.homefolio.app.ui.state.HomefolioStateHolder
import com.homefolio.app.ui.state.ImportPhase
import com.homefolio.app.ui.state.dateText
import com.homefolio.app.ui.state.instantText
import com.homefolio.app.ui.state.moneyText
import com.homefolio.model.AssetClass
import com.homefolio.model.PanScope
import com.homefolio.model.QualityReason
import com.homefolio.tax.FiscalYear
import java.math.BigDecimal
import java.time.LocalDate

/**
 * Web Inbox tabs (docs/web-ui-map.md §6): To review · Alerts ·
 * Import · History, counts on review/alerts only when > 0.
 * Import and History keep their existing bodies in InboxScreen;
 * this file owns the standing To-review queue and the Alerts tab
 * (alerts previously lived only under Data health — same
 * healthdepth evaluation, same dismiss/snooze store, so the two
 * placements can never disagree).
 */
internal enum class InboxTab(val label: String) {
    REVIEW("To review"),
    ALERTS("Alerts"),
    IMPORT("Import"),
    HISTORY("History"),
}

@Composable
internal fun InboxTabStrip(
    selected: InboxTab,
    reviewCount: Int,
    alertsCount: Int,
    historyCount: Int,
    onSelect: (InboxTab) -> Unit,
) {
    LazyRow(
        modifier = Modifier.padding(bottom = HfSpace.Md),
        horizontalArrangement = Arrangement.spacedBy(HfSpace.Sm),
    ) {
        items(InboxTab.entries, key = { it.name }) { tab ->
            val count = when (tab) {
                InboxTab.REVIEW -> reviewCount
                InboxTab.ALERTS -> alertsCount
                InboxTab.IMPORT -> 0
                InboxTab.HISTORY -> historyCount
            }
            val showCount = when (tab) {
                InboxTab.REVIEW, InboxTab.ALERTS -> count > 0
                InboxTab.HISTORY -> true
                InboxTab.IMPORT -> false
            }
            HfChip(
                label = if (showCount) "${tab.label} ($count)" else tab.label,
                selected = tab == selected,
                contentDescription = "${tab.label} tab" +
                    if (showCount) ", $count items" else "",
                onClick = { onSelect(tab) },
            )
        }
    }
}

/** Evaluated alerts + dismiss/snooze state, shared by tab and badge. */
internal data class InboxAlertsState(
    val evaluated: List<Alerts.Alert>,
    val active: List<Alerts.Alert>,
    val dismissedKeys: Set<String>,
    val snoozedUntil: Map<String, LocalDate>,
    val today: LocalDate,
)

@Composable
internal fun rememberInboxAlerts(state: HomefolioStateHolder): InboxAlertsState {
    val data by state.data.collectAsState()
    val snapshot by state.snapshot.collectAsState()
    val batches by state.importBatches.collectAsState()
    val dismissed by state.dismissedAlertKeys.collectAsState()
    val snoozedRaw by state.snoozedAlerts.collectAsState()
    val concentrationLimit by state.concentrationLimitPct.collectAsState()
    val ruleSettings by state.alertRuleSettings.collectAsState()
    val today = state.effectiveAsOf(data.isSample)
    val snoozedUntil = remember(snoozedRaw) {
        snoozedRaw.mapNotNull { (key, date) ->
            runCatching { key to LocalDate.parse(date) }.getOrNull()
        }.toMap()
    }
    // 112A headroom input: the largest per-PAN effective headroom
    // for the current FY (the rule fires when any PAN is above the
    // threshold). Computed off the main thread; null while loading
    // or when the rule is off, so it never fires on a guess.
    val headroomInr by produceState<BigDecimal?>(
        null, data, today,
        Alerts.RuleId.LTCG_112A_HEADROOM in ruleSettings.enabled,
    ) {
        value = null
        if (Alerts.RuleId.LTCG_112A_HEADROOM in ruleSettings.enabled &&
            data.people.isNotEmpty()
        ) {
            value = kotlinx.coroutines.withContext(
                kotlinx.coroutines.Dispatchers.Default,
            ) {
                runCatching {
                    state.taxState(
                        data, PanScope.Family, FiscalYear.of(today),
                    ).people.maxOfOrNull { it.effectiveHeadroom }
                }.getOrNull()
            }
        }
    }
    val evaluated = remember(
        snapshot, batches, concentrationLimit, today, data.prices,
        data.instruments, ruleSettings, headroomInr,
    ) {
        // Price-feed inputs split by feed: mutual-fund NAVs,
        // equity bhavcopy and NPS NAVs each carry their own latest
        // data date among held instruments. A feed with held
        // instruments but no dated price is unknown (null), never
        // silently fresh.
        val heldIds = snapshot.holdings.map { it.instrumentId }.toSet()
        fun feedDate(classes: Set<AssetClass>): LocalDate? =
            data.instruments
                .filter { it.id in heldIds && it.assetClass in classes }
                .mapNotNull { data.prices[it.id]?.asOfDate }
                .maxOrNull()
        fun hasHeld(classes: Set<AssetClass>): Boolean =
            data.instruments.any {
                it.id in heldIds && it.assetClass in classes
            }
        val feedDataDates = buildMap {
            if (hasHeld(setOf(AssetClass.MUTUAL_FUND))) {
                put(
                    "sync-nav",
                    feedDate(setOf(AssetClass.MUTUAL_FUND)),
                )
            }
            if (hasHeld(setOf(AssetClass.EQUITY))) {
                put(
                    "sync-bhavcopy",
                    feedDate(setOf(AssetClass.EQUITY)),
                )
            }
            if (hasHeld(setOf(AssetClass.NPS))) {
                put(
                    "sync-nps-nav",
                    feedDate(setOf(AssetClass.NPS)),
                )
            }
        }
        // Corporate actions waiting for review: holdings whose
        // balance cannot be trusted until an unapplied corporate
        // action is recorded, one per instrument.
        val pendingCorporateActions = snapshot.holdings
            .filter { row ->
                row.quality.reasons.any {
                    it == QualityReason.CORPORATE_ACTION_UNAPPLIED
                }
            }
            .map { it.instrumentId }
            .distinct()
            .size
        Alerts.evaluate(
            ruleSettings.toConfig(concentrationLimit),
            Alerts.Inputs(
                today = today,
                holdings = snapshot.holdings.map { row ->
                    Alerts.HoldingWeight(
                        instrumentId = row.instrumentId,
                        name = row.name,
                        marketValue = row.marketValue,
                        personId = row.personId,
                        personName = row.personName,
                        balanceIncomplete = row.quality.reasons.any {
                            it == QualityReason.UNRECONCILED ||
                                it == QualityReason.OVERSOLD ||
                                it == QualityReason.CORPORATE_ACTION_UNAPPLIED
                        },
                    )
                },
                statements = statementFactsFrom(batches),
                feedDataDates = feedDataDates,
                pendingCorporateActionReviews = pendingCorporateActions,
                headroomInr = headroomInr,
            ),
        ).map { alert ->
            // Per-rule severity from the rules panel; the engine
            // config carries a single severity for all rules.
            alert.copy(
                severity = ruleSettings.severityByRule[alert.ruleId]
                    ?: alert.severity,
            )
        }
    }
    val active = remember(evaluated, dismissed, snoozedUntil, today) {
        Alerts.visible(evaluated, dismissed, snoozedUntil, today)
    }
    return InboxAlertsState(evaluated, active, dismissed, snoozedUntil, today)
}

/**
 * To-review queue (§6.2). Homefolio has no persisted cross-import
 * review-request store yet: the queue is the live import preview's
 * needs-review rows plus imports still in review, with resolved
 * imports below. Approving happens in Import review, which owns
 * the per-row answers — this tab is the standing queue into it,
 * and says so instead of faking a second approval path.
 */
@Composable
internal fun InboxReviewTab(
    state: HomefolioStateHolder,
    batches: List<ImportBatch>,
    amountsHidden: Boolean,
    onOpenReview: () -> Unit,
    onGoImport: () -> Unit,
) {
    val importState by state.importState.collectAsState()
    val pendingBatches = batches.filter {
        it.status == ImportBatchStatus.PREVIEW
    }
    val resolvedBatches = batches.filter {
        it.status != ImportBatchStatus.PREVIEW
    }
    val hasPending = importState.phase == ImportPhase.PREVIEW ||
        importState.needsReview.isNotEmpty() || pendingBatches.isNotEmpty()

    Column(
        modifier = Modifier.semantics {
            liveRegion = LiveRegionMode.Polite
        },
    ) {
        if (!hasPending) {
            SectionCard {
                Text(
                    text = "Nothing waiting for review",
                    style = HfTextStyles.CardTitle.copy(color = HfColors.Ivory),
                )
                Spacer(Modifier.height(HfSpace.Xs))
                BodyText(
                    "Files, corporate actions and edits wait here until " +
                        "you approve them.",
                )
                Spacer(Modifier.height(HfSpace.Md))
                SecondaryButton(
                    text = "Import a statement",
                    onClick = onGoImport,
                )
            }
        } else {
            if (importState.phase == ImportPhase.PREVIEW) {
                SectionCard {
                    Text(
                        text = "Statement waiting for your review",
                        style = HfTextStyles.CardTitle.copy(
                            color = HfColors.Ivory,
                        ),
                    )
                    Spacer(Modifier.height(HfSpace.Xs))
                    BodyText(
                        "Nothing has been added yet. Review every row, " +
                            "answer the questions, then add it to the ledger.",
                    )
                    Spacer(Modifier.height(HfSpace.Md))
                    PrimaryButton(
                        text = "Open review",
                        onClick = onOpenReview,
                    )
                }
                Spacer(Modifier.height(HfSpace.SectionGap))
            }
            if (importState.needsReview.isNotEmpty()) {
                SectionTitle(
                    "Needs your answer (${importState.needsReview.size})",
                )
                Spacer(Modifier.height(HfSpace.Md))
                SectionCard(
                    contentPadding = PaddingValues(
                        horizontal = HfSpace.Xl,
                        vertical = HfSpace.Sm,
                    ),
                ) {
                    importState.needsReview.forEachIndexed { index, row ->
                        if (index > 0) Hairline()
                        val tx = row.transaction
                        val name = tx.instrument.name ?: tx.instrument.symbol
                            ?: tx.instrument.isin ?: "Unnamed row"
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = HfSpace.Md)
                                .semantics(mergeDescendants = true) {
                                    contentDescription = "$name needs review. " +
                                        row.reasons.joinToString(". ")
                                },
                        ) {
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
                                    append("Found by Chavanni")
                                    tx.tradeDate?.let {
                                        append(" · ${it.dateText()}")
                                    }
                                    tx.panMasked?.let { append(" · $it") }
                                    append(
                                        " · " + if (row.fixableByEdit) {
                                            "Ready to fix in review"
                                        } else {
                                            "Blocked until answered"
                                        },
                                    )
                                },
                                style = HfTextStyles.BodySmall.copy(
                                    color = HfColors.Secondary,
                                ),
                            )
                            row.reasons.forEach { reason ->
                                Spacer(Modifier.height(HfSpace.Xs))
                                Text(
                                    text = reason,
                                    style = HfTextStyles.BodySmall.copy(
                                        color = HfColors.MutedSlate,
                                    ),
                                )
                            }
                            if (tx.amount != null) {
                                Spacer(Modifier.height(HfSpace.Xs))
                                Text(
                                    text = "Amount " +
                                        tx.amount.moneyText(
                                            hidden = amountsHidden,
                                        ),
                                    style = HfTextStyles.BodySmall.copy(
                                        color = HfColors.Secondary,
                                    ),
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(HfSpace.Md))
                SecondaryButton(
                    text = "Answer in Import review",
                    onClick = onOpenReview,
                )
                Spacer(Modifier.height(HfSpace.SectionGap))
            }
            if (pendingBatches.isNotEmpty()) {
                SectionTitle("Imports in review")
                Spacer(Modifier.height(HfSpace.Md))
                SectionCard(
                    contentPadding = PaddingValues(
                        horizontal = HfSpace.Xl,
                        vertical = HfSpace.Sm,
                    ),
                ) {
                    pendingBatches.forEachIndexed { index, batch ->
                        if (index > 0) Hairline()
                        ReviewBatchRow(batch, amountsHidden)
                    }
                }
                Spacer(Modifier.height(HfSpace.SectionGap))
            }
        }
        if (resolvedBatches.isNotEmpty()) {
            SectionTitle("Resolved")
            Spacer(Modifier.height(HfSpace.Md))
            SectionCard(
                contentPadding = PaddingValues(
                    horizontal = HfSpace.Xl,
                    vertical = HfSpace.Sm,
                ),
            ) {
                resolvedBatches.forEachIndexed { index, batch ->
                    if (index > 0) Hairline()
                    ReviewBatchRow(batch, amountsHidden)
                }
            }
        }
    }
}

@Composable
private fun ReviewBatchRow(batch: ImportBatch, amountsHidden: Boolean) {
    val statusText = when (batch.status) {
        ImportBatchStatus.COMMITTED -> "In your holdings"
        ImportBatchStatus.UNDONE -> "Skipped"
        ImportBatchStatus.PREVIEW -> "Ready"
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = HfSpace.Md)
            .semantics(mergeDescendants = true) {
                contentDescription = "$statusText. " +
                    "${batch.insertedCount} transactions added, " +
                    "${batch.needsReviewCount} needed review."
            },
    ) {
        Text(
            text = if (amountsHidden) {
                "Statement file"
            } else {
                batch.fileName?.let { maskMapperText(it, false) }
                    ?: "Statement file"
            },
            style = HfTextStyles.CardTitle.copy(color = HfColors.Ivory),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(HfSpace.Xs))
        Text(
            text = "$statusText · ${batch.createdAt.instantText()} · " +
                "${batch.insertedCount} added · " +
                "${batch.needsReviewCount} needed review",
            style = HfTextStyles.BodySmall.copy(color = HfColors.Secondary),
        )
    }
}

private enum class AlertStateFilter(val label: String) {
    ACTIVE("Active"),
    SNOOZED("Snoozed"),
    DISMISSED("Dismissed"),
    RESOLVED("Resolved"),
    ALL("All"),
}

/**
 * Alerts tab (§6.3): state filter, severity, snooze 7d/30d,
 * dismiss/reopen, alert rules. No phone webhook: alerts are
 * checked and shown on this phone only, and the section says so
 * rather than offering a destination that would break the
 * offline promise. "Run now" is a re-evaluation — evaluation is
 * already live on every ledger change, so the button re-checks
 * and reports the count instead of pretending to start a job.
 */
@Composable
internal fun InboxAlertsTab(
    state: HomefolioStateHolder,
    alertsState: InboxAlertsState,
    amountsHidden: Boolean,
    onGoImport: () -> Unit,
) {
    var filterName by rememberSaveable {
        mutableStateOf(AlertStateFilter.ACTIVE.name)
    }
    val filter = AlertStateFilter.entries
        .firstOrNull { it.name == filterName } ?: AlertStateFilter.ACTIVE
    var runMessage by remember { mutableStateOf<String?>(null) }
    val concentrationLimit by state.concentrationLimitPct.collectAsState()
    val today = alertsState.today
    val snoozed = alertsState.evaluated.filter {
        alertsState.snoozedUntil[it.dedupKey]?.isAfter(today) == true &&
            it.dedupKey !in alertsState.dismissedKeys
    }
    val dismissed = alertsState.evaluated.filter {
        it.dedupKey in alertsState.dismissedKeys
    }
    // Dismissed/snoozed keys whose condition no longer evaluates:
    // resolved. Their titles are gone with the condition, so the
    // row names the rule, never an invented title.
    val evaluatedKeys = alertsState.evaluated.map { it.dedupKey }.toSet()
    val resolvedKeys = (alertsState.dismissedKeys +
        alertsState.snoozedUntil.keys) - evaluatedKeys
    val shown = when (filter) {
        AlertStateFilter.ACTIVE -> alertsState.active
        AlertStateFilter.SNOOZED -> snoozed
        AlertStateFilter.DISMISSED -> dismissed
        AlertStateFilter.RESOLVED -> emptyList()
        AlertStateFilter.ALL -> alertsState.evaluated
    }

    Column {
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(HfSpace.Sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            item(key = "alerts-label") {
                Text(
                    text = "Show alerts",
                    style = HfTextStyles.BodySmall.copy(
                        color = HfColors.MutedSlate,
                    ),
                    maxLines = 1,
                    softWrap = false,
                )
            }
            items(AlertStateFilter.entries, key = { it.name }) { option ->
                HfChip(
                    label = option.label,
                    selected = option == filter,
                    contentDescription = "Show alerts: ${option.label}",
                    onClick = { filterName = option.name },
                )
            }
            item(key = "alerts-run") {
                QuietAction(
                    text = "Run now",
                    contentDescription = "Run alert checks now",
                    onClick = {
                        runMessage = "Checked just now: " +
                            "${alertsState.active.size} active alert" +
                            if (alertsState.active.size == 1) "." else "s."
                    },
                )
            }
        }
        runMessage?.let { message ->
            Spacer(Modifier.height(HfSpace.Sm))
            Text(
                text = message,
                modifier = Modifier.semantics {
                    liveRegion = LiveRegionMode.Polite
                },
                style = HfTextStyles.BodySmall.copy(color = HfColors.Secondary),
            )
        }
        Spacer(Modifier.height(HfSpace.Md))

        if (filter == AlertStateFilter.RESOLVED) {
            if (resolvedKeys.isEmpty()) {
                BodyText("No resolved alerts.")
            } else {
                SectionCard(
                    contentPadding = PaddingValues(
                        horizontal = HfSpace.Xl,
                        vertical = HfSpace.Sm,
                    ),
                ) {
                    resolvedKeys.sorted().forEachIndexed { index, key ->
                        if (index > 0) Hairline()
                        Column(
                            modifier = Modifier.padding(vertical = HfSpace.Md),
                        ) {
                            Text(
                                text = "Resolved",
                                style = HfTextStyles.CardTitle.copy(
                                    color = HfColors.Ivory,
                                ),
                            )
                            Spacer(Modifier.height(HfSpace.Xs))
                            BodyText(
                                "This alert's condition no longer applies " +
                                    "(${key.substringBefore(':')
                                        .replace('_', ' ')}).",
                            )
                        }
                    }
                }
            }
        } else if (shown.isEmpty()) {
            BodyText(
                when (filter) {
                    AlertStateFilter.ACTIVE -> "No active alerts."
                    else -> "No ${filter.label.lowercase()} alerts."
                },
            )
        } else {
            SectionCard(
                contentPadding = PaddingValues(
                    horizontal = HfSpace.Xl,
                    vertical = HfSpace.Sm,
                ),
            ) {
                shown.forEachIndexed { index, alert ->
                    if (index > 0) Hairline()
                    AlertRow(
                        alert = alert,
                        amountsHidden = amountsHidden,
                        snoozedUntil = alertsState.snoozedUntil[alert.dedupKey],
                        dismissed = alert.dedupKey in
                            alertsState.dismissedKeys,
                        onSnooze = { days ->
                            state.snoozeAlert(
                                alert.dedupKey,
                                today.plusDays(days),
                            )
                        },
                        onDismiss = { state.dismissAlert(alert.dedupKey) },
                        onReopen = { state.reopenAlert(alert.dedupKey) },
                        onGoImport = onGoImport,
                    )
                }
            }
        }
        if (alertsState.dismissedKeys.isNotEmpty()) {
            Spacer(Modifier.height(HfSpace.Md))
            SecondaryButton(
                text = "Reopen ${alertsState.dismissedKeys.size} dismissed " +
                    "alert" +
                    if (alertsState.dismissedKeys.size == 1) "" else "s",
                onClick = { state.reopenAllAlerts() },
            )
        }

        Spacer(Modifier.height(HfSpace.SectionGap))
        SectionTitle("Alert rules")
        Spacer(Modifier.height(HfSpace.Sm))
        BodyText(
            "Fixed built-in rules, checked on this phone whenever " +
                "your ledger changes and when you tap Run now. " +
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
            selected = BigDecimal(concentrationLimit),
            onSelect = { state.setConcentrationLimitPct(it.toInt()) },
        )
        Spacer(Modifier.height(HfSpace.Md))
        AlertRulesEditor(state = state)
        Spacer(Modifier.height(HfSpace.Md))
        BodyText(
            "No phone webhook: Homefolio does not send alerts to " +
                "Telegram, Discord, Slack or any other service. " +
                "Alerts wait here and in Quality until you open the app.",
        )
    }
}

/**
 * Per-rule enable/severity plus rule-specific thresholds, saved
 * together after validation. Draft state is keyed by the saved
 * settings so a save (or another screen's change) re-seeds it.
 */
@Composable
private fun AlertRulesEditor(state: HomefolioStateHolder) {
    val saved by state.alertRuleSettings.collectAsState()
    var draft by remember(saved.encode()) { mutableStateOf(saved) }
    var headroomText by remember(saved.encode()) {
        mutableStateOf(
            saved.headroomMinInr.stripTrailingZeros().toPlainString(),
        )
    }
    var statementDaysText by remember(saved.encode()) {
        mutableStateOf(saved.statementMaxAgeDays?.toString() ?: "")
    }
    var priceDaysText by remember(saved.encode()) {
        mutableStateOf(saved.priceMaxAgeDays?.toString() ?: "")
    }
    var windowStartText by remember(saved.encode()) {
        mutableStateOf(saved.headroomWindowStartMmDd ?: "")
    }
    var windowEndText by remember(saved.encode()) {
        mutableStateOf(saved.headroomWindowEndMmDd ?: "")
    }
    var saveMessage by remember { mutableStateOf<String?>(null) }
    var saveIsError by remember { mutableStateOf(false) }

    SectionCard(
        contentPadding = PaddingValues(
            horizontal = HfSpace.Xl,
            vertical = HfSpace.Sm,
        ),
    ) {
        Alerts.RuleId.entries.forEachIndexed { index, rule ->
            if (index > 0) Hairline()
            Column(modifier = Modifier.padding(vertical = HfSpace.Md)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = rule in draft.enabled,
                        onCheckedChange = { checked ->
                            draft = draft.copy(
                                enabled = if (checked) {
                                    draft.enabled + rule
                                } else {
                                    draft.enabled - rule
                                },
                            )
                            saveMessage = null
                        },
                        colors = CheckboxDefaults.colors(
                            checkedColor = HfColors.Champagne,
                            checkmarkColor = HfColors.OnChampagne,
                            uncheckedColor = HfColors.MutedSlate,
                        ),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = rule.title,
                            style = HfTextStyles.CardTitle.copy(
                                color = HfColors.Ivory,
                            ),
                        )
                        Spacer(Modifier.height(HfSpace.Xs))
                        BodyText(rule.description)
                    }
                }
                Spacer(Modifier.height(HfSpace.Sm))
                Row(
                    horizontalArrangement =
                        Arrangement.spacedBy(HfSpace.Sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Severity",
                        style = HfTextStyles.BodySmall.copy(
                            color = HfColors.MutedSlate,
                        ),
                    )
                    listOf(
                        Alerts.Severity.INFO to "Info",
                        Alerts.Severity.WARNING to "Warning",
                        Alerts.Severity.CRITICAL to "Action",
                    ).forEach { (severity, label) ->
                        HfChip(
                            label = label,
                            selected = draft.severityByRule[rule] ==
                                severity,
                            contentDescription = "${rule.title} " +
                                "severity $label",
                            onClick = {
                                draft = draft.copy(
                                    severityByRule =
                                        draft.severityByRule +
                                            (rule to severity),
                                )
                                saveMessage = null
                            },
                        )
                    }
                }
                when (rule) {
                    Alerts.RuleId.LTCG_112A_HEADROOM -> {
                        Spacer(Modifier.height(HfSpace.Md))
                        AlertConfigField(
                            label = "Alert when headroom is above (₹)",
                            value = headroomText,
                            onValueChange = {
                                headroomText = it
                                saveMessage = null
                            },
                        )
                        Spacer(Modifier.height(HfSpace.Sm))
                        Row(
                            horizontalArrangement =
                                Arrangement.spacedBy(HfSpace.Sm),
                        ) {
                            HfChip(
                                label = "From 1 March",
                                selected = windowStartText == "03-01" &&
                                    windowEndText == "03-31",
                                contentDescription = "Headroom " +
                                    "window from 1 March to 31 March",
                                onClick = {
                                    windowStartText = "03-01"
                                    windowEndText = "03-31"
                                    saveMessage = null
                                },
                            )
                            HfChip(
                                label = "Year-round",
                                selected = windowStartText.isBlank(),
                                contentDescription = "Headroom " +
                                    "alert year-round",
                                onClick = {
                                    windowStartText = ""
                                    windowEndText = ""
                                    saveMessage = null
                                },
                            )
                        }
                        Spacer(Modifier.height(HfSpace.Sm))
                        Row(
                            horizontalArrangement =
                                Arrangement.spacedBy(HfSpace.Md),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                AlertConfigField(
                                    label = "Window start (MM-DD)",
                                    value = windowStartText,
                                    onValueChange = {
                                        windowStartText = it
                                        saveMessage = null
                                    },
                                    numeric = false,
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                AlertConfigField(
                                    label = "Window end (MM-DD)",
                                    value = windowEndText,
                                    onValueChange = {
                                        windowEndText = it
                                        saveMessage = null
                                    },
                                    numeric = false,
                                )
                            }
                        }
                    }
                    Alerts.RuleId.STATEMENT_STALE -> {
                        Spacer(Modifier.height(HfSpace.Md))
                        AlertConfigField(
                            label = "Max import age in days " +
                                "(blank = per-source default)",
                            value = statementDaysText,
                            onValueChange = {
                                statementDaysText = it
                                saveMessage = null
                            },
                        )
                    }
                    Alerts.RuleId.PRICE_FEED_STALE -> {
                        Spacer(Modifier.height(HfSpace.Md))
                        AlertConfigField(
                            label = "Max price data age in days " +
                                "(blank = per-feed default)",
                            value = priceDaysText,
                            onValueChange = {
                                priceDaysText = it
                                saveMessage = null
                            },
                        )
                    }
                    Alerts.RuleId.HOLDING_CONCENTRATION -> {
                        Spacer(Modifier.height(HfSpace.Md))
                        Row(
                            horizontalArrangement =
                                Arrangement.spacedBy(HfSpace.Sm),
                            verticalAlignment =
                                Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Scope",
                                style = HfTextStyles.BodySmall.copy(
                                    color = HfColors.MutedSlate,
                                ),
                            )
                            HfChip(
                                label = "Whole family",
                                selected =
                                    !draft.concentrationPerPerson,
                                contentDescription = "Concentration " +
                                    "scope whole family",
                                onClick = {
                                    draft = draft.copy(
                                        concentrationPerPerson = false,
                                    )
                                    saveMessage = null
                                },
                            )
                            HfChip(
                                label = "Per person",
                                selected =
                                    draft.concentrationPerPerson,
                                contentDescription = "Concentration " +
                                    "scope per person",
                                onClick = {
                                    draft = draft.copy(
                                        concentrationPerPerson = true,
                                    )
                                    saveMessage = null
                                },
                            )
                        }
                    }
                    Alerts.RuleId.CORPORATE_ACTION_REVIEW -> Unit
                }
            }
        }
        Hairline()
        Column(modifier = Modifier.padding(vertical = HfSpace.Md)) {
            PrimaryButton(
                text = "Save alert rules",
                onClick = {
                    val headroom = headroomText.trim()
                        .replace(",", "").toBigDecimalOrNull()
                    val errors = mutableListOf<String>()
                    if (headroom == null) {
                        errors += "Min headroom must be a number."
                    }
                    fun days(text: String, label: String): Int? {
                        val trimmed = text.trim()
                        if (trimmed.isEmpty()) return null
                        val parsed = trimmed.toIntOrNull()
                        if (parsed == null) {
                            errors += "$label must be a whole " +
                                "number of days, or blank."
                        }
                        return parsed
                    }
                    val toSave = draft.copy(
                        headroomMinInr = headroom
                            ?: draft.headroomMinInr,
                        headroomWindowStartMmDd =
                            windowStartText.trim().ifEmpty { null },
                        headroomWindowEndMmDd =
                            windowEndText.trim().ifEmpty { null },
                        statementMaxAgeDays = days(
                            statementDaysText, "Max import age",
                        ),
                        priceMaxAgeDays = days(
                            priceDaysText, "Max data age",
                        ),
                    )
                    if (errors.isEmpty()) {
                        errors += state.setAlertRuleSettings(toSave)
                    }
                    saveIsError = errors.isNotEmpty()
                    saveMessage = if (errors.isEmpty()) {
                        "Saved alert rules."
                    } else {
                        errors.joinToString(" ")
                    }
                },
            )
            saveMessage?.let { message ->
                Spacer(Modifier.height(HfSpace.Sm))
                Text(
                    text = message,
                    modifier = Modifier.semantics {
                        liveRegion = LiveRegionMode.Polite
                    },
                    style = HfTextStyles.BodySmall.copy(
                        color = if (saveIsError) {
                            HfColors.LossRose
                        } else {
                            HfColors.Secondary
                        },
                    ),
                )
            }
        }
    }
}

@Composable
private fun AlertConfigField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    numeric: Boolean = true,
) {
    Column {
        Text(
            text = label,
            style = HfTextStyles.BodySmall.copy(
                color = HfColors.MutedSlate,
            ),
        )
        Spacer(Modifier.height(HfSpace.Xs))
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = HfTextStyles.Input.copy(color = HfColors.Ivory),
            shape = androidx.compose.foundation.shape
                .RoundedCornerShape(HfSpace.Sm),
            keyboardOptions = KeyboardOptions(
                keyboardType = if (numeric) {
                    KeyboardType.Number
                } else {
                    KeyboardType.Text
                },
            ),
            colors = hfFieldColors(),
            modifier = Modifier
                .fillMaxWidth()
                .semantics { contentDescription = label },
        )
    }
}

/**
 * Alert title/body under privacy masking. Concentration titles
 * carry the holding name; bodies carry name + weight. Percentages
 * stay visible (web rule), names/amounts do not ride along.
 */
internal fun alertDisplayTitle(
    alert: Alerts.Alert,
    amountsHidden: Boolean,
): String = if (amountsHidden &&
    alert.ruleId == Alerts.RuleId.HOLDING_CONCENTRATION &&
    !alert.figureUnknown
) {
    "Holding above concentration limit"
} else {
    maskMapperText(alert.title, amountsHidden)
}

internal fun alertDisplayBody(
    alert: Alerts.Alert,
    amountsHidden: Boolean,
): String {
    if (!amountsHidden) return alert.body
    if (alert.ruleId == Alerts.RuleId.HOLDING_CONCENTRATION &&
        !alert.figureUnknown
    ) {
        val pct = Regex("([0-9]+(?:\\.[0-9]+)?)%")
            .find(alert.body)?.groupValues?.get(1)
        return if (pct != null) {
            "One holding is $pct% of your portfolio, above your " +
                "concentration limit."
        } else {
            "One holding is above your concentration limit."
        }
    }
    return maskMapperText(alert.body, amountsHidden)
}

@Composable
private fun AlertRow(
    alert: Alerts.Alert,
    amountsHidden: Boolean,
    snoozedUntil: LocalDate?,
    dismissed: Boolean,
    onSnooze: (Long) -> Unit,
    onDismiss: () -> Unit,
    onReopen: () -> Unit = {},
    onGoImport: () -> Unit,
) {
    val severityText = when (alert.severity) {
        Alerts.Severity.INFO -> "Info"
        Alerts.Severity.WARNING -> "Warning"
        Alerts.Severity.CRITICAL -> "Action"
    }
    Column(modifier = Modifier.padding(vertical = HfSpace.Md)) {
        Text(
            text = "$severityText · " +
                alertDisplayTitle(alert, amountsHidden),
            style = HfTextStyles.CardTitle.copy(
                color = if (alert.severity == Alerts.Severity.INFO) {
                    HfColors.Ivory
                } else {
                    HfColors.LossRose
                },
            ),
        )
        Spacer(Modifier.height(HfSpace.Xs))
        Text(
            text = alert.ruleId.title +
                if (alert.figureUnknown) {
                    " · Unknown figure"
                } else {
                    ""
                },
            style = HfTextStyles.Caption.copy(
                color = HfColors.MutedSlate,
            ),
        )
        Spacer(Modifier.height(HfSpace.Xs))
        BodyText(alertDisplayBody(alert, amountsHidden))
        if (snoozedUntil != null) {
            Spacer(Modifier.height(HfSpace.Xs))
            Text(
                text = "Snoozed until ${snoozedUntil.dateText()}",
                style = HfTextStyles.Caption.copy(color = HfColors.MutedSlate),
            )
        }
        if (dismissed) {
            Spacer(Modifier.height(HfSpace.Xs))
            Text(
                text = "Dismissed",
                style = HfTextStyles.Caption.copy(color = HfColors.MutedSlate),
            )
        }
        Spacer(Modifier.height(HfSpace.Sm))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (alert.ruleId == Alerts.RuleId.STATEMENT_STALE) {
                QuietAction(
                    text = "Import statement →",
                    contentDescription = "Import a fresh statement",
                    onClick = onGoImport,
                )
                Spacer(Modifier.width(HfSpace.Md))
            }
            QuietAction(
                text = "Snooze 7d",
                contentDescription = "Snooze alert for 7 days: " +
                    alertDisplayTitle(alert, amountsHidden),
                onClick = { onSnooze(7) },
            )
            Spacer(Modifier.width(HfSpace.Md))
            QuietAction(
                text = "Snooze 30d",
                contentDescription = "Snooze alert for 30 days: " +
                    alertDisplayTitle(alert, amountsHidden),
                onClick = { onSnooze(30) },
            )
            Spacer(Modifier.width(HfSpace.Md))
            if (!dismissed) {
                QuietAction(
                    text = "Dismiss",
                    contentDescription = "Dismiss alert: " +
                    alertDisplayTitle(alert, amountsHidden),
                    onClick = onDismiss,
                )
            } else {
                QuietAction(
                    text = "Reopen",
                    contentDescription = "Reopen alert: " +
                        alertDisplayTitle(alert, amountsHidden),
                    onClick = onReopen,
                )
            }
            if (snoozedUntil != null && !dismissed) {
                Spacer(Modifier.width(HfSpace.Md))
                QuietAction(
                    text = "Reopen",
                    contentDescription = "Reopen snoozed alert: " +
                        alertDisplayTitle(alert, amountsHidden),
                    onClick = onReopen,
                )
            }
        }
    }
}
