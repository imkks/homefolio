package com.homefolio.app.feature.inbox

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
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
import com.homefolio.app.data.importing.CAS_PASSWORD_HINT
import com.homefolio.app.data.importing.SavedColumnMappingSummary
import com.homefolio.app.data.importing.maskMapperSample
import com.homefolio.app.data.importing.maskMapperText
import com.homefolio.app.data.importing.StatementIdentityResolver
import com.homefolio.app.data.repository.ImportBatch
import com.homefolio.app.data.repository.ImportBatchStatus
import com.homefolio.app.ui.components.DoubleArchMark
import com.homefolio.app.ui.components.HfHaptics
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HeroCard
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.hfFieldColors
import com.homefolio.app.ui.components.HfDialog
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.HfSpace
import com.homefolio.app.ui.components.HfTabularFigures
import com.homefolio.app.ui.components.HfTextStyles
import com.homefolio.app.ui.components.HfChip
import com.homefolio.app.ui.components.PrimaryButton
import com.homefolio.app.ui.components.QuietAction
import com.homefolio.app.ui.components.SecondaryButton
import com.homefolio.app.ui.components.SectionBlock
import com.homefolio.app.ui.components.SectionCard
import com.homefolio.app.ui.components.hfEntrance
import com.homefolio.app.ui.state.ColumnMappingPromptState
import com.homefolio.app.ui.state.HomefolioStateHolder
import com.homefolio.app.ui.state.ImportFormatOverride
import com.homefolio.app.ui.state.QueuedImport
import com.homefolio.app.ui.state.QueuedImportStatus
import com.homefolio.app.ui.state.shareText
import com.homefolio.app.ui.state.ImportPhase
import com.homefolio.app.ui.state.SheetChoicePromptState
import com.homefolio.app.ui.state.instantText
import com.homefolio.ingest.AmountBasis
import com.homefolio.ingest.DateOrder
import com.homefolio.ingest.MappedField
import com.homefolio.ingest.MappedFileKind
import com.homefolio.ingest.TypeSource

/** Statement mime types offered in the system file picker. */
val STATEMENT_MIME_TYPES = arrayOf(
    "application/pdf",
    // Registrars/brokers and mail apps mislabel attachments in every
    // direction; format is detected by content after picking, so the
    // picker must not hide a real statement behind a wrong mime type.
    "application/x-pdf",
    "text/csv",
    "text/comma-separated-values",
    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "application/zip",
    "application/x-zip-compressed",
    "application/octet-stream",
    "binary/octet-stream",
    "application/json",
    "text/plain",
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
    onManualEntry: (() -> Unit)? = null,
    content: @Composable (launchPicker: () -> Unit) -> Unit,
) {
    val importState by state.importState.collectAsState()
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isEmpty()) {
            state.cancelReadAgainExpectation()
        } else if (uris.size == 1) {
            state.importPickedFile(uris.single())
        } else {
            state.importPickedFiles(uris)
        }
    }
    // Fire only on the transition into PREVIEW: composing
    // this host with a preview already staged (Back from
    // review to Inbox/first-run) must not bounce straight
    // back into review — Inbox offers Open review instead.
    var previousPhase by remember {
        mutableStateOf<ImportPhase?>(null)
    }
    LaunchedEffect(importState.phase) {
        if (previousPhase != null &&
            previousPhase != ImportPhase.PREVIEW &&
            importState.phase == ImportPhase.PREVIEW
        ) {
            onReviewReady()
        }
        previousPhase = importState.phase
    }
    content { launcher.launch(STATEMENT_MIME_TYPES) }
    ImportPromptDialogs(state = state, onManualEntry = onManualEntry)
}

/**
 * Password / sheet-choice / column-mapping dialogs for the
 * current import file. Hosted by first-run and Inbox via
 * [StatementImportHost] AND by Import review: a queued next
 * file can demand a password while the user is on the review
 * screen, where previously no host existed and the prompt
 * never appeared ("Review next file" -> nothing to review).
 */
@Composable
fun ImportPromptDialogs(
    state: HomefolioStateHolder,
    onManualEntry: (() -> Unit)? = null,
) {
    val amountsHidden by state.amountsHidden.collectAsState()
    val prompt by state.passwordPrompt.collectAsState()
    val sheetPrompt by state.sheetChoicePrompt.collectAsState()
    val mappingPrompt by state.columnMappingPrompt.collectAsState()
    val haptics = LocalHapticFeedback.current

    prompt?.let { current ->
        var password by remember(current.fileName) { mutableStateOf("") }
        var rememberPassword by remember(current.fileName) { mutableStateOf(false) }
        HfDialog(
            onDismissRequest = { state.cancelPasswordPrompt() },
            title = "Statement password",
            confirmText = if (current.busy) {
                "Opening statement"
            } else if (current.error != null) {
                "Try again"
            } else {
                "Open statement"
            },
            busy = current.busy,
            onConfirm = {
                HfHaptics.confirm(haptics)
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
                        // Filenames can carry PAN/account digits:
                        // masked like every other import prompt,
                        // so TalkBack never reads them raw either.
                        text = maskMapperText(
                            current.fileName,
                            amountsHidden,
                        ),
                        color = HfColors.Ivory,
                        style = HfTextStyles.MonoCaption,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "This statement is password-protected. " +
                            "The password is used on this phone only and " +
                            "never leaves it. " +
                            // On error the hint rides with the error
                            // below instead, so it is shown once.
                            (if (current.error == null) CAS_PASSWORD_HINT else ""),
                        color = HfColors.Secondary,
                        style = HfTextStyles.BodySmall,
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Sm)) {
                    Text(
                        text = "PDF password",
                        color = HfColors.Ivory,
                        style = HfTextStyles.Label,
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        singleLine = true,
                        textStyle = HfTextStyles.Input.copy(color = HfColors.Ivory,
                        ),
                        shape = RoundedCornerShape(HfShape.ControlRadius),
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                        ),
                        colors = hfFieldColors(),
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
                        .heightIn(min = HfShape.MinTouchTarget)
                        .clip(RoundedCornerShape(HfShape.ControlRadius))
                        .toggleable(
                            value = rememberPassword,
                            role = Role.Checkbox,
                        ) { rememberPassword = it }
                        .semantics(mergeDescendants = true) {
                            contentDescription =
                                "Remember password on this phone, encrypted"
                        }
                        .padding(end = HfSpace.Sm),
                ) {
                    Checkbox(
                        checked = rememberPassword,
                        onCheckedChange = null,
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
                // Every blocking file state has its own exit
                // (§6.3): skip this file, others continue.
                QuietAction(
                    text = "Skip this file",
                    contentDescription = "Skip this file. " +
                        "Nothing was changed.",
                    onClick = { state.cancelPasswordPrompt() },
                )
                if (current.error != null) {
                    Text(
                        text = maskMapperText(
                            if (CAS_PASSWORD_HINT in current.error) {
                                current.error
                            } else {
                                "${current.error} $CAS_PASSWORD_HINT"
                            },
                            amountsHidden,
                        ),
                        modifier = Modifier.semantics {
                            liveRegion = LiveRegionMode.Assertive
                        },
                        color = HfColors.LossRose,
                        style = HfTextStyles.BodySmall,
                    )
                }
            }
        }
    }

    sheetPrompt?.let { current ->
        SheetChoiceDialog(
            current = current,
            amountsHidden = amountsHidden,
            onSelectSheet = { sheetName ->
                HfHaptics.confirm(haptics)
                state.submitSelectedSheet(sheetName)
            },
            onManualEntry = onManualEntry?.let { manual ->
                {
                    state.abandonImportForManualEntry()
                    manual()
                }
            },
            onDismiss = { state.cancelSheetChoice() },
        )
    }

    mappingPrompt?.let { current ->
        ColumnMappingDialog(
            current = current,
            amountsHidden = amountsHidden,
            onFieldChange = { index, field ->
                state.updateColumnMappingField(index, field)
            },
            onFileKindChange = { state.updateColumnMappingFileKind(it) },
            onTypeSourceChange = { state.updateColumnMappingTypeSource(it) },
            onDateOrderChange = { state.updateColumnMappingDateOrder(it) },
            onAmountBasisChange = { state.updateColumnMappingAmountBasis(it) },
            onAccountNameChange = { state.updateColumnMappingAccountName(it) },
            onConfirm = { rememberMapping, acknowledged ->
                HfHaptics.confirm(haptics)
                state.submitColumnMapping(rememberMapping, acknowledged)
            },
            onManualEntry = onManualEntry?.let { manual ->
                {
                    state.abandonImportForManualEntry()
                    manual()
                }
            },
            onDismiss = { state.cancelColumnMapping() },
        )
    }
}

@Composable
internal fun SheetChoiceDialog(
    current: SheetChoicePromptState,
    amountsHidden: Boolean,
    onSelectSheet: (String) -> Unit,
    onManualEntry: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    HfDialog(
        onDismissRequest = onDismiss,
        title = "Choose sheet",
        dismissText = "Cancel",
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Md)) {
            Text(
                text = maskMapperText(current.fileName, amountsHidden),
                color = HfColors.Ivory,
                style = HfTextStyles.MonoCaption,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = maskMapperText(current.message, amountsHidden),
                color = HfColors.Secondary,
                style = HfTextStyles.BodySmall,
            )
            Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Sm)) {
                current.sheets.forEach { sheet ->
                    val statusNote = buildList {
                        if (sheet.hidden) add("Hidden")
                        if (!sheet.hasContent) add("Empty")
                    }.joinToString(" · ")
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = HfShape.MinTouchTarget)
                            .clip(RoundedCornerShape(HfShape.ControlRadius))
                            .background(HfColors.Higher)
                            .border(
                                1.dp,
                                HfColors.Outline,
                                RoundedCornerShape(HfShape.ControlRadius),
                            )
                            .clickable(
                                role = Role.Button,
                                enabled = !current.busy && sheet.hasContent,
                                onClick = { onSelectSheet(sheet.name) },
                            )
                            .padding(horizontal = HfSpace.Md, vertical = HfSpace.Sm),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = maskMapperText(sheet.name, amountsHidden),
                            color = HfColors.Ivory,
                            style = HfTextStyles.CardTitle,
                            modifier = Modifier.weight(1f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (statusNote.isNotEmpty()) {
                            Spacer(Modifier.width(HfSpace.Sm))
                            Text(
                                text = statusNote,
                                color = HfColors.MutedSlate,
                                style = HfTextStyles.Caption,
                            )
                        }
                    }
                }
            }
            if (current.error != null) {
                Text(
                    text = maskMapperText(current.error, amountsHidden),
                    modifier = Modifier.semantics {
                        liveRegion = LiveRegionMode.Assertive
                    },
                    color = HfColors.LossRose,
                    style = HfTextStyles.BodySmall,
                )
            }
            if (onManualEntry != null) {
                SecondaryButton(
                    text = "Add manually instead",
                    onClick = onManualEntry,
                    enabled = !current.busy,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ColumnMappingDialog(
    current: ColumnMappingPromptState,
    amountsHidden: Boolean,
    onFieldChange: (Int, MappedField) -> Unit,
    onFileKindChange: (MappedFileKind) -> Unit,
    onTypeSourceChange: (TypeSource) -> Unit,
    onDateOrderChange: (DateOrder) -> Unit,
    onAmountBasisChange: (AmountBasis) -> Unit,
    onAccountNameChange: (String) -> Unit,
    onConfirm: (Boolean, Boolean) -> Unit,
    onManualEntry: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    // Remembering is opt-in: default OFF, and even when ticked the
    // mapping is only saved after the import commits.
    var rememberMapping by remember(current.fileName, current.sheetName) {
        mutableStateOf(false)
    }
    // Acknowledgement is for the exact questions/columns shown:
    // changing a column assignment or the question set resets it,
    // so a tick can never carry over to unseen blocking rows.
    var acknowledged by remember(
        current.fileName, current.sheetName,
        current.fields, current.questions,
    ) {
        mutableStateOf(false)
    }
    HfDialog(
        onDismissRequest = onDismiss,
        title = "Match columns",
        confirmText = if (current.busy) "Importing" else "Import rows",
        busy = current.busy,
        onConfirm = { onConfirm(rememberMapping, acknowledged) },
        confirmEnabled = current.canSubmit &&
            (!current.needsAcknowledgement || acknowledged),
    ) {
        // No inner verticalScroll here: HfDialog already scrolls content
        // inside a bounded Column.
        Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Md)) {
            Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Xs)) {
                Text(
                    text = maskMapperText(
                        if (current.sheetName != null) {
                            "${current.fileName} · ${current.sheetName}"
                        } else {
                            current.fileName
                        },
                        amountsHidden,
                    ),
                    color = HfColors.Ivory,
                    style = HfTextStyles.MonoCaption,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "This file layout is not built in yet. " +
                        "Pick what each column means so Homefolio can read it.",
                    color = HfColors.Secondary,
                    style = HfTextStyles.BodySmall,
                )
            }

            if (current.notice != null) {
                Text(
                    text = maskMapperText(current.notice, amountsHidden),
                    color = HfColors.Secondary,
                    style = HfTextStyles.BodySmall,
                )
            }

            if (current.questions.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(HfShape.SmallRadius))
                        .background(HfColors.Higher)
                        .padding(HfSpace.Sm),
                    verticalArrangement = Arrangement.spacedBy(HfSpace.Xs),
                ) {
                    // Blocking questions are never truncated away;
                    // non-blocking ones are capped with a count.
                    val blocking = current.questions.filter { it.blocking }
                    val other = current.questions.filter { !it.blocking }
                    (blocking + other.take(4)).forEach { question ->
                        Text(
                            text = "• " + maskMapperText(
                                question.message, amountsHidden,
                            ),
                            color = if (question.blocking) {
                                HfColors.Ivory
                            } else {
                                HfColors.Secondary
                            },
                            style = HfTextStyles.Caption,
                        )
                    }
                    if (other.size > 4) {
                        Text(
                            text = "• and ${other.size - 4} more notes",
                            color = HfColors.Secondary,
                            style = HfTextStyles.Caption,
                        )
                    }
                }
            }

            if (current.error != null) {
                Text(
                    text = maskMapperText(current.error, amountsHidden),
                    modifier = Modifier.semantics {
                        liveRegion = LiveRegionMode.Assertive
                    },
                    color = HfColors.LossRose,
                    style = HfTextStyles.BodySmall,
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Xs)) {
                Text(
                    text = if (current.requiresAccountName) {
                        "Account name (required)"
                    } else {
                        "Account name (optional)"
                    },
                    color = HfColors.Ivory,
                    style = HfTextStyles.Label,
                )
                OutlinedTextField(
                    value = current.accountName,
                    onValueChange = onAccountNameChange,
                    singleLine = true,
                    placeholder = {
                        Text(
                            text = "e.g. Zerodha demat",
                            color = HfColors.MutedSlate,
                            style = HfTextStyles.Input,
                        )
                    },
                    textStyle = HfTextStyles.Input.copy(color = HfColors.Ivory),
                    shape = RoundedCornerShape(HfShape.ControlRadius),
                    colors = hfFieldColors(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp),
                )
            }

            MappingOptionChipGroup(
                label = "Holdings in this file (required)",
                options = MappedFileKind.entries,
                selected = current.fileKind,
                optionLabel = {
                    if (it == MappedFileKind.MUTUAL_FUND) {
                        "Mutual funds"
                    } else {
                        "Shares / ETFs"
                    }
                },
                onSelect = onFileKindChange,
            )

            MappingOptionChipGroup(
                label = "Trade direction (required)",
                options = TypeSource.entries,
                selected = current.typeSource,
                optionLabel = ::typeSourceLabel,
                onSelect = onTypeSourceChange,
            )

            MappingOptionChipGroup(
                label = if (current.requiresDateOrder) {
                    "Date order (required)"
                } else {
                    "Date order"
                },
                options = DateOrder.entries,
                selected = current.dateOrder,
                optionLabel = { if (it == DateOrder.DMY) "DD/MM/YYYY" else "MM/DD/YYYY" },
                onSelect = onDateOrderChange,
            )

            MappingOptionChipGroup(
                label = if (current.requiresAmountBasis) {
                    "Amount column (required)"
                } else {
                    "Amount column"
                },
                options = AmountBasis.entries,
                selected = current.amountBasis,
                optionLabel = {
                    if (it == AmountBasis.BEFORE_CHARGES) {
                        "Before charges"
                    } else {
                        "After charges"
                    }
                },
                onSelect = onAmountBasisChange,
            )

            Hairline()

            Text(
                text = "Columns",
                color = HfColors.Ivory,
                style = HfTextStyles.Label,
            )

            Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Sm)) {
                current.headers.forEachIndexed { index, header ->
                    val assigned = current.fields.getOrNull(index) ?: MappedField.IGNORE
                    val sample = current.sampleValues.getOrNull(index).orEmpty()
                    ColumnMappingRow(
                        header = maskMapperText(
                            header.ifBlank { "Column ${index + 1}" },
                            amountsHidden,
                        ),
                        sample = maskMapperSample(
                            sample, assigned, amountsHidden,
                        ),
                        assigned = assigned,
                        onSelect = { onFieldChange(index, it) },
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = HfShape.MinTouchTarget)
                    .clip(RoundedCornerShape(HfShape.ControlRadius))
                    .toggleable(
                        value = rememberMapping,
                        role = Role.Checkbox,
                    ) { rememberMapping = it }
                    .padding(end = HfSpace.Sm),
            ) {
                Checkbox(
                    checked = rememberMapping,
                    onCheckedChange = null,
                    colors = CheckboxDefaults.colors(
                        checkedColor = HfColors.Champagne,
                        checkmarkColor = HfColors.OnChampagne,
                        uncheckedColor = HfColors.MutedSlate,
                    ),
                )
                Spacer(Modifier.width(HfSpace.Sm))
                Text(
                    text = if (current.editingSaved) {
                        "Update the saved mapping for this format " +
                            "after the import is added (headings " +
                            "only, no balances). Unticked, the old " +
                            "saved mapping stays as it was."
                    } else {
                        "Remember for this format after the import " +
                            "is added (headings only, no balances). " +
                            "Discarding or undoing removes it."
                    },
                    modifier = Modifier.weight(1f),
                    color = HfColors.Secondary,
                    style = HfTextStyles.BodySmall,
                )
            }

            if (current.needsAcknowledgement) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = HfShape.MinTouchTarget)
                        .clip(RoundedCornerShape(HfShape.ControlRadius))
                        .toggleable(
                            value = acknowledged,
                            role = Role.Checkbox,
                        ) { acknowledged = it }
                        .padding(end = HfSpace.Sm),
                ) {
                    Checkbox(
                        checked = acknowledged,
                        onCheckedChange = null,
                        colors = CheckboxDefaults.colors(
                            checkedColor = HfColors.Champagne,
                            checkmarkColor = HfColors.OnChampagne,
                            uncheckedColor = HfColors.MutedSlate,
                        ),
                    )
                    Spacer(Modifier.width(HfSpace.Sm))
                    Text(
                        text = "Show rows needing review in the preview " +
                            "(they are not added until I answer them)",
                        modifier = Modifier.weight(1f),
                        color = HfColors.Secondary,
                        style = HfTextStyles.BodySmall,
                    )
                }
            }

            if (onManualEntry != null) {
                SecondaryButton(
                    text = "Add manually instead",
                    onClick = onManualEntry,
                    enabled = !current.busy,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> MappingOptionChipGroup(
    label: String,
    options: List<T>,
    selected: T?,
    optionLabel: (T) -> String,
    onSelect: (T) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Xs)) {
        Text(
            text = label,
            color = HfColors.Ivory,
            style = HfTextStyles.Label,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(HfSpace.Sm),
            verticalArrangement = Arrangement.spacedBy(HfSpace.Xs),
        ) {
            options.forEach { option ->
                val isSelected = option == selected
                Text(
                    text = optionLabel(option),
                    style = HfTextStyles.Caption.copy(
                        color = if (isSelected) {
                            HfColors.OnChampagneWash
                        } else {
                            HfColors.Secondary
                        },
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                    ),
                    modifier = Modifier
                        .clip(RoundedCornerShape(HfShape.PillRadius))
                        .background(
                            if (isSelected) HfColors.ChampagneTint else HfColors.Higher,
                        )
                        .border(
                            1.dp,
                            if (isSelected) HfColors.Champagne else HfColors.Outline,
                            RoundedCornerShape(HfShape.PillRadius),
                        )
                        .clickable(
                            role = Role.RadioButton,
                            onClick = { onSelect(option) },
                        )
                        .padding(horizontal = HfSpace.Md, vertical = HfSpace.Sm),
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun ColumnMappingRow(
    header: String,
    sample: String,
    assigned: MappedField,
    onSelect: (MappedField) -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val isMapped = assigned != MappedField.IGNORE
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(HfShape.ControlRadius))
            .background(HfColors.Higher)
            .border(
                1.dp,
                if (isMapped) HfColors.Champagne else HfColors.Outline,
                RoundedCornerShape(HfShape.ControlRadius),
            )
            .padding(horizontal = HfSpace.Md, vertical = HfSpace.Sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(HfSpace.Sm),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = header,
                color = HfColors.Ivory,
                style = HfTextStyles.BodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (sample.isNotBlank()) {
                Text(
                    text = sample,
                    color = HfColors.MutedSlate,
                    style = HfTextStyles.MonoCaption,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Box {
            Text(
                text = mappedFieldLabel(assigned),
                style = HfTextStyles.Caption.copy(
                    color = if (isMapped) HfColors.Champagne else HfColors.Secondary,
                    fontWeight = FontWeight.SemiBold,
                ),
                modifier = Modifier
                    .clip(RoundedCornerShape(HfShape.PillRadius))
                    .background(
                        if (isMapped) HfColors.ChampagneTint else HfColors.Raised,
                    )
                    .border(
                        1.dp,
                        if (isMapped) HfColors.Champagne else HfColors.Outline,
                        RoundedCornerShape(HfShape.PillRadius),
                    )
                    .clickable(
                        role = Role.Button,
                        onClick = { menuOpen = true },
                    )
                    .padding(horizontal = HfSpace.Md, vertical = HfSpace.Sm),
                maxLines = 1,
            )
            DropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
                shadowElevation = 0.dp,
                tonalElevation = 0.dp,
                modifier = Modifier
                    .clip(RoundedCornerShape(HfShape.CardRadius))
                    .background(HfColors.Higher)
                    .border(
                        1.dp,
                        HfColors.Outline,
                        RoundedCornerShape(HfShape.CardRadius),
                    ),
            ) {
                MappedField.entries.forEach { field ->
                    val active = field == assigned
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = mappedFieldLabel(field),
                                style = HfTextStyles.BodySmall.copy(
                                    color = if (active) {
                                        HfColors.Champagne
                                    } else {
                                        HfColors.Ivory
                                    },
                                ),
                                maxLines = 1,
                            )
                        },
                        onClick = {
                            menuOpen = false
                            onSelect(field)
                        },
                    )
                }
            }
        }
    }
}

private fun mappedFieldLabel(field: MappedField): String = when (field) {
    MappedField.IGNORE -> "Ignore"
    MappedField.DATE -> "Date"
    MappedField.TYPE -> "Type"
    MappedField.NAME -> "Name"
    MappedField.ISIN -> "ISIN"
    MappedField.TICKER -> "Ticker"
    MappedField.QUANTITY -> "Quantity"
    MappedField.BUY_QUANTITY -> "Buy qty"
    MappedField.SELL_QUANTITY -> "Sell qty"
    MappedField.PRICE -> "Price"
    MappedField.AMOUNT -> "Amount"
    MappedField.FEES -> "Fees"
    MappedField.STT -> "STT"
    MappedField.TRANSACTION_ID -> "Trade ID"
    MappedField.ACCOUNT -> "Account"
}

private fun typeSourceLabel(source: TypeSource): String = when (source) {
    TypeSource.COLUMN -> "Type column"
    TypeSource.QUANTITY_SIGN -> "Qty sign (+/-)"
    TypeSource.BUY_SELL_COLUMNS -> "Buy/Sell qty"
    TypeSource.ALL_PURCHASES -> "All buys"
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
    onManualEntry: (() -> Unit)? = null,
    /** Centre Add → Import statements: launch the picker. */
    importRequest: Int = 0,
) {
    val importState by state.importState.collectAsState()
    val batches by state.importBatches.collectAsState()
    val savedMappings by state.savedColumnMappings.collectAsState()
    val importQueue by state.importQueue.collectAsState()
    val passwordPrompt by state.passwordPrompt.collectAsState()
    val formatOverride by state.importFormatOverride.collectAsState()
    val context = LocalContext.current
    val amountsHidden by state.amountsHidden.collectAsState()
    val alertsState = rememberInboxAlerts(state)
    var selectedTabName by rememberSaveable { mutableStateOf<String?>(null) }
    val selectedTab = InboxTab.entries
        .firstOrNull { it.name == selectedTabName }
    var reversingBatch by remember { mutableStateOf<ImportBatch?>(null) }
    val haptics = LocalHapticFeedback.current
    val reviewCount = importState.needsReview.size +
        batches.count { it.status == ImportBatchStatus.PREVIEW } +
        if (importState.phase == ImportPhase.PREVIEW &&
            importState.needsReview.isEmpty()
        ) {
            1
        } else {
            0
        }
    // Web default tab (§6): review if pending, else alerts if
    // active, else Import. Once the user picks a tab it sticks.
    val effectiveTab = selectedTab ?: when {
        reviewCount > 0 -> InboxTab.REVIEW
        alertsState.active.isNotEmpty() -> InboxTab.ALERTS
        else -> InboxTab.IMPORT
    }
    val committed = batches.filter { it.status == ImportBatchStatus.COMMITTED }
    val addedTotal = committed.sumOf { it.insertedCount }

    StatementImportHost(
        state = state,
        onReviewReady = onReviewReady,
        onManualEntry = onManualEntry,
    ) { launchPicker ->
        LaunchedEffect(importRequest) {
            if (importRequest > 0) launchPicker()
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(HfColors.Background),
        ) {
            // No screen header: shell top bar shows Inbox.
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = HfShape.PageMargin, vertical = HfSpace.Xl),
            ) {
                InboxTabStrip(
                    selected = effectiveTab,
                    reviewCount = reviewCount,
                    alertsCount = alertsState.active.size,
                    historyCount = batches.size,
                    onSelect = { selectedTabName = it.name },
                )
                // Stale banner (§6): stale statement sources with the
                // fix one tap away, above every tab except Alerts
                // (where the same alert is already listed).
                val staleAlerts = alertsState.active.filter {
                    it.ruleId ==
                        com.homefolio.app.feature.healthdepth.Alerts
                            .RuleId.STATEMENT_STALE
                }
                if (staleAlerts.isNotEmpty() &&
                    effectiveTab != InboxTab.ALERTS
                ) {
                    SectionCard {
                        staleAlerts.forEach { alert ->
                            Text(
                                text = alertDisplayTitle(
                                    alert,
                                    amountsHidden,
                                ),
                                style = HfTextStyles.CardTitle.copy(
                                    color = HfColors.LossRose,
                                ),
                            )
                            Spacer(Modifier.height(HfSpace.Xs))
                            Text(
                                text = alertDisplayBody(
                                    alert,
                                    amountsHidden,
                                ),
                                color = HfColors.Secondary,
                                style = HfTextStyles.BodySmall,
                            )
                            Spacer(Modifier.height(HfSpace.Sm))
                        }
                        SecondaryButton(
                            text = "Import statement →",
                            onClick = { selectedTabName = InboxTab.IMPORT.name },
                        )
                    }
                    Spacer(Modifier.height(HfSpace.SectionGap))
                }
                when (effectiveTab) {
                InboxTab.REVIEW -> InboxReviewTab(
                    state = state,
                    batches = batches,
                    amountsHidden = amountsHidden,
                    onOpenReview = onReviewReady,
                    onGoImport = { selectedTabName = InboxTab.IMPORT.name },
                )
                InboxTab.ALERTS -> InboxAlertsTab(
                    state = state,
                    alertsState = alertsState,
                    amountsHidden = amountsHidden,
                    onGoImport = { selectedTabName = InboxTab.IMPORT.name },
                )
                InboxTab.IMPORT -> Column {
                HeroCard(modifier = Modifier.hfEntrance()) {
                    DoubleArchMark(modifier = Modifier.size(HfShape.ArchMarkMedium))
                    Spacer(Modifier.height(HfSpace.Lg))
                    Text(
                        text = "Import a statement",
                        color = HfColors.Ivory,
                        style = HfTextStyles.ScreenTitle,
                    )
                    Spacer(Modifier.height(HfSpace.Sm))
                    Text(
                        text = "CAS, broker exports and CSV/XLSX, read " +
                            "on this phone. Pick several files — " +
                            "you review each before anything is added.",
                        color = HfColors.Secondary,
                        style = HfTextStyles.BodySmall,
                    )
                    Spacer(Modifier.height(HfSpace.Lg))
                    PrimaryButton(
                        text = if (importState.busy) {
                            "Reading statement"
                        } else {
                            "Choose statement files"
                        },
                        onClick = launchPicker,
                        enabled = !importState.busy,
                    )
                    Spacer(Modifier.height(HfSpace.Md))
                    Text(
                        text = "You can leave — the review waits in Inbox.",
                        color = HfColors.MutedSlate,
                        style = HfTextStyles.Caption,
                    )
                }

                if (importState.message != null &&
                    importState.phase != ImportPhase.PREVIEW
                ) {
                    Spacer(Modifier.height(HfSpace.SectionGap))
                    SectionCard() {
                        Text(
                            text = importState.message!!,
                            modifier = Modifier.semantics {
                                liveRegion = LiveRegionMode.Polite
                            },
                            color = HfColors.Secondary,
                            style = HfTextStyles.BodySmall,
                        )
                    }
                }

                if (importQueue.isNotEmpty()) {
                    Spacer(Modifier.height(HfSpace.SectionGap))
                    ImportQueueCard(
                        queue = importQueue,
                        amountsHidden = amountsHidden,
                        busy = importState.busy,
                        phase = importState.phase,
                        onRemove = { state.removeQueuedImport(it) },
                        onCancelFile = { state.cancelQueuedImport(it) },
                        onAddMore = launchPicker,
                        needsPassword = passwordPrompt != null,
                        onClearWaiting = { state.clearQueuedImports() },
                        onClearFinished = { state.clearFinishedQueue() },
                        onReviewNext = {
                            state.advanceImportQueue()
                            onReviewReady()
                        },
                        onOpenReview = onReviewReady,
                        progressStage = importState.progressStage,
                        onCancelCurrent = { state.cancelBusyImport() },
                    )
                }

                Spacer(Modifier.height(HfSpace.SectionGap))
                FormatOverrideSelector(
                    selected = formatOverride,
                    onSelect = { state.setImportFormatOverride(it) },
                )

                Spacer(Modifier.height(HfSpace.SectionGap))
                SectionCard {
                    Text(
                        text = "No statement file for it?",
                        color = HfColors.Ivory,
                        style = HfTextStyles.CardTitle,
                    )
                    Spacer(Modifier.height(HfSpace.Xs))
                    Text(
                        text = "Download the Chavanni CSV template for " +
                            "EPF, PPF, NPS, fixed deposits or bulk " +
                            "entries, fill it in, then import it here. " +
                            "Delete the example rows first — they are " +
                            "made-up figures, not yours.",
                        color = HfColors.Secondary,
                        style = HfTextStyles.BodySmall,
                    )
                    Spacer(Modifier.height(HfSpace.Md))
                    SecondaryButton(
                        text = "Download CSV template",
                        onClick = {
                            shareText(
                                context,
                                "chavanni_import_template",
                                CHAVANNI_CSV_TEMPLATE,
                            )
                        },
                    )
                }

                Spacer(Modifier.height(HfSpace.SectionGap))
                ExportGuideCard()

                if (savedMappings.isNotEmpty()) {
                    SectionBlock("Saved column mappings") {
                        SectionCard(
                            contentPadding = PaddingValues(
                                horizontal = HfSpace.Xl,
                                vertical = HfSpace.Sm,
                            ),
                        ) {
                            savedMappings.forEachIndexed { index, mapping ->
                                if (index > 0) Hairline()
                                SavedMappingRow(
                                    mapping = mapping,
                                    onForget = {
                                        state.forgetSavedColumnMapping(
                                            mapping.signature,
                                        )
                                    },
                                )
                            }
                        }
                    }
                }

                }
                InboxTab.HISTORY -> Column {
                SectionBlock("Import history") {
                    if (batches.isEmpty()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                
                                .padding(vertical = HfSpace.Xxl),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            DoubleArchMark(modifier = Modifier.size(HfShape.ArchMarkMedium))
                            Spacer(Modifier.height(HfSpace.Lg))
                            Text(
                                text = "No imports yet",
                                color = HfColors.Ivory,
                                style = HfTextStyles.SectionTitle,
                                textAlign = TextAlign.Center,
                            )
                            Spacer(Modifier.height(HfSpace.Sm))
                            Text(
                                text = "Statements you add will appear here, " +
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
                                            "${committed.size} imports"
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
                                    text = "from ${committed.size} " +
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
                                    amountsHidden = amountsHidden,
                                    onUndo = { reversingBatch = batch },
                                    onReadAgain = {
                                        state.beginReadAgain(batch)
                                        launchPicker()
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
    }
    reversingBatch?.let { batch ->
        HfDialog(
            onDismissRequest = { reversingBatch = null },
            title = "Reverse this import?",
            confirmText = "Reverse import",
            onConfirm = {
                HfHaptics.confirm(haptics)
                state.undoImportBatch(batch.id)
                reversingBatch = null
            },
            destructive = true,
            dismissText = "Keep import",
        ) {
            Text(
                text = "The ${batch.insertedCount} transactions this " +
                    "import added will be reversed. Hand edits you made " +
                    "to those entries afterwards can be lost, because " +
                    "the entries they corrected are being removed. " +
                    "Nothing else in the ledger changes.",
                color = HfColors.Secondary,
                style = HfTextStyles.BodySmall,
            )
        }
    }
}

/** One saved/quarantined column mapping with its Forget action. */
@Composable
internal fun SavedMappingRow(
    mapping: SavedColumnMappingSummary,
    onForget: () -> Unit,
    onEditLabel: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = HfSpace.Md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = mapping.label,
                color = HfColors.Ivory,
                style = HfTextStyles.CardTitle,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (mapping.detail.isNotBlank()) {
                Spacer(Modifier.height(HfSpace.Xs))
                Text(
                    text = mapping.detail,
                    color = if (mapping.quarantined) {
                        HfColors.LossRose
                    } else {
                        HfColors.MutedSlate
                    },
                    style = HfTextStyles.BodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (onEditLabel != null && !mapping.quarantined) {
            Text(
                text = "Edit",
                modifier = Modifier
                    .clip(RoundedCornerShape(HfShape.ControlRadius))
                    .clickable(role = Role.Button) { onEditLabel() }
                    .semantics {
                        contentDescription =
                            "Edit saved mapping ${mapping.label}"
                    }
                    .padding(HfSpace.Md),
                color = HfColors.Champagne,
                style = HfTextStyles.Label,
            )
        }
        Text(
            text = "Forget",
            modifier = Modifier
                .clip(RoundedCornerShape(HfShape.ControlRadius))
                .clickable(role = Role.Button) { onForget() }
                .semantics {
                    contentDescription =
                        "Forget saved mapping ${mapping.label}"
                }
                .padding(HfSpace.Md),
            color = HfColors.LossRose,
            style = HfTextStyles.Label,
        )
    }
}

/** One past import as a ledger row; status is quiet text, never a pill. */
@Composable
private fun ImportHistoryRow(
    batch: ImportBatch,
    busy: Boolean,
    amountsHidden: Boolean = false,
    onUndo: () -> Unit,
    onReadAgain: () -> Unit = {},
) {
    var showNotAdded by remember(batch.id) { mutableStateOf(false) }
    val notAddedCount = batch.duplicateCount + batch.conflictCount +
        batch.needsReviewCount + batch.skippedRows
    val sourceLabel = StatementIdentityResolver.sourceLabel(batch.source)
    val statusText = when (batch.status) {
        ImportBatchStatus.COMMITTED -> "Added"
        ImportBatchStatus.UNDONE -> "Undone"
        ImportBatchStatus.PREVIEW -> "In review"
    }
    val statusColor = when (batch.status) {
        ImportBatchStatus.COMMITTED -> HfColors.Ivory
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
                text = if (amountsHidden) {
                    "$sourceLabel statement"
                } else {
                    batch.fileName?.let { maskMapperText(it, false) }
                        ?: "$sourceLabel statement"
                },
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
                            "${batch.duplicateCount} " +
                            (if (batch.duplicateCount == 1) "duplicate" else "duplicates") +
                            " · ${batch.conflictCount} " +
                            (if (batch.conflictCount == 1) "conflict" else "conflicts"),
                    )
                },
                style = HfTextStyles.BodySmall.copy(
                    color = HfColors.Secondary,
                ),
            )
            if (notAddedCount > 0) {
                Spacer(Modifier.height(HfSpace.Xs))
                QuietAction(
                    text = "$notAddedCount " +
                        (if (notAddedCount == 1) "row" else "rows") +
                        " not added" +
                        if (showNotAdded) " — hide" else " — why?",
                    contentDescription = "Show why $notAddedCount " +
                        "rows from this import were not added",
                    onClick = { showNotAdded = !showNotAdded },
                )
                if (showNotAdded) {
                    // Reasons retained per batch are the counts by
                    // kind; row-level detail lives in the preview
                    // at import time and is not kept afterwards.
                    val reasons = buildList {
                        if (batch.duplicateCount > 0) {
                            add(
                                "${batch.duplicateCount} duplicate " +
                                    "row(s) already in your ledger",
                            )
                        }
                        if (batch.conflictCount > 0) {
                            add(
                                "${batch.conflictCount} conflict " +
                                    "row(s) kept the existing ledger " +
                                    "row",
                            )
                        }
                        if (batch.needsReviewCount > 0) {
                            add(
                                "${batch.needsReviewCount} row(s) " +
                                    "needed your answer and were " +
                                    "not added",
                            )
                        }
                        if (batch.skippedRows > 0) {
                            add(
                                "${batch.skippedRows} row(s) " +
                                    "skipped by the statement " +
                                    "reader (blank, heading or " +
                                    "unreadable rows)",
                            )
                        }
                    }
                    reasons.forEach { reason ->
                        Text(
                            text = "• $reason",
                            color = HfColors.MutedSlate,
                            style = HfTextStyles.BodySmall,
                        )
                    }
                }
            }
            Spacer(Modifier.height(HfSpace.Xs))
            QuietAction(
                text = "Read this file again",
                contentDescription = "Read this statement file " +
                    "again; you pick the original file, which is " +
                    "not kept on this phone",
                enabled = !busy,
                onClick = onReadAgain,
            )
            Text(
                text = "The original file is not kept on this " +
                    "phone; pick it again and Homefolio checks it " +
                    "is the same file before you review.",
                color = HfColors.MutedSlate,
                style = HfTextStyles.Caption,
            )
        }
        if (batch.status == ImportBatchStatus.COMMITTED) {
            Text(
                text = "Reverse",
                modifier = Modifier
                    .width(72.dp)
                    .alignByBaseline()
                    .clip(RoundedCornerShape(HfShape.ControlRadius))
                    .clickable(role = Role.Button, enabled = !busy) { onUndo() }
                    .semantics {
                        contentDescription = if (amountsHidden) {
                            "Reverse $sourceLabel import"
                        } else {
                            "Reverse " +
                                (batch.fileName?.let {
                                    maskMapperText(it, false)
                                } ?: sourceLabel) + " import"
                        }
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
            // Same slot Reverse occupies (its width is fixed
            // above), so the column wrap point is identical
            // whatever the status or font scale.
            Spacer(Modifier.width(72.dp))
        }
    }
}


/**
 * Batch queue card: every picked file with its state, in the order
 * they will be read (sorted by filename). Waiting files can be
 * removed; finished rows keep their outcome until cleared.
 */
@Composable
private fun ImportQueueCard(
    queue: List<QueuedImport>,
    amountsHidden: Boolean,
    busy: Boolean,
    phase: ImportPhase,
    onRemove: (java.util.UUID) -> Unit,
    onCancelFile: (java.util.UUID) -> Unit = onRemove,
    onAddMore: (() -> Unit)? = null,
    needsPassword: Boolean = false,
    onClearWaiting: () -> Unit,
    onClearFinished: () -> Unit,
    onReviewNext: () -> Unit,
    onOpenReview: () -> Unit,
    progressStage: String? = null,
    onCancelCurrent: (() -> Unit)? = null,
) {
    val waiting = queue.count {
        it.status == QueuedImportStatus.QUEUED
    }
    val finished = queue.count {
        it.status == QueuedImportStatus.DONE ||
            it.status == QueuedImportStatus.FAILED ||
            it.status == QueuedImportStatus.SKIPPED
    }
    val currentWaiting = queue.any {
        it.status == QueuedImportStatus.WAITING
    }
    SectionCard(
        contentPadding = PaddingValues(
            horizontal = HfSpace.Xl,
            vertical = HfSpace.Sm,
        ),
    ) {
        // Header segments sum to the total picked (§6.3),
        // password/corrupt/skipped files included.
        val readCount = queue.count {
            it.status == QueuedImportStatus.WAITING && !needsPassword
        }
        Text(
            text = com.homefolio.app.feature.importreview
                .importQueueHeader(
                    total = queue.size,
                    read = readCount,
                    reading = queue.count {
                        it.status == QueuedImportStatus.READING
                    },
                    waiting = queue.count {
                        it.status == QueuedImportStatus.QUEUED
                    },
                    needsPassword = if (needsPassword) 1 else 0,
                    couldNotRead = queue.count {
                        it.status == QueuedImportStatus.FAILED
                    },
                    skipped = queue.count {
                        it.status == QueuedImportStatus.SKIPPED
                    },
                    added = queue.count {
                        it.status == QueuedImportStatus.DONE
                    },
                ),
            modifier = Modifier.padding(top = HfSpace.Md),
            color = HfColors.Ivory,
            style = HfTextStyles.CardTitle,
        )
        Spacer(Modifier.height(HfSpace.Xs))
        Text(
            text = "You can leave — the review waits in Inbox.",
            color = HfColors.Secondary,
            style = HfTextStyles.BodySmall,
        )
        Spacer(Modifier.height(HfSpace.Md))
        // Honest arch fill: finished over picked, never ahead.
        com.homefolio.app.ui.components.ImportArchFill(
            fraction = if (queue.isEmpty()) {
                0f
            } else {
                finished.toFloat() / queue.size.toFloat()
            },
        )
        queue.forEach { entry ->
            Hairline()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = HfSpace.Md),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (amountsHidden) {
                            "Statement file"
                        } else {
                            entry.fileName?.let {
                                maskMapperText(it, false)
                            } ?: "Statement file"
                        },
                        color = HfColors.Ivory,
                        style = HfTextStyles.CardTitle,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(HfSpace.Xs))
                    Text(
                        text = buildString {
                            append(
                                when (entry.status) {
                                    QueuedImportStatus.QUEUED ->
                                        "Waiting"
                                    QueuedImportStatus.READING ->
                                        "Reading…"
                                    QueuedImportStatus.WAITING ->
                                        if (needsPassword) {
                                            "Needs password"
                                        } else {
                                            "Read — waiting for review"
                                        }
                                    QueuedImportStatus.DONE -> "Added"
                                    QueuedImportStatus.FAILED ->
                                        "Couldn't read"
                                    QueuedImportStatus.SKIPPED ->
                                        "Skipped"
                                },
                            )
                            entry.sizeBytes?.let { size ->
                                append(
                                    " · " +
                                        if (size < 1024) {
                                            "$size B"
                                        } else {
                                            "${size / 1024} KB"
                                        },
                                )
                            }
                            if (entry.formatOverride !=
                                ImportFormatOverride.AUTO
                            ) {
                                append(
                                    " · ${entry.formatOverride.label}",
                                )
                            }
                            if (entry.readAgainBatchId != null) {
                                append(" · read again")
                            }
                        },
                        color = if (
                            entry.status == QueuedImportStatus.FAILED
                        ) {
                            HfColors.LossRose
                        } else {
                            HfColors.Secondary
                        },
                        style = HfTextStyles.BodySmall,
                    )
                    entry.message?.let { message ->
                        Spacer(Modifier.height(HfSpace.Xs))
                        Text(
                            text = maskMapperText(
                                message, amountsHidden,
                            ),
                            color = HfColors.MutedSlate,
                            style = HfTextStyles.BodySmall,
                        )
                    }
                }
                when (entry.status) {
                    QueuedImportStatus.QUEUED -> QuietAction(
                        text = "Remove",
                        contentDescription = "Remove queued file " +
                            (entry.fileName ?: ""),
                        onClick = { onRemove(entry.id) },
                    )
                    QueuedImportStatus.READING -> QuietAction(
                        text = "Cancel",
                        contentDescription = "Cancel reading " +
                            (entry.fileName ?: "this file"),
                        onClick = { onCancelFile(entry.id) },
                    )
                    QueuedImportStatus.WAITING -> QuietAction(
                        text = "Skip this file",
                        contentDescription = "Skip " +
                            (entry.fileName ?: "this file") +
                            ". Nothing was added from it.",
                        onClick = { onCancelFile(entry.id) },
                    )
                    else -> Unit
                }
            }
        }
        if (busy && progressStage != null) {
            Spacer(Modifier.height(HfSpace.Sm))
            Text(
                text = progressStage,
                color = HfColors.Secondary,
                style = HfTextStyles.BodySmall,
            )
            if (onCancelCurrent != null) {
                QuietAction(
                    text = "Cancel current file",
                    onClick = onCancelCurrent,
                )
            }
        }
        if (currentWaiting && phase == ImportPhase.PREVIEW) {
            Spacer(Modifier.height(HfSpace.Sm))
            PrimaryButton(
                text = "Open review",
                onClick = onOpenReview,
            )
        } else if (waiting > 0 && !busy &&
            phase != ImportPhase.PREVIEW
        ) {
            Spacer(Modifier.height(HfSpace.Sm))
            PrimaryButton(
                text = "Review next file ($waiting waiting)",
                onClick = onReviewNext,
            )
        }
        Row(
            modifier = Modifier.padding(vertical = HfSpace.Sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onAddMore != null) {
                QuietAction(
                    text = "Add more files",
                    contentDescription = "Add more statement files " +
                        "to this queue",
                    onClick = onAddMore,
                )
                Spacer(Modifier.width(HfSpace.Md))
            }
            if (waiting > 0) {
                QuietAction(
                    text = "Cancel all waiting",
                    contentDescription = "Clear all waiting queued files",
                    onClick = onClearWaiting,
                )
                Spacer(Modifier.width(HfSpace.Md))
            }
            if (finished > 0) {
                QuietAction(
                    text = "Clear finished",
                    contentDescription = "Clear finished queue rows",
                    onClick = onClearFinished,
                )
            }
        }
    }
}

/** Format override for files picked next (queued files keep theirs). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FormatOverrideSelector(
    selected: ImportFormatOverride,
    onSelect: (ImportFormatOverride) -> Unit,
) {
    SectionCard {
        Text(
            text = "Format override",
            color = HfColors.Ivory,
            style = HfTextStyles.CardTitle,
        )
        Spacer(Modifier.height(HfSpace.Xs))
        Text(
            text = "Applies to files you pick next. Use it when a " +
                "file is misdetected: the chosen reader reads it, " +
                "or refuses it — it is never read as another broker.",
            color = HfColors.Secondary,
            style = HfTextStyles.BodySmall,
        )
        Spacer(Modifier.height(HfSpace.Md))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(HfSpace.Sm),
            verticalArrangement = Arrangement.spacedBy(HfSpace.Sm),
        ) {
            ImportFormatOverride.entries.forEach { option ->
                HfChip(
                    label = option.label,
                    selected = option == selected,
                    contentDescription = "Format override: " +
                        "${option.label}. ${option.hint}",
                    onClick = { onSelect(option) },
                )
            }
        }
        Spacer(Modifier.height(HfSpace.Sm))
        Text(
            text = selected.hint,
            color = HfColors.MutedSlate,
            style = HfTextStyles.BodySmall,
        )
    }
}

/** Collapsible export guide (Chavanni InboxUploadTab, adapted). */
@Composable
private fun ExportGuideCard() {
    var open by rememberSaveable { mutableStateOf(false) }
    val guides = listOf(
        "CAMS / KFintech / MFCentral (mutual funds)" to
            "Request a Detailed CAS PDF (not Summary) covering " +
            "your full transaction history since inception " +
            "(MFCentral supports Detailed CAS from 1 Jan 2023): " +
            "a Summary CAS has no dates or prices, so returns " +
            "and tax cannot be worked out from it. The password " +
            "is usually your PAN in capital letters.",
        "Zerodha Console (stocks & ETFs)" to
            "Console → Reports → Tradebook, Segment: Equity, " +
            "export XLSX or CSV. Drop several financial-year " +
            "files at once — they queue sorted by filename and " +
            "duplicates are marked in review.",
        "Groww, Kuvera, Upstox & Kotak Neo" to
            "Groww → Reports → Stocks → Order History; " +
            "Kuvera → Reports → Transactions (mutual funds); " +
            "Upstox → Reports → Tradebook → Equity; Kotak Neo " +
            "trade report CSV/XLSX. If one is misdetected, pick " +
            "it again with its Format override above.",
        "Any other broker" to
            "Choose the broker's CSV or Excel list of trades. " +
            "If Homefolio does not know it, you say once what " +
            "each column means, and later files with the same " +
            "columns are read on their own.",
        "NSDL / CDSL demat CAS & CDSL Easi" to
            "Import the monthly NSDL/CDSL consolidated demat " +
            "CAS PDF, or the CDSL Easi transaction file / " +
            "transaction-cum-holding CSV, to record closing " +
            "balances for reconciliation. Credits and debits " +
            "that match your broker trades settle them instead " +
            "of adding units; anything else is asked about " +
            "before adding.",
        "EPF, PPF & NPS" to
            "Use the Chavanni CSV template above for bulk " +
            "imports (including NPS scheme columns), or add " +
            "contributions and interest directly from Holdings.",
        "Chavanni CSV & statement-v1 JSON" to
            "Files in the template format, or a statement-v1 " +
            "JSON, import directly. If a file was renamed, " +
            "force it with the Format override above.",
    )
    SectionCard {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(HfShape.ControlRadius))
                .clickable(role = Role.Button) { open = !open }
                .semantics {
                    contentDescription =
                        "How to export your statements, " +
                        if (open) "collapse" else "expand"
                }
                .padding(vertical = HfSpace.Sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "How to export your statements",
                modifier = Modifier.weight(1f),
                color = HfColors.Ivory,
                style = HfTextStyles.CardTitle,
            )
            Text(
                text = if (open) "Hide" else "Show",
                color = HfColors.Champagne,
                style = HfTextStyles.Label,
            )
        }
        if (open) {
            guides.forEach { (title, body) ->
                Hairline()
                Column(
                    modifier = Modifier.padding(vertical = HfSpace.Md),
                ) {
                    Text(
                        text = title,
                        color = HfColors.Ivory,
                        style = HfTextStyles.CardTitle,
                    )
                    Spacer(Modifier.height(HfSpace.Xs))
                    Text(
                        text = body,
                        color = HfColors.Secondary,
                        style = HfTextStyles.BodySmall,
                    )
                }
            }
        }
    }
}

/**
 * Chavanni CSV template (same headings the Chavanni CSV reader
 * accepts), with made-up example rows to delete. Sample PAN only.
 */
internal const val CHAVANNI_CSV_TEMPLATE: String =
    "account,pan,kind,isin,ticker,name,event_type,trade_date," +
        "currency,quantity,price,amount,fees,scheme_code," +
        "pension_fund_manager,asset_class,nps_tier," +
        "employee_amount,employer_amount,voluntary_amount," +
        "fd_reference,institution,annual_rate_pct,opening_date," +
        "maturity_date,principal,projected_maturity_value\n" +
        "ZERODHA,ABCDE1234F,equity,INE040A01034,HDFCBANK," +
        "HDFC Bank Ltd,BUY,2026-04-10,INR,10,1750.00,17500.00," +
        "18.00,,,,,,,,,,,,,,\n" +
        "PPF-SBI,ABCDE1234F,ppf,,,Public Provident Fund," +
        "CONTRIBUTION,2026-04-05,INR,1,1,150000.00," +
        ",,,,,,,,,,,,,,\n" +
        "110000000041,ABCDE1234F,nps,,SM001003," +
        "SBI NPS Scheme E Tier I,BUY,2026-04-10,INR,10,20.00," +
        "200.00,,SM001003,SBI Pension Funds,E,I,120,60,20,,,,,,,\n" +
        "Example Bank,ABCDE1234F,fixed_deposit,,," +
        "Example Detailed FD,CONTRIBUTION,2026-04-10,INR,,," +
        "10000.00,,,,,,,,,FD-0001,,,,,,\n" +
        "Example Bank,ABCDE1234F,fixed_deposit,,," +
        "Example FD Snapshot,VALUATION,2026-04-10,INR,,," +
        "10100.00,,,,,,,,,FD-0002,,7.25,2026-03-01," +
        "2027-03-01,10000.00,10725.00\n"
