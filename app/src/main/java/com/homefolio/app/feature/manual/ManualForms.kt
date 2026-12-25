package com.homefolio.app.feature.manual

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.homefolio.app.data.model.PortfolioData
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfShape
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
) {
    Column(modifier = modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            label = { Text(label, color = HfColors.Secondary) },
            singleLine = true,
            isError = errorText != null,
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .semantics {
                    contentDescription = label +
                        if (errorText != null) ". Error: $errorText" else ""
                },
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = HfColors.Background,
                unfocusedContainerColor = HfColors.Background,
                focusedBorderColor = HfColors.Champagne,
                unfocusedBorderColor = HfColors.Hairline,
                errorBorderColor = HfColors.LossRose,
                focusedTextColor = HfColors.Ivory,
                unfocusedTextColor = HfColors.Ivory,
                cursorColor = HfColors.Champagne,
            ),
        )
        val note = errorText ?: supportingText
        if (note != null) {
            Text(
                text = note,
                modifier = Modifier.padding(start = 4.dp, top = 6.dp),
                color = if (errorText != null) HfColors.LossRose else HfColors.MutedSlate,
                fontFamily = HfType.Body,
                fontSize = 13.sp,
                lineHeight = 18.sp,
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
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = label,
            color = HfColors.Secondary,
            fontFamily = HfType.Body,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            options.forEach { (value, text) ->
                val isSelected = value == selected
                val shape = RoundedCornerShape(50)
                Text(
                    text = text,
                    modifier = Modifier
                        .heightIn(min = HfShape.MinTouchTarget)
                        .clip(shape)
                        .background(if (isSelected) HfColors.Champagne else HfColors.Background)
                        .border(
                            width = 1.dp,
                            color = if (isSelected) HfColors.Champagne else HfColors.Hairline,
                            shape = shape,
                        )
                        .selectable(selected = isSelected, role = Role.RadioButton) {
                            onSelect(value)
                        }
                        .semantics { contentDescription = "$label: $text" }
                        .padding(horizontal = 16.dp, vertical = 13.dp),
                    color = if (isSelected) HfColors.OnChampagne else HfColors.Secondary,
                    fontFamily = HfType.Body,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                    fontSize = 14.sp,
                )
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
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = HfColors.Raised,
        title = {
            Text(
                text = title,
                color = HfColors.Ivory,
                fontFamily = HfType.Display,
                fontWeight = FontWeight.SemiBold,
                fontSize = 22.sp,
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) { content() }
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                enabled = confirmEnabled,
                modifier = Modifier.heightIn(min = HfShape.MinTouchTarget),
            ) {
                Text(
                    confirmText,
                    color = if (confirmEnabled) HfColors.Champagne else HfColors.MutedSlate,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = HfShape.MinTouchTarget),
            ) {
                Text("Cancel", color = HfColors.Secondary)
            }
        },
    )
}

@Composable
private fun FormNote(text: String) {
    Text(
        text = text,
        color = HfColors.Secondary,
        fontFamily = HfType.Body,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    )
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
        confirmText = "Save",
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
    presetPersonId: UUID? = null,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
) {
    var personId by remember {
        mutableStateOf(existing?.personId ?: presetPersonId ?: data.people.firstOrNull()?.id)
    }
    var type by remember { mutableStateOf(existing?.type ?: AccountType.MF_FOLIO) }
    var label by remember { mutableStateOf(existing?.label ?: "") }
    var institution by remember { mutableStateOf(existing?.institution ?: "") }
    var identifier by remember { mutableStateOf("") }
    val valid = personId != null && label.isNotBlank()

    FormDialog(
        title = if (existing == null) "Add account" else "Edit account",
        confirmText = "Save",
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
    AssetClass.EPF, AssetClass.PPF, AssetClass.NPS, AssetClass.FIXED_DEPOSIT,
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

    val isBalance = assetClass in balanceClasses
    val personAccounts = data.accounts.filter { it.personId == personId }
    val quantity = parsePositiveDecimal(quantityText)
    val balance = parseNonNegativeDecimal(balanceText)
    val valid = name.isNotBlank() &&
        (personId != null || newPersonName.isNotBlank() || data.people.isEmpty()) &&
        isValidOptionalAmount(costText) && isValidOptionalDate(dateText) &&
        isValidOptionalAmount(priceText) && isValidOptionalAmount(investedText) &&
        if (isBalance) {
            balance != null && parseOptionalDate(balanceDateText) != null
        } else {
            quantity != null
        }

    FormDialog(
        title = "Add holding",
        confirmText = "Add",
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
                    name = name,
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
                    name = name,
                    symbolOrSchemeCode = code.ifBlank { null },
                    quantity = quantity ?: BigDecimal.ZERO,
                    totalCost = parseNonNegativeDecimal(costText),
                    acquiredDate = parseOptionalDate(dateText),
                    currentPricePerUnit = parsePositiveDecimal(priceText),
                    priceAsOf = state.asOf,
                )
            }
            onSaved()
        },
    ) {
        FormNote(
            "Unknown stays unknown: leave cost or date blank and it shows " +
                "as —, never ₹0. No price is guessed.",
        )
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
        ChoiceChips(
            label = "Type",
            options = listOf(
                AssetClass.MUTUAL_FUND, AssetClass.EQUITY, AssetClass.SGB,
                AssetClass.EPF, AssetClass.PPF, AssetClass.NPS,
                AssetClass.FIXED_DEPOSIT, AssetClass.OTHER,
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
                else -> "Holding name"
            },
            errorText = if (name.isBlank()) "Name is required" else null,
        )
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
                label = "Balance as of (yyyy-MM-dd)",
                supportingText = "The date this balance is from",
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
                label = "Purchase date (optional, yyyy-MM-dd)",
                supportingText = "Blank means unknown date",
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
        }
    }
}

// ---------------------------------------------------------------- transaction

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
    confirmText: String = "Add",
    note: String? = null,
    onDismiss: () -> Unit,
    onConfirm: (
        type: HomefolioStateHolder.ManualTxType,
        quantity: BigDecimal,
        amount: BigDecimal?,
        date: LocalDate?,
    ) -> Boolean,
) {
    var type by remember { mutableStateOf(initialType) }
    var quantityText by remember { mutableStateOf(initialQuantity) }
    var amountText by remember { mutableStateOf(initialAmount) }
    var dateText by remember { mutableStateOf(initialDate) }
    var submitError by remember { mutableStateOf<String?>(null) }

    val quantity = parsePositiveDecimal(quantityText)
    val sellTooMuch = type == HomefolioStateHolder.ManualTxType.SELL &&
        quantity != null && quantity > heldQuantity
    val valid = quantity != null && !sellTooMuch &&
        isValidOptionalAmount(amountText) && isValidOptionalDate(dateText)

    FormDialog(
        title = title,
        confirmText = confirmText,
        confirmEnabled = valid,
        onDismiss = onDismiss,
        onConfirm = {
            val ok = onConfirm(
                type,
                quantity ?: BigDecimal.ZERO,
                parseNonNegativeDecimal(amountText),
                parseOptionalDate(dateText),
            )
            if (!ok) {
                submitError = "That could not be saved. Check the quantity and try again."
            }
        },
    ) {
        FormNote(
            note ?: "Appended to your ledger on this phone. " +
                "Unknown amount or date stays unknown (—).",
        )
        Text(
            text = holdingName,
            color = HfColors.Ivory,
            fontFamily = HfType.Body,
            fontWeight = FontWeight.SemiBold,
            fontSize = 16.sp,
        )
        ChoiceChips(
            label = "Transaction type",
            options = listOf(
                HomefolioStateHolder.ManualTxType.BUY to "Buy",
                HomefolioStateHolder.ManualTxType.SELL to "Sell",
                HomefolioStateHolder.ManualTxType.OPENING_LOT to "Opening lot",
            ),
            selected = type,
            onSelect = { type = it },
        )
        FormField(
            value = quantityText,
            onValueChange = { quantityText = it },
            label = "Quantity / units",
            keyboardType = KeyboardType.Decimal,
            supportingText = "Currently held: ${heldQuantity.stripTrailingZeros().toPlainString()}",
            errorText = when {
                quantityText.isBlank() -> "Quantity is required"
                quantity == null -> "Enter a quantity above zero"
                sellTooMuch -> "You hold less than that — a sale cannot exceed holdings"
                else -> null
            },
        )
        FormField(
            value = amountText,
            onValueChange = { amountText = it },
            label = when (type) {
                HomefolioStateHolder.ManualTxType.SELL -> "Sale proceeds ₹ (optional)"
                else -> "Total cost ₹ (optional)"
            },
            keyboardType = KeyboardType.Decimal,
            supportingText = "Blank means unknown — never counted as ₹0",
            errorText = if (!isValidOptionalAmount(amountText)) {
                "Enter a valid amount or leave blank"
            } else {
                null
            },
        )
        FormField(
            value = dateText,
            onValueChange = { dateText = it },
            label = "Date (optional, yyyy-MM-dd)",
            supportingText = "Blank means unknown date",
            errorText = if (!isValidOptionalDate(dateText)) {
                "Enter the date as yyyy-MM-dd or leave blank"
            } else {
                null
            },
        )
        if (submitError != null) {
            Text(
                text = submitError!!,
                color = HfColors.LossRose,
                fontFamily = HfType.Body,
                fontSize = 14.sp,
                lineHeight = 20.sp,
            )
        }
        Spacer(Modifier.height(2.dp))
        Row { }
    }
}
