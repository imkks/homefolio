package com.homefolio.app.ui.components

import kotlin.math.abs

/** Unknown values render as an em dash, never ₹0. */
const val UNKNOWN_VALUE = "—"

/** Masked amount, e.g. when amounts are hidden. */
const val MASKED_AMOUNT = "₹ •••••"

/**
 * Indian digit grouping: last three digits, then pairs.
 * 18426540 -> "1,84,26,540". Sign is handled by callers via [formatRupees]
 * or kept here for plain numbers.
 */
fun indianGrouping(value: Long): String {
    val negative = value < 0
    val digits = abs(value).toString()
    if (digits.length <= 3) return if (negative) "-$digits" else digits
    val lastThree = digits.takeLast(3)
    var rest = digits.dropLast(3)
    val parts = mutableListOf<String>()
    while (rest.length > 2) {
        parts.add(0, rest.takeLast(2))
        rest = rest.dropLast(2)
    }
    if (rest.isNotEmpty()) parts.add(0, rest)
    val grouped = (parts + lastThree).joinToString(",")
    return if (negative) "-$grouped" else grouped
}

/** ₹1,84,26,540 ; negative renders −₹48,210 (minus before the symbol). */
fun formatRupees(amount: Long?): String = when {
    amount == null -> UNKNOWN_VALUE
    amount < 0 -> "−₹${indianGrouping(-amount)}"
    else -> "₹${indianGrouping(amount)}"
}

/** Signed delta amount: +₹86,420 / −₹48,210. Zero is shown without a sign. */
fun formatSignedRupees(amount: Long): String = when {
    amount > 0 -> "+₹${indianGrouping(amount)}"
    amount < 0 -> "−₹${indianGrouping(-amount)}"
    else -> "₹0"
}

/** Rupees with paise, Indian grouping on the integer part: ₹6,887.42 */
fun formatRupeesDecimal(amount: Double?): String {
    if (amount == null) return UNKNOWN_VALUE
    val negative = amount < 0
    val absolute = abs(amount)
    val whole = absolute.toLong()
    val paise = Math.round((absolute - whole) * 100.0).toInt()
    val (wholeAdjusted, paiseAdjusted) =
        if (paise == 100) (whole + 1) to 0 else whole to paise
    val body = "₹${indianGrouping(wholeAdjusted)}.${paiseAdjusted.toString().padStart(2, '0')}"
    return if (negative) "−$body" else body
}

/** +38.4% / −4.2% with one decimal. */
fun formatSignedPercent(percent: Double): String {
    val sign = when {
        percent > 0 -> "+"
        percent < 0 -> "−"
        else -> ""
    }
    return "$sign${"%.1f".format(abs(percent))}%"
}

/** Masked PAN as shown in scope chips: ••••••4821 (mono in the UI). */
fun maskedPan(lastFour: String): String = "••••••$lastFour"
