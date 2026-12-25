package com.homefolio.ingest

import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale

/** Value parsing shared by every format. Unknown/blank/garbage -> null. */

private val NULL_TOKENS = setOf("", "-", "--", "na", "n/a", "null", "nil", "none", ".")

/**
 * Parse a decimal tolerating Indian digit grouping (1,23,456.78), western
 * grouping, currency symbols (₹ / Rs. / INR), surrounding quotes, a leading
 * +/-, and accounting parentheses for negatives. Returns null when the cell
 * is blank, a null-token, or not a number. Never returns a guessed 0.
 */
fun parseDecimal(raw: String?): BigDecimal? {
    var value = raw?.trim()?.trim('"', '\'')?.trim() ?: return null
    if (value.lowercase() in NULL_TOKENS) return null
    var negative = false
    if (value.startsWith("(") && value.endsWith(")")) {
        negative = true
        value = value.substring(1, value.length - 1).trim()
    }
    value = value
        .replace("₹", "")
        .replace(Regex("""(?i)\bRs\.?"""), "")
        .replace(Regex("""(?i)\bINR\b"""), "")
        .replace(",", "")
        .replace(" ", "")
        .trim()
    if (value.lowercase() in NULL_TOKENS) return null
    val parsed = try {
        BigDecimal(value)
    } catch (e: NumberFormatException) {
        return null
    }
    return if (negative) parsed.negate() else parsed
}

/** Like [parseDecimal] but returns the magnitude (sign lives in TxType). */
fun parseMagnitude(raw: String?): BigDecimal? = parseDecimal(raw)?.abs()

// 'uuuu' (proleptic year), not 'yyyy' (year-of-era): ResolverStyle.STRICT
// rejects year-of-era without an era field, which would null every date.
private val DATE_FORMATS: List<DateTimeFormatter> = listOf(
    "uuuu-MM-dd",
    "uuuu/MM/dd",
    "dd-MM-uuuu",
    "dd/MM/uuuu",
    "dd.MM.uuuu",
    "dd-MMM-uuuu",
    "dd MMM uuuu",
    "MMM dd, uuuu",
).map {
    DateTimeFormatter.ofPattern(it, Locale.ENGLISH)
        .withResolverStyle(ResolverStyle.STRICT)
}

/**
 * Parse a date, ignoring any trailing time component.
 * Day-first for slash/dash numeric dates (Indian sources); ISO first.
 * Ambiguous US-style MM/dd/yyyy is intentionally not guessed.
 */
fun parseDate(raw: String?): LocalDate? {
    val value = raw?.trim()?.trim('"', '\'')?.trim() ?: return null
    if (value.lowercase() in NULL_TOKENS) return null
    // Strip time: "2024-04-01 09:15:00", "01-Apr-2024 10:00", ISO 'T' form.
    val datePart = value
        .substringBefore('T')
        .let { if (it.contains(' ') && it.count { c -> c == ' ' } >= 1 && it.last().isDigit() && ':' in it) it.substringBeforeLast(' ') else it }
        .trim()
        // Two-digit years are read as 20xx (statements are recent documents).
        .replace(Regex("""^(\d{1,2}[-/ ](?:\d{1,2}|[A-Za-z]{3,9})[-/ ])(\d{2})$"""), "$120$2")
    for (formatter in DATE_FORMATS) {
        try {
            return LocalDate.parse(datePart, formatter)
        } catch (e: RuntimeException) {
            // try next format
        }
    }
    // Full value may be "01 Apr 2024" (already covered) or carry a time we
    // did not strip; last resort: first three whitespace tokens.
    val tokens = value.split(Regex("""\s+"""))
    if (tokens.size > 3) {
        return parseDate(tokens.take(3).joinToString(" "))
    }
    return null
}

/** Normalise a header for tolerant matching: "Trade Date" -> "tradedate". */
fun normalizeHeader(raw: String): String =
    raw.lowercase().replace(Regex("""[^a-z0-9]"""), "")

/**
 * Tolerant header mapping. [aliases] maps a canonical field name to the
 * header spellings that may carry it; matching is on [normalizeHeader], so
 * case, spaces, underscores and punctuation do not matter.
 */
class HeaderMap(headers: List<String>, aliases: Map<String, List<String>>) {
    private val indexByCanonical: Map<String, Int>

    init {
        val normalized = headers.map(::normalizeHeader)
        val found = mutableMapOf<String, Int>()
        for ((canonical, spellings) in aliases) {
            val wanted = spellings.map(::normalizeHeader).toSet()
            val index = normalized.indexOfFirst { it in wanted }
            if (index >= 0) found[canonical] = index
        }
        indexByCanonical = found
    }

    fun has(canonical: String): Boolean = canonical in indexByCanonical

    fun value(row: List<String>, canonical: String): String? {
        val index = indexByCanonical[canonical] ?: return null
        return row.getOrNull(index)?.trim()?.ifEmpty { null }
    }

    /** Canonical fields that were found, for format detection scoring. */
    val matchedFields: Set<String> get() = indexByCanonical.keys
}

/**
 * Map free-text transaction wording to [TxType]; null when unknown.
 *
 * IDCW (Income Distribution cum Capital Withdrawal, the post-2021 name for
 * MF "dividend") needs care:
 *  - IDCW/dividend *payout* is cash income -> [TxType.DIVIDEND], no units.
 *  - IDCW/dividend *reinvestment* credits units bought at NAV with the
 *    payout as consideration -> [TxType.PURCHASE] (rawType keeps the
 *    original wording, so review/tax code can still tell it apart).
 *  - TDS deducted on an IDCW/dividend is a separate charge row, checked
 *    before the IDCW/dividend rules so "TDS on IDCW" is not income.
 * A bare "reversal" deliberately maps to null here: direction comes from
 * the signed quantity/amount in the broker parsers, not from the word.
 */
fun mapTxType(raw: String?): TxType? {
    val value = raw?.trim()?.lowercase()?.replace(Regex("""[\s_\-/]+"""), " ") ?: return null
    if (value.isEmpty()) return null
    val isIncomeDistribution = value.contains("idcw") || value.contains("dividend") ||
        value.contains("income distribution")
    return when {
        value in setOf("buy", "b", "bought", "purchase of shares") -> TxType.BUY
        value in setOf("sell", "s", "sold", "sale") -> TxType.SELL
        value.contains("switch in") || value.contains("switchin") -> TxType.SWITCH_IN
        value.contains("switch out") || value.contains("switchout") -> TxType.SWITCH_OUT
        value.contains("transfer in") || value.contains("demat credit") || value == "credit" -> TxType.TRANSFER_IN
        value.contains("transfer out") || value.contains("demat debit") || value == "debit" -> TxType.TRANSFER_OUT
        value.contains("tds") -> TxType.CHARGE
        isIncomeDistribution && (value.contains("reinvest") || value.contains("re investment")) ->
            TxType.PURCHASE
        isIncomeDistribution -> TxType.DIVIDEND
        value.contains("interest") -> TxType.INTEREST
        value.contains("charge") || value.contains("fee") || value.contains("stamp duty") ||
            value.contains("exit load") -> TxType.CHARGE
        value.contains("bonus") || value.contains("split") || value.contains("rights") ||
            value.contains("sub division") || value.contains("consolidation") ||
            value.contains("corporate action") -> TxType.CORPORATE_ACTION
        value.contains("redemption") || value.contains("redeem") || value.contains("swp") ||
            value.contains("systematic withdrawal") || value.contains("stp out") -> TxType.REDEMPTION
        value.contains("purchase") || value.contains("sip") || value.contains("stp in") ||
            value.contains("systematic investment") ||
            value.contains("subscription") || value.contains("allotment") -> TxType.PURCHASE
        else -> null
    }
}
