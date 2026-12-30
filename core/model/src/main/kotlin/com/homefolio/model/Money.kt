package com.homefolio.model

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Money is always [BigDecimal] — never Double. Amounts are in rupees (major unit);
 * the smallest accounted unit is the paisa (scale 2). Intermediate unit prices and
 * quantities may carry more scale; only final money amounts are rounded to paisa.
 */
data class Money(val amount: BigDecimal, val currency: String = INR) : Comparable<Money> {
    init {
        require(currency.length == 3 && currency.all { it.isUpperCase() }) {
            "currency must be an ISO-4217 alpha code, was: $currency"
        }
    }

    operator fun plus(other: Money): Money {
        requireSameCurrency(other)
        return Money(amount + other.amount, currency)
    }

    operator fun minus(other: Money): Money {
        requireSameCurrency(other)
        return Money(amount - other.amount, currency)
    }

    /** Multiply by an exact decimal factor (e.g. quantity). Result is NOT paisa-rounded. */
    operator fun times(factor: BigDecimal): Money = Money(amount * factor, currency)

    override fun compareTo(other: Money): Int {
        requireSameCurrency(other)
        return amount.compareTo(other.amount)
    }

    val isNegative: Boolean get() = amount.signum() < 0

    /** Round to paisa (scale 2), HALF_UP — the Indian retail convention. */
    fun roundedToPaisa(): Money = Money(amount.roundToPaisa(), currency)

    /** Exact paisa count after HALF_UP rounding to scale 2. */
    fun toPaise(): Long = roundedToPaisa().amount.movePointRight(2).longValueExact()

    /** e.g. ₹1,23,456.78 / -₹1,234.00 . Indian (lakh/crore) grouping. */
    fun formatIndian(symbol: String = "₹", decimals: Int = 2): String =
        formatIndianAmount(amount, decimals, symbol)

    private fun requireSameCurrency(other: Money) {
        require(currency == other.currency) { "currency mismatch: $currency vs ${other.currency}" }
    }

    companion object {
        const val INR = "INR"
        val ZERO = Money(BigDecimal.ZERO)

        /** Parse from a string — deliberately no Double factory. */
        fun of(amount: String, currency: String = INR): Money = Money(BigDecimal(amount), currency)

        fun ofPaise(paise: Long, currency: String = INR): Money =
            Money(BigDecimal.valueOf(paise).movePointLeft(2), currency)
    }
}

/**
 * Chavanni `to_paisa` = `without_noise` then paisa HALF_UP:
 * quantise to 1e-12 first (HALF_UP), then to paisa. That is not a
 * float-artefact eraser below the half-paisa: 100.0049999999999
 * quantises to 100.005000000000 at scale 12, so it rounds to
 * 100.01, exactly as the oracle does.
 */
fun BigDecimal.roundToPaisa(): BigDecimal =
    setScale(12, RoundingMode.HALF_UP).setScale(2, RoundingMode.HALF_UP)

/**
 * Indian digit grouping: last three digits, then pairs.
 * 1234567.8 -> "12,34,567.80" (decimals = 2). Negative sign precedes the symbol.
 */
fun formatIndianAmount(amount: BigDecimal, decimals: Int = 2, symbol: String = ""): String {
    require(decimals >= 0) { "decimals must be >= 0" }
    // Oracle format_inr: without_noise(amount) before quantising to
    // the shown decimals, so 100.0049999999999 shows 100.01.
    val scaled = amount.setScale(12, RoundingMode.HALF_UP)
        .setScale(decimals, RoundingMode.HALF_UP)
    val negative = scaled.signum() < 0
    val plain = scaled.abs().toPlainString()
    val intPart = plain.substringBefore('.')
    val fracPart = if (decimals > 0) plain.substringAfter('.', "").padEnd(decimals, '0') else ""
    val grouped = groupIndian(intPart)
    return buildString {
        if (negative) append('-')
        append(symbol)
        append(grouped)
        if (decimals > 0) {
            append('.')
            append(fracPart)
        }
    }
}

private fun groupIndian(intPart: String): String {
    if (intPart.length <= 3) return intPart
    val lastThree = intPart.takeLast(3)
    var rest = intPart.dropLast(3)
    val groups = mutableListOf<String>()
    while (rest.length > 2) {
        groups.add(0, rest.takeLast(2))
        rest = rest.dropLast(2)
    }
    if (rest.isNotEmpty()) groups.add(0, rest)
    return (groups + lastThree).joinToString(",")
}

/**
 * Compact Indian format for large amounts: ₹1.25 Cr, ₹3.40 L, ₹12.5 K.
 * Below ₹1,000 falls back to full Indian grouping with no decimals.
 */
fun formatIndianCompact(amount: BigDecimal, symbol: String = "₹"): String {
    val abs = amount.abs()
    val (divisor, suffix) = when {
        abs >= BigDecimal("10000000") -> BigDecimal("10000000") to " Cr"
        abs >= BigDecimal("100000") -> BigDecimal("100000") to " L"
        abs >= BigDecimal("1000") -> BigDecimal("1000") to " K"
        else -> return formatIndianAmount(amount, decimals = 0, symbol = symbol)
    }
    val value = amount.divide(divisor, 2, RoundingMode.HALF_UP)
    val trimmed = value.stripTrailingZeros().toPlainString()
    val sign = if (trimmed.startsWith("-")) "-" else ""
    return "$sign$symbol${trimmed.removePrefix("-")}$suffix"
}
