package com.homefolio.app.feature.importreview

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.homefolio.app.data.importing.StatementIdentityResolver
import com.homefolio.app.ui.components.ArchMark
import com.homefolio.app.ui.components.BackHeader
import com.homefolio.app.ui.components.EmptyState
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.hfEntrance
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfFigureStyles
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.HfType
import com.homefolio.app.ui.components.PrimaryButton
import com.homefolio.app.ui.components.SecondaryButton
import com.homefolio.app.ui.components.SectionCard
import com.homefolio.app.ui.components.SectionTitle
import com.homefolio.app.ui.state.HomefolioStateHolder
import com.homefolio.app.ui.state.ImportPhase
import com.homefolio.app.ui.state.dateText
import com.homefolio.app.ui.state.moneyText
import com.homefolio.app.ui.state.quantityText
import com.homefolio.ingest.Classification
import com.homefolio.ingest.ClassifiedTransaction

/**
 * Import review, wired to the real ingest pipeline + import repository
 * against sample state: counts come from classification, commit appends
 * New rows to the ledger (Summary/Holdings totals move), undo appends
 * reversals. Decisions (keep one/both, assign holder) live in the state
 * holder, so they survive navigation.
 *
 * Unslop direction: one bright moment — the review summary figure in a
 * single ledger card. New / duplicate / conflict read as quiet status
 * text on hairline rows, never as glowing pills or equal count cards.
 */
@Composable
fun ImportReviewScreen(
    state: HomefolioStateHolder,
    onBack: () -> Unit,
) {
    val importState by state.importState.collectAsState()
    val amountsHidden by state.amountsHidden.collectAsState()
    val haptics = LocalHapticFeedback.current
    if (importState.preview == null && importState.phase == ImportPhase.IDLE) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(HfColors.Background),
        ) {
            BackHeader(title = "Review import", onBack = onBack)
            Hairline()
            EmptyState(
                title = "Nothing to review yet",
                body = importState.message
                    ?: "Choose a statement from the Inbox to review it here.",
                modifier = Modifier
                    .fillMaxSize()
                    .hfEntrance()
                    .padding(top = 24.dp),
                actionLabel = "Back to Inbox",
                onAction = onBack,
            )
        }
        return
    }
    val preview = importState.preview
        ?: com.homefolio.ingest.ImportPreview(source = com.homefolio.ingest.SourceKind.UNKNOWN)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(HfColors.Background),
    ) {
        BackHeader(title = "Review import", onBack = onBack, trailingText = "Step 2 of 2")
        Hairline()

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .hfEntrance()
                .padding(horizontal = HfShape.PageMargin, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            when (importState.phase) {
                ImportPhase.COMMITTED -> {
                    val result = importState.commitResult
                    val inserted = result?.inserted ?: 0
                    SectionCard {
                        ArchMark(modifier = Modifier.size(36.dp))
                        Spacer(Modifier.height(16.dp))
                        Text(
                            text = "Import committed",
                            color = HfColors.Ivory,
                            fontFamily = HfType.Display,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 24.sp,
                            lineHeight = 28.sp,
                        )
                        Spacer(Modifier.height(16.dp))
                        Row(
                            modifier = Modifier.semantics(mergeDescendants = true) {
                                contentDescription =
                                    "$inserted transactions added to your ledger"
                            },
                            verticalAlignment = Alignment.Bottom,
                        ) {
                            Text(
                                text = "$inserted",
                                style = HfFigureStyles.Serif.copy(
                                    color = HfColors.Champagne,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 36.sp,
                                    lineHeight = 40.sp,
                                ),
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = "transactions added\nto your ledger",
                                color = HfColors.Secondary,
                                fontFamily = HfType.Body,
                                fontSize = 14.sp,
                                lineHeight = 20.sp,
                            )
                        }
                        Spacer(Modifier.height(16.dp))
                        Hairline()
                        Spacer(Modifier.height(16.dp))
                        Text(
                            text = buildString {
                                if (result != null) {
                                    append(
                                        "${result.duplicatesSkipped} duplicates and " +
                                            "${result.conflictsSkipped} conflicts " +
                                            "were skipped. ",
                                    )
                                }
                                append(
                                    "Summary and Holdings already include " +
                                        "the new rows, on this phone only.",
                                )
                            },
                            color = HfColors.Secondary,
                            fontFamily = HfType.Body,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                        )
                        if (importState.message != null) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = importState.message!!,
                                color = HfColors.MutedSlate,
                                fontFamily = HfType.Body,
                                fontSize = 14.sp,
                                lineHeight = 20.sp,
                            )
                        }
                    }
                    PrimaryButton(text = "Done", onClick = onBack)
                    SecondaryButton(
                        text = if (importState.busy) "Undoing…" else "Undo this import",
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            state.undoImport()
                        },
                        enabled = !importState.busy,
                    )
                    return@Column
                }

                ImportPhase.UNDONE -> {
                    SectionCard {
                        ArchMark(modifier = Modifier.size(36.dp))
                        Spacer(Modifier.height(16.dp))
                        Text(
                            text = "Import undone",
                            color = HfColors.Ivory,
                            fontFamily = HfType.Display,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 24.sp,
                            lineHeight = 28.sp,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = importState.message
                                ?: "Your ledger is back to how it was before this import.",
                            color = HfColors.Secondary,
                            fontFamily = HfType.Body,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                        )
                    }
                    PrimaryButton(
                        text = "Import another statement",
                        onClick = { state.resetImport(); onBack() },
                    )
                    SecondaryButton(text = "Done", onClick = onBack)
                    return@Column
                }

                ImportPhase.PREVIEW, ImportPhase.IDLE -> Unit
            }

            // Source + review summary: the one bright moment.
            SectionCard {
                Text(
                    text = StatementIdentityResolver.sourceLabel(preview.source) +
                        " · Statement",
                    color = HfColors.Ivory,
                    fontFamily = HfType.Body,
                    fontWeight = FontWeight.Medium,
                    fontSize = 16.sp,
                    lineHeight = 20.sp,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = preview.fileName ?: "statement.pdf",
                    color = HfColors.Secondary,
                    fontFamily = HfType.Mono,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = buildString {
                        append("Read on this phone")
                        if (preview.periodStart != null || preview.periodEnd != null) {
                            append(" · ${preview.periodStart.dateText()} to ")
                            append(preview.periodEnd.dateText())
                        }
                        append(" · ${preview.transactions.size} transactions")
                        if (preview.holdings.isNotEmpty()) {
                            append(" · ${preview.holdings.size} holdings")
                        }
                        if (preview.skippedRows > 0) {
                            append(" · ${preview.skippedRows} rows skipped")
                        }
                    },
                    style = HfFigureStyles.Sans.copy(
                        color = HfColors.MutedSlate,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                    ),
                )
                Spacer(Modifier.height(16.dp))
                Hairline()
                Spacer(Modifier.height(4.dp))
                Hairline()
                Spacer(Modifier.height(16.dp))
                Row(
                    modifier = Modifier.semantics(mergeDescendants = true) {
                        contentDescription =
                            "${preview.newCount} new transactions will be added"
                    },
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "New, will be added",
                            color = HfColors.MutedSlate,
                            fontFamily = HfType.Body,
                            fontSize = 14.sp,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "${preview.newCount}",
                            style = HfFigureStyles.Serif.copy(
                                color = HfColors.Champagne,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 36.sp,
                                lineHeight = 40.sp,
                            ),
                        )
                    }
                    ArchMark(modifier = Modifier.size(36.dp))
                }
                Spacer(Modifier.height(16.dp))
                Hairline()
                SummaryRow(
                    label = "Duplicate",
                    note = "Already in your ledger, skipped",
                    count = preview.duplicateCount,
                    countColor = HfColors.Secondary,
                )
                Hairline()
                SummaryRow(
                    label = "Conflict",
                    note = if (preview.conflictCount > 0) {
                        "Needs your decision below"
                    } else {
                        "Nothing needs a decision"
                    },
                    count = preview.conflictCount,
                    countColor = if (preview.conflictCount > 0) {
                        HfColors.LossRose
                    } else {
                        HfColors.Secondary
                    },
                )
            }

            SectionTitle("Accounts")
            SectionCard(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 4.dp)) {
                val byHolder = (preview.transactions.map { it.transaction.panMasked } +
                    preview.holdings.map { it.panMasked })
                    .groupingBy { it }.eachCount()
                if (byHolder.isEmpty()) {
                    Text(
                        text = "No holder identified on this statement.",
                        modifier = Modifier.padding(vertical = 16.dp),
                        color = HfColors.Secondary,
                        fontFamily = HfType.Body,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                    )
                }
                byHolder.entries.forEachIndexed { index, (masked, count) ->
                    if (index > 0) Hairline()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 16.dp)
                            .semantics {
                                contentDescription = "Holder, PAN ending " +
                                    "${masked?.filter { it.isDigit() }?.takeLast(4) ?: "unknown"}, $count rows"
                            },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = buildAnnotatedString {
                                append(
                                    if (masked == null) {
                                        "Holder not identified"
                                    } else {
                                        "Holder "
                                    },
                                )
                                if (masked != null) {
                                    withStyle(
                                        SpanStyle(
                                            fontFamily = HfType.Mono,
                                            fontSize = 12.sp,
                                        ),
                                    ) {
                                        append(masked)
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f),
                            color = HfColors.Ivory,
                            fontFamily = HfType.Body,
                            fontWeight = FontWeight.Medium,
                            fontSize = 16.sp,
                            lineHeight = 20.sp,
                        )
                        Spacer(Modifier.width(16.dp))
                        Text(
                            text = "$count rows",
                            style = HfFigureStyles.Sans.copy(
                                color = HfColors.Secondary,
                                fontSize = 14.sp,
                                lineHeight = 20.sp,
                            ),
                            textAlign = TextAlign.End,
                        )
                    }
                }
            }

            if (preview.warnings.isNotEmpty()) {
                SectionTitle("Please check")
                SectionCard(
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 4.dp),
                ) {
                    preview.warnings.distinct().take(6)
                        .forEachIndexed { index, warning ->
                            if (index > 0) Hairline()
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 16.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                AlertIcon()
                                Spacer(Modifier.width(12.dp))
                                Text(
                                    text = warning,
                                    modifier = Modifier.weight(1f),
                                    color = HfColors.Secondary,
                                    fontFamily = HfType.Body,
                                    fontSize = 14.sp,
                                    lineHeight = 20.sp,
                                )
                            }
                        }
                }
            }

            if (preview.holdings.isNotEmpty()) {
                SectionTitle("Holdings on this statement")
                SectionCard(
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 4.dp),
                ) {
                    preview.holdings.forEachIndexed { index, holding ->
                        if (index > 0) Hairline()
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 16.dp),
                        ) {
                            Row(verticalAlignment = Alignment.Top) {
                                Text(
                                    text = holding.instrument.name
                                        ?: holding.instrument.symbol
                                        ?: holding.instrument.isin
                                        ?: "Unknown instrument",
                                    modifier = Modifier.weight(1f),
                                    color = HfColors.Ivory,
                                    fontFamily = HfType.Body,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 16.sp,
                                    lineHeight = 20.sp,
                                )
                                Spacer(Modifier.width(16.dp))
                                Text(
                                    text = holding.currentValue
                                        .moneyText(hidden = amountsHidden),
                                    style = HfFigureStyles.Serif.copy(
                                        color = HfColors.Ivory,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 16.sp,
                                        lineHeight = 20.sp,
                                    ),
                                    textAlign = TextAlign.End,
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = buildString {
                                    holding.quantity?.let {
                                        append("${it.quantityText()} units")
                                    }
                                    holding.panMasked?.let {
                                        if (isNotEmpty()) append(" · ")
                                        append(it)
                                    }
                                    val hasTransactions = preview.transactions.any {
                                        it.transaction.instrument.identityKey() ==
                                            holding.instrument.identityKey()
                                    }
                                    if (isNotEmpty()) append(" · ")
                                    append(
                                        if (hasTransactions) {
                                            "Covered by transactions above"
                                        } else {
                                            "Will be added as an opening holding"
                                        },
                                    )
                                },
                                style = HfFigureStyles.Sans.copy(
                                    color = HfColors.MutedSlate,
                                    fontSize = 14.sp,
                                    lineHeight = 20.sp,
                                ),
                            )
                        }
                    }
                }
            }

            if (preview.transactions.isNotEmpty()) {
                SectionTitle("Transactions")
                SectionCard(
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 4.dp),
                ) {
                    preview.transactions.forEachIndexed { index, row ->
                        if (index > 0) Hairline()
                        TransactionRow(row = row, amountsHidden = amountsHidden)
                    }
                }
            }

            if (preview.conflictCount > 0) {
                SectionTitle("Needs your decision")
                SectionCard {
                    Text(
                        text = "These rows look like transactions already in " +
                            "your ledger, but some details differ",
                        color = HfColors.Ivory,
                        fontFamily = HfType.Body,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                    )
                    val reason = preview.transactions
                        .firstOrNull { it.classification is Classification.Conflict }
                        ?.let { (it.classification as Classification.Conflict).reason }
                    if (!reason.isNullOrEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = reason,
                            color = HfColors.MutedSlate,
                            fontFamily = HfType.Body,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                    DecisionToggle(
                        keepOne = importState.keepOne,
                        onSelect = { keep ->
                            haptics.performHapticFeedback(
                                HapticFeedbackType.LongPress,
                            )
                            state.setKeepOne(keep)
                        },
                    )
                    if (importState.keepOne != null) {
                        Spacer(Modifier.height(12.dp))
                        Row(verticalAlignment = Alignment.Top) {
                            CheckIcon()
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = if (importState.keepOne == true) {
                                    "Decision saved: each transaction will " +
                                        "be counted once."
                                } else {
                                    "Decision saved: both versions will be kept."
                                },
                                modifier = Modifier.weight(1f),
                                color = HfColors.Secondary,
                                fontFamily = HfType.Body,
                                fontSize = 14.sp,
                                lineHeight = 20.sp,
                            )
                        }
                    }
                }
            }

            if (importState.message != null) {
                Text(
                    text = importState.message!!,
                    color = HfColors.LossRose,
                    fontFamily = HfType.Body,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                )
            }
        }

        if (importState.phase == ImportPhase.PREVIEW) {
            Hairline()
            Spacer(Modifier.height(4.dp))
            Hairline()
            Column(
                modifier = Modifier.padding(
                    horizontal = HfShape.PageMargin,
                    vertical = 16.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Nothing is added until you commit. " +
                        "You can undo this import later.",
                    modifier = Modifier.fillMaxWidth(),
                    color = HfColors.MutedSlate,
                    fontFamily = HfType.Body,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    textAlign = TextAlign.Center,
                )
                PrimaryButton(
                    text = if (importState.busy) {
                        "Committing…"
                    } else {
                        "Commit ${importState.commitCount} transactions"
                    },
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        state.commitImport()
                    },
                    enabled = !importState.busy && importState.commitCount > 0,
                )
                SecondaryButton(
                    text = "Cancel import",
                    onClick = {
                        state.cancelImport()
                        onBack()
                    },
                    enabled = !importState.busy,
                )
            }
        }
    }
}

/** Duplicate / conflict counts as ledger rows under the summary figure. */
@Composable
private fun SummaryRow(
    label: String,
    note: String,
    count: Int,
    countColor: Color,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 16.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = "$count $label transactions. $note"
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                color = HfColors.Ivory,
                fontFamily = HfType.Body,
                fontWeight = FontWeight.Medium,
                fontSize = 16.sp,
                lineHeight = 20.sp,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = note,
                color = HfColors.MutedSlate,
                fontFamily = HfType.Body,
                fontSize = 14.sp,
                lineHeight = 20.sp,
            )
        }
        Spacer(Modifier.width(16.dp))
        Text(
            text = "$count",
            style = HfFigureStyles.Serif.copy(
                color = countColor,
                fontWeight = FontWeight.SemiBold,
                fontSize = 20.sp,
                lineHeight = 24.sp,
            ),
            textAlign = TextAlign.End,
        )
    }
}

/**
 * Keep-one / keep-both as one segmented decision control. Selection is
 * the champagne fill; both options stay 56dp tall for large text.
 */
@Composable
private fun DecisionToggle(
    keepOne: Boolean?,
    onSelect: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, HfColors.Hairline, RoundedCornerShape(12.dp))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        DecisionOption(
            label = "Keep one",
            selected = keepOne == true,
            onSelect = { onSelect(true) },
            modifier = Modifier.weight(1f),
        )
        DecisionOption(
            label = "Keep both",
            selected = keepOne == false,
            onSelect = { onSelect(false) },
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun DecisionOption(
    label: String,
    selected: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) HfColors.Champagne else Color.Transparent)
            .selectable(selected = selected, role = Role.RadioButton) { onSelect() }
            .semantics { contentDescription = label }
            .padding(horizontal = 12.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (selected) HfColors.OnChampagne else HfColors.Secondary,
            fontFamily = HfType.Body,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            fontSize = 16.sp,
            lineHeight = 20.sp,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * One classified transaction. Status leads the meta line as quiet
 * coloured text — new champagne, duplicate muted, conflict rose.
 */
@Composable
private fun TransactionRow(row: ClassifiedTransaction, amountsHidden: Boolean) {
    val tx = row.transaction
    val status = when (row.classification) {
        Classification.New -> "New"
        is Classification.Duplicate -> "Duplicate — skipped"
        is Classification.Conflict -> "Conflict — needs decision"
    }
    val statusColor = when (row.classification) {
        Classification.New -> HfColors.Champagne
        is Classification.Duplicate -> HfColors.MutedSlate
        is Classification.Conflict -> HfColors.LossRose
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 16.dp)
            .semantics {
                contentDescription = buildString {
                    append("${tx.instrument.name ?: "Transaction"}, $status, ")
                    append("${tx.tradeDate.dateText()}, ")
                    append(
                        if (amountsHidden) {
                            "amount hidden"
                        } else {
                            tx.amount.moneyText()
                        },
                    )
                }
            },
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Text(
                text = tx.instrument.name ?: "Unknown instrument",
                modifier = Modifier.weight(1f),
                color = HfColors.Ivory,
                fontFamily = HfType.Body,
                fontWeight = FontWeight.Medium,
                fontSize = 16.sp,
                lineHeight = 20.sp,
            )
            Spacer(Modifier.width(16.dp))
            Text(
                text = tx.amount.moneyText(hidden = amountsHidden),
                style = HfFigureStyles.Serif.copy(
                    color = HfColors.Ivory,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp,
                    lineHeight = 20.sp,
                ),
                textAlign = TextAlign.End,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = buildAnnotatedString {
                withStyle(
                    SpanStyle(color = statusColor, fontWeight = FontWeight.Medium),
                ) {
                    append(status)
                }
                append(" · ${tx.tradeDate.dateText()}")
                tx.quantity?.let { append(" · ${it.quantityText()} units") }
                if (tx.panMasked != null) {
                    append(" · ")
                    withStyle(
                        SpanStyle(fontFamily = HfType.Mono, fontSize = 12.sp),
                    ) {
                        append(tx.panMasked)
                    }
                }
            },
            style = HfFigureStyles.Sans.copy(
                color = HfColors.MutedSlate,
                fontSize = 14.sp,
                lineHeight = 20.sp,
            ),
        )
    }
}


/** Thin-line alert mark, 20dp at 1.5dp stroke, drawn locally. */
@Composable
private fun AlertIcon() {
    Canvas(modifier = Modifier.size(20.dp)) {
        val stroke = 1.5.dp.toPx()
        val path = androidx.compose.ui.graphics.Path().apply {
            moveTo(size.width / 2f, stroke)
            lineTo(size.width - stroke, size.height - stroke)
            lineTo(stroke, size.height - stroke)
            close()
        }
        drawPath(
            path,
            color = HfColors.LossRose,
            style = Stroke(width = stroke, cap = StrokeCap.Round),
        )
        drawLine(
            color = HfColors.LossRose,
            start = Offset(size.width / 2f, size.height * 0.42f),
            end = Offset(size.width / 2f, size.height * 0.66f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawCircle(
            color = HfColors.LossRose,
            radius = stroke * 0.7f,
            center = Offset(size.width / 2f, size.height * 0.80f),
        )
    }
}

/** Thin-line check, same size and stroke as [AlertIcon]. */
@Composable
private fun CheckIcon() {
    Canvas(modifier = Modifier.size(20.dp)) {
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
            end = Offset(size.width * 0.86f, size.height * 0.24f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}
