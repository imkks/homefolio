package com.homefolio.privacy

import java.math.BigDecimal
import java.math.RoundingMode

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

    /** Fully hidden form for lists where even partial PAN is too much. */
    fun maskFully(): String = "••••••••••"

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
     * stay exact BigDecimal elsewhere.
     */
    fun formatIndian(amount: BigDecimal): String {
        val scaled = amount.setScale(2, RoundingMode.HALF_UP)
        val sign = if (scaled.signum() < 0) "-" else ""
        val plain = scaled.abs().toPlainString()
        val intPart = plain.substringBefore('.')
        val fracPart = plain.substringAfter('.', "00")
        return sign + groupIndian(intPart) + "." + fracPart
    }

    private fun groupIndian(digits: String): String {
        if (digits.length <= 3) return digits
        val last3 = digits.takeLast(3)
        var rest = digits.dropLast(3)
        val groups = ArrayDeque<String>()
        while (rest.length > 2) {
            groups.addFirst(rest.takeLast(2))
            rest = rest.dropLast(2)
        }
        if (rest.isNotEmpty()) groups.addFirst(rest)
        return (groups + last3).joinToString(",")
    }
}
