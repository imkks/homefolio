package com.homefolio.app.feature.manual

import com.homefolio.model.PanMasking
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

/**
 * Pure validation/masking helpers for manual entry. Locked rules:
 * raw PAN and raw account/folio numbers are never stored — only masked
 * display strings leave this layer; unknown amount/date is null, never 0.
 */

/** True when blank (optional) or a valid PAN shape. Never logs the value. */
fun isValidOptionalPan(raw: String): Boolean =
    raw.isBlank() || PanMasking.mask(raw) != null

/** Masked PAN display for storage, or null when blank/invalid. */
fun maskedPanOrNull(raw: String): String? = PanMasking.mask(raw)

/**
 * Mask a folio/DP/account identifier for storage: keeps only the last
 * four characters, e.g. "1234567894821" -> "••••4821". Already-masked
 * input is kept as entered. Short input (last digits only, as users
 * often type) is treated as the display suffix.
 */
fun maskIdentifier(raw: String): String {
    val value = raw.trim().replace(" ", "").replace("-", "")
    if (value.any { it == '•' || it == '*' }) return value
    return if (value.length <= 4) "••••$value" else "••••" + value.takeLast(4)
}

/** Parse a positive decimal; null when blank or invalid. */
fun parsePositiveDecimal(raw: String): BigDecimal? =
    raw.trim().replace(",", "").takeIf { it.isNotEmpty() }
        ?.let { runCatching { BigDecimal(it) }.getOrNull() }
        ?.takeIf { it.signum() > 0 }

/** Parse a non-negative decimal; null when blank or invalid. */
fun parseNonNegativeDecimal(raw: String): BigDecimal? =
    raw.trim().replace(",", "").takeIf { it.isNotEmpty() }
        ?.let { runCatching { BigDecimal(it) }.getOrNull() }
        ?.takeIf { it.signum() >= 0 }

/** True when blank (unknown, allowed) or a valid non-negative amount. */
fun isValidOptionalAmount(raw: String): Boolean =
    raw.isBlank() || parseNonNegativeDecimal(raw) != null

/** Parse yyyy-MM-dd; null when blank (unknown date) or invalid. */
fun parseOptionalDate(raw: String): LocalDate? =
    raw.trim().takeIf { it.isNotEmpty() }
        ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

/** True when blank (unknown, allowed) or a valid yyyy-MM-dd date. */
fun isValidOptionalDate(raw: String): Boolean =
    raw.isBlank() || parseOptionalDate(raw) != null

// ------------------------------------------------------- corporate actions

/**
 * Manual bonus/split entry. Ratios are whole numbers exactly as companies
 * announce them, and the two kinds read differently — getting this
 * backwards would silently multiply quantities the wrong way:
 *  - Bonus 1:2 = 1 free share for every 2 held (quantity x1.5).
 *  - Split 2:1 = every 1 share becomes 2 (quantity x2); a reverse
 *    split / consolidation is entered as e.g. 1:10 (quantity x0.1).
 * Total cost never changes; only quantity (hence average cost) moves.
 */
enum class CorporateActionKind { BONUS, SPLIT }

data class CorporateActionRatio(
    val kind: CorporateActionKind,
    val numerator: Int,
    val denominator: Int,
) {
    /** Quantity multiplier, mirroring Bonus.factor / Split.factor in core:model. */
    val factor: BigDecimal
        get() {
            val ratio = BigDecimal(numerator)
                .divide(BigDecimal(denominator), 8, RoundingMode.HALF_UP)
            return if (kind == CorporateActionKind.BONUS) BigDecimal.ONE + ratio else ratio
        }

    /** Quantity after the action, for the form preview. */
    fun resultingQuantity(held: BigDecimal): BigDecimal =
        (held * factor).setScale(8, RoundingMode.HALF_UP).stripTrailingZeros()

    override fun toString(): String = "$numerator:$denominator"
}

/** Largest ratio part accepted; real announcements are far below this. */
const val MAX_RATIO_PART: Int = 10_000

/** Parse one ratio part; null when blank, non-integer, or out of range. */
fun parseRatioPart(raw: String): Int? =
    raw.trim().takeIf { it.isNotEmpty() }
        ?.let { runCatching { it.toInt() }.getOrNull() }
        ?.takeIf { it in 1..MAX_RATIO_PART }

/**
 * Validate a bonus/split entry. Returns the ratio, or null with the reason
 * in [corporateActionError]. The effective date is required: without it
 * the ledger cannot order the action against buys and sells around it.
 * [heldQuantity] is the quantity held now; an action on a closed (zero)
 * position has no lots to adjust and is refused here rather than
 * appended as an unapplied event.
 */
fun corporateActionRatioOrNull(
    kind: CorporateActionKind,
    numeratorText: String,
    denominatorText: String,
    dateText: String,
    heldQuantity: BigDecimal,
): CorporateActionRatio? {
    if (corporateActionError(kind, numeratorText, denominatorText, dateText, heldQuantity) != null) {
        return null
    }
    return CorporateActionRatio(
        kind = kind,
        numerator = parseRatioPart(numeratorText)!!,
        denominator = parseRatioPart(denominatorText)!!,
    )
}

/** Plain-words reason the entry is not valid yet, or null when it is. */
fun corporateActionError(
    kind: CorporateActionKind,
    numeratorText: String,
    denominatorText: String,
    dateText: String,
    heldQuantity: BigDecimal,
): String? {
    if (heldQuantity.signum() <= 0) {
        return "No units are held, so there is nothing for a bonus or split to adjust"
    }
    val numerator = parseRatioPart(numeratorText)
    val denominator = parseRatioPart(denominatorText)
    if (numeratorText.isNotBlank() && numerator == null) {
        return "Enter a whole number between 1 and $MAX_RATIO_PART"
    }
    if (denominatorText.isNotBlank() && denominator == null) {
        return "Enter a whole number between 1 and $MAX_RATIO_PART"
    }
    if (numerator == null || denominator == null) {
        return "Enter both parts of the ratio, for example " +
            if (kind == CorporateActionKind.BONUS) "1:1" else "2:1"
    }
    if (kind == CorporateActionKind.SPLIT && numerator == denominator) {
        return "A split cannot be 1:1 — that changes nothing. " +
            "For free shares, choose Bonus instead"
    }
    if (dateText.isBlank()) {
        return "Enter the effective (ex) date so this is ordered correctly " +
            "against buys and sells"
    }
    if (parseOptionalDate(dateText) == null) {
        return "Enter the date as yyyy-MM-dd"
    }
    return null
}
