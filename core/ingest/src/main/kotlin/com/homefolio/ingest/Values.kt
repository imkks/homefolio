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
    "dd-MMMM-uuuu",
    "dd MMMM uuuu",
    "MMMM dd, uuuu",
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
            // Alias order is priority order: "Amount" must win over an
            // earlier "Value" column, "trade_date" over an earlier "date".
            // (Sheet order previously decided, silently reading the wrong
            // column when an export carried both spellings.)
            val index = spellings.firstNotNullOfOrNull { spelling ->
                normalized.indexOf(normalizeHeader(spelling)).takeIf { it >= 0 }
            }
            if (index != null) found[canonical] = index
        }
        indexByCanonical = found
    }

    fun has(canonical: String): Boolean = canonical in indexByCanonical

    fun value(row: List<String>, canonical: String): String? {
        val index = indexByCanonical[canonical] ?: return null
        return row.getOrNull(index)?.trim()?.ifEmpty { null }
    }
}

/**
 * Map free-text transaction wording to [TxType]; null when unknown.
 *
 * Ordering follows the narration shapes real CAS/broker statements use
 * (cross-checked against the Chavanni MFCentral classifier):
 *  - The trade verb beats the scheme option: "Redemption - IDCW Option"
 *    is a redemption and "Purchase - SIP - IDCW" a purchase, not dividend
 *    income. IDCW/dividend only decides when no trade verb is present.
 *  - IDCW/dividend *reinvestment* credits units -> [TxType.PURCHASE],
 *    including "IDCW Reinvestment (Net of TDS)"; a bare TDS row
 *    ("TDS on IDCW") is a [TxType.CHARGE].
 *  - Tax words inside a trade narration ("Purchase (Incl. Stamp Duty)",
 *    "Redemption (Less STT)") do not turn the trade into a charge; a
 *    standalone stamp-duty/STT/exit-load row is a charge.
 *  - Scheme mergers/amalgamations are transfers, not taxable
 *    switch-outs or fresh purchases; transmission/gift likewise.
 *  - Administrative rows (SIP cancelled, nominee/KYC/mandate updates)
 *    map to null so they surface in review instead of importing as a
 *    purchase. A bare "reversal" also maps to null: direction comes
 *    from the signed quantity/amount in the parsers, not the word.
 */
fun mapTxType(raw: String?): TxType? {
    val value = raw?.trim()?.lowercase()?.replace(Regex("""[\s_\-/()]+"""), " ")
        ?.replace(Regex("""\s+"""), " ")?.trim() ?: return null
    if (value.isEmpty()) return null
    val isIncomeDistribution = value.contains("idcw") || value.contains("dividend") ||
        value.contains("income distribution")
    val hasOutWord = Regex("""\bout\b""").containsMatchIn(value)
    val administrative = listOf(
        "sip cancelled", "sip canceled", "sipcancelled", "nominee", "kyc",
        "mandate", "address updated", "change of address", "pledge",
        "unpledge", "earmark",
    ).any { it in value }
    if (administrative && !isIncomeDistribution) return null
    return when {
        value in setOf("buy", "b", "bought", "purchase of shares") ||
            value.startsWith("buy ") -> TxType.BUY
        value in setOf("sell", "s", "sold", "sale") ||
            value.startsWith("sell ") -> TxType.SELL
        // Merger legs are tax-exempt transfers in both directions, even
        // when narrated "Merger Switch Out" / "Switch In - Merger".
        value.contains("merger") || value.contains("amalgamation") ->
            if (hasOutWord || value.contains("switch out") || value.contains("redemption")) {
                TxType.TRANSFER_OUT
            } else {
                TxType.TRANSFER_IN
            }
        value.contains("switch in") || value.contains("switchin") ||
            value.contains("stp in") || value.contains("lateral shift in") -> TxType.SWITCH_IN
        value.contains("switch out") || value.contains("switchout") ||
            value.contains("stp out") || value.contains("lateral shift out") -> TxType.SWITCH_OUT
        value.contains("transmission") || Regex("""\bgift\b""").containsMatchIn(value) ->
            if (hasOutWord) TxType.TRANSFER_OUT else TxType.TRANSFER_IN
        value.contains("transfer in") || value.contains("demat credit") ||
            value.contains("off market credit") || value == "credit" -> TxType.TRANSFER_IN
        value.contains("transfer out") || value.contains("demat debit") ||
            value.contains("off market debit") || value == "debit" -> TxType.TRANSFER_OUT
        isIncomeDistribution && (value.contains("reinvest") || value.contains("re investment")) ->
            TxType.PURCHASE
        // Segregated-portfolio allotment is not a purchase at NAV; the
        // corporate-action path sends it to review, payouts redeem.
        value.contains("segregat") || value.contains("side pocket") ->
            if (value.contains("redemption") || value.contains("payout")) {
                TxType.REDEMPTION
            } else {
                TxType.CORPORATE_ACTION
            }
        value.contains("bonus") || value.contains("split") || value.contains("rights") ||
            value.contains("sub division") || value.contains("subdivision") ||
            value.contains("consolidation") ||
            value.contains("corporate action") -> TxType.CORPORATE_ACTION
        value.contains("redemption") || value.contains("redeem") ||
            Regex("""\bswp\b""").containsMatchIn(value) ||
            value.contains("systematic withdrawal") || value.contains("withdrawal") ||
            value.contains("repurchase") -> TxType.REDEMPTION
        value.contains("purchase") || Regex("""\bsip\b""").containsMatchIn(value) ||
            value.contains("systematic investment") ||
            value.contains("subscription") || value.contains("allotment") ||
            Regex("""\bnfo\b""").containsMatchIn(value) -> TxType.PURCHASE
        // Explicit payout is income even when narrated net of TDS.
        isIncomeDistribution && (value.contains("payout") || value.contains("paid")) ->
            TxType.DIVIDEND
        // Standalone tax/charge rows (trade verbs already handled above).
        Regex("""\btds\b""").containsMatchIn(value) ||
            value.contains("tax deducted") || value.contains("withholding tax") ||
            Regex("""\bstt\b""").containsMatchIn(value) ||
            value.contains("securities transaction tax") ||
            value.contains("stamp duty") || value.contains("exit load") ||
            value.contains("charge") || value.contains("fee") -> TxType.CHARGE
        isIncomeDistribution -> TxType.DIVIDEND
        value.contains("interest") -> TxType.INTEREST
        else -> null
    }
}
