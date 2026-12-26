package com.homefolio.app.feature.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.homefolio.app.BuildConfig
import com.homefolio.app.feature.backup.BackupSection
import com.homefolio.app.feature.manual.AccountFormDialog
import com.homefolio.app.feature.manual.PersonFormDialog
import com.homefolio.app.feature.manual.label
import com.homefolio.app.ui.components.BackHeader
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfFigureStyles
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.HfType
import com.homefolio.app.ui.components.HomefolioSwitch
import com.homefolio.app.ui.components.PrimaryButton
import com.homefolio.app.ui.components.SecondaryButton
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
 *
 * Unslop direction: hairline ledger groups on the background, no card
 * monotony. Edit is champagne text, Archive is quiet rose text, both are
 * real 48dp targets; nothing is a filled red button.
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
            verticalArrangement = Arrangement.spacedBy(28.dp),
        ) {
            Column {
                SectionTitle("People")
                Spacer(Modifier.height(12.dp))
                Hairline()
                if (data.people.isEmpty()) {
                    EmptyGroup(
                        title = "No people yet",
                        body = "Add the first family member. PAN is optional " +
                            "and stored masked only.",
                    )
                } else {
                    data.people.forEachIndexed { index, person ->
                        if (index > 0) Hairline()
                        ManageRow(
                            title = person.displayName,
                            subtitle = listOfNotNull(
                                person.relationship,
                                person.panMasked?.let { "PAN $it" } ?: "PAN not added",
                            ).joinToString(" · "),
                            onEdit = { personForm = PersonFormRequest(person) },
                            onArchive = {
                                if (!state.archivePerson(person.id)) {
                                    archiveMessage = "${person.displayName} has " +
                                        "accounts in the ledger, so they cannot " +
                                        "be archived. Their history stays intact."
                                }
                            },
                        )
                    }
                }
                Hairline()
                Spacer(Modifier.height(16.dp))
                PrimaryButton(
                    text = "Add person",
                    onClick = { personForm = PersonFormRequest(null) },
                )
            }

            Column {
                SectionTitle("Accounts")
                Spacer(Modifier.height(12.dp))
                Hairline()
                if (data.accounts.isEmpty()) {
                    EmptyGroup(
                        title = "No accounts yet",
                        body = "Add a demat, MF folio, EPF, PPF, NPS or bank " +
                            "account. Only masked identifiers are stored.",
                    )
                } else {
                    data.accounts.forEachIndexed { index, account ->
                        if (index > 0) Hairline()
                        val owner = data.peopleById[account.personId]?.displayName
                        ManageRow(
                            title = account.label,
                            subtitle = listOfNotNull(
                                owner,
                                account.type.label(),
                                account.institution,
                                account.identifierMasked,
                            ).joinToString(" · "),
                            onEdit = { accountForm = AccountFormRequest(account) },
                            onArchive = {
                                if (!state.archiveAccount(account.id)) {
                                    archiveMessage = "“${account.label}” has ledger " +
                                        "entries, so it cannot be archived. " +
                                        "Reverse its entries first if they are wrong."
                                }
                            },
                        )
                    }
                }
                Hairline()
                Spacer(Modifier.height(16.dp))
                SecondaryButton(
                    text = "Add account",
                    onClick = { accountForm = AccountFormRequest(null) },
                )
            }

            Column {
                SectionTitle("Display")
                Spacer(Modifier.height(12.dp))
                Hairline()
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
                Hairline()
            }

            Column {
                SectionTitle("Protection and price feeds")
                Spacer(Modifier.height(12.dp))
                Hairline()
                NavRow(
                    title = "App lock and auto-lock",
                    subtitle = if (privacy.appLockPolicy.isEnabled) {
                        "On — auto-locks after " +
                            "${privacy.appLockPolicy.autoLockAfter.seconds} seconds away"
                    } else {
                        "Off — turn on in Privacy centre"
                    },
                    onClick = onOpenPrivacy,
                )
                Hairline()
                NavRow(
                    title = "Price feed consent and sources",
                    subtitle = "Bulk public files only by default; every request " +
                        "is logged",
                    onClick = onOpenPrivacy,
                )
                Hairline()
                NavRow(
                    title = "Privacy centre",
                    subtitle = "What left this phone, delete data, statement password",
                    onClick = onOpenPrivacy,
                )
                Hairline()
            }

            BackupSection(state)

            Column {
                SectionTitle("About")
                Spacer(Modifier.height(12.dp))
                Hairline()
                Column(modifier = Modifier.padding(vertical = 16.dp)) {
                    Text(
                        text = "Homefolio — a private family portfolio ledger",
                        color = HfColors.Ivory,
                        fontFamily = HfType.Display,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 17.sp,
                        lineHeight = 24.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    BodyText(
                        "Offline-first: no account, no server, no analytics. " +
                            "Your ledger lives on this phone; the encrypted " +
                            "backup above is the copy that survives losing it. " +
                            "Keep your original statements too.",
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "Version ${BuildConfig.VERSION_NAME} " +
                            "(${BuildConfig.VERSION_CODE})",
                        color = HfColors.MutedSlate,
                        style = HfFigureStyles.Mono.copy(fontSize = 12.sp),
                    )
                }
                Hairline()
                NavRow(
                    title = "Licences and attribution",
                    subtitle = "Fonts and open-source libraries used by Homefolio",
                    onClick = onOpenLicences,
                )
                Hairline()
            }

            Column {
                SectionTitle("Tax estimates")
                Spacer(Modifier.height(12.dp))
                Hairline()
                Column(modifier = Modifier.padding(vertical = 16.dp)) {
                    BodyText(TaxDisclaimer.ESTIMATE_ONLY)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "Tax rules checked on " +
                            "${TaxRulesCatalog.RULES_CHECKED_DATE.dateText()}",
                        color = HfColors.MutedSlate,
                        style = HfFigureStyles.Sans.copy(fontSize = 13.sp),
                    )
                }
                Hairline()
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
            shape = RoundedCornerShape(24.dp),
            title = {
                Text(
                    text = "Cannot archive yet",
                    modifier = Modifier.semantics { heading() },
                    color = HfColors.Ivory,
                    fontFamily = HfType.Display,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 20.sp,
                    lineHeight = 24.sp,
                )
            },
            text = { BodyText(archiveMessage!!) },
            confirmButton = {
                TextButton(
                    onClick = { archiveMessage = null },
                    modifier = Modifier.heightIn(min = HfShape.MinTouchTarget),
                ) {
                    Text(
                        "Close",
                        color = HfColors.Champagne,
                        fontFamily = HfType.Body,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                    )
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
private fun EmptyGroup(title: String, body: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        DoubleArchMark(modifier = Modifier.size(width = 36.dp, height = 44.dp))
        Spacer(Modifier.height(12.dp))
        Text(
            text = title,
            color = HfColors.Ivory,
            fontFamily = HfType.Display,
            fontWeight = FontWeight.SemiBold,
            fontSize = 17.sp,
            lineHeight = 24.sp,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = body,
            color = HfColors.Secondary,
            fontFamily = HfType.Body,
            fontSize = 14.sp,
            lineHeight = 20.sp,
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
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = HfColors.Ivory,
                fontFamily = HfType.Body,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
                lineHeight = 20.sp,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = subtitle,
                color = HfColors.MutedSlate,
                style = HfFigureStyles.Sans.copy(
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                ),
            )
        }
        Spacer(Modifier.width(8.dp))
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

@Composable
private fun RowAction(
    label: String,
    color: Color,
    contentDescription: String,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .heightIn(min = HfShape.MinTouchTarget)
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button) { onClick() }
            .semantics { this.contentDescription = contentDescription }
            .padding(horizontal = 8.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = color,
            fontFamily = HfType.Body,
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp,
        )
    }
}

@Composable
private fun NavRow(title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button) { onClick() }
            .semantics(mergeDescendants = true) {
                contentDescription = "$title. $subtitle"
            }
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = HfColors.Ivory,
                fontFamily = HfType.Body,
                fontSize = 15.sp,
                lineHeight = 20.sp,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = subtitle,
                color = HfColors.MutedSlate,
                fontFamily = HfType.Body,
                fontSize = 13.sp,
                lineHeight = 20.sp,
            )
        }
        Spacer(Modifier.width(12.dp))
        ChevronRightIcon()
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = HfColors.Ivory,
                fontFamily = HfType.Body,
                fontSize = 15.sp,
                lineHeight = 20.sp,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = subtitle,
                color = HfColors.MutedSlate,
                fontFamily = HfType.Body,
                fontSize = 13.sp,
                lineHeight = 20.sp,
            )
        }
        Spacer(Modifier.width(16.dp))
        HomefolioSwitch(
            checked = checked,
            onCheckedChange = { value ->
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onCheckedChange(value)
            },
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
        ) {
            BodyText(
                "Homefolio is built with these open-source fonts and libraries. " +
                    "Full licence texts ship with each project; font files are " +
                    "subsetted for size with names adjusted where the OFL " +
                    "reserved-name terms require it.",
            )
            Spacer(Modifier.height(20.dp))
            Hairline()
            licenceEntries.forEachIndexed { index, entry ->
                if (index > 0) Hairline()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp)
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
                        fontSize = 15.sp,
                        lineHeight = 20.sp,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = entry.usedFor,
                        color = HfColors.Secondary,
                        fontFamily = HfType.Body,
                        fontSize = 13.sp,
                        lineHeight = 20.sp,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = entry.licence,
                        color = HfColors.MutedSlate,
                        style = HfFigureStyles.Mono.copy(fontSize = 12.sp),
                    )
                }
            }
            Hairline()
            Spacer(Modifier.height(8.dp))
        }
    }
}

// ------------------------------------------------- local thin-line marks

/** Signature double arch with a champagne lamp dot, drawn locally. */
@Composable
private fun DoubleArchMark(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val stroke = 2.dp.toPx()
        fun arch(inset: Float, color: Color) {
            val path = Path().apply {
                moveTo(inset, size.height - stroke)
                lineTo(inset, size.height * 0.44f)
                quadraticTo(inset, inset, size.width / 2f, inset)
                quadraticTo(size.width - inset, inset, size.width - inset, size.height * 0.44f)
                lineTo(size.width - inset, size.height - stroke)
            }
            drawPath(path, color = color, style = Stroke(width = stroke, cap = StrokeCap.Round))
        }
        arch(stroke, HfColors.Champagne)
        arch(size.width * 0.18f, HfColors.Hairline)
        drawCircle(
            color = HfColors.Champagne,
            radius = 3.dp.toPx(),
            center = Offset(size.width / 2f, size.height * 0.60f),
        )
    }
}

@Composable
private fun ChevronRightIcon() {
    Canvas(modifier = Modifier.size(16.dp)) {
        val stroke = 1.5.dp.toPx()
        drawLine(
            color = HfColors.MutedSlate,
            start = Offset(size.width * 0.36f, size.height * 0.20f),
            end = Offset(size.width * 0.64f, size.height * 0.50f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = HfColors.MutedSlate,
            start = Offset(size.width * 0.64f, size.height * 0.50f),
            end = Offset(size.width * 0.36f, size.height * 0.80f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}
