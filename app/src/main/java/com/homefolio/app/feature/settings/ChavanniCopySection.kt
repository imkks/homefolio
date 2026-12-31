package com.homefolio.app.feature.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import com.homefolio.app.data.chavannicopy.ChavanniCopyException
import com.homefolio.app.data.chavannicopy.ChavanniCopyImporter
import com.homefolio.app.data.chavannicopy.ChavanniCopyProgress
import com.homefolio.app.data.chavannicopy.ChavanniCopyReport
import com.homefolio.app.data.chavannicopy.ChavanniPassphraseRequired
import com.homefolio.app.data.chavannicopy.ChavanniTableDisposition
import com.homefolio.app.ui.components.BodyText
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfDialog
import com.homefolio.app.ui.components.HfIcon
import com.homefolio.app.ui.components.HfIcons
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.HfSpace
import com.homefolio.app.ui.components.HfTextStyles
import com.homefolio.app.ui.components.PrimaryButton
import com.homefolio.app.ui.components.QuietAction
import com.homefolio.app.ui.components.SectionTitle
import com.homefolio.app.ui.components.hfFieldColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * "Copy from Chavanni" — Settings section + onboarding door.
 *
 * Say-more-with-less: one line of promise, one button, stage text
 * while working, counts before anything is written, and the full
 * explanation in the guide (docs/chavanni-copy-guide-section.html
 * is the copy for the coordinator to merge). The preview dialog is
 * the one place flags appear, because that is where the decision
 * happens; nothing verbose lives on the section itself.
 *
 * Coordinator wiring: construct [ChavanniCopyImporter] with the
 * app database + context (like backupStore()), place
 * [ChavanniCopySection] in Settings (Sync & Backups) and
 * [ChavanniCopyOnboardingDoor] among the first-run doors, and
 * refresh portfolio state from [onCopied].
 */
@Composable
fun ChavanniCopySection(
    importer: ChavanniCopyImporter,
    onCopied: () -> Unit = {},
    onGuide: (() -> Unit)? = null,
) {
    val controller = rememberChavanniCopyController(importer, onCopied)
    Column {
        SectionTitle("Copy from Chavanni")
        Spacer(Modifier.height(HfSpace.Md))
        Hairline()
        Column(modifier = Modifier.padding(vertical = HfSpace.Lg)) {
            BodyText(
                "Bring your whole Chavanni ledger here — people, " +
                    "accounts, entries and prices — from chavanni.db " +
                    "or an encrypted Chavanni backup. Read on this " +
                    "phone; Chavanni is not changed.",
            )
            Spacer(Modifier.height(HfSpace.Sm))
            Text(
                text = "Copying again adds only what is new. " +
                    "Passwords, passkeys and connected apps stay " +
                    "in Chavanni. The encrypted backup is the " +
                    "complete copy — a plain chavanni.db copied " +
                    "while Chavanni was running can be stale " +
                    "(recent rows may sit in its -wal file).",
                style = HfTextStyles.BodySmall
                    .copy(color = HfColors.Secondary),
            )
            Spacer(Modifier.height(HfSpace.Lg))
            PrimaryButton(
                text = if (controller.busy) {
                    controller.stageLabel
                } else {
                    "Choose Chavanni file"
                },
                onClick = controller::pickFile,
                enabled = !controller.busy,
            )
            if (controller.busy) {
                Spacer(Modifier.height(HfSpace.Sm))
                QuietAction(
                    text = "Cancel copy",
                    onClick = controller::cancel,
                )
            }
            controller.status?.let { status ->
                Spacer(Modifier.height(HfSpace.Md))
                Text(
                    text = status,
                    modifier = Modifier.semantics {
                        liveRegion = LiveRegionMode.Polite
                    },
                    color = if (controller.statusIsError) {
                        HfColors.LossRose
                    } else {
                        HfColors.Secondary
                    },
                    style = HfTextStyles.BodySmall,
                )
            }
            if (onGuide != null) {
                Spacer(Modifier.height(HfSpace.Sm))
                QuietAction(
                    text = "What copies, what stays · Guide",
                    onClick = onGuide,
                )
            }
        }
        Hairline()
    }
    controller.Dialogs()
}

/** First-run door, same grammar as the other onboarding doors. */
@Composable
fun ChavanniCopyOnboardingDoor(
    importer: ChavanniCopyImporter,
    onCopied: () -> Unit = {},
    enabled: Boolean = true,
) {
    val controller = rememberChavanniCopyController(importer, onCopied)
    val active = enabled && !controller.busy
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = HfShape.MinTouchTarget)
            .then(
                if (active) Modifier
                else Modifier.graphicsLayer { alpha = 0.45f },
            )
            .clickable(role = Role.Button, enabled = active) {
                controller.pickFile()
            }
            .semantics(mergeDescendants = true) {
                contentDescription =
                    "Copy from Chavanni. Your existing ledger, " +
                        "brought over whole"
            }
            .padding(vertical = HfSpace.Md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HfIcon(
            icon = HfIcons.doc,
            contentDescription = null,
            tint = HfColors.Secondary,
        )
        Spacer(Modifier.width(HfSpace.Lg))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Copy from Chavanni",
                style = HfTextStyles.CardTitle
                    .copy(color = HfColors.Ivory),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(HfSpace.Xs))
            Text(
                text = if (controller.busy) {
                    controller.stageLabel
                } else {
                    controller.status
                        ?: "Your existing ledger, brought over whole"
                },
                style = HfTextStyles.BodySmall.copy(
                    color = if (controller.statusIsError) {
                        HfColors.LossRose
                    } else {
                        HfColors.Secondary
                    },
                ),
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (controller.busy) {
            QuietAction(text = "Cancel", onClick = controller::cancel)
        } else {
            HfIcon(
                icon = HfIcons.chevronRight,
                contentDescription = null,
                tint = HfColors.MutedSlate,
            )
        }
    }
    controller.Dialogs()
}

// ---------------------------------------------------------------------
// Shared flow: pick -> (passphrase) -> preview counts -> commit.
// ---------------------------------------------------------------------

private class ChavanniCopyController(
    private val importer: ChavanniCopyImporter,
    private val onCopied: () -> Unit,
    private val scope: kotlinx.coroutines.CoroutineScope,
) {
    var busy by mutableStateOf(false)
        private set
    var stageLabel by mutableStateOf("Working")
        private set
    var status by mutableStateOf<String?>(null)
        private set
    var statusIsError by mutableStateOf(false)
        private set

    private var job: Job? = null
    private var pickedUri by mutableStateOf<Uri?>(null)
    private var passphraseNeeded by mutableStateOf(false)
    private var prepared by
        mutableStateOf<ChavanniCopyImporter.PreparedCopy?>(null)

    /** Set by the composable that owns the activity-result launcher. */
    var launchPicker: () -> Unit = {}

    fun pickFile() {
        if (busy) return
        status = null
        statusIsError = false
        launchPicker()
    }

    fun onPicked(uri: Uri?) {
        if (uri == null) return
        pickedUri = uri
        prepare(passphrase = null)
    }

    fun cancel() {
        job?.cancel()
    }

    private fun prepare(passphrase: CharArray?) {
        val uri = pickedUri ?: return
        busy = true
        stageLabel = "Reading the file"
        job = scope.launch {
            try {
                prepared = importer.prepare(uri, passphrase) { progress ->
                    stageLabel = progressLabel(progress)
                }
            } catch (e: ChavanniPassphraseRequired) {
                passphraseNeeded = true
            } catch (e: CancellationException) {
                status = "Copy cancelled. Nothing was changed."
                statusIsError = false
            } catch (e: ChavanniCopyException) {
                status = e.message
                statusIsError = true
            } catch (e: Exception) {
                status = "That file could not be copied. " +
                    "Nothing was changed."
                statusIsError = true
            } finally {
                busy = false
            }
        }
    }

    private fun commit() {
        val ready = prepared ?: return
        prepared = null
        busy = true
        stageLabel = "Copying into Homefolio"
        job = scope.launch {
            try {
                val report = importer.commit(ready) { progress ->
                    stageLabel = progressLabel(progress)
                }
                status = report.summaryLine() + ". " +
                    if (report.flags.isEmpty()) {
                        "Everything Chavanni held is here."
                    } else {
                        "Some rows need a look — see the guide."
                    }
                statusIsError = false
                onCopied()
            } catch (e: CancellationException) {
                status = "Copy cancelled. Nothing was changed."
                statusIsError = false
            } catch (e: ChavanniCopyException) {
                status = e.message
                statusIsError = true
            } catch (e: Exception) {
                status = "The copy did not finish, so nothing " +
                    "was changed. Try again."
                statusIsError = true
            } finally {
                busy = false
            }
        }
    }

    private fun progressLabel(progress: ChavanniCopyProgress): String =
        if (progress.total > 0 && progress.done > 0) {
            "${progress.stage.label} · " +
                "${progress.done.coerceAtMost(progress.total)}" +
                " of ${progress.total}"
        } else {
            progress.stage.label
        }

    @Composable
    fun Dialogs() {
        if (passphraseNeeded) {
            PassphraseDialog(
                busy = busy,
                onDismiss = {
                    if (!busy) {
                        passphraseNeeded = false
                        status = "Copy cancelled. Nothing was changed."
                        statusIsError = false
                    }
                },
                onSubmit = { passphrase ->
                    passphraseNeeded = false
                    prepare(passphrase)
                },
            )
        }
        prepared?.let { ready ->
            PreviewDialog(
                report = ready.report,
                onDismiss = {
                    prepared = null
                    status = "Not copied. Nothing was changed."
                    statusIsError = false
                },
                onConfirm = { commit() },
            )
        }
    }
}

@Composable
private fun rememberChavanniCopyController(
    importer: ChavanniCopyImporter,
    onCopied: () -> Unit,
): ChavanniCopyController {
    val scope = rememberCoroutineScope()
    val controller = remember(importer) {
        ChavanniCopyController(importer, onCopied, scope)
    }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> controller.onPicked(uri) }
    controller.launchPicker = { launcher.launch(arrayOf("*/*")) }
    return controller
}

@Composable
private fun PassphraseDialog(
    busy: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (CharArray) -> Unit,
) {
    var passphrase by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    HfDialog(
        onDismissRequest = onDismiss,
        title = "Chavanni backup passphrase",
        confirmText = if (busy) "Opening backup" else "Open backup",
        busy = busy,
        confirmEnabled = !busy,
        onConfirm = {
            if (passphrase.isEmpty()) {
                error = "Enter the passphrase you set in Chavanni."
            } else {
                val chars = passphrase.toCharArray()
                passphrase = ""
                onSubmit(chars)
            }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Md)) {
            BodyText(
                "This is an encrypted Chavanni backup. The " +
                    "passphrase opens it on this phone only; it is " +
                    "never stored or sent anywhere.",
            )
            OutlinedTextField(
                value = passphrase,
                onValueChange = {
                    passphrase = it
                    error = null
                },
                label = { Text("Passphrase") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                ),
                colors = hfFieldColors(),
                modifier = Modifier.fillMaxWidth(),
            )
            error?.let {
                Text(
                    text = it,
                    color = HfColors.LossRose,
                    style = HfTextStyles.BodySmall,
                )
            }
        }
    }
}

@Composable
private fun PreviewDialog(
    report: ChavanniCopyReport,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    HfDialog(
        onDismissRequest = onDismiss,
        title = "Copy from Chavanni?",
        confirmText = "Copy into Homefolio",
        dismissText = "Not now",
        onConfirm = onConfirm,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Md)) {
            BodyText(report.summaryLine() + ".")
            val preserved = report.tables.count {
                it.disposition == ChavanniTableDisposition.PRESERVED &&
                    it.sourceRows > 0
            }
            val skipped = report.tables.count {
                it.disposition == ChavanniTableDisposition.SKIPPED
            }
            Text(
                text = "Prices, statement balances and import " +
                    "history come too. $preserved kinds of records " +
                    "Homefolio cannot show yet are kept safely " +
                    "inside the app for when it can. $skipped kinds " +
                    "— passwords, passkeys, connected apps, " +
                    "plugins — stay in Chavanni.",
                style = HfTextStyles.BodySmall
                    .copy(color = HfColors.Secondary),
            )
            if (report.flags.isNotEmpty()) {
                Text(
                    text = "Worth knowing",
                    style = HfTextStyles.Label
                        .copy(color = HfColors.Ivory),
                )
                // Every flag, critical (double-counting) first —
                // the dialog scrolls, and a take(6) cut hid the
                // one warning the decision depends on.
                report.flags.forEach { flag ->
                    Text(
                        text = "· " + flag.replaceFirstChar {
                            it.uppercase()
                        },
                        style = HfTextStyles.BodySmall
                            .copy(color = HfColors.Secondary),
                    )
                }
            }
            Text(
                text = "Nothing is written until you tap Copy, " +
                    "and cancelling leaves Homefolio exactly as " +
                    "it is.",
                style = HfTextStyles.BodySmall
                    .copy(color = HfColors.Secondary),
            )
        }
    }
}
