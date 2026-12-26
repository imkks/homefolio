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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.homefolio.app.data.importing.NeedsReviewEdit
import com.homefolio.app.data.importing.NeedsReviewRow
import com.homefolio.app.data.importing.ReconciliationStatus
import com.homefolio.app.data.importing.ReconciliationSummary
import com.homefolio.app.data.importing.RowConflictChoice
import com.homefolio.app.data.importing.StatementIdentityResolver
import com.homefolio.app.data.importing.validateNeedsReviewEdit
import com.homefolio.app.ui.components.ArchMark
import com.homefolio.app.ui.components.BackHeader
import com.homefolio.app.ui.components.EmptyState
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HomefolioSwitch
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
import com.homefolio.app.ui.state.signedMoneyText
import com.homefolio.ingest.Classification
import com.homefolio.ingest.ClassifiedTransaction
import com.homefolio.ingest.ExistingTransaction

/**
 * Import review, wired to the real ingest pipeline + import repository:
 * counts come from classification, each conflict row carries its own
 * keep-existing / keep-both / replace decision, needs-review rows are
 * editable (date, quantity, amount) with an include toggle, and the
 * committed screen reconciles the statement closing total against the
 * ledger. Decisions live in the state holder, so they survive
 * navigation. Commit stays blocked while an included needs-review row
 * cannot be added, so no row is silently dropped.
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
                        if (result != null &&
                            (result.conflictsKeptBoth > 0 ||
                                result.conflictsReplaced > 0 ||
                                result.excludedCount > 0)
                        ) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = listOfNotNull(
                                    result.conflictsKeptBoth.takeIf { it > 0 }
                                        ?.let { "$it conflicts kept both versions" },
                                    result.conflictsReplaced.takeIf { it > 0 }
                                        ?.let { "$it existing rows replaced" },
                                    result.excludedCount.takeIf { it > 0 }
                                        ?.let { "$it rows excluded by you" },
                                ).joinToString(". ") + ".",
                                color = HfColors.MutedSlate,
                                fontFamily = HfType.Body,
                                fontSize = 14.sp,
                                lineHeight = 20.sp,
                            )
                        }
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
                    result?.reconciliation?.let { reconciliation ->
                        ReconciliationCard(
                            reconciliation = reconciliation,
                            amountsHidden = amountsHidden,
                        )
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
                            "${importState.commitCount} transactions will be added"
                    },
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Will be added",
                            color = HfColors.MutedSlate,
                            fontFamily = HfType.Body,
                            fontSize = 14.sp,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "${importState.commitCount}",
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
                if (importState.needsReview.isNotEmpty()) {
                    Hairline()
                    SummaryRow(
                        label = "Needs review",
                        note = "Fix or exclude these rows below",
                        count = importState.needsReview.size,
                        countColor = HfColors.LossRose,
                    )
                }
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

            if (preview.conflictCount > 0) {
                SectionTitle("Needs your decision")
                Text(
                    text = "These rows look like transactions already in " +
                        "your ledger, but some details differ. Decide " +
                        "each row on its own. A row you do not decide " +
                        "keeps the existing ledger row.",
                    color = HfColors.Secondary,
                    fontFamily = HfType.Body,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                )
                if (preview.conflictCount > 1) {
                    Column {
                        Text(
                            text = "Apply to all",
                            color = HfColors.MutedSlate,
                            fontFamily = HfType.Body,
                            fontSize = 14.sp,
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ApplyAllOption("Keep existing") {
                                haptics.performHapticFeedback(
                                    HapticFeedbackType.LongPress,
                                )
                                state.applyConflictChoiceToAll(
                                    RowConflictChoice.KEEP_EXISTING,
                                )
                            }
                            ApplyAllOption("Keep both") {
                                haptics.performHapticFeedback(
                                    HapticFeedbackType.LongPress,
                                )
                                state.applyConflictChoiceToAll(
                                    RowConflictChoice.KEEP_BOTH,
                                )
                            }
                            ApplyAllOption("Replace") {
                                haptics.performHapticFeedback(
                                    HapticFeedbackType.LongPress,
                                )
                                state.applyConflictChoiceToAll(
                                    RowConflictChoice.REPLACE_EXISTING,
                                )
                            }
                        }
                    }
                }
                preview.transactions
                    .filter { it.classification is Classification.Conflict }
                    .forEach { row ->
                        ConflictRowCard(
                            row = row,
                            existing = importState.conflictExisting[row.index],
                            choice = importState.conflictChoices[row.index],
                            amountsHidden = amountsHidden,
                            onChoice = { choice ->
                                haptics.performHapticFeedback(
                                    HapticFeedbackType.LongPress,
                                )
                                state.setConflictChoice(row.index, choice)
                            },
                        )
                    }
            }

            if (importState.needsReview.isNotEmpty()) {
                SectionTitle("Needs review")
                Text(
                    text = "These rows could not be read completely. " +
                        "Fix the date, quantity or amount and keep the " +
                        "row included, or exclude it. Nothing here is " +
                        "added until you commit.",
                    color = HfColors.Secondary,
                    fontFamily = HfType.Body,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                )
                if (importState.needsReview.size > 1) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ApplyAllOption("Exclude all of these rows") {
                            haptics.performHapticFeedback(
                                HapticFeedbackType.LongPress,
                            )
                            state.excludeAllNeedsReview()
                        }
                    }
                }
                importState.needsReview.forEach { reviewRow ->
                    NeedsReviewCard(
                        reviewRow = reviewRow,
                        edit = importState.reviewEdits[reviewRow.index]
                            ?: NeedsReviewEdit.from(reviewRow.transaction),
                        amountsHidden = amountsHidden,
                        onEdit = { edit ->
                            state.setReviewEdit(reviewRow.index, edit)
                        },
                    )
                }
            }

            if (preview.transactions.isNotEmpty()) {
                SectionTitle("Transactions")
                SectionCard(
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 4.dp),
                ) {
                    val reviewIndexes = importState.needsReview
                        .map { it.index }.toSet()
                    preview.transactions.forEachIndexed { index, row ->
                        if (index > 0) Hairline()
                        TransactionRow(
                            row = row,
                            amountsHidden = amountsHidden,
                            statusOverride = when {
                                row.index in importState.excludedIndexes ->
                                    "Excluded by you" to HfColors.MutedSlate
                                row.classification is Classification.Conflict ->
                                    when (importState.conflictChoices[row.index]) {
                                        RowConflictChoice.KEEP_BOTH ->
                                            "Conflict — keeping both" to
                                                HfColors.Champagne
                                        RowConflictChoice.REPLACE_EXISTING ->
                                            "Conflict — replacing existing" to
                                                HfColors.Champagne
                                        RowConflictChoice.KEEP_EXISTING ->
                                            "Conflict — keeping existing" to
                                                HfColors.MutedSlate
                                        null ->
                                            "Conflict — needs decision" to
                                                HfColors.LossRose
                                    }
                                row.index in reviewIndexes ->
                                    "Needs review" to HfColors.LossRose
                                else -> null
                            },
                        )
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
                    text = if (importState.blockingReviewCount > 0) {
                        "Fix or exclude ${importState.blockingReviewCount} " +
                            "needs-review " +
                            (if (importState.blockingReviewCount == 1) {
                                "row"
                            } else {
                                "rows"
                            }) +
                            " above to commit."
                    } else {
                        "Nothing is added until you commit. " +
                            "You can undo this import later."
                    },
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
                    enabled = !importState.busy && importState.commitCount > 0 &&
                        importState.blockingReviewCount == 0,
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
            fontSize = 14.sp,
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
private fun TransactionRow(
    row: ClassifiedTransaction,
    amountsHidden: Boolean,
    statusOverride: Pair<String, Color>? = null,
) {
    val tx = row.transaction
    val status = statusOverride?.first ?: when (row.classification) {
        Classification.New -> "New"
        is Classification.Duplicate -> "Duplicate — skipped"
        is Classification.Conflict -> "Conflict — needs decision"
    }
    val statusColor = statusOverride?.second ?: when (row.classification) {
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

/** Quiet text action, 48dp target, used for apply-to-all rows. */
@Composable
private fun ApplyAllOption(label: String, onClick: () -> Unit) {
    Text(
        text = label,
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button) { onClick() }
            .semantics { contentDescription = label }
            .padding(horizontal = 8.dp, vertical = 12.dp),
        color = HfColors.Champagne,
        fontFamily = HfType.Body,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    )
}

private fun plainFieldName(field: String): String = when (field) {
    "tradeDate" -> "date"
    "quantity" -> "quantity"
    "price" -> "price"
    "amount" -> "amount"
    "instrument" -> "instrument"
    "type" -> "type"
    "currency" -> "currency"
    else -> field
}

/**
 * One conflict row with its own decision. Statement and ledger values
 * sit on hairline rows so the difference is readable at a glance;
 * selection is the champagne fill, as elsewhere.
 */
@Composable
private fun ConflictRowCard(
    row: ClassifiedTransaction,
    existing: ExistingTransaction?,
    choice: RowConflictChoice?,
    amountsHidden: Boolean,
    onChoice: (RowConflictChoice) -> Unit,
) {
    val tx = row.transaction
    val conflict = row.classification as? Classification.Conflict
    SectionCard {
        Text(
            text = tx.instrument.name ?: tx.instrument.symbol
                ?: "Unknown instrument",
            color = HfColors.Ivory,
            fontFamily = HfType.Body,
            fontWeight = FontWeight.Medium,
            fontSize = 16.sp,
            lineHeight = 20.sp,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = buildString {
                append("Differs in ")
                append(
                    conflict?.differingFields
                        ?.joinToString(", ") { plainFieldName(it) }
                        ?: "some details",
                )
                append(".")
            },
            color = HfColors.LossRose,
            fontFamily = HfType.Body,
            fontSize = 14.sp,
            lineHeight = 20.sp,
        )
        Spacer(Modifier.height(12.dp))
        Hairline()
        CompareRow(
            label = "On this statement",
            date = tx.tradeDate.dateText(),
            quantity = tx.quantity,
            amount = tx.amount,
            amountsHidden = amountsHidden,
        )
        Hairline()
        if (existing != null) {
            CompareRow(
                label = "Already in your ledger",
                date = existing.tradeDate.dateText(),
                quantity = existing.quantity,
                amount = existing.amount,
                amountsHidden = amountsHidden,
            )
        } else {
            Text(
                text = "The matching row is earlier in this same " +
                    "statement. Replace keeps this row instead of " +
                    "the earlier one.",
                modifier = Modifier.padding(vertical = 12.dp),
                color = HfColors.MutedSlate,
                fontFamily = HfType.Body,
                fontSize = 14.sp,
                lineHeight = 20.sp,
            )
        }
        Hairline()
        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .border(1.dp, HfColors.Hairline, RoundedCornerShape(12.dp))
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            DecisionOption(
                label = "Keep existing",
                selected = choice == RowConflictChoice.KEEP_EXISTING,
                onSelect = { onChoice(RowConflictChoice.KEEP_EXISTING) },
                modifier = Modifier.weight(1f),
            )
            DecisionOption(
                label = "Keep both",
                selected = choice == RowConflictChoice.KEEP_BOTH,
                onSelect = { onChoice(RowConflictChoice.KEEP_BOTH) },
                modifier = Modifier.weight(1f),
            )
            DecisionOption(
                label = "Replace",
                selected = choice == RowConflictChoice.REPLACE_EXISTING,
                onSelect = { onChoice(RowConflictChoice.REPLACE_EXISTING) },
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text = when (choice) {
                RowConflictChoice.KEEP_EXISTING ->
                    "The statement row will not be added."
                RowConflictChoice.KEEP_BOTH ->
                    "Both versions will be counted. Choose this only " +
                        "if they are two separate transactions."
                RowConflictChoice.REPLACE_EXISTING ->
                    "The existing row will be reversed and this " +
                        "statement row added in its place."
                null ->
                    "No decision yet. The existing row is kept " +
                        "unless you choose otherwise."
            },
            color = HfColors.MutedSlate,
            fontFamily = HfType.Body,
            fontSize = 14.sp,
            lineHeight = 20.sp,
        )
    }
}

@Composable
private fun CompareRow(
    label: String,
    date: String,
    quantity: java.math.BigDecimal?,
    amount: java.math.BigDecimal?,
    amountsHidden: Boolean,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = "$label, $date, " +
                    (quantity?.let { "${it.quantityText()} units, " } ?: "") +
                    if (amountsHidden) "amount hidden" else amount.moneyText()
            },
        verticalAlignment = Alignment.Top,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                color = HfColors.Ivory,
                fontFamily = HfType.Body,
                fontWeight = FontWeight.Medium,
                fontSize = 14.sp,
                lineHeight = 20.sp,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = buildString {
                    append(date)
                    quantity?.let { append(" · ${it.quantityText()} units") }
                },
                style = HfFigureStyles.Sans.copy(
                    color = HfColors.MutedSlate,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                ),
            )
        }
        Spacer(Modifier.width(16.dp))
        Text(
            text = amount.moneyText(hidden = amountsHidden),
            style = HfFigureStyles.Serif.copy(
                color = HfColors.Ivory,
                fontWeight = FontWeight.SemiBold,
                fontSize = 16.sp,
                lineHeight = 20.sp,
            ),
            textAlign = TextAlign.End,
        )
    }
}

/**
 * One needs-review row: why it could not be read, an include toggle,
 * and date / quantity / amount fields with plain validation. Rows
 * that editing cannot fix say so and offer only exclusion.
 */
@Composable
private fun NeedsReviewCard(
    reviewRow: NeedsReviewRow,
    edit: NeedsReviewEdit,
    amountsHidden: Boolean,
    onEdit: (NeedsReviewEdit) -> Unit,
) {
    val tx = reviewRow.transaction
    val validation = validateNeedsReviewEdit(tx, edit)
    SectionCard {
        Row(verticalAlignment = Alignment.Top) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = tx.instrument.name ?: tx.instrument.symbol
                        ?: "Unknown instrument",
                    color = HfColors.Ivory,
                    fontFamily = HfType.Body,
                    fontWeight = FontWeight.Medium,
                    fontSize = 16.sp,
                    lineHeight = 20.sp,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = reviewRow.reasons.joinToString(". ") + ".",
                    color = HfColors.LossRose,
                    fontFamily = HfType.Body,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                )
            }
            Spacer(Modifier.width(16.dp))
            Column(horizontalAlignment = Alignment.End) {
                HomefolioSwitch(
                    checked = edit.included,
                    onCheckedChange = { included ->
                        onEdit(edit.copy(included = included))
                    },
                    contentDescription = "Include this row in the import",
                )
                Text(
                    text = if (edit.included) "Included" else "Excluded",
                    color = HfColors.MutedSlate,
                    fontFamily = HfType.Body,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                )
            }
        }
        if (!reviewRow.fixableByEdit) {
            Spacer(Modifier.height(12.dp))
            Text(
                text = "Editing the date, quantity or amount cannot " +
                    "fix this row. Exclude it to continue, and add " +
                    "it manually later if it belongs in your ledger.",
                color = HfColors.Secondary,
                fontFamily = HfType.Body,
                fontSize = 14.sp,
                lineHeight = 20.sp,
            )
        } else if (edit.included) {
            Spacer(Modifier.height(16.dp))
            EditField(
                label = "Date (dd/mm/yyyy)",
                value = edit.dateText,
                keyboardType = KeyboardType.Number,
                onValueChange = { onEdit(edit.copy(dateText = it)) },
            )
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(modifier = Modifier.weight(1f)) {
                    EditField(
                        label = "Quantity",
                        value = edit.quantityText,
                        keyboardType = KeyboardType.Decimal,
                        onValueChange = { onEdit(edit.copy(quantityText = it)) },
                    )
                }
                Box(modifier = Modifier.weight(1f)) {
                    EditField(
                        label = "Amount (₹)",
                        value = edit.amountText,
                        keyboardType = KeyboardType.Decimal,
                        masked = amountsHidden,
                        onValueChange = { onEdit(edit.copy(amountText = it)) },
                    )
                }
            }
            validation.errors.forEach { error ->
                Spacer(Modifier.height(8.dp))
                Text(
                    text = error,
                    modifier = Modifier.semantics {
                        liveRegion = LiveRegionMode.Assertive
                    },
                    color = HfColors.LossRose,
                    fontFamily = HfType.Body,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                )
            }
            if (validation.isValid) {
                validation.warnings.forEach { warning ->
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = warning,
                        color = HfColors.Secondary,
                        fontFamily = HfType.Body,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.Top) {
                    CheckIcon()
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Ready to add with these values.",
                        modifier = Modifier.weight(1f),
                        color = HfColors.Secondary,
                        fontFamily = HfType.Body,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                    )
                }
            }
        } else {
            Spacer(Modifier.height(12.dp))
            Text(
                text = "This row will not be added.",
                color = HfColors.MutedSlate,
                fontFamily = HfType.Body,
                fontSize = 14.sp,
                lineHeight = 20.sp,
            )
        }
    }
}

@Composable
private fun EditField(
    label: String,
    value: String,
    keyboardType: KeyboardType,
    masked: Boolean = false,
    onValueChange: (String) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            color = HfColors.Ivory,
            fontFamily = HfType.Body,
            fontWeight = FontWeight.Medium,
            fontSize = 14.sp,
            lineHeight = 20.sp,
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
            visualTransformation = if (masked) {
                PasswordVisualTransformation()
            } else {
                VisualTransformation.None
            },
            textStyle = HfFigureStyles.Sans.copy(
                fontSize = 16.sp,
                color = HfColors.Ivory,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .semantics { contentDescription = label },
            shape = RoundedCornerShape(12.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = HfColors.Background,
                unfocusedContainerColor = HfColors.Background,
                focusedBorderColor = HfColors.Champagne,
                unfocusedBorderColor = HfColors.Hairline,
                focusedTextColor = HfColors.Ivory,
                unfocusedTextColor = HfColors.Ivory,
                cursorColor = HfColors.Champagne,
            ),
        )
    }
}

/**
 * After-import reconciliation: statement closing total against the
 * ledger total for the same holdings, at the statement's prices.
 * Unknown totals render as unknown, never as zero.
 */
@Composable
private fun ReconciliationCard(
    reconciliation: ReconciliationSummary,
    amountsHidden: Boolean,
) {
    SectionCard {
        Text(
            text = "Reconciliation",
            color = HfColors.Ivory,
            fontFamily = HfType.Display,
            fontWeight = FontWeight.SemiBold,
            fontSize = 20.sp,
            lineHeight = 24.sp,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = when (reconciliation.status) {
                ReconciliationStatus.MATCHED -> "Matches the statement"
                ReconciliationStatus.DIFFERS -> "Does not match yet"
                ReconciliationStatus.UNKNOWN -> "Nothing to compare"
            },
            color = when (reconciliation.status) {
                ReconciliationStatus.MATCHED -> HfColors.Champagne
                ReconciliationStatus.DIFFERS -> HfColors.LossRose
                ReconciliationStatus.UNKNOWN -> HfColors.MutedSlate
            },
            fontFamily = HfType.Body,
            fontWeight = FontWeight.Medium,
            fontSize = 14.sp,
            lineHeight = 20.sp,
        )
        if (reconciliation.statementTotal != null ||
            reconciliation.ledgerTotal != null
        ) {
            Spacer(Modifier.height(12.dp))
            Hairline()
            TotalRow(
                label = "Statement closing total",
                amount = reconciliation.statementTotal,
                amountsHidden = amountsHidden,
            )
            Hairline()
            TotalRow(
                label = "Your ledger, same holdings",
                amount = reconciliation.ledgerTotal,
                amountsHidden = amountsHidden,
            )
            Hairline()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp)
                    .semantics(mergeDescendants = true) {
                        contentDescription = "Difference, " +
                            if (amountsHidden) {
                                "amount hidden"
                            } else {
                                reconciliation.difference.signedMoneyText()
                            }
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Difference",
                    modifier = Modifier.weight(1f),
                    color = HfColors.Ivory,
                    fontFamily = HfType.Body,
                    fontWeight = FontWeight.Medium,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                )
                Spacer(Modifier.width(16.dp))
                Text(
                    text = reconciliation.difference
                        .signedMoneyText(hidden = amountsHidden),
                    style = HfFigureStyles.Serif.copy(
                        color = if (reconciliation.status ==
                            ReconciliationStatus.DIFFERS
                        ) {
                            HfColors.LossRose
                        } else {
                            HfColors.Champagne
                        },
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 16.sp,
                        lineHeight = 20.sp,
                    ),
                    textAlign = TextAlign.End,
                )
            }
            Text(
                text = "Ledger values use the statement's own prices, " +
                    "so a price move cannot create a difference.",
                color = HfColors.MutedSlate,
                fontFamily = HfType.Body,
                fontSize = 12.sp,
                lineHeight = 16.sp,
            )
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text = reconciliation.explanation,
            color = HfColors.Secondary,
            fontFamily = HfType.Body,
            fontSize = 14.sp,
            lineHeight = 20.sp,
        )
        val differing = reconciliation.lines.filter { it.differs }
        if (differing.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Hairline()
            differing.forEachIndexed { index, line ->
                if (index > 0) Hairline()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                ) {
                    Row(verticalAlignment = Alignment.Top) {
                        Text(
                            text = line.name,
                            modifier = Modifier.weight(1f),
                            color = HfColors.Ivory,
                            fontFamily = HfType.Body,
                            fontWeight = FontWeight.Medium,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                        )
                        Spacer(Modifier.width(16.dp))
                        Text(
                            text = line.valueDifference
                                .signedMoneyText(hidden = amountsHidden),
                            style = HfFigureStyles.Serif.copy(
                                color = HfColors.LossRose,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp,
                                lineHeight = 20.sp,
                            ),
                            textAlign = TextAlign.End,
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Statement " +
                            (line.statementQuantity?.quantityText() ?: "—") +
                            " units · ledger " +
                            (line.ledgerQuantity?.quantityText() ?: "—") +
                            " units",
                        style = HfFigureStyles.Sans.copy(
                            color = HfColors.MutedSlate,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                        ),
                    )
                }
            }
            if (reconciliation.matchedCount > 0) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "${reconciliation.matchedCount} other " +
                        (if (reconciliation.matchedCount == 1) {
                            "holding matches."
                        } else {
                            "holdings match."
                        }),
                    color = HfColors.MutedSlate,
                    fontFamily = HfType.Body,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                )
            }
        }
    }
}

@Composable
private fun TotalRow(
    label: String,
    amount: java.math.BigDecimal?,
    amountsHidden: Boolean,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = "$label, " +
                    if (amountsHidden) "amount hidden" else amount.moneyText()
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            color = HfColors.Secondary,
            fontFamily = HfType.Body,
            fontSize = 14.sp,
            lineHeight = 20.sp,
        )
        Spacer(Modifier.width(16.dp))
        Text(
            text = amount.moneyText(hidden = amountsHidden),
            style = HfFigureStyles.Serif.copy(
                color = HfColors.Ivory,
                fontWeight = FontWeight.SemiBold,
                fontSize = 16.sp,
                lineHeight = 20.sp,
            ),
            textAlign = TextAlign.End,
        )
    }
}
