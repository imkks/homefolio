package com.homefolio.app.ui.components

import com.homefolio.model.formatIndianAmount
import java.math.BigDecimal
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

/** +38.4% / −4.2% with one decimal. */
fun formatSignedPercent(percent: Double): String {
    val sign = when {
        percent > 0 -> "+"
        percent < 0 -> "−"
        else -> ""
    }
    return "$sign${"%.1f".format(abs(percent))}%"
}
