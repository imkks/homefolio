package com.homefolio.app.feature.importreview

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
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
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfIcon
import com.homefolio.app.ui.components.HfIcons
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.HfSpace
import com.homefolio.app.ui.components.HfTabularFigures
import com.homefolio.app.ui.components.HfTextStyles
import com.homefolio.app.ui.components.KeyValueRow
import com.homefolio.app.ui.components.HomefolioSwitch
import com.homefolio.app.ui.components.PrimaryButton
import com.homefolio.app.ui.components.SecondaryButton
import com.homefolio.app.ui.components.SectionBlock
import com.homefolio.app.ui.components.SectionCard
import com.homefolio.app.ui.components.hfEntrance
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
@OptIn(ExperimentalLayoutApi::class)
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
                    .hfEntrance(),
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
        BackHeader(title = "Review import", onBack = onBack, trailingText = "Step 2/2")
        Hairline()

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .hfEntrance()
                .padding(horizontal = HfShape.PageMargin, vertical = HfSpace.Xl),
            // No spacedBy(SectionGap): SectionBlock owns its 28dp
            // top gap; spacing here too made 56dp between sections.
        ) {
            when (importState.phase) {
                ImportPhase.COMMITTED -> {
                    val result = importState.commitResult
                    val inserted = result?.inserted ?: 0
                    SectionCard {
                        ArchMark(modifier = Modifier.size(HfShape.ArchMarkMedium))
                        Spacer(Modifier.height(HfSpace.Lg))
                        Text(
                            text = "Import committed",
                            color = HfColors.Ivory,
                            style = HfTextStyles.ScreenTitle,
                        )
                        Spacer(Modifier.height(HfSpace.Lg))
                        Row(
                            modifier = Modifier.semantics(mergeDescendants = true) {
                                contentDescription =
                                    "$inserted transactions added to your ledger"
                            },
                        ) {
                            Text(
                                text = "$inserted",
                                modifier = Modifier.alignBy(LastBaseline),
                                style = HfTextStyles.FigureLarge.copy(color = HfColors.Champagne),
                                softWrap = false,
                            )
                            Spacer(Modifier.width(HfSpace.Md))
                            Text(
                                text = "transactions added\nto your ledger",
                                modifier = Modifier
                                    .weight(1f)
                                    .alignBy(LastBaseline),
                                color = HfColors.Secondary,
                                style = HfTextStyles.BodySmall,
                            )
                        }
                        Spacer(Modifier.height(HfSpace.Lg))
                        Hairline()
                        Spacer(Modifier.height(HfSpace.Lg))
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
                            style = HfTextStyles.BodySmall,
                        )
                        if (result != null &&
                            (result.conflictsKeptBoth > 0 ||
                                result.conflictsReplaced > 0 ||
                                result.excludedCount > 0)
                        ) {
                            Spacer(Modifier.height(HfSpace.Sm))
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
                                style = HfTextStyles.BodySmall,
                            )
                        }
                        if (importState.message != null) {
                            Spacer(Modifier.height(HfSpace.Sm))
                            Text(
                                text = importState.message!!,
                                color = HfColors.MutedSlate,
                                style = HfTextStyles.BodySmall,
                            )
                        }
                    }
                    result?.reconciliation?.let { reconciliation ->
                        Spacer(Modifier.height(HfSpace.SectionGap))
                        ReconciliationCard(
                            reconciliation = reconciliation,
                            amountsHidden = amountsHidden,
                        )
                    }
                    Spacer(Modifier.height(HfSpace.SectionGap))
                    Column(
                        verticalArrangement = Arrangement.spacedBy(HfSpace.Lg),
                    ) {
                        PrimaryButton(text = "Done", onClick = onBack)
                        SecondaryButton(
                            text = if (importState.busy) "Undoing…" else "Undo this import",
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                state.undoImport()
                            },
                            enabled = !importState.busy,
                        )
                    }
                    return@Column
                }

                ImportPhase.UNDONE -> {
                    SectionCard {
                        ArchMark(modifier = Modifier.size(HfShape.ArchMarkMedium))
                        Spacer(Modifier.height(HfSpace.Lg))
                        Text(
                            text = "Import undone",
                            color = HfColors.Ivory,
                            style = HfTextStyles.ScreenTitle,
                        )
                        Spacer(Modifier.height(HfSpace.Sm))
                        Text(
                            text = importState.message
                                ?: "Your ledger is back to how it was before this import.",
                            color = HfColors.Secondary,
                            style = HfTextStyles.BodySmall,
                        )
                    }
                    Spacer(Modifier.height(HfSpace.SectionGap))
                    Column(
                        verticalArrangement = Arrangement.spacedBy(HfSpace.Lg),
                    ) {
                        PrimaryButton(
                            text = "Import another statement",
                            onClick = { state.resetImport(); onBack() },
                        )
                        SecondaryButton(text = "Done", onClick = onBack)
                    }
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
                    style = HfTextStyles.CardTitle,
                )
                Spacer(Modifier.height(HfSpace.Xs))
                Text(
                    text = preview.fileName ?: "statement.pdf",
                    style = HfTextStyles.MonoCaption.copy(
                        color = HfColors.Secondary,
                    ),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(HfSpace.Xs))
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
                    style = HfTextStyles.BodySmall.copy(
                        fontFeatureSettings = HfTabularFigures,
                        color = HfColors.MutedSlate,
                    ),
                )
                Spacer(Modifier.height(HfSpace.Lg))
                Hairline()
                Spacer(Modifier.height(HfSpace.Xs))
                Hairline()
                Spacer(Modifier.height(HfSpace.Lg))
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
                            style = HfTextStyles.BodySmall,
                        )
                        Spacer(Modifier.height(HfSpace.Xs))
                        Text(
                            text = "${importState.commitCount}",
                            style = HfTextStyles.FigureLarge.copy(color = HfColors.Champagne),
                            softWrap = false,
                        )
                    }
                    ArchMark(modifier = Modifier.size(HfShape.ArchMarkMedium))
                }
                Spacer(Modifier.height(HfSpace.Lg))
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
                    isLast = true,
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

            SectionBlock("Accounts") {
                SectionCard(
                    contentPadding = PaddingValues(
                        horizontal = HfSpace.Xl, vertical = HfSpace.Sm,
                    ),
                ) {
                    val byHolder = (preview.transactions.map { it.transaction.panMasked } +
                        preview.holdings.map { it.panMasked })
                        .groupingBy { it }.eachCount()
                    if (byHolder.isEmpty()) {
                        Text(
                            text = "No holder identified on this statement.",
                            modifier = Modifier.padding(vertical = HfSpace.Md),
                            color = HfColors.Secondary,
                            style = HfTextStyles.BodySmall,
                        )
                    }
                    byHolder.entries.forEachIndexed { index, (masked, count) ->
                        if (index > 0) Hairline()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = HfSpace.Md)
                                .semantics {
                                    contentDescription = "Holder, PAN ending " +
                                        "${masked?.filter { it.isDigit() }?.takeLast(4) ?: "unknown"}, $count rows"
                                },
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
                                            HfTextStyles.MonoCaption.toSpanStyle(),
                                        ) {
                                            append(masked)
                                        }
                                    }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .alignByBaseline(),
                                color = HfColors.Ivory,
                                style = HfTextStyles.CardTitle,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.width(HfSpace.Lg))
                            Text(
                                text = "$count rows",
                                modifier = Modifier.alignByBaseline(),
                                style = HfTextStyles.BodySmall.copy(
                                    fontFeatureSettings = HfTabularFigures,
                                    color = HfColors.Secondary,
                                ),
                                textAlign = TextAlign.End,
                                softWrap = false,
                            )
                        }
                    }
                }
            }

            if (preview.warnings.isNotEmpty()) {
                SectionBlock("Please check") {
                    SectionCard(
                        contentPadding = PaddingValues(horizontal = HfSpace.Xl, vertical = HfSpace.Sm),
                    ) {
                        preview.warnings.distinct().take(6)
                            .forEachIndexed { index, warning ->
                                if (index > 0) Hairline()
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = HfSpace.Md),
                                    verticalAlignment = Alignment.Top,
                                ) {
                                    HfIcon(
                                        icon = HfIcons.alert,
                                        contentDescription = null,
                                        tint = HfColors.LossRose,
                                    )
                                    Spacer(Modifier.width(HfSpace.Md))
                                    Text(
                                        text = warning,
                                        modifier = Modifier.weight(1f),
                                        color = HfColors.Secondary,
                                        style = HfTextStyles.BodySmall,
                                    )
                                }
                            }
                    }
                }
            }

            if (preview.holdings.isNotEmpty()) {
                SectionBlock("Holdings on this statement") {
                    SectionCard(
                        contentPadding = PaddingValues(horizontal = HfSpace.Xl, vertical = HfSpace.Sm),
                    ) {
                        preview.holdings.forEachIndexed { index, holding ->
                            if (index > 0) Hairline()
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = HfSpace.Md),
                            ) {
                                Row {
                                    Text(
                                        text = holding.instrument.name
                                            ?: holding.instrument.symbol
                                            ?: holding.instrument.isin
                                            ?: "Unknown instrument",
                                        modifier = Modifier
                                            .weight(1f)
                                            .alignByBaseline(),
                                        color = HfColors.Ivory,
                                        style = HfTextStyles.CardTitle,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Spacer(Modifier.width(HfSpace.Lg))
                                    Text(
                                        text = holding.currentValue
                                            .moneyText(hidden = amountsHidden),
                                        modifier = Modifier.alignByBaseline(),
                                        style = HfTextStyles.Figure.copy(color = HfColors.Ivory),
                                        textAlign = TextAlign.End,
                                        softWrap = false,
                                    )
                                }
                                Spacer(Modifier.height(HfSpace.Xs))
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
                                    style = HfTextStyles.BodySmall.copy(
                                        fontFeatureSettings = HfTabularFigures,
                                        color = HfColors.MutedSlate,
                                    ),
                                )
                            }
                        }
                    }
                }
            }

            if (preview.conflictCount > 0) {
                SectionBlock("Needs your decision") {
                    Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Lg)) {
                        Text(
                            text = "These rows look like transactions already in " +
                                "your ledger, but some details differ. Decide " +
                                "each row on its own. A row you do not decide " +
                                "keeps the existing ledger row.",
                            color = HfColors.Secondary,
                            style = HfTextStyles.BodySmall,
                        )
                        if (preview.conflictCount > 1) {
                            Column {
                                Text(
                                    text = "Apply to all",
                                    color = HfColors.MutedSlate,
                                    style = HfTextStyles.BodySmall,
                                )
                                Spacer(Modifier.height(HfSpace.Sm))
                                // FlowRow: three options overflow
                                // 320dp at font scale 1.3 in a Row.
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(HfSpace.Sm),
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
                }
            }

            if (importState.needsReview.isNotEmpty()) {
                SectionBlock("Needs review") {
                    Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Lg)) {
                        Text(
                            text = "These rows could not be read completely. " +
                                "Fix the date, quantity or amount and keep the " +
                                "row included, or exclude it. Nothing here is " +
                                "added until you commit.",
                            color = HfColors.Secondary,
                            style = HfTextStyles.BodySmall,
                        )
                        if (importState.needsReview.size > 1) {
                            Row {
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
                }
            }

            if (preview.transactions.isNotEmpty()) {
                SectionBlock("Transactions") {
                    SectionCard(
                        contentPadding = PaddingValues(horizontal = HfSpace.Xl, vertical = HfSpace.Sm),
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
            }

            if (importState.message != null) {
                Spacer(Modifier.height(HfSpace.SectionGap))
                Text(
                    text = importState.message!!,
                    color = HfColors.LossRose,
                    style = HfTextStyles.BodySmall,
                )
            }
        }

        if (importState.phase == ImportPhase.PREVIEW) {
            Hairline()
            Spacer(Modifier.height(HfSpace.Xs))
            Hairline()
            Column(
                modifier = Modifier.padding(
                    horizontal = HfShape.PageMargin,
                    vertical = HfSpace.Lg,
                ),
                verticalArrangement = Arrangement.spacedBy(HfSpace.Lg),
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
                    style = HfTextStyles.BodySmall,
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
    isLast: Boolean = false,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                top = HfSpace.Md,
                bottom = if (isLast) 0.dp else HfSpace.Md,
            )
            .semantics(mergeDescendants = true) {
                contentDescription = "$count $label transactions. $note"
            },
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .alignByBaseline(),
        ) {
            Text(
                text = label,
                color = HfColors.Ivory,
                style = HfTextStyles.CardTitle,
            )
            Spacer(Modifier.height(HfSpace.Xs))
            Text(
                text = note,
                color = HfColors.MutedSlate,
                style = HfTextStyles.BodySmall,
            )
        }
        Spacer(Modifier.width(HfSpace.Lg))
        Text(
            text = "$count",
            modifier = Modifier.alignByBaseline(),
            style = HfTextStyles.SectionTitle.copy(color = countColor),
            textAlign = TextAlign.End,
            softWrap = false,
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
            .fillMaxHeight()
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(HfShape.SmallRadius))
            .background(if (selected) HfColors.Champagne else Color.Transparent)
            .selectable(selected = selected, role = Role.RadioButton) { onSelect() }
            .semantics { contentDescription = label }
            // Xs horizontal: at 320dp/1.3 each segment is ~74dp;
            // Md padding left "existing" breaking mid-word.
            .padding(horizontal = HfSpace.Xs, vertical = HfSpace.Md),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (selected) HfColors.OnChampagne else HfColors.Secondary,
            style = HfTextStyles.Label.copy(
                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            ),
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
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
            .padding(vertical = HfSpace.Md)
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
        Row {
            Text(
                text = tx.instrument.name ?: "Unknown instrument",
                modifier = Modifier
                    .weight(1f)
                    .alignByBaseline(),
                color = HfColors.Ivory,
                style = HfTextStyles.CardTitle,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(HfSpace.Lg))
            Text(
                text = tx.amount.moneyText(hidden = amountsHidden),
                modifier = Modifier.alignByBaseline(),
                style = HfTextStyles.Figure.copy(color = HfColors.Ivory),
                textAlign = TextAlign.End,
                softWrap = false,
            )
        }
        Spacer(Modifier.height(HfSpace.Xs))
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
                        HfTextStyles.MonoCaption.toSpanStyle(),
                    ) {
                        append(tx.panMasked)
                    }
                }
            },
            style = HfTextStyles.BodySmall.copy(
                fontFeatureSettings = HfTabularFigures,
                color = HfColors.MutedSlate,
            ),
        )
    }
}


/** Quiet text action, 48dp target, used for apply-to-all rows. */
@Composable
private fun ApplyAllOption(label: String, onClick: () -> Unit) {
    // Glyphs flush with the text above and centred in the 48dp target;
    // the end padding keeps neighbouring targets apart.
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(HfShape.ControlRadius))
            .clickable(role = Role.Button) { onClick() }
            .semantics { contentDescription = label }
            .padding(end = HfSpace.Lg),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text = label,
            color = HfColors.Champagne,
            style = HfTextStyles.Label,
            softWrap = false,
        )
    }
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
            style = HfTextStyles.CardTitle,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(HfSpace.Xs))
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
            style = HfTextStyles.BodySmall,
        )
        Spacer(Modifier.height(HfSpace.Md))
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
                modifier = Modifier.padding(vertical = HfSpace.Md),
                color = HfColors.MutedSlate,
                style = HfTextStyles.BodySmall,
            )
        }
        Hairline()
        Spacer(Modifier.height(HfSpace.Lg))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
                .clip(RoundedCornerShape(HfShape.ControlRadius))
                .border(1.dp, HfColors.Hairline, RoundedCornerShape(HfShape.ControlRadius))
                .padding(HfSpace.Xs),
            horizontalArrangement = Arrangement.spacedBy(HfSpace.Xs),
        ) {
            DecisionOption(
                label = "Keep existing",
                selected = choice == RowConflictChoice.KEEP_EXISTING,
                onSelect = { onChoice(RowConflictChoice.KEEP_EXISTING) },
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
            DecisionOption(
                label = "Keep both",
                selected = choice == RowConflictChoice.KEEP_BOTH,
                onSelect = { onChoice(RowConflictChoice.KEEP_BOTH) },
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
            DecisionOption(
                label = "Replace",
                selected = choice == RowConflictChoice.REPLACE_EXISTING,
                onSelect = { onChoice(RowConflictChoice.REPLACE_EXISTING) },
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
        }
        Spacer(Modifier.height(HfSpace.Md))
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
            style = HfTextStyles.BodySmall,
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
            .padding(vertical = HfSpace.Md)
            .semantics(mergeDescendants = true) {
                contentDescription = "$label, $date, " +
                    (quantity?.let { "${it.quantityText()} units, " } ?: "") +
                    if (amountsHidden) "amount hidden" else amount.moneyText()
            },
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .alignByBaseline(),
        ) {
            Text(
                text = label,
                color = HfColors.Ivory,
                style = HfTextStyles.Label,
            )
            Spacer(Modifier.height(HfSpace.Xs))
            Text(
                text = buildString {
                    append(date)
                    quantity?.let { append(" · ${it.quantityText()} units") }
                },
                style = HfTextStyles.BodySmall.copy(
                    fontFeatureSettings = HfTabularFigures,
                    color = HfColors.MutedSlate,
                ),
            )
        }
        Spacer(Modifier.width(HfSpace.Lg))
        Text(
            text = amount.moneyText(hidden = amountsHidden),
            modifier = Modifier.alignByBaseline(),
            style = HfTextStyles.Figure.copy(color = HfColors.Ivory),
            textAlign = TextAlign.End,
            softWrap = false,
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
                    style = HfTextStyles.CardTitle,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(HfSpace.Xs))
                Text(
                    text = reviewRow.reasons.joinToString(". ") + ".",
                    color = HfColors.LossRose,
                    style = HfTextStyles.BodySmall,
                )
            }
            Spacer(Modifier.width(HfSpace.Lg))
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
                    style = HfTextStyles.Caption,
                )
            }
        }
        if (!reviewRow.fixableByEdit) {
            Spacer(Modifier.height(HfSpace.Md))
            Text(
                text = "Editing the date, quantity or amount cannot " +
                    "fix this row. Exclude it to continue, and add " +
                    "it manually later if it belongs in your ledger.",
                color = HfColors.Secondary,
                style = HfTextStyles.BodySmall,
            )
        } else if (edit.included) {
            Spacer(Modifier.height(HfSpace.Lg))
            EditField(
                label = "Date (dd/mm/yyyy)",
                value = edit.dateText,
                keyboardType = KeyboardType.Number,
                onValueChange = { onEdit(edit.copy(dateText = it)) },
            )
            // Full-width stacked: half-width fields at 320dp/1.3
            // show ~7 characters, hiding half of a large amount
            // or quantity the person is meant to verify.
            Spacer(Modifier.height(HfSpace.Md))
            EditField(
                label = "Quantity",
                value = edit.quantityText,
                keyboardType = KeyboardType.Decimal,
                onValueChange = { onEdit(edit.copy(quantityText = it)) },
            )
            Spacer(Modifier.height(HfSpace.Md))
            EditField(
                label = "Amount (₹)",
                value = edit.amountText,
                keyboardType = KeyboardType.Decimal,
                masked = amountsHidden,
                onValueChange = { onEdit(edit.copy(amountText = it)) },
            )
            validation.errors.forEach { error ->
                Spacer(Modifier.height(HfSpace.Sm))
                Text(
                    text = error,
                    modifier = Modifier.semantics {
                        liveRegion = LiveRegionMode.Assertive
                    },
                    color = HfColors.LossRose,
                    style = HfTextStyles.BodySmall,
                )
            }
            if (validation.isValid) {
                validation.warnings.forEach { warning ->
                    Spacer(Modifier.height(HfSpace.Sm))
                    Text(
                        text = warning,
                        color = HfColors.Secondary,
                        style = HfTextStyles.BodySmall,
                    )
                }
                Spacer(Modifier.height(HfSpace.Sm))
                Row(verticalAlignment = Alignment.Top) {
                    HfIcon(
                        icon = HfIcons.check,
                        contentDescription = null,
                        tint = HfColors.Champagne,
                    )
                    Spacer(Modifier.width(HfSpace.Sm))
                    Text(
                        text = "Ready to add with these values.",
                        modifier = Modifier.weight(1f),
                        color = HfColors.Secondary,
                        style = HfTextStyles.BodySmall,
                    )
                }
            }
        } else {
            Spacer(Modifier.height(HfSpace.Md))
            Text(
                text = "This row will not be added.",
                color = HfColors.MutedSlate,
                style = HfTextStyles.BodySmall,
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
            style = HfTextStyles.Label.copy(fontWeight = FontWeight.SemiBold),
        )
        Spacer(Modifier.height(HfSpace.Sm))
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
            textStyle = HfTextStyles.CardTitle.copy(
                fontWeight = FontWeight.Normal,
                fontFeatureSettings = HfTabularFigures,
                color = HfColors.Ivory,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .semantics { contentDescription = label },
            shape = RoundedCornerShape(HfShape.ControlRadius),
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
            style = HfTextStyles.SectionTitle,
        )
        Spacer(Modifier.height(HfSpace.Xs))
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
            style = HfTextStyles.Label,
        )
        if (reconciliation.statementTotal != null ||
            reconciliation.ledgerTotal != null
        ) {
            Spacer(Modifier.height(HfSpace.Md))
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
                    // End inset matches KeyValueRow's reserved chevron
                    // slot (8 + 20) so this figure ends on the same
                    // column as the totals above.
                    .padding(top = HfSpace.Md, bottom = HfSpace.Md, end = 28.dp)
                    .semantics(mergeDescendants = true) {
                        contentDescription = "Difference, " +
                            if (amountsHidden) {
                                "amount hidden"
                            } else {
                                reconciliation.difference.signedMoneyText()
                            }
                    },
            ) {
                Text(
                    text = "Difference",
                    modifier = Modifier
                        .weight(1f)
                        .alignByBaseline(),
                    color = HfColors.Ivory,
                    // Body to match the KeyValueRow totals above.
                    style = HfTextStyles.Body,
                )
                Spacer(Modifier.width(HfSpace.Lg))
                Text(
                    text = reconciliation.difference
                        .signedMoneyText(hidden = amountsHidden),
                    modifier = Modifier.alignByBaseline(),
                    style = HfTextStyles.Figure.copy(color = if (reconciliation.status ==
                            ReconciliationStatus.DIFFERS
                        ) {
                            HfColors.LossRose
                        } else {
                            HfColors.Champagne
                        }),
                    textAlign = TextAlign.End,
                    softWrap = false,
                )
            }
            Text(
                text = "Ledger values use the statement's own prices, " +
                    "so a price move cannot create a difference.",
                color = HfColors.MutedSlate,
                style = HfTextStyles.Caption,
            )
        }
        Spacer(Modifier.height(HfSpace.Md))
        Text(
            text = reconciliation.explanation,
            color = HfColors.Secondary,
            style = HfTextStyles.BodySmall,
        )
        val differing = reconciliation.lines.filter { it.differs }
        if (differing.isNotEmpty()) {
            Spacer(Modifier.height(HfSpace.Md))
            Hairline()
            differing.forEachIndexed { index, line ->
                if (index > 0) Hairline()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        // Same chevron-slot end inset as Difference.
                        .padding(top = HfSpace.Md, bottom = HfSpace.Md, end = 28.dp),
                ) {
                    Row {
                        Text(
                            text = line.name,
                            modifier = Modifier
                                .weight(1f)
                                .alignByBaseline(),
                            color = HfColors.Ivory,
                            style = HfTextStyles.Body,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.width(HfSpace.Lg))
                        Text(
                            text = line.valueDifference
                                .signedMoneyText(hidden = amountsHidden),
                            modifier = Modifier.alignByBaseline(),
                            style = HfTextStyles.Figure.copy(color = HfColors.LossRose),
                            textAlign = TextAlign.End,
                            softWrap = false,
                        )
                    }
                    Spacer(Modifier.height(HfSpace.Xs))
                    Text(
                        text = "Statement " +
                            (line.statementQuantity?.quantityText() ?: "—") +
                            " units · ledger " +
                            (line.ledgerQuantity?.quantityText() ?: "—") +
                            " units",
                        style = HfTextStyles.BodySmall.copy(
                            fontFeatureSettings = HfTabularFigures,
                            color = HfColors.MutedSlate,
                        ),
                    )
                }
            }
            if (reconciliation.matchedCount > 0) {
                Spacer(Modifier.height(HfSpace.Sm))
                Text(
                    text = "${reconciliation.matchedCount} other " +
                        (if (reconciliation.matchedCount == 1) {
                            "holding matches."
                        } else {
                            "holdings match."
                        }),
                    color = HfColors.MutedSlate,
                    style = HfTextStyles.BodySmall,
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
    KeyValueRow(
        label = label,
        value = amount.moneyText(hidden = amountsHidden),
        modifier = Modifier.semantics(mergeDescendants = true) {
            contentDescription = "$label, " +
                if (amountsHidden) "amount hidden" else amount.moneyText()
        },
    )
}
