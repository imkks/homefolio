package com.homefolio.app.feature.backup

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.homefolio.app.data.backup.ScheduledBackup
import com.homefolio.app.data.backup.ScheduledBackupConfig
import com.homefolio.app.data.backup.ScheduledBackupStore
import com.homefolio.app.ui.components.BodyText
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfDialog
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.HfSpace
import com.homefolio.app.ui.components.HfTextStyles
import com.homefolio.app.ui.components.SecondaryButton
import com.homefolio.app.ui.components.SectionTitle
import com.homefolio.app.ui.components.SwitchRow
import com.homefolio.app.ui.components.hfFieldColors
import com.homefolio.app.ui.state.HomefolioStateHolder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Scheduled encrypted backups + undo-last-restore, under the manual
 * backup section in the Privacy centre.
 *
 * Setup is folder first (SAF tree picker), then password: the
 * password is wrapped in the Android Keystore so the daily worker
 * can run while the phone is locked — the copy says exactly that.
 * Turning the switch off forgets the password and stops the worker;
 * copies already written stay in the folder.
 */
@Composable
fun ScheduledBackupSection(state: HomefolioStateHolder) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember(context) { ScheduledBackupStore(context) }
    val config by store.config.collectAsState(initial = ScheduledBackupConfig())
    val data by state.data.collectAsState()

    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var pickedFolder by remember { mutableStateOf<Uri?>(null) }
    var undoAvailable by remember(state, data.events.size) {
        mutableStateOf(state.backupStore().hasPreRestoreSnapshot())
    }

    val folderLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri == null) {
            status = "No folder picked. Scheduled backups stay off."
        } else {
            pickedFolder = uri
        }
    }

    Column {
        SectionTitle("Scheduled backups")
        Spacer(Modifier.height(HfSpace.Md))
        Hairline()
        Column(modifier = Modifier.padding(vertical = HfSpace.Lg)) {
            BodyText(
                "Write an encrypted backup to a folder you pick — a " +
                    "cloud drive or USB folder — once a day, keeping " +
                    "the newest ${ScheduledBackup.DAILY_KEEP} daily and " +
                    "${ScheduledBackup.MONTHLY_KEEP} monthly copies. " +
                    "Nothing is uploaded by Homefolio; the folder's " +
                    "own app does any syncing.",
            )
            Spacer(Modifier.height(HfSpace.Sm))
            Text(
                text = "The backup password is saved encrypted on " +
                    "this phone so backups can run while it is locked. " +
                    "Without that password nobody can open the copies, " +
                    "including us — keep it somewhere safe too.",
                color = HfColors.MutedSlate,
                style = HfTextStyles.Caption,
            )
            Spacer(Modifier.height(HfSpace.Md))
            SwitchRow(
                label = "Daily encrypted backup",
                subtitle = if (config.isConfigured) {
                    "On. Copies go to the folder you picked."
                } else {
                    "Off. Pick a folder and set a password to turn it on."
                },
                checked = config.isConfigured,
                onCheckedChange = { turningOn ->
                    if (busy) return@SwitchRow
                    if (turningOn) {
                        folderLauncher.launch(null)
                    } else {
                        busy = true
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) { store.disable() }
                                status = "Scheduled backups are off. " +
                                    "Copies already in the folder were " +
                                    "left as they are."
                            } finally {
                                busy = false
                            }
                        }
                    }
                },
            )
            val shownStatus = status ?: config.lastStatus
            if (shownStatus != null) {
                Spacer(Modifier.height(HfSpace.Md))
                Text(
                    text = shownStatus,
                    modifier = Modifier.semantics {
                        liveRegion = LiveRegionMode.Polite
                    },
                    color = HfColors.Secondary,
                    style = HfTextStyles.BodySmall,
                )
            }
            if (undoAvailable) {
                Spacer(Modifier.height(HfSpace.Lg))
                BodyText(
                    "A restore replaced or merged into this ledger. " +
                        "The ledger from before that restore is kept " +
                        "encrypted on this phone until the next restore.",
                )
                Spacer(Modifier.height(HfSpace.Md))
                SecondaryButton(
                    text = if (busy) "Working" else "Undo last restore",
                    onClick = {
                        busy = true
                        scope.launch {
                            try {
                                val result = withContext(Dispatchers.IO) {
                                    state.backupStore().undoLastRestore()
                                }
                                undoAvailable = false
                                status = if (result == null) {
                                    "There is no restore left to undo."
                                } else {
                                    "Restore undone. This phone again " +
                                        "holds ${result.backupCounts.describe()}. " +
                                        "Price feeds are off until you " +
                                        "allow them again in Privacy." +
                                        (result.postCommitWarning
                                            ?.let { " $it" } ?: "")
                                }
                            } catch (e: Exception) {
                                status = "Undo failed, so nothing was " +
                                    "changed. Your ledger is as it was."
                            } finally {
                                busy = false
                            }
                        }
                    },
                    enabled = !busy,
                )
            }
        }
        Hairline()
    }

    pickedFolder?.let { folder ->
        ScheduledPasswordDialog(
            busy = busy,
            onDismiss = { if (!busy) pickedFolder = null },
            onSubmit = { password ->
                busy = true
                scope.launch {
                    try {
                        status = withContext(Dispatchers.IO) {
                            store.enable(folder, password)
                        }
                        pickedFolder = null
                    } catch (e: Exception) {
                        status = "Scheduled backups could not be " +
                            "turned on for that folder. Pick a folder " +
                            "Homefolio can write to and try again."
                        pickedFolder = null
                    } finally {
                        password.fill('\u0000')
                        busy = false
                    }
                }
            },
        )
    }
}

@Composable
private fun ScheduledPasswordDialog(
    busy: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (CharArray) -> Unit,
) {
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    HfDialog(
        onDismissRequest = onDismiss,
        title = "Scheduled backup password",
        confirmText = if (busy) "Turning on" else "Turn on scheduled backups",
        busy = busy,
        onConfirm = {
            error = when {
                password.length < 8 ->
                    "Use at least 8 characters. This password is the " +
                        "only way to open the scheduled copies."
                password != confirm -> "The two passwords do not match."
                else -> null
            }
            if (error == null) onSubmit(password.toCharArray())
        },
    ) {
        Text(
            text = "Every scheduled copy is encrypted with this " +
                "password. It is saved encrypted on this phone so " +
                "backups can run while the phone is locked.",
            color = HfColors.Secondary,
            style = HfTextStyles.BodySmall,
        )
        Spacer(Modifier.height(HfSpace.Md))
        PasswordField("Backup password", password) { password = it }
        Spacer(Modifier.height(HfSpace.Md))
        PasswordField("Password again", confirm) { confirm = it }
        if (error != null) {
            Spacer(Modifier.height(HfSpace.Md))
            Text(
                text = error!!,
                modifier = Modifier.semantics {
                    liveRegion = LiveRegionMode.Polite
                },
                color = HfColors.Secondary,
                style = HfTextStyles.BodySmall,
            )
        }
    }
}

@Composable
private fun PasswordField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        colors = hfFieldColors(),
        shape = RoundedCornerShape(HfShape.ControlRadius),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(HfShape.ControlRadius))
            .heightIn(min = 56.dp)
            .semantics { contentDescription = label },
    )
}
