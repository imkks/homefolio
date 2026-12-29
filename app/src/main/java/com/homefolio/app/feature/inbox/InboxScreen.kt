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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalUriHandler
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
import com.homefolio.app.ui.components.HfIcon
import com.homefolio.app.ui.components.HfIcons
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HeroCard
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.hfFieldColors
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
import com.homefolio.app.ui.state.ColumnMappingPromptState
import com.homefolio.app.ui.state.HomefolioStateHolder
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
    val amountsHidden by state.amountsHidden.collectAsState()
    val prompt by state.passwordPrompt.collectAsState()
    val sheetPrompt by state.sheetChoicePrompt.collectAsState()
    val mappingPrompt by state.columnMappingPrompt.collectAsState()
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
            confirmText = if (current.busy) "Opening statement" else "Open statement",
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
                        text = current.fileName,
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
                if (current.error != null) {
                    Text(
                        text = if (CAS_PASSWORD_HINT in current.error) {
                            current.error
                        } else {
                            "${current.error} $CAS_PASSWORD_HINT"
                        },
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
                        .padding(horizontal = HfSpace.Md, vertical = 6.dp),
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
                    .padding(horizontal = HfSpace.Md, vertical = 6.dp),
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
) {
    val importState by state.importState.collectAsState()
    val batches by state.importBatches.collectAsState()
    val savedMappings by state.savedColumnMappings.collectAsState()
    val haptics = LocalHapticFeedback.current
    val committed = batches.filter { it.status == ImportBatchStatus.COMMITTED }
    val addedTotal = committed.sumOf { it.insertedCount }

    StatementImportHost(
        state = state,
        onReviewReady = onReviewReady,
        onManualEntry = onManualEntry,
    ) { launchPicker ->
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
                    DoubleArchMark(modifier = Modifier.size(HfShape.ArchMarkMedium))
                    Spacer(Modifier.height(HfSpace.Lg))
                    Text(
                        text = "Import a statement",
                        color = HfColors.Ivory,
                        style = HfTextStyles.ScreenTitle,
                    )
                    Spacer(Modifier.height(HfSpace.Sm))
                    Text(
                        text = "CAMS, KFintech or MFCentral CAS, NSDL/CDSL CAS, " +
                            "a Zerodha, Groww, Kuvera or Upstox export, " +
                            "any broker CSV/XLSX (columns matched for " +
                            "you), or statement-v1 / casparser JSON. " +
                            "You can also share a PDF straight from Gmail. " +
                            "Read on this phone; you review every row " +
                            "before anything is added.",
                        color = HfColors.Secondary,
                        style = HfTextStyles.BodySmall,
                    )
                    Spacer(Modifier.height(HfSpace.Lg))
                    PrimaryButton(
                        text = if (importState.busy) {
                            "Reading statement"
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

                EmailCasGuideSection()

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
                                    onUndo = {
                                        HfHaptics.confirm(haptics)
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
    onUndo: () -> Unit,
) {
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

private data class CasPortal(
    val name: String,
    val subtitle: String,
    val url: String,
)

private val CAS_PORTALS = listOf(
    CasPortal(
        name = "CAMS Mailback",
        subtitle = "CAMS + KFintech combined mutual fund CAS",
        url = "https://www.camsonline.com/Investors/Statements/Consolidated-Account-Statement",
    ),
    CasPortal(
        name = "MFCentral",
        subtitle = "Combined mutual fund CAS (OTP login)",
        url = "https://www.mfcentral.com/",
    ),
    CasPortal(
        name = "KFintech",
        subtitle = "KFintech mutual fund CAS by email",
        url = "https://mfs.kfintech.com/investor/General/ConsolidatedAccountStatement",
    ),
)

@Composable
private fun EmailCasGuideSection() {
    val uriHandler = LocalUriHandler.current
    var expanded by remember { mutableStateOf(false) }
    SectionBlock("Get your CAS by email") {
        SectionCard(
            contentPadding = PaddingValues(
                horizontal = HfSpace.Xl,
                vertical = HfSpace.Sm,
            ),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = HfShape.MinTouchTarget)
                    .clickable(role = Role.Button) { expanded = !expanded }
                    .padding(vertical = HfSpace.Sm),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(HfSpace.Md),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Request a mailback CAS & share it here",
                        color = HfColors.Ivory,
                        style = HfTextStyles.CardTitle,
                    )
                    Text(
                        text = "CAMS, MFCentral or KFintech — no mailbox access needed",
                        color = HfColors.Secondary,
                        style = HfTextStyles.Caption,
                    )
                }
                HfIcon(
                    icon = if (expanded) HfIcons.chevronDown else HfIcons.chevronRight,
                    contentDescription = if (expanded) "Collapse" else "Expand",
                    tint = HfColors.Secondary,
                )
            }
            if (expanded) {
                Hairline()
                Column(
                    modifier = Modifier.padding(vertical = HfSpace.Md),
                    verticalArrangement = Arrangement.spacedBy(HfSpace.Xs),
                ) {
                    Text(
                        text = "1. Choose Detailed CAS from your first investment date " +
                            "and set a password you remember.",
                        color = HfColors.Secondary,
                        style = HfTextStyles.BodySmall,
                    )
                    Text(
                        text = "2. When the email arrives, tap the PDF attachment " +
                            "and choose Share or Open with Homefolio.",
                        color = HfColors.Secondary,
                        style = HfTextStyles.BodySmall,
                    )
                    Text(
                        text = "3. Enter the password once (optionally saved in " +
                            "Android Keystore) and review every row before importing.",
                        color = HfColors.Secondary,
                        style = HfTextStyles.BodySmall,
                    )
                }
                CAS_PORTALS.forEach { portal ->
                    Hairline()
                    CasPortalRow(
                        portal = portal,
                        onOpen = {
                            runCatching { uriHandler.openUri(portal.url) }
                        },
                    )
                }
                Hairline()
                Text(
                    text = "Opens in your browser. Homefolio never asks for your " +
                        "email, PAN, or mailbox password.",
                    color = HfColors.MutedSlate,
                    style = HfTextStyles.Caption,
                    modifier = Modifier.padding(vertical = HfSpace.Sm),
                )
            }
        }
    }
}

@Composable
private fun CasPortalRow(
    portal: CasPortal,
    onOpen: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = HfShape.MinTouchTarget)
            .clickable(role = Role.Button, onClick = onOpen)
            .padding(vertical = HfSpace.Sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(HfSpace.Md),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = portal.name,
                color = HfColors.Champagne,
                style = HfTextStyles.Label,
            )
            Text(
                text = portal.subtitle,
                color = HfColors.MutedSlate,
                style = HfTextStyles.Caption,
            )
        }
        HfIcon(
            icon = HfIcons.chevronRight,
            contentDescription = "Open ${portal.name}",
            tint = HfColors.Secondary,
        )
    }
}


