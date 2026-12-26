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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.homefolio.app.data.importing.StatementIdentityResolver
import com.homefolio.app.data.repository.ImportBatch
import com.homefolio.app.data.repository.ImportBatchStatus
import com.homefolio.app.ui.components.ArchMark
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.hfEntrance
import com.homefolio.app.ui.components.HeroCard
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfFigureStyles
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.HfType
import com.homefolio.app.ui.components.PrimaryButton
import com.homefolio.app.ui.components.ScreenHeader
import com.homefolio.app.ui.components.SecondaryButton
import com.homefolio.app.ui.components.SectionCard
import com.homefolio.app.ui.components.SectionTitle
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
        AlertDialog(
            onDismissRequest = { state.cancelPasswordPrompt() },
            containerColor = HfColors.Raised,
            shape = RoundedCornerShape(16.dp),
            title = {
                Text(
                    text = "Statement password",
                    color = HfColors.Ivory,
                    fontFamily = HfType.Display,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 20.sp,
                    lineHeight = 24.sp,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(
                        text = "${current.fileName} is password-protected. " +
                            "The password is used on this phone only and " +
                            "never leaves it.",
                        color = HfColors.Secondary,
                        fontFamily = HfType.Body,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = {
                            Text(
                                text = "PDF password",
                                fontFamily = HfType.Body,
                                fontSize = 14.sp,
                            )
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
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
                            .heightIn(min = 56.dp),
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = HfShape.MinTouchTarget)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(role = Role.Checkbox) {
                                rememberPassword = !rememberPassword
                            }
                            .semantics {
                                contentDescription =
                                    "Remember password on this phone, encrypted"
                            }
                            .padding(end = 8.dp),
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
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Remember on this phone (encrypted, " +
                                "deletable in Privacy)",
                            color = HfColors.Secondary,
                            fontFamily = HfType.Body,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                        )
                    }
                    if (current.error != null) {
                        Text(
                            text = current.error,
                            color = HfColors.LossRose,
                            fontFamily = HfType.Body,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        state.submitImportPassword(
                            password.toCharArray(),
                            rememberPassword,
                        )
                        password = ""
                    },
                    enabled = password.isNotEmpty() && !current.busy,
                    modifier = Modifier.heightIn(min = HfShape.MinTouchTarget),
                ) {
                    Text(
                        text = if (current.busy) "Opening…" else "Open statement",
                        color = HfColors.Champagne,
                        fontFamily = HfType.Body,
                        fontWeight = FontWeight.Medium,
                        fontSize = 14.sp,
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { state.cancelPasswordPrompt() },
                    modifier = Modifier.heightIn(min = HfShape.MinTouchTarget),
                ) {
                    Text(
                        text = "Cancel",
                        color = HfColors.Secondary,
                        fontFamily = HfType.Body,
                        fontSize = 14.sp,
                    )
                }
            },
        )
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
                    .hfEntrance()
                    .padding(horizontal = HfShape.PageMargin, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                HeroCard(contentPadding = PaddingValues(20.dp)) {
                    ArchMark(modifier = Modifier.size(36.dp))
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = "Import a statement",
                        color = HfColors.Ivory,
                        fontFamily = HfType.Display,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 24.sp,
                        lineHeight = 28.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "CAMS, KFintech or MFCentral CAS, NSDL/CDSL CAS, " +
                            "or a Zerodha, Groww, Kuvera or Upstox export " +
                            "(PDF, CSV or XLSX). Read on this phone; you " +
                            "review every row before anything is added.",
                        color = HfColors.Secondary,
                        fontFamily = HfType.Body,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                    )
                    Spacer(Modifier.height(16.dp))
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
                    SectionCard {
                        Text(
                            text = importState.message!!,
                            color = HfColors.Secondary,
                            fontFamily = HfType.Body,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                        )
                    }
                }

                SectionTitle("Import history")
                if (batches.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        ArchMark(modifier = Modifier.size(44.dp))
                        Spacer(Modifier.height(16.dp))
                        Text(
                            text = "No imports yet",
                            color = HfColors.Ivory,
                            fontFamily = HfType.Display,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 20.sp,
                            lineHeight = 24.sp,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "Statements you commit will appear here, " +
                                "and each one can be undone.",
                            color = HfColors.Secondary,
                            fontFamily = HfType.Body,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(20.dp))
                        SecondaryButton(
                            text = "Choose statement file",
                            onClick = launchPicker,
                            enabled = !importState.busy,
                        )
                    }
                } else {
                    SectionCard(
                        contentPadding = PaddingValues(
                            horizontal = 20.dp,
                            vertical = 4.dp,
                        ),
                    ) {
                        // Summary figure: what imports have added so far.
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 16.dp)
                                .semantics(mergeDescendants = true) {
                                    contentDescription =
                                        "$addedTotal transactions added from " +
                                        "${committed.size} committed imports"
                                },
                            verticalAlignment = Alignment.Bottom,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Transactions added",
                                    color = HfColors.MutedSlate,
                                    fontFamily = HfType.Body,
                                    fontSize = 14.sp,
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = "$addedTotal",
                                    style = HfFigureStyles.Serif.copy(
                                        color = HfColors.Ivory,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 32.sp,
                                        lineHeight = 36.sp,
                                    ),
                                )
                            }
                            Spacer(Modifier.width(16.dp))
                            Text(
                                text = "from ${committed.size} committed " +
                                    if (committed.size == 1) "import" else "imports",
                                color = HfColors.Secondary,
                                fontFamily = HfType.Body,
                                fontSize = 14.sp,
                                lineHeight = 20.sp,
                                textAlign = TextAlign.End,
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
                Spacer(Modifier.height(8.dp))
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
            .padding(vertical = 16.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .semantics {
                    contentDescription = "$sourceLabel import, $statusText, " +
                        "${batch.insertedCount} transactions added"
                },
        ) {
            Text(
                text = batch.fileName ?: "$sourceLabel statement",
                color = HfColors.Ivory,
                fontFamily = HfType.Body,
                fontWeight = FontWeight.Medium,
                fontSize = 16.sp,
                lineHeight = 20.sp,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = buildAnnotatedString {
                    append(sourceLabel)
                    if (batch.panMasked != null) {
                        append(" · ")
                        withStyle(
                            SpanStyle(fontFamily = HfType.Mono, fontSize = 12.sp),
                        ) {
                            append(batch.panMasked)
                        }
                    }
                    append(" · ${batch.createdAt.instantText()}")
                },
                style = HfFigureStyles.Sans.copy(
                    color = HfColors.MutedSlate,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                ),
            )
            Spacer(Modifier.height(4.dp))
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
                style = HfFigureStyles.Sans.copy(
                    color = HfColors.Secondary,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                ),
            )
        }
        if (batch.status == ImportBatchStatus.COMMITTED) {
            Spacer(Modifier.width(12.dp))
            Text(
                text = "Undo",
                modifier = Modifier
                    .heightIn(min = HfShape.MinTouchTarget)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(role = Role.Button, enabled = !busy) { onUndo() }
                    .semantics {
                        contentDescription =
                            "Undo ${batch.fileName ?: sourceLabel} import"
                    }
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                color = if (busy) HfColors.MutedSlate else HfColors.LossRose,
                fontFamily = HfType.Body,
                fontWeight = FontWeight.Medium,
                fontSize = 14.sp,
            )
        }
    }
}

