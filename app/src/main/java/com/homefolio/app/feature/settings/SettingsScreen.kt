package com.homefolio.app.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.homefolio.app.BuildConfig
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.text.input.KeyboardType
import com.homefolio.app.data.importing.SavedColumnMappingSummary
import com.homefolio.app.feature.backup.BackupSection
import com.homefolio.app.feature.backup.ScheduledBackupSection
import com.homefolio.app.feature.diagnostics.DiagnosticsSection
import com.homefolio.app.feature.inbox.SavedMappingRow
import com.homefolio.app.feature.manual.AccountFormDialog
import com.homefolio.app.feature.manual.PersonFormDialog
import com.homefolio.app.feature.manual.label
import com.homefolio.app.ui.components.AssetBucket
import com.homefolio.app.ui.theme.LocalThemeLook
import com.homefolio.app.ui.theme.ThemeMode
import com.homefolio.app.ui.components.BodyText
import com.homefolio.app.ui.components.DoubleArchMark
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HfChip
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.SectionCard
import com.homefolio.app.ui.components.hfFieldColors
import com.homefolio.app.ui.components.HfDialog
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.HfSpace
import com.homefolio.app.ui.components.HfTextStyles
import com.homefolio.app.ui.components.NavRow
import com.homefolio.app.ui.components.PrimaryButton
import com.homefolio.app.ui.components.SecondaryButton
import com.homefolio.app.ui.components.SectionTitle
import com.homefolio.app.ui.components.SwitchRow
import com.homefolio.app.ui.components.hfEntrance
import com.homefolio.app.ui.state.HomefolioStateHolder
import com.homefolio.app.ui.state.dateText
import com.homefolio.model.Account
import com.homefolio.model.Person
import com.homefolio.privacy.LockMethod
import com.homefolio.tax.TaxDisclaimer
import com.homefolio.tax.TaxRulesCatalog

/** Web Settings tabs, exact labels and order. */
private enum class SettingsTab(val label: String) {
    GENERAL("General"),
    FAMILY("Family & PANs"),
    SYNC("Sync & Backups"),
    EXTENSIONS("Extensions"),
    SECURITY("Security & Secrets"),
    CONNECTED("Connected apps & AI"),
}

/**
 * Settings in the web tab order: General · Family & PANs ·
 * Sync & Backups · Extensions · Security & Secrets ·
 * Connected apps & AI. Server-shaped tabs (WASM extensions,
 * passkeys/sessions, MCP tokens) state plainly why they do not exist
 * on this phone instead of showing placeholder controls; their
 * on-device equivalents (app lock, saved CAS password, corporate-
 * action proposer in Quality) are wired for real.
 */
@Composable
fun SettingsScreen(
    state: HomefolioStateHolder,
    onBack: () -> Unit,
    onOpenPrivacy: () -> Unit,
    onOpenLicences: () -> Unit,
    /** Guide route (copy-from-chavanni anchor); null hides the link. */
    onOpenGuide: (() -> Unit)? = null,
    onOpenQuality: (() -> Unit)? = null,
    onOpenLookThrough: (() -> Unit)? = null,
    onOpenReconcile: (() -> Unit)? = null,
    bucket: AssetBucket = AssetBucket.All,
    themeMode: ThemeMode? = null,
    onThemeMode: ((ThemeMode) -> Unit)? = null,
) {
    val data by state.data.collectAsState()
    val amountsHidden by state.amountsHidden.collectAsState()
    val hideOnOpen by state.hideAmountsOnOpen.collectAsState()
    val privacy by state.privacy.collectAsState()
    val savedMappings by state.savedColumnMappings.collectAsState()
    val dismissedAlerts by state.dismissedAlertKeys.collectAsState()
    val thresholds by state.freshnessThresholds.collectAsState()
    val hasSavedCasPassword by state.hasSavedCasPassword.collectAsState()
    var tab by remember { mutableStateOf(SettingsTab.GENERAL) }
    var editingMapping by remember {
        mutableStateOf<SavedColumnMappingSummary?>(null)
    }
    var mappingToForget by remember {
        mutableStateOf<SavedColumnMappingSummary?>(null)
    }
    var personForm by remember { mutableStateOf<PersonFormRequest?>(null) }
    var accountForm by remember { mutableStateOf<AccountFormRequest?>(null) }
    var archiveMessage by remember { mutableStateOf<String?>(null) }
    var personToArchive by remember { mutableStateOf<Person?>(null) }
    var accountToArchive by remember { mutableStateOf<Account?>(null) }
    var confirmDeletePassword by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(HfColors.Background),
    ) {
        // The shell owns the header, scope and bucket controls.
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = HfShape.PageMargin, vertical = HfSpace.Xl),
            verticalArrangement = Arrangement.spacedBy(HfSpace.SectionGap),
        ) {
            Column(modifier = Modifier.hfEntrance()) {
                Text(
                    text = "Manage appearance, family PANs, backups, " +
                        "app lock, saved CAS passwords and connected " +
                        "apps — on this phone only.",
                    style = HfTextStyles.BodySmall
                        .copy(color = HfColors.Secondary),
                )
                if (data.isSample) {
                    Spacer(Modifier.height(HfSpace.Sm))
                    BodyText(
                        "Sample data is on this phone. People, " +
                            "accounts and backups here belong to the " +
                            "sample ledger until it is replaced; " +
                            "display choices apply either way.",
                    )
                }
                Spacer(Modifier.height(HfSpace.Lg))
                Row(
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(HfSpace.Sm),
                ) {
                    SettingsTab.entries.forEach { entry ->
                        HfChip(
                            label = entry.label,
                            selected = tab == entry,
                            onClick = { tab = entry },
                            contentDescription = "Settings tab: ${entry.label}",
                        )
                    }
                }
                statusMessage?.let { message ->
                    Spacer(Modifier.height(HfSpace.Md))
                    Text(
                        text = message,
                        modifier = Modifier.semantics {
                            liveRegion =
                                androidx.compose.ui.semantics.LiveRegionMode.Polite
                        },
                        style = HfTextStyles.BodySmall
                            .copy(color = HfColors.Secondary),
                    )
                }
            }

            when (tab) {
                SettingsTab.GENERAL -> {
                    Column {
                        SectionTitle("Appearance")
                        Spacer(Modifier.height(HfSpace.Md))
                        Hairline()
                        SwitchRow(
                            label = "Hide amounts on open",
                            subtitle = "Start with amounts masked every " +
                                "time the app opens",
                            checked = hideOnOpen,
                            onCheckedChange = {
                                state.setHideAmountsOnOpen(it)
                            },
                        )
                        Hairline()
                        SwitchRow(
                            label = "Hide amounts now",
                            subtitle = "Mask amounts across Summary, " +
                                "Holdings, Detail, Tax, Quality, " +
                                "Look-through and Reconcile",
                            checked = amountsHidden,
                            onCheckedChange = { state.setAmountsHidden(it) },
                        )
                        Hairline()
                        Spacer(Modifier.height(HfSpace.Md))
                        BodyText(
                            // Appearance is System / Light / Dark
                            // only (§13.2); no look picker anywhere.
                            "Appearance: " +
                                when (themeMode) {
                                    ThemeMode.System ->
                                        "System (follows this phone)"
                                    ThemeMode.Light -> "Light"
                                    ThemeMode.Dark -> "Dark"
                                    null -> "System / Light / Dark"
                                } +
                                ". The guide follows this setting.",
                        )
                        if (onThemeMode != null && themeMode != null) {
                            Spacer(Modifier.height(HfSpace.Md))
                            Row(
                                modifier = Modifier.horizontalScroll(
                                    rememberScrollState(),
                                ),
                                horizontalArrangement =
                                    Arrangement.spacedBy(HfSpace.Sm),
                            ) {
                                ThemeMode.entries.forEach { mode ->
                                    HfChip(
                                        label = mode.label,
                                        selected = themeMode == mode,
                                        onClick = { onThemeMode(mode) },
                                        contentDescription =
                                            "Appearance: ${mode.label}",
                                    )
                                }
                            }
                        } else {
                            Spacer(Modifier.height(HfSpace.Sm))
                            BodyText(
                                "Change System / Light / Dark from " +
                                    "the theme button in the top bar.",
                            )
                        }
                    }

                    Column {
                        SectionTitle("Notes and alerts")
                        Spacer(Modifier.height(HfSpace.Md))
                        Hairline()
                        Column(modifier = Modifier.padding(vertical = HfSpace.Lg)) {
                            BodyText(
                                if (dismissedAlerts.isEmpty()) {
                                    "No dismissed alerts. Alerts you " +
                                        "dismiss in Quality can be " +
                                        "restored from here."
                                } else {
                                    "${dismissedAlerts.size} dismissed " +
                                        if (dismissedAlerts.size == 1) {
                                            "alert is"
                                        } else {
                                            "alerts are"
                                        } +
                                        " hidden in Quality."
                                },
                            )
                            if (dismissedAlerts.isNotEmpty()) {
                                Spacer(Modifier.height(HfSpace.Md))
                                SecondaryButton(
                                    text = "Restore notes",
                                    onClick = {
                                        state.reopenAllAlerts()
                                        statusMessage =
                                            "Dismissed alerts restored."
                                    },
                                )
                            }
                        }
                        Hairline()
                    }

                    if (onOpenQuality != null || onOpenLookThrough != null ||
                        onOpenReconcile != null
                    ) {
                        Column {
                            SectionTitle("Check your data")
                            Spacer(Modifier.height(HfSpace.Md))
                            Hairline()
                            onOpenQuality?.let { open ->
                                NavRow(
                                    label = "Quality",
                                    subtitle = "Completeness, what to " +
                                        "fix first, statement sources, " +
                                        "feeds and backup health",
                                    onClick = open,
                                )
                                Hairline()
                            }
                            onOpenLookThrough?.let { open ->
                                NavRow(
                                    label = "Look-through",
                                    subtitle = "Company exposure " +
                                        "underneath your funds, overlap " +
                                        "and plan audit",
                                    onClick = open,
                                )
                                Hairline()
                            }
                            onOpenReconcile?.let { open ->
                                NavRow(
                                    label = "Reconcile",
                                    subtitle = "Check statement closing " +
                                        "balances against the ledger",
                                    onClick = open,
                                )
                                Hairline()
                            }
                        }
                    }

                    Column {
                        SectionTitle("About")
                        Spacer(Modifier.height(HfSpace.Md))
                        Hairline()
                        Column(modifier = Modifier.padding(vertical = HfSpace.Lg)) {
                            Text(
                                text = "Homefolio — a private family " +
                                    "portfolio ledger",
                                color = HfColors.Ivory,
                                style = HfTextStyles.Figure,
                            )
                            Spacer(Modifier.height(HfSpace.Sm))
                            BodyText(
                                "Offline-first: no account, no server, " +
                                    "no analytics. Your ledger lives on " +
                                    "this phone; the encrypted backup " +
                                    "in Sync & Backups is the copy that " +
                                    "survives losing it. Keep your " +
                                    "original statements too.",
                            )
                            Spacer(Modifier.height(HfSpace.Md))
                            Text(
                                text = "Version ${BuildConfig.VERSION_NAME} " +
                                    "(${BuildConfig.VERSION_CODE})",
                                color = HfColors.MutedSlate,
                                style = HfTextStyles.MonoCaption,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                        Hairline()
                        NavRow(
                            label = "Licences and attribution",
                            subtitle = "Fonts and open-source libraries " +
                                "used by Homefolio",
                            onClick = onOpenLicences,
                        )
                        Hairline()
                    }

                    Column {
                        SectionTitle("Tax estimates")
                        Spacer(Modifier.height(HfSpace.Md))
                        Hairline()
                        Column(modifier = Modifier.padding(vertical = HfSpace.Lg)) {
                            BodyText(TaxDisclaimer.ESTIMATE_ONLY)
                            Spacer(Modifier.height(HfSpace.Sm))
                            Text(
                                text = "Tax rules checked on " +
                                    TaxRulesCatalog.RULES_CHECKED_DATE
                                        .dateText(),
                                color = HfColors.MutedSlate,
                                style = HfTextStyles.Caption,
                            )
                        }
                        Hairline()
                    }
                }

                SettingsTab.FAMILY -> {
                    Column {
                        SectionTitle("People")
                        Spacer(Modifier.height(HfSpace.Md))
                        Hairline()
                        if (data.people.isEmpty()) {
                            EmptyGroup(
                                title = "No people yet",
                                body = "Add the first family member. PAN " +
                                    "is optional and stored masked only.",
                            )
                        } else {
                            data.people.forEachIndexed { index, person ->
                                if (index > 0) Hairline()
                                ManageRow(
                                    title = person.displayName,
                                    subtitle = listOfNotNull(
                                        person.relationship,
                                        person.panMasked?.let { "PAN $it" }
                                            ?: "PAN not added",
                                    ).joinToString(" · "),
                                    onEdit = {
                                        personForm = PersonFormRequest(person)
                                    },
                                    onArchive = {
                                        personToArchive = person
                                    },
                                )
                            }
                        }
                        Hairline()
                        Spacer(Modifier.height(HfSpace.Lg))
                        PrimaryButton(
                            text = "Add person",
                            onClick = { personForm = PersonFormRequest(null) },
                        )
                    }

                    Column {
                        SectionTitle("Accounts & folios")
                        Spacer(Modifier.height(HfSpace.Md))
                        Hairline()
                        if (data.accounts.isEmpty()) {
                            EmptyGroup(
                                title = "No accounts yet",
                                body = "Add a demat, MF folio, EPF, PPF, " +
                                    "NPS or bank account. Only masked " +
                                    "identifiers are stored.",
                            )
                        } else {
                            data.accounts.forEachIndexed { index, account ->
                                if (index > 0) Hairline()
                                val owner = data.peopleById[account.personId]
                                    ?.displayName
                                ManageRow(
                                    title = account.label,
                                    subtitle = listOfNotNull(
                                        owner?.let { "Owner: $it" },
                                        account.type.label(),
                                        account.institution,
                                        account.identifierMasked,
                                    ).joinToString(" · "),
                                    onEdit = {
                                        accountForm =
                                            AccountFormRequest(account)
                                    },
                                    onArchive = {
                                        accountToArchive = account
                                    },
                                )
                            }
                        }
                        Hairline()
                        Spacer(Modifier.height(HfSpace.Lg))
                        SecondaryButton(
                            text = "Add account",
                            onClick = { accountForm = AccountFormRequest(null) },
                        )
                        Spacer(Modifier.height(HfSpace.Md))
                        BodyText(
                            "Reassign an account's owner with Edit. " +
                                "Linking a folio to the demat it settles " +
                                "into is not modelled on this phone yet; " +
                                "accounts stay separate units, and " +
                                "Quality flags owner mismatches.",
                        )
                    }
                }

                SettingsTab.SYNC -> {
                    Column {
                        SectionTitle("Price feeds")
                        Spacer(Modifier.height(HfSpace.Md))
                        Hairline()
                        NavRow(
                            label = "Feed preferences",
                            subtitle = "Consent and per-source switches " +
                                "live in Privacy centre; nothing is " +
                                "fetched without them",
                            onClick = onOpenPrivacy,
                        )
                        Hairline()
                        Spacer(Modifier.height(HfSpace.Md))
                        BodyText(
                            "There are no scheduled sync jobs on this " +
                                "phone: prices refresh when you ask, " +
                                "and the daily encrypted backup below " +
                                "is the only scheduled job.",
                        )
                    }

                    FreshnessThresholdsSection(
                        thresholds = thresholds,
                        onSave = { state.setFreshnessThresholds(it) },
                    )

                    BulkDownloadSection(
                        controller = state.bulkDownloadController,
                    )

                    ChavanniCopySection(
                        importer = remember { state.chavanniCopyImporter() },
                        // Sample-mode copy must become visible:
                        // mark onboarded/not-sample like the
                        // first-run door does.
                        onCopied = { state.markCopiedFromChavanni() },
                        onGuide = onOpenGuide,
                    )

                    BackupSection(state)
                    ScheduledBackupSection(state)

                    SavedColumnMappingsSection(
                        savedMappings = savedMappings,
                        onForget = { signature ->
                            mappingToForget = savedMappings
                                .firstOrNull { it.signature == signature }
                        },
                        onEditLabel = { editingMapping = it },
                    )

                    Column {
                        SectionTitle("Ignored instruments")
                        Spacer(Modifier.height(HfSpace.Md))
                        Hairline()
                        Column(modifier = Modifier.padding(vertical = HfSpace.Lg)) {
                            BodyText(
                                "No holdings are skipped on import: " +
                                    "Homefolio has no “ignore in " +
                                    "future imports” list yet, so " +
                                    "there is nothing to restore " +
                                    "here. Removing a holding reverses " +
                                    "its entries; importing the same " +
                                    "statement again would bring it " +
                                    "back unless the rows dedupe " +
                                    "against what remains.",
                            )
                        }
                        Hairline()
                    }

                    Column {
                        SectionTitle("Exchange rates (USD → INR)")
                        Spacer(Modifier.height(HfSpace.Md))
                        Hairline()
                        Column(modifier = Modifier.padding(vertical = HfSpace.Lg)) {
                            BodyText(
                                "Foreign assets, FX rates and Schedule " +
                                    "FA are not in Homefolio yet, so " +
                                    "there is no exchange-rate entry to " +
                                    "show. This needs the foreign-assets " +
                                    "vertical first — it is not faked " +
                                    "with a rate field that nothing uses.",
                            )
                        }
                        Hairline()
                    }

                    DiagnosticsSection(state)
                }

                SettingsTab.EXTENSIONS -> {
                    Column {
                        SectionTitle("Extensions")
                        Spacer(Modifier.height(HfSpace.Md))
                        Hairline()
                        Column(modifier = Modifier.padding(vertical = HfSpace.Lg)) {
                            BodyText(
                                "Sandboxed WASM plugins do not run in " +
                                    "Homefolio. There is no plugin " +
                                    "runtime on this phone, so no " +
                                    "installed-plugins list or install " +
                                    "control is shown.",
                            )
                            Spacer(Modifier.height(HfSpace.Sm))
                            BodyText(
                                "The one built-in proposer — corporate " +
                                    "actions from an exchange " +
                                    "announcement you paste — lives in " +
                                    "Quality, applies only on your " +
                                    "approval, and changes nothing on " +
                                    "its own.",
                            )
                            onOpenQuality?.let { open ->
                                Spacer(Modifier.height(HfSpace.Md))
                                SecondaryButton(
                                    text = "Open Quality",
                                    onClick = open,
                                )
                            }
                        }
                        Hairline()
                    }
                }

                SettingsTab.SECURITY -> {
                    Column {
                        SectionTitle("App lock")
                        Spacer(Modifier.height(HfSpace.Md))
                        Hairline()
                        Column(modifier = Modifier.padding(vertical = HfSpace.Lg)) {
                            BodyText(
                                when (privacy.appLockPolicy.method) {
                                    LockMethod.NONE ->
                                        "App lock is off. Anyone who can " +
                                            "unlock this phone can open " +
                                            "the ledger."
                                    LockMethod.DEVICE_CREDENTIAL ->
                                        "App lock is on: device PIN, " +
                                            "pattern or password."
                                    LockMethod.BIOMETRIC_OR_DEVICE_CREDENTIAL ->
                                        "App lock is on: biometrics or " +
                                            "device credential."
                                },
                            )
                            Spacer(Modifier.height(HfSpace.Sm))
                            BodyText(
                                "Passkeys, recovery keys and signed-in " +
                                    "sessions belong to the web server " +
                                    "sign-in. Homefolio has no account " +
                                    "or server session, so the phone " +
                                    "lock plus your backup password " +
                                    "are the equivalents — no passkey " +
                                    "register is shown.",
                            )
                        }
                        Hairline()
                        NavRow(
                            label = "Privacy centre",
                            subtitle = "App lock, auto-lock, hide in " +
                                "recents, price feeds and delete data",
                            onClick = onOpenPrivacy,
                        )
                        Hairline()
                    }

                    Column {
                        SectionTitle("Encrypted secrets & CAS passwords")
                        Spacer(Modifier.height(HfSpace.Md))
                        Hairline()
                        Column(modifier = Modifier.padding(vertical = HfSpace.Lg)) {
                            BodyText(
                                if (hasSavedCasPassword) {
                                    "A CAS statement password is saved " +
                                        "encrypted on this phone. Its " +
                                        "value is never shown."
                                } else {
                                    "No CAS statement password is saved. " +
                                        "You can save one while " +
                                        "importing a CAS; it stays " +
                                        "encrypted on this phone and " +
                                        "is never in a backup."
                                },
                            )
                            if (hasSavedCasPassword) {
                                Spacer(Modifier.height(HfSpace.Md))
                                SecondaryButton(
                                    text = "Delete saved CAS password",
                                    onClick = {
                                        confirmDeletePassword = true
                                    },
                                )
                            }
                        }
                        Hairline()
                    }
                }

                SettingsTab.CONNECTED -> {
                    Column {
                        SectionTitle("Connected apps & AI")
                        Spacer(Modifier.height(HfSpace.Md))
                        Hairline()
                        Column(modifier = Modifier.padding(vertical = HfSpace.Lg)) {
                            BodyText(
                                "MCP and API access do not exist in " +
                                    "Homefolio. The web issues tokens " +
                                    "for AI clients to read or submit " +
                                    "to a running server; this app has " +
                                    "no server, no network listener and " +
                                    "no tokens to issue, pause or " +
                                    "revoke.",
                            )
                            Spacer(Modifier.height(HfSpace.Sm))
                            BodyText(
                                "Nothing outside this phone can read " +
                                    "the ledger. If connected-apps " +
                                    "access is ever added, it needs an " +
                                    "explicit product decision first — " +
                                    "it is not shown as a working " +
                                    "control until then.",
                            )
                        }
                        Hairline()
                    }
                }
            }
        }
    }

    personForm?.let { request ->
        PersonFormDialog(
            state = state,
            existing = request.person,
            onDismiss = { personForm = null },
            onSaved = { personForm = null },
        )
    }
    accountForm?.let { request ->
        AccountFormDialog(
            state = state,
            data = data,
            existing = request.account,
            onDismiss = { accountForm = null },
            onSaved = { accountForm = null },
        )
    }
    editingMapping?.let { mapping ->
        EditSavedMappingDialog(
            mapping = mapping,
            onDismiss = { editingMapping = null },
            onSaveLabel = { label ->
                state.renameSavedColumnMapping(mapping.signature, label)
                editingMapping = null
            },
        )
    }
    mappingToForget?.let { mapping ->
        HfDialog(
            onDismissRequest = { mappingToForget = null },
            title = "Forget saved mapping?",
            confirmText = "Forget mapping",
            destructive = true,
            onConfirm = {
                mappingToForget = null
                state.forgetSavedColumnMapping(mapping.signature)
                statusMessage = "Saved column mapping deleted."
            },
        ) {
            BodyText(
                "“${mapping.label}” will no longer be applied " +
                    "automatically. The next file with these " +
                    "columns will ask you to match them again. " +
                    "What you already imported stays.",
            )
        }
    }
    personToArchive?.let { person ->
        HfDialog(
            onDismissRequest = { personToArchive = null },
            title = "Archive ${person.displayName}?",
            confirmText = "Archive",
            onConfirm = {
                personToArchive = null
                if (!state.archivePerson(person.id)) {
                    archiveMessage =
                        "${person.displayName} has accounts in " +
                            "the ledger, so they cannot be " +
                            "archived. Their history stays intact."
                } else {
                    statusMessage = "${person.displayName} archived."
                }
            },
        ) {
            BodyText(
                "They will be removed from the family lists. " +
                    "Ledger history is unchanged, and archiving " +
                    "is refused if they still have accounts or " +
                    "entries.",
            )
        }
    }
    accountToArchive?.let { account ->
        HfDialog(
            onDismissRequest = { accountToArchive = null },
            title = "Archive “${account.label}”?",
            confirmText = "Archive",
            onConfirm = {
                accountToArchive = null
                if (!state.archiveAccount(account.id)) {
                    archiveMessage =
                        "“${account.label}” has ledger entries, " +
                            "so it cannot be archived. Reverse " +
                            "its entries first if they are wrong."
                } else {
                    statusMessage = "“${account.label}” archived."
                }
            },
        ) {
            BodyText(
                "It will be removed from the account lists. " +
                    "Ledger history is unchanged, and archiving " +
                    "is refused if it still has entries.",
            )
        }
    }
    if (confirmDeletePassword) {
        HfDialog(
            onDismissRequest = { confirmDeletePassword = false },
            title = "Delete saved CAS password?",
            confirmText = "Delete password",
            destructive = true,
            onConfirm = {
                confirmDeletePassword = false
                state.deleteSavedCasPassword()
                statusMessage = "Saved CAS password deleted."
            },
        ) {
            BodyText(
                "The encrypted password saved on this phone will " +
                    "be removed. You will need to type it again " +
                    "the next time you import a CAS statement.",
            )
        }
    }
    if (archiveMessage != null) {
        HfDialog(
            onDismissRequest = { archiveMessage = null },
            title = "Cannot archive yet",
            confirmText = "Close",
            onConfirm = { archiveMessage = null },
            dismissText = null,
        ) {
            BodyText(archiveMessage!!)
        }
    }
}

/**
 * Extracted from SettingsScreen: the saved-mappings section plus the
 * edit dialog pushed the SettingsScreen method past what the Kotlin
 * backend could transform in this VM's memory (GC-overhead OOM in
 * FastAnalyzer). Keeping them as their own composables keeps each
 * method small.
 */
@Composable
private fun SavedColumnMappingsSection(
    savedMappings: List<SavedColumnMappingSummary>,
    onForget: (String) -> Unit,
    onEditLabel: (SavedColumnMappingSummary) -> Unit,
) {
    if (savedMappings.isNotEmpty()) {
        Column {
            SectionTitle("Saved column mappings")
            Spacer(Modifier.height(HfSpace.Md))
            Hairline()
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
                        onForget = { onForget(mapping.signature) },
                        onEditLabel = { onEditLabel(mapping) },
                    )
                }
            }
            Spacer(Modifier.height(HfSpace.Sm))
            BodyText(
                "Remembered headings only — no balances. " +
                    "Quarantined mappings are never applied.",
            )
        }
    }
}

@Composable
private fun EditSavedMappingDialog(
    mapping: SavedColumnMappingSummary,
    onDismiss: () -> Unit,
    onSaveLabel: (String) -> Unit,
) {
    var label by remember(mapping.signature) {
        mutableStateOf(mapping.mapping?.accountName.orEmpty())
    }
    HfDialog(
        onDismissRequest = onDismiss,
        title = "Edit saved mapping",
        confirmText = "Save label",
        onConfirm = { onSaveLabel(label) },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Md)) {
            BodyText(
                "Account label for this format. Column answers " +
                    "are edited from the import preview banner.",
            )
            OutlinedTextField(
                value = label,
                onValueChange = { label = it },
                singleLine = true,
                placeholder = {
                    Text(
                        text = "e.g. Zerodha demat",
                        color = HfColors.MutedSlate,
                        style = HfTextStyles.Input,
                    )
                },
                textStyle = HfTextStyles.Input.copy(
                    color = HfColors.Ivory,
                ),
                shape = RoundedCornerShape(HfShape.ControlRadius),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Text,
                ),
                colors = hfFieldColors(),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp),
            )
        }
    }
}

private data class PersonFormRequest(val person: Person?)
private data class AccountFormRequest(val account: Account?)

@Composable
private fun EmptyGroup(title: String, body: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = HfSpace.Lg, vertical = HfSpace.Xxl),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        DoubleArchMark(modifier = Modifier.size(HfShape.ArchMarkMedium))
        Spacer(Modifier.height(HfSpace.Lg))
        Text(
            text = title,
            color = HfColors.Ivory,
            style = HfTextStyles.SectionTitle,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(HfSpace.Sm))
        Text(
            text = body,
            color = HfColors.Secondary,
            style = HfTextStyles.BodySmall,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * A person or account row. The row itself is not clickable — Edit and
 * Archive are separate, labelled 48dp actions, so TalkBack never has to
 * guess which nested target a tap meant.
 */
@Composable
private fun ManageRow(
    title: String,
    subtitle: String,
    onEdit: () -> Unit,
    onArchive: () -> Unit,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val stackActions = maxWidth < 340.dp
        if (stackActions) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = HfSpace.Sm),
            ) {
                Text(
                    text = title,
                    color = HfColors.Ivory,
                    style = HfTextStyles.CardTitle,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(HfSpace.Xs))
                Text(
                    text = subtitle,
                    color = HfColors.MutedSlate,
                    style = HfTextStyles.Caption,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(HfSpace.Sm)) {
                    RowAction(
                        label = "Archive",
                        color = HfColors.LossRose,
                        contentDescription = "Archive $title",
                        onClick = onArchive,
                    )
                    RowAction(
                        label = "Edit",
                        color = HfColors.Champagne,
                        contentDescription = "Edit $title",
                        onClick = onEdit,
                    )
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = HfSpace.Sm)
                    .heightIn(min = HfShape.MinTouchTarget),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        color = HfColors.Ivory,
                        style = HfTextStyles.CardTitle,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(HfSpace.Xs))
                    Text(
                        text = subtitle,
                        color = HfColors.MutedSlate,
                        style = HfTextStyles.Caption,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(HfSpace.Sm))
                RowAction(
                    label = "Archive",
                    color = HfColors.LossRose,
                    contentDescription = "Archive $title",
                    onClick = onArchive,
                )
                Spacer(Modifier.width(HfSpace.Sm))
                RowAction(
                    label = "Edit",
                    color = HfColors.Champagne,
                    contentDescription = "Edit $title",
                    edge = true,
                    onClick = onEdit,
                )
            }
        }
    }
}

@Composable
private fun RowAction(
    label: String,
    color: Color,
    contentDescription: String,
    edge: Boolean = false,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(HfShape.ControlRadius))
            .clickable(role = Role.Button) { onClick() }
            .semantics { this.contentDescription = contentDescription }
            // Both actions are real 48dp targets: "Edit" text alone is
            // ~28dp wide, so the box carries a 48dp minimum width and the
            // edge action's text ends on the row's right column.
            .widthIn(min = HfShape.MinTouchTarget)
            .padding(
                start = HfSpace.Sm,
                end = 0.dp,
                top = HfSpace.Md,
                bottom = HfSpace.Md,
            )
            .heightIn(min = 24.dp),
        contentAlignment = if (edge) Alignment.CenterEnd else Alignment.Center,
    ) {
        Text(
            text = label,
            color = color,
            style = HfTextStyles.Label,
            maxLines = 1,
            softWrap = false,
        )
    }
}

// ---------------------------------------------------------------- licences

private data class LicenceEntry(
    val name: String,
    val usedFor: String,
    val licence: String,
)

private val licenceEntries = listOf(
    LicenceEntry(
        "Source Serif 4",
        "Display type and figures",
        "SIL Open Font License 1.1",
    ),
    LicenceEntry(
        "Inter",
        "Body type",
        "SIL Open Font License 1.1",
    ),
    LicenceEntry(
        "IBM Plex Mono",
        "Codes, masked identifiers and labels (bundled as Homefolio Mono)",
        "SIL Open Font License 1.1",
    ),
    LicenceEntry(
        "PdfBox-Android (Apache PDFBox)",
        "Reading CAS statement PDFs on this phone",
        "Apache License 2.0",
    ),
    LicenceEntry(
        "SQLCipher",
        "Encrypted on-device database",
        "BSD-style licence (Zetetic LLC)",
    ),
    LicenceEntry(
        "AndroidX Room, Compose, WorkManager, Biometric, DataStore",
        "Database, interface, background price refresh, app lock, preferences",
        "Apache License 2.0",
    ),
    LicenceEntry(
        "Kotlin and kotlinx.coroutines",
        "App language and concurrency",
        "Apache License 2.0",
    ),
)

@Composable
fun LicencesScreen(onBack: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(HfColors.Background),
    ) {
        // The shell owns the header; onBack stays for the route.
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .hfEntrance()
                .padding(horizontal = HfShape.PageMargin, vertical = HfSpace.Xl),
        ) {
            BodyText(
                "Homefolio is built with these open-source fonts and libraries. " +
                    "Full licence texts ship with each project; font files are " +
                    "subsetted for size with names adjusted where the OFL " +
                    "reserved-name terms require it.",
            )
            Spacer(Modifier.height(HfSpace.Xl))
            Hairline()
            licenceEntries.forEachIndexed { index, entry ->
                if (index > 0) Hairline()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = HfSpace.Md)
                        .semantics(mergeDescendants = true) {
                            contentDescription =
                                "${entry.name}. ${entry.usedFor}. ${entry.licence}"
                        },
                ) {
                    Text(
                        text = entry.name,
                        color = HfColors.Ivory,
                        style = HfTextStyles.CardTitle,
                    )
                    Spacer(Modifier.height(HfSpace.Xs))
                    Text(
                        text = entry.usedFor,
                        color = HfColors.Secondary,
                        style = HfTextStyles.Caption,
                    )
                    Spacer(Modifier.height(HfSpace.Xs))
                    Text(
                        text = entry.licence,
                        color = HfColors.MutedSlate,
                        style = HfTextStyles.MonoCaption,
                    )
                }
            }
            Hairline()
        }
    }
}
