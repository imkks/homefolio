package com.homefolio.app.ui.components

import com.homefolio.model.formatIndianAmount
import java.math.BigDecimal
import java.util.Locale
import kotlin.math.abs

/** Unknown values render as an em dash, never ₹0. */
const val UNKNOWN_VALUE = "—"

/** Masked amount, e.g. when amounts are hidden. */
const val MASKED_AMOUNT = "₹ •••••"

/**
 * Indian digit grouping: last three digits, then pairs.
 * 18426540 -> "1,84,26,540". Delegates to core/model's
 * [formatIndianAmount] so the grouping rule lives in exactly one place;
 * this wrapper only adapts the Long/sign conventions of the UI layer.
 */
fun indianGrouping(value: Long): String {
    val grouped = formatIndianAmount(
        BigDecimal.valueOf(value).abs(),
        decimals = 0,
        symbol = "",
    )
    return if (value < 0) "-$grouped" else grouped
}

/** Signed delta amount: +₹86,420 / −₹48,210. Zero is shown without a sign. */
fun formatSignedRupees(amount: Long): String = when {
    amount > 0 -> "+₹${indianGrouping(amount)}"
    amount < 0 -> "−₹${indianGrouping(amount).removePrefix("-")}"
    else -> "₹0"
}

/**
 * +38.4% / −4.2% with one decimal. Locale is pinned: the default-locale
 * format rendered "+38,4%" on comma-decimal locales, in a ledger whose
 * every other figure uses a decimal point. Absurd magnitudes (a tiny
 * cost basis against a crore value) are capped at ">+9,999.9%" so the
 * string stays a bounded width a figure column can hold, instead of
 * printing every digit of a Double and pushing the row apart.
 */
fun formatSignedPercent(percent: Double): String {
    if (!percent.isFinite()) return UNKNOWN_VALUE
    val sign = when {
        percent > 0 -> "+"
        percent < 0 -> "−"
        else -> ""
    }
    val magnitude = abs(percent)
    return if (magnitude > 9999.9) {
        ">$sign" + "9,999.9%"
    } else {
        "$sign${"%.1f".format(Locale.ENGLISH, magnitude)}%"
    }
}
