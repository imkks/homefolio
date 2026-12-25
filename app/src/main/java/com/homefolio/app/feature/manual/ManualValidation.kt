package com.homefolio.app.feature.manual

import com.homefolio.model.PanMasking
import java.math.BigDecimal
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
