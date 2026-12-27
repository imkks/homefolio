package com.homefolio.privacy

import com.homefolio.model.formatIndianAmount
import java.math.BigDecimal

/**
 * Display masking for sensitive identifiers and amounts. Pure functions;
 * the app decides when to reveal (e.g. after app-lock authentication).
 * PAN is never sent over the network or written to any log — masking here
 * is for shoulder-surfing / screenshots / recents thumbnails.
 */
object PanMask {
    private val PAN_REGEX = Regex("[A-Z]{5}[0-9]{4}[A-Z]")
    private val PAN_IN_TEXT = Regex("\\b[A-Z]{5}[0-9]{4}[A-Z]\\b")

    fun isValidPan(value: String): Boolean = PAN_REGEX.matches(value.trim().uppercase())

    /** "ABCDE1234F" -> "AB•••••••F" (first 2 + last 1 visible, length preserved). */
    fun mask(pan: String): String {
        val p = pan.trim().uppercase()
        require(isValidPan(p)) { "Not a PAN; refusing to mask arbitrary text as one" }
        return p.take(2) + "•".repeat(7) + p.takeLast(1)
    }

    /** Redact any PAN-shaped token inside free text (error messages, shares). */
    fun redactInText(text: String): String =
        PAN_IN_TEXT.replace(text.uppercasePreserving()) { mask(it.value) }

    // Redaction must catch lowercase PANs too, without shouting the whole text.
    private fun String.uppercasePreserving(): String = this
        .replace(Regex("\\b[a-zA-Z]{5}[0-9]{4}[a-zA-Z]\\b")) { it.value.uppercase() }
}

/** Folio / account / demat numbers: keep only the last [visibleTail] chars. */
object AccountMask {
    fun mask(value: String, visibleTail: Int = 4): String {
        val v = value.trim()
        require(visibleTail >= 0)
        if (v.length <= visibleTail) return "•".repeat(v.length)
        return "•".repeat(v.length - visibleTail) + v.takeLast(visibleTail)
    }
}

enum class AmountVisibility { SHOWN, MASKED }

object AmountMask {
    const val MASKED_TEXT = "₹ ••••"

    fun render(amount: BigDecimal, visibility: AmountVisibility): String =
        if (visibility == AmountVisibility.MASKED) MASKED_TEXT else "₹ " + formatIndian(amount)

    /**
     * Indian digit grouping (lakh/crore): 1234567.8 -> "12,34,567.80".
     * Always 2 decimals, HALF_UP — display rounding only; stored values
     * stay exact BigDecimal elsewhere. Grouping itself lives in
     * core:model ([formatIndianAmount]); this is the fixed-2-decimals
     * display form.
     */
    fun formatIndian(amount: BigDecimal): String =
        formatIndianAmount(amount, decimals = 2)
}
