package com.homefolio.app.feature.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.homefolio.app.data.mapper.LedgerTaxMapper
import com.homefolio.app.data.mapper.TaxClassSource
import com.homefolio.app.data.mapper.TaxInstrumentInfo
import com.homefolio.app.data.mapper.TaxOverride
import com.homefolio.app.data.mapper.TaxOverrideStore
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.HfType
import com.homefolio.app.ui.components.SecondaryButton
import com.homefolio.app.ui.components.SectionCard
import com.homefolio.app.ui.components.SectionTitle
import com.homefolio.app.ui.state.dateText
import com.homefolio.app.ui.state.moneyText
import com.homefolio.ledger.Lot
import com.homefolio.model.AssetClass
import com.homefolio.model.Instrument
import com.homefolio.tax.AssetClass as TaxAssetClass
import java.math.BigDecimal
import java.time.LocalDate
import kotlinx.coroutines.launch

/**
 * Tax facts for one holding: the class gains will be taxed under, the
 * 31-Jan-2018 grandfathering value, STT and SGB conditions — each with
 * where it came from, and an editor for the user's own answer, which
 * always wins. Unknown is shown as unknown, never as ₹0.
 */
@Composable
fun HoldingTaxSection(
    instrument: Instrument?,
    lots: List<Lot>,
    asOf: LocalDate,
    amountsHidden: Boolean,
) {
    if (instrument == null) return
    if (instrument.assetClass !in setOf(
            AssetClass.MUTUAL_FUND, AssetClass.EQUITY, AssetClass.SGB, AssetClass.OTHER,
        )
    ) {
        return
    }
    val context = LocalContext.current
    val store = remember(context) { TaxOverrideStore(context) }
    val overrides by store.overrides.collectAsState(initial = emptyMap())
    val override = overrides[TaxOverride.keyFor(instrument)]
    val earliestLot = lots.mapNotNull { it.acquiredDate }.minOrNull()
    val resolved = remember(instrument, override, asOf, earliestLot) {
        LedgerTaxMapper.resolve(
            TaxInstrumentInfo.from(instrument, override = override),
            saleDate = asOf,
            acquisitionDate = earliestLot,
        )
    }
    var editing by remember { mutableStateOf(false) }

    SectionTitle("Tax")
    SectionCard(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 4.dp)) {
        TaxFactRow(
            label = "Tax class",
            value = taxClassLabel(resolved.taxAssetClass),
            note = listOfNotNull(
                classSourceLabel(resolved.classSource),
                resolved.classNote,
            ).joinToString(" "),
        )
        if (instrument.assetClass == AssetClass.EQUITY ||
            instrument.assetClass == AssetClass.MUTUAL_FUND
        ) {
            Hairline()
            TaxFactRow(
                label = "Value on 31 Jan 2018",
                value = resolved.fmv31Jan2018PerUnit.moneyText(
                    hidden = amountsHidden, decimals = 2,
                ),
                note = when {
                    resolved.fmv31Jan2018PerUnit != null ->
                        "${resolved.fmvSource?.label}. Used only for lots bought " +
                            "before 1 Feb 2018 (grandfathering)."
                    instrument.assetClass == AssetClass.MUTUAL_FUND ->
                        "Unknown. A fund's NAV that day is not in the exchange table; " +
                            "enter it if you bought before 1 Feb 2018."
                    else ->
                        "Unknown. Enter it if you bought before 1 Feb 2018."
                },
            )
            Hairline()
            TaxFactRow(
                label = "STT",
                value = sttLabel(
                    instrument.assetClass,
                    resolved.sttPaidOnAcquisition,
                    resolved.sttPaidOnTransfer,
                    userSet = override?.sttPaidOnAcquisition != null ||
                        override?.sttPaidOnTransfer != null,
                ),
                note = "111A/112A rates need STT paid. Change this if you bought " +
                    "off-market, by gift, or in an IPO allotment.",
            )
        }
        if (instrument.assetClass == AssetClass.SGB) {
            Hairline()
            val tranche = resolved.sgbTranche
            TaxFactRow(
                label = "Maturity",
                value = tranche?.maturityDate.dateText(),
                note = if (tranche != null) {
                    "${tranche.symbol}, issued ${tranche.issueDate.dateText()}. " +
                        "Redemption at maturity is exempt only if you held it " +
                        "from the original issue."
                } else {
                    "Tranche not recognised from its ISIN or symbol, so the " +
                        "maturity exemption cannot be worked out automatically."
                },
            )
        }
    }
    SecondaryButton(
        text = "Edit tax details",
        onClick = { editing = true },
    )

    if (editing) {
        TaxDetailsDialog(
            instrument = instrument,
            current = override,
            onDismiss = { editing = false },
            // The dialog saves through the store; this section and the
            // Tax screen both observe it, so figures update everywhere.
            onSave = { editing = false },
        )
    }
}

@Composable
private fun TaxDetailsDialog(
    instrument: Instrument,
    current: TaxOverride?,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
) {
    val context = LocalContext.current
    val store = remember(context) { TaxOverrideStore(context) }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    var taxClass by remember { mutableStateOf(current?.taxAssetClass) }
    var fmvText by remember {
        mutableStateOf(current?.fmv31Jan2018PerUnit?.toPlainString() ?: "")
    }
    var sttAcq by remember { mutableStateOf(current?.sttPaidOnAcquisition) }
    var sttTransfer by remember { mutableStateOf(current?.sttPaidOnTransfer) }
    var sgbIssue by remember { mutableStateOf(current?.sgbHeldFromOriginalIssue) }
    var sgbMaturity by remember { mutableStateOf(current?.sgbRedeemedAtMaturity) }
    val fmv = fmvText.trim().replace(",", "")
        .takeIf { it.isNotEmpty() }
        ?.let { runCatching { BigDecimal(it) }.getOrNull() }
    val fmvInvalid = fmvText.isNotBlank() && (fmv == null || fmv.signum() <= 0)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = HfColors.Raised,
        shape = RoundedCornerShape(24.dp),
        title = {
            Text(
                text = "Tax details",
                modifier = Modifier.semantics { heading() },
                color = HfColors.Ivory,
                fontFamily = HfType.Display,
                fontWeight = FontWeight.SemiBold,
                fontSize = 20.sp,
                lineHeight = 24.sp,
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    text = "Your answers win over the automatic ones. " +
                        "Leave a field on Automatic if you are not sure.",
                    color = HfColors.Secondary,
                    fontFamily = HfType.Body,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                )
                if (instrument.assetClass == AssetClass.MUTUAL_FUND) {
                    ChoiceGroup(
                        title = "Fund tax class",
                        options = listOf(
                            null to "Automatic",
                            TaxAssetClass.EQUITY_MF to "Equity-oriented fund",
                            TaxAssetClass.DEBT_MF_SPECIFIED to "Specified fund (mostly debt)",
                            TaxAssetClass.MF_OTHER to "Other fund (hybrid, gold, overseas)",
                        ),
                        selected = taxClass,
                        onSelect = { taxClass = it },
                    )
                }
                if (instrument.assetClass == AssetClass.EQUITY ||
                    instrument.assetClass == AssetClass.MUTUAL_FUND
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Value per unit on 31 Jan 2018 (₹)",
                            color = HfColors.Ivory,
                            fontFamily = HfType.Body,
                            fontWeight = FontWeight.Medium,
                            fontSize = 14.sp,
                        )
                        OutlinedTextField(
                            value = fmvText,
                            onValueChange = { fmvText = it },
                            placeholder = {
                                Text(
                                    "Blank means automatic",
                                    color = HfColors.MutedSlate,
                                    fontFamily = HfType.Body,
                                    fontSize = 14.sp,
                                )
                            },
                            singleLine = true,
                            isError = fmvInvalid,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Decimal,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .semantics {
                                    contentDescription =
                                        "Value per unit on 31 January 2018 in rupees"
                                },
                            shape = RoundedCornerShape(HfShape.ControlRadius),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = HfColors.Background,
                                unfocusedContainerColor = HfColors.Background,
                                focusedBorderColor = HfColors.Champagne,
                                unfocusedBorderColor = HfColors.Hairline,
                                focusedTextColor = HfColors.Ivory,
                                unfocusedTextColor = HfColors.Ivory,
                                cursorColor = HfColors.Champagne,
                                errorBorderColor = HfColors.LossRose,
                            ),
                        )
                        if (fmvInvalid) {
                            Text(
                                text = "Enter a value above zero, or leave it blank.",
                                color = HfColors.LossRose,
                                fontFamily = HfType.Body,
                                fontSize = 12.sp,
                            )
                        }
                    }
                }
                if (instrument.assetClass == AssetClass.EQUITY) {
                    ChoiceGroup(
                        title = "STT paid when you bought",
                        options = flagOptions(),
                        selected = sttAcq,
                        onSelect = { sttAcq = it },
                    )
                }
                if (instrument.assetClass == AssetClass.EQUITY ||
                    instrument.assetClass == AssetClass.MUTUAL_FUND
                ) {
                    ChoiceGroup(
                        title = if (instrument.assetClass == AssetClass.EQUITY) {
                            "STT paid when you sell"
                        } else {
                            "STT paid when you redeem"
                        },
                        options = flagOptions(),
                        selected = sttTransfer,
                        onSelect = { sttTransfer = it },
                    )
                }
                if (instrument.assetClass == AssetClass.SGB) {
                    ChoiceGroup(
                        title = "Held from the original issue",
                        options = flagOptions(),
                        selected = sgbIssue,
                        onSelect = { sgbIssue = it },
                    )
                    ChoiceGroup(
                        title = "Redeemed at maturity",
                        options = flagOptions(),
                        selected = sgbMaturity,
                        onSelect = { sgbMaturity = it },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    val edited = TaxOverride(
                        key = TaxOverride.keyFor(instrument),
                        taxAssetClass = taxClass,
                        fmv31Jan2018PerUnit = fmv,
                        sttPaidOnAcquisition = sttAcq,
                        sttPaidOnTransfer = sttTransfer,
                        sgbHeldFromOriginalIssue = sgbIssue,
                        sgbRedeemedAtMaturity = sgbMaturity,
                    )
                    scope.launch { store.save(edited) }
                    onSave()
                },
                enabled = !fmvInvalid,
                modifier = Modifier.heightIn(min = HfShape.MinTouchTarget),
            ) {
                Text(
                    "Save",
                    color = if (fmvInvalid) HfColors.MutedSlate else HfColors.Champagne,
                    fontFamily = HfType.Body,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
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

private fun flagOptions(): List<Pair<Boolean?, String>> = listOf(
    null to "Automatic",
    true to "Yes",
    false to "No",
)

@Composable
private fun <T> ChoiceGroup(
    title: String,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = title,
            color = HfColors.Ivory,
            fontFamily = HfType.Body,
            fontWeight = FontWeight.Medium,
            fontSize = 14.sp,
        )
        options.forEach { (value, label) ->
            val isSelected = value == selected
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = HfShape.MinTouchTarget)
                    .clip(RoundedCornerShape(HfShape.ControlRadius))
                    .clickable(role = Role.RadioButton) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSelect(value)
                    }
                    .semantics {
                        this.selected = isSelected
                        contentDescription = "$title: $label"
                    }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .border(
                            1.dp,
                            if (isSelected) HfColors.Champagne else HfColors.Hairline,
                            CircleShape,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isSelected) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(HfColors.Champagne),
                        )
                    }
                }
                Text(
                    text = label,
                    color = if (isSelected) HfColors.Ivory else HfColors.Secondary,
                    fontFamily = HfType.Body,
                    fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                )
            }
        }
    }
}

@Composable
private fun TaxFactRow(label: String, value: String, note: String?) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = listOfNotNull(label, value, note).joinToString(". ")
            },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                color = HfColors.Secondary,
                fontFamily = HfType.Body,
                fontSize = 14.sp,
            )
            Spacer(Modifier.size(16.dp))
            Text(
                text = value,
                color = HfColors.Ivory,
                fontFamily = HfType.Body,
                fontWeight = FontWeight.Medium,
                fontSize = 14.sp,
            )
        }
        if (!note.isNullOrBlank()) {
            Text(
                text = note,
                color = HfColors.MutedSlate,
                fontFamily = HfType.Body,
                fontSize = 12.sp,
                lineHeight = 16.sp,
            )
        }
    }
}

private fun taxClassLabel(taxClass: TaxAssetClass?): String = when (taxClass) {
    TaxAssetClass.EQUITY_MF -> "Equity-oriented fund"
    TaxAssetClass.DEBT_MF_SPECIFIED -> "Specified fund (mostly debt)"
    TaxAssetClass.MF_OTHER -> "Other fund"
    TaxAssetClass.LISTED_EQUITY -> "Listed equity"
    TaxAssetClass.SOVEREIGN_GOLD_BOND -> "Sovereign Gold Bond"
    TaxAssetClass.BUSINESS_TRUST_LISTED -> "Listed business trust"
    TaxAssetClass.LISTED_BOND_DEBENTURE -> "Listed bond"
    TaxAssetClass.LISTED_OTHER_SECURITY -> "Listed security"
    TaxAssetClass.UNLISTED_SHARE -> "Unlisted share"
    TaxAssetClass.GOLD_PHYSICAL -> "Gold"
    TaxAssetClass.IMMOVABLE_PROPERTY -> "Property"
    TaxAssetClass.OTHER_CAPITAL_ASSET -> "Other capital asset"
    null -> "—"
}

private fun classSourceLabel(source: TaxClassSource?): String? = when (source) {
    TaxClassSource.USER -> "Set by you."
    TaxClassSource.AMFI_CATEGORY -> "From its AMFI category."
    TaxClassSource.NAME_HEURISTIC -> "Worked out from the scheme name — not verified."
    TaxClassSource.CONSERVATIVE_GUESS -> "Not verified."
    TaxClassSource.INSTRUMENT_TYPE -> null
    null -> null
}

private fun sttLabel(
    assetClass: AssetClass,
    onAcquisition: Boolean?,
    onTransfer: Boolean?,
    userSet: Boolean,
): String {
    fun word(value: Boolean?): String = when (value) {
        true -> "paid"
        false -> "not paid"
        null -> "unknown"
    }
    val base = if (assetClass == AssetClass.EQUITY) {
        "Buy ${word(onAcquisition)} · sell ${word(onTransfer)}"
    } else {
        "On redemption: ${word(onTransfer)}"
    }
    return if (userSet) base else "$base (assumed)"
}
