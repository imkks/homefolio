package com.homefolio.ingest

import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale

/** Value parsing shared by every format. Unknown/blank/garbage -> null. */

/**
 * Chavanni `check_event_decimal_bounds` (ledger/mutations.py:1161-1175)
 * for a derived number: at most 15 digits before the decimal point and
 * 8 decimal places, zero exempt. Computed from precision/scale, never
 * by formatting: a derived `1E+999999` must be refused, not expanded
 * into a million-digit string on its way to the check.
 */
internal fun derivedDecimalOutOfRange(value: BigDecimal): Boolean {
    if (value.signum() == 0) return false
    return value.precision() - value.scale() > 15 || value.scale() > 8
}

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
    // Sign markers never cancel: "(-5,000.00)" and "-(5,000.00)" are
    // accounting negatives printed twice, not positives. Peel every
    // leading parenthesis/minus layer; any one of them means negative.
    var negative = false
    while (true) {
        value = value.trim()
        when {
            value.length > 1 && value.startsWith("(") && value.endsWith(")") -> {
                negative = true
                value = value.substring(1, value.length - 1)
            }
            value.startsWith("-") -> {
                negative = true
                value = value.substring(1)
            }
            value.startsWith("+") -> value = value.substring(1)
            value.startsWith("₹") -> value = value.substring(1)
            Regex("""(?i)^(rs\.?|inr)\s*""").containsMatchIn(value) ->
                value = value.replace(Regex("""(?i)^(rs\.?|inr)\s*"""), "")
            // Trailing-minus negatives ("5,000.00-") from registrar layouts.
            value.length > 1 && value.endsWith("-") &&
                value[value.length - 2].isDigit() -> {
                negative = true
                value = value.dropLast(1)
            }
            else -> break
        }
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
    return if (negative) parsed.abs().negate() else parsed
}

/**
 * Magnitude of an accounting-presentation value: "(2,200.00)" is how a
 * debit column prints 2200, so the magnitude is the value. An explicit
 * minus ("-10", "(-10)") is a signed position/quantity, not a
 * presentation choice - absolutising it would turn a short/erroneous
 * depository quantity into a long holding, so it stays unknown (null)
 * for review instead of being silently flipped.
 */
fun parseMagnitude(raw: String?): BigDecimal? {
    val value = raw?.trim()?.trim('"', '\'')?.trim() ?: return null
    if (value.startsWith("-") || value.startsWith("(-") ||
        (value.length > 1 && value.endsWith("-") && value[value.length - 2].isDigit())
    ) {
        return null
    }
    return parseDecimal(value)?.abs()
}

/** True when [raw] is a comma-grouped number in Indian or western shape. */
internal fun isValidGroupedNumber(raw: String): Boolean {
    val core = raw.trim().trim('(', ')', '+', '-')
        .replace(Regex("""(?i)^(₹|rs\.?|inr)"""), "")
        .substringBefore('.')
    if (',' !in core) return core.isNotEmpty() && core.all { it.isDigit() }
    val groups = core.split(',')
    if (groups.any { it.isEmpty() || !it.all { c -> c.isDigit() } }) return false
    val western = groups.first().length in 1..3 &&
        groups.drop(1).all { it.length == 3 }
    val indian = groups.last().length == 3 &&
        groups.drop(1).dropLast(1).all { it.length == 2 } &&
        groups.first().length in 1..2
    return western || indian
}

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
 *  - IDCW/dividend *reinvestment* credits units -> [TxType.DIVIDEND_REINVEST],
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
    // Word-boundary matching throughout: substring traps ("fee" in
    // "coffee", "charge" in "recharge", "interest" in "disinterested",
    // "split" in a scheme name) must not classify a row.
    fun word(pattern: String): Boolean =
        Regex("""\b(?:$pattern)\b""").containsMatchIn(value)
    val isIncomeDistribution = word("idcw|dividend") ||
        value.contains("income distribution")
    val hasOutWord = word("out")
    val administrative = listOf(
        "sip cancelled", "sip canceled", "sipcancelled", "address updated",
        "change of address",
    ).any { it in value } ||
        word("nominee|kyc|mandate|pledge|unpledge|earmark|earmarked")
    if (administrative && !isIncomeDistribution) return null
    return when {
        value in setOf("buy", "b", "bought", "purchase of shares") ||
            value.startsWith("buy ") || value.startsWith("buying ") -> TxType.BUY
        value in setOf("sell", "s", "sold", "sale") ||
            value.startsWith("sell ") || value.startsWith("selling ") ||
            value.startsWith("sale ") -> TxType.SELL
        // Merger legs are tax-exempt transfers in both directions, even
        // when narrated "Merger Switch Out" / "Switch In - Merger".
        word("merger|amalgamation") ->
            if (hasOutWord || value.contains("switch out") || word("redemption")) {
                TxType.TRANSFER_OUT
            } else {
                TxType.TRANSFER_IN
            }
        value.contains("switch in") || value.contains("switchin") ||
            value.contains("stp in") || value.contains("lateral shift in") ||
            (value.contains("systematic transfer") && word("in")) -> TxType.SWITCH_IN
        value.contains("switch out") || value.contains("switchout") ||
            value.contains("stp out") || value.contains("lateral shift out") ||
            (value.contains("systematic transfer") && hasOutWord) -> TxType.SWITCH_OUT
        word("transmission") || word("gift") ->
            if (hasOutWord) TxType.TRANSFER_OUT else TxType.TRANSFER_IN
        value.contains("transfer in") || value.contains("transfer into") ||
            value.contains("demat credit") ||
            value.contains("off market credit") || value == "credit" -> TxType.TRANSFER_IN
        value.contains("transfer out") || value.contains("demat debit") ||
            value.contains("off market debit") || value == "debit" -> TxType.TRANSFER_OUT
        isIncomeDistribution && (word("reinvest|reinvestment") ||
            value.contains("re investment")) ->
            TxType.DIVIDEND_REINVEST
        // Segregated-portfolio allotment is not a purchase at NAV; the
        // corporate-action path sends it to review, payouts redeem.
        word("segregated|segregation") || value.contains("side pocket") ->
            if (word("redemption|payout")) {
                TxType.REDEMPTION
            } else {
                TxType.CORPORATE_ACTION
            }
        word("bonus|split|rights|consolidation|subdivision") ||
            value.contains("sub division") ||
            value.contains("corporate action") -> TxType.CORPORATE_ACTION
        word("redemption|redeem|redeemed|repurchase|swp|withdrawal|withdrawn") ||
            value.contains("systematic withdrawal") -> TxType.REDEMPTION
        word("purchase|purchases|purchased|sip|subscription|subscribed|allotment|allotted|nfo") ||
            value.contains("systematic investment") -> TxType.PURCHASE
        // Explicit payout is income even when narrated net of TDS.
        isIncomeDistribution && word("payout|paid") ->
            TxType.DIVIDEND
        // Standalone tax/charge rows (trade verbs already handled above).
        word("tds|stt|charge|charges|charged|fee|fees") ||
            value.contains("tax deducted") || value.contains("withholding tax") ||
            value.contains("securities transaction tax") ||
            value.contains("stamp duty") || value.contains("exit load") -> TxType.CHARGE
        isIncomeDistribution -> TxType.DIVIDEND
        word("interest") -> TxType.INTEREST
        else -> null
    }
}
