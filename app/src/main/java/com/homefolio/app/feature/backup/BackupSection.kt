package com.homefolio.app.feature.backup

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.homefolio.app.data.backup.BackupException
import com.homefolio.app.data.backup.BackupFormat
import com.homefolio.app.data.backup.BackupPayload
import com.homefolio.app.data.backup.MergePlan
import com.homefolio.app.data.backup.RestoreMode
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.HfType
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
 * Encrypted backup section, shared by Settings and the Privacy centre.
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
 * case, no green, 4dp spacing, 16dp dialog / 12dp control radii.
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
        Spacer(Modifier.height(12.dp))
        Hairline()
        Column(modifier = Modifier.padding(vertical = 16.dp)) {
            BodyText(
                "Save your whole ledger — people, accounts, holdings, " +
                    "entries and prices — as one password-encrypted file " +
                    "you keep wherever you like. Homefolio has no server, " +
                    "so this file is the only copy that survives losing " +
                    "this phone.",
            )
            Spacer(Modifier.height(8.dp))
            MutedText(
                "Saved statement passwords and price-feed consent are " +
                    "never in the backup. A restored phone asks for both " +
                    "again. PANs stay masked, as everywhere in Homefolio.",
            )
            if (data.isSample) {
                Spacer(Modifier.height(8.dp))
                MutedText(
                    "Sample data is on this phone right now. Restoring " +
                        "with Replace removes it; merging would keep the " +
                        "sample rows mixed into your ledger.",
                )
            }
            Spacer(Modifier.height(16.dp))
            PrimaryButton(
                text = if (busy) "Working…" else "Save encrypted backup",
                onClick = { exportDialogShown = true },
                enabled = !busy,
            )
            Spacer(Modifier.height(12.dp))
            SecondaryButton(
                text = "Restore from backup",
                onClick = { openLauncher.launch(arrayOf("*/*")) },
                enabled = !busy,
            )
            if (status != null) {
                Spacer(Modifier.height(12.dp))
                Text(
                    text = status!!,
                    modifier = Modifier.semantics {
                        liveRegion = LiveRegionMode.Polite
                    },
                    color = HfColors.Secondary,
                    fontFamily = HfType.Body,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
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
                        reportError(e.message ?: "That backup could not be opened.")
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
                        }
                    } catch (e: BackupException) {
                        status = e.message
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
                status = e.message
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
                        reportError(e.message ?: "That backup could not be opened.")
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
                        status = e.message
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

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = HfColors.Raised,
        shape = RoundedCornerShape(16.dp),
        title = { DialogTitle("Backup password") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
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
            }
        },
        confirmButton = {
            TextButton(
                onClick = { validated(onSave) },
                enabled = !busy,
                modifier = Modifier.heightIn(min = HfShape.MinTouchTarget),
            ) {
                Text(
                    if (busy) "Working…" else "Save file",
                    color = HfColors.Champagne,
                    fontFamily = HfType.Body,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                )
            }
        },
        dismissButton = {
            Row {
                TextButton(
                    onClick = { validated(onShare) },
                    enabled = !busy,
                    modifier = Modifier.heightIn(min = HfShape.MinTouchTarget),
                ) {
                    Text(
                        "Share",
                        color = HfColors.Secondary,
                        fontFamily = HfType.Body,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                    )
                }
                TextButton(
                    onClick = onDismiss,
                    enabled = !busy,
                    modifier = Modifier.heightIn(min = HfShape.MinTouchTarget),
                ) {
                    Text(
                        "Cancel",
                        color = HfColors.Secondary,
                        fontFamily = HfType.Body,
                        fontSize = 14.sp,
                    )
                }
            }
        },
    )
}

@Composable
private fun RestorePasswordDialog(
    busy: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (CharArray, (String) -> Unit) -> Unit,
) {
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = HfColors.Raised,
        shape = RoundedCornerShape(16.dp),
        title = { DialogTitle("Open backup") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (password.isEmpty()) {
                        error = "Enter the backup password."
                    } else {
                        error = null
                        val chars = password.toCharArray()
                        password = ""
                        onSubmit(chars) { message -> error = message }
                    }
                },
                enabled = !busy,
                modifier = Modifier.heightIn(min = HfShape.MinTouchTarget),
            ) {
                Text(
                    if (busy) "Opening…" else "Open backup",
                    color = HfColors.Champagne,
                    fontFamily = HfType.Body,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !busy,
                modifier = Modifier.heightIn(min = HfShape.MinTouchTarget),
            ) {
                Text(
                    "Cancel",
                    color = HfColors.Secondary,
                    fontFamily = HfType.Body,
                    fontSize = 14.sp,
                )
            }
        },
    )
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
    var mode by remember {
        mutableStateOf(
            if (currentEvents == 0 || isSample) RestoreMode.REPLACE else RestoreMode.MERGE,
        )
    }
    val payload = preview.payload
    val plan = preview.mergePlan
    val exportedDate = remember(payload.exportedAt) {
        payload.exportedAt.atZone(ZoneId.of("Asia/Kolkata"))
            .format(DateTimeFormatter.ofPattern("d MMM yyyy"))
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = HfColors.Raised,
        shape = RoundedCornerShape(16.dp),
        title = { DialogTitle("Restore this backup") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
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
                    onSelect = { mode = RestoreMode.MERGE },
                )
                ModeRow(
                    title = "Replace everything",
                    body = "Deletes the ledger, prices and request log " +
                        "on this phone, then restores the backup exactly, " +
                        "including its display and app-lock settings. " +
                        "Price-feed consent resets and must be allowed " +
                        "again. This cannot be undone.",
                    selected = mode == RestoreMode.REPLACE,
                    onSelect = { mode = RestoreMode.REPLACE },
                )
                MutedText(
                    "Either way, saved statement passwords are not " +
                        "restored — they were never in the backup.",
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onRestore(mode) },
                enabled = !busy,
                modifier = Modifier.heightIn(min = HfShape.MinTouchTarget),
            ) {
                Text(
                    when {
                        busy -> "Restoring…"
                        mode == RestoreMode.REPLACE -> "Replace everything"
                        else -> "Merge backup"
                    },
                    color = if (mode == RestoreMode.REPLACE) {
                        HfColors.LossRose
                    } else {
                        HfColors.Champagne
                    },
                    fontFamily = HfType.Body,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !busy,
                modifier = Modifier.heightIn(min = HfShape.MinTouchTarget),
            ) {
                Text(
                    "Cancel",
                    color = HfColors.Secondary,
                    fontFamily = HfType.Body,
                    fontSize = 14.sp,
                )
            }
        },
    )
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
            .clip(RoundedCornerShape(12.dp))
            .selectable(selected = selected, role = Role.RadioButton) { onSelect() }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        RadioButton(
            selected = selected,
            onClick = onSelect,
            colors = RadioButtonDefaults.colors(
                selectedColor = HfColors.Champagne,
                unselectedColor = HfColors.MutedSlate,
            ),
        )
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = HfColors.Ivory,
                fontFamily = HfType.Body,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                lineHeight = 20.sp,
            )
            Spacer(Modifier.height(4.dp))
            MutedText(body)
        }
    }
}

// ------------------------------------------------------------------- pieces

@Composable
private fun DialogTitle(text: String) {
    Text(
        text = text,
        modifier = Modifier.semantics { heading() },
        color = HfColors.Ivory,
        fontFamily = HfType.Display,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 24.sp,
    )
}

@Composable
private fun BodyText(text: String) {
    Text(
        text = text,
        color = HfColors.Secondary,
        fontFamily = HfType.Body,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    )
}

@Composable
private fun MutedText(text: String) {
    Text(
        text = text,
        color = HfColors.MutedSlate,
        fontFamily = HfType.Body,
        fontSize = 13.sp,
        lineHeight = 20.sp,
    )
}

@Composable
private fun ErrorText(text: String) {
    Text(
        text = text,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        color = HfColors.LossRose,
        fontFamily = HfType.Body,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    )
}

@Composable
private fun PasswordField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = {
            Text(text = label, fontFamily = HfType.Body, fontSize = 14.sp)
        },
        singleLine = true,
        shape = RoundedCornerShape(12.dp),
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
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
