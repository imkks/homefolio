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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.graphics.Color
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
import com.homefolio.app.data.importing.maskMapperText
import com.homefolio.app.data.importing.validateNeedsReviewEdit
import com.homefolio.app.feature.inbox.ImportPromptDialogs
import com.homefolio.app.ui.components.DoubleArchMark
import com.homefolio.app.ui.components.HfHaptics
import com.homefolio.app.ui.components.BackHeader
import com.homefolio.app.ui.components.EmptyState
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HfDialog
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.LedgerLoadingState
import com.homefolio.app.ui.components.QuietAction
import com.homefolio.app.ui.components.hfFieldColors
import com.homefolio.app.ui.components.FitText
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
import com.homefolio.ingest.TxType
import java.math.BigDecimal
import kotlin.math.roundToInt

/** Bounded first-frame rendering caps (see show-all states). */
private const val REVIEW_ROW_CAP = 50
private const val REVIEW_DECISION_CAP = 25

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
    onAddMoreFiles: (() -> Unit)? = null,
) {
    val haptics = LocalHapticFeedback.current
    val importState by state.importState.collectAsState()
    val importQueue by state.importQueue.collectAsState()
    val queueWaiting = importQueue.count {
        it.status ==
            com.homefolio.app.ui.state.QueuedImportStatus.QUEUED
    }
    val amountsHidden by state.amountsHidden.collectAsState()
    var showConsentDialog by remember { mutableStateOf(false) }
    var showDiscardConfirm by remember { mutableStateOf(false) }
    // Password/sheet/mapping prompts: a queued next file can
    // demand a password while this screen is showing.
    ImportPromptDialogs(
        state = state,
        onManualEntry = {
            state.abandonImportForManualEntry()
            onBack()
        },
    )
    // Bounded rendering: a large statement must not compose
    // every row on the first frame (ANR). Lists cap with an
    // explicit Show all; Add and every blocking answer stay
    // reachable without expanding informational lists.
    var showAllTransactions by remember(
        importState.preview?.fileName,
        importState.preview?.transactions?.size,
    ) { mutableStateOf(false) }
    var showAllHoldings by remember(
        importState.preview?.fileName,
        importState.preview?.holdings?.size,
    ) { mutableStateOf(false) }
    var showAllConflicts by remember(
        importState.preview?.fileName,
        importState.preview?.conflictCount,
    ) { mutableStateOf(false) }
    var showAllReview by remember(
        importState.preview?.fileName,
        importState.needsReview.size,
    ) { mutableStateOf(false) }
    var showAllSettled by remember(
        importState.preview?.fileName,
        importState.preview?.transactions?.size,
    ) { mutableStateOf(false) }
    if (importState.preview == null && importState.phase == ImportPhase.IDLE &&
        !importState.busy
    ) {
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
                    .weight(1f)
                    .fillMaxWidth()
                    .hfEntrance(),
                actionLabel = "Back to Inbox",
                onAction = onBack,
            )
        }
        return
    }
    // Busy with no preview is the parse stage (phase is still IDLE
    // while the picked file is read), not an empty review.
    if (importState.preview == null &&
        (importState.phase == ImportPhase.PREVIEW || importState.busy)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(HfColors.Background),
        ) {
            BackHeader(title = "Review import", onBack = onBack)
            Hairline()
            Column(
                modifier = Modifier.weight(1f).fillMaxWidth()
                    .padding(horizontal = HfShape.PageMargin),
                horizontalAlignment =
                    androidx.compose.ui.Alignment.CenterHorizontally,
                verticalArrangement =
                    androidx.compose.foundation.layout.Arrangement.Center,
            ) {
                // Honest arch fill: finished over picked (§6.3).
                val finishedFiles = importQueue.count {
                    it.status.name in
                        setOf("DONE", "FAILED", "SKIPPED")
                }
                com.homefolio.app.ui.components.ImportArchFill(
                    fraction = if (importQueue.isEmpty()) {
                        0f
                    } else {
                        finishedFiles.toFloat() /
                            importQueue.size.toFloat()
                    },
                )
                Spacer(Modifier.height(HfSpace.Lg))
                Text(
                    text = importState.progressStage
                        ?: "Reading your statement",
                    style = HfTextStyles.Body.copy(
                        color = HfColors.Secondary,
                    ),
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(HfSpace.Sm))
                Text(
                    text = "You can leave — the review waits in Inbox.",
                    style = HfTextStyles.Caption.copy(
                        color = HfColors.MutedSlate,
                    ),
                    textAlign = TextAlign.Center,
                )
            }
            if (importState.busy) {
                SecondaryButton(
                    text = "Cancel import",
                    onClick = { state.cancelBusyImport() },
                    modifier = Modifier.padding(HfShape.PageMargin),
                )
            }
        }
        return
    }
    // Committed/undone screens do not read the preview; PREVIEW with no
    // preview returned above, so this never fabricates a review.
    val preview = importState.preview
        ?: com.homefolio.ingest.ImportPreview(source = com.homefolio.ingest.SourceKind.UNKNOWN)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(HfColors.Background),
    ) {
        BackHeader(title = "Review import", onBack = onBack, trailingText = "Step 2/2")
        Hairline()
        if (importQueue.size > 1) {
            val doneCount = importQueue.count {
                it.status ==
                    com.homefolio.app.ui.state.QueuedImportStatus.DONE
            }
            val failedCount = importQueue.count {
                it.status ==
                    com.homefolio.app.ui.state.QueuedImportStatus.FAILED ||
                    it.status ==
                    com.homefolio.app.ui.state.QueuedImportStatus.SKIPPED
            }
            Text(
                text = "Batch: ${importQueue.size} files · " +
                    "$doneCount added · $failedCount skipped/failed · " +
                    "$queueWaiting waiting",
                modifier = Modifier.padding(
                    horizontal = HfShape.PageMargin,
                    vertical = HfSpace.Sm,
                ),
                style = HfTextStyles.Caption.copy(
                    color = HfColors.MutedSlate,
                ),
            )
            Hairline()
        }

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
                        com.homefolio.app.ui.components.ImportSuccessArt()
                        Spacer(Modifier.height(HfSpace.Lg))
                        Text(
                            text = "Import added",
                            color = HfColors.Ivory,
                            style = HfTextStyles.ScreenTitle,
                        )
                        Spacer(Modifier.height(HfSpace.Lg))
                        Row(
                            modifier = Modifier.semantics(mergeDescendants = true) {
                                contentDescription =
                                    "$inserted rows added to your ledger"
                            },
                        ) {
                            Text(
                                text = "$inserted",
                                modifier = Modifier.alignBy(LastBaseline),
                                style = HfTextStyles.FigureLarge.copy(color = HfColors.Ivory),
                                softWrap = false,
                            )
                            Spacer(Modifier.width(HfSpace.Md))
                            // "Rows", not "transactions": inserted also
                            // counts opening holdings added from the
                            // statement snapshot.
                            Text(
                                text = "rows added\nto your ledger",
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
                        // Full accounting: every preview row is either
                        // added or named here with its reason, so the
                        // committed counts can be checked against the
                        // preview the user approved.
                        Text(
                            text = buildString {
                                if (result != null) {
                                    val knownDuplicates = preview.duplicateCount
                                        .coerceAtMost(result.duplicatesSkipped)
                                    append(
                                        "$knownDuplicates duplicates and " +
                                            "${result.conflictsSkipped} conflicts " +
                                            "were skipped. ",
                                    )
                                    val extraDuplicates =
                                        result.duplicatesSkipped - knownDuplicates
                                    if (extraDuplicates > 0) {
                                        append(
                                            "$extraDuplicates more " +
                                                (if (extraDuplicates == 1) {
                                                    "row matched a row"
                                                } else {
                                                    "rows matched rows"
                                                }) +
                                                " already in your ledger when " +
                                                "adding, so " +
                                                (if (extraDuplicates == 1) {
                                                    "it was"
                                                } else {
                                                    "they were"
                                                }) +
                                                " not added again. ",
                                        )
                                    }
                                    if (result.needsReviewSkipped > 0) {
                                        append(
                                            "${result.needsReviewSkipped} " +
                                                (if (result.needsReviewSkipped == 1) {
                                                    "row that needed review was"
                                                } else {
                                                    "rows that needed review were"
                                                }) +
                                                " not added. ",
                                        )
                                    }
                                    if (preview.skippedRows > 0) {
                                        append(
                                            "${preview.skippedRows} statement " +
                                                (if (preview.skippedRows == 1) {
                                                    "row was"
                                                } else {
                                                    "rows were"
                                                }) +
                                                " skipped while reading and " +
                                                "not added. ",
                                        )
                                    }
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
                                result.excludedCount > 0 ||
                                result.cancelledRemoved > 0)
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
                                    result.cancelledRemoved.takeIf { it > 0 }
                                        ?.let {
                                            "$it stored " +
                                                (if (it == 1) "row" else "rows") +
                                                " removed as cancelled " +
                                                "in the statement"
                                        },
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
                    if (result != null) {
                        Spacer(Modifier.height(HfSpace.SectionGap))
                        val reconciliation = result.reconciliation
                        if (reconciliation != null) {
                            ReconciliationCard(
                                reconciliation = reconciliation,
                                amountsHidden = amountsHidden,
                            )
                        } else {
                            // Never silently omit the check: a missing
                            // summary means it could not be worked out,
                            // not that the totals match.
                            SectionCard {
                                Text(
                                    text = "Reconciliation",
                                    color = HfColors.Ivory,
                                    style = HfTextStyles.SectionTitle,
                                )
                                Spacer(Modifier.height(HfSpace.Xs))
                                Text(
                                    text = "Could not be checked",
                                    color = HfColors.LossRose,
                                    style = HfTextStyles.Label,
                                )
                                Spacer(Modifier.height(HfSpace.Md))
                                Text(
                                    text = "The import was added, but the " +
                                        "statement closing total could not " +
                                        "be compared with your ledger. " +
                                        "Check Holdings against the " +
                                        "statement before relying on the " +
                                        "totals.",
                                    color = HfColors.Secondary,
                                    style = HfTextStyles.BodySmall,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(HfSpace.SectionGap))
                    Column(
                        verticalArrangement = Arrangement.spacedBy(HfSpace.Lg),
                    ) {
                        if (importState.priceRefreshConsentNeeded) {
                            SecondaryButton(
                                text = "Allow price feeds",
                                onClick = { showConsentDialog = true },
                                enabled = !importState.busy,
                            )
                        }
                        if (queueWaiting > 0) {
                            PrimaryButton(
                                text = "Review next file " +
                                    "($queueWaiting waiting)",
                                onClick = {
                                    state.advanceImportQueue()
                                },
                                enabled = !importState.busy,
                            )
                            SecondaryButton(
                                text = "Back to Inbox",
                                onClick = onBack,
                            )
                        } else {
                            PrimaryButton(
                                text = "Back to Inbox",
                                onClick = onBack,
                            )
                        }
                        SecondaryButton(
                            text = if (importState.busy) "Undoing import" else "Undo this import",
                            onClick = {
                                HfHaptics.confirm(haptics)
                                state.undoImport()
                            },
                            enabled = !importState.busy,
                        )
                    }
                    if (showConsentDialog) {
                        HfDialog(
                            onDismissRequest = { showConsentDialog = false },
                            title = "Allow price feeds?",
                            confirmText = "Allow and refresh",
                            onConfirm = {
                                showConsentDialog = false
                                state.allowPriceFeedsAfterImport()
                            },
                            dismissText = "Not now",
                        ) {
                            Text(
                                text = "Homefolio downloads public price files from AMFI, " +
                                    "NSE and BSE — those requests send nothing about you. " +
                                    "Only when a bulk file has no price for a holding you " +
                                    "own does it ask mfapi.in (mutual funds) or Yahoo " +
                                    "Finance (shares), sending only that fund or share " +
                                    "code — never your PAN, holdings or amounts. You can " +
                                    "switch those per-holding lookups off in Privacy " +
                                    "centre, where every request is listed (newest 500 " +
                                    "kept). NPS prices stay off unless you switch them on.",
                                style = HfTextStyles.BodySmall.copy(
                                    color = HfColors.Secondary,
                                ),
                            )
                        }
                    }
                    return@Column
                }

                ImportPhase.UNDONE -> {
                    SectionCard {
                        DoubleArchMark(modifier = Modifier.size(HfShape.ArchMarkMedium))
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
                        if (queueWaiting > 0) {
                            PrimaryButton(
                                text = "Review next file " +
                                    "($queueWaiting waiting)",
                                onClick = {
                                    state.advanceImportQueue()
                                },
                            )
                        } else {
                            PrimaryButton(
                                text = "Import another statement",
                                onClick = {
                                    state.resetImport(); onBack()
                                },
                            )
                        }
                        SecondaryButton(text = "Back to Inbox", onClick = onBack)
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
                    text = maskMapperText(
                        preview.fileName ?: "statement.pdf",
                        amountsHidden,
                    ),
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
                        append(" · ${preview.transactions.size} " + if (preview.transactions.size == 1) "transaction" else "transactions")
                        if (preview.holdings.isNotEmpty()) {
                            append(" · ${preview.holdings.size} " + if (preview.holdings.size == 1) "holding" else "holdings")
                        }
                        if (preview.skippedRows > 0) {
                            append(" · ${preview.skippedRows} " + if (preview.skippedRows == 1) "row skipped" else "rows skipped")
                        }
                    },
                    style = HfTextStyles.BodySmall.copy(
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
                            style = HfTextStyles.FigureLarge.copy(color = HfColors.Ivory),
                            softWrap = false,
                        )
                    }
                    DoubleArchMark(modifier = Modifier.size(HfShape.ArchMarkMedium))
                }
                Spacer(Modifier.height(HfSpace.Lg))
                Hairline()
                val lowConfidenceCount = preview.transactions.count {
                    it.transaction.confidence < LOW_CONFIDENCE
                } + preview.holdings.count { it.confidence < LOW_CONFIDENCE }
                SummaryRow(
                    label = "Duplicate",
                    note = "Skipped as a group — your ledger already has them",
                    count = preview.duplicateCount,
                    countColor = HfColors.Secondary,
                )
                if (preview.cancelledRemovalCount > 0) {
                    Hairline()
                    SummaryRow(
                        label = "Cancelled in statement",
                        note = "Stored rows removed when you add " +
                            "this import; undo restores them",
                        count = preview.cancelledRemovalCount,
                        countColor = HfColors.LossRose,
                    )
                }
                if (importState.needsReview.isNotEmpty()) {
                    Hairline()
                    SummaryRow(
                        label = "Needs review",
                        note = if (importState.blockingReviewCount > 0) {
                            "Fix or exclude these rows below"
                        } else {
                            "Cannot be added from this statement; " +
                                "skipped when you add"
                        },
                        count = importState.needsReview.size,
                        countColor = HfColors.LossRose,
                    )
                }
                Hairline()
                SummaryRow(
                    isLast = lowConfidenceCount == 0 &&
                        preview.warnings.isEmpty() &&
                        preview.skippedRows == 0,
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
                if (lowConfidenceCount > 0) {
                    Hairline()
                    SummaryRow(
                        isLast = preview.warnings.isEmpty() &&
                            preview.skippedRows == 0,
                        label = "Read with low confidence",
                        note = "Flagged on each row below — check " +
                            "against the statement",
                        count = lowConfidenceCount,
                        countColor = HfColors.LossRose,
                    )
                }
                if (preview.warnings.isNotEmpty()) {
                    Hairline()
                    SummaryRow(
                        isLast = preview.skippedRows == 0,
                        label = "Warnings while reading",
                        note = "Listed in full below",
                        count = preview.warnings.size,
                        countColor = HfColors.LossRose,
                    )
                }
                if (preview.skippedRows > 0) {
                    Hairline()
                    SummaryRow(
                        isLast = true,
                        label = "Skipped while reading",
                        note = "Not added — reasons below",
                        count = preview.skippedRows,
                        countColor = HfColors.LossRose,
                    )
                }
                if (preview.holdings.isNotEmpty()) {
                    Spacer(Modifier.height(HfSpace.Lg))
                    Hairline()
                    val closingTotal = preview.holdings
                        .mapNotNull { it.currentValue }
                        .takeIf { it.size == preview.holdings.size }
                        ?.fold(BigDecimal.ZERO, BigDecimal::add)
                    if (closingTotal != null) {
                        TotalRow(
                            label = "Statement closing total",
                            amount = closingTotal,
                            amountsHidden = amountsHidden,
                        )
                        Text(
                            text = "Compared with your ledger for the " +
                                "same holdings after adding, at the " +
                                "statement's own prices.",
                            color = HfColors.MutedSlate,
                            style = HfTextStyles.Caption,
                        )
                    } else {
                        Spacer(Modifier.height(HfSpace.Md))
                        Text(
                            text = "The statement did not state a " +
                                "closing value for every holding, so " +
                                "the closing total cannot be compared " +
                                "in full after adding.",
                            color = HfColors.MutedSlate,
                            style = HfTextStyles.BodySmall,
                        )
                    }
                }
            }

            if (importState.phase == ImportPhase.PREVIEW &&
                (importState.usedSavedMappingSignature != null ||
                    importState.pendingMappingRemember ||
                    importState.canEditMapping)
            ) {
                SectionBlock("Column mapping") {
                    SectionCard {
                        Text(
                            text = when {
                                importState.usedSavedMappingSignature != null ->
                                    "Used your saved column mapping for " +
                                        "this format."
                                importState.pendingMappingRemember ->
                                    "This mapping will be remembered " +
                                        "only if you add this import. " +
                                        "Discarding or undoing removes it."
                                else ->
                                    "Columns were matched by you for " +
                                        "this file. It will not be " +
                                        "remembered unless you tick " +
                                        "Remember when editing."
                            },
                            color = HfColors.Secondary,
                            style = HfTextStyles.BodySmall,
                        )
                        Spacer(Modifier.height(HfSpace.Md))
                        Row(
                            horizontalArrangement =
                                Arrangement.spacedBy(HfSpace.Md),
                        ) {
                            if (importState.canEditMapping) {
                                SecondaryButton(
                                    text = "Edit mapping",
                                    onClick = {
                                        state.editPreviewColumnMapping()
                                    },
                                    enabled = !importState.busy,
                                )
                            }
                            val forgetSignature =
                                importState.usedSavedMappingSignature
                            if (forgetSignature != null) {
                                SecondaryButton(
                                    text = "Forget saved mapping",
                                    onClick = {
                                        state.forgetSavedColumnMapping(
                                            forgetSignature,
                                        )
                                    },
                                    enabled = !importState.busy,
                                )
                            }
                        }
                    }
                }
            }

            if (preview.skippedRows > 0) {
                // Admin/set-aside rows: one quiet line, never
                // blocking Add (§6.4); reasons are in warnings.
                Text(
                    text = "${preview.skippedRows} rows set aside " +
                        "while reading — they never block adding",
                    modifier = Modifier.padding(
                        horizontal = HfSpace.Xs,
                        vertical = HfSpace.Md,
                    ),
                    style = HfTextStyles.Caption.copy(
                        color = HfColors.MutedSlate,
                    ),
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
                            text = "No person identified on this statement.",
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
                                    contentDescription = "Person, PAN ending " +
                                        "${masked?.filter { it.isDigit() }?.takeLast(4) ?: "unknown"}, $count rows"
                                },
                        ) {
                            Text(
                                text = buildAnnotatedString {
                                    append(
                                        if (masked == null) {
                                            "Person not identified"
                                        } else {
                                            "Person "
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
                                text = "$count " + if (count == 1) "row" else "rows",
                                modifier = Modifier.alignByBaseline(),
                                style = HfTextStyles.BodySmall.copy(
                                    color = HfColors.Secondary,
                                ),
                                textAlign = TextAlign.End,
                                softWrap = false,
                            )
                        }
                    }
                }
            }

            if (preview.warnings.isNotEmpty() || preview.skippedRows > 0) {
                SectionBlock(
                    "Check these before adding" +
                        if (preview.warnings.isNotEmpty()) {
                            " (${preview.warnings.size})"
                        } else {
                            ""
                        },
                ) {
                    SectionCard(
                        contentPadding = PaddingValues(horizontal = HfSpace.Xl, vertical = HfSpace.Sm),
                    ) {
                        // Every warning is listed; identical repeats
                        // are grouped with their count, never dropped
                        // or silently truncated.
                        val groupedWarnings = preview.warnings
                            .groupingBy { it }.eachCount().entries.toList()
                        if (preview.skippedRows > 0) {
                            Text(
                                text = "${preview.skippedRows} statement " +
                                    (if (preview.skippedRows == 1) {
                                        "row was"
                                    } else {
                                        "rows were"
                                    }) +
                                    " skipped while reading and will not " +
                                    "be added" +
                                    if (groupedWarnings.isNotEmpty()) {
                                        ". The notes below include the " +
                                            "reasons the reader gave."
                                    } else {
                                        ", and the reader gave no reason. " +
                                            "Compare the row count with " +
                                            "the statement before adding."
                                    },
                                modifier = Modifier.padding(vertical = HfSpace.Md),
                                color = HfColors.Secondary,
                                style = HfTextStyles.BodySmall,
                            )
                        }
                        groupedWarnings.forEachIndexed { index, (warning, count) ->
                            if (index > 0 || preview.skippedRows > 0) Hairline()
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
                                    text = plainWarning(warning) +
                                        if (count > 1) {
                                            " ($count times)"
                                        } else {
                                            ""
                                        },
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
                        val txIdentityKeys = remember(preview) {
                            preview.transactions
                                .mapNotNull {
                                    it.transaction.instrument.identityKey()
                                }
                                .toSet()
                        }
                        val shownHoldings = if (showAllHoldings) {
                            preview.holdings
                        } else {
                            preview.holdings.take(REVIEW_ROW_CAP)
                        }
                        shownHoldings.forEachIndexed { index, holding ->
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
                                    FitText(
                                        text = holding.currentValue
                                            .moneyText(hidden = amountsHidden),
                                        modifier = Modifier.alignByBaseline(),
                                        style = HfTextStyles.Figure.copy(color = HfColors.Ivory),
                                        textAlign = TextAlign.End,
                                    )
                                }
                                Spacer(Modifier.height(HfSpace.Xs))
                                Text(
                                    text = buildString {
                                        holding.quantity?.let {
                                            append("${it.quantityText()} units")
                                        } ?: append("Units not stated")
                                        append(
                                            " · " + priceText(
                                                holding.price, amountsHidden,
                                            ),
                                        )
                                        holding.asOfDate?.let {
                                            append(" · ${it.dateText()}")
                                        }
                                        holding.instrument.isin?.let {
                                            append(" · $it")
                                        }
                                        folioOrAccountText(
                                            holding.instrument.folioMasked,
                                            holding.accountMasked,
                                        )?.let { append(" · $it") }
                                        holding.panMasked?.let {
                                            append(" · $it")
                                        }
                                        // Match the commit rule exactly:
                                        // a holding with no identity is not
                                        // "covered" by a transaction that
                                        // also has no identity.
                                        val identity =
                                            holding.instrument.identityKey()
                                        val hasTransactions = identity != null &&
                                            identity in txIdentityKeys
                                        append(" · ")
                                        append(
                                            when {
                                                holding.quantity == null ||
                                                    (holding.quantity
                                                        ?.signum() ?: 0) <= 0 ->
                                                    "Cannot be added — units " +
                                                        "unknown or zero, so " +
                                                        "this holding will " +
                                                        "be skipped"
                                                holding.rawFields["openingLot"] == "true" ->
                                                    "Will be added as an " +
                                                        "opening holding"
                                                hasTransactions ->
                                                    "Covered by transactions " +
                                                        "in this statement"
                                                else ->
                                                    "Will be added as an " +
                                                        "opening holding"
                                            },
                                        )
                                    },
                                    style = HfTextStyles.BodySmall.copy(
                                        color = HfColors.MutedSlate,
                                    ),
                                )
                                val extraDetails = buildList {
                                    holding.rawFields["broker_name"]?.takeIf { it.isNotBlank() }?.let {
                                        add(it)
                                    }
                                    holding.rawFields["distrib_mode"]?.takeIf { it.isNotBlank() }?.let {
                                        add(it)
                                    }
                                    holding.rawFields["ucc"]?.takeIf { it.isNotBlank() }?.let {
                                        add("UCC $it")
                                    }
                                    val totalCost = holding.rawFields["total_cost"]?.toBigDecimalOrNull()
                                    if (totalCost != null) {
                                        add("Invested ${totalCost.moneyText(hidden = amountsHidden)}")
                                    } else {
                                        holding.averageCost?.let {
                                            add("Avg cost ${it.moneyText(hidden = amountsHidden)}")
                                        }
                                    }
                                    holding.rawFields["pnl"]?.toBigDecimalOrNull()?.let {
                                        add("P&L ${it.signedMoneyText(hidden = amountsHidden)}")
                                    }
                                    holding.rawFields["return_pct"]?.toBigDecimalOrNull()?.let {
                                        val label = if (amountsHidden) "••••" else "${it.stripTrailingZeros().toPlainString()}%"
                                        add("Return $label")
                                    }
                                    holding.rawFields["ter"]?.toBigDecimalOrNull()?.let {
                                        add("TER ${it.stripTrailingZeros().toPlainString()}%")
                                    }
                                    holding.rawFields["coupon_rate"]?.toBigDecimalOrNull()?.let {
                                        add("Coupon ${it.stripTrailingZeros().toPlainString()}%")
                                    }
                                    holding.rawFields["coupon_frequency"]?.takeIf { it.isNotBlank() }?.let {
                                        add(it)
                                    }
                                    holding.rawFields["maturity_date"]?.takeIf { it.isNotBlank() }?.let {
                                        add("Mat. $it")
                                    }
                                    holding.rawFields["face_value"]?.toBigDecimalOrNull()?.let {
                                        add("FV ${it.moneyText(hidden = amountsHidden)}")
                                    }
                                }
                                if (extraDetails.isNotEmpty()) {
                                    Spacer(Modifier.height(HfSpace.Xs))
                                    Text(
                                        text = extraDetails.joinToString(" · "),
                                        style = HfTextStyles.Caption.copy(
                                            color = HfColors.Secondary,
                                        ),
                                    )
                                }
                                RowFlags(
                                    flags = rowFlags(
                                        confidence = holding.confidence,
                                        warnings = holding.warnings,
                                        mismatch = unitsTimesPriceMismatch(
                                            quantity = holding.quantity,
                                            price = holding.price,
                                            amount = holding.currentValue,
                                            charges = null,
                                            amountsHidden = amountsHidden,
                                            amountLabel = "closing value",
                                        ),
                                    ),
                                )
                            }
                        }
                    }
                }
            }

            if (!showAllHoldings &&
                preview.holdings.size > REVIEW_ROW_CAP
            ) {
                QuietAction(
                    text = "Show all ${preview.holdings.size} holdings",
                    onClick = { showAllHoldings = true },
                )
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
                                    verticalArrangement = Arrangement.spacedBy(HfSpace.Sm),
                                ) {
                                    ApplyAllOption("Keep existing", enabled = !importState.busy) {
                                        HfHaptics.confirm(haptics)
                                        state.applyConflictChoiceToAll(
                                            RowConflictChoice.KEEP_EXISTING,
                                        )
                                    }
                                    ApplyAllOption("Keep both", enabled = !importState.busy) {
                                        HfHaptics.confirm(haptics)
                                        state.applyConflictChoiceToAll(
                                            RowConflictChoice.KEEP_BOTH,
                                        )
                                    }
                                    ApplyAllOption("Replace", enabled = !importState.busy) {
                                        HfHaptics.confirm(haptics)
                                        state.applyConflictChoiceToAll(
                                            RowConflictChoice.REPLACE_EXISTING,
                                        )
                                    }
                                }
                            }
                        }
                        val conflictRows = preview.transactions
                            .filter { it.classification is Classification.Conflict }
                        val shownConflicts = if (showAllConflicts) {
                            conflictRows
                        } else {
                            conflictRows.take(REVIEW_DECISION_CAP)
                        }
                        shownConflicts.forEach { row ->
                                ConflictRowCard(
                                    row = row,
                                    existing = importState.conflictExisting[row.index],
                                    choice = importState.conflictChoices[row.index],
                                    amountsHidden = amountsHidden,
                                    enabled = !importState.busy,
                                onChoice = { choice ->
                                        HfHaptics.confirm(haptics)
                                        state.setConflictChoice(row.index, choice)
                                    },
                                )
                            }
                    }
                }
            }

            if (!showAllConflicts &&
                preview.conflictCount > REVIEW_DECISION_CAP
            ) {
                QuietAction(
                    text = "Show all ${preview.conflictCount} " +
                        "conflict rows (undecided rows keep the " +
                        "existing ledger row)",
                    onClick = { showAllConflicts = true },
                )
            }

            // The depository question: a partly-settled row's
            // unmatched remainder is never auto-imported or silently
            // dropped — Add or Skip per row, and commit stays
            // blocked until each is answered.
            val partlySettled = preview.transactions.filter { row ->
                (row.classification as? Classification.Settled)
                    ?.fullySettled == false
            }
            if (partlySettled.isNotEmpty()) {
                SectionBlock("Unmatched depository remainder") {
                    Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Lg)) {
                        Text(
                            text = "Part of each row below is already " +
                                "counted through a broker trade. The " +
                                "rest is not explained by any trade " +
                                "in your ledger. Choose Add or Skip " +
                                "for the remainder of each row.",
                            color = HfColors.Secondary,
                            style = HfTextStyles.BodySmall,
                        )
                        val shownSettled = if (showAllSettled) {
                            partlySettled
                        } else {
                            partlySettled.take(REVIEW_DECISION_CAP)
                        }
                        shownSettled.forEach { row ->
                            SettledRemainderCard(
                                row = row,
                                answer = importState
                                    .settledRemainderAnswers[row.index],
                                enabled = !importState.busy &&
                                    importState.phase == ImportPhase.PREVIEW,
                                onAnswer = { add ->
                                    HfHaptics.confirm(haptics)
                                    state.setSettledRemainderAnswer(
                                        row.index, add,
                                    )
                                },
                            )
                        }
                    }
                }
            }

            if (!showAllSettled &&
                partlySettled.size > REVIEW_DECISION_CAP
            ) {
                QuietAction(
                    text = "Show all ${partlySettled.size} " +
                        "depository remainder rows",
                    onClick = { showAllSettled = true },
                )
            }

            if (importState.needsReview.isNotEmpty()) {
                SectionBlock("Needs review") {
                    Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Lg)) {
                        Text(
                            text = "Rows that can be fixed: fix the " +
                                "date, quantity or amount, or exclude " +
                                "them. Rows that cannot be fixed are " +
                                "already excluded and never block " +
                                "adding the rest; they are counted " +
                                "as skipped and can be added manually.",
                            color = HfColors.Secondary,
                            style = HfTextStyles.BodySmall,
                        )
                        if (importState.needsReview.any { row ->
                                (importState.reviewEdits[row.index]
                                    ?.included ?: row.fixableByEdit)
                            }
                        ) {
                            Row {
                                ApplyAllOption(
                                        if (importState.needsReview.size == 1) {
                                            "Exclude this row"
                                        } else {
                                            "Exclude all of these rows"
                                        },
                                        enabled = !importState.busy,
                                    ) {
                                    HfHaptics.confirm(haptics)
                                    state.excludeAllNeedsReview()
                                }
                            }
                        }
                        // Fixable (potentially blocking) rows
                        // first, so the cap never hides the only
                        // rows Add is waiting on.
                        val orderedReview = importState.needsReview
                            .sortedBy { if (it.fixableByEdit) 0 else 1 }
                        val shownReview = if (showAllReview) {
                            orderedReview
                        } else {
                            orderedReview.take(REVIEW_DECISION_CAP)
                        }
                        shownReview.forEach { reviewRow ->
                            NeedsReviewCard(
                                reviewRow = reviewRow,
                                edit = importState.reviewEdits[reviewRow.index]
                                    ?: NeedsReviewEdit.from(reviewRow.transaction),
                                amountsHidden = amountsHidden,
                                enabled = !importState.busy,
                                onEdit = { edit ->
                                    state.setReviewEdit(reviewRow.index, edit)
                                },
                            )
                        }
                    }
                }
            }

            if (!showAllReview &&
                importState.needsReview.size > REVIEW_DECISION_CAP
            ) {
                QuietAction(
                    text = "Show all ${importState.needsReview.size} " +
                        "needs-review rows",
                    onClick = { showAllReview = true },
                )
            }

            if (preview.transactions.isNotEmpty()) {
                SectionBlock("Transactions") {
                    SectionCard(
                        contentPadding = PaddingValues(horizontal = HfSpace.Xl, vertical = HfSpace.Sm),
                    ) {
                        val reviewIndexes = remember(importState.needsReview) {
                            importState.needsReview.map { it.index }.toSet()
                        }
                        val excludedIndexes = remember(importState) {
                            importState.excludedIndexes
                        }
                        val shownTransactions = if (showAllTransactions) {
                            preview.transactions
                        } else {
                            preview.transactions.take(REVIEW_ROW_CAP)
                        }
                        shownTransactions.forEachIndexed { index, row ->
                            if (index > 0) Hairline()
                            TransactionRow(
                                row = row,
                                amountsHidden = amountsHidden,
                                // Normal new rows can be rejected
                                // one by one; conflicts and
                                // needs-review rows keep their own
                                // decision controls above.
                                showIncludeToggle =
                                    importState.phase == ImportPhase.PREVIEW &&
                                        row.classification is Classification.New &&
                                        row.index !in reviewIndexes,
                                excluded = row.index in excludedIndexes,
                                toggleEnabled = !importState.busy,
                                onToggleExcluded = {
                                    HfHaptics.confirm(haptics)
                                    state.toggleRowExcluded(row.index)
                                },
                                statusOverride = when {
                                    importState.settledRemainderAnswers[row.index] == true ->
                                        "Partly settled — adding remainder" to
                                            HfColors.Secondary
                                    importState.settledRemainderAnswers[row.index] == false ->
                                        "Partly settled — skipping remainder" to
                                            HfColors.MutedSlate
                                    row.index in excludedIndexes ->
                                        "Excluded by you" to HfColors.MutedSlate
                                    row.classification is Classification.Conflict ->
                                        when (importState.conflictChoices[row.index]) {
                                            RowConflictChoice.KEEP_BOTH ->
                                                "Conflict — keeping both" to
                                                    HfColors.Secondary
                                            RowConflictChoice.REPLACE_EXISTING ->
                                                "Conflict — replacing existing" to
                                                    HfColors.Secondary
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

        }

        if (!showAllTransactions &&
            preview.transactions.size > REVIEW_ROW_CAP &&
            importState.phase == ImportPhase.PREVIEW
        ) {
            QuietAction(
                text = "Show all ${preview.transactions.size} transactions",
                onClick = { showAllTransactions = true },
                modifier = Modifier.padding(horizontal = HfShape.PageMargin),
            )
        }

        if (importState.phase == ImportPhase.PREVIEW) {
            // Unfixable rows never block Add: they start
            // excluded, are skipped on commit, and are counted
            // in the committed message.
            val blockingCount = importState.blockingReviewCount
            val unfixableCount = importState.unfixableReviewCount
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
                // Stage message lives with the Add button, not at the
                // end of the scroll: a failed add (or "already
                // imported") must be visible where the tap happened.
                if (importState.message != null) {
                    Text(
                        text = importState.message!!,
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics {
                                liveRegion = LiveRegionMode.Assertive
                            },
                        color = if (
                            importState.message!!.contains(
                                "could not", ignoreCase = true,
                            )
                        ) {
                            HfColors.LossRose
                        } else {
                            HfColors.Secondary
                        },
                        style = HfTextStyles.BodySmall,
                        textAlign = TextAlign.Center,
                    )
                }
                Text(
                    text = when {
                        importState.blockers.isNotEmpty() ->
                            importState.blockers.joinToString(" ")
                        blockingCount > 0 ->
                            "Fix or exclude $blockingCount " +
                                "needs-review " +
                                (if (blockingCount == 1) {
                                    "row"
                                } else {
                                    "rows"
                                }) +
                                " above before adding."
                        importState.commitCount == 0 ->
                            "Nothing new to add from this statement. " +
                                "Duplicates, skipped and excluded rows " +
                                "stay out of your ledger."
                        unfixableCount > 0 ->
                            "$unfixableCount " +
                                (if (unfixableCount == 1) {
                                    "row cannot"
                                } else {
                                    "rows cannot"
                                }) +
                                " be added from this statement and " +
                                "will be skipped; add " +
                                (if (unfixableCount == 1) "it" else "them") +
                                " manually later. Nothing else is " +
                                "added until you tap Add below."
                        else ->
                            "Nothing is added until you tap Add below. " +
                                "You can undo this import later."
                    },
                    modifier = Modifier.fillMaxWidth(),
                    color = HfColors.MutedSlate,
                    style = HfTextStyles.BodySmall,
                    textAlign = TextAlign.Center,
                )
                val addLabel = importAddLabel(
                    holdings = addHoldingsCount(preview, importState),
                    trades = addTradesCount(preview, importState),
                    replacesTrades = importState.conflictChoices
                        .values.count {
                            it == RowConflictChoice.REPLACE_EXISTING
                        },
                    skipsRemainders = importState
                        .settledRemainderAnswers.values.count { !it },
                    filesStillWaiting = queueWaiting,
                )
                PrimaryButton(
                    text = if (importState.busy) {
                        importState.progressStage ?: "Adding rows"
                    } else {
                        addLabel.line1
                    },
                    clause = if (importState.busy) {
                        null
                    } else {
                        addLabel.clause
                    },
                    onClick = {
                        HfHaptics.confirm(haptics)
                        state.commitImport()
                    },
                    enabled = !importState.busy && importState.commitCount > 0 &&
                        blockingCount == 0 &&
                        importState.blockers.isEmpty(),
                )
                if (onAddMoreFiles != null) {
                    QuietAction(
                        text = "Add more files",
                        contentDescription = "Add more files; they " +
                            "queue behind this review",
                        onClick = onAddMoreFiles,
                    )
                }
                SecondaryButton(
                    text = if (queueWaiting > 0) {
                        "Skip this file, review next"
                    } else {
                        "Discard this review"
                    },
                    onClick = { showDiscardConfirm = true },
                    enabled = !importState.busy,
                )
                if (showDiscardConfirm) {
                    HfDialog(
                        onDismissRequest = {
                            showDiscardConfirm = false
                        },
                        title = "Discard this review?",
                        confirmText = "Discard review",
                        destructive = true,
                        onConfirm = {
                            showDiscardConfirm = false
                            val hadWaiting = queueWaiting > 0
                            state.cancelImport()
                            if (!hadWaiting) onBack()
                        },
                        dismissText = "Keep reviewing",
                    ) {
                        Text(
                            text = "${preview.transactions.size + preview.holdings.size} " +
                                "rows read, nothing added yet. " +
                                "Discarding adds nothing to your ledger.",
                            style = HfTextStyles.BodySmall.copy(
                                color = HfColors.Secondary,
                            ),
                        )
                    }
                }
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
    enabled: Boolean = true,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxHeight()
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(HfShape.SmallRadius))
            .background(if (selected) HfColors.Champagne else Color.Transparent)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton) { onSelect() }
            .semantics { contentDescription = label }
            // Xs horizontal: at 320dp/1.3 each segment is ~74dp;
            // Md padding left "existing" breaking mid-word.
            .padding(horizontal = HfSpace.Xs, vertical = HfSpace.Md),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (selected) HfColors.OnChampagne else HfColors.Secondary,
            style = HfTextStyles.Label,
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
    showIncludeToggle: Boolean = false,
    excluded: Boolean = false,
    toggleEnabled: Boolean = true,
    onToggleExcluded: () -> Unit = {},
) {
    val tx = row.transaction
    val status = statusOverride?.first ?: when (val classification = row.classification) {
        Classification.New -> "New"
        is Classification.Duplicate -> "Duplicate — skipped"
        is Classification.Settled ->
            if (classification.fullySettled) {
                "Settles broker trade — skipped"
            } else {
                "Partly settled — remainder needs answer"
            }
        is Classification.Conflict -> "Conflict — needs decision"
    }
    val statusColor = statusOverride?.second ?: when (row.classification) {
        Classification.New -> HfColors.Ivory
        is Classification.Duplicate -> HfColors.MutedSlate
        is Classification.Settled -> HfColors.MutedSlate
        is Classification.Conflict -> HfColors.LossRose
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = HfSpace.Md)
            .semantics {
                contentDescription = buildString {
                    append("${tx.instrument.name ?: "Transaction"}, $status, ")
                    append("${typeLabel(tx.type, tx.rawType)}, ")
                    append("${tx.tradeDate.dateText()}, ")
                    tx.quantity?.let { append("${it.quantityText()} units, ") }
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
            FitText(
                text = tx.amount.moneyText(hidden = amountsHidden),
                modifier = Modifier.alignByBaseline(),
                style = HfTextStyles.Figure.copy(color = HfColors.Ivory),
                textAlign = TextAlign.End,
            )
        }
        Spacer(Modifier.height(HfSpace.Xs))
        // Everything needed to spot a wrong row before committing:
        // type, date, units, NAV/price, folio/account and person.
        Text(
            text = buildAnnotatedString {
                withStyle(
                    SpanStyle(color = statusColor, fontWeight = FontWeight.Medium),
                ) {
                    append(status)
                }
                append(" · ${typeLabel(tx.type, tx.rawType)}")
                append(" · ${tx.tradeDate.dateText()}")
                tx.quantity?.let { append(" · ${it.quantityText()} units") }
                append(" · ${priceText(tx.price, amountsHidden)}")
                folioOrAccountText(
                    tx.instrument.folioMasked, tx.accountMasked,
                )?.let { append(" · $it") }
                if (tx.panMasked != null) {
                    append(" · ")
                    withStyle(
                        HfTextStyles.MonoCaption.toSpanStyle(),
                    ) {
                        append(tx.panMasked)
                    }
                }
                tx.sourceRow?.let { append(" · statement row $it") }
            },
            style = HfTextStyles.BodySmall.copy(
                color = HfColors.MutedSlate,
            ),
        )
        RowFlags(
            flags = rowFlags(
                confidence = tx.confidence,
                warnings = tx.warnings,
                mismatch = unitsTimesPriceMismatch(
                    quantity = tx.quantity,
                    price = tx.price,
                    amount = tx.amount,
                    charges = tx.charges,
                    amountsHidden = amountsHidden,
                    amountLabel = "amount",
                ),
                extra = (row.classification as? Classification.Duplicate)
                    ?.let { duplicateReasonText(it) }
                    ?: (row.classification as? Classification.Settled)
                        ?.reason,
            ),
        )
        if (showIncludeToggle) {
            Spacer(Modifier.height(HfSpace.Md))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (excluded) {
                        "Excluded from this import"
                    } else {
                        "Include this row"
                    },
                    modifier = Modifier.weight(1f),
                    color = HfColors.Secondary,
                    style = HfTextStyles.BodySmall,
                )
                Spacer(Modifier.width(HfSpace.Lg))
                HomefolioSwitch(
                    checked = !excluded,
                    onCheckedChange = if (toggleEnabled) {
                        { onToggleExcluded() }
                    } else {
                        null
                    },
                    contentDescription = "Include this row in the import",
                )
            }
        }
    }
}


@Composable
private fun ApplyAllOption(
    label: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    // Disabled while a commit is running: changing decisions then
    // would make the screen disagree with what is being added.
    QuietAction(text = label, onClick = onClick, enabled = enabled)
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
/**
 * One partly-settled depository row with its Add/Skip answer for
 * the unmatched remainder. Unanswered blocks commit, so the
 * no-answer state says so plainly.
 */
@Composable
private fun SettledRemainderCard(
    row: ClassifiedTransaction,
    answer: Boolean?,
    enabled: Boolean = true,
    onAnswer: (Boolean) -> Unit,
) {
    val tx = row.transaction
    val settled = row.classification as? Classification.Settled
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
                settled?.let {
                    append(
                        "${it.settledQuantity.quantityText()} of " +
                            "${(it.settledQuantity + it.remainderQuantity).quantityText()} " +
                            "units settle a broker trade already " +
                            "counted. ",
                    )
                    append(
                        "The other ${it.remainderQuantity.quantityText()} " +
                            "units are unmatched.",
                    )
                }
                folioOrAccountText(
                    tx.instrument.folioMasked, tx.accountMasked,
                )?.let { append(" $it.") }
                tx.sourceRow?.let { append(" Statement row $it.") }
            },
            color = HfColors.LossRose,
            style = HfTextStyles.BodySmall,
        )
        Spacer(Modifier.height(HfSpace.Lg))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
                .clip(RoundedCornerShape(HfShape.ControlRadius))
                .border(1.dp, HfColors.Outline, RoundedCornerShape(HfShape.ControlRadius))
                .padding(HfSpace.Xs),
            horizontalArrangement = Arrangement.spacedBy(HfSpace.Xs),
        ) {
            DecisionOption(
                label = "Add remainder",
                enabled = enabled,
                selected = answer == true,
                onSelect = { onAnswer(true) },
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
            DecisionOption(
                label = "Skip remainder",
                enabled = enabled,
                selected = answer == false,
                onSelect = { onAnswer(false) },
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
        }
        Spacer(Modifier.height(HfSpace.Md))
        Text(
            text = when (answer) {
                true -> "Only the unmatched remainder will be " +
                    "added, with unknown cost."
                false -> "The remainder will not be added."
                null -> "No answer yet. Nothing can be added " +
                    "until you choose Add or Skip."
            },
            color = HfColors.MutedSlate,
            style = HfTextStyles.BodySmall,
        )
    }
}

@Composable
private fun ConflictRowCard(
    row: ClassifiedTransaction,
    existing: ExistingTransaction?,
    choice: RowConflictChoice?,
    amountsHidden: Boolean,
    enabled: Boolean = true,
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
                folioOrAccountText(
                    tx.instrument.folioMasked, tx.accountMasked,
                )?.let { append(" $it.") }
                tx.panMasked?.let { append(" $it.") }
                tx.sourceRow?.let { append(" Statement row $it.") }
            },
            color = HfColors.LossRose,
            style = HfTextStyles.BodySmall,
        )
        RowFlags(
            flags = rowFlags(
                confidence = tx.confidence,
                warnings = tx.warnings,
                mismatch = unitsTimesPriceMismatch(
                    quantity = tx.quantity,
                    price = tx.price,
                    amount = tx.amount,
                    charges = tx.charges,
                    amountsHidden = amountsHidden,
                    amountLabel = "amount",
                ),
            ),
        )
        Spacer(Modifier.height(HfSpace.Md))
        Hairline()
        CompareRow(
            label = "On this statement",
            detail = compareDetail(
                type = tx.type,
                rawType = tx.rawType,
                date = tx.tradeDate.dateText(),
                quantity = tx.quantity,
                price = tx.price,
                amountsHidden = amountsHidden,
            ),
            amount = tx.amount,
            amountsHidden = amountsHidden,
        )
        Hairline()
        if (existing != null) {
            CompareRow(
                label = "Already in your ledger",
                detail = compareDetail(
                    type = existing.type,
                    rawType = null,
                    date = existing.tradeDate.dateText(),
                    quantity = existing.quantity,
                    price = existing.price,
                    amountsHidden = amountsHidden,
                ) + listOfNotNull(
                    folioOrAccountText(
                        existing.instrument.folioMasked,
                        existing.accountMasked,
                    ),
                    existing.panMasked,
                ).joinToString("") { " · $it" },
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
                .border(1.dp, HfColors.Outline, RoundedCornerShape(HfShape.ControlRadius))
                .padding(HfSpace.Xs),
            horizontalArrangement = Arrangement.spacedBy(HfSpace.Xs),
        ) {
            DecisionOption(
                label = "Keep existing",
                enabled = enabled,
                selected = choice == RowConflictChoice.KEEP_EXISTING,
                onSelect = { onChoice(RowConflictChoice.KEEP_EXISTING) },
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
            DecisionOption(
                label = "Keep both",
                enabled = enabled,
                selected = choice == RowConflictChoice.KEEP_BOTH,
                onSelect = { onChoice(RowConflictChoice.KEEP_BOTH) },
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
            DecisionOption(
                label = "Replace",
                enabled = enabled,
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

private fun compareDetail(
    type: TxType?,
    rawType: String?,
    date: String,
    quantity: BigDecimal?,
    price: BigDecimal?,
    amountsHidden: Boolean,
): String = buildString {
    append(typeLabel(type, rawType))
    append(" · $date")
    quantity?.let { append(" · ${it.quantityText()} units") }
    append(" · ${priceText(price, amountsHidden)}")
}

@Composable
private fun CompareRow(
    label: String,
    detail: String,
    amount: BigDecimal?,
    amountsHidden: Boolean,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = HfSpace.Md)
            .semantics(mergeDescendants = true) {
                contentDescription = "$label, $detail, " +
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
                text = detail,
                style = HfTextStyles.BodySmall.copy(
                    color = HfColors.MutedSlate,
                ),
            )
        }
        Spacer(Modifier.width(HfSpace.Lg))
        FitText(
            text = amount.moneyText(hidden = amountsHidden),
            modifier = Modifier.alignByBaseline(),
            style = HfTextStyles.Figure.copy(color = HfColors.Ivory),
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
    enabled: Boolean = true,
    onEdit: (NeedsReviewEdit) -> Unit,
) {
    val tx = reviewRow.transaction
    val validation = validateNeedsReviewEdit(tx, edit)
    // The edit fields cover date/quantity/amount only: a negative
    // price or charges value survives any edit and the mapper will
    // still refuse the row at commit, so do not present it as fixable.
    val editCannotFix = !reviewRow.fixableByEdit ||
        reviewRow.reasons.any { reason ->
            val text = reason.lowercase()
            "negative" in text && ("price" in text || "charges" in text)
        }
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
                Spacer(Modifier.height(HfSpace.Xs))
                Text(
                    text = buildString {
                        append(typeLabel(tx.type, tx.rawType))
                        append(" · ${tx.tradeDate.dateText()}")
                        tx.quantity?.let {
                            append(" · ${it.quantityText()} units")
                        }
                        append(" · ${priceText(tx.price, amountsHidden)}")
                        append(
                            " · " + if (amountsHidden) {
                                "amount hidden"
                            } else {
                                tx.amount.moneyText()
                            },
                        )
                        folioOrAccountText(
                            tx.instrument.folioMasked, tx.accountMasked,
                        )?.let { append(" · $it") }
                        tx.panMasked?.let { append(" · $it") }
                        tx.sourceRow?.let { append(" · statement row $it") }
                    },
                    style = HfTextStyles.BodySmall.copy(
                        color = HfColors.MutedSlate,
                    ),
                )
                RowFlags(
                    flags = rowFlags(
                        confidence = tx.confidence,
                        warnings = tx.warnings,
                        mismatch = unitsTimesPriceMismatch(
                            quantity = tx.quantity,
                            price = tx.price,
                            amount = tx.amount,
                            charges = tx.charges,
                            amountsHidden = amountsHidden,
                            amountLabel = "amount",
                        ),
                    ),
                )
            }
            Spacer(Modifier.width(HfSpace.Lg))
            Column(horizontalAlignment = Alignment.End) {
                HomefolioSwitch(
                    checked = edit.included && !editCannotFix,
                    onCheckedChange = if (enabled && !editCannotFix) {
                        { included -> onEdit(edit.copy(included = included)) }
                    } else {
                        null
                    },
                    contentDescription = if (editCannotFix) {
                        "This row cannot be added from this statement"
                    } else {
                        "Include this row in the import"
                    },
                )
                Text(
                    text = if (edit.included && !editCannotFix) {
                        "Included"
                    } else {
                        "Excluded"
                    },
                    color = HfColors.MutedSlate,
                    style = HfTextStyles.Caption,
                )
            }
        }
        if (editCannotFix) {
            Spacer(Modifier.height(HfSpace.Md))
            Text(
                text = "This row cannot be added from this " +
                    "statement, so it is excluded and does not " +
                    "block adding the rest. Add it manually " +
                    "later if it belongs in your ledger.",
                color = HfColors.Secondary,
                style = HfTextStyles.BodySmall,
            )
        } else if (edit.included) {
            Spacer(Modifier.height(HfSpace.Lg))
            EditField(
                label = "Date (dd/mm/yyyy)",
                value = edit.dateText,
                keyboardType = KeyboardType.Number,
                enabled = enabled,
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
                enabled = enabled,
                onValueChange = { onEdit(edit.copy(quantityText = it)) },
            )
            Spacer(Modifier.height(HfSpace.Md))
            EditField(
                label = "Amount (₹)",
                value = edit.amountText,
                keyboardType = KeyboardType.Decimal,
                masked = amountsHidden,
                enabled = enabled,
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
                        text = plainWarning(warning),
                        color = HfColors.Secondary,
                        style = HfTextStyles.BodySmall,
                    )
                }
                Spacer(Modifier.height(HfSpace.Sm))
                Row(verticalAlignment = Alignment.Top) {
                    HfIcon(
                        icon = HfIcons.check,
                        contentDescription = null,
                        tint = HfColors.Secondary,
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
    enabled: Boolean = true,
    onValueChange: (String) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            color = HfColors.Ivory,
            style = HfTextStyles.Label,
        )
        Spacer(Modifier.height(HfSpace.Sm))
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
            visualTransformation = if (masked) {
                PasswordVisualTransformation()
            } else {
                VisualTransformation.None
            },
            textStyle = HfTextStyles.Input.copy(color = HfColors.Ivory,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .semantics { contentDescription = label },
            shape = RoundedCornerShape(HfShape.ControlRadius),
            colors = hfFieldColors(),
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
                ReconciliationStatus.MATCHED -> HfColors.Ivory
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
                FitText(
                    text = reconciliation.difference
                        .signedMoneyText(hidden = amountsHidden),
                    modifier = Modifier.alignByBaseline(),
                    style = HfTextStyles.Figure.copy(color = if (reconciliation.status ==
                            ReconciliationStatus.DIFFERS
                        ) {
                            HfColors.LossRose
                        } else {
                            HfColors.Ivory
                        }),
                    textAlign = TextAlign.End,
                )
            }
            Text(
                text = if (reconciliation.difference == null) {
                    "The difference cannot be worked out because one " +
                        "total was not stated. Ledger values use the " +
                        "statement's own prices, so a price move " +
                        "cannot create a difference."
                } else {
                    "Difference is your ledger minus the statement. " +
                        "Ledger values use the statement's own " +
                        "prices, so a price move cannot create a " +
                        "difference."
                },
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
                        FitText(
                            // Value difference when known; otherwise
                            // the signed unit difference, never a bare
                            // dash that hides how far off it is.
                            text = when {
                                line.valueDifference != null ->
                                    line.valueDifference
                                        .signedMoneyText(hidden = amountsHidden)
                                line.quantityDifference != null ->
                                    signedQuantityText(
                                        line.quantityDifference,
                                    ) + " units"
                                else -> "—"
                            },
                            modifier = Modifier.alignByBaseline(),
                            style = HfTextStyles.Figure.copy(color = HfColors.LossRose),
                            textAlign = TextAlign.End,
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
        val notComparable = reconciliation.lines.count {
            !it.differs && it.quantityDifference == null &&
                it.valueDifference == null
        }
        if (notComparable > 0) {
            Spacer(Modifier.height(HfSpace.Sm))
            Text(
                text = "$notComparable " +
                    (if (notComparable == 1) {
                        "holding could"
                    } else {
                        "holdings could"
                    }) +
                    " not be compared because the statement or " +
                    "ledger quantity or value was not stated.",
                color = HfColors.MutedSlate,
                style = HfTextStyles.BodySmall,
            )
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

/** Parser warnings in plain language: no codes, no shouting. */
private fun plainWarning(warning: String): String {
    var text = warning.trim()
        .removePrefix("Warning:").removePrefix("WARNING:").trim()
        .replace('_', ' ')
    val known = listOf(
        "unrecognised" to "not recognised",
        "unrecognized" to "not recognised",
        "isin" to "ISIN",
        "pan" to "PAN",
        "cas" to "CAS",
    )
    known.forEach { (from, to) ->
        text = text.replace(Regex("(?i)\\b$from\\b"), to)
    }
    text = text.replace(
        Regex("(?i)\\bunits x (NAV|price)\\b"),
    ) {
        "units × " + if (it.groupValues[1].equals("nav", true)) {
            "NAV"
        } else {
            "price"
        }
    }
    if (text.isNotEmpty()) {
        text = text.replaceFirstChar { it.uppercase() }
        if (!text.endsWith(".")) text += "."
    }
    return text
}

/** Same threshold the mapper uses to mark a row unreconciled. */
private const val LOW_CONFIDENCE = 0.8

private fun typeLabel(type: TxType?, rawType: String?): String = when (type) {
    TxType.BUY -> "Buy"
    TxType.SELL -> "Sell"
    TxType.PURCHASE -> "Purchase"
    TxType.REDEMPTION -> "Redemption"
    TxType.SWITCH_IN -> "Switch in"
    TxType.SWITCH_OUT -> "Switch out"
    TxType.TRANSFER_IN -> "Transfer in"
    TxType.TRANSFER_OUT -> "Transfer out"
    TxType.DIVIDEND -> "Dividend"
    TxType.DIVIDEND_REINVEST -> "Dividend reinvested"
    TxType.INTEREST -> "Interest"
    TxType.CHARGE -> "Charge"
    TxType.CORPORATE_ACTION -> "Corporate action"
    null -> rawType?.takeIf { it.isNotBlank() }
        ?.let { "Type not recognised ($it)" }
        ?: "Type not recognised"
}

/** NAV/price per unit; masked with amounts, unknown never zero. */
private fun priceText(price: BigDecimal?, amountsHidden: Boolean): String =
    when {
        price == null -> "NAV not stated"
        amountsHidden -> "NAV hidden"
        else -> "NAV ₹${price.quantityText()}"
    }

private fun folioOrAccountText(
    folioMasked: String?,
    accountMasked: String?,
): String? = when {
    folioMasked != null -> "Folio $folioMasked"
    accountMasked != null -> "Account $accountMasked"
    else -> null
}

private fun signedQuantityText(value: BigDecimal): String = when {
    value.signum() > 0 -> "+${value.quantityText()}"
    value.signum() < 0 -> "−${value.abs().quantityText()}"
    else -> "0"
}

/**
 * Units × NAV/price against the stated amount, when all three are
 * present. Tolerance matches edit validation (₹2 or 1%), plus stated
 * charges, so a net-of-charges amount is not flagged as an error.
 */
private fun unitsTimesPriceMismatch(
    quantity: BigDecimal?,
    price: BigDecimal?,
    amount: BigDecimal?,
    charges: BigDecimal?,
    amountsHidden: Boolean,
    amountLabel: String,
): String? {
    if (quantity == null || price == null || amount == null) return null
    if (quantity.signum() <= 0 || price.signum() <= 0 ||
        amount.signum() <= 0
    ) {
        return null
    }
    val expected = quantity.multiply(price)
    val tolerance = maxOf(
        BigDecimal("2"), amount.multiply(BigDecimal("0.01")),
    ) + (charges?.takeIf { it.signum() > 0 } ?: BigDecimal.ZERO)
    if (expected.subtract(amount).abs() <= tolerance) return null
    return if (amountsHidden) {
        "Units × NAV does not match the $amountLabel — check this " +
            "row against the statement."
    } else {
        "Units × NAV is ${expected.moneyText()}, but the " +
            "$amountLabel is ${amount.moneyText()} — check this row " +
            "against the statement."
    }
}

/** Why a duplicate is skipped, in plain words (no source codes). */
private fun duplicateReasonText(
    duplicate: Classification.Duplicate,
): String = when {
    duplicate.existingId.startsWith("batch:") ->
        "Same row appears earlier in this statement, so this copy " +
            "will not be added again."
    "external id" in duplicate.reason.lowercase() ->
        "Already in your ledger with the same trade id, so it will " +
            "not be added again."
    else ->
        "Already in your ledger with the same date, type, units, " +
            "NAV and amount, so it will not be added again."
}

/** Per-row flags: low confidence, parser warnings, mismatch, extra. */
private fun rowFlags(
    confidence: Double,
    warnings: List<String>,
    mismatch: String?,
    extra: String? = null,
): List<String> = buildList {
    if (confidence < LOW_CONFIDENCE) {
        add(
            "Read with low confidence " +
                "(${(confidence * 100).roundToInt()}%) — check date, " +
                "units, NAV and amount against the statement.",
        )
    }
    warnings.distinct().forEach { add(plainWarning(it)) }
    mismatch?.let { add(it) }
    extra?.let { add(it) }
}

@Composable
private fun RowFlags(flags: List<String>) {
    flags.forEach { flag ->
        Spacer(Modifier.height(HfSpace.Xs))
        Row(verticalAlignment = Alignment.Top) {
            HfIcon(
                icon = HfIcons.alert,
                contentDescription = null,
                tint = HfColors.LossRose,
            )
            Spacer(Modifier.width(HfSpace.Sm))
            Text(
                text = flag,
                modifier = Modifier.weight(1f),
                color = HfColors.Secondary,
                style = HfTextStyles.BodySmall,
            )
        }
    }
}


/**
 * Holdings/trades split for the Add button (§6.1) in the
 * per-file review model: trades are inserted transaction rows,
 * holdings are the distinct instruments they touch plus opening
 * holdings from the snapshot (same opening-lot rule commit
 * uses, mirrored in ImportUiState.commitCount).
 */
private fun openingHoldingsCount(
    preview: com.homefolio.ingest.ImportPreview,
): Int {
    val txIdentityKeys = preview.transactions
        .mapNotNull { it.transaction.instrument.identityKey() }
        .toSet()
    return preview.holdings.count { holding ->
        val identity = holding.instrument.identityKey()
        identity != null &&
            (holding.rawFields["openingLot"] == "true" ||
                identity !in txIdentityKeys) &&
            (holding.quantity?.signum() ?: 0) > 0
    }
}

private fun addTradesCount(
    preview: com.homefolio.ingest.ImportPreview,
    importState: com.homefolio.app.ui.state.ImportUiState,
): Int = (importState.commitCount - openingHoldingsCount(preview))
    .coerceAtLeast(0)

private fun addHoldingsCount(
    preview: com.homefolio.ingest.ImportPreview,
    importState: com.homefolio.app.ui.state.ImportUiState,
): Int {
    val keys = mutableSetOf<String>()
    val txIdentityKeys = preview.transactions
        .mapNotNull { it.transaction.instrument.identityKey() }
        .toSet()
    preview.holdings.forEach { holding ->
        val identity = holding.instrument.identityKey()
        if (identity != null &&
            (holding.rawFields["openingLot"] == "true" ||
                identity !in txIdentityKeys) &&
            (holding.quantity?.signum() ?: 0) > 0
        ) {
            keys += identity
        }
    }
    preview.transactions.forEach { row ->
        val included = when (val c = row.classification) {
            Classification.New ->
                row.index !in importState.excludedIndexes
            is Classification.Conflict ->
                importState.conflictChoices[row.index] ==
                    RowConflictChoice.KEEP_BOTH ||
                    importState.conflictChoices[row.index] ==
                    RowConflictChoice.REPLACE_EXISTING
            is Classification.Settled ->
                importState.settledRemainderAnswers[row.index] == true
            else -> false
        }
        if (included) {
            val instrument = row.transaction.instrument
            keys += instrument.identityKey()
                ?: instrument.isin
                ?: instrument.symbol
                ?: instrument.name
                ?: "row-${row.index}"
        }
    }
    importState.needsReview.forEach { row ->
        val edit = importState.reviewEdits[row.index]
        if (row.fixableByEdit && edit?.included == true &&
            validateNeedsReviewEdit(row.transaction, edit).isValid
        ) {
            val instrument = row.transaction.instrument
            keys += instrument.identityKey()
                ?: instrument.isin
                ?: instrument.symbol
                ?: instrument.name
                ?: "review-${row.index}"
        }
    }
    return keys.size
}
