package com.homefolio.app.feature.reconcile

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.homefolio.app.data.model.PortfolioData
import com.homefolio.app.data.model.PortfolioSnapshot
import com.homefolio.model.PanScope
import com.homefolio.app.feature.healthdepth.Reconcile
import com.homefolio.app.feature.manual.ChoiceChips
import com.homefolio.app.feature.manual.FormField
import com.homefolio.app.feature.manual.parseNonNegativeDecimal
import com.homefolio.app.feature.manual.parseOptionalDate
import com.homefolio.app.ui.components.AssetBucket
import com.homefolio.app.ui.components.BodyText
import com.homefolio.app.ui.components.EmptyState
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HfChip
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfTextField
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.HfSpace
import com.homefolio.app.ui.components.HfTextStyles
import com.homefolio.app.ui.components.KeyValueRow
import com.homefolio.app.ui.components.LedgerLoadingState
import com.homefolio.app.ui.components.PrimaryButton
import com.homefolio.app.ui.components.SecondaryButton
import com.homefolio.app.ui.components.SectionTitle
import com.homefolio.app.ui.components.hfEntrance
import com.homefolio.app.ui.state.HomefolioStateHolder
import com.homefolio.app.ui.state.dateText
import com.homefolio.app.ui.state.moneyText
import com.homefolio.app.ui.state.quantityText
import com.homefolio.ledger.HoldingsProjector
import com.homefolio.ledger.ProjectionResult
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

/**
 * Reconcile statements vs computed ledger (web Reconcile page):
 * summary counts, status filter, and one row per statement balance —
 * status, instrument, account, as-of, statement units, computed units,
 * difference, statement value, inspect/fix — computed by
 * [Reconcile.compute].
 *
 * Closing balances from committed imports are kept as
 * snapshots on this phone (StatementSnapshotStore) and checked
 * here automatically, one row per instrument and statement
 * date; undoing an import removes its balances. Balances
 * entered by hand are checked the same way and kept for this
 * visit only. Nothing here changes the ledger.
 */
@Composable
fun ReconcileScreen(
    state: HomefolioStateHolder,
    onBack: () -> Unit,
    onHoldingClick: (String) -> Unit,
    onImportStatements: () -> Unit,
    bucket: AssetBucket = AssetBucket.All,
) {
    val data by state.data.collectAsState()
    val snapshot by state.snapshot.collectAsState()
    val scope by state.scope.collectAsState()
    val scopeId by state.scopeId.collectAsState()
    val amountsHidden by state.amountsHidden.collectAsState()
    val loaded by state.loaded.collectAsState()
    val importBatches by state.importBatches.collectAsState()
    val statementSnapshots by state.statementSnapshots.collectAsState()

    var entries by remember { mutableStateOf<List<EnteredBalance>>(emptyList()) }
    var filter by remember { mutableStateOf(ReconcileFilter.ALL) }
    var expandedKey by remember { mutableStateOf<String?>(null) }
    var retryKey by remember { mutableStateOf(0) }
    var scopeClearedNotice by remember { mutableStateOf(false) }

    // Balances were entered against one person scope and bucket.
    // Carrying them across a scope/bucket change would silently
    // re-check them against a different ledger slice, so clear
    // them (and say so) instead.
    var entriesScopeBucket by remember { mutableStateOf(scopeId to bucket) }
    LaunchedEffect(scopeId, bucket) {
        if (entriesScopeBucket != (scopeId to bucket)) {
            entriesScopeBucket = scopeId to bucket
            if (entries.isNotEmpty()) scopeClearedNotice = true
            entries = emptyList()
            filter = ReconcileFilter.ALL
            expandedKey = null
        }
    }
    // Until the effect above runs, do not compute old entries
    // under the new scope.
    val manualEntries =
        if (entriesScopeBucket == (scopeId to bucket)) entries else emptyList()
    // Closing balances kept from committed imports, narrowed
    // to this scope and bucket. Sample data has no imported
    // statements of its own, and real snapshots must not be
    // checked against the sample ledger.
    val persistedEntries = remember(
        statementSnapshots, data, scope, bucket,
    ) {
        if (data.isSample) {
            emptyList()
        } else {
            statementSnapshots.mapNotNull { snapshot ->
                val account = data.accountsById[snapshot.accountId]
                    ?: return@mapNotNull null
                val instrument = data.instrumentsById[snapshot.instrumentId]
                    ?: return@mapNotNull null
                if (!scope.includes(account.personId)) {
                    return@mapNotNull null
                }
                if (!bucket.includes(instrument.assetClass, instrument.name)) {
                    return@mapNotNull null
                }
                EnteredBalance(
                    balance = Reconcile.StatementBalance(
                        accountId = snapshot.accountId,
                        instrumentId = snapshot.instrumentId,
                        asOf = snapshot.asOf,
                        reportedUnits = snapshot.quantity,
                        sourceKind = snapshot.sourceKind.lowercase(),
                    ),
                    statementValue = snapshot.statementValue,
                    originLabel = statementSourceLabel(snapshot.sourceKind),
                )
            }
        }
    }
    // Persisted first, manual last: re-entering the same
    // account/instrument/date by hand replaces the imported
    // balance for this visit (compute dedupes last-wins),
    // without deleting the kept snapshot. Remembered: a fresh
    // list every recomposition would restart the compute.
    val effectiveEntries = remember(persistedEntries, manualEntries) {
        persistedEntries + manualEntries
    }
    val doubleCounts = remember(data, snapshot, scope) {
        if (data.isSample) {
            emptyList()
        } else {
            runCatching {
                Reconcile.possibleDoubleCounts(
                    holdings = snapshot.accountRows.ifEmpty {
                        snapshot.holdings
                    }.map {
                        Triple(it.accountId, it.instrumentId, it.quantity)
                    },
                    accountsById = data.accountsById,
                    instrumentNames = data.instruments.associate {
                        it.id to it.name
                    },
                    events = data.events,
                ).filter { scope.includes(it.personId) }
            }.getOrDefault(emptyList())
        }
    }

    // Off the main thread: each balance replays the ledger to its
    // statement date, which must never jank or block composition.
    // Tag the result with its inputs (DataHealth pattern):
    // produceState keeps the previous result while recomputing, so
    // an untagged stale row set would look current for new
    // entries/scope. Stale rows stay visible, labelled updating;
    // a failure only counts for the current inputs.
    val computeKey = remember(effectiveEntries, data, scope, retryKey) {
        Any()
    }
    val computeState by produceState<ReconcileComputeState?>(
        null, computeKey,
    ) {
        val result = if (effectiveEntries.isEmpty()) {
            Result.success(emptyList())
        } else {
            kotlinx.coroutines.withContext(
                kotlinx.coroutines.Dispatchers.Default,
            ) {
                runCatching {
                    // One ledger projection per statement date, not
                    // per balance: several balances (or dates) share
                    // the replay for their date.
                    val projections = HashMap<LocalDate, ProjectionResult>()
                    val context = data.projectionContext()
                    Reconcile.compute(
                        balances = effectiveEntries.map { it.balance },
                        accountsById = data.accountsById,
                        instrumentNames = data.instruments.associate {
                            it.id to it.name
                        },
                        computedUnitsAt = { accountId, instrumentId, asOf ->
                            projections.getOrPut(asOf) {
                                HoldingsProjector.project(
                                    data.events,
                                    asOf = asOf,
                                    scope = scope,
                                    context = context,
                                )
                            }.holdings
                                .filter {
                                    it.key.accountId == accountId &&
                                        it.key.instrumentId == instrumentId
                                }
                                .fold(BigDecimal.ZERO) { acc, h ->
                                    acc + h.quantity
                                }
                        },
                        corporateActions = data.events,
                    )
                }
            }
        }
        value = ReconcileComputeState(
            key = computeKey,
            rows = result.getOrDefault(emptyList()),
            failed = result.isFailure,
        )
    }
    // A compute failure is an error state, not "nothing checked":
    // the entered balances stay put and can be retried.
    val rows = if (effectiveEntries.isEmpty()) {
        emptyList()
    } else {
        computeState?.rows ?: emptyList()
    }
    val computeFailed = effectiveEntries.isNotEmpty() &&
        computeState?.failed == true &&
        computeState?.key === computeKey
    val computing = effectiveEntries.isNotEmpty() &&
        computeState?.key !== computeKey
    // Keyed by account + instrument + date: the same instrument on
    // the same date in two accounts has two statement values.
    val statementValues = remember(effectiveEntries) {
        effectiveEntries.mapNotNull { entry ->
            entry.statementValue?.let {
                "${entry.balance.accountId}|${entry.balance.instrumentId}" +
                    "|${entry.balance.asOf}" to it
            }
        }.toMap()
    }
    val filtered = rows.filter { row ->
        when (filter) {
            ReconcileFilter.ALL -> true
            ReconcileFilter.MISMATCHES ->
                row.status == Reconcile.Status.MISMATCH
            ReconcileFilter.MATCHES -> row.status == Reconcile.Status.MATCH
            ReconcileFilter.CANT_COMPARE ->
                row.status == Reconcile.Status.CANT_COMPARE
        }
    }
    val pickerOptions = remember(data, snapshot, scope, bucket) {
        buildPickerOptions(data, snapshot, scope, bucket)
    }
    val matched = rows.count { it.status == Reconcile.Status.MATCH }
    val mismatched = rows.count { it.status == Reconcile.Status.MISMATCH }
    val cantCompare = rows.count { it.status == Reconcile.Status.CANT_COMPARE }

    // The shell owns the header, scope and bucket controls.
    Column(
        modifier = Modifier.fillMaxSize().background(HfColors.Background),
    ) {
        if (!loaded) {
            LedgerLoadingState(
                message = "Loading your ledger",
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
            return@Column
        }
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth().hfEntrance(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                horizontal = HfShape.PageMargin,
                vertical = HfSpace.Xl,
            ),
            verticalArrangement = Arrangement.spacedBy(HfSpace.SectionGap),
        ) {
            item(key = "intro") {
                Column {
                    Text(
                        text = "Reconcile statements vs computed ledger",
                        modifier = Modifier.semantics { heading() },
                        style = HfTextStyles.SectionTitle
                            .copy(color = HfColors.Ivory),
                    )
                    Spacer(Modifier.height(HfSpace.Sm))
                    BodyText(
                        "Closing balances from statements you import " +
                            "are kept on this phone and compared with " +
                            "the ledger quantity on their statement " +
                            "date — the same holding can be checked " +
                            "on several dates. Undoing an import " +
                            "removes its balances; they are not in " +
                            "the encrypted backup. You can also enter " +
                            "a balance by hand below: it stays for " +
                            "this visit only and replaces an imported " +
                            "balance for the same account and date. " +
                            "Nothing here changes the ledger.",
                    )
                    if (persistedEntries.isNotEmpty()) {
                        Spacer(Modifier.height(HfSpace.Md))
                        BodyText(
                            "${persistedEntries.size} imported " +
                                if (persistedEntries.size == 1) {
                                    "statement balance is"
                                } else {
                                    "statement balances are"
                                } +
                                " being checked below.",
                        )
                    }
                    if (doubleCounts.isNotEmpty()) {
                        Spacer(Modifier.height(HfSpace.Md))
                        BodyText(
                            "${doubleCounts.size} " +
                                if (doubleCounts.size == 1) {
                                    "holding may be counted twice. "
                                } else {
                                    "holdings may be counted twice. "
                                } +
                                "The same shares appear as broker " +
                                "trades and again as a depository " +
                                "snapshot. To fix it, undo the " +
                                "depository import in Inbox history, " +
                                "then import the file again: it will " +
                                "settle the broker trades instead of " +
                                "adding units. Homefolio does not " +
                                "change your ledger by itself.",
                        )
                        doubleCounts.forEach { found ->
                            Spacer(Modifier.height(HfSpace.Xs))
                            BodyText(
                                if (amountsHidden) {
                                    "${found.instrumentName}: quantities " +
                                        "hidden · " +
                                        found.accountLabels
                                            .joinToString(" vs ")
                                } else {
                                    "${found.instrumentName}: " +
                                        "${found.units.quantityText()} " +
                                        "units · " +
                                        found.accountLabels
                                            .joinToString(" vs ")
                                },
                            )
                        }
                    }
                    if (scopeClearedNotice) {
                        Spacer(Modifier.height(HfSpace.Md))
                        BodyText(
                            "Scope changed, so the balances entered " +
                                "for the previous scope were cleared " +
                                "rather than re-checked against a " +
                                "different ledger slice.",
                        )
                    }
                    if (importBatches.isEmpty()) {
                        Spacer(Modifier.height(HfSpace.Md))
                        SecondaryButton(
                            text = "Import statements",
                            onClick = onImportStatements,
                        )
                    }
                }
            }
            item(key = "add") {
                AddBalanceForm(
                    options = pickerOptions,
                    today = snapshot.asOf,
                    onAdd = { entry ->
                        // Exact repeat (account + instrument + date)
                        // replaces; other dates stay as their own
                        // checks. Report the replacement so the
                        // form can say so instead of silently
                        // swapping the balance.
                        val replaced = entries.any {
                            it.balance.accountId == entry.balance.accountId &&
                                it.balance.instrumentId ==
                                entry.balance.instrumentId &&
                                it.balance.asOf == entry.balance.asOf
                        }
                        entries = entries.filterNot {
                            it.balance.accountId == entry.balance.accountId &&
                                it.balance.instrumentId ==
                                entry.balance.instrumentId &&
                                it.balance.asOf == entry.balance.asOf
                        } + entry
                        replaced
                    },
                )
            }
            if (computeFailed) {
                item(key = "compute-error") {
                    Column {
                        EmptyState(
                            title = "Balances could not be checked",
                            body = "Your entered balances are kept " +
                                "below and nothing in the ledger was " +
                                "changed. Try again; if it keeps " +
                                "failing, clear the entered balances " +
                                "and add them again.",
                            actionLabel = "Try again",
                            onAction = { retryKey++ },
                        )
                        Spacer(Modifier.height(HfSpace.Md))
                        SecondaryButton(
                            text = "Clear entered balances",
                            onClick = {
                                entries = emptyList()
                                filter = ReconcileFilter.ALL
                                expandedKey = null
                            },
                        )
                    }
                }
            } else if (computing && rows.isEmpty()) {
                item(key = "computing") {
                    LedgerLoadingState(
                        message = "Checking balances against the ledger",
                    )
                }
            } else if (rows.isEmpty()) {
                item(key = "empty") {
                    EmptyState(
                        title = "Nothing checked yet",
                        body = "Import a CAMS/KFintech/MFCentral " +
                            "mutual fund statement or a CDSL " +
                            "depository statement and its closing " +
                            "balances will be checked here " +
                            "automatically — or add a statement " +
                            "closing balance above. Nothing has " +
                            "been checked yet, so no result is " +
                            "good or bad.",
                    )
                }
            } else {
                if (computing) {
                    item(key = "updating") {
                        BodyText(
                            "Checking again — the rows below are " +
                                "from before the last change and may " +
                                "be stale.",
                        )
                    }
                }
                item(key = "summary") {
                    Column(
                        modifier = Modifier.semantics {
                            liveRegion = LiveRegionMode.Polite
                        },
                    ) {
                        SectionTitle("Checked balances")
                        Spacer(Modifier.height(HfSpace.Md))
                        Hairline()
                        KeyValueRow(
                            label = "Checked",
                            value = rows.size.toString(),
                        )
                        Hairline()
                        KeyValueRow(
                            label = "Matched ✓",
                            value = matched.toString(),
                        )
                        Hairline()
                        KeyValueRow(
                            label = "Mismatches",
                            value = mismatched.toString(),
                            valueColor = if (mismatched > 0) {
                                HfColors.LossRose
                            } else {
                                HfColors.Ivory
                            },
                        )
                        Hairline()
                        KeyValueRow(
                            label = "Can't compare",
                            value = cantCompare.toString(),
                        )
                        Hairline()
                        if (mismatched > 0) {
                            Spacer(Modifier.height(HfSpace.Md))
                            BodyText(
                                "$mismatched " +
                                    if (mismatched == 1) {
                                        "balance does not match the ledger. " +
                                            "Open it below to inspect the " +
                                            "holding and fix the missing entry."
                                    } else {
                                        "balances do not match the ledger. " +
                                            "Open each below to inspect the " +
                                            "holding and fix the missing entry."
                                    },
                            )
                            Spacer(Modifier.height(HfSpace.Sm))
                            BodyText(
                                "Mismatches usually mean a missing " +
                                    "opening lot from before your " +
                                    "earliest uploaded statement, or " +
                                    "an unrecorded split or bonus. " +
                                    "Inspect / fix on a mismatched " +
                                    "row opens its lots and " +
                                    "transactions.",
                            )
                        } else if (cantCompare == 0) {
                            Spacer(Modifier.height(HfSpace.Md))
                            BodyText("All statements match.")
                        }
                        if (cantCompare > 0) {
                            Spacer(Modifier.height(HfSpace.Md))
                            BodyText(
                                "$cantCompare " +
                                    if (cantCompare == 1) {
                                        "balance can't be compared — " +
                                            "its statements are not all " +
                                            "from the same date, so no " +
                                            "total is shown for it."
                                    } else {
                                        "balances can't be compared — " +
                                            "their statements are not " +
                                            "all from the same date, so " +
                                            "no totals are shown for them."
                                    },
                            )
                        }
                        Spacer(Modifier.height(HfSpace.Lg))
                        Text(
                            text = "Show rows",
                            style = HfTextStyles.Label
                                .copy(color = HfColors.Ivory),
                        )
                        Spacer(Modifier.height(HfSpace.Sm))
                        Row(
                            modifier = Modifier
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement =
                                Arrangement.spacedBy(HfSpace.Sm),
                        ) {
                            HfChip(
                                label = "All (${rows.size})",
                                selected = filter == ReconcileFilter.ALL,
                                onClick = { filter = ReconcileFilter.ALL },
                                contentDescription = "Show rows: All, " +
                                    "${rows.size}",
                            )
                            HfChip(
                                label = "Mismatches ($mismatched)",
                                selected = filter == ReconcileFilter.MISMATCHES,
                                onClick = {
                                    filter = ReconcileFilter.MISMATCHES
                                },
                                contentDescription = "Show rows: " +
                                    "Mismatches, $mismatched",
                            )
                            HfChip(
                                label = "Matches ($matched)",
                                selected = filter == ReconcileFilter.MATCHES,
                                onClick = { filter = ReconcileFilter.MATCHES },
                                contentDescription = "Show rows: " +
                                    "Matches, $matched",
                            )
                            HfChip(
                                label = "Can't compare ($cantCompare)",
                                selected =
                                    filter == ReconcileFilter.CANT_COMPARE,
                                onClick = {
                                    filter = ReconcileFilter.CANT_COMPARE
                                },
                                contentDescription = "Show rows: " +
                                    "Can't compare, $cantCompare",
                            )
                        }
                        Spacer(Modifier.height(HfSpace.Md))
                        Hairline()
                    }
                }
                if (filtered.isEmpty()) {
                    item(key = "filtered-empty") {
                        BodyText("No rows match this filter.")
                    }
                }
                items(
                    filtered,
                    key = {
                        "row:${it.instrumentId}:${it.asOf}:" +
                            it.breakdown.joinToString(",") { part ->
                                part.accountId.toString()
                            }
                    },
                ) { row ->
                    val key = "${row.instrumentId}|${row.asOf}|" +
                        row.breakdown.joinToString(",") {
                            it.accountId.toString()
                        }
                    // Which balances feed this row, for honest
                    // provenance and remove semantics: imported
                    // snapshots are removed by undoing their
                    // import, hand-entered ones from here.
                    val rowEntries = effectiveEntries.filter { entry ->
                        entry.balance.instrumentId == row.instrumentId &&
                            row.breakdown.any { part ->
                                part.accountId == entry.balance.accountId &&
                                    part.asOf == entry.balance.asOf
                            }
                    }
                    val importedLabels = rowEntries
                        .mapNotNull { it.originLabel }.distinct()
                    val hasManual = rowEntries.any { it.originLabel == null }
                    val provenance = when {
                        importedLabels.isNotEmpty() && hasManual ->
                            "Provenance: imported statement balance " +
                                "(${importedLabels.joinToString(", ")}) " +
                                "and a balance entered by you on this " +
                                "screen; the entered one wins for " +
                                "this visit. Ledger quantity computed " +
                                "from entries on or before the " +
                                "statement date."
                        importedLabels.isNotEmpty() ->
                            "Provenance: closing balance kept from " +
                                "your imported " +
                                importedLabels.joinToString(", ") +
                                " statement; ledger quantity computed " +
                                "from entries on or before the " +
                                "statement date. Undo that import in " +
                                "Inbox history to remove this check."
                        else ->
                            "Provenance: balance entered by you on " +
                                "this screen; ledger quantity " +
                                "computed from entries on or before " +
                                "the statement date."
                    }
                    ReconcileRowCard(
                        provenance = provenance,
                        canRemove = hasManual,
                        row = row,
                        // Total only when every account part has a
                        // value on the same date; a can't-compare
                        // row (different dates) is never totalled.
                        statementValue = if (
                            row.status == Reconcile.Status.CANT_COMPARE
                        ) {
                            null
                        } else {
                            val parts = row.breakdown.map { part ->
                                statementValues[
                                    "${part.accountId}|${row.instrumentId}" +
                                        "|${part.asOf}",
                                ]
                            }
                            if (parts.isNotEmpty() &&
                                parts.all { it != null }
                            ) {
                                parts.filterNotNull()
                                    .fold(BigDecimal.ZERO) { a, b -> a + b }
                            } else {
                                null
                            }
                        },
                        amountsHidden = amountsHidden,
                        expanded = expandedKey == key,
                        onToggle = {
                            expandedKey = if (expandedKey == key) null else key
                        },
                        onInspect = {
                            row.breakdown.firstOrNull()?.let { part ->
                                onHoldingClick(
                                    "${row.instrumentId}|${part.accountId}",
                                )
                            }
                        },
                        onRemove = {
                            // Only this row's date(s): balances for
                            // the same holding on other dates stay.
                            entries = entries.filterNot { entry ->
                                entry.balance.instrumentId ==
                                    row.instrumentId &&
                                    row.breakdown.any { part ->
                                        part.accountId ==
                                            entry.balance.accountId &&
                                            part.asOf ==
                                            entry.balance.asOf
                                    }
                            }
                        },
                    )
                }
                if (manualEntries.isNotEmpty()) {
                    item(key = "clear") {
                        SecondaryButton(
                            text = "Clear entered balances",
                            onClick = {
                                entries = emptyList()
                                filter = ReconcileFilter.ALL
                                expandedKey = null
                            },
                        )
                    }
                }
            }
        }
    }
}

private const val PICKER_PREVIEW = 30

private enum class ReconcileFilter { ALL, MISMATCHES, MATCHES, CANT_COMPARE }

private data class EnteredBalance(
    val balance: Reconcile.StatementBalance,
    val statementValue: BigDecimal?,
    /**
     * Imported statement source label when this balance was
     * kept from a committed import; null = entered by hand
     * on this screen for this visit.
     */
    val originLabel: String? = null,
)

/** SourceKind name -> the label Quality statement sources use. */
private fun statementSourceLabel(sourceKind: String): String =
    com.homefolio.app.feature.healthdepth.Staleness.sourceLabel(
        when (sourceKind) {
            "CAMS_CAS" -> "cas_cams"
            "KFINTECH_CAS" -> "cas_kfintech"
            "MFCENTRAL_CAS" -> "cas_mfcentral"
            "NSDL_CAS" -> "cas_nsdl"
            "CDSL_CAS" -> "cas_cdsl"
            "ZERODHA_TRADEBOOK" -> "zerodha_tradebook"
            "GENERIC_CSV", "COLUMN_MAPPING", "CHAVANNI_CSV" ->
                "chavanni_csv"
            else -> sourceKind.lowercase()
        },
    )

/** Reconcile result tagged with the inputs it was computed from. */
private data class ReconcileComputeState(
    val key: Any,
    val rows: List<Reconcile.Row>,
    val failed: Boolean,
)

private data class PickerOption(
    val accountId: UUID,
    val instrumentId: UUID,
    val name: String,
    val label: String,
    val searchText: String,
    val soldOut: Boolean,
) {
    val key: String get() = "$instrumentId|$accountId"
}

/**
 * Every (account, instrument) pair that can be reconciled in this
 * scope and bucket: current holdings plus sold-out / closed pairs
 * that still have ledger entries, so an old statement for a holding
 * no longer held can still be checked on its date.
 */
private fun buildPickerOptions(
    data: PortfolioData,
    snapshot: PortfolioSnapshot,
    scope: PanScope,
    bucket: AssetBucket,
): List<PickerOption> {
    val currentRows = snapshot.accountRows.ifEmpty { snapshot.holdings }
    val currentKeys = currentRows
        .map { it.accountId to it.instrumentId }.toSet()
    val pairs = LinkedHashMap<Pair<UUID, UUID>, PickerOption>()
    fun add(
        accountId: UUID,
        instrumentId: UUID,
        name: String,
        accountLabel: String?,
        personName: String?,
    ) {
        val key = accountId to instrumentId
        if (key in pairs) return
        val instrument = data.instrumentsById[instrumentId] ?: return
        if (!bucket.includes(instrument.assetClass, instrument.name)) return
        val soldOut = key !in currentKeys
        val label = listOfNotNull(
            name,
            accountLabel,
            personName,
            if (soldOut) "sold out / closed" else null,
        ).joinToString(" · ")
        pairs[key] = PickerOption(
            accountId = accountId,
            instrumentId = instrumentId,
            name = name,
            label = label,
            searchText = listOfNotNull(
                name, accountLabel, personName, instrument.isin,
                instrument.symbol, if (soldOut) "sold out closed" else null,
            ).joinToString(" "),
            soldOut = soldOut,
        )
    }
    currentRows.forEach { row ->
        add(row.accountId, row.instrumentId, row.name, row.accountLabel, row.personName)
    }
    data.events.forEach { event ->
        val account = data.accountsById[event.meta.accountId] ?: return@forEach
        if (!scope.includes(account.personId)) return@forEach
        val instrument = data.instrumentsById[event.meta.instrumentId]
            ?: return@forEach
        add(
            account.id,
            instrument.id,
            instrument.name,
            account.label,
            data.peopleById[account.personId]?.displayName,
        )
    }
    return pairs.values.sortedWith(
        compareBy<PickerOption> { it.soldOut }
            .thenBy { it.name.lowercase() }
            .thenBy { it.label.lowercase() },
    )
}

@Composable
private fun AddBalanceForm(
    options: List<PickerOption>,
    today: LocalDate,
    /** Returns true when an exact account + date balance was replaced. */
    onAdd: (EnteredBalance) -> Boolean,
) {
    var holdingKey by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var quantityText by remember { mutableStateOf("") }
    var valueText by remember { mutableStateOf("") }
    var dateText by remember { mutableStateOf(today.toString()) }
    var message by remember { mutableStateOf<String?>(null) }

    Column {
        SectionTitle("Add a statement balance")
        Spacer(Modifier.height(HfSpace.Md))
        if (options.isEmpty()) {
            BodyText(
                "Add or import a holding first — there is nothing in " +
                    "this scope and bucket to reconcile against, " +
                    "including sold-out holdings.",
            )
            return@Column
        }
        HfTextField(
            value = query,
            onValueChange = { query = it },
            label = "Search holdings",
            placeholder = "Search holding, account, person or ISIN…",
        )
        Spacer(Modifier.height(HfSpace.Md))
        val matching = options.filter { option ->
            query.isBlank() ||
                option.searchText.contains(query.trim(), ignoreCase = true)
        }
        // Keep the current selection visible even when the search
        // no longer matches it.
        val shown = (
            matching.take(PICKER_PREVIEW) +
                options.filter { it.key == holdingKey }
            ).distinctBy { it.key }
        if (matching.isEmpty()) {
            BodyText("No holdings match this search.")
            Spacer(Modifier.height(HfSpace.Md))
        } else {
            BodyText(
                if (matching.size > shown.size) {
                    "Showing ${shown.size} of ${matching.size} — " +
                        "refine the search. Sold-out holdings are " +
                        "included."
                } else {
                    "${matching.size} " +
                        if (matching.size == 1) "holding" else "holdings" +
                        ", sold-out included."
                },
            )
            Spacer(Modifier.height(HfSpace.Md))
        }
        ChoiceChips(
            label = "Holding",
            options = shown.map { it.key to it.label },
            selected = holdingKey,
            onSelect = { holdingKey = it; message = null },
        )
        Spacer(Modifier.height(HfSpace.Md))
        FormField(
            value = quantityText,
            onValueChange = { quantityText = it; message = null },
            label = "Statement closing quantity",
            keyboardType = KeyboardType.Decimal,
        )
        Spacer(Modifier.height(HfSpace.Md))
        FormField(
            value = dateText,
            onValueChange = { dateText = it; message = null },
            label = "Statement date",
            supportingText = "Format yyyy-MM-dd",
            placeholder = "yyyy-MM-dd",
            errorText = when {
                dateText.isNotBlank() &&
                    parseOptionalDate(dateText) == null ->
                    "Use a real date as yyyy-MM-dd"
                parseOptionalDate(dateText)?.isAfter(today) == true ->
                    "Statement date cannot be in the future"
                else -> null
            },
        )
        Spacer(Modifier.height(HfSpace.Md))
        FormField(
            value = valueText,
            onValueChange = { valueText = it; message = null },
            label = "Statement value (optional)",
            supportingText = "As printed on the statement; left blank " +
                "it stays unknown, never ₹0",
            keyboardType = KeyboardType.Decimal,
        )
        val row = options.firstOrNull { it.key == holdingKey }
        val reported = parseNonNegativeDecimal(quantityText)
        val statementDate = parseOptionalDate(dateText)
        val statementValue = if (valueText.isBlank()) {
            null
        } else {
            parseNonNegativeDecimal(valueText)
        }
        val valueInvalid = valueText.isNotBlank() && statementValue == null
        val dateInFuture = statementDate?.isAfter(today) == true
        Spacer(Modifier.height(HfSpace.Lg))
        PrimaryButton(
            text = "Check against ledger",
            enabled = row != null && reported != null &&
                statementDate != null && !valueInvalid && !dateInFuture,
            onClick = {
                if (row == null || reported == null ||
                    statementDate == null || statementDate.isAfter(today)
                ) {
                    return@PrimaryButton
                }
                val replaced = onAdd(
                    EnteredBalance(
                        balance = Reconcile.StatementBalance(
                            accountId = row.accountId,
                            instrumentId = row.instrumentId,
                            asOf = statementDate,
                            reportedUnits = reported,
                            sourceKind = "entered",
                        ),
                        statementValue = statementValue,
                    ),
                )
                message = if (replaced) {
                    "Replaced the earlier ${row.name} balance as of " +
                        "${statementDate.dateText()} for this account. " +
                        "Other dates stay as their own checks."
                } else {
                    "Added ${row.name} as of " +
                        "${statementDate.dateText()}. Add another " +
                        "balance — another date is its own check — " +
                        "or read the result below."
                }
                quantityText = ""
                valueText = ""
            },
        )
        message?.let {
            Spacer(Modifier.height(HfSpace.Md))
            Text(
                text = it,
                modifier = Modifier.semantics {
                    liveRegion = LiveRegionMode.Polite
                },
                style = HfTextStyles.BodySmall.copy(color = HfColors.Secondary),
            )
        }
    }
}

@Composable
private fun ReconcileRowCard(
    row: Reconcile.Row,
    statementValue: BigDecimal?,
    amountsHidden: Boolean,
    expanded: Boolean,
    onToggle: () -> Unit,
    onInspect: () -> Unit,
    onRemove: () -> Unit,
    provenance: String,
    canRemove: Boolean,
) {
    val statusLabel = when (row.status) {
        Reconcile.Status.MATCH -> "Match"
        Reconcile.Status.MISMATCH -> "Mismatch"
        Reconcile.Status.CANT_COMPARE -> "Can't compare"
    }
    val cantCompare = row.status == Reconcile.Status.CANT_COMPARE
    val diff = row.diffUnits
    val diffText = when {
        // Different statement dates are never added up, so there
        // is no total difference to show.
        cantCompare -> "—"
        amountsHidden -> "•••••"
        diff.signum() == 0 -> "0"
        diff.signum() > 0 -> "+${diff.quantityText()}"
        else -> "−${diff.abs().quantityText()}"
    }
    val accountLine = row.breakdown.joinToString(", ") { it.accountLabel }
    Column {
        Column(
            modifier = Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(HfShape.ControlRadius))
                .clickable(role = Role.Button, onClick = onToggle)
                .semantics(mergeDescendants = true) {
                    contentDescription = listOfNotNull(
                        row.instrumentName,
                        statusLabel,
                        accountLine,
                        "as of ${row.asOf.dateText()}",
                        when {
                            cantCompare ->
                                "statements not all from the same date, " +
                                    "totals not added up"
                            amountsHidden -> "quantities hidden"
                            else ->
                                "statement " +
                                    "${row.reportedUnits.quantityText()} " +
                                    "units, ledger " +
                                    "${row.computedUnits.quantityText()} " +
                                    "units, difference $diffText"
                        },
                    ).joinToString(". ")
                    stateDescription = if (expanded) "Expanded" else "Collapsed"
                }
                .heightIn(min = HfShape.MinTouchTarget)
                .padding(vertical = HfSpace.Md),
        ) {
            Row(verticalAlignment = Alignment.Top) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = row.instrumentName,
                        style = HfTextStyles.CardTitle
                            .copy(color = HfColors.Ivory),
                    )
                    Spacer(Modifier.height(HfSpace.Xs))
                    Text(
                        text = "$accountLine · As of ${row.asOf.dateText()}",
                        style = HfTextStyles.Caption
                            .copy(color = HfColors.MutedSlate),
                    )
                }
                Spacer(Modifier.width(HfSpace.Md))
                Text(
                    text = statusLabel,
                    style = HfTextStyles.BodySmall.copy(
                        color = if (row.status == Reconcile.Status.MATCH) {
                            HfColors.Champagne
                        } else {
                            HfColors.LossRose
                        },
                    ),
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    softWrap = false,
                )
            }
            Spacer(Modifier.height(HfSpace.Sm))
            Text(
                text = if (cantCompare) {
                    "Statements not all from the same date — " +
                        "totals not added up · " +
                        if (expanded) "Hide details" else "Show details"
                } else if (amountsHidden) {
                    "Quantities hidden · " +
                        if (expanded) "Hide details" else "Show details"
                } else {
                    "Statement ${row.reportedUnits.quantityText()} · " +
                        "Ledger ${row.computedUnits.quantityText()} · " +
                        "Difference $diffText · " +
                        if (expanded) "Hide details" else "Show details"
                },
                style = HfTextStyles.BodySmall.copy(color = HfColors.Secondary),
            )
        }
        if (expanded) {
            Column(modifier = Modifier.padding(bottom = HfSpace.Md)) {
                KeyValueRow(
                    label = "Statement units",
                    supporting = if (cantCompare) {
                        "Not all from the same date — not added up; " +
                            "see the per-account breakdown below"
                    } else {
                        null
                    },
                    value = when {
                        cantCompare -> "—"
                        amountsHidden -> "•••••"
                        else -> row.reportedUnits.quantityText()
                    },
                )
                Hairline()
                KeyValueRow(
                    label = "Computed units",
                    supporting = if (cantCompare) {
                        "Not all from the same date — not added up"
                    } else {
                        null
                    },
                    value = when {
                        cantCompare -> "—"
                        amountsHidden -> "•••••"
                        else -> row.computedUnits.quantityText()
                    },
                )
                Hairline()
                KeyValueRow(
                    label = "Difference",
                    supporting = if (cantCompare) {
                        "Cannot be worked out across accounts or dates"
                    } else {
                        "Ledger minus statement"
                    },
                    value = diffText,
                    valueColor = if (cantCompare || diff.signum() == 0) {
                        HfColors.Ivory
                    } else {
                        HfColors.LossRose
                    },
                )
                Hairline()
                KeyValueRow(
                    label = "Statement value",
                    supporting = when {
                        cantCompare ->
                            "Not totalled across accounts or dates"
                        statementValue == null ->
                            "Not stated for every account — " +
                                "unknown, never ₹0"
                        else -> "As printed on the statement"
                    },
                    value = statementValue.moneyText(hidden = amountsHidden),
                )
                Spacer(Modifier.height(HfSpace.Md))
                BodyText(row.note)
                row.corporateActionHint?.let { hint ->
                    Spacer(Modifier.height(HfSpace.Sm))
                    BodyText(hint)
                }
                Spacer(Modifier.height(HfSpace.Md))
                Text(
                    text = "Breakdown by account",
                    modifier = Modifier.semantics { heading() },
                    style = HfTextStyles.CardTitle.copy(color = HfColors.Ivory),
                )
                Spacer(Modifier.height(HfSpace.Sm))
                row.breakdown.forEach { part ->
                    BodyText(
                        if (amountsHidden) {
                            "${part.accountLabel}: quantities hidden" +
                                (part.asOf?.let {
                                    " · as of ${it.dateText()}"
                                } ?: "")
                        } else {
                            "${part.accountLabel}: ledger " +
                                "${part.computedUnits.quantityText()} vs " +
                                "statement " +
                                (part.reportedUnits?.quantityText() ?: "—") +
                                (part.asOf?.let {
                                    " · as of ${it.dateText()}"
                                } ?: "")
                        },
                    )
                    Spacer(Modifier.height(HfSpace.Xs))
                }
                BodyText(provenance)
                Spacer(Modifier.height(HfSpace.Md))
                SecondaryButton(
                    text = "Inspect / fix →",
                    onClick = onInspect,
                )
                if (canRemove) {
                    Spacer(Modifier.height(HfSpace.Sm))
                    SecondaryButton(
                        text = "Remove this date's check",
                        onClick = onRemove,
                    )
                }
            }
        }
        Hairline()
    }
}

/**
 * Entry row for More / Settings. The shell wires [onClick] to the
 * Reconcile route.
 */
@Composable
fun ReconcileEntryRow(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth()
                .heightIn(min = 64.dp)
                .clip(RoundedCornerShape(HfShape.ControlRadius))
                .clickable(role = Role.Button, onClick = onClick)
                .semantics(mergeDescendants = true) {
                    contentDescription = "Reconcile. Check statement " +
                        "closing balances against the ledger"
                }
                .padding(vertical = HfSpace.Md),
            verticalAlignment = Alignment.Top,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Reconcile",
                    style = HfTextStyles.CardTitle.copy(color = HfColors.Ivory),
                )
                Spacer(Modifier.height(HfSpace.Xs))
                Text(
                    text = "Check statement closing balances against " +
                        "the ledger",
                    style = HfTextStyles.Caption
                        .copy(color = HfColors.MutedSlate),
                )
            }
        }
        Hairline()
    }
}
