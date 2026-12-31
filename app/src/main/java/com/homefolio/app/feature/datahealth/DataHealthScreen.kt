package com.homefolio.app.feature.datahealth

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.homefolio.app.ui.components.DoubleArchMark
import com.homefolio.app.ui.components.HfHaptics
import com.homefolio.app.ui.components.AssetBucket
import com.homefolio.app.ui.components.EmptyState
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HeroCard
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.LedgerLoadingState
import com.homefolio.app.ui.components.HfIcon
import com.homefolio.app.ui.components.HfIcons
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.HfSpace
import com.homefolio.app.ui.components.HfTextStyles
import com.homefolio.app.ui.components.hfEntrance
import com.homefolio.app.ui.state.HomefolioStateHolder
import com.homefolio.app.ui.state.dateText
import com.homefolio.app.ui.state.instantText
import com.homefolio.app.ui.state.moneyText
import com.homefolio.app.ui.state.quantityText
import com.homefolio.app.feature.healthdepth.Alerts
import com.homefolio.app.feature.healthdepth.Staleness

/**
 * Data Health centre: every reason a total, gain or tax figure is less
 * than exact, grouped with counts, each row opening the holding (or
 * Settings) where it can be fixed.
 *
 * Unslop direction: one bright moment — the serif count of things to
 * review in the arch-topped hero. Below it, quiet ledger groups:
 * serif group heading with its count, one plain explanation, hairline
 * rows. No badges, no pills, no green; attention is muted rose text,
 * all-clear is champagne. Copy is sentence case and says what is left
 * out of totals, never counting an unknown as ₹0.
 *
 * Navigation is by callback so the shell owns the routes:
 * [onHoldingClick] receives the same "instrumentId|accountId" identity
 * Holdings uses, [onOpenSettings] is for account identifiers, and
 * [onOpenHoldings] is the fallback for entries whose holding has closed.
 */
@Composable
fun DataHealthScreen(
    state: HomefolioStateHolder,
    onBack: () -> Unit,
    onHoldingClick: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenHoldings: () -> Unit = onBack,
    /** Backup settings (Privacy centre / Settings → Sync & Backups). */
    onOpenBackupSettings: (() -> Unit)? = null,
    onImportStatements: (() -> Unit)? = null,
    bucket: AssetBucket = AssetBucket.All,
) {
    val data by state.data.collectAsState()
    val scope by state.scope.collectAsState()
    val amountsHidden by state.amountsHidden.collectAsState()
    val loaded by state.loaded.collectAsState()
    val taxOverrides by state.taxOverrides.collectAsState()
    val importBatches by state.importBatches.collectAsState()
    val privacy by state.privacy.collectAsState()
    val priceRefresh by state.priceRefresh.collectAsState()
    val sourceRows = remember(privacy, priceRefresh.lastResult) {
        sourceHealthRows(
            requestLog = privacy.requestLog,
            consent = privacy.feedConsent,
            lastPassStats = priceRefresh.lastResult?.perSource.orEmpty(),
        )
    }
    var retryKey by remember { mutableStateOf(0) }
    var expandedGroups by remember { mutableStateOf<Set<DataHealthKind>>(emptySet()) }

    // Recompute at IST midnight: remembering by isSample alone
    // kept yesterday's date (and staleness) while the screen
    // stayed open across midnight. Sample stays pinned.
    var istDate by remember {
        mutableStateOf(java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")))
    }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        while (true) {
            val zone = java.time.ZoneId.of("Asia/Kolkata")
            val now = java.time.ZonedDateTime.now(zone)
            val nextMidnight = now.toLocalDate().plusDays(1)
                .atStartOfDay(zone)
            kotlinx.coroutines.delay(
                java.time.Duration.between(now, nextMidnight)
                    .toMillis().coerceAtLeast(1_000),
            )
            istDate = java.time.LocalDate.now(zone)
        }
    }
    val effectiveAsOf = remember(data.isSample, istDate) {
        state.effectiveAsOf(data.isSample)
    }
    val thresholds by state.freshnessThresholds.collectAsState()
    // Settled = user override, or AMFI category settles it.
    // The group and the batch questions share this definition
    // so they never disagree about which funds are confirmed.
    val classifiedMfIds = remember(data, taxOverrides, effectiveAsOf) {
        InstrumentQuestions.settledTaxClassInstrumentIds(
            data, effectiveAsOf, taxOverrides,
        )
    }
    val taxQuestions = remember(data, scope, effectiveAsOf, taxOverrides) {
        InstrumentQuestions.taxClassQuestions(
            data, scope, effectiveAsOf, taxOverrides,
        )
    }
    val kindQuestions = remember(data, scope, effectiveAsOf) {
        InstrumentQuestions.kindQuestions(data, scope, effectiveAsOf)
    }
    // Defensive: a health check must never take the app down. The pure
    // logic tolerates missing rows; if anything still fails, say so
    // plainly instead of crashing or showing a false all-clear.
    val statementFacts = remember(importBatches) {
        statementFactsFrom(importBatches)
    }
    // Tag each report with the inputs it was computed from. While
    // a recompute is in flight produceState keeps the previous
    // report; without the tag it would be shown as current for
    // the new scope/data with no sign it is stale.
    val reportKey = remember(
        data, scope, effectiveAsOf, classifiedMfIds, statementFacts,
        retryKey, thresholds,
    ) { Any() }
    val reportState by produceState<HealthReportState?>(
        null, reportKey,
    ) {
        val result = kotlinx.coroutines.withContext(
            kotlinx.coroutines.Dispatchers.Default,
        ) {
            runCatching {
                DataHealth.compute(
                    data = data,
                    asOf = effectiveAsOf,
                    scope = scope,
                    today = effectiveAsOf,
                    taxClassifiedInstrumentIds = classifiedMfIds,
                    statementFacts = statementFacts,
                    thresholds = thresholds,
                )
            }
        }
        value = HealthReportState(
            key = reportKey,
            report = result.getOrNull(),
            failed = result.isFailure,
        )
    }
    val report = reportState?.report
    val healthFailed =
        reportState?.failed == true && reportState?.key === reportKey
    val reportStale = report != null && reportState?.key !== reportKey

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(HfColors.Background),
    ) {
        // The shell owns scope and bucket controls; its top bar
        // shows scope, not the destination, so the h1 title is
        // the screen's own and stays in loading/empty states too.
        Text(
            text = "Quality",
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
        if (reportStale) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = HfShape.PageMargin,
                        vertical = HfSpace.Md,
                    )
                    .semantics {
                        liveRegion =
                            androidx.compose.ui.semantics.LiveRegionMode.Polite
                    },
            ) {
                Text(
                    text = "Updating — the figures below are from " +
                        "before the last change and may be stale.",
                    style = HfTextStyles.BodySmall
                        .copy(color = HfColors.LossRose),
                )
            }
            Hairline()
        }
        if (bucket != AssetBucket.All) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = HfShape.PageMargin,
                        vertical = HfSpace.Md,
                    ),
            ) {
                Text(
                    text = "Quality checks the whole selected " +
                        "person scope; the ${bucket.label} bucket " +
                        "does not narrow these checks.",
                    style = HfTextStyles.BodySmall
                        .copy(color = HfColors.Secondary),
                )
            }
            Hairline()
        }

        when {
            !loaded -> LedgerLoadingState(
                message = "Loading your ledger",
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )

            report == null && !healthFailed -> LedgerLoadingState(
                message = "Checking your data",
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )

            report == null -> EmptyState(
                title = "Data health could not be checked",
                body = "Your ledger is unchanged. Try again; " +
                    "totals still leave unknown values out.",
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .hfEntrance(),
                actionLabel = "Try again",
                onAction = { retryKey++ },
            )

            // Zero open holdings can still carry items (statement
            // due, people suggestions, oversold closed rows):
            // those must list, not hide behind "no holdings".
            report.holdingsChecked == 0 && report.isAllClear -> EmptyState(
                title = "Nothing to check yet",
                body = "Once holdings are added or a statement is imported, " +
                    "anything missing or stale will be listed here.",
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .hfEntrance(),
                actionLabel = onImportStatements?.let { "Import statements" },
                onAction = onImportStatements,
            )

            report.isAllClear -> LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .hfEntrance(),
                // EmptyState carries its own margin; no double margin.
                contentPadding = PaddingValues(horizontal = HfShape.PageMargin),
            ) {
                item(key = "all-clear") {
                    EmptyState(
                        title = "Nothing to fix",
                        body = "${report.holdingsChecked} holdings " +
                            "checked · ₹0 unknown",
                        art = com.homefolio.app.ui.components.EmptyArt.Arch,
                    )
                }
                item(key = "completeness") {
                    CompletenessCard(
                        report = report,
                        scopeName = state.scopeName(data, scope),
                        amountsHidden = amountsHidden,
                        feedsChecked = sourceRows.size,
                    )
                }
                item(key = "instrument-questions") {
                    InstrumentQuestionsSection(
                        state = state,
                        taxQuestions = taxQuestions,
                        kindQuestions = kindQuestions,
                    )
                }
                item(key = "statement-sources") {
                    StatementSourcesSection(
                        statementFacts, effectiveAsOf, thresholds,
                    )
                }
                item(key = "sources") {
                    PriceSourcesSection(sourceRows)
                }
                item(key = "backup-health") {
                    BackupHealthSection(
                        state = state,
                        today = effectiveAsOf,
                        isSample = report.isSample,
                        onOpenBackupSettings = onOpenBackupSettings,
                    )
                }
                item(key = "depth") {
                    HealthDepthSection(
                        state = state,
                        data = data,
                        scope = scope,
                        today = effectiveAsOf,
                        amountsHidden = amountsHidden,
                    )
                }
                item(key = "footer") {
                    Column(modifier = Modifier.padding(top = HfSpace.SectionGap)) {
                        HealthFooter(isSample = report.isSample)
                    }
                }
            }

            else -> LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(
                    start = HfShape.PageMargin,
                    end = HfShape.PageMargin,
                    // H1 title above already carries the top margin.
                    top = HfSpace.Md,
                    bottom = HfSpace.Xl,
                ),
            ) {
                item(key = "hero") {
                    HeroCard(
                        modifier = Modifier
                            .hfEntrance()
                            .padding(bottom = HfSpace.SectionGap),
                    ) {
                        Text(
                            text = "Things to review · ${state.scopeName(data, scope)}",
                            style = HfTextStyles.BodySmall.copy(color = HfColors.Secondary),
                        )
                        Spacer(Modifier.height(HfSpace.Sm))
                        Text(
                            text = report.totalItems.toString(),
                            modifier = Modifier.semantics {
                                contentDescription =
                                    "${report.totalItems} things to review"
                            },
                            style = HfTextStyles.FigureLarge.copy(
                                color = HfColors.Ivory,
                            ),
                            maxLines = 1,
                            softWrap = false,
                        )
                        Spacer(Modifier.height(HfSpace.Sm))
                        Text(
                            text = buildString {
                                // §13.1 hero: N to fix · ₹ affected.
                                val affected = report.groups
                                    .mapNotNull { it.affectedValue }
                                    .fold(java.math.BigDecimal.ZERO) { a, b -> a + b }
                                append(
                                    "${report.totalItems} to fix · " +
                                        affected.moneyText(
                                            hidden = amountsHidden,
                                        ) +
                                        " affected · " +
                                        "${report.holdingsChecked} " +
                                        "holdings checked",
                                )
                                if (report.incompleteHoldings > 0) {
                                    append(
                                        " · ${report.incompleteHoldings} incomplete",
                                    )
                                }
                                if (report.isSample) append(" · Sample data")
                            },
                            style = HfTextStyles.BodySmall.copy(color = HfColors.Secondary),
                        )
                        Spacer(Modifier.height(HfSpace.Md))
                        Hairline()
                        Spacer(Modifier.height(HfSpace.Sm))
                        // Group counts at a glance, ledger style.
                        report.groups.forEach { group ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = HfSpace.Xs)
                                    .semantics(mergeDescendants = true) {
                                        contentDescription =
                                            "${group.kind.title}: ${group.count}"
                                    },
                            ) {
                                Text(
                                    text = group.kind.title,
                                    modifier = Modifier
                                        .weight(1f)
                                        .alignByBaseline(),
                                    style = HfTextStyles.BodySmall.copy(
                                        color = HfColors.Secondary,
                                    ),
                                )
                                Spacer(Modifier.width(HfSpace.Lg))
                                Text(
                                    text = group.count.toString(),
                                    modifier = Modifier.alignByBaseline(),
                                    style = HfTextStyles.Figure.copy(
                                        color = HfColors.LossRose,
                                    ),
                                    textAlign = TextAlign.End,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }

                item(key = "completeness") {
                    CompletenessCard(
                        report = report,
                        scopeName = state.scopeName(data, scope),
                        amountsHidden = amountsHidden,
                        feedsChecked = sourceRows.size,
                    )
                }
                item(key = "fix-first") {
                    Column(modifier = Modifier.padding(top = HfSpace.SectionGap)) {
                        Text(
                            text = "What to fix first",
                            modifier = Modifier.semantics { heading() },
                            style = HfTextStyles.SectionTitle
                                .copy(color = HfColors.Ivory),
                        )
                        Spacer(Modifier.height(HfSpace.Sm))
                        Text(
                            text = "Ordered by the value affected; " +
                                "groups whose value is not known come last. " +
                                "Tap a row to open the fix.",
                            style = HfTextStyles.BodySmall
                                .copy(color = HfColors.Secondary),
                        )
                    }
                }
                // Web order: affected value descending, unknown last,
                // declaration order breaks ties.
                val orderedGroups = report.groups.sortedWith(
                    compareBy<DataHealthGroup> { it.hasUnknownAffectedValue }
                        .thenComparator { a, b ->
                            val av = a.affectedValue
                            val bv = b.affectedValue
                            when {
                                av == null && bv == null -> 0
                                av == null -> 1
                                bv == null -> -1
                                else -> bv.compareTo(av)
                            }
                        }
                        .thenBy { it.kind.ordinal },
                )
                orderedGroups.forEachIndexed { groupIndex, group ->
                    item(key = "group:${group.kind.name}") {
                        Column(
                            modifier = Modifier
                                .padding(
                                    top = if (groupIndex == 0) {
                                        0.dp
                                    } else {
                                        HfSpace.SectionGap
                                    },
                                ),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .semantics(mergeDescendants = true) {
                                        heading()
                                        contentDescription =
                                            "${group.kind.title}, ${group.count}"
                                    },
                            ) {
                                Text(
                                    text = group.kind.title,
                                    modifier = Modifier
                                        .weight(1f)
                                        .alignByBaseline(),
                                    style = HfTextStyles.SectionTitle.copy(
                                        color = HfColors.Ivory,
                                    ),
                                )
                                Spacer(Modifier.width(HfSpace.Lg))
                                Text(
                                    text = group.count.toString(),
                                    modifier = Modifier.alignByBaseline(),
                                    style = HfTextStyles.Figure.copy(
                                        color = HfColors.LossRose,
                                    ),
                                    textAlign = TextAlign.End,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                            Spacer(Modifier.height(HfSpace.Md))
                            Text(
                                text = group.kind.explanation,
                                style = HfTextStyles.BodySmall.copy(
                                    color = HfColors.Secondary,
                                ),
                            )
                            val affected = group.affectedValue
                            if (affected != null || group.hasUnknownAffectedValue) {
                                Spacer(Modifier.height(HfSpace.Xs))
                                Text(
                                    text = when {
                                        amountsHidden ->
                                            "Affected value hidden"
                                        affected != null &&
                                            group.hasUnknownAffectedValue ->
                                            "At least " +
                                                affected.moneyText() +
                                                " affected; some value " +
                                                "not known"
                                        affected != null ->
                                            affected.moneyText() + " affected"
                                        else -> "Affected value not known"
                                    },
                                    style = HfTextStyles.Caption.copy(
                                        color = HfColors.MutedSlate,
                                    ),
                                )
                            }
                            Spacer(Modifier.height(HfSpace.Md))
                            Hairline()
                        }
                    }
                    val shownItems = if (
                        group.kind in expandedGroups ||
                        group.items.size <= GROUP_PREVIEW
                    ) {
                        group.items
                    } else {
                        group.items.take(GROUP_PREVIEW)
                    }
                    items(shownItems, key = { it.id }) { healthItem ->
                        Column {
                            HealthRow(
                                item = healthItem,
                                amountsHidden = amountsHidden,
                                onClick = {
                                    when (val target = healthItem.target) {
                                        is DataHealthTarget.Holding ->
                                            onHoldingClick(target.holdingId)
                                        DataHealthTarget.AccountSettings ->
                                            onOpenSettings()
                                        DataHealthTarget.HoldingsList ->
                                            onOpenHoldings()
                                    }
                                },
                            )
                            if (healthItem.linkInstrumentId != null) {
                                IsinLinkConfirm(state, healthItem)
                            }
                        }
                    }
                    if (group.items.size > GROUP_PREVIEW) {
                        item(key = "more:${group.kind.name}") {
                            val expanded = group.kind in expandedGroups
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = HfShape.MinTouchTarget)
                                    .clip(
                                        RoundedCornerShape(
                                            HfShape.ControlRadius,
                                        ),
                                    )
                                    .clickable(role = Role.Button) {
                                        expandedGroups = if (expanded) {
                                            expandedGroups - group.kind
                                        } else {
                                            expandedGroups + group.kind
                                        }
                                    }
                                    .semantics(mergeDescendants = true) {
                                        contentDescription = if (expanded) {
                                            "Show fewer " +
                                                group.kind.title
                                        } else {
                                            "Show all ${group.count} " +
                                                group.kind.title
                                        }
                                    }
                                    .padding(vertical = HfSpace.Md),
                            ) {
                                Text(
                                    text = if (expanded) {
                                        "Show fewer"
                                    } else {
                                        "Show ${group.count - GROUP_PREVIEW} more"
                                    },
                                    style = HfTextStyles.BodySmall.copy(
                                        color = HfColors.Champagne,
                                    ),
                                )
                            }
                        }
                    }
                }

                item(key = "instrument-questions") {
                    InstrumentQuestionsSection(
                        state = state,
                        taxQuestions = taxQuestions,
                        kindQuestions = kindQuestions,
                    )
                }
                item(key = "statement-sources") {
                    StatementSourcesSection(
                        statementFacts, effectiveAsOf, thresholds,
                    )
                }
                item(key = "sources") {
                    PriceSourcesSection(sourceRows)
                }
                item(key = "backup-health") {
                    BackupHealthSection(
                        state = state,
                        today = effectiveAsOf,
                        isSample = report.isSample,
                        onOpenBackupSettings = onOpenBackupSettings,
                    )
                }
                item(key = "depth") {
                    HealthDepthSection(
                        state = state,
                        data = data,
                        scope = scope,
                        today = effectiveAsOf,
                        amountsHidden = amountsHidden,
                    )
                }

                item(key = "footer") {
                    Column(
                        modifier = Modifier.padding(top = HfSpace.SectionGap),
                    ) {
                        HealthFooter(isSample = report.isSample)
                    }
                }
            }
        }
    }
}

/**
 * One health item as a ledger row: name and context left, detail below,
 * fix hint in quiet champagne, chevron because the row goes somewhere.
 * Quantities are masked while amounts are hidden, including for
 * TalkBack. Colour is never the only signal — the words carry it.
 */
/**
 * Price sources, one quiet ledger row each: last attempt and
 * outcome from the request log, matched/unmatched from the last
 * refresh this session, blocked sources named as blocked. No
 * green; attention is words, not colour alone.
 */
@Composable
private fun PriceSourcesSection(rows: List<SourceHealthRow>) {
    if (rows.isEmpty()) return
    Column(modifier = Modifier.padding(top = HfSpace.SectionGap)) {
        Text(
            text = "Feeds",
            modifier = Modifier.semantics { heading() },
            style = HfTextStyles.SectionTitle.copy(color = HfColors.Ivory),
        )
        Spacer(Modifier.height(HfSpace.Sm))
        Text(
            text = "The date of the data itself, the latest run and " +
                "any error.",
            style = HfTextStyles.BodySmall.copy(color = HfColors.Secondary),
        )
        Spacer(Modifier.height(HfSpace.Md))
        Hairline()
        rows.forEach { row ->
            val detail = buildString {
                when (row.block) {
                    SourceBlock.NO_CONSENT ->
                        append("Blocked — price feeds not allowed")
                    SourceBlock.SWITCHED_OFF ->
                        append("Off in Privacy centre")
                    null -> Unit
                }
                if (row.lastAttempt != null) {
                    if (isNotEmpty()) append(" · ")
                    append("Last tried ${row.lastAttempt.instantText()}")
                    append(
                        when (row.lastOutcome) {
                            com.homefolio.feeds.RequestOutcome.SUCCESS ->
                                " · succeeded"
                            com.homefolio.feeds.RequestOutcome.HTTP_ERROR ->
                                " · failed" + (row.httpStatus?.let {
                                    " (HTTP $it)"
                                } ?: "")
                            com.homefolio.feeds.RequestOutcome.NETWORK_ERROR ->
                                " · could not be reached"
                            com.homefolio.feeds.RequestOutcome.RATE_LIMITED ->
                                " · rate limited"
                            com.homefolio.feeds.RequestOutcome.BLOCKED_NO_CONSENT ->
                                " · blocked, feeds not allowed"
                            com.homefolio.feeds.RequestOutcome.BLOCKED_SOURCE_DISABLED ->
                                " · blocked, source off"
                            null -> ""
                        },
                    )
                } else if (row.block == null) {
                    append("Not tried yet")
                }
                if (row.matched != null && row.unmatched != null) {
                    if (isNotEmpty()) append(" · ")
                    append("${row.matched} matched")
                    if (row.unmatched > 0) {
                        append(" · ${row.unmatched} unmatched")
                    }
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics(mergeDescendants = true) {
                        contentDescription =
                            "${row.source.displayName}. $detail"
                    }
                    .padding(vertical = HfSpace.Md),
            ) {
                Text(
                    text = row.source.displayName,
                    style = HfTextStyles.CardTitle.copy(
                        color = HfColors.Ivory,
                    ),
                )
                Spacer(Modifier.height(HfSpace.Xs))
                Text(
                    text = detail,
                    style = HfTextStyles.BodySmall.copy(
                        color = if (row.block != null) {
                            HfColors.LossRose
                        } else {
                            HfColors.Secondary
                        },
                    ),
                )
            }
            Hairline()
        }
    }
}

@Composable
private fun HealthRow(
    item: DataHealthItem,
    amountsHidden: Boolean,
    onClick: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val quantityLine = item.quantityAffected?.let { affected ->
        when {
            amountsHidden -> "Quantity hidden"
            item.quantityTotal != null ->
                "${affected.quantityText()} of ${item.quantityTotal.quantityText()} units"
            else -> "${affected.quantityText()} units"
        }
    }
    val dateLine = when {
        item.kind == DataHealthKind.STALE_PRICE && item.priceAsOf != null ->
            "Latest price: ${item.priceAsOf.dateText()}"
        item.kind == DataHealthKind.POSSIBLE_DUPLICATE && item.eventDate != null ->
            "Entry date ${item.eventDate.dateText()}"
        else -> null
    }
    val spoken = listOfNotNull(
        item.title,
        item.context,
        item.detail,
        quantityLine,
        dateLine,
        item.fixHint,
    ).joinToString(". ")

    Column(
        modifier = Modifier
            .fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(HfShape.ControlRadius))
                .clickable(role = Role.Button) {
                    onClick()
                }
                .semantics(mergeDescendants = true) { contentDescription = spoken }
                .padding(vertical = HfSpace.Md),
            verticalAlignment = Alignment.Top,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.title,
                    style = HfTextStyles.CardTitle.copy(color = HfColors.Ivory),
                )
                if (item.context != null) {
                    Spacer(Modifier.height(HfSpace.Xs))
                    Text(
                        text = item.context,
                        style = HfTextStyles.Caption.copy(color = HfColors.MutedSlate),
                    )
                }
                Spacer(Modifier.height(HfSpace.Sm))
                Text(
                    text = item.detail,
                    style = HfTextStyles.BodySmall.copy(color = HfColors.Secondary),
                )
                val supporting = listOfNotNull(quantityLine, dateLine)
                    .joinToString(" · ")
                if (supporting.isNotEmpty()) {
                    Spacer(Modifier.height(HfSpace.Xs))
                    Text(
                        text = supporting,
                        style = HfTextStyles.Caption.copy(color = HfColors.MutedSlate),
                    )
                }
                Spacer(Modifier.height(HfSpace.Md))
                Text(
                    text = item.fixHint,
                    style = HfTextStyles.BodySmall.copy(
                        color = HfColors.Secondary,
                    ),
                )
            }
            Spacer(Modifier.width(HfSpace.Md))
            HfIcon(
                icon = HfIcons.chevronRight,
                contentDescription = null,
                modifier = Modifier.offset(y = (-1).dp),
                tint = HfColors.MutedSlate,
            )
        }
        Hairline()
    }
}

@Composable
private fun HealthFooter(isSample: Boolean) {
    // Xl here plus the caller's 20dp page margin puts the arch mark on
    // the same 40dp edge as the hero text and the group rows.
    Column {
        Row(verticalAlignment = Alignment.Top) {
            DoubleArchMark(modifier = Modifier.size(HfShape.ArchMarkSmall))
            Spacer(Modifier.width(HfSpace.Md))
            Text(
                text = "Unknown values stay out of totals. They are never " +
                    "counted as ₹0." +
                    if (isSample) " This is sample data." else "",
                modifier = Modifier.weight(1f),
                style = HfTextStyles.BodySmall.copy(color = HfColors.MutedSlate),
            )
        }
    }
}

/**
 * Entry row for More / Settings, in the same ledger language as the
 * other rows there. The shell wires [onClick] to the Data health route.
 * Counts come from the pure logic, so the row never promises an
 * all-clear it has not checked.
 */
@Composable
fun DataHealthEntryRow(
    state: HomefolioStateHolder,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val data by state.data.collectAsState()
    val scope by state.scope.collectAsState()
    val taxOverrides by state.taxOverrides.collectAsState()
    val importBatches by state.importBatches.collectAsState()
    // Recompute at IST midnight: remembering by isSample alone
    // kept yesterday's date (and staleness) while the screen
    // stayed open across midnight. Sample stays pinned.
    var istDate by remember {
        mutableStateOf(java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")))
    }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        while (true) {
            val zone = java.time.ZoneId.of("Asia/Kolkata")
            val now = java.time.ZonedDateTime.now(zone)
            val nextMidnight = now.toLocalDate().plusDays(1)
                .atStartOfDay(zone)
            kotlinx.coroutines.delay(
                java.time.Duration.between(now, nextMidnight)
                    .toMillis().coerceAtLeast(1_000),
            )
            istDate = java.time.LocalDate.now(zone)
        }
    }
    val effectiveAsOf = remember(data.isSample, istDate) {
        state.effectiveAsOf(data.isSample)
    }
    val thresholds by state.freshnessThresholds.collectAsState()
    val classifiedMfIds = remember(data, taxOverrides, effectiveAsOf) {
        InstrumentQuestions.settledTaxClassInstrumentIds(
            data, effectiveAsOf, taxOverrides,
        )
    }
    // Same inputs as the screen, statement facts included, or
    // the entry count disagrees with the list it opens.
    val statementFacts = remember(importBatches) {
        statementFactsFrom(importBatches)
    }
    val report = remember(
        data, scope, effectiveAsOf, classifiedMfIds, statementFacts,
        thresholds,
    ) {
        runCatching {
            DataHealth.compute(
                data = data,
                asOf = effectiveAsOf,
                scope = scope,
                today = effectiveAsOf,
                taxClassifiedInstrumentIds = classifiedMfIds,
                statementFacts = statementFacts,
                thresholds = thresholds,
            )
        }.getOrNull()
    }
    DataHealthEntryRow(
        itemCount = report?.totalItems,
        incompleteCount = report?.incompleteHoldings ?: 0,
        onClick = onClick,
        modifier = modifier,
    )
}

/** Count-only form, for shells that already hold a [DataHealthReport].
 *  A null [itemCount] means the check has not run or could not run —
 *  the row says so instead of claiming everything is complete. */
@Composable
fun DataHealthEntryRow(
    itemCount: Int?,
    incompleteCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    val subtitle = when {
        itemCount == null -> "Missing cost, stale prices, duplicates and more"
        itemCount == 0 -> "Nothing needs attention"
        else -> buildString {
            append("$itemCount ${if (itemCount == 1) "thing" else "things"} to review")
            if (incompleteCount > 0) {
                append(
                    " · $incompleteCount incomplete " +
                        if (incompleteCount == 1) "holding" else "holdings",
                )
            }
        }
    }
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .clip(RoundedCornerShape(HfShape.ControlRadius))
                .clickable(role = Role.Button) { onClick() }
                .semantics(mergeDescendants = true) {
                    contentDescription = "Quality. $subtitle"
                }
                .padding(vertical = HfSpace.Md),
            verticalAlignment = Alignment.Top,
        ) {
            HfIcon(
                icon = HfIcons.shield,
                contentDescription = null,
                tint = if ((itemCount ?: 0) > 0) {
                    HfColors.LossRose
                } else {
                    HfColors.Secondary
                },
            )
            Spacer(Modifier.width(HfSpace.Lg))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Quality",
                    style = HfTextStyles.CardTitle.copy(color = HfColors.Ivory),
                )
                Spacer(Modifier.height(HfSpace.Xs))
                Text(
                    text = subtitle,
                    style = HfTextStyles.Caption.copy(color = HfColors.MutedSlate),
                    maxLines = 3,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(HfSpace.Md))
            HfIcon(
                icon = HfIcons.chevronRight,
                contentDescription = null,
                modifier = Modifier.offset(y = (-1).dp),
                tint = HfColors.MutedSlate,
            )
        }
        Hairline()
    }
}


private const val GROUP_PREVIEW = 5

/**
 * Completeness card (web Quality): share of priced value with complete
 * data, complete vs priced value, value-not-known line for unpriced
 * holdings, status line and checked counts. No priced holdings means
 * no percentage — never 0%.
 */
@Composable
private fun CompletenessCard(
    report: DataHealthReport,
    scopeName: String,
    amountsHidden: Boolean,
    feedsChecked: Int,
) {
    Column(modifier = Modifier.padding(top = HfSpace.SectionGap)) {
        Text(
            text = "Completeness · $scopeName",
            modifier = Modifier.semantics { heading() },
            style = HfTextStyles.SectionTitle.copy(color = HfColors.Ivory),
        )
        Spacer(Modifier.height(HfSpace.Md))
        Hairline()
        Column(modifier = Modifier.padding(vertical = HfSpace.Md)) {
            val pct = report.completenessPct
            // The percentage stays visible while amounts are
            // hidden — it is a share, not an amount. The money
            // figures below still mask.
            Text(
                text = if (pct == null) "—" else "$pct%",
                modifier = Modifier.semantics {
                    contentDescription = if (pct == null) {
                        "Completeness percentage not known"
                    } else {
                        "$pct percent of priced value has complete data"
                    }
                },
                style = HfTextStyles.FigureLarge.copy(color = HfColors.Ivory),
                maxLines = 1,
                softWrap = false,
            )
            Spacer(Modifier.height(HfSpace.Sm))
            Text(
                text = if (pct == null) {
                    "No holding has a value yet — there is no " +
                        "completeness percentage."
                } else {
                    "Complete value " +
                        report.completeValue.moneyText(hidden = amountsHidden) +
                        " of priced value " +
                        report.pricedValue.moneyText(hidden = amountsHidden) +
                        ". Complete means known cost and purchase date " +
                        "with a usable price."
                },
                style = HfTextStyles.BodySmall.copy(color = HfColors.Secondary),
            )
            if (report.unpricedHoldings > 0) {
                Spacer(Modifier.height(HfSpace.Xs))
                Text(
                    text = "Value not known for ${report.unpricedHoldings} " +
                        if (report.unpricedHoldings == 1) {
                            "holding without a price; it is left out of " +
                                "both figures, never counted as ₹0."
                        } else {
                            "holdings without a price; they are left out " +
                                "of both figures, never counted as ₹0."
                        },
                    style = HfTextStyles.BodySmall
                        .copy(color = HfColors.LossRose),
                )
            }
            Spacer(Modifier.height(HfSpace.Sm))
            Text(
                text = if (report.isAllClear) {
                    "Everything checked is in order. Everything " +
                        "checked is fine."
                } else {
                    "${report.totalItems} " +
                        if (report.totalItems == 1) {
                            "thing needs attention"
                        } else {
                            "things need attention"
                        } +
                        " — see What to fix first."
                },
                style = HfTextStyles.BodySmall.copy(
                    color = if (report.isAllClear) {
                        HfColors.Champagne
                    } else {
                        HfColors.LossRose
                    },
                ),
            )
            Spacer(Modifier.height(HfSpace.Xs))
            Text(
                text = "${report.holdingsChecked} holdings · " +
                    "${report.accountsChecked} accounts · " +
                    "$feedsChecked feeds · " +
                    "${report.statementSourcesChecked} statement sources checked",
                style = HfTextStyles.Caption.copy(color = HfColors.MutedSlate),
            )
        }
        Hairline()
    }
}

/**
 * Statement sources (web Quality): per source, due status against its
 * renewal limit, last import and next due date. Statement coverage
 * periods are not persisted on this phone, so covers/gap say so
 * plainly instead of inventing intervals from import dates.
 */
@Composable
private fun StatementSourcesSection(
    facts: List<Alerts.StatementFact>,
    today: java.time.LocalDate,
    thresholds: com.homefolio.app.feature.healthdepth.FreshnessThresholds =
        com.homefolio.app.feature.healthdepth.FreshnessThresholds.DEFAULTS,
) {
    Column(modifier = Modifier.padding(top = HfSpace.SectionGap)) {
        Text(
            text = "Statement sources",
            modifier = Modifier.semantics { heading() },
            style = HfTextStyles.SectionTitle.copy(color = HfColors.Ivory),
        )
        Spacer(Modifier.height(HfSpace.Md))
        Hairline()
        if (facts.isEmpty()) {
            Column(modifier = Modifier.padding(vertical = HfSpace.Md)) {
                Text(
                    text = "No statements imported yet.",
                    style = HfTextStyles.BodySmall
                        .copy(color = HfColors.Secondary),
                )
            }
            Hairline()
            return@Column
        }
        facts.sortedBy { Staleness.sourceLabel(it.sourceKind) }
            .forEach { fact ->
                val limit = Staleness.statementLimitDays(
                    fact.sourceKind, thresholds,
                )
                val last = fact.latestImportDate
                val nextDue = if (last != null && limit != null) {
                    last.plusDays(limit.toLong())
                } else {
                    null
                }
                val status = when {
                    limit == null -> "No renewal limit"
                    last == null -> "Due now"
                    nextDue != null && !today.isBefore(nextDue) -> "Due now"
                    else -> "Up to date"
                }
                // Coverage from the periods statements printed
                // (persisted on import rows). No stated period
                // stays unknown; gaps are only claimed between
                // two stated periods.
                val covers = if (fact.coverage.isEmpty()) {
                    "Covers: statement period not recorded on this phone"
                } else {
                    "Covers: " + fact.coverage
                        .sortedBy { it.first }
                        .joinToString(", ") { (start, end) ->
                            "${start.dateText()} – ${end.dateText()}"
                        }
                }
                val gaps = Staleness.coverageGaps(fact.coverage)
                val gapText = when {
                    fact.coverage.isEmpty() ->
                        "Gap before the next statement: cannot be " +
                            "worked out without statement periods"
                    gaps.isEmpty() -> null
                    else -> gaps.joinToString("; ") { gap ->
                        "Gap before the next statement: " +
                            "${gap.start.dateText()} – " +
                            "${gap.end.dateText()} (${gap.days} " +
                            (if (gap.days == 1L) "day" else "days") + ")"
                    }
                }
                val detail = listOfNotNull(
                    status,
                    last?.let { "Last import: ${it.dateText()}" }
                        ?: "Last import: never",
                    covers,
                    gapText,
                    nextDue?.let { "Next due: ${it.dateText()}" },
                    limit?.let { "Renewal limit: $it days" },
                ).joinToString(" · ")
                Column(
                    modifier = Modifier.fillMaxWidth()
                        .semantics(mergeDescendants = true) {
                            contentDescription =
                                "${Staleness.sourceLabel(fact.sourceKind)}. $detail"
                        }
                        .padding(vertical = HfSpace.Md),
                ) {
                    Text(
                        text = Staleness.sourceLabel(fact.sourceKind),
                        style = HfTextStyles.CardTitle
                            .copy(color = HfColors.Ivory),
                    )
                    Spacer(Modifier.height(HfSpace.Xs))
                    Text(
                        text = detail,
                        style = HfTextStyles.BodySmall.copy(
                            color = if (status == "Due now") {
                                HfColors.LossRose
                            } else {
                                HfColors.Secondary
                            },
                        ),
                    )
                }
                Hairline()
            }
    }
}

/**
 * Last good backup (web Quality): scheduled-backup health from its
 * on-device config. Manual encrypted backups are files the user keeps;
 * Homefolio cannot see them after saving, so no last-manual-backup
 * date is claimed.
 */
@Composable
private fun BackupHealthSection(
    state: HomefolioStateHolder,
    today: java.time.LocalDate,
    isSample: Boolean,
    onOpenBackupSettings: (() -> Unit)?,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val store = remember(context) {
        com.homefolio.app.data.backup.ScheduledBackupStore(context)
    }
    val config by store.config.collectAsState(
        initial = com.homefolio.app.data.backup.ScheduledBackupConfig(),
    )
    val lastSuccess = config.lastSuccessDate
    val ageDays = lastSuccess?.let {
        java.time.temporal.ChronoUnit.DAYS.between(it, today)
    }
    Column(modifier = Modifier.padding(top = HfSpace.SectionGap)) {
        Text(
            text = "Last good backup",
            modifier = Modifier.semantics { heading() },
            style = HfTextStyles.SectionTitle.copy(color = HfColors.Ivory),
        )
        Spacer(Modifier.height(HfSpace.Sm))
        Text(
            text = "Encrypted backups include the whole ledger; saved " +
                "statement passwords and price-feed consent are never " +
                "in them, and PANs stay masked. A manual backup file " +
                "cannot be seen after you save it, so only scheduled " +
                "backups have a checkable date here.",
            style = HfTextStyles.BodySmall.copy(color = HfColors.Secondary),
        )
        Spacer(Modifier.height(HfSpace.Md))
        Hairline()
        Column(
            modifier = Modifier.fillMaxWidth()
                .semantics(mergeDescendants = true) {
                    contentDescription = when {
                        isSample -> "Sample data: backup export is off"
                        !config.isConfigured ->
                            "No scheduled backup is set up"
                        lastSuccess == null ->
                            "Scheduled backup is on; no copy has " +
                                "succeeded yet"
                        else -> "Last good scheduled backup " +
                            lastSuccess.dateText()
                    }
                }
                .padding(vertical = HfSpace.Md),
        ) {
            Text(
                text = when {
                    isSample -> "Sample data — backup export is off"
                    !config.isConfigured -> "No scheduled backup set up"
                    lastSuccess == null -> "No copy has succeeded yet"
                    else -> "Last good copy: ${lastSuccess.dateText()}" +
                        (ageDays?.let {
                            if (it <= 1L) "" else " · $it days old"
                        } ?: "")
                },
                style = HfTextStyles.CardTitle.copy(
                    color = if (
                        !isSample &&
                        (!config.isConfigured || lastSuccess == null ||
                            (ageDays ?: 0L) > BACKUP_STALE_DAYS)
                    ) {
                        HfColors.LossRose
                    } else {
                        HfColors.Ivory
                    },
                ),
            )
            Spacer(Modifier.height(HfSpace.Xs))
            Text(
                text = when {
                    isSample ->
                        "A sample backup would restore as a real " +
                            "ledger, so export stays off in sample data."
                    !config.isConfigured ->
                        "Without a backup, losing this phone loses " +
                            "the ledger. Set up a daily encrypted " +
                            "backup to a folder you pick."
                    (ageDays ?: 0L) > BACKUP_STALE_DAYS ->
                        "Old: $ageDays days since the last good copy; " +
                            "scheduled backups run daily, so check " +
                            "the folder is still reachable."
                    else ->
                        "Daily encrypted copies go to the folder you " +
                            "picked; Homefolio uploads nothing itself."
                },
                style = HfTextStyles.BodySmall.copy(color = HfColors.Secondary),
            )
            config.lastStatus?.let { status ->
                Spacer(Modifier.height(HfSpace.Xs))
                Text(
                    text = "Last backup run: $status",
                    style = HfTextStyles.Caption
                        .copy(color = HfColors.MutedSlate),
                )
            }
            if (onOpenBackupSettings != null) {
                Spacer(Modifier.height(HfSpace.Md))
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .heightIn(min = HfShape.MinTouchTarget)
                        .clip(RoundedCornerShape(HfShape.ControlRadius))
                        .clickable(role = Role.Button) {
                            onOpenBackupSettings()
                        }
                        .semantics(mergeDescendants = true) {
                            contentDescription = "Open backup settings"
                        }
                        .padding(vertical = HfSpace.Md),
                ) {
                    Text(
                        text = "Open backup settings",
                        style = HfTextStyles.BodySmall
                            .copy(color = HfColors.Champagne),
                    )
                }
            }
        }
        Hairline()
    }
}

private const val BACKUP_STALE_DAYS = 3L


/** A computed report plus the input tag it belongs to (stale check). */
private data class HealthReportState(
    val key: Any,
    val report: DataHealthReport?,
    val failed: Boolean,
)
