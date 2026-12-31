package com.homefolio.app.feature.backup

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.homefolio.app.data.backup.BackupException
import com.homefolio.app.data.backup.BackupFormat
import com.homefolio.app.data.backup.BackupPayload
import com.homefolio.app.data.backup.MergePlan
import com.homefolio.app.data.backup.RestoreMode
import com.homefolio.app.ui.components.BodyText
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.hfFieldColors
import com.homefolio.app.ui.components.HfDialog
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.HfSpace
import com.homefolio.app.ui.components.HfTextStyles
import com.homefolio.app.ui.components.PrimaryButton
import com.homefolio.app.ui.components.SecondaryButton
import com.homefolio.app.ui.components.SectionTitle
import com.homefolio.app.ui.state.HomefolioStateHolder
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Encrypted backup section. Its home is the Privacy centre;
 * Settings links here instead of duplicating the section.
 *
 * Export: password (entered twice) → AES-256-GCM file → SAF save or
 * share sheet. Restore: SAF picker → password → preview counts →
 * replace-or-merge choice → one transaction. Copy is deliberately
 * plain about the two irreversible facts: a forgotten backup password
 * cannot be recovered by anyone, and replace deletes what is on this
 * phone now. Passwords live in dialog state only long enough to be
 * handed to the store as a wiped CharArray; they are never logged.
 *
 * Unslop: hairline ledger group, one champagne primary, sentence
 * case, no green, HfSpace/HfShape tokens, HfDialog dialogs.
 */
@Composable
fun BackupSection(state: HomefolioStateHolder) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember(state) { state.backupStore() }
    val data by state.data.collectAsState()

    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var exportDialogShown by remember { mutableStateOf(false) }
    var pendingExport by remember { mutableStateOf<ByteArray?>(null) }
    var pickedBackup by remember { mutableStateOf<ByteArray?>(null) }
    var restorePreview by remember { mutableStateOf<RestorePreview?>(null) }

    val saveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(BackupFormat.MIME_TYPE),
    ) { uri ->
        val bytes = pendingExport
        pendingExport = null
        if (uri == null || bytes == null) {
            status = "Backup not saved. Nothing was written."
            return@rememberLauncherForActivityResult
        }
        busy = true
        scope.launch {
            status = try {
                withContext(Dispatchers.IO) {
                    val stream = context.contentResolver.openOutputStream(uri, "wt")
                        ?: error("no stream")
                    stream.use { it.write(bytes) }
                }
                "Encrypted backup saved. Keep the password somewhere safe — " +
                    "without it, nobody can open the file, including us."
            } catch (e: Exception) {
                "The backup could not be written there. Try saving it again, " +
                    "or pick a different place."
            } finally {
                busy = false
            }
        }
    }

    val openLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) { readPickedBackup(context, uri) }
                if (bytes == null || !BackupFormat.looksLikeBackup(bytes)) {
                    status = "That is not a Homefolio backup file. Pick the " +
                        ".hfbackup file you saved from Homefolio."
                } else {
                    pickedBackup = bytes
                }
            } catch (e: Exception) {
                status = "That file could not be read. Nothing on this phone was changed."
            } finally {
                busy = false
            }
        }
    }

    Column {
        SectionTitle("Encrypted backup")
        Spacer(Modifier.height(HfSpace.Md))
        Hairline()
        Column(modifier = Modifier.padding(vertical = HfSpace.Lg)) {
            BodyText(
                "Save your whole ledger — people, accounts, holdings, " +
                    "entries and prices — as one password-encrypted file " +
                    "you keep wherever you like. Homefolio has no server, " +
                    "so this file is the only copy that survives losing " +
                    "this phone.",
            )
            Spacer(Modifier.height(HfSpace.Sm))
            MutedText(
                "Saved statement passwords and price-feed consent are " +
                    "never in the backup. A restored phone asks for both " +
                    "again. PANs stay masked, as everywhere in Homefolio.",
            )
            if (data.isSample) {
                Spacer(Modifier.height(HfSpace.Sm))
                MutedText(
                    "Sample data can't be backed up. " +
                        "Leave sample first.",
                )
            }
            Spacer(Modifier.height(HfSpace.Lg))
            PrimaryButton(
                text = if (busy) "Working" else "Save encrypted backup",
                onClick = { exportDialogShown = true },
                enabled = !busy && !data.isSample,
            )
            Spacer(Modifier.height(HfSpace.Md))
            SecondaryButton(
                text = "Restore from backup",
                onClick = { openLauncher.launch(arrayOf("*/*")) },
                enabled = !busy,
            )
            if (status != null) {
                Spacer(Modifier.height(HfSpace.Md))
                Text(
                    text = status!!,
                    modifier = Modifier.semantics {
                        liveRegion = LiveRegionMode.Polite
                    },
                    color = HfColors.Secondary,
                    style = HfTextStyles.BodySmall,
                )
            }
        }
        Hairline()
    }

    if (exportDialogShown) {
        ExportDialog(
            busy = busy,
            onDismiss = { if (!busy) exportDialogShown = false },
            onSave = { password ->
                busy = true
                scope.launch {
                    try {
                        val bytes = withContext(Dispatchers.Default) {
                            store.exportEncrypted(password)
                        }
                        pendingExport = bytes
                        exportDialogShown = false
                        saveLauncher.launch(backupFileName())
                    } catch (e: Exception) {
                        status = "The backup could not be created. " +
                            "Nothing was written."
                        exportDialogShown = false
                    } finally {
                        busy = false
                    }
                }
            },
            onShare = { password ->
                busy = true
                scope.launch {
                    try {
                        val bytes = withContext(Dispatchers.Default) {
                            store.exportEncrypted(password)
                        }
                        withContext(Dispatchers.IO) {
                            shareBackupFile(context, bytes)
                        }
                        status = "Backup ready to share. Anyone with the " +
                            "file and its password can read your ledger, " +
                            "so send the password separately."
                        exportDialogShown = false
                    } catch (e: Exception) {
                        status = "The backup could not be shared. " +
                            "Try saving it to a file instead."
                        exportDialogShown = false
                    } finally {
                        busy = false
                    }
                }
            },
        )
    }

    pickedBackup?.let { bytes ->
        RestorePasswordDialog(
            busy = busy,
            onDismiss = { if (!busy) pickedBackup = null },
            onSubmit = { password, reportError ->
                busy = true
                scope.launch {
                    try {
                        val payload = withContext(Dispatchers.Default) {
                            store.decryptPayload(bytes, password)
                        }
                        val plan = withContext(Dispatchers.IO) {
                            store.previewMerge(payload)
                        }
                        pickedBackup = null
                        restorePreview = RestorePreview(payload, plan)
                    } catch (e: BackupException) {
                        reportError(plainBackupError(e))
                    } catch (e: Exception) {
                        reportError(
                            "That backup could not be opened. Nothing on " +
                                "this phone was changed.",
                        )
                    } finally {
                        busy = false
                    }
                }
            },
        )
    }

    restorePreview?.let { preview ->
        RestorePreviewDialog(
            preview = preview,
            currentPeople = data.people.size,
            currentAccounts = data.accounts.size,
            currentEvents = data.events.size,
            isSample = data.isSample,
            busy = busy,
            onDismiss = { if (!busy) restorePreview = null },
            onRestore = { mode ->
                busy = true
                scope.launch {
                    try {
                        val result = withContext(Dispatchers.IO) {
                            store.restore(preview.payload, mode)
                        }
                        restorePreview = null
                        status = when (mode) {
                            RestoreMode.REPLACE ->
                                "Backup restored. This phone now holds " +
                                    "${result.backupCounts.describe()}. " +
                                    "Price feeds are off until you allow " +
                                    "them again in Privacy."
                            RestoreMode.MERGE ->
                                "Backup merged: ${result.newEvents} new " +
                                    "ledger ${if (result.newEvents == 1) "entry" else "entries"} " +
                                    "added, ${result.duplicateEvents} already " +
                                    "here and skipped. Your settings were kept."
                        } + (result.postCommitWarning?.let { " $it" } ?: "") +
                            if (!result.preRestoreSnapshotSaved) {
                                " No undo snapshot could be saved for " +
                                    "this restore."
                            } else {
                                ""
                            }
                    } catch (e: BackupException) {
                        status = plainBackupError(e)
                    } catch (e: Exception) {
                        status = "Restore failed, so nothing was changed. " +
                            "Your ledger is as it was."
                    } finally {
                        busy = false
                    }
                }
            },
        )
    }
}

/**
 * Reusable encrypted-backup restore host (SAF picker -> password ->
 * preview -> replace/merge). Used on FirstRunScreen so a user moving
 * to a new phone can restore directly without creating an empty ledger
 * first.
 */
@Composable
fun BackupRestoreHost(
    state: HomefolioStateHolder,
    onRestored: () -> Unit = {},
    content: @Composable (launchRestore: () -> Unit, status: String?, busy: Boolean) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember(state) { state.backupStore() }
    val data by state.data.collectAsState()

    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var pickedBackup by remember { mutableStateOf<ByteArray?>(null) }
    var restorePreview by remember { mutableStateOf<RestorePreview?>(null) }

    val openLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        status = null
        scope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) { readPickedBackup(context, uri) }
                if (bytes == null || !BackupFormat.looksLikeBackup(bytes)) {
                    status = "That is not a Homefolio backup file. Pick the " +
                        ".hfbackup file you saved from Homefolio."
                } else {
                    pickedBackup = bytes
                }
            } catch (e: BackupException) {
                status = plainBackupError(e)
            } catch (e: Exception) {
                status = "That file could not be read. Nothing on this phone was changed."
            } finally {
                busy = false
            }
        }
    }

    content(
        { if (!busy) openLauncher.launch(arrayOf("*/*")) },
        status,
        busy,
    )

    pickedBackup?.let { bytes ->
        RestorePasswordDialog(
            busy = busy,
            onDismiss = { if (!busy) pickedBackup = null },
            onSubmit = { password, reportError ->
                busy = true
                scope.launch {
                    try {
                        val payload = withContext(Dispatchers.Default) {
                            store.decryptPayload(bytes, password)
                        }
                        val plan = withContext(Dispatchers.IO) {
                            store.previewMerge(payload)
                        }
                        pickedBackup = null
                        restorePreview = RestorePreview(payload, plan)
                    } catch (e: BackupException) {
                        reportError(plainBackupError(e))
                    } catch (e: Exception) {
                        reportError(
                            "That backup could not be opened. Nothing on " +
                                "this phone was changed.",
                        )
                    } finally {
                        busy = false
                    }
                }
            },
        )
    }

    restorePreview?.let { preview ->
        RestorePreviewDialog(
            preview = preview,
            currentPeople = data.people.size,
            currentAccounts = data.accounts.size,
            currentEvents = data.events.size,
            isSample = data.isSample,
            busy = busy,
            onDismiss = { if (!busy) restorePreview = null },
            onRestore = { mode ->
                busy = true
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            store.restore(preview.payload, mode)
                        }
                        restorePreview = null
                        onRestored()
                    } catch (e: BackupException) {
                        status = plainBackupError(e)
                    } catch (e: Exception) {
                        status = "Restore failed, so nothing was changed. " +
                            "Your ledger is as it was."
                    } finally {
                        busy = false
                    }
                }
            },
        )
    }
}

private data class RestorePreview(
    val payload: BackupPayload,
    val mergePlan: MergePlan,
)

// ------------------------------------------------------------------ dialogs

@Composable
private fun ExportDialog(
    busy: Boolean,
    onDismiss: () -> Unit,
    onSave: (CharArray) -> Unit,
    onShare: (CharArray) -> Unit,
) {
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    fun validated(action: (CharArray) -> Unit) {
        error = when {
            password.length < 8 ->
                "Use at least 8 characters. A short phrase you will " +
                    "remember beats a clever password you will not."
            password != confirm -> "The two passwords do not match."
            else -> null
        }
        if (error == null) {
            val chars = password.toCharArray()
            password = ""
            confirm = ""
            action(chars)
        }
    }

    // Three actions (save / share / cancel): HfDialog carries save and
    // cancel; share sits in the content as a quiet secondary action.
    HfDialog(
        onDismissRequest = onDismiss,
        title = "Backup password",
        confirmText = if (busy) "Saving backup" else "Save backup",
        busy = busy,
        onConfirm = { validated(onSave) },
        confirmEnabled = !busy,
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(HfSpace.Md),
        ) {
            BodyText(
                "This password encrypts the backup file. Homefolio " +
                    "never sees it again and cannot recover it — if " +
                    "you forget it, the backup is unreadable forever.",
            )
            PasswordField(
                value = password,
                onValueChange = { password = it },
                label = "Backup password",
            )
            PasswordField(
                value = confirm,
                onValueChange = { confirm = it },
                label = "Same password again",
            )
            if (error != null) ErrorText(error!!)
            SecondaryButton(
                text = "Share backup",
                onClick = { validated(onShare) },
                enabled = !busy,
            )
        }
    }
}

@Composable
private fun RestorePasswordDialog(
    busy: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (CharArray, (String) -> Unit) -> Unit,
) {
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    HfDialog(
        onDismissRequest = onDismiss,
        title = "Open backup",
        confirmText = if (busy) "Opening backup" else "Open backup",
        busy = busy,
        onConfirm = {
            if (password.isEmpty()) {
                error = "Enter the backup password."
            } else {
                error = null
                val chars = password.toCharArray()
                password = ""
                onSubmit(chars) { message -> error = message }
            }
        },
        confirmEnabled = !busy,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Md)) {
            BodyText(
                "Enter the password this backup was saved with. It " +
                    "is used on this phone only.",
            )
            PasswordField(
                value = password,
                onValueChange = { password = it },
                label = "Backup password",
            )
            if (error != null) ErrorText(error!!)
        }
    }
}

@Composable
private fun RestorePreviewDialog(
    preview: RestorePreview,
    currentPeople: Int,
    currentAccounts: Int,
    currentEvents: Int,
    isSample: Boolean,
    busy: Boolean,
    onDismiss: () -> Unit,
    onRestore: (RestoreMode) -> Unit,
) {
    // Merge is always pre-selected; Replace is never the
    // default, even on an empty/sample phone (§8.8).
    var mode by remember { mutableStateOf(RestoreMode.MERGE) }
    var confirmReplace by remember { mutableStateOf(false) }
    val payload = preview.payload
    val plan = preview.mergePlan
    val exportedDate = remember(payload.exportedAt) {
        payload.exportedAt.atZone(ZoneId.of("Asia/Kolkata"))
            .format(DateTimeFormatter.ofPattern("d MMM yyyy"))
    }
    HfDialog(
        onDismissRequest = onDismiss,
        title = "Restore this backup",
        confirmText = when {
            busy -> "Restoring backup"
            mode == RestoreMode.REPLACE -> "Replace everything"
            else -> "Merge backup"
        },
        onConfirm = {
            if (mode == RestoreMode.REPLACE && !confirmReplace) {
                // Second confirm naming current data removed.
                confirmReplace = true
            } else {
                onRestore(mode)
            }
        },
        confirmEnabled = !busy,
        destructive = mode == RestoreMode.REPLACE,
        busy = busy,
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(HfSpace.Md),
        ) {
            BodyText(
                "Saved on $exportedDate. It holds " +
                    "${payload.counts.describe()}.",
            )
            BodyText(
                "This phone now holds $currentPeople " +
                    "${if (currentPeople == 1) "person" else "people"}, " +
                    "$currentAccounts " +
                    "${if (currentAccounts == 1) "account" else "accounts"} and " +
                    "$currentEvents ledger " +
                    "${if (currentEvents == 1) "entry" else "entries"}.",
            )
            ModeRow(
                title = "Merge into this phone",
                body = "Adds ${plan.newEvents} new ledger " +
                    "${if (plan.newEvents == 1) "entry" else "entries"}; " +
                    "${plan.duplicateEvents} already here are skipped, " +
                    "and nothing is deleted. Your settings stay. " +
                    "People and accounts from another phone may " +
                    "appear as extra rows, because masked PANs are " +
                    "never used to guess identity.",
                selected = mode == RestoreMode.MERGE,
                onSelect = {
                    mode = RestoreMode.MERGE
                    confirmReplace = false
                },
            )
            ModeRow(
                title = "Replace everything",
                body = "Deletes the ledger, prices and request log " +
                    "on this phone, then restores the backup. Its " +
                    "display settings come with it; app lock is " +
                    "never weakened — the stronger of this phone's " +
                    "and the backup's lock stays. Price-feed " +
                    "consent resets and must be allowed again, and " +
                    "the saved statement password and column " +
                    "mappings on this phone are cleared. Fund " +
                    "disclosures and the ISIN registry in the " +
                    "backup are restored with it; an older " +
                    "backup without them clears those instead " +
                    "(re-sync from Bulk downloads). The " +
                    "ledger now on this phone is kept as a " +
                    "one-time undo snapshot when it can be saved.",
                selected = mode == RestoreMode.REPLACE,
                onSelect = {
                    mode = RestoreMode.REPLACE
                    confirmReplace = false
                },
            )
            if (plan.importConflicts.isNotEmpty()) {
                MutedText(
                    "${plan.importConflicts.size} import " +
                        (if (plan.importConflicts.size == 1) {
                            "batch in the backup has"
                        } else {
                            "batches in the backup have"
                        }) +
                        " the same ID as a batch here but a " +
                        "different owner or file, so merging skips " +
                        "their rows instead of filing them under " +
                        "the wrong batch.",
                )
            }
            if (confirmReplace && mode == RestoreMode.REPLACE) {
                ErrorText(
                    "Replace removes the current $currentEvents " +
                        "ledger entries on this phone and restores " +
                        "the backup's. A pre-restore snapshot is " +
                        "saved first. Tap Replace everything " +
                        "again to confirm.",
                )
            }
            MutedText(
                "Either way, saved statement passwords are not " +
                    "restored — they were never in the backup. " +
                    "Merging keeps this phone's saved password " +
                    "and column mappings; replacing clears them.",
            )
        }
    }
}

@Composable
private fun ModeRow(
    title: String,
    body: String,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(HfShape.ControlRadius))
            .selectable(selected = selected, role = Role.RadioButton) { onSelect() }
            .padding(vertical = HfSpace.Sm),
        verticalAlignment = Alignment.Top,
    ) {
        // Slot is one Label line tall so the 20dp radio circle centres
        // on the title's first line at any font scale. The row itself is
        // the selectable radio target, so the button takes no clicks of
        // its own (one focus stop, not two).
        val labelLineHeight = with(LocalDensity.current) {
            HfTextStyles.Label.lineHeight.toDp()
        }
        Box(
            modifier = Modifier.size(width = 24.dp, height = labelLineHeight),
            contentAlignment = Alignment.Center,
        ) {
            RadioButton(
                selected = selected,
                onClick = null,
                colors = RadioButtonDefaults.colors(
                    selectedColor = HfColors.Champagne,
                    unselectedColor = HfColors.MutedSlate,
                ),
            )
        }
        Spacer(Modifier.width(HfSpace.Sm))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = HfColors.Ivory,
                style = HfTextStyles.Label,
            )
            Spacer(Modifier.height(HfSpace.Xs))
            MutedText(body)
        }
    }
}

// ------------------------------------------------------------------- pieces

@Composable
private fun MutedText(text: String) {
    Text(
        text = text,
        color = HfColors.MutedSlate,
        style = HfTextStyles.Caption,
    )
}

@Composable
private fun ErrorText(text: String) {
    Text(
        text = text,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        color = HfColors.LossRose,
        style = HfTextStyles.BodySmall,
    )
}

@Composable
private fun PasswordField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
) {
    Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Sm)) {
        Text(
            text = label,
            color = HfColors.Ivory,
            style = HfTextStyles.Label,
        )
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = HfTextStyles.Input.copy(color = HfColors.Ivory,
            ),
            shape = RoundedCornerShape(HfShape.ControlRadius),
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            colors = hfFieldColors(),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .semantics { contentDescription = label },
        )
    }
}

// --------------------------------------------------------------------- files

/** Neutral name, date only — never a name, PAN or account detail. */
private fun backupFileName(): String {
    val date = LocalDate.now(ZoneId.of("Asia/Kolkata"))
    return "homefolio-backup-$date.${BackupFormat.FILE_EXTENSION}"
}

private fun readPickedBackup(
    context: android.content.Context,
    uri: Uri,
): ByteArray? {
    val stream = context.contentResolver.openInputStream(uri) ?: return null
    return stream.use { input ->
        val buffer = ByteArray(64 * 1024)
        val out = java.io.ByteArrayOutputStream()
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            out.write(buffer, 0, read)
            if (out.size() > BackupFormat.MAX_FILE_BYTES) {
                throw BackupException.InvalidFile(
                    "This file is too large to be a Homefolio backup.",
                )
            }
        }
        out.toByteArray()
    }
}

/**
 * Share via a single encrypted file in app cache. Only ciphertext
 * ever touches disk; the same neutral name is overwritten each time,
 * and Android may clear cache at any point.
 */
private fun shareBackupFile(context: android.content.Context, bytes: ByteArray) {
    val dir = File(context.cacheDir, "backup").apply { mkdirs() }
    val file = File(dir, backupFileName())
    file.writeBytes(bytes)
    val uri = FileProvider.getUriForFile(
        context,
        "${context.packageName}.fileprovider",
        file,
    )
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = BackupFormat.MIME_TYPE
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, "Homefolio encrypted backup")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, "Share encrypted backup"))
}

/** Plain, actionable backup errors — never a raw exception message. */
private fun plainBackupError(e: BackupException): String = when (e) {
    is BackupException.WrongPasswordOrTampered ->
        "That password did not open this backup, or the file is damaged. " +
            "Check the password and try again. Nothing on this phone was changed."
    is BackupException.InvalidFile ->
        "That file could not be read as a Homefolio backup. Pick the " +
            ".hfbackup file you saved from Homefolio. Nothing was changed."
    else ->
        "That backup could not be opened. Nothing on this phone was changed."
}
