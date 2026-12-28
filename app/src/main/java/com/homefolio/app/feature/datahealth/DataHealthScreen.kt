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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.homefolio.app.ui.components.DoubleArchMark
import com.homefolio.app.ui.components.HfHaptics
import com.homefolio.app.ui.components.BackHeader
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
import com.homefolio.app.ui.components.ScopeChips
import com.homefolio.app.ui.components.hfEntrance
import com.homefolio.app.ui.state.HomefolioStateHolder
import com.homefolio.app.ui.state.dateText
import com.homefolio.app.ui.state.quantityText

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
) {
    val data by state.data.collectAsState()
    val scope by state.scope.collectAsState()
    val scopeId by state.scopeId.collectAsState()
    val amountsHidden by state.amountsHidden.collectAsState()
    val loaded by state.loaded.collectAsState()
    val taxOverrides by state.taxOverrides.collectAsState()
    val importBatches by state.importBatches.collectAsState()
    var retryKey by remember { mutableStateOf(0) }

    val effectiveAsOf = remember(data.isSample) { state.effectiveAsOf(data.isSample) }
    val classifiedMfIds = remember(data.instruments, taxOverrides) {
        data.instruments
            .filter { inst ->
                taxOverrides[com.homefolio.app.data.mapper.TaxOverride.keyFor(inst)]
                    ?.taxAssetClass != null
            }
            .map { it.id }
            .toSet()
    }
    // Defensive: a health check must never take the app down. The pure
    // logic tolerates missing rows; if anything still fails, say so
    // plainly instead of crashing or showing a false all-clear.
    val statementFacts = remember(importBatches) {
        statementFactsFrom(importBatches)
    }
    var healthFailed by remember { mutableStateOf(false) }
    val reportState by produceState<DataHealthReport?>(
        null, data, scope, effectiveAsOf, classifiedMfIds, statementFacts, retryKey,
    ) {
        value = kotlinx.coroutines.withContext(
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
                )
            }.onFailure { healthFailed = true }
                .onSuccess { healthFailed = false }
                .getOrNull()
        }
    }
    val report = reportState

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(HfColors.Background),
    ) {
        BackHeader(
            title = "Data health",
            onBack = onBack,
            subtitle = "What is missing, stale or unconfirmed",
        )
        Hairline()
        ScopeChips(
            options = state.scopeOptions(data),
            selectedId = scopeId,
            onSelect = { state.selectScopeId(it) },
            modifier = Modifier.padding(vertical = HfSpace.Md),
        )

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

            report.holdingsChecked == 0 -> EmptyState(
                title = "No holdings yet",
                body = "Once holdings are added or a statement is imported, " +
                    "anything missing or stale will be listed here.",
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .hfEntrance(),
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
                        title = "Nothing needs attention",
                        body = "Every holding shown has a purchase date, " +
                            "cost and a current price, and no duplicates or " +
                            "missing identifiers were found.",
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
                    horizontal = HfShape.PageMargin,
                    vertical = HfSpace.Xl,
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
                                append(
                                    "Across ${report.holdingsAffected} of " +
                                        "${report.holdingsChecked} holdings",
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

                report.groups.forEachIndexed { groupIndex, group ->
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
                            Spacer(Modifier.height(HfSpace.Md))
                            Hairline()
                        }
                    }
                    items(group.items, key = { it.id }) { healthItem ->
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
                    }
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
    val effectiveAsOf = remember(data.isSample) { state.effectiveAsOf(data.isSample) }
    val classifiedMfIds = remember(data.instruments, taxOverrides) {
        data.instruments
            .filter { inst ->
                taxOverrides[com.homefolio.app.data.mapper.TaxOverride.keyFor(inst)]
                    ?.taxAssetClass != null
            }
            .map { it.id }
            .toSet()
    }
    val report = remember(data, scope, effectiveAsOf, classifiedMfIds) {
        runCatching {
            DataHealth.compute(
                data = data,
                asOf = effectiveAsOf,
                scope = scope,
                today = effectiveAsOf,
                taxClassifiedInstrumentIds = classifiedMfIds,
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
                    contentDescription = "Data health. $subtitle"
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
                    text = "Data health",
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
