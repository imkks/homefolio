package com.homefolio.app.feature.holdings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.homefolio.app.data.model.HoldingRow
import com.homefolio.app.data.model.PortfolioData
import com.homefolio.app.data.model.PortfolioSnapshot
import com.homefolio.app.feature.healthdepth.InstrumentDepth
import com.homefolio.app.feature.manual.parseNonNegativeDecimal
import com.homefolio.app.feature.manual.parsePositiveDecimal
import com.homefolio.app.ui.components.BadgeTone
import com.homefolio.app.ui.components.BodyText
import com.homefolio.app.ui.components.Eyebrow
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HfChip
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.HfSpace
import com.homefolio.app.ui.components.HfTextField
import com.homefolio.app.ui.components.HfTextStyles
import com.homefolio.app.ui.components.PassbookBadge
import com.homefolio.app.ui.components.QuietAction
import com.homefolio.app.ui.components.SecondaryButton
import com.homefolio.app.ui.components.SectionCard
import com.homefolio.app.ui.components.SwitchRow
import com.homefolio.app.ui.state.HomefolioStateHolder
import com.homefolio.app.ui.state.dateShortText
import com.homefolio.app.ui.state.moneyText
import com.homefolio.app.ui.state.percentPointsText
import com.homefolio.app.ui.state.percentText
import com.homefolio.app.ui.state.quantityText
import com.homefolio.app.ui.state.signedMoneyText
import com.homefolio.feeds.FeedSource
import com.homefolio.model.Account
import com.homefolio.model.AccountType
import com.homefolio.model.AssetClass
import com.homefolio.model.Buy
import com.homefolio.model.Fee
import com.homefolio.model.Interest
import com.homefolio.model.LedgerEvent
import com.homefolio.model.OpeningLot
import com.homefolio.model.PanScope
import com.homefolio.model.Reversal
import com.homefolio.model.Sell
import com.homefolio.model.TransferIn
import com.homefolio.model.TransferOut
import java.math.RoundingMode
import java.time.LocalDate

/**
 * NPS panel in Holdings (parity inventory A §4.4; web NpsPanel +
 * NpsSummary + five forms). Summary reads the same scoped snapshot
 * as Positions, so the panel can never disagree with the rows
 * above it. Tier is read from the account label ("NPS Tier I") —
 * the account model has no tier column yet.
 *
 * Stated gaps (not placeholders): employee/employer/voluntary
 * shares are validated but only the total is stored (no ledger
 * field); scheme change and charge are encoded as lot-preserving
 * transfers (no core NPS event types), which leaves the scheme
 * out of XIRR. Both are said in the forms themselves.
 */
private enum class NpsFormTab(val label: String) {
    ACCOUNT("Add account"),
    CONTRIBUTION("Contribution"),
    CHANGE("Scheme change"),
    CHARGE("Charge"),
    NAV("Enter NAV"),
}

private fun tierOf(account: Account?): String? {
    val label = account?.label ?: return null
    return when {
        label.contains("Tier II", ignoreCase = true) -> "II"
        label.contains("Tier I", ignoreCase = true) -> "I"
        else -> null
    }
}

@Composable
fun NpsPanel(
    state: HomefolioStateHolder,
    data: PortfolioData,
    snapshot: PortfolioSnapshot,
    scope: PanScope,
    amountsHidden: Boolean,
    onHoldingClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val privacy by state.privacy.collectAsState()
    val uriHandler = LocalUriHandler.current
    var open by remember { mutableStateOf(false) }
    var formTab by remember { mutableStateOf(NpsFormTab.ACCOUNT) }
    var notice by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    val accounts = remember(data, scope) {
        data.accounts.filter {
            it.type == AccountType.NPS && scope.includes(it.personId)
        }
    }
    val rows = remember(snapshot) {
        snapshot.accountRows.filter { it.assetClass == AssetClass.NPS }
    }
    val schemeCount = rows.map { it.instrumentId }.distinct().size
    val feedEnabled = privacy.feedConsent.canFetch(FeedSource.NPS_NAV)

    fun saved(message: String) {
        error = null
        notice = message
    }
    fun failed(message: String) {
        notice = null
        error = message
    }

    SectionCard(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = HfShape.PageMargin)
            .semantics { contentDescription = "NPS holdings" },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // ai-design-check-ignore-next-line sentence-case -- official scheme name
            Text(
                text = "NPS (National Pension System)",
                modifier = Modifier.weight(1f),
                style = HfTextStyles.CardTitle.copy(color = HfColors.Ivory),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            PassbookBadge(
                text = "$schemeCount scheme" + if (schemeCount == 1) "" else "s",
                tone = BadgeTone.Neutral,
            )
            Spacer(Modifier.width(HfSpace.Sm))
            QuietAction(
                text = "Add or manage NPS",
                contentDescription = if (open) {
                    "Hide NPS forms"
                } else {
                    "Add or manage NPS"
                },
                onClick = { open = !open },
            )
        }
        Spacer(Modifier.height(HfSpace.Sm))
        BodyText(InstrumentDepth.NPS_TAX_NOTE + ". Tier I is locked.")

        if (error != null) {
            Spacer(Modifier.height(HfSpace.Sm))
            Text(
                text = error!!,
                style = HfTextStyles.BodySmall.copy(color = HfColors.LossRose),
            )
        }
        if (notice != null) {
            Spacer(Modifier.height(HfSpace.Sm))
            Text(
                text = notice!!,
                style = HfTextStyles.BodySmall.copy(color = HfColors.Gain),
            )
        }

        Spacer(Modifier.height(HfSpace.Md))
        SwitchRow(
            label = "Download NPS NAVs automatically",
            checked = feedEnabled,
            onCheckedChange = { next ->
                if (snapshot.isSample) {
                    failed("Feeds do not run with sample data.")
                } else {
                    state.setFeedEnabled(FeedSource.NPS_NAV, next)
                    saved(
                        if (next) {
                            "Automatic NPS NAV download is on. " +
                                "Homefolio will fetch the public daily " +
                                "file from Protean eGov."
                        } else {
                            "Automatic NPS NAV download is off."
                        },
                    )
                }
            },
            subtitle = "When on, Homefolio downloads the daily public " +
                "NPS NAV ZIP from Protean eGov at " +
                "npscra.proteantech.in (the same file for everyone; " +
                "no holdings or personal details are sent).",
        )
        QuietAction(
            text = "Terms of use",
            contentDescription = "Protean eGov terms of use",
            onClick = {
                runCatching {
                    uriHandler.openUri(
                        "https://www.npscra.proteantech.in/terms-of-use.php",
                    )
                }
            },
        )

        if (accounts.isNotEmpty()) {
            Spacer(Modifier.height(HfSpace.Md))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(HfSpace.Sm),
            ) {
                accounts.forEach { account ->
                    val owner = data.peopleById[account.personId]?.displayName
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        PassbookBadge(
                            text = listOfNotNull(
                                account.label,
                                owner,
                                account.identifierMasked,
                            ).joinToString(" · "),
                            tone = BadgeTone.Neutral,
                            outline = true,
                        )
                        if (tierOf(account) == "I") {
                            Spacer(Modifier.width(HfSpace.Xs))
                            PassbookBadge(
                                text = "Locked",
                                tone = BadgeTone.Warning,
                                outline = true,
                            )
                        }
                    }
                }
            }
        }

        if (rows.isNotEmpty()) {
            Spacer(Modifier.height(HfSpace.Md))
            Hairline()
            rows.forEach { row ->
                NpsSummaryRow(
                    state = state,
                    data = data,
                    snapshot = snapshot,
                    row = row,
                    amountsHidden = amountsHidden,
                    onClick = {
                        onHoldingClick("${row.instrumentId}|${row.accountId}")
                    },
                )
                Hairline()
            }
            NpsRecentActivity(data, amountsHidden)
        } else {
            Spacer(Modifier.height(HfSpace.Md))
            BodyText(
                if (accounts.isEmpty()) {
                    "No NPS account yet. Add one below, then record a " +
                        "contribution with its units and NAV."
                } else {
                    "No NPS schemes held yet. Record a contribution " +
                        "below with its units and NAV."
                },
            )
        }

        if (open) {
            Spacer(Modifier.height(HfSpace.Lg))
            Hairline()
            Spacer(Modifier.height(HfSpace.Md))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(HfSpace.Sm),
            ) {
                NpsFormTab.entries.forEach { tab ->
                    HfChip(
                        label = tab.label,
                        selected = tab == formTab,
                        contentDescription = "NPS form: ${tab.label}",
                        onClick = { formTab = tab },
                    )
                }
            }
            Spacer(Modifier.height(HfSpace.Lg))
            when (formTab) {
                NpsFormTab.ACCOUNT -> NpsAccountForm(
                    state = state,
                    data = data,
                    accounts = accounts,
                    onSaved = ::saved,
                    onError = ::failed,
                )
                NpsFormTab.CONTRIBUTION -> NpsContributionForm(
                    state = state,
                    data = data,
                    accounts = accounts,
                    onSaved = ::saved,
                    onError = ::failed,
                )
                NpsFormTab.CHANGE -> NpsSchemeChangeForm(
                    state = state,
                    data = data,
                    accounts = accounts,
                    rows = rows,
                    onSaved = ::saved,
                    onError = ::failed,
                )
                NpsFormTab.CHARGE -> NpsChargeForm(
                    state = state,
                    data = data,
                    accounts = accounts,
                    rows = rows,
                    onSaved = ::saved,
                    onError = ::failed,
                )
                NpsFormTab.NAV -> NpsNavForm(
                    state = state,
                    data = data,
                    rows = rows,
                    onSaved = ::saved,
                    onError = ::failed,
                )
            }
        }
    }
}

@Composable
private fun NpsSummaryRow(
    state: HomefolioStateHolder,
    data: PortfolioData,
    snapshot: PortfolioSnapshot,
    row: HoldingRow,
    amountsHidden: Boolean,
    onClick: () -> Unit,
) {
    val instrument = data.instrumentsById[row.instrumentId]
    val account = data.accountsById[row.accountId]
    val tier = tierOf(account)
    val quote = data.prices[row.instrumentId]
    val detail = remember(data, snapshot, row.instrumentId, row.accountId) {
        runCatching {
            state.holdingDetail(
                data, snapshot, "${row.instrumentId}|${row.accountId}",
            )
        }.getOrNull()
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = HfShape.MinTouchTarget)
            .padding(vertical = HfSpace.Md)
            .semantics(mergeDescendants = true) {
                contentDescription = row.name +
                    (tier?.let { ", Tier $it" } ?: "") +
                    if (amountsHidden) {
                        ", amounts hidden"
                    } else {
                        ", value ${row.marketValue.moneyText()}"
                    }
            },
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = row.name,
                    style = HfTextStyles.Body.copy(
                        color = HfColors.Ivory,
                        fontWeight = FontWeight.SemiBold,
                    ),
                )
                Text(
                    text = listOfNotNull(
                        instrument?.symbol ?: instrument?.schemeCode ?: "—",
                        row.accountLabel,
                        row.personName,
                    ).joinToString(" · "),
                    style = HfTextStyles.MonoCaption.copy(
                        color = HfColors.MutedSlate,
                    ),
                )
            }
            Spacer(Modifier.width(HfSpace.Md))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = row.marketValue.moneyText(
                        hidden = amountsHidden, decimals = 2,
                    ),
                    style = HfTextStyles.Figure.copy(color = HfColors.Ivory),
                    maxLines = 1,
                    softWrap = false,
                )
                Text(
                    text = "Gain " + row.gain.signedMoneyText(
                        hidden = amountsHidden,
                    ) + if (row.gainPercent != null && !amountsHidden) {
                        " (" + row.gainPercent.percentPointsText() + ")"
                    } else {
                        ""
                    },
                    style = HfTextStyles.Caption.copy(
                        color = HfColors.MutedSlate,
                    ),
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        Spacer(Modifier.height(HfSpace.Sm))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "Tier ${tier ?: "—"}",
                style = HfTextStyles.BodySmall.copy(
                    color = HfColors.Ivory,
                    fontWeight = FontWeight.SemiBold,
                ),
            )
            if (tier == "I") {
                Spacer(Modifier.width(HfSpace.Sm))
                PassbookBadge(
                    text = "Locked",
                    tone = BadgeTone.Warning,
                    outline = true,
                )
            }
            Spacer(Modifier.width(HfSpace.Md))
            Text(
                text = "${row.quantity.quantityText()} units · Cost " +
                    row.invested.moneyText(hidden = amountsHidden, decimals = 2) +
                    " · NAV " + row.currentPrice.moneyText(
                        hidden = amountsHidden, decimals = 4,
                    ) + (quote?.asOfDate?.let { " (${it.dateShortText()})" } ?: ""),
                style = HfTextStyles.Caption.copy(color = HfColors.MutedSlate),
            )
        }
        Spacer(Modifier.height(HfSpace.Xs))
        Text(
            text = "XIRR " + detail?.xirrPercent.percentText(
                hidden = amountsHidden,
                suffix = if (detail?.xirrAnnualised == false) "" else " p.a.",
            ) + (detail?.xirrLeftOutReason?.let { " · $it" } ?: ""),
            style = HfTextStyles.Caption.copy(color = HfColors.MutedSlate),
        )
    }
}

@Composable
private fun NpsRecentActivity(data: PortfolioData, amountsHidden: Boolean) {
    val npsInstruments = remember(data) {
        data.instruments
            .filter { it.assetClass == AssetClass.NPS }
            .map { it.id }.toSet()
    }
    val events = remember(data, npsInstruments) {
        val reversed = data.events.filterIsInstance<Reversal>()
            .map { it.reversesEventId }.toSet()
        data.events.filter {
            it !is Reversal && it.id !in reversed &&
                it.meta.instrumentId in npsInstruments
        }.sortedWith(
            compareByDescending<LedgerEvent> { it.meta.businessDate }
                .thenByDescending { it.meta.recordedAt },
        ).take(5)
    }
    if (events.isEmpty()) return
    Spacer(Modifier.height(HfSpace.Md))
    Eyebrow("Recent NPS activity")
    Spacer(Modifier.height(HfSpace.Sm))
    events.forEach { event ->
        val name = data.instrumentsById[event.meta.instrumentId]?.name ?: "—"
        val (type, units, amount) = when (event) {
            is Buy -> Triple("Contribution", event.quantity, event.resolvedTotalCost?.amount)
            is OpeningLot -> Triple("Opening", event.quantity, event.resolvedTotalCost?.amount)
            is Sell -> Triple("Sale", event.quantity, event.resolvedProceeds?.amount)
            is TransferIn -> Triple("Units in", event.quantity, event.resolvedTotalCost?.amount)
            is TransferOut -> Triple("Units out", event.quantity, null)
            is Fee -> Triple("Charge", null, event.amount.amount)
            is Interest -> Triple("Interest", null, event.amount.amount)
            else -> Triple("Entry", null, null)
        }
        val tag = when {
            event.meta.dedupKey?.startsWith("nps-scheme-change:") == true ->
                " · scheme change"
            event.meta.dedupKey?.startsWith("nps-charge:") == true ->
                " · charge (units cancelled)"
            else -> ""
        }
        Text(
            text = listOfNotNull(
                event.meta.businessDate?.dateShortText(),
                type,
                name,
                units?.let { "${it.quantityText()} units" },
                amount?.moneyText(hidden = amountsHidden, decimals = 2)
                    ?: "—",
            ).joinToString(" · ") + tag,
            style = HfTextStyles.BodySmall.copy(color = HfColors.MutedSlate),
            modifier = Modifier.padding(vertical = 2.dp),
        )
    }
}

// ------------------------------------------------------------- form bits

@Composable
private fun NpsField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    decimal: Boolean = false,
    error: String? = null,
    supporting: String? = null,
) {
    Column(modifier) {
        HfTextField(
            value = value,
            onValueChange = onValueChange,
            label = label,
            isError = error != null,
            keyboardOptions = KeyboardOptions(
                keyboardType = if (decimal) {
                    KeyboardType.Decimal
                } else {
                    KeyboardType.Text
                },
            ),
            modifier = Modifier.fillMaxWidth(),
        )
        val note = error ?: supporting
        if (note != null) {
            Spacer(Modifier.height(HfSpace.Xs))
            Text(
                text = note,
                style = HfTextStyles.Caption.copy(
                    color = if (error != null) {
                        HfColors.LossRose
                    } else {
                        HfColors.MutedSlate
                    },
                ),
            )
        }
    }
}

@Composable
private fun <T> NpsChoiceRow(
    label: String,
    options: List<Pair<T, String>>,
    selected: T?,
    onSelect: (T) -> Unit,
) {
    Column {
        Eyebrow(label)
        Spacer(Modifier.height(HfSpace.Sm))
        if (options.isEmpty()) {
            BodyText("Nothing to choose yet.")
        } else {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(HfSpace.Sm),
            ) {
                options.forEach { (value, text) ->
                    HfChip(
                        label = text,
                        selected = value == selected,
                        contentDescription = "$label: $text",
                        onClick = { onSelect(value) },
                    )
                }
            }
        }
    }
}

private fun parseDateOrNull(raw: String): LocalDate? =
    runCatching { LocalDate.parse(raw.trim()) }.getOrNull()

private fun accountChoiceLabel(data: PortfolioData, account: Account): String {
    val owner = data.peopleById[account.personId]?.displayName
    return listOfNotNull(account.label, owner, account.identifierMasked)
        .joinToString(" · ")
}

private val assetClassOptions = listOf(
    "" to "Unknown",
    "E" to "E · Equity",
    "C" to "C · Corporate debt",
    "G" to "G · Govt bonds",
    "A" to "A · Alternative",
)

// ------------------------------------------------------------- the forms

@Composable
private fun NpsAccountForm(
    state: HomefolioStateHolder,
    data: PortfolioData,
    accounts: List<Account>,
    onSaved: (String) -> Unit,
    onError: (String) -> Unit,
) {
    var personId by remember(data.people) {
        mutableStateOf(data.people.firstOrNull()?.id)
    }
    var pran by remember { mutableStateOf("") }
    var tier by remember { mutableStateOf("I") }
    val masked = InstrumentDepth.maskPran(pran)
    val pranError = if (pran.isNotBlank() && masked == null) {
        "PRAN must be 12 letters or digits, with at least one digit. " +
            "Only the last four are kept."
    } else {
        null
    }
    Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Md)) {
        if (data.people.isEmpty()) {
            BodyText(
                "Add a person first in Settings, then their NPS " +
                    "account can be recorded here.",
            )
        }
        NpsChoiceRow(
            label = "Owner",
            options = data.people.map { person ->
                person.id to listOfNotNull(
                    person.displayName, person.panMasked,
                ).joinToString(" · ")
            },
            selected = personId,
            onSelect = { personId = it },
        )
        NpsField(
            value = pran,
            onValueChange = { pran = it.uppercase() },
            label = "PRAN (12 characters)",
            error = pranError,
            supporting = "Only a masked PRAN is stored on this phone.",
        )
        NpsChoiceRow(
            label = "Tier",
            options = listOf("I" to "Tier I (locked)", "II" to "Tier II"),
            selected = tier,
            onSelect = { tier = it },
        )
        SecondaryButton(
            text = "Save NPS account",
            enabled = personId != null && masked != null,
            onClick = {
                val owner = personId ?: return@SecondaryButton
                val duplicate = accounts.any {
                    it.personId == owner && tierOf(it) == tier &&
                        it.identifierMasked?.takeLast(4) ==
                        masked!!.takeLast(4)
                }
                if (duplicate) {
                    onError(
                        "That PRAN already has a Tier $tier account. " +
                            "A PRAN has one account per tier.",
                    )
                    return@SecondaryButton
                }
                val ok = state.saveAccount(
                    existingId = null,
                    personId = owner,
                    type = AccountType.NPS,
                    label = "NPS Tier $tier",
                    institution = null,
                    identifier = pran,
                )
                if (ok) {
                    pran = ""
                    onSaved("NPS account saved. A PRAN has one account per tier.")
                } else {
                    onError("Could not add NPS account.")
                }
            },
        )
    }
}

@Composable
private fun NpsContributionForm(
    state: HomefolioStateHolder,
    data: PortfolioData,
    accounts: List<Account>,
    onSaved: (String) -> Unit,
    onError: (String) -> Unit,
) {
    var accountId by remember(accounts) {
        mutableStateOf(accounts.firstOrNull()?.id)
    }
    var schemeCode by remember { mutableStateOf("") }
    var manager by remember { mutableStateOf("") }
    var assetClass by remember { mutableStateOf("") }
    var schemeName by remember { mutableStateOf("") }
    var dateText by remember { mutableStateOf(state.asOf.toString()) }
    var unitsText by remember { mutableStateOf("") }
    var navText by remember { mutableStateOf("") }
    var amountText by remember { mutableStateOf("") }
    var employeeText by remember { mutableStateOf("") }
    var employerText by remember { mutableStateOf("") }
    var voluntaryText by remember { mutableStateOf("") }

    val account = accounts.firstOrNull { it.id == accountId }
    val units = parsePositiveDecimal(unitsText)
    val nav = parsePositiveDecimal(navText)
    val amount = parsePositiveDecimal(amountText)
    val total = amount ?: if (units != null && nav != null) {
        units.multiply(nav).setScale(2, RoundingMode.HALF_UP)
    } else {
        null
    }
    val date = parseDateOrNull(dateText)
    val splitError = total?.let {
        InstrumentDepth.contributionSplitError(
            it,
            parseNonNegativeDecimal(employeeText),
            parseNonNegativeDecimal(employerText),
            parseNonNegativeDecimal(voluntaryText),
        )
    }
    val valid = account != null && units != null && nav != null &&
        total != null && date != null && splitError == null &&
        schemeCode.isNotBlank() && manager.isNotBlank()

    Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Md)) {
        if (accounts.isEmpty()) {
            Text(
                text = "Add an NPS account first.",
                style = HfTextStyles.BodySmall.copy(color = HfColors.Warning),
            )
        }
        NpsChoiceRow(
            label = "NPS account",
            options = accounts.map { it.id to accountChoiceLabel(data, it) },
            selected = accountId,
            onSelect = { accountId = it },
        )
        NpsField(
            value = schemeCode,
            onValueChange = { schemeCode = it.uppercase() },
            label = "Scheme code, for example SM001003",
        )
        NpsField(
            value = manager,
            onValueChange = { manager = it },
            label = "Pension fund manager, for example SBI Pension Funds",
        )
        NpsChoiceRow(
            label = "Asset class",
            options = assetClassOptions,
            selected = assetClass,
            onSelect = { assetClass = it },
        )
        NpsField(
            value = schemeName,
            onValueChange = { schemeName = it },
            label = "Scheme name (optional)",
            supporting = "Built from manager, class and tier if left blank.",
        )
        NpsField(
            value = dateText,
            onValueChange = { dateText = it },
            label = "Date (YYYY-MM-DD)",
            error = if (dateText.isNotBlank() && date == null) {
                "Use a date like 2026-04-15."
            } else {
                null
            },
        )
        NpsField(
            value = unitsText,
            onValueChange = { unitsText = it },
            label = "Units",
            decimal = true,
        )
        NpsField(
            value = navText,
            onValueChange = { navText = it },
            label = "NAV per unit (₹)",
            decimal = true,
        )
        NpsField(
            value = amountText,
            onValueChange = { amountText = it },
            label = "Total amount (₹, optional)",
            decimal = true,
            supporting = total?.let {
                "Total recorded: ${it.moneyText(decimals = 2)}" +
                    if (amount == null) " (units × NAV)" else ""
            } ?: "Units × NAV if left blank.",
        )
        NpsField(
            value = employeeText,
            onValueChange = { employeeText = it },
            label = "Employee share (₹, optional)",
            decimal = true,
        )
        NpsField(
            value = employerText,
            onValueChange = { employerText = it },
            label = "Employer share (₹, optional)",
            decimal = true,
        )
        NpsField(
            value = voluntaryText,
            onValueChange = { voluntaryText = it },
            label = "Voluntary share (₹, optional)",
            decimal = true,
            error = splitError,
            supporting = "If any share is entered, employee, employer " +
                "and voluntary must add up to the total. The split " +
                "is checked here; the ledger has no field for it " +
                "yet, so only the total is recorded.",
        )
        SecondaryButton(
            text = "Record NPS contribution",
            enabled = valid,
            onClick = {
                val ok = state.recordNpsContribution(
                    accountId = account!!.id,
                    schemeCode = schemeCode,
                    manager = manager,
                    assetClass = assetClass.ifBlank { null },
                    tier = tierOf(account) ?: "I",
                    schemeName = schemeName,
                    date = date!!,
                    units = units!!,
                    nav = nav!!,
                    total = total!!,
                )
                if (ok) {
                    unitsText = ""
                    navText = ""
                    amountText = ""
                    employeeText = ""
                    employerText = ""
                    voluntaryText = ""
                    onSaved("Contribution recorded as a purchase with units.")
                } else {
                    onError(
                        "Could not record contribution. Check the " +
                            "scheme code and manager.",
                    )
                }
            },
        )
    }
}

@Composable
private fun NpsSchemeChangeForm(
    state: HomefolioStateHolder,
    data: PortfolioData,
    accounts: List<Account>,
    rows: List<HoldingRow>,
    onSaved: (String) -> Unit,
    onError: (String) -> Unit,
) {
    var fromKey by remember(rows) {
        mutableStateOf(rows.firstOrNull()?.let {
            "${it.instrumentId}|${it.accountId}"
        })
    }
    val fromRow = rows.firstOrNull {
        "${it.instrumentId}|${it.accountId}" == fromKey
    }
    val sourceTier = tierOf(
        accounts.firstOrNull { it.id == fromRow?.accountId },
    ) ?: "I"
    var accountId by remember(fromKey, accounts) {
        mutableStateOf(fromRow?.accountId ?: accounts.firstOrNull()?.id)
    }
    var dateText by remember { mutableStateOf(state.asOf.toString()) }
    var unitsOutText by remember { mutableStateOf("") }
    var unitsInText by remember { mutableStateOf("") }
    var unitsInTouched by remember { mutableStateOf(false) }
    var toCode by remember { mutableStateOf("") }
    var toManager by remember { mutableStateOf("") }
    var toClass by remember { mutableStateOf("") }
    var toTier by remember(sourceTier) { mutableStateOf(sourceTier) }
    var toName by remember { mutableStateOf("") }
    var shortfall by remember { mutableStateOf(false) }

    val unitsOut = parsePositiveDecimal(unitsOutText)
    val date = parseDateOrNull(dateText)
    // Auto-fill units arriving from stored NAVs on the change date
    // (web behaviour), until the user types their statement figure.
    val navOut = fromRow?.let { row ->
        data.priceHistory.lastOrNull {
            it.instrumentId == row.instrumentId && it.date == date
        }?.pricePerUnit ?: row.currentPrice.takeIf {
            data.prices[row.instrumentId]?.asOfDate == date
        }
    }
    val toInstrument = data.instruments.firstOrNull {
        it.assetClass == AssetClass.NPS &&
            it.symbol?.equals(toCode.trim(), ignoreCase = true) == true
    }
    val navIn = toInstrument?.let { instrument ->
        data.priceHistory.lastOrNull {
            it.instrumentId == instrument.id && it.date == date
        }?.pricePerUnit ?: data.prices[instrument.id]
            ?.takeIf { it.asOfDate == date }?.pricePerUnit
    }
    val autoUnitsIn = if (unitsOut != null && navOut != null &&
        navIn != null && navIn.signum() > 0
    ) {
        unitsOut.multiply(navOut).divide(navIn, 6, RoundingMode.HALF_UP)
    } else {
        null
    }
    val unitsIn = parsePositiveDecimal(unitsInText)
        ?: autoUnitsIn.takeIf { !unitsInTouched }
    val account = accounts.firstOrNull { it.id == accountId }
    val tierAllowed = sourceTier == "II" || toTier == "I"
    val valid = fromRow != null && account != null && unitsOut != null &&
        unitsIn != null && date != null && toCode.isNotBlank() &&
        toManager.isNotBlank() && tierAllowed

    fun submit(confirmShortfall: Boolean) {
        val ok = state.recordNpsSchemeChange(
            fromAccountId = fromRow!!.accountId,
            fromInstrumentId = fromRow.instrumentId,
            toAccountId = account!!.id,
            toSchemeCode = toCode,
            toManager = toManager,
            toAssetClass = toClass.ifBlank { null },
            toTier = toTier,
            toSchemeName = toName,
            date = date!!,
            unitsOut = unitsOut!!,
            unitsIn = unitsIn!!,
            confirmShortfall = confirmShortfall,
        )
        if (ok) {
            shortfall = false
            unitsOutText = ""
            unitsInText = ""
            unitsInTouched = false
            toCode = ""
            toManager = ""
            toName = ""
            onSaved(
                "Scheme change recorded as a move between schemes; " +
                    "cost and purchase dates carry through. It is " +
                    "not a taxable sale.",
            )
        } else if (!confirmShortfall && unitsOut > fromRow.quantity) {
            shortfall = true
        } else {
            onError(
                "Could not record scheme change. Check the scheme " +
                    "code, manager and tier.",
            )
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Md)) {
        if (rows.isEmpty()) {
            Text(
                text = "Record a contribution first; a scheme change " +
                    "moves existing units and carries their cost.",
                style = HfTextStyles.BodySmall.copy(color = HfColors.Warning),
            )
        }
        if (shortfall && fromRow != null && unitsOut != null) {
            Text(
                text = "Only ${fromRow.quantity.quantityText()} units " +
                    "are held in ${fromRow.name}, but " +
                    "${unitsOut.quantityText()} are leaving. Record " +
                    "anyway and the excess arrives with unknown cost.",
                style = HfTextStyles.BodySmall.copy(color = HfColors.LossRose),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(HfSpace.Sm)) {
                QuietAction(
                    text = "Record anyway",
                    onClick = { submit(confirmShortfall = true) },
                )
                QuietAction(
                    text = "Cancel",
                    onClick = { shortfall = false },
                )
            }
        }
        NpsChoiceRow(
            label = "From scheme",
            options = rows.map { row ->
                "${row.instrumentId}|${row.accountId}" to
                    "${row.name} (${row.quantity.quantityText()} units)"
            },
            selected = fromKey,
            onSelect = {
                fromKey = it
                shortfall = false
            },
        )
        NpsChoiceRow(
            label = "NPS account",
            options = accounts.map { it.id to accountChoiceLabel(data, it) },
            selected = accountId,
            onSelect = { accountId = it },
        )
        NpsField(
            value = unitsOutText,
            onValueChange = {
                unitsOutText = it
                shortfall = false
            },
            label = "Units leaving",
            decimal = true,
        )
        NpsField(
            value = dateText,
            onValueChange = { dateText = it },
            label = "Date (YYYY-MM-DD)",
            error = if (dateText.isNotBlank() && date == null) {
                "Use a date like 2026-04-15."
            } else {
                null
            },
        )
        NpsField(
            value = toCode,
            onValueChange = { toCode = it.uppercase() },
            label = "To scheme code",
        )
        NpsField(
            value = toManager,
            onValueChange = { toManager = it },
            label = "To pension fund manager",
        )
        NpsChoiceRow(
            label = "To asset class",
            options = assetClassOptions,
            selected = toClass,
            onSelect = { toClass = it },
        )
        NpsChoiceRow(
            label = "To tier",
            options = listOf("I" to "Tier I (locked)") +
                if (sourceTier != "I") {
                    listOf("II" to "Tier II")
                } else {
                    emptyList()
                },
            selected = toTier,
            onSelect = { toTier = it },
        )
        NpsField(
            value = if (unitsInTouched) {
                unitsInText
            } else {
                autoUnitsIn?.stripTrailingZeros()?.toPlainString()
                    ?: unitsInText
            },
            onValueChange = {
                unitsInText = it
                unitsInTouched = true
            },
            label = "Units arriving",
            decimal = true,
            supporting = if (autoUnitsIn != null && !unitsInTouched) {
                "Both NAVs for this date are known: filled as units " +
                    "× NAV out ÷ NAV in. Use the figure on your " +
                    "statement if it differs."
            } else {
                "Enter the units that arrived from your statement."
            },
        )
        NpsField(
            value = toName,
            onValueChange = { toName = it },
            label = "To scheme name (optional)",
        )
        BodyText(
            "A scheme change carries cost and purchase dates through " +
                "and is never recorded as a sale. Only Tier II to " +
                "Tier I and moves within a tier are allowed. Until " +
                "the ledger has an NPS scheme-change entry of its " +
                "own, this is stored as a transfer, so the scheme " +
                "is left out of XIRR.",
        )
        SecondaryButton(
            text = "Move units to the new scheme",
            enabled = valid,
            onClick = { submit(confirmShortfall = false) },
        )
    }
}

@Composable
private fun NpsChargeForm(
    state: HomefolioStateHolder,
    data: PortfolioData,
    accounts: List<Account>,
    rows: List<HoldingRow>,
    onSaved: (String) -> Unit,
    onError: (String) -> Unit,
) {
    var rowKey by remember(rows) {
        mutableStateOf(rows.firstOrNull()?.let {
            "${it.instrumentId}|${it.accountId}"
        })
    }
    val row = rows.firstOrNull {
        "${it.instrumentId}|${it.accountId}" == rowKey
    }
    // Accounts holding this scheme: forced choice when several do.
    val matchingAccounts = remember(rows, row, accounts) {
        val accountIds = rows
            .filter { it.instrumentId == row?.instrumentId }
            .map { it.accountId }.toSet()
        accounts.filter { it.id in accountIds }
    }
    var accountId by remember(rowKey, matchingAccounts) {
        mutableStateOf(
            if (matchingAccounts.size == 1) {
                matchingAccounts.first().id
            } else {
                row?.accountId
            },
        )
    }
    var unitsText by remember { mutableStateOf("") }
    var dateText by remember { mutableStateOf(state.asOf.toString()) }
    var shortfall by remember { mutableStateOf(false) }
    val units = parsePositiveDecimal(unitsText)
    val date = parseDateOrNull(dateText)
    val targetRow = rows.firstOrNull {
        it.instrumentId == row?.instrumentId && it.accountId == accountId
    } ?: row
    val valid = targetRow != null && units != null && date != null &&
        accountId != null

    fun submit(confirmShortfall: Boolean) {
        val ok = state.recordNpsCharge(
            accountId = targetRow!!.accountId,
            instrumentId = targetRow.instrumentId,
            date = date!!,
            unitsCancelled = units!!,
            confirmShortfall = confirmShortfall,
        )
        if (ok) {
            shortfall = false
            unitsText = ""
            onSaved(
                "Charge recorded. Units were cancelled with no " +
                    "taxable sale.",
            )
        } else if (!confirmShortfall && units > targetRow.quantity) {
            shortfall = true
        } else {
            onError("Could not record charge.")
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Md)) {
        if (rows.isEmpty()) {
            Text(
                text = "Record a contribution first; a charge " +
                    "cancels existing units.",
                style = HfTextStyles.BodySmall.copy(color = HfColors.Warning),
            )
        }
        if (shortfall && targetRow != null && units != null) {
            Text(
                text = "Only ${targetRow.quantity.quantityText()} " +
                    "units are held, but ${units.quantityText()} " +
                    "are being cancelled. Record anyway?",
                style = HfTextStyles.BodySmall.copy(color = HfColors.LossRose),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(HfSpace.Sm)) {
                QuietAction(
                    text = "Record anyway",
                    onClick = { submit(confirmShortfall = true) },
                )
                QuietAction(
                    text = "Cancel",
                    onClick = { shortfall = false },
                )
            }
        }
        NpsChoiceRow(
            label = "Scheme",
            options = rows.map { schemeRow ->
                "${schemeRow.instrumentId}|${schemeRow.accountId}" to
                    "${schemeRow.name} " +
                    "(${schemeRow.quantity.quantityText()} units)"
            },
            selected = rowKey,
            onSelect = {
                rowKey = it
                shortfall = false
            },
        )
        if (matchingAccounts.size > 1) {
            NpsChoiceRow(
                label = "Account",
                options = matchingAccounts.map {
                    it.id to accountChoiceLabel(data, it)
                },
                selected = accountId,
                onSelect = { accountId = it },
            )
        } else if (matchingAccounts.size == 1) {
            BodyText(
                "Account: " +
                    accountChoiceLabel(data, matchingAccounts.first()),
            )
        }
        NpsField(
            value = unitsText,
            onValueChange = {
                unitsText = it
                shortfall = false
            },
            label = "Units cancelled",
            decimal = true,
        )
        NpsField(
            value = dateText,
            onValueChange = { dateText = it },
            label = "Date (YYYY-MM-DD)",
            error = if (dateText.isNotBlank() && date == null) {
                "Use a date like 2026-04-15."
            } else {
                null
            },
        )
        BodyText(
            "A charge (for example, a scheme charge taken by " +
                "cancelling units) removes units without recording " +
                "a sale or a taxable gain, and keeps their cost on " +
                "the remaining units. Until the ledger has an NPS " +
                "charge entry of its own, this is stored as a " +
                "transfer, so the scheme is left out of XIRR.",
        )
        SecondaryButton(
            text = "Save charge",
            enabled = valid,
            onClick = { submit(confirmShortfall = false) },
        )
    }
}

@Composable
private fun NpsNavForm(
    state: HomefolioStateHolder,
    data: PortfolioData,
    rows: List<HoldingRow>,
    onSaved: (String) -> Unit,
    onError: (String) -> Unit,
) {
    val schemes = remember(rows) {
        rows.distinctBy { it.instrumentId }
    }
    var instrumentId by remember(schemes) {
        mutableStateOf(schemes.firstOrNull()?.instrumentId)
    }
    var dateText by remember { mutableStateOf(state.asOf.toString()) }
    var navText by remember { mutableStateOf("") }
    val date = parseDateOrNull(dateText)
    val nav = parsePositiveDecimal(navText)
    Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Md)) {
        if (schemes.isEmpty()) {
            BodyText(
                "Record a contribution first; then its NAV can be " +
                    "entered by hand here.",
            )
        }
        NpsChoiceRow(
            label = "Scheme",
            options = schemes.map { row ->
                val code = data.instrumentsById[row.instrumentId]?.symbol
                row.instrumentId to
                    if (code != null) "${row.name} ($code)" else row.name
            },
            selected = instrumentId,
            onSelect = { instrumentId = it },
        )
        NpsField(
            value = dateText,
            onValueChange = { dateText = it },
            label = "NAV date (YYYY-MM-DD)",
            error = if (dateText.isNotBlank() && date == null) {
                "Use a date like 2026-04-15."
            } else {
                null
            },
        )
        NpsField(
            value = navText,
            onValueChange = { navText = it },
            label = "NAV (₹)",
            decimal = true,
        )
        BodyText(
            "Use this form for a NAV you have typed in by hand. The " +
                "automatic Protean CRA download is off until you " +
                "switch it on above.",
        )
        SecondaryButton(
            text = "Save NAV",
            enabled = instrumentId != null && date != null && nav != null,
            onClick = {
                val ok = state.setManualPrice(instrumentId!!, nav!!, date!!)
                if (ok) {
                    navText = ""
                    onSaved("NAV saved.")
                } else {
                    onError("Could not save NAV.")
                }
            },
        )
    }
}
