package com.homefolio.app.feature.inbox

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.homefolio.app.data.importing.StatementIdentityResolver
import com.homefolio.app.data.repository.ImportBatch
import com.homefolio.app.data.repository.ImportBatchStatus
import com.homefolio.app.ui.components.ArchMark
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HeroCard
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfDialog
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.HfSpace
import com.homefolio.app.ui.components.HfTabularFigures
import com.homefolio.app.ui.components.HfTextStyles
import com.homefolio.app.ui.components.PrimaryButton
import com.homefolio.app.ui.components.ScreenHeader
import com.homefolio.app.ui.components.SecondaryButton
import com.homefolio.app.ui.components.SectionBlock
import com.homefolio.app.ui.components.SectionCard
import com.homefolio.app.ui.components.hfEntrance
import com.homefolio.app.ui.state.HomefolioStateHolder
import com.homefolio.app.ui.state.ImportPhase
import com.homefolio.app.ui.state.instantText

/** Statement mime types offered in the system file picker. */
val STATEMENT_MIME_TYPES = arrayOf(
    "application/pdf",
    "text/csv",
    "text/comma-separated-values",
    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "application/octet-stream",
)

/**
 * File-picker + password-dialog host shared by Inbox and first-run.
 * [onReviewReady] fires once a parsed preview is waiting in the state
 * holder; the shell then navigates to Import review.
 */
@Composable
fun StatementImportHost(
    state: HomefolioStateHolder,
    onReviewReady: () -> Unit,
    content: @Composable (launchPicker: () -> Unit) -> Unit,
) {
    val importState by state.importState.collectAsState()
    val prompt by state.passwordPrompt.collectAsState()
    val haptics = LocalHapticFeedback.current
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) state.importPickedFile(uri)
    }
    LaunchedEffect(importState.phase) {
        if (importState.phase == ImportPhase.PREVIEW) onReviewReady()
    }
    content { launcher.launch(STATEMENT_MIME_TYPES) }

    prompt?.let { current ->
        var password by remember(current.fileName) { mutableStateOf("") }
        var rememberPassword by remember(current.fileName) { mutableStateOf(false) }
        HfDialog(
            onDismissRequest = { state.cancelPasswordPrompt() },
            title = "Statement password",
            confirmText = if (current.busy) "Opening…" else "Open",
            onConfirm = {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                state.submitImportPassword(
                    password.toCharArray(),
                    rememberPassword,
                )
                password = ""
            },
            confirmEnabled = password.isNotEmpty() && !current.busy,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Lg)) {
                Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Xs)) {
                    // A 60+ char statement filename gets its own line,
                    // middle-ellipsised so the extension survives; it
                    // must not break mid-token inside the sentence.
                    Text(
                        text = current.fileName,
                        color = HfColors.Ivory,
                        style = HfTextStyles.MonoCaption,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "This statement is password-protected. " +
                            "The password is used on this phone only and " +
                            "never leaves it.",
                        color = HfColors.Secondary,
                        style = HfTextStyles.BodySmall,
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Sm)) {
                    Text(
                        text = "PDF password",
                        color = HfColors.Ivory,
                        style = HfTextStyles.Label.copy(
                            fontWeight = FontWeight.SemiBold,
                        ),
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        singleLine = true,
                        textStyle = HfTextStyles.CardTitle.copy(
                            fontWeight = FontWeight.Normal,
                            color = HfColors.Ivory,
                        ),
                        shape = RoundedCornerShape(HfShape.ControlRadius),
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                        ),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = HfColors.Background,
                            unfocusedContainerColor = HfColors.Background,
                            focusedTextColor = HfColors.Ivory,
                            unfocusedTextColor = HfColors.Ivory,
                            focusedBorderColor = HfColors.Champagne,
                            unfocusedBorderColor = HfColors.Hairline,
                            focusedLabelColor = HfColors.Champagne,
                            unfocusedLabelColor = HfColors.MutedSlate,
                            cursorColor = HfColors.Champagne,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                        .semantics { contentDescription = "PDF password" },
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .offset(x = (-12).dp)
                        .heightIn(min = HfShape.MinTouchTarget)
                        .clip(RoundedCornerShape(HfShape.ControlRadius))
                        .clickable(role = Role.Checkbox) {
                            rememberPassword = !rememberPassword
                        }
                        .semantics {
                            contentDescription =
                                "Remember password on this phone, encrypted"
                        }
                        .padding(end = HfSpace.Sm),
                ) {
                    Checkbox(
                        checked = rememberPassword,
                        onCheckedChange = { rememberPassword = it },
                        colors = CheckboxDefaults.colors(
                            checkedColor = HfColors.Champagne,
                            checkmarkColor = HfColors.OnChampagne,
                            uncheckedColor = HfColors.MutedSlate,
                        ),
                    )
                    Spacer(Modifier.width(HfSpace.Sm))
                    Text(
                        text = "Remember on this phone (encrypted, " +
                            "deletable in Privacy)",
                        modifier = Modifier.weight(1f),
                        color = HfColors.Secondary,
                        style = HfTextStyles.BodySmall,
                    )
                }
                if (current.error != null) {
                    Text(
                        text = current.error,
                        color = HfColors.LossRose,
                        style = HfTextStyles.BodySmall,
                    )
                }
            }
        }
    }
}

/**
 * Inbox: pick a real statement, review before anything is added, and
 * see every past import with its undo. History is persisted in Room,
 * so it survives restart.
 *
 * Unslop direction: the arch-topped import hero is the bright moment;
 * history below is a quiet ledger under a summary figure.
 */
@Composable
fun InboxScreen(
    state: HomefolioStateHolder,
    onReviewReady: () -> Unit,
) {
    val importState by state.importState.collectAsState()
    val batches by state.importBatches.collectAsState()
    val haptics = LocalHapticFeedback.current
    val committed = batches.filter { it.status == ImportBatchStatus.COMMITTED }
    val addedTotal = committed.sumOf { it.insertedCount }

    StatementImportHost(state = state, onReviewReady = onReviewReady) { launchPicker ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(HfColors.Background),
        ) {
            ScreenHeader(title = "Inbox")
            Hairline()
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = HfShape.PageMargin, vertical = HfSpace.Xl),
            ) {
                HeroCard(modifier = Modifier.hfEntrance()) {
                    ArchMark(modifier = Modifier.size(HfShape.ArchMarkMedium))
                    Spacer(Modifier.height(HfSpace.Lg))
                    Text(
                        text = "Import a statement",
                        color = HfColors.Ivory,
                        style = HfTextStyles.ScreenTitle,
                    )
                    Spacer(Modifier.height(HfSpace.Sm))
                    Text(
                        text = "CAMS, KFintech or MFCentral CAS, NSDL/CDSL CAS, " +
                            "or a Zerodha, Groww, Kuvera or Upstox export " +
                            "(PDF, CSV or XLSX). Read on this phone; you " +
                            "review every row before anything is added.",
                        color = HfColors.Secondary,
                        style = HfTextStyles.BodySmall,
                    )
                    Spacer(Modifier.height(HfSpace.Lg))
                    PrimaryButton(
                        text = if (importState.busy) {
                            "Reading statement…"
                        } else {
                            "Choose statement file"
                        },
                        onClick = launchPicker,
                        enabled = !importState.busy,
                    )
                }

                if (importState.message != null &&
                    importState.phase != ImportPhase.PREVIEW
                ) {
                    Spacer(Modifier.height(HfSpace.SectionGap))
                    SectionCard(modifier = Modifier.hfEntrance(delayMillis = 40)) {
                        Text(
                            text = importState.message!!,
                            color = HfColors.Secondary,
                            style = HfTextStyles.BodySmall,
                        )
                    }
                }

                SectionBlock("Import history") {
                    if (batches.isEmpty()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .hfEntrance(delayMillis = 120)
                                .padding(vertical = HfSpace.Xxl),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            ArchMark(modifier = Modifier.size(HfShape.ArchMarkMedium))
                            Spacer(Modifier.height(HfSpace.Lg))
                            Text(
                                text = "No imports yet",
                                color = HfColors.Ivory,
                                style = HfTextStyles.SectionTitle,
                                textAlign = TextAlign.Center,
                            )
                            Spacer(Modifier.height(HfSpace.Sm))
                            Text(
                                text = "Statements you commit will appear here, " +
                                    "and each one can be undone.",
                                color = HfColors.Secondary,
                                style = HfTextStyles.BodySmall,
                                textAlign = TextAlign.Center,
                            )
                            Spacer(Modifier.height(HfSpace.Xl))
                            SecondaryButton(
                                text = "Choose statement file",
                                onClick = launchPicker,
                                enabled = !importState.busy,
                            )
                        }
                    } else {
                        SectionCard(
                            modifier = Modifier.hfEntrance(delayMillis = 120),
                            contentPadding = PaddingValues(
                                horizontal = HfSpace.Xl,
                                vertical = HfSpace.Sm,
                            ),
                        ) {
                            // Summary figure: what imports have added so far.
                            // Caption under the figure, one left edge:
                            // a side caption wraps against a large
                            // count and drags the baseline with it.
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = HfSpace.Md)
                                    .semantics(mergeDescendants = true) {
                                        contentDescription =
                                            "$addedTotal transactions added from " +
                                            "${committed.size} committed imports"
                                    },
                            ) {
                                Text(
                                    text = "Transactions added",
                                    color = HfColors.MutedSlate,
                                    style = HfTextStyles.BodySmall,
                                )
                                Spacer(Modifier.height(HfSpace.Xs))
                                Text(
                                    text = "$addedTotal",
                                    style = HfTextStyles.FigureLarge.copy(color = HfColors.Ivory),
                                    softWrap = false,
                                )
                                Spacer(Modifier.height(HfSpace.Xs))
                                Text(
                                    text = "from ${committed.size} committed " +
                                        if (committed.size == 1) "import" else "imports",
                                    color = HfColors.Secondary,
                                    style = HfTextStyles.BodySmall,
                                )
                            }
                            batches.forEach { batch ->
                                Hairline()
                                ImportHistoryRow(
                                    batch = batch,
                                    busy = importState.busy,
                                    onUndo = {
                                        haptics.performHapticFeedback(
                                            HapticFeedbackType.LongPress,
                                        )
                                        state.undoImportBatch(batch.id)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** One past import as a ledger row; status is quiet text, never a pill. */
@Composable
private fun ImportHistoryRow(
    batch: ImportBatch,
    busy: Boolean,
    onUndo: () -> Unit,
) {
    val sourceLabel = StatementIdentityResolver.sourceLabel(batch.source)
    val statusText = when (batch.status) {
        ImportBatchStatus.COMMITTED -> "Committed"
        ImportBatchStatus.UNDONE -> "Undone"
        ImportBatchStatus.PREVIEW -> "In review"
    }
    val statusColor = when (batch.status) {
        ImportBatchStatus.COMMITTED -> HfColors.Champagne
        ImportBatchStatus.UNDONE -> HfColors.MutedSlate
        ImportBatchStatus.PREVIEW -> HfColors.Ivory
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = HfSpace.Md),
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .alignByBaseline()
                .semantics {
                    contentDescription = "$sourceLabel import, $statusText, " +
                        "${batch.insertedCount} transactions added"
                },
        ) {
            Text(
                text = batch.fileName ?: "$sourceLabel statement",
                color = HfColors.Ivory,
                style = HfTextStyles.CardTitle,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(HfSpace.Xs))
            Text(
                text = buildAnnotatedString {
                    append(sourceLabel)
                    if (batch.panMasked != null) {
                        append(" · ")
                        withStyle(
                            HfTextStyles.MonoCaption.toSpanStyle(),
                        ) {
                            append(batch.panMasked)
                        }
                    }
                    append(" · ${batch.createdAt.instantText()}")
                },
                style = HfTextStyles.BodySmall.copy(
                    fontFeatureSettings = HfTabularFigures,
                    color = HfColors.MutedSlate,
                ),
            )
            Spacer(Modifier.height(HfSpace.Xs))
            Text(
                text = buildAnnotatedString {
                    withStyle(
                        SpanStyle(color = statusColor, fontWeight = FontWeight.Medium),
                    ) {
                        append(statusText)
                    }
                    append(
                        " · ${batch.insertedCount} added · " +
                            "${batch.duplicateCount} duplicate · " +
                            "${batch.conflictCount} conflict",
                    )
                },
                style = HfTextStyles.BodySmall.copy(
                    fontFeatureSettings = HfTabularFigures,
                    color = HfColors.Secondary,
                ),
            )
        }
        if (batch.status == ImportBatchStatus.COMMITTED) {
            Text(
                text = "Undo",
                modifier = Modifier
                    .width(56.dp)
                    .alignByBaseline()
                    .clip(RoundedCornerShape(HfShape.ControlRadius))
                    .clickable(role = Role.Button, enabled = !busy) { onUndo() }
                    .semantics {
                        contentDescription =
                            "Undo ${batch.fileName ?: sourceLabel} import"
                    }
                    .padding(
                        start = HfSpace.Md,
                        top = HfSpace.Lg,
                        bottom = HfSpace.Lg,
                        end = 0.dp,
                    ),
                color = if (busy) HfColors.MutedSlate else HfColors.LossRose,
                style = HfTextStyles.Label,
                textAlign = TextAlign.End,
                softWrap = false,
            )
        } else {
            // Same 56dp slot Undo occupies (its width is fixed
            // above), so the column wrap point is identical
            // whatever the status or font scale.
            Spacer(Modifier.width(56.dp))
        }
    }
}

