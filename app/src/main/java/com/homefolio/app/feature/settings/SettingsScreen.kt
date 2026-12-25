package com.homefolio.app.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.homefolio.app.BuildConfig
import com.homefolio.app.feature.manual.AccountFormDialog
import com.homefolio.app.feature.manual.PersonFormDialog
import com.homefolio.app.feature.manual.label
import com.homefolio.app.ui.components.BackHeader
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.HfType
import com.homefolio.app.ui.components.HomefolioSwitch
import com.homefolio.app.ui.components.PrimaryButton
import com.homefolio.app.ui.components.SecondaryButton
import com.homefolio.app.ui.components.SectionCard
import com.homefolio.app.ui.components.SectionTitle
import com.homefolio.app.ui.state.HomefolioStateHolder
import com.homefolio.app.ui.state.dateText
import com.homefolio.model.Account
import com.homefolio.model.Person
import com.homefolio.tax.TaxDisclaimer
import com.homefolio.tax.TaxRulesCatalog

/**
 * Settings: people & accounts management, display preferences, links to
 * Privacy centre (app lock, auto-lock, feed consent live there), licences,
 * about, and the tax-estimate disclaimer with its rules-checked date.
 */
@Composable
fun SettingsScreen(
    state: HomefolioStateHolder,
    onBack: () -> Unit,
    onOpenPrivacy: () -> Unit,
    onOpenLicences: () -> Unit,
) {
    val data by state.data.collectAsState()
    val amountsHidden by state.amountsHidden.collectAsState()
    val hideOnOpen by state.hideAmountsOnOpen.collectAsState()
    val privacy by state.privacy.collectAsState()

    var personForm by remember { mutableStateOf<PersonFormRequest?>(null) }
    var accountForm by remember { mutableStateOf<AccountFormRequest?>(null) }
    var archiveMessage by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(HfColors.Background),
    ) {
        BackHeader(title = "Settings", onBack = onBack)
        Hairline()
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = HfShape.PageMargin, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SectionTitle("People")
            if (data.people.isEmpty()) {
                SectionCard {
                    BodyText(
                        "No people yet. Add the first family member — PAN is " +
                            "optional and stored masked only.",
                    )
                }
            } else {
                SectionCard(contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    horizontal = 20.dp, vertical = 6.dp,
                )) {
                    data.people.forEachIndexed { index, person ->
                        if (index > 0) Hairline()
                        SettingsRow(
                            title = person.displayName,
                            subtitle = listOfNotNull(
                                person.relationship,
                                person.panMasked?.let { "PAN $it" } ?: "PAN not added",
                            ).joinToString(" · "),
                            actionLabel = "Edit",
                            onClick = { personForm = PersonFormRequest(person) },
                            secondaryLabel = "Archive",
                            onSecondaryClick = {
                                if (!state.archivePerson(person.id)) {
                                    archiveMessage = "${person.displayName} has accounts " +
                                        "in the ledger, so they cannot be archived. " +
                                        "Their history stays intact."
                                }
                            },
                        )
                    }
                }
            }
            PrimaryButton(text = "Add person", onClick = { personForm = PersonFormRequest(null) })

            SectionTitle("Accounts")
            if (data.accounts.isEmpty()) {
                SectionCard {
                    BodyText(
                        "No accounts yet. Add a demat, MF folio, EPF, PPF, NPS " +
                            "or bank account — only masked identifiers are stored.",
                    )
                }
            } else {
                SectionCard(contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    horizontal = 20.dp, vertical = 6.dp,
                )) {
                    data.accounts.forEachIndexed { index, account ->
                        if (index > 0) Hairline()
                        val owner = data.peopleById[account.personId]?.displayName
                        SettingsRow(
                            title = account.label,
                            subtitle = listOfNotNull(
                                owner,
                                account.type.label(),
                                account.institution,
                                account.identifierMasked,
                            ).joinToString(" · "),
                            actionLabel = "Edit",
                            onClick = { accountForm = AccountFormRequest(account) },
                            secondaryLabel = "Archive",
                            onSecondaryClick = {
                                if (!state.archiveAccount(account.id)) {
                                    archiveMessage = "“${account.label}” has ledger " +
                                        "entries, so it cannot be archived. " +
                                        "Reverse its entries first if they are wrong."
                                }
                            },
                        )
                    }
                }
            }
            SecondaryButton(
                text = "Add account",
                onClick = { accountForm = AccountFormRequest(null) },
            )

            SectionTitle("Display")
            SectionCard(contentPadding = androidx.compose.foundation.layout.PaddingValues(
                horizontal = 20.dp, vertical = 6.dp,
            )) {
                SwitchRow(
                    title = "Hide amounts on open",
                    subtitle = "Start with amounts masked every time the app opens",
                    checked = hideOnOpen,
                    onCheckedChange = { state.setHideAmountsOnOpen(it) },
                )
                Hairline()
                SwitchRow(
                    title = "Hide amounts now",
                    subtitle = "Mask amounts across Summary, Holdings, Detail and Tax",
                    checked = amountsHidden,
                    onCheckedChange = { state.setAmountsHidden(it) },
                )
            }

            SectionTitle("Protection and price feeds")
            SectionCard(contentPadding = androidx.compose.foundation.layout.PaddingValues(
                horizontal = 20.dp, vertical = 6.dp,
            )) {
                SettingsRow(
                    title = "App lock and auto-lock",
                    subtitle = if (privacy.appLockPolicy.isEnabled) {
                        "On — auto-locks after " +
                            "${privacy.appLockPolicy.autoLockAfter.seconds} seconds away"
                    } else {
                        "Off — turn on in Privacy centre"
                    },
                    actionLabel = "Open",
                    onClick = onOpenPrivacy,
                )
                Hairline()
                SettingsRow(
                    title = "Price feed consent and sources",
                    subtitle = "Bulk public files only by default; every request is logged",
                    actionLabel = "Open",
                    onClick = onOpenPrivacy,
                )
                Hairline()
                SettingsRow(
                    title = "Privacy centre",
                    subtitle = "What left this phone, delete data, statement password",
                    actionLabel = "Open",
                    onClick = onOpenPrivacy,
                )
            }

            SectionTitle("About")
            SectionCard {
                BodyText("Homefolio — private family portfolio ledger.")
                Spacer(Modifier.height(8.dp))
                BodyText(
                    "Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}). " +
                        "Offline-first: no account, no server, no analytics. " +
                        "Your ledger lives on this phone; backup is coming later, " +
                        "so keep your original statements.",
                )
                Spacer(Modifier.height(12.dp))
                Hairline()
                SettingsRow(
                    title = "Licences and attribution",
                    subtitle = "Fonts and open-source libraries used by Homefolio",
                    actionLabel = "Open",
                    onClick = onOpenLicences,
                )
            }

            SectionTitle("Tax estimates")
            SectionCard {
                BodyText(TaxDisclaimer.ESTIMATE_ONLY)
                Spacer(Modifier.height(8.dp))
                BodyText(
                    "Tax rules checked on " +
                        "${TaxRulesCatalog.RULES_CHECKED_DATE.dateText()}.",
                )
            }
            Spacer(Modifier.height(8.dp))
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
    if (archiveMessage != null) {
        AlertDialog(
            onDismissRequest = { archiveMessage = null },
            containerColor = HfColors.Raised,
            title = {
                Text(
                    text = "Cannot archive yet",
                    color = HfColors.Ivory,
                    fontFamily = HfType.Display,
                    fontWeight = FontWeight.SemiBold,
                )
            },
            text = { BodyText(archiveMessage!!) },
            confirmButton = {
                TextButton(
                    onClick = { archiveMessage = null },
                    modifier = Modifier.heightIn(min = HfShape.MinTouchTarget),
                ) {
                    Text("OK", color = HfColors.Champagne)
                }
            },
        )
    }
}

private data class PersonFormRequest(val person: Person?)
private data class AccountFormRequest(val account: Account?)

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
private fun SettingsRow(
    title: String,
    subtitle: String,
    actionLabel: String,
    onClick: () -> Unit,
    secondaryLabel: String? = null,
    onSecondaryClick: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(role = Role.Button) { onClick() }
            .semantics(mergeDescendants = true) {
                contentDescription = "$title. $subtitle. $actionLabel"
            }
            .padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = HfColors.Ivory,
                fontFamily = HfType.Body,
                fontWeight = FontWeight.SemiBold,
                fontSize = 16.sp,
                lineHeight = 21.sp,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = subtitle,
                color = HfColors.MutedSlate,
                fontFamily = HfType.Body,
                fontSize = 13.sp,
                lineHeight = 18.sp,
            )
        }
        if (secondaryLabel != null && onSecondaryClick != null) {
            Text(
                text = secondaryLabel,
                modifier = Modifier
                    .heightIn(min = HfShape.MinTouchTarget)
                    .clickable(role = Role.Button) { onSecondaryClick() }
                    .semantics { contentDescription = "$secondaryLabel $title" }
                    .padding(horizontal = 10.dp, vertical = 14.dp),
                color = HfColors.MutedSlate,
                fontFamily = HfType.Body,
                fontSize = 14.sp,
            )
        }
        Text(
            text = actionLabel,
            modifier = Modifier.padding(start = 16.dp),
            color = HfColors.Champagne,
            fontFamily = HfType.Body,
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp,
        )
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = HfColors.Ivory,
                fontFamily = HfType.Body,
                fontWeight = FontWeight.SemiBold,
                fontSize = 16.sp,
                lineHeight = 21.sp,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = subtitle,
                color = HfColors.MutedSlate,
                fontFamily = HfType.Body,
                fontSize = 13.sp,
                lineHeight = 18.sp,
            )
        }
        HomefolioSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            contentDescription = title,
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
        BackHeader(title = "Licences", onBack = onBack)
        Hairline()
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = HfShape.PageMargin, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            BodyText(
                "Homefolio is built with these open-source fonts and libraries. " +
                    "Full licence texts ship with each project; font files are " +
                    "subsetted for size with names adjusted where the OFL " +
                    "reserved-name terms require it.",
            )
            SectionCard(contentPadding = androidx.compose.foundation.layout.PaddingValues(
                horizontal = 20.dp, vertical = 6.dp,
            )) {
                licenceEntries.forEachIndexed { index, entry ->
                    if (index > 0) Hairline()
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 14.dp)
                            .semantics(mergeDescendants = true) {
                                contentDescription =
                                    "${entry.name}. ${entry.usedFor}. ${entry.licence}"
                            },
                    ) {
                        Text(
                            text = entry.name,
                            color = HfColors.Ivory,
                            fontFamily = HfType.Body,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 16.sp,
                            lineHeight = 21.sp,
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = entry.usedFor,
                            color = HfColors.Secondary,
                            fontFamily = HfType.Body,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                        )
                        Text(
                            text = entry.licence,
                            color = HfColors.Champagne,
                            fontFamily = HfType.Body,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}
