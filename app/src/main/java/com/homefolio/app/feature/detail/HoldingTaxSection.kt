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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.homefolio.app.data.mapper.LedgerTaxMapper
import com.homefolio.app.data.mapper.TaxClassSource
import com.homefolio.app.data.mapper.TaxInstrumentInfo
import com.homefolio.app.data.mapper.TaxOverride
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfDialog
import com.homefolio.app.ui.components.HfSpace
import com.homefolio.app.ui.components.HfTextStyles
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.KeyValueRow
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

/**
 * Tax facts for one holding: the class gains will be taxed under, the
 * 31-Jan-2018 grandfathering value, STT and SGB conditions — each with
 * where it came from, and an editor for the user's own answer, which
 * always wins. Unknown is shown as unknown, never as ₹0.
 */
@Composable
fun HoldingTaxSection(
    instrument: Instrument?,
    /** AMFI category heading captured on price refresh; null = unknown. */
    amfiCategory: String? = null,
    lots: List<Lot>,
    asOf: LocalDate,
    amountsHidden: Boolean,
    taxOverrides: Map<String, TaxOverride>,
    onSaveOverride: (TaxOverride) -> Unit,
) {
    if (instrument == null) return
    if (instrument.assetClass !in setOf(
            AssetClass.MUTUAL_FUND, AssetClass.EQUITY, AssetClass.SGB, AssetClass.OTHER,
        )
    ) {
        return
    }
    val override = taxOverrides[TaxOverride.keyFor(instrument)]
    val earliestLot = lots.mapNotNull { it.acquiredDate }.minOrNull()
    val resolved = remember(instrument, override, asOf, earliestLot, amfiCategory) {
        LedgerTaxMapper.resolve(
            TaxInstrumentInfo.from(
                instrument,
                amfiCategory = amfiCategory,
                override = override,
            ),
            saleDate = asOf,
            acquisitionDate = earliestLot,
        )
    }
    var editing by remember { mutableStateOf(false) }

    // One section group in the Detail scroll: title -> card 12,
    // card -> action 12, SectionGap around the group.
    Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Md)) {
        SectionTitle("Tax")
        SectionCard(
            contentPadding = PaddingValues(horizontal = HfSpace.Xl, vertical = HfSpace.Xs),
        ) {
            // KeyValueRow is the ledger row; the provenance note sits
            // under it at the same left edge, merged for screen readers.
            val classNote = listOfNotNull(
                classSourceLabel(resolved.classSource),
                resolved.classNote,
            ).joinToString(" ")
            // Stacked, not a ledger row: "Specified fund (mostly debt)"
            // in the figure column wrapped right-aligned over 2-3 lines
            // and crushed the label at 320dp / font_scale 1.3.
            StackedFact(
                label = "Tax class",
                value = taxClassLabel(resolved.taxAssetClass),
                note = classNote.ifBlank { null },
            )
            if (instrument.assetClass == AssetClass.EQUITY ||
                instrument.assetClass == AssetClass.MUTUAL_FUND
            ) {
                Hairline()
                val fmvNote = when {
                    resolved.fmv31Jan2018PerUnit != null ->
                        "${resolved.fmvSource?.label}. Used only for lots bought " +
                            "before 1 Feb 2018 (grandfathering)."
                    instrument.assetClass == AssetClass.MUTUAL_FUND ->
                        "Unknown. A fund's NAV that day is not in the exchange table; " +
                            "enter it if you bought before 1 Feb 2018."
                    else ->
                        "Unknown. Enter it if you bought before 1 Feb 2018."
                }
                Column(
                    modifier = Modifier.semantics(mergeDescendants = true) {
                        contentDescription = "Value on 31 Jan 2018. " +
                            resolved.fmv31Jan2018PerUnit.moneyText(
                                hidden = amountsHidden, decimals = 2,
                            ) + ". " + fmvNote
                    },
                ) {
                    KeyValueRow(
                        label = "Value on 31 Jan 2018",
                        value = resolved.fmv31Jan2018PerUnit.moneyText(
                            hidden = amountsHidden, decimals = 2,
                        ),
                    )
                    Text(
                        text = fmvNote,
                        modifier = Modifier.padding(bottom = HfSpace.Md),
                        style = HfTextStyles.Caption.copy(color = HfColors.MutedSlate),
                    )
                }
                Hairline()
                val sttValue = sttLabel(
                    instrument.assetClass,
                    resolved.sttPaidOnAcquisition,
                    resolved.sttPaidOnTransfer,
                    userSet = override?.sttPaidOnAcquisition != null ||
                        override?.sttPaidOnTransfer != null,
                )
                val sttNote = "111A/112A rates need STT paid. Change this if you bought " +
                    "off-market, by gift, or in an IPO allotment."
                // Stacked for the same reason: "Buy paid · sell not
                // paid (assumed)" is a sentence, not a figure.
                StackedFact(label = "STT", value = sttValue, note = sttNote)
            }
            if (instrument.assetClass == AssetClass.SGB) {
                Hairline()
                val tranche = resolved.sgbTranche
                val maturityNote = if (tranche != null) {
                    "${tranche.symbol}, issued ${tranche.issueDate.dateText()}. " +
                        "From 1 Apr 2026 redemption is exempt only if you held it " +
                        "from the original issue to maturity; before that only " +
                        "the 2015-I series is confirmed exempt."
                } else {
                    "Tranche not recognised from its ISIN or symbol, so the " +
                        "maturity exemption cannot be worked out automatically."
                }
                Column(
                    modifier = Modifier.semantics(mergeDescendants = true) {
                        contentDescription = "Maturity. " +
                            tranche?.maturityDate.dateText() + ". " + maturityNote
                    },
                ) {
                    KeyValueRow(
                        label = "Maturity",
                        value = tranche?.maturityDate.dateText(),
                    )
                    Text(
                        text = maturityNote,
                        modifier = Modifier.padding(bottom = HfSpace.Md),
                        style = HfTextStyles.Caption.copy(color = HfColors.MutedSlate),
                    )
                }
            }
        }
        SecondaryButton(
            text = "Edit tax details",
            onClick = { editing = true },
        )
    }

    if (editing) {
        TaxDetailsDialog(
            instrument = instrument,
            current = override,
            onDismiss = { editing = false },
            onSave = { edited ->
                onSaveOverride(edited)
                editing = false
            },
        )
    }
}

/**
 * A fact whose value is words, not a figure: label, value and note
 * stacked on the one left edge at full card width, so the value wraps
 * at spaces instead of being squeezed into the right figure column.
 * Same 12dp vertical pitch as KeyValueRow.
 */
@Composable
private fun StackedFact(label: String, value: String, note: String?) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = HfSpace.Md)
            .semantics(mergeDescendants = true) {
                contentDescription = listOfNotNull(label, value, note)
                    .filter { it.isNotBlank() }
                    .joinToString(". ")
            },
    ) {
        Text(
            text = label,
            style = HfTextStyles.Body.copy(color = HfColors.Secondary),
        )
        Spacer(Modifier.height(HfSpace.Xs))
        Text(
            text = value,
            style = HfTextStyles.CardTitle.copy(color = HfColors.Ivory),
        )
        if (!note.isNullOrBlank()) {
            Spacer(Modifier.height(HfSpace.Xs))
            Text(
                text = note,
                style = HfTextStyles.Caption.copy(color = HfColors.MutedSlate),
            )
        }
    }
}

@Composable
private fun TaxDetailsDialog(
    instrument: Instrument,
    current: TaxOverride?,
    onDismiss: () -> Unit,
    onSave: (TaxOverride) -> Unit,
) {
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

    HfDialog(
        onDismissRequest = onDismiss,
        title = "Tax details",
        confirmText = "Save",
        onConfirm = {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onSave(
                TaxOverride(
                    key = TaxOverride.keyFor(instrument),
                    taxAssetClass = taxClass,
                    fmv31Jan2018PerUnit = fmv,
                    sttPaidOnAcquisition = sttAcq,
                    sttPaidOnTransfer = sttTransfer,
                    sgbHeldFromOriginalIssue = sgbIssue,
                    sgbRedeemedAtMaturity = sgbMaturity,
                ),
            )
        },
        confirmEnabled = !fmvInvalid,
    ) {
        Column(
            modifier = Modifier
                .heightIn(max = 480.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(HfSpace.Lg),
        ) {
            Text(
                text = "Your answers win over the automatic ones. " +
                    "Leave a field on Automatic if you are not sure.",
                style = HfTextStyles.BodySmall.copy(color = HfColors.Secondary),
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
                instrument.assetClass == AssetClass.OTHER
            ) {
                // Demat holdings are not all equity shares: gold/silver
                // ETFs, REITs/InvITs, listed bonds and unlisted shares
                // are taxed differently and must be settable here.
                ChoiceGroup(
                    title = "Tax class",
                    options = listOf(
                        null to "Automatic",
                        TaxAssetClass.LISTED_EQUITY to "Listed equity share",
                        TaxAssetClass.LISTED_OTHER_SECURITY to
                            "Listed other security (gold/silver ETF)",
                        TaxAssetClass.BUSINESS_TRUST_LISTED to
                            "Listed business trust (REIT/InvIT)",
                        TaxAssetClass.LISTED_BOND_DEBENTURE to "Listed bond/debenture",
                        TaxAssetClass.UNLISTED_SHARE to "Unlisted share",
                        TaxAssetClass.OTHER_CAPITAL_ASSET to "Other capital asset",
                    ),
                    selected = taxClass,
                    onSelect = { taxClass = it },
                )
            }
            if (instrument.assetClass == AssetClass.EQUITY ||
                instrument.assetClass == AssetClass.MUTUAL_FUND
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Sm)) {
                    Text(
                        text = "Value per unit on 31 Jan 2018 (₹)",
                        style = HfTextStyles.Label.copy(color = HfColors.Ivory),
                    )
                    OutlinedTextField(
                        value = fmvText,
                        onValueChange = { fmvText = it },
                        placeholder = {
                            Text(
                                "Blank means automatic",
                                style = HfTextStyles.BodySmall.copy(color = HfColors.MutedSlate),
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
                            style = HfTextStyles.Caption.copy(color = HfColors.LossRose),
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
    }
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
    Column(verticalArrangement = Arrangement.spacedBy(HfSpace.Xs)) {
        Text(
            text = title,
            style = HfTextStyles.Label.copy(color = HfColors.Ivory),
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
                    .padding(horizontal = HfSpace.Md, vertical = HfSpace.Sm),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(HfSpace.Md),
            ) {
                Box(
                    modifier = Modifier
                        .size(HfShape.IconSize)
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
                                .size(HfSpace.Md)
                                .clip(CircleShape)
                                .background(HfColors.Champagne),
                        )
                    }
                }
                Text(
                    text = label,
                    // Weight so a long option wraps inside the row
                    // instead of squeezing the radio circle.
                    modifier = Modifier.weight(1f),
                    style = HfTextStyles.BodySmall.copy(
                        color = if (isSelected) HfColors.Ivory else HfColors.Secondary,
                        fontWeight = if (isSelected) {
                            FontWeight.Medium
                        } else {
                            FontWeight.Normal
                        },
                    ),
                )
            }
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
