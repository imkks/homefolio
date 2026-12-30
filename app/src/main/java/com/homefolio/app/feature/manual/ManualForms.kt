package com.homefolio.app.feature.manual

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.homefolio.app.data.model.PortfolioData
import com.homefolio.app.feature.healthdepth.CorporateActions
import com.homefolio.app.feature.healthdepth.InstrumentDepth
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HfHaptics
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.hfFieldColors
import com.homefolio.app.ui.components.HfDialog
import com.homefolio.app.ui.components.HfIcon
import com.homefolio.app.ui.components.HfIcons
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.HfSpace
import com.homefolio.app.ui.components.HfTabularFigures
import com.homefolio.app.ui.components.HfTextStyles
import com.homefolio.app.ui.components.HfType
import com.homefolio.app.ui.state.HomefolioStateHolder
import com.homefolio.app.ui.state.label
import com.homefolio.model.Account
import com.homefolio.model.AccountType
import com.homefolio.model.AssetClass
import com.homefolio.model.Person
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

/**
 * Manual-entry forms, Midnight Champagne. Every field is labelled for
 * TalkBack, every target is at least 48dp, errors are words (never colour
 * alone), and unknown cost/date is allowed and stays unknown (—), never ₹0.
 * Raw PAN / folio numbers are masked before storage and never persisted.
 *
 * Unslop craft: labels sit above fields (never floating), helper and error
 * text sits directly under its field, and a required-field error only
 * appears after the person has touched the field — a fresh form is calm,
 * not already scolding. Choice chips are quiet ledger tiles, not filled
 * champagne pills.
 */

// ---------------------------------------------------------------- fields

@Composable
fun FormField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Text,
    supportingText: String? = null,
    errorText: String? = null,
    placeholder: String? = null,
    /** False when the caller renders the label row itself (ratio fields). */
    showLabel: Boolean = true,
) {
    var touched by remember(label) { mutableStateOf(false) }
    // A blank required field is not an error until it has been touched;
    // a non-blank invalid value is wrong as soon as it is typed.
    val showError = errorText != null && (touched || value.isNotBlank())
    val numeric = keyboardType == KeyboardType.Decimal ||
        keyboardType == KeyboardType.Number
    Column(modifier = modifier.fillMaxWidth()) {
        if (showLabel) {
            Text(
                text = label,
                color = HfColors.Ivory,
                style = HfTextStyles.Label,
            )
            Spacer(Modifier.height(HfSpace.Sm))
        }
        OutlinedTextField(
            value = value,
            onValueChange = { newValue ->
                touched = true
                onValueChange(newValue)
            },
            placeholder = placeholder?.let { hint ->
                {
                    Text(
                        text = hint,
                        color = HfColors.MutedSlate,
                        style = if (numeric) {
                            HfTextStyles.Input
                        } else {
                            HfTextStyles.Input
                        },
                    )
                }
            },
            singleLine = true,
            isError = showError,
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
            textStyle = if (numeric) {
                HfTextStyles.Input.copy(color = HfColors.Ivory,
                )
            } else {
                HfTextStyles.Input.copy(color = HfColors.Ivory)
            },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .semantics {
                    contentDescription = label +
                        if (showError) ". Error: $errorText" else ""
                },
            shape = RoundedCornerShape(HfShape.ControlRadius),
            colors = hfFieldColors(),
        )
        val note = if (showError) errorText else supportingText
        if (note != null) {
            Text(
                text = note,
                modifier = Modifier
                    .padding(top = HfSpace.Sm)
                    .semantics {
                        if (showError) liveRegion = LiveRegionMode.Assertive
                    },
                color = if (showError) HfColors.LossRose else HfColors.MutedSlate,
                style = HfTextStyles.Caption,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> ChoiceChips(
    label: String,
    options: List<Pair<T, String>>,
    selected: T?,
    onSelect: (T) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Sm)) {
        Text(
            text = label,
            color = HfColors.Ivory,
            style = HfTextStyles.Label,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(HfSpace.Sm),
            verticalArrangement = Arrangement.spacedBy(HfSpace.Sm),
        ) {
            options.forEach { (value, text) ->
                val isSelected = value == selected
                val shape = RoundedCornerShape(HfShape.ControlRadius)
                Row(
                    modifier = Modifier
                        .heightIn(min = HfShape.MinTouchTarget)
                        .clip(shape)
                        .background(
                            if (isSelected) HfColors.ChampagneTint
                            else HfColors.Background,
                        )
                        .border(
                            width = 1.dp,
                            color = if (isSelected) {
                                HfColors.Champagne
                            } else {
                                HfColors.Outline
                            },
                            shape = shape,
                        )
                        .selectable(selected = isSelected, role = Role.RadioButton) {
                            onSelect(value)
                        }
                        .semantics(mergeDescendants = true) {
                            contentDescription = "$label: $text" +
                                ""
                        }
                        .padding(horizontal = HfSpace.Lg, vertical = HfSpace.Md),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier.width(HfShape.IconSize),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (isSelected) {
                            HfIcon(
                                icon = HfIcons.check,
                                contentDescription = null,
                                tint = HfColors.Champagne,
                            )
                        }
                    }
                    Spacer(Modifier.width(HfSpace.Sm))
                    Text(
                        text = text,
                        // A 60+ char person/account name must not
                        // turn the chip into a full-width paragraph.
                        modifier = Modifier.weight(1f, fill = false),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        color = if (isSelected) {
                            HfColors.OnChampagneWash
                        } else {
                            HfColors.Secondary
                        },
                        style = HfTextStyles.Label,
                    )
                }
            }
        }
    }
}

@Composable
private fun FormDialog(
    title: String,
    confirmText: String,
    confirmEnabled: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    content: @Composable () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    HfDialog(
        onDismissRequest = onDismiss,
        title = title,
        confirmText = confirmText,
        onConfirm = onConfirm,
        confirmEnabled = confirmEnabled,
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(HfSpace.Lg),
        ) { content() }
    }
}

@Composable
private fun FormNote(text: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(HfShape.ControlRadius))
            .background(HfColors.ChampagneTint)
            .border(1.dp, HfColors.Outline, RoundedCornerShape(HfShape.ControlRadius))
            .padding(HfSpace.Lg),
    ) {
        Text(
            text = text,
            color = HfColors.OnChampagneWash,
            style = HfTextStyles.BodySmall,
        )
    }
}

/** A quiet ledger group heading inside a long form. */
@Composable
private fun FormSection(title: String) {
    // Extra top padding: the form's uniform Lg spacing otherwise
    // gives a section heading no more air above than below.
    Column(modifier = Modifier.padding(top = HfSpace.Md)) {
        Text(
            text = title,
            modifier = Modifier.semantics { heading() },
            color = HfColors.Ivory,
            style = HfTextStyles.Figure,
        )
        Spacer(Modifier.height(HfSpace.Sm))
        Hairline()
    }
}

fun AccountType.label(): String = when (this) {
    AccountType.DEMAT -> "Demat"
    AccountType.MF_FOLIO -> "MF folio"
    AccountType.BANK -> "Bank"
    AccountType.EPF -> "EPF"
    AccountType.PPF -> "PPF"
    AccountType.NPS -> "NPS"
    AccountType.FIXED_DEPOSIT -> "Fixed deposit"
    AccountType.OTHER -> "Other"
}

// ---------------------------------------------------------------- person

@Composable
fun PersonFormDialog(
    state: HomefolioStateHolder,
    existing: Person?,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
) {
    var name by remember { mutableStateOf(existing?.displayName ?: "") }
    var relationship by remember { mutableStateOf(existing?.relationship ?: "") }
    var pan by remember { mutableStateOf("") }
    val panValid = isValidOptionalPan(pan)
    val valid = name.isNotBlank() && panValid

    FormDialog(
        title = if (existing == null) "Add person" else "Edit person",
        confirmText = "Save person",
        confirmEnabled = valid,
        onDismiss = onDismiss,
        onConfirm = {
            if (state.savePerson(existing?.id, name, relationship, pan.ifBlank { null })) {
                pan = ""
                onSaved()
            }
        },
    ) {
        FormNote(
            "PAN is optional and is masked before saving — only a display " +
                "like ABC****F is stored, never the full PAN.",
        )
        FormField(
            value = name,
            onValueChange = { name = it },
            label = "Name",
            errorText = if (name.isBlank()) "Name is required" else null,
        )
        FormField(
            value = relationship,
            onValueChange = { relationship = it },
            label = "Relationship (optional)",
            supportingText = "For example Self, Spouse, Parent",
        )
        FormField(
            value = pan,
            onValueChange = { pan = it.uppercase().take(10) },
            label = if (existing?.panMasked != null) {
                "PAN (leave blank to keep ${existing.panMasked})"
            } else {
                "PAN (optional)"
            },
            supportingText = "Entered once, stored masked only",
            placeholder = "AAAAA9999A",
            errorText = if (!panValid) {
                "That does not look like a PAN (5 letters, 4 digits, 1 letter)"
            } else {
                null
            },
        )
    }
}

// ---------------------------------------------------------------- account

@Composable
fun AccountFormDialog(
    state: HomefolioStateHolder,
    data: PortfolioData,
    existing: Account?,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
) {
    var personId by remember {
        mutableStateOf(existing?.personId ?: data.people.firstOrNull()?.id)
    }
    var type by remember { mutableStateOf(existing?.type ?: AccountType.MF_FOLIO) }
    var label by remember { mutableStateOf(existing?.label ?: "") }
    var institution by remember { mutableStateOf(existing?.institution ?: "") }
    var identifier by remember { mutableStateOf("") }
    val valid = personId != null && label.isNotBlank()

    FormDialog(
        title = if (existing == null) "Add account" else "Edit account",
        confirmText = "Save account",
        confirmEnabled = valid,
        onDismiss = onDismiss,
        onConfirm = {
            val pid = personId ?: return@FormDialog
            if (state.saveAccount(
                    existing?.id, pid, type, label, institution,
                    identifier.ifBlank { null },
                )
            ) {
                identifier = ""
                onSaved()
            }
        },
    ) {
        FormSection("Who and what kind")
        if (existing != null) {
            FormNote(
                "Changing the person reassigns this account: its " +
                    "entries move to the new owner (NPS accounts with " +
                    "the same masked PRAN move together). History is " +
                    "kept as reversals plus recreated entries.",
            )
        }
        if (data.people.isEmpty()) {
            FormNote("Add a person first, then add their accounts.")
        } else {
            ChoiceChips(
                label = "Person",
                options = data.people.map { it.id to it.displayName },
                selected = personId,
                onSelect = { personId = it },
            )
        }
        ChoiceChips(
            label = "Account type",
            options = AccountType.entries.map { it to it.label() },
            selected = type,
            onSelect = { type = it },
        )
        FormSection("Details")
        FormField(
            value = label,
            onValueChange = { label = it },
            label = "Label",
            supportingText = "For example Zerodha demat, CAMS folio",
            errorText = if (label.isBlank()) "Label is required" else null,
        )
        FormField(
            value = institution,
            onValueChange = { institution = it },
            label = "Institution (optional)",
        )
        FormField(
            value = identifier,
            onValueChange = { identifier = it },
            label = if (existing?.identifierMasked != null) {
                "Folio / DP number (blank keeps ${existing.identifierMasked})"
            } else {
                "Folio / DP number (optional)"
            },
            supportingText = "Only the last 4 characters are stored, shown as ••••4821",
        )
    }
}

// ---------------------------------------------------------------- holding

private val balanceClasses = setOf(
    AssetClass.EPF, AssetClass.PPF, AssetClass.NPS, AssetClass.FIXED_DEPOSIT, AssetClass.CASH,
)

@Composable
fun AddHoldingFormDialog(
    state: HomefolioStateHolder,
    data: PortfolioData,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
) {
    var personId by remember { mutableStateOf(data.people.firstOrNull()?.id) }
    var newPersonName by remember { mutableStateOf("") }
    var accountId by remember { mutableStateOf<UUID?>(null) }
    var newAccountLabel by remember { mutableStateOf("") }
    var assetClass by remember { mutableStateOf(AssetClass.MUTUAL_FUND) }
    var name by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var quantityText by remember { mutableStateOf("") }
    var costText by remember { mutableStateOf("") }
    var dateText by remember { mutableStateOf("") }
    var priceText by remember { mutableStateOf("") }
    var balanceText by remember { mutableStateOf("") }
    var balanceDateText by remember { mutableStateOf(state.asOf.toString()) }
    var investedText by remember { mutableStateOf("") }
    // Instrument depth (Stream E): NPS scheme, FD terms, EPF split,
    // SGB dirty-price inputs. Terms are composed into the visible
    // holding name — there is no metadata column yet, and a visible
    // suffix is honest storage, never a hidden guess.
    var npsTier by remember { mutableStateOf("I") }
    var npsAssetClass by remember { mutableStateOf<String?>(null) }
    var npsManager by remember { mutableStateOf("") }
    var npsSchemeCode by remember { mutableStateOf("") }
    var fdRateText by remember { mutableStateOf("") }
    var fdMaturityText by remember { mutableStateOf("") }
    var fdReference by remember { mutableStateOf("") }
    var employeeText by remember { mutableStateOf("") }
    var employerText by remember { mutableStateOf("") }
    var sgbFaceText by remember { mutableStateOf("") }
    var sgbCouponText by remember { mutableStateOf("") }
    var sgbIssueText by remember { mutableStateOf("") }

    val isBalance = assetClass in balanceClasses
    val personAccounts = data.accounts.filter { it.personId == personId }
    val quantity = parsePositiveDecimal(quantityText)
    val balance = parseNonNegativeDecimal(balanceText)
    val npsValidation = if (assetClass == AssetClass.NPS &&
        (npsManager.isNotBlank() || npsSchemeCode.isNotBlank())
    ) {
        InstrumentDepth.validateNps(
            npsSchemeCode, npsManager, npsAssetClass, npsTier,
        )
    } else {
        null to null
    }
    val fdValidation = if (assetClass == AssetClass.FIXED_DEPOSIT) {
        InstrumentDepth.validateFdTerms(
            fdReference, fdRateText, fdMaturityText,
            parseOptionalDate(balanceDateText),
        )
    } else {
        null to null
    }
    val investedAmount = parseNonNegativeDecimal(investedText)
    val splitError = if (assetClass == AssetClass.EPF && investedAmount != null) {
        InstrumentDepth.contributionSplitError(
            total = investedAmount,
            employee = parseNonNegativeDecimal(employeeText),
            employer = parseNonNegativeDecimal(employerText),
            voluntary = null,
        )
    } else {
        null
    }
    val depthValid = npsValidation.second == null &&
        fdValidation.second == null && splitError == null &&
        isValidOptionalAmount(employeeText) &&
        isValidOptionalAmount(employerText) &&
        isValidOptionalAmount(sgbFaceText) &&
        isValidOptionalAmount(sgbCouponText) &&
        isValidOptionalDate(sgbIssueText)
    // Visible terms suffix, e.g. "HDFC FD · matures 2027-01-01 · 7.1%".
    val composedName = buildString {
        append(name.trim())
        when (assetClass) {
            AssetClass.NPS -> npsValidation.first?.let { details ->
                append(" · Tier ${details.tier}")
                details.assetClass?.let { append(" · Scheme $it") }
                append(" · ${details.manager} · ${details.schemeCode}")
                if (details.locked) append(" · locked")
            }
            AssetClass.FIXED_DEPOSIT -> fdValidation.first?.let { terms ->
                terms.maturityDate?.let { append(" · matures $it") }
                terms.ratePct?.let {
                    append(" · ${it.stripTrailingZeros().toPlainString()}%")
                }
                terms.referenceMasked?.let { append(" · $it") }
            }
            else -> Unit
        }
    }
    val valid = name.isNotBlank() && depthValid &&
        (personId != null || newPersonName.isNotBlank() || data.people.isEmpty()) &&
        isValidOptionalAmount(costText) && isValidOptionalDate(dateText) &&
        isValidOptionalAmount(priceText) && isValidOptionalAmount(investedText) &&
        if (isBalance) {
            balance != null && parseOptionalDate(balanceDateText) != null
        } else {
            quantity != null
        }

    FormDialog(
        title = "Add manual transaction or asset",
        confirmText = "Save transaction",
        confirmEnabled = valid,
        onDismiss = onDismiss,
        onConfirm = {
            if (isBalance) {
                state.addManualBalance(
                    personId = personId,
                    newPersonName = newPersonName.ifBlank { null },
                    accountId = accountId,
                    newAccountLabel = newAccountLabel.ifBlank { null },
                    assetClass = assetClass,
                    name = composedName,
                    balance = balance ?: BigDecimal.ZERO,
                    balanceAsOf = parseOptionalDate(balanceDateText) ?: state.asOf,
                    invested = parseNonNegativeDecimal(investedText),
                )
            } else {
                state.addManualHoldingFull(
                    personId = personId,
                    newPersonName = newPersonName.ifBlank { null },
                    accountId = accountId,
                    newAccountLabel = newAccountLabel.ifBlank { null },
                    newAccountType = when (assetClass) {
                        AssetClass.MUTUAL_FUND -> AccountType.MF_FOLIO
                        AssetClass.EQUITY, AssetClass.SGB -> AccountType.DEMAT
                        else -> AccountType.OTHER
                    },
                    assetClass = assetClass,
                    name = composedName,
                    symbolOrSchemeCode = code.ifBlank { null },
                    quantity = quantity ?: BigDecimal.ZERO,
                    totalCost = parseNonNegativeDecimal(costText),
                    acquiredDate = parseOptionalDate(dateText),
                    // SGB exchange prices are dirty (accrued coupon
                    // included); when face/coupon/issue are given the
                    // stored price is the clean price.
                    currentPricePerUnit = parsePositiveDecimal(priceText)
                        ?.let { entered ->
                            if (assetClass == AssetClass.SGB) {
                                InstrumentDepth.sgbCleanPrice(
                                    dirtyPrice = entered,
                                    issueDate = parseOptionalDate(sgbIssueText),
                                    faceValuePerGram =
                                        parsePositiveDecimal(sgbFaceText),
                                    couponPct =
                                        parseNonNegativeDecimal(sgbCouponText),
                                    maturityDate = null,
                                    onDate = state.asOf,
                                ).first
                            } else {
                                entered
                            }
                        },
                    priceAsOf = state.asOf,
                )
            }
            onSaved()
        },
    ) {
        FormNote(
            "Adds a dated transaction you can edit or reverse later. " +
                "Unknown stays unknown: leave cost or date blank and it shows " +
                "as —, never ₹0. No price is guessed.",
        )
        FormSection("Who and where")
        if (data.people.isNotEmpty()) {
            ChoiceChips(
                label = "Person",
                options = data.people.map { it.id to it.displayName },
                selected = personId,
                onSelect = { personId = it; accountId = null },
            )
        } else {
            FormField(
                value = newPersonName,
                onValueChange = { newPersonName = it },
                label = "Your name",
                supportingText = "First person in this family ledger",
            )
        }
        if (personAccounts.isNotEmpty()) {
            ChoiceChips(
                label = "Account",
                options = personAccounts.map { it.id to it.label } +
                    (null to "New account"),
                selected = accountId,
                onSelect = { accountId = it },
            )
        }
        if (accountId == null) {
            FormField(
                value = newAccountLabel,
                onValueChange = { newAccountLabel = it },
                label = "New account label (optional)",
                supportingText = "Blank uses a manual account for this person",
            )
        }
        FormSection("Holding")
        ChoiceChips(
            label = "Type",
            options = listOf(
                AssetClass.MUTUAL_FUND, AssetClass.EQUITY, AssetClass.SGB,
                AssetClass.EPF, AssetClass.PPF, AssetClass.NPS,
                AssetClass.FIXED_DEPOSIT, AssetClass.CASH, AssetClass.OTHER,
            ).map { it to it.label() },
            selected = assetClass,
            onSelect = { assetClass = it },
        )
        FormField(
            value = name,
            onValueChange = { name = it },
            label = when (assetClass) {
                AssetClass.EPF -> "Name, for example EPF — UAN account"
                AssetClass.PPF -> "Name, for example PPF — SBI"
                AssetClass.NPS -> "Name, for example NPS Tier I"
                AssetClass.FIXED_DEPOSIT -> "Name, for example HDFC FD"
                AssetClass.CASH -> "Name, for example HDFC savings"
                else -> "Holding name"
            },
            errorText = if (name.isBlank()) "Name is required" else null,
        )
        FormSection("Amounts and dates")
        if (isBalance) {
            FormField(
                value = balanceText,
                onValueChange = { balanceText = it },
                label = "Current balance ₹",
                keyboardType = KeyboardType.Decimal,
                errorText = when {
                    balanceText.isBlank() -> "Balance is required"
                    balance == null -> "Enter a valid amount"
                    else -> null
                },
            )
            FormField(
                value = balanceDateText,
                onValueChange = { balanceDateText = it },
                label = "Balance as of",
                supportingText = "The date this balance is from, as yyyy-MM-dd",
                placeholder = "yyyy-MM-dd",
                errorText = if (parseOptionalDate(balanceDateText) == null) {
                    "Enter the date as yyyy-MM-dd"
                } else {
                    null
                },
            )
            FormField(
                value = investedText,
                onValueChange = { investedText = it },
                label = "Invested / principal ₹ (optional)",
                keyboardType = KeyboardType.Decimal,
                supportingText = "Blank means unknown — gain shows as —",
                errorText = if (!isValidOptionalAmount(investedText)) {
                    "Enter a valid amount or leave blank"
                } else {
                    null
                },
            )
            when (assetClass) {
                AssetClass.NPS -> {
                    FormSection("NPS scheme (optional)")
                    ChoiceChips(
                        label = "Tier",
                        options = listOf("I" to "Tier I", "II" to "Tier II"),
                        selected = npsTier,
                        onSelect = { npsTier = it },
                    )
                    ChoiceChips(
                        label = "Asset class",
                        options = InstrumentDepth.NPS_ASSET_CLASSES
                            .map { it to "Scheme $it" } +
                            (null to "Not known"),
                        selected = npsAssetClass,
                        onSelect = { npsAssetClass = it },
                    )
                    FormField(
                        value = npsManager,
                        onValueChange = { npsManager = it },
                        label = "Pension fund manager",
                        supportingText = "For example HDFC Pension. " +
                            InstrumentDepth.NPS_TAX_NOTE + ".",
                    )
                    FormField(
                        value = npsSchemeCode,
                        onValueChange = { npsSchemeCode = it.uppercase() },
                        label = "Scheme code",
                        errorText = npsValidation.second,
                    )
                }
                AssetClass.FIXED_DEPOSIT -> {
                    FormSection("Deposit terms (optional)")
                    FormField(
                        value = fdRateText,
                        onValueChange = { fdRateText = it },
                        label = "Annual interest rate %",
                        keyboardType = KeyboardType.Decimal,
                    )
                    FormField(
                        value = fdMaturityText,
                        onValueChange = { fdMaturityText = it },
                        label = "Maturity date",
                        supportingText = "Format yyyy-MM-dd. Data health " +
                            "flags a deposit still open past maturity.",
                        placeholder = "yyyy-MM-dd",
                    )
                    FormField(
                        value = fdReference,
                        onValueChange = { fdReference = it },
                        label = "FD reference (optional)",
                        supportingText = "Only its last digits are kept, masked",
                        errorText = fdValidation.second,
                    )
                }
                AssetClass.EPF -> {
                    FormSection("Contribution split (optional)")
                    FormField(
                        value = employeeText,
                        onValueChange = { employeeText = it },
                        label = "Employee share of invested ₹",
                        keyboardType = KeyboardType.Decimal,
                    )
                    FormField(
                        value = employerText,
                        onValueChange = { employerText = it },
                        label = "Employer share of invested ₹",
                        keyboardType = KeyboardType.Decimal,
                        supportingText = "The two shares must add up to " +
                            "the invested amount above",
                        errorText = splitError,
                    )
                }
                else -> Unit
            }
        } else {
            if (assetClass == AssetClass.MUTUAL_FUND ||
                assetClass == AssetClass.EQUITY || assetClass == AssetClass.SGB
            ) {
                FormField(
                    value = code,
                    onValueChange = { code = it },
                    label = if (assetClass == AssetClass.MUTUAL_FUND) {
                        "AMFI scheme code (optional)"
                    } else {
                        "Exchange symbol (optional)"
                    },
                    supportingText = "Helps price feeds match this holding",
                )
            }
            FormField(
                value = quantityText,
                onValueChange = { quantityText = it },
                label = when (assetClass) {
                    AssetClass.MUTUAL_FUND -> "Units"
                    AssetClass.SGB -> "Grams"
                    else -> "Quantity"
                },
                keyboardType = KeyboardType.Decimal,
                errorText = when {
                    quantityText.isBlank() -> "Quantity is required"
                    quantity == null -> "Enter a quantity above zero"
                    else -> null
                },
            )
            FormField(
                value = costText,
                onValueChange = { costText = it },
                label = "Total cost ₹ (optional)",
                keyboardType = KeyboardType.Decimal,
                supportingText = "Blank means unknown — never counted as ₹0",
                errorText = if (!isValidOptionalAmount(costText)) {
                    "Enter a valid amount or leave blank"
                } else {
                    null
                },
            )
            FormField(
                value = dateText,
                onValueChange = { dateText = it },
                label = "Purchase date (optional)",
                supportingText = "Blank means unknown date. Format yyyy-MM-dd",
                placeholder = "yyyy-MM-dd",
                errorText = if (!isValidOptionalDate(dateText)) {
                    "Enter the date as yyyy-MM-dd or leave blank"
                } else {
                    null
                },
            )
            FormField(
                value = priceText,
                onValueChange = { priceText = it },
                label = if (assetClass == AssetClass.SGB) {
                    "Current price ₹ per gram (optional)"
                } else {
                    "Current price per unit ₹ (optional)"
                },
                keyboardType = KeyboardType.Decimal,
                supportingText = "Blank means value stays — until a price feed runs",
                errorText = if (!isValidOptionalAmount(priceText)) {
                    "Enter a valid price or leave blank"
                } else {
                    null
                },
            )
            if (assetClass == AssetClass.SGB) {
                FormSection("Accrued coupon (optional)")
                FormField(
                    value = sgbFaceText,
                    onValueChange = { sgbFaceText = it },
                    label = "Issue price ₹ per gram",
                    keyboardType = KeyboardType.Decimal,
                    supportingText = "Exchange SGB prices include accrued " +
                        "coupon; with these three fields the price above " +
                        "is stored clean, without the coupon part",
                )
                FormField(
                    value = sgbCouponText,
                    onValueChange = { sgbCouponText = it },
                    label = "Coupon % per year",
                    keyboardType = KeyboardType.Decimal,
                )
                FormField(
                    value = sgbIssueText,
                    onValueChange = { sgbIssueText = it },
                    label = "Issue date",
                    supportingText = "Format yyyy-MM-dd",
                    placeholder = "yyyy-MM-dd",
                    errorText = if (!isValidOptionalDate(sgbIssueText)) {
                        "Enter the date as yyyy-MM-dd or leave blank"
                    } else {
                        null
                    },
                )
            }
        }
    }
}

// ---------------------------------------------------------------- transaction

/** Choices in the add-transaction flow; bonus/split carry a ratio, not an amount. */
private enum class TxChoice {
    BUY, SELL, OPENING_LOT, BONUS, SPLIT, DIVIDEND, INTEREST, FEE
}

@Composable
fun TransactionFormDialog(
    title: String,
    holdingName: String,
    heldQuantity: BigDecimal,
    initialType: HomefolioStateHolder.ManualTxType =
        HomefolioStateHolder.ManualTxType.BUY,
    initialQuantity: String = "",
    initialAmount: String = "",
    initialDate: String = "",
    confirmText: String = "Add transaction",
    note: String? = null,
    /** Bonus/split choices; off when editing an existing buy/sell. */
    allowCorporateAction: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: (
        type: HomefolioStateHolder.ManualTxType,
        quantity: BigDecimal,
        amount: BigDecimal?,
        date: LocalDate?,
    ) -> Boolean,
    onConfirmCorporateAction: ((
        kind: CorporateActionKind,
        ratioNumerator: Int,
        ratioDenominator: Int,
        date: LocalDate,
    ) -> Boolean)? = null,
    /** Repeat-monthly: same entry monthly, existing dates skipped. */
    onConfirmRepeat: ((
        type: HomefolioStateHolder.ManualTxType,
        quantity: BigDecimal,
        amount: BigDecimal?,
        startDate: LocalDate,
        months: Int,
    ) -> Int)? = null,
) {
    var choice by remember {
        mutableStateOf(
            when (initialType) {
                HomefolioStateHolder.ManualTxType.BUY -> TxChoice.BUY
                HomefolioStateHolder.ManualTxType.SELL -> TxChoice.SELL
                HomefolioStateHolder.ManualTxType.OPENING_LOT -> TxChoice.OPENING_LOT
                HomefolioStateHolder.ManualTxType.DIVIDEND -> TxChoice.DIVIDEND
                HomefolioStateHolder.ManualTxType.INTEREST -> TxChoice.INTEREST
                HomefolioStateHolder.ManualTxType.FEE -> TxChoice.FEE
            },
        )
    }
    var quantityText by remember { mutableStateOf(initialQuantity) }
    var amountText by remember { mutableStateOf(initialAmount) }
    var dateText by remember { mutableStateOf(initialDate) }
    var numeratorText by remember { mutableStateOf("") }
    var denominatorText by remember { mutableStateOf("") }
    var purposeText by remember { mutableStateOf("") }
    var repeatMonthsText by remember { mutableStateOf("") }
    var submitError by remember { mutableStateOf<String?>(null) }

    val isCorporateAction = choice == TxChoice.BONUS || choice == TxChoice.SPLIT
    val corporateKind = if (choice == TxChoice.BONUS) {
        CorporateActionKind.BONUS
    } else {
        CorporateActionKind.SPLIT
    }
    val ratio = if (isCorporateAction) {
        corporateActionRatioOrNull(
            corporateKind, numeratorText, denominatorText, dateText, heldQuantity,
        )
    } else {
        null
    }
    val corporateError = if (isCorporateAction) {
        corporateActionError(
            corporateKind, numeratorText, denominatorText, dateText, heldQuantity,
        )
    } else {
        null
    }

    val quantity = parsePositiveDecimal(quantityText)
    val sellTooMuch = choice == TxChoice.SELL &&
        quantity != null && quantity > heldQuantity
    val isIncome = choice == TxChoice.DIVIDEND || choice == TxChoice.INTEREST ||
        choice == TxChoice.FEE
    val incomeAmount = parseNonNegativeDecimal(amountText)
    val repeatMonths = repeatMonthsText.trim().toIntOrNull()
    val repeatValid = repeatMonthsText.isBlank() ||
        (repeatMonths != null && repeatMonths in 2..120 &&
            onConfirmRepeat != null && parseOptionalDate(dateText) != null &&
            choice != TxChoice.SELL && !isCorporateAction)
    val valid = when {
        isCorporateAction -> ratio != null && onConfirmCorporateAction != null
        isIncome -> incomeAmount != null && isValidOptionalDate(dateText) &&
            repeatValid
        else -> quantity != null && !sellTooMuch &&
            isValidOptionalAmount(amountText) && isValidOptionalDate(dateText) &&
            repeatValid
    }

    FormDialog(
        title = title,
        confirmText = confirmText,
        confirmEnabled = valid,
        onDismiss = onDismiss,
        onConfirm = {
            val ok = if (isCorporateAction) {
                val confirmedRatio = ratio
                val confirmedDate = parseOptionalDate(dateText)
                if (confirmedRatio != null && confirmedDate != null) {
                    onConfirmCorporateAction?.invoke(
                        confirmedRatio.kind,
                        confirmedRatio.numerator,
                        confirmedRatio.denominator,
                        confirmedDate,
                    ) ?: false
                } else {
                    false
                }
            } else {
                val type = when (choice) {
                    TxChoice.BUY -> HomefolioStateHolder.ManualTxType.BUY
                    TxChoice.SELL -> HomefolioStateHolder.ManualTxType.SELL
                    TxChoice.OPENING_LOT ->
                        HomefolioStateHolder.ManualTxType.OPENING_LOT
                    TxChoice.DIVIDEND -> HomefolioStateHolder.ManualTxType.DIVIDEND
                    TxChoice.INTEREST -> HomefolioStateHolder.ManualTxType.INTEREST
                    TxChoice.FEE -> HomefolioStateHolder.ManualTxType.FEE
                    TxChoice.BONUS, TxChoice.SPLIT ->
                        HomefolioStateHolder.ManualTxType.BUY
                }
                val amount = parseNonNegativeDecimal(amountText)
                val effectiveQuantity = if (isIncome) {
                    amount ?: BigDecimal.ZERO
                } else {
                    quantity ?: BigDecimal.ZERO
                }
                val startDate = parseOptionalDate(dateText)
                if (repeatMonths != null && repeatMonthsText.isNotBlank() &&
                    startDate != null && onConfirmRepeat != null
                ) {
                    onConfirmRepeat.invoke(
                        type, effectiveQuantity, amount, startDate, repeatMonths,
                    ) > 0
                } else {
                    onConfirm(type, effectiveQuantity, amount, startDate)
                }
            }
            if (!ok) {
                submitError = if (isCorporateAction) {
                    "That could not be saved. Check the ratio and date and try again."
                } else {
                    "That could not be saved. Check the quantity and try again."
                }
            }
        },
    ) {
        FormNote(
            note ?: if (isCorporateAction) {
                "Appended to your ledger on this phone. Quantity is " +
                    "adjusted from the effective date; total cost stays " +
                    "the same, so average cost changes instead."
            } else {
                "Appended to your ledger on this phone. " +
                    "Unknown amount or date stays unknown (—)."
            },
        )
        Text(
            text = holdingName,
            color = HfColors.Ivory,
            style = HfTextStyles.SectionTitle,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        ChoiceChips(
            label = "Transaction type",
            options = buildList {
                add(TxChoice.BUY to "Buy")
                add(TxChoice.SELL to "Sell")
                add(TxChoice.OPENING_LOT to "Opening lot")
                if (allowCorporateAction) {
                    add(TxChoice.DIVIDEND to "Dividend")
                    add(TxChoice.INTEREST to "Interest")
                    add(TxChoice.FEE to "Fee")
                    add(TxChoice.BONUS to "Bonus")
                    add(TxChoice.SPLIT to "Split")
                }
            },
            selected = choice,
            onSelect = { choice = it; submitError = null },
        )
        if (isCorporateAction) {
            FormField(
                value = purposeText,
                onValueChange = { text ->
                    purposeText = text
                    // Strict announcement parse: only an unambiguous
                    // ratio fills the fields; anything else is a notice.
                    val parsed = CorporateActions.parsePurpose(text)
                    val parsedRatio = if (
                        corporateKind == CorporateActionKind.BONUS
                    ) {
                        parsed.bonusRatio
                    } else {
                        parsed.splitRatio
                    }
                    if (parsedRatio != null) {
                        numeratorText = parsedRatio.first.toString()
                        denominatorText = parsedRatio.second.toString()
                    }
                },
                label = "Paste announcement purpose (optional)",
                supportingText = "For example BONUS 1:1, or face value " +
                    "split from Rs 10 to Re 1. Only a strict ratio fills " +
                    "the fields below.",
                placeholder = "BONUS 1:1",
            )
            Text(
                text = if (corporateKind == CorporateActionKind.BONUS) {
                    "Bonus ratio — free shares for every share held. " +
                        "1:1 doubles your quantity, 1:2 adds half as many again."
                } else {
                    "Split ratio — shares after for every share before. " +
                        "2:1 doubles your quantity; a reverse split is " +
                        "entered as 1:10."
                },
                color = HfColors.Secondary,
                style = HfTextStyles.BodySmall,
            )
            Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Sm)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(HfSpace.Md),
                ) {
                    Text(
                        text = if (corporateKind == CorporateActionKind.BONUS) {
                            "Free shares"
                        } else {
                            "Shares after"
                        },
                        modifier = Modifier.weight(1f),
                        color = HfColors.Ivory,
                        style = HfTextStyles.Label,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.width(HfSpace.Lg))
                    Text(
                        text = if (corporateKind == CorporateActionKind.BONUS) {
                            "For every held"
                        } else {
                            "For every before"
                        },
                        modifier = Modifier.weight(1f),
                        color = HfColors.Ivory,
                        style = HfTextStyles.Label,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(HfSpace.Md),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FormField(
                        value = numeratorText,
                        onValueChange = {
                            numeratorText = it.filter { c -> c.isDigit() }
                        },
                        label = if (corporateKind == CorporateActionKind.BONUS) {
                            "Free shares"
                        } else {
                            "Shares after"
                        },
                        modifier = Modifier.weight(1f),
                        keyboardType = KeyboardType.Number,
                        placeholder = if (corporateKind == CorporateActionKind.BONUS) {
                            "1"
                        } else {
                            "2"
                        },
                        showLabel = false,
                    )
                    Box(
                        modifier = Modifier.width(HfSpace.Lg),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = ":",
                            color = HfColors.MutedSlate,
                            style = HfTextStyles.SectionTitle.copy(
                                fontFamily = HfType.Body,
                            ),
                        )
                    }
                    FormField(
                        value = denominatorText,
                        onValueChange = {
                            denominatorText = it.filter { c -> c.isDigit() }
                        },
                        label = if (corporateKind == CorporateActionKind.BONUS) {
                            "For every held"
                        } else {
                            "For every before"
                        },
                        modifier = Modifier.weight(1f),
                        keyboardType = KeyboardType.Number,
                        placeholder = "1",
                        showLabel = false,
                    )
                }
            }
            FormField(
                value = dateText,
                onValueChange = { dateText = it },
                label = "Effective date",
                supportingText = "The ex-date from the announcement, as yyyy-MM-dd",
                placeholder = "yyyy-MM-dd",
            )
            // Preview and validation in words, never colour alone. The
            // preview uses the quantity held now; the ledger applies the
            // ratio to the lots open on the effective date.
            val preview = ratio?.let { confirmed ->
                val held = heldQuantity.stripTrailingZeros().toPlainString()
                val after = confirmed.resultingQuantity(heldQuantity)
                    .stripTrailingZeros().toPlainString()
                val fraction = CorporateActions.fractionPreview(
                    heldQuantity = heldQuantity,
                    numerator = confirmed.numerator,
                    denominator = confirmed.denominator,
                    isBonus = corporateKind == CorporateActionKind.BONUS,
                )
                val unusual = CorporateActions.unusualWarning(
                    confirmed.numerator,
                    confirmed.denominator,
                    corporateKind == CorporateActionKind.BONUS,
                )
                buildString {
                    append(
                        "Held now: $held → $after after this " +
                            (if (corporateKind == CorporateActionKind.BONUS) {
                                "bonus"
                            } else {
                                "split"
                            }) +
                            ". Total cost is unchanged.",
                    )
                    fraction.note?.let { append(" $it") }
                    unusual?.let { append(" $it") }
                }
            }
            // A fresh form is calm: the reason appears once the ratio
            // is being entered, not before anything is typed.
            val shownError = corporateError?.takeIf {
                numeratorText.isNotBlank() || denominatorText.isNotBlank() ||
                    heldQuantity.signum() <= 0
            }
            if (preview != null || shownError != null) Text(
                text = preview ?: shownError.orEmpty(),
                modifier = Modifier.semantics {
                    liveRegion = LiveRegionMode.Polite
                },
                color = if (preview != null) HfColors.Secondary else HfColors.LossRose,
                style = HfTextStyles.BodySmall,
            )
        } else {
            if (!isIncome) {
                FormField(
                    value = quantityText,
                    onValueChange = { quantityText = it },
                    label = "Quantity / units",
                    keyboardType = KeyboardType.Decimal,
                    supportingText = "Currently held: " +
                        heldQuantity.stripTrailingZeros().toPlainString(),
                    errorText = when {
                        quantityText.isBlank() -> "Quantity is required"
                        quantity == null -> "Enter a quantity above zero"
                        sellTooMuch ->
                            "You hold less than that — a sale cannot exceed holdings"
                        else -> null
                    },
                )
            }
            FormField(
                value = amountText,
                onValueChange = { amountText = it },
                label = when (choice) {
                    TxChoice.SELL -> "Sale proceeds ₹ (optional)"
                    TxChoice.DIVIDEND -> "Dividend amount ₹"
                    TxChoice.INTEREST -> "Interest amount ₹"
                    TxChoice.FEE -> "Fee / charge amount ₹"
                    else -> "Total cost ₹ (optional)"
                },
                keyboardType = KeyboardType.Decimal,
                supportingText = if (isIncome) {
                    "Recorded as income on this holding; quantity does not change"
                } else {
                    "Blank means unknown — never counted as ₹0"
                },
                errorText = when {
                    isIncome && amountText.isBlank() -> "Amount is required"
                    isIncome && incomeAmount == null -> "Enter a valid amount"
                    !isIncome && !isValidOptionalAmount(amountText) ->
                        "Enter a valid amount or leave blank"
                    else -> null
                },
            )
            FormField(
                value = dateText,
                onValueChange = { dateText = it },
                label = "Date (optional)",
                supportingText = "Blank means unknown date. Format yyyy-MM-dd",
                placeholder = "yyyy-MM-dd",
                errorText = if (!isValidOptionalDate(dateText)) {
                    "Enter the date as yyyy-MM-dd or leave blank"
                } else {
                    null
                },
            )
            if (onConfirmRepeat != null && choice != TxChoice.SELL) {
                FormField(
                    value = repeatMonthsText,
                    onValueChange = {
                        repeatMonthsText = it.filter { c -> c.isDigit() }
                    },
                    label = "Repeat every month (optional)",
                    keyboardType = KeyboardType.Number,
                    supportingText = "Number of monthly entries from the " +
                        "date above, for example 12 for a year of SIP, " +
                        "EPF or PPF contributions. Dates that already " +
                        "have an entry are skipped.",
                    placeholder = "1",
                    errorText = if (repeatMonthsText.isNotBlank() &&
                        !repeatValid
                    ) {
                        "Enter 2 to 120 months and a start date"
                    } else {
                        null
                    },
                )
            }
        }
        if (submitError != null) {
            Text(
                text = submitError!!,
                modifier = Modifier.semantics {
                    liveRegion = LiveRegionMode.Assertive
                },
                color = HfColors.LossRose,
                style = HfTextStyles.BodySmall,
            )
        }
    }
}

