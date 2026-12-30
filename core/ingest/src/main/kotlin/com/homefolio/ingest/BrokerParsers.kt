package com.homefolio.ingest

import java.math.BigDecimal
import java.security.MessageDigest

/**
 * Broker / platform CSV parsers. Header spellings are matched tolerantly
 * (case/space/underscore-insensitive, several aliases per field) because
 * every platform tweaks its export over time. Assumed columns for each
 * format are documented in README.md; where a real export differs, the
 * row still parses with nulls + warnings instead of failing the file.
 *
 * Indian broker formats imply INR, so currency is set to "INR" there.
 * Charges are null unless the export separates them: tradebooks generally
 * do not, and inventing a charge would corrupt tax lots.
 */

private class RowReader(
    private val headers: List<String>,
    private val row: TabularRow,
    aliases: Map<String, List<String>>,
    /** Exact-recipe positional field -> column index; wins over aliases. */
    private val positional: Map<String, Int> = emptyMap(),
) {
    private val map = HeaderMap(headers, aliases)
    fun get(canonical: String): String? =
        positional[canonical]?.let { row.fields.getOrNull(it)?.trim()?.ifEmpty { null } }
            ?: map.value(row.fields, canonical)
    fun has(canonical: String): Boolean = canonical in positional || map.has(canonical)

    /** Index of the first column whose normalised heading is [normalized]. */
    fun columnIndex(normalized: String): Int? =
        headers.indices.firstOrNull { normalizeHeader(headers[it]) == normalized }

    fun columnCount(normalized: String): Int =
        headers.count { normalizeHeader(it) == normalized }

    /** Every distinct column whose normalised heading is in [normalized]. */
    fun columnsMatching(normalized: Set<String>): List<Pair<String, String?>> =
        headers.indices
            .filter { normalizeHeader(headers[it]) in normalized }
            .map { headers[it] to row.fields.getOrNull(it)?.trim()?.ifEmpty { null } }
}

private fun derivedAmount(quantity: BigDecimal?, price: BigDecimal?): BigDecimal? {
    if (quantity == null || price == null) return null
    // Chavanni quantizes qty x price to paise (zerodha.py:770,
    // mapped.py:1674; Decimal default rounding is half-even) and
    // bounds the derived amount (check_event_decimal_bounds via
    // mapped.py:1829-1831): two in-bound inputs can still multiply
    // past 15 integer digits. The bound is checked before
    // setScale: quantizing a 1E+999999 product would expand it.
    val product = quantity.multiply(price)
    if (product.precision() - product.scale() > 15) return null
    return product.setScale(2, java.math.RoundingMode.HALF_EVEN)
        .takeUnless(::derivedDecimalOutOfRange)
}

/**
 * Derived amount for storage: null plus a warning when qty x price
 * escapes the 15/8 bounds, never a stored out-of-range amount.
 */
private fun boundedDerivedAmount(
    quantity: BigDecimal?,
    price: BigDecimal?,
    warnings: MutableList<String>,
): BigDecimal? {
    val derived = derivedAmount(quantity, price)
    if (derived == null && quantity != null && price != null) {
        warnings += "Amount derived from quantity x price is out of " +
            "range (at most 15 digits before the decimal point and " +
            "8 decimal places); amount left unknown - verify in review"
    }
    return derived
}

/**
 * Derived price (amount / quantity, or holdings value / quantity)
 * bounded oracle-style (mapped.py:1808-1815 check_event_decimal_bounds
 * on the 8dp quotient). Null plus a warning when out of range; the
 * magnitude pre-check keeps a huge-exponent quotient from being
 * expanded by divide before it can be refused. A quotient that
 * rounds to zero is returned as zero for the caller to judge.
 */
private fun boundedDerivedPrice(
    amount: BigDecimal,
    quantity: BigDecimal,
    scale: Int,
    warnings: MutableList<String>,
    amountLabel: String = "amount",
): BigDecimal? {
    // amount in [10^(a-1), 10^a), quantity in [10^(q-1), 10^q), so
    // the quotient is >= 10^(a-q-1): a-q >= 16 proves >15 integer
    // digits without dividing. Otherwise the quotient has at most
    // 16 integer digits and divide stays small.
    val a = amount.precision() - amount.scale()
    val q = quantity.precision() - quantity.scale()
    val derived = if (amount.signum() != 0 && a - q >= 16) {
        null
    } else {
        amount.abs().divide(
            quantity.abs(), scale, java.math.RoundingMode.HALF_UP,
        ).takeUnless(::derivedDecimalOutOfRange)
    }
    if (derived == null) {
        warnings += "Price derived from $amountLabel / quantity is out of " +
            "range (at most 15 digits before the decimal point and " +
            "8 decimal places); price left unknown - verify in review"
    }
    return derived
}

/** In a mutual-fund context BUY/SELL wording means purchase/redemption. */
private fun mfType(type: TxType?): TxType? = when (type) {
    TxType.BUY -> TxType.PURCHASE
    TxType.SELL -> TxType.REDEMPTION
    else -> type
}

private fun isNonExecuted(status: String?): Boolean {
    // Chavanni status_columns.py: whole-cell vocabulary only
    // (STATUS_LEAVE_WORDS). Words outside the leave/use vocabulary
    // ("Pending", "Open", "Partially Executed", "Under Review")
    // are neither skipped nor imported as trades: they are a
    // status question (statusQuestion), exactly as Chavanni's
    // mapped/Zerodha readers block on an unknown status word
    // (mapped.py:403-410, zerodha.py:675-686). The one exception
    // is a recipe's own status_words (Groww "Pending" = leave_out).
    return statusWordSuggestion(status) == StatusMeaning.LEAVE_OUT
}

private val ISIN_SHAPE = Regex("""[A-Z]{2}[A-Z0-9]{9}[0-9]""")

/**
 * Normalise an ISIN cell (spaces/hyphens removed, upper-cased). A value
 * that is not ISIN-shaped is not an identity: drop it with a warning
 * rather than minting a bogus instrument keyed on a typo or a folio.
 */
private fun cleanIsin(raw: String?, warnings: MutableList<String>): String? {
    val candidate = raw?.trim()?.uppercase()?.replace(Regex("""[\s-]"""), "")
        ?.ifEmpty { null } ?: return null
    if (ISIN_SHAPE.matches(candidate)) return candidate
    warnings += "ISIN value '${maskPansInText(candidate).take(20)}' is not ISIN-shaped; ignored"
    return null
}

/** Some exports put the ISIN in the symbol column; move it where it belongs. */
private fun isinAndSymbol(
    isinRaw: String?,
    symbolRaw: String?,
    warnings: MutableList<String>,
): Pair<String?, String?> {
    val isin = cleanIsin(isinRaw, warnings)
    val symbol = symbolRaw?.trim()?.ifEmpty { null }
    if (isin == null && symbol != null) {
        val asIsin = symbol.uppercase().replace(Regex("""[\s-]"""), "")
        if (ISIN_SHAPE.matches(asIsin)) return asIsin to null
    }
    return isin to normalizeSymbol(symbol)
}

/** Charges are a positive magnitude; a negative cell is a credit/refund
 *  whose meaning we do not guess - unknown (null) plus a warning. */
private fun chargesValue(raw: String?, warnings: MutableList<String>): BigDecimal? {
    val signed = decimalCell(raw, warnings) ?: return null
    if (signed.signum() < 0) {
        warnings += "Negative charges cell treated as unknown (possible credit/refund); verify in review"
        return null
    }
    return signed
}

/**
 * Per-unit price/NAV cell. A negative price is not a magnitude to
 * absolutise (it is a sign/column error); it stays unknown (null)
 * with a warning, and confidence is capped via that warning.
 */
private fun priceValue(raw: String?, warnings: MutableList<String>): BigDecimal? {
    val signed = decimalCell(raw, warnings) ?: return null
    if (signed.signum() < 0) {
        warnings += "Negative price cell treated as unknown; verify price/NAV in review"
        return null
    }
    return signed
}

/** Holdings market-value cell; same negative rule as [priceValue]. */
private fun valueValue(raw: String?, warnings: MutableList<String>): BigDecimal? {
    val signed = decimalCell(raw, warnings) ?: return null
    if (signed.signum() < 0) {
        warnings += "Negative value cell treated as unknown; verify value in review"
        return null
    }
    return signed
}

/**
 * A "Net Amount" column may already include charges; the ledger adds
 * charges on top of amount, so flag the basis instead of guessing.
 */
private fun netAmountWarning(data: TabularData): String? =
    if (data.headers.any { normalizeHeader(it) == "netamount" }) {
        "Amount column is 'Net Amount' and may already include charges; " +
            "verify the amount basis in review so charges are not counted twice"
    } else {
        null
    }

/** Stated amount vs quantity x price sanity (NAV/unit rounding allowed). */
private fun amountMismatchWarning(
    stated: BigDecimal?,
    quantity: BigDecimal?,
    price: BigDecimal?,
): String? {
    if (stated == null || quantity == null || price == null) return null
    // An out-of-range product is not stored (derivedAmount), but it
    // still contradicts a stated amount: compare unquantized rather
    // than letting the bound suppress the mismatch warning.
    val derived = derivedAmount(quantity, price)
        ?: quantity.multiply(price)
    val tolerance = maxOf(BigDecimal("2.00"), stated.abs().multiply(BigDecimal("0.005")))
    if (stated.subtract(derived).abs() <= tolerance) return null
    // Name the likely column confusion instead of a generic mismatch.
    val hint = when {
        quantity != null && stated.subtract(quantity).abs() <= tolerance ->
            " (stated amount equals quantity: price/amount columns may be swapped)"
        price != null && stated.subtract(price).abs() <= tolerance ->
            " (stated amount equals price: quantity/amount columns may be swapped)"
        else -> ""
    }
    return "Stated amount differs from quantity x price beyond rounding; " +
        "stated amount kept - verify in review$hint"
}

/**
 * Negative / reversal rows. Exports print reversals two ways: negative
 * quantity/amount with the original type ("Purchase, -5,000, -50"), or a
 * "Reversal" wording with positive magnitudes. The model stores positive
 * magnitudes with direction in the type, so either signal flips the type
 * to its opposite leg exactly once (both signals together still flip
 * once), keeps the original wording in rawType, and warns loudly for
 * review. A bare "Reversal" with no base type stays unclassified (null)
 * rather than guessing a direction.
 */
private fun applySignConvention(
    type: TxType?,
    rawType: String?,
    quantitySigned: BigDecimal?,
    amountSigned: BigDecimal?,
): Pair<TxType?, List<String>> {
    val wording = rawType?.lowercase().orEmpty()
    val reversalWording = "reversal" in wording || "reversed" in wording
    val negative = (quantitySigned?.signum() ?: 0) < 0 || (amountSigned?.signum() ?: 0) < 0
    if (!reversalWording && !negative) return type to emptyList()
    val flipped = type?.reversed()
    val signal = when {
        reversalWording && negative -> "reversal wording and negative quantity/amount"
        reversalWording -> "reversal wording"
        else -> "negative quantity/amount"
    }
    return if (flipped != null) {
        flipped to listOf(
            "Row has $signal; imported as opposite leg ($type -> $flipped) with positive magnitudes - verify in review",
        )
    } else {
        // A negative dividend/interest/charge is a clawback or refund,
        // not income/a charge at the positive magnitude: unclassify it
        // so review decides instead of the mapper importing it as-is.
        val unclassified = if (type in setOf(
                TxType.DIVIDEND, TxType.DIVIDEND_REINVEST,
                TxType.INTEREST, TxType.CHARGE,
            )
        ) {
            null
        } else {
            type
        }
        unclassified to listOf(
            "Row has $signal but no reversible base type; classify manually in review",
        )
    }
}

/**
 * Resolve quantity/price/amount by transaction kind. Deriving
 * amount = quantity x price is only valid for a trade: for a bonus/split
 * it invents a purchase cost, for a dividend it invents income from the
 * shares held, and for a depository transfer it invents a cost basis the
 * statement never stated. Cash rows (dividend/interest/charge) carry no
 * units: a quantity/price column there is shares-held/per-share info,
 * kept only in rawFields. Unknown types keep the stated amount only.
 */
private fun resolveAmounts(
    type: TxType?,
    statedAmount: BigDecimal?,
    quantity: BigDecimal?,
    price: BigDecimal?,
    warnings: MutableList<String>,
): Triple<BigDecimal?, BigDecimal?, BigDecimal?> = when (type) {
    TxType.DIVIDEND, TxType.INTEREST, TxType.CHARGE -> {
        if (quantity != null || price != null) {
            warnings += "$type row: quantity/price columns are not units/NAV and " +
                "were not imported as such; amount is the stated amount only - verify in review"
        }
        if (statedAmount == null) {
            warnings += "$type row has no stated amount; amount was not derived " +
                "from quantity x price - enter it in review"
        }
        Triple(null, null, statedAmount)
    }
    TxType.CORPORATE_ACTION -> {
        if (price != null) {
            warnings += "Corporate-action row: price column is not a cost and was " +
                "not imported as one; verify consideration in review"
        }
        if (statedAmount == null) {
            warnings += "Corporate-action row has no stated consideration; amount " +
                "was not derived from quantity x price (bonus/split is normally zero)"
        } else if (statedAmount.signum() > 0) {
            warnings += "Corporate-action row states a positive amount; verify it is " +
                "consideration paid, not the market value of units received"
        }
        Triple(quantity, null, statedAmount)
    }
    TxType.TRANSFER_IN, TxType.TRANSFER_OUT -> {
        if (statedAmount == null && quantity != null && price != null) {
            warnings += "Transfer row: amount was not derived from quantity x price; " +
                "cost basis is unknown unless the stated amount says otherwise"
        }
        Triple(quantity, price, statedAmount)
    }
    null -> {
        if (statedAmount == null && quantity != null && price != null) {
            warnings += "Unclassified row: amount was not derived from quantity x price; " +
                "classify it in review"
        }
        Triple(quantity, price, statedAmount)
    }
    else -> {
        // mapped.py _evaluate: amount stated, no price column/value
        // (Groww recipe has none) -> price = amount / quantity at
        // 8dp ROUND_HALF_UP; a price that rounds to zero while the
        // amount is positive is an error there, a warned unknown here.
        var resolvedPrice = price
        if (resolvedPrice == null && statedAmount != null &&
            quantity != null && quantity.signum() > 0
        ) {
            val derived = boundedDerivedPrice(
                statedAmount, quantity, 8, warnings,
            )
            if (derived != null && derived.signum() == 0 &&
                statedAmount.signum() != 0
            ) {
                warnings += "Price derived from amount / quantity rounds " +
                    "to zero; price left unknown - verify in review"
            } else if (derived != null) {
                resolvedPrice = derived
                warnings += "Price derived from amount / quantity"
            }
        }
        Triple(
            quantity, resolvedPrice,
            statedAmount ?: boundedDerivedAmount(quantity, price, warnings),
        )
    }
}

/**
 * Unknown-status question. Chavanni blocks preview until the user
 * says whether an unknown status word means use or leave out
 * (mapped.py:403-410; Zerodha raises ColumnMappingSuggestedError,
 * zerodha.py:675-686). Homefolio's preview equivalent: the row is
 * kept unclassified (type null = needs-review, excluded from the
 * commit plan) with this question as its warning. A substring
 * "known" list (execut-, confirm-, paid-...) silently imported
 * statuses Chavanni would ask about, so only the whole-cell
 * STATUS_USE_WORDS vocabulary (or a recipe status word, passed as
 * [recipeMeaning]) counts as executed. Blank status imports, as
 * in Chavanni (empty-status warning is file-level, mapped.py:448-466).
 */
private fun statusQuestion(
    status: String?,
    recipeMeaning: String? = null,
): String? {
    val value = status?.trim()?.ifEmpty { null } ?: return null
    if (recipeMeaning != null) return null
    if (statusWordSuggestion(value) != null) return null
    return "Order status '${maskPansInText(value).take(40)}' is not a recognised " +
        "executed state; status question: choose whether this status means " +
        "use these rows or leave these rows out - row kept unclassified " +
        "for review until answered"
}

/**
 * Empty-status warning (mapped.py:448-466, zerodha.py:873-885):
 * when a status column is filled on some rows and blank on
 * others, blank rows import but are named. All-blank (or no
 * status column) is silent.
 */
/**
 * Status in a column the broker aliases do not name: an unlabelled
 * trailing column, a Remarks column, a repeated/non-Latin heading.
 * Chavanni detects status over every column, not just a named
 * Status column (zerodha.py:563-620 detect_status_columns;
 * mapped reader likewise), so a whole-cell Cancelled/Rejected
 * there leaves the row out and an unknown/mixed word beside it is
 * a question. Named status columns stay with [isNonExecuted] /
 * [statusQuestion]; known broker columns (type, symbol, ...) are
 * never re-read as status. Multi-section rows (own headers) are
 * left to the named column only.
 */
private class ExtraStatusColumns(
    data: TabularData,
    rows: List<TabularRow>,
    knownHeaders: Set<String>,
) {
    private val result = detectStatusColumns(
        headings = data.headers,
        rows = rows.filter { it.headers == null }
            .map { StatusRow(it.lineNumber, it.fields) },
        knownColumns = data.headers.indices.filter { index ->
            normalizeHeader(data.headers[index]) in
                knownHeaders.map(::normalizeHeader).toSet()
        }.toSet(),
    )
    private val columns = result.columns.filter { index ->
        !looksLikeStatusHeading(data.headers.getOrNull(index))
    }
    private val mixedByLine = result.issues
        .filter { issue ->
            issue.kind == StatusIssueKind.MIXED &&
                issue.columnIndex in columns
        }
        .groupBy { it.line }

    fun leaveOut(row: TabularRow): Boolean =
        row.headers == null && columns.any { index ->
            statusWordSuggestion(row.fields.getOrNull(index)) ==
                StatusMeaning.LEAVE_OUT
        }

    fun question(row: TabularRow): String? {
        if (row.headers != null) return null
        for (index in columns) {
            val value = row.fields.getOrNull(index)?.trim()
                ?.ifEmpty { null } ?: continue
            if (statusWordSuggestion(value) == null) {
                return "Unlabelled status column ${index + 1} value " +
                    "'${maskPansInText(value).take(40)}' is not a recognised " +
                    "executed state; status question: choose whether this " +
                    "status means use these rows or leave these rows out - " +
                    "row kept unclassified for review until answered"
            }
        }
        val mixed = mixedByLine[row.lineNumber]?.firstOrNull() ?: return null
        return "Status-like text '${maskPansInText(mixed.text).take(40)}' in " +
            "column '${maskPansInText(mixed.columnLabel).take(40)}' is damaged " +
            "(a status word beside other text); status question: choose " +
            "whether these rows are used or left out - row kept " +
            "unclassified for review until answered"
    }
}

private fun emptyStatusWarning(
    data: TabularData,
    rows: List<TabularRow>,
    aliases: Map<String, List<String>>,
): String? {
    val filled = rows.map { row ->
        row.lineNumber to
            !RowReader(row.headers ?: data.headers, row, aliases)
                .get("status").isNullOrBlank()
    }
    if (filled.none { it.second } || filled.all { it.second }) return null
    val empty = filled.filter { !it.second }.map { it.first }
    val shown = empty.take(10).joinToString()
    val more = if (empty.size > 10) " and ${empty.size - 10} more" else ""
    return "Status is empty on line(s) $shown$more; those rows were imported"
}

/**
 * Decimal cell with export decorations parseDecimal does not know:
 * "10 units", "5,000/-", "1,000.00 Cr". A Cr/Dr suffix can carry the
 * direction, so it is stripped only with a loud warning.
 */
private fun decimalCell(raw: String?, warnings: MutableList<String>): BigDecimal? {
    var value = raw?.trim() ?: return null
    val suffix = Regex("""(?i)\s*(cr|dr)\.?$""").find(value)
    if (suffix != null && parseDecimal(value.dropLast(suffix.value.length)) != null) {
        warnings += "Amount cell carries a '${suffix.groupValues[1]}' suffix; direction " +
            "was taken from the transaction type, not the suffix - verify in review"
        value = value.dropLast(suffix.value.length).trim()
    }
    value = value.replace(Regex("""(?i)\s*(units?|shares?|nos?\.?|qty)$"""), "")
        .removeSuffix("/-").trim()
    return parseDecimal(value)
}

/**
 * Date cell: parseDate plus a trailing timezone word and an Excel serial
 * number pasted into a CSV date column (45383 = 2024-04-01). Serials are
 * only read inside a plausible statement range and always warned.
 */
private fun dateCell(raw: String?): Pair<java.time.LocalDate?, String?> {
    val value = raw?.trim()?.ifEmpty { null } ?: return null to null
    parseDate(value)?.let { return it to null }
    val stripped = value.replace(
        Regex("""(?i)\s+(IST|GMT|UTC|[+-]\d{2}:?\d{2})$"""), "",
    ).trim()
    parseDate(stripped)?.let { return it to null }
    // CDSL DPC9 dates are ddMMyyyy (some exports yyyyMMdd).
    if (Regex("""\d{8}""").matches(value)) {
        val dayFirst = runCatching {
            java.time.LocalDate.of(
                value.substring(4).toInt(), value.substring(2, 4).toInt(),
                value.substring(0, 2).toInt(),
            )
        }.getOrNull()
        val yearFirst = runCatching {
            java.time.LocalDate.of(
                value.substring(0, 4).toInt(), value.substring(4, 6).toInt(),
                value.substring(6).toInt(),
            )
        }.getOrNull()
        val compact = listOfNotNull(dayFirst, yearFirst)
            .firstOrNull { it.year in 1990..2100 }
        if (compact != null) return compact to null
    }
    val serial = value.toLongOrNull()
    if (serial != null && serial in 20_000..80_000) {
        return java.time.LocalDate.of(1899, 12, 30).plusDays(serial) to
            "Date cell '$value' read as an Excel serial date; verify in review"
    }
    return null to null
}

/** "RELIANCE-EQ" and "RELIANCE" are the same instrument (Chavanni strips
 *  the series suffix); keeping both splits identity when ISIN is absent. */
private fun normalizeSymbol(symbol: String?): String? {
    val value = symbol?.trim()?.ifEmpty { null } ?: return null
    val upper = value.uppercase()
    for (suffix in listOf("-EQ", "-BE", "-BZ", "-SM")) {
        if (upper.endsWith(suffix) && upper.length > suffix.length) {
            return upper.dropLast(suffix.length)
        }
    }
    return value
}

/**
 * Separate Buy Quantity / Sell Quantity columns (contract-note shape):
 * exactly one side populated decides quantity and direction; both sides
 * populated is ambiguous and stays unclassified for review.
 */
private fun buySellQuantity(
    reader: RowReader,
    isMutualFund: Boolean,
    warnings: MutableList<String>,
): Pair<BigDecimal?, TxType?>? {
    if (!reader.has("buyQuantity") && !reader.has("sellQuantity")) return null
    val buySigned = decimalCell(reader.get("buyQuantity"), warnings)
    val sellSigned = decimalCell(reader.get("sellQuantity"), warnings)
    if ((buySigned?.signum() ?: 0) < 0 || (sellSigned?.signum() ?: 0) < 0) {
        // A negative buy/sell quantity contradicts its own column;
        // absolutising it would guess the direction.
        warnings += "Negative buy/sell quantity cell; direction not guessed - " +
            "classify manually in review"
        return null to null
    }
    val buy = buySigned
    val sell = sellSigned
    val buyType = if (isMutualFund) TxType.PURCHASE else TxType.BUY
    val sellType = if (isMutualFund) TxType.REDEMPTION else TxType.SELL
    return when {
        (buy?.signum() ?: 0) > 0 && (sell?.signum() ?: 0) > 0 -> {
            warnings += "Both Buy Quantity and Sell Quantity are populated; " +
                "direction not guessed - classify in review"
            null to null
        }
        (buy?.signum() ?: 0) > 0 -> buy to buyType
        (sell?.signum() ?: 0) > 0 -> sell to sellType
        else -> null
    }
}

private fun signatureConfidence(headers: List<String>, signature: List<String>): Double {
    val present = headers.map(::normalizeHeader).toSet()
    val matched = signature.count { normalizeHeader(it) in present }
    return confidenceFromMatches(matched, signature.size)
}

/**
 * Exact ordered-heading broker recipes, transliterated from Chavanni
 * `recipes/bundled/ *.toml` + `recipes/schema.py:68-84` (normalise only
 * BOM/line-breaks, preserving case/whitespace; signature is over the
 * exact ordered headings) and `recipes/store.py:138-144` (match only
 * on that signature). A reordered/renamed heading is NOT a recipe
 * match: it falls back to the tolerant alias path. Note TabularData
 * already trims headings upstream, so leading/trailing-space exactness
 * cannot be recovered here.
 */
private fun normalizeRawHeading(cell: String): String =
    cell.trimStart('\uFEFF')
        .replace("\r\n", " ").replace("\r", " ").replace("\n", " ")

private data class BrokerRecipe(
    val id: String,
    val columns: List<String>,
    /** Recipe field per column, same length/order as [columns]. */
    val fields: List<String>,
    /** Whole-cell status word -> use/leave_out, for the status column. */
    val statusWords: Map<String, String> = emptyMap(),
) {
    fun matches(headers: List<String>): Boolean =
        headers.map(::normalizeRawHeading) == columns

    /** Canonical Homefolio field -> column index, from recipe fields. */
    fun positional(): Map<String, Int> {
        val canonical = mapOf(
            "name" to "name", "ticker" to "symbol", "isin" to "isin",
            "type" to "type", "quantity" to "quantity", "price" to "price",
            "amount" to "amount", "date" to "tradeDate",
            "transaction_id" to "externalId", "account" to "folio",
        )
        val out = mutableMapOf<String, Int>()
        fields.forEachIndexed { idx, field ->
            canonical[field]?.let { out[it] = idx }
            if (field == "transaction_id") out["tradeId"] = idx
        }
        return out
    }
}

// groww_stocks_order_history.toml:11-49 (columns/fields/date_order dmy/
// amount_basis before_charges/charges_are_credits false/status_words).
private val GROWW_RECIPE = BrokerRecipe(
    id = "groww_stocks_order_history",
    columns = listOf(
        "Stock name", "Symbol", "ISIN", "Type", "Quantity", "Value",
        "Exchange", "Exchange Order Id", "Execution date and time",
        "Order status",
    ),
    fields = listOf(
        "name", "ticker", "isin", "type", "quantity", "amount",
        "ignore", "transaction_id", "date", "ignore",
    ),
    statusWords = mapOf(
        "Executed" to "use", "Cancelled" to "leave_out",
        "Rejected" to "leave_out", "Failed" to "leave_out",
        "Pending" to "leave_out",
    ),
)

// kuvera_mf_trades.toml:11-38 (folio column is the recipe "account").
private val KUVERA_RECIPE = BrokerRecipe(
    id = "kuvera_mf_trades",
    columns = listOf(
        "Date", "Folio Number", "Name of the Fund", "ISIN", "Order",
        "Units", "NAV", "Amount (INR)",
    ),
    fields = listOf(
        "date", "account", "name", "isin", "type", "quantity", "price",
        "amount",
    ),
)

// upstox_equity_tradebook.toml:11-44 (Exchange/Segment are recipe
// "ignore"; Segment is still read here for the F&O allowlist below).
private val UPSTOX_RECIPE = BrokerRecipe(
    id = "upstox_equity_tradebook",
    columns = listOf(
        "Trade Date", "Trade Time", "Scrip Name", "ISIN", "Exchange",
        "Segment", "Side", "Quantity", "Price", "Trade Value", "Trade Num",
    ),
    fields = listOf(
        "date", "ignore", "name", "isin", "ignore", "ignore", "type",
        "quantity", "price", "amount", "transaction_id",
    ),
)

// kotak_neo_transaction_statement.toml:6-19 (status community; exact
// 16 columns/fields :11-12; date_order dmy :13; amount_basis
// before_charges :15; words Buy/Sell :17-19). Total Charges maps to
// fees and STT/CTT to stt, kept separate; GST/Brokerage/Misc. are
// recipe "ignore" and are read here only to reconcile Total Charges
// (see kotakCharges). Oracle event fees = fees_total alone
// (mapped.py:1897); STT is detail["stt"] only, never added to fees.
private val KOTAK_NEO_RECIPE = BrokerRecipe(
    id = "kotak_neo_transaction_statement",
    columns = listOf(
        "Trade Date", "Trade Time", "Order Time", "Security Name", "ISIN",
        "Exchange", "Order Source", "Transaction Type", "Quantity",
        "Market Rate", "Total", "GST", "Brokerage", "Misc.",
        "Total Charges", "STT/CTT",
    ),
    fields = listOf(
        "date", "ignore", "ignore", "name", "isin", "ignore", "ignore",
        "type", "quantity", "price", "amount", "ignore", "ignore",
        "ignore", "fees", "stt",
    ),
)

/**
 * Required-header refusal. Chavanni Zerodha raises when the tradebook
 * header is absent (`parsers/zerodha.py:204-209,525-530`); the mapped
 * reader refuses without date/identity/price-or-amount/type-source/
 * quantity (`parsers/mapped.py:234-277`, `recipes/schema.py:340-368`).
 * A forced broker parser on a file missing those columns must refuse
 * rather than emit mystery rows read from the wrong columns.
 * [groups] is label -> canonical alternatives, any one of which counts.
 */
private fun requireBrokerHeaders(
    parserName: String,
    headers: List<String>,
    aliases: Map<String, List<String>>,
    groups: List<Pair<String, List<String>>>,
) {
    val map = HeaderMap(headers, aliases)
    val missing = groups.filter { (_, canonicals) -> canonicals.none { map.has(it) } }
        .map { it.first }
    if (missing.isNotEmpty()) {
        throw CsvException(
            "$parserName header row not found or incomplete: missing " +
                "${missing.joinToString()}; refusing to guess columns - " +
                "export the broker tradebook/report or match columns manually",
        )
    }
}

/**
 * Delivery-segment allowlist for every broker, from Chavanni
 * `parsers/zerodha.py:61` ALLOWED_SEGMENTS. A denylist (FO/CDS/MCX…)
 * let NFO/BFO/CUR/FUTIDX through as equity; anything not allowlisted
 * is skipped counted. Spelled-out delivery synonyms other brokers
 * print (Equity/Delivery/CNC/NSE_EQ) normalise onto EQ/MF first.
 */
private val ALLOWED_SEGMENTS = setOf("", "EQ", "MF", "SM", "BE", "BZ", "GB", "SLB")

private fun normalizedSegment(raw: String?): String {
    val value = raw?.trim()?.uppercase().orEmpty()
        .replace(Regex("""[\s\-]+"""), "_")
    return when (value) {
        "EQUITY", "EQUITIES", "DELIVERY", "CNC", "NSE_EQ", "BSE_EQ",
        "EQ_NSE", "EQ_BSE" -> "EQ"
        "MUTUAL_FUND", "MUTUALFUND", "MUTUAL_FUNDS" -> "MF"
        else -> value
    }
}

private fun isAllowedSegment(raw: String?): Boolean =
    normalizedSegment(raw) in ALLOWED_SEGMENTS

/**
 * Charges aliases summed. Chavanni mapped reader: `fees` is the only
 * multi-column field (`parsers/mapped_columns.py:44-59,108-125`) and
 * every fees column plus STT is summed (`parsers/mapped.py:916-938`)
 * — but there the user maps each column and can leave a total
 * column unmapped. These auto parsers have no such answer, so a
 * total charges column beside component columns is a question,
 * not a guess: summing both double-counts a breakdown, reading
 * the total alone assumes it includes every component. Charges
 * stay unknown (null) with a warning until review answers.
 * Recipes set charges_are_credits=false, so a negative component
 * is not a credit; an unparseable/negative component makes the
 * whole charges unknown (null), never a partial sum.
 */
private val CHARGE_COMPONENT_HEADERS = setOf(
    "fee", "fees", "brokerage", "brokeragecharges", "commission",
    "gst", "cgst", "sgst", "igst", "stamp", "stampduty",
    "stampdutycharges", "sebi", "sebifees", "turnover",
    "turnovercharges", "exchangetransactioncharges", "dp", "dpcharges",
    "cess", "expense", "expenses", "stt", "sttctt", "ctt",
    "securitiestransactiontax",
    "tax", "taxes",
)
private val CHARGE_TOTAL_HEADERS = setOf(
    "charges", "charge", "totalcharges", "chargestotal", "totalfees",
)

private fun chargesSummed(reader: RowReader, warnings: MutableList<String>): BigDecimal? {
    val totals = reader.columnsMatching(CHARGE_TOTAL_HEADERS)
    val components = reader.columnsMatching(CHARGE_COMPONENT_HEADERS)
    if (totals.isNotEmpty() && components.isNotEmpty()) {
        warnings += "Both a total charges column " +
            "(${totals.joinToString { it.first }}) and charge component " +
            "column(s) (${components.joinToString { it.first }}) are present; " +
            "charges question: is the total the sum of the components or " +
            "in addition to them? Charges are unknown (null), not counted " +
            "twice and not guessed - answer in review"
        return null
    }
    if (totals.size > 1) {
        warnings += "More than one total charges column " +
            "(${totals.joinToString { it.first }}); charges are unknown " +
            "(null) rather than summed or picked - verify in review"
        return null
    }
    val chosen = if (totals.isNotEmpty()) totals else components
    if (chosen.isEmpty()) return null
    // A blank component beside a stated one is a partial sum, not a
    // total: charges stay unknown. All-blank states no charges.
    if (chosen.any { it.second == null } && chosen.any { it.second != null }) {
        warnings += "Charges column(s) " +
            chosen.filter { it.second == null }.joinToString { it.first } +
            " are blank beside stated charge column(s); charges are " +
            "unknown (null), not a partial sum - verify in review"
        return null
    }
    var sum: BigDecimal? = null
    for ((heading, raw) in chosen) {
        if (raw == null) continue
        val value = chargesValue(raw, warnings)
        if (value == null) {
            warnings += "Charges column '$heading' could not be read as a " +
                "non-negative amount; charges are unknown (null), not a partial sum"
            return null
        }
        sum = (sum ?: BigDecimal.ZERO).add(value)
    }
    if (sum != null && chosen.count { it.second != null } > 1) {
        warnings += "Charges summed from " +
            chosen.filter { it.second != null }.joinToString { it.first }
    }
    return sum
}

/**
 * Account identity hash for dedup: Chavanni account_key is
 * kind:institution:external_id (`ingest/accounts.py:144-147`) and its
 * dedup key is SHA-256 truncated to 32 hex chars
 * (`ingest/models.py:98-119`). Homefolio stores only the masked ref
 * (last 4), which collides across accounts; the hash distinguishes
 * accounts in intra-file dedup and rawFields without storing the raw
 * client/folio reference.
 */
internal fun accountHash(kind: String, institution: String, raw: String?): String? {
    val external = raw?.trim()?.uppercase()?.ifEmpty { null } ?: return null
    val payload = "$kind:$institution:$external"
    return MessageDigest.getInstance("SHA-256")
        .digest(payload.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }.take(32)
}

/**
 * Hash of the FULL Zerodha client id, taken before masking.
 * ABC1234 and XYZ1234 mask identically (XXX1234) but hash
 * differently, so dedup/account matching keeps them apart.
 */
internal fun zerodhaAccountHash(rawClientId: String?): String? =
    accountHash("demat", "Zerodha", rawClientId)

private fun withAccountHash(
    rawFields: Map<String, String>,
    hash: String?,
): Map<String, String> =
    if (hash == null) rawFields else rawFields + ("account_hash" to hash)

/**
 * Zerodha tradebook header machinery, transliterated from Chavanni
 * `parsers/zerodha.py:110-209` (_norm_header, HEADER_ALIASES,
 * _canonical_headers, _is_tradebook_header) and `:929-966`
 * (_is_tradebook_csv_head). Header matching is on the underscore
 * normal form, NOT Homefolio's punctuation-stripping normalizeHeader:
 * "Avg. Price" -> avg_price -> price, "Buy/Sell" -> buy_sell ->
 * trade_type, "Qty." -> qty -> quantity.
 */
internal fun zerodhaNormHeader(cell: String): String =
    Regex("""[^a-z0-9]+""").replace(cell.trim().lowercase(), "_").trim('_')

internal val ZERODHA_HEADER_ALIASES: Map<String, String> = mapOf(
    "symbol" to "symbol",
    "scrip" to "symbol",
    "scrip_name" to "symbol",
    "trading_symbol" to "symbol",
    "tradingsymbol" to "symbol",
    "stock_symbol" to "symbol",
    "scheme_name" to "symbol",
    "fund_name" to "symbol",
    "security" to "symbol",
    "instrument" to "symbol",
    "trade_date" to "trade_date",
    "date" to "trade_date",
    "execution_date" to "trade_date",
    "txn_date" to "trade_date",
    "transaction_date" to "trade_date",
    "order_date" to "trade_date",
    "order_execution_time" to "order_execution_time",
    "execution_time" to "order_execution_time",
    "trade_time" to "order_execution_time",
    "order_time" to "order_execution_time",
    "trade_type" to "trade_type",
    "type" to "trade_type",
    "buy_sell" to "trade_type",
    "transaction_type" to "trade_type",
    "txn_type" to "trade_type",
    "action" to "trade_type",
    "side" to "trade_type",
    "quantity" to "quantity",
    "qty" to "quantity",
    "units" to "quantity",
    "trade_qty" to "quantity",
    "traded_qty" to "quantity",
    "price" to "price",
    "trade_price" to "price",
    "avg_price" to "price",
    "average_price" to "price",
    "rate" to "price",
    "nav" to "price",
    "execution_price" to "price",
    "isin" to "isin",
    "isin_code" to "isin",
    "exchange" to "exchange",
    "exch" to "exchange",
    "segment" to "segment",
    "market_segment" to "segment",
    "series" to "series",
    "trade_id" to "trade_id",
    "trade_no" to "trade_id",
    "trade_number" to "trade_id",
    "order_id" to "order_id",
    "order_no" to "order_id",
    "order_number" to "order_id",
)

private val ZERODHA_KNOWN_COLUMNS: Set<String> =
    ZERODHA_HEADER_ALIASES.values.toSet() + "auction"

/**
 * zerodha.py:182-195 `_canonical_headers`: first column wins when a
 * duplicate alias appears later in the sheet (the later column is
 * blanked), regardless of alias priority.
 */
internal fun zerodhaCanonicalHeaders(cells: List<String>): List<String> {
    val seen = mutableSetOf<String>()
    return cells.map { cell ->
        val norm = zerodhaNormHeader(cell)
        val canon = ZERODHA_HEADER_ALIASES[norm] ?: norm
        when {
            canon.isNotEmpty() && canon in seen -> ""
            else -> {
                if (canon.isNotEmpty()) seen += canon
                canon
            }
        }
    }
}

/** zerodha.py:198-203 `_is_tradebook_header`. */
internal fun zerodhaIsTradebookHeader(canon: List<String>): Boolean {
    val cols = canon.filter { it.isNotEmpty() }.toSet()
    return cols.containsAll(setOf("symbol", "trade_type", "quantity", "price")) &&
        cols.any { it == "trade_date" || it == "order_execution_time" }
}

/** zerodha.py:929-942 `_is_tradebook_csv_head` over a lower-cased joined row. */
internal fun zerodhaIsTradebookCsvHead(head: String): Boolean =
    ("symbol" in head || "trading symbol" in head || "scrip" in head) &&
        ("trade_date" in head || "trade date" in head || "trade-date" in head ||
            "order_execution_time" in head || "execution time" in head) &&
        ("trade_type" in head || "trade type" in head || "buy/sell" in head) &&
        ("quantity" in head || "qty" in head) &&
        "price" in head

private val ZERODHA_CLIENT_ID_FOR_RE = Regex(
    """(?i)tradebook\s+(?:for|of)\s+((?=[A-Z0-9]*\d)[A-Z]{2,3}[A-Z0-9]{3,5})\b""",
)
private val ZERODHA_CLIENT_ID_TOKEN_RE = Regex(
    """\b((?=[A-Z0-9]*\d)[A-Z]{2,3}[A-Z0-9]{3,5})\b""",
)

/** zerodha.py:206-223 `_detect_client_id_in_cells` (raw id, upper-cased). */
internal fun zerodhaDetectClientIdInCells(cells: List<String>): String? {
    val nonEmpty = cells.map { it.trim() }.filter { it.isNotEmpty() }
    ZERODHA_CLIENT_ID_FOR_RE.find(nonEmpty.joinToString(" "))
        ?.let { return it.groupValues[1].uppercase() }
    for ((idx, cellText) in nonEmpty.withIndex()) {
        val lower = cellText.lowercase()
        if ("client id" in lower || "user id" in lower) {
            ZERODHA_CLIENT_ID_TOKEN_RE.find(cellText)
                ?.let { return it.groupValues[1].uppercase() }
            if (idx + 1 < nonEmpty.size) {
                ZERODHA_CLIENT_ID_TOKEN_RE.find(nonEmpty[idx + 1])
                    ?.let { return it.groupValues[1].uppercase() }
            }
        }
    }
    return null
}

/**
 * zerodha.py:402-414 holdings / Tax P&L guidance, over the set of
 * normalised heading tokens seen above/instead of a tradebook header.
 */
internal fun zerodhaHoldingsOrPnlGuidance(tokens: Set<String>): String? = when {
    tokens.any { it in setOf("quantity_available", "average_price", "unrealized_p_l") } ||
        ("present_value" in tokens && "unrealized_p_l_pct" in tokens) ->
        "This file looks like a Zerodha Holdings snapshot rather than a Tradebook. " +
            "Please export your Tradebook from Zerodha Console → Reports → Tradebook (CSV or XLSX)."
    ("entry_date" in tokens && "exit_date" in tokens) ||
        ("buy_value" in tokens && "sell_value" in tokens) ->
        "This file looks like a Zerodha Tax P&L / P&L report rather than a Tradebook. " +
            "Please export your Tradebook from Zerodha Console → Reports → Tradebook (CSV or XLSX)."
    else -> null
}

/**
 * csv_guard.py:299-308 `cell_decimal`: commas ignored, plain number
 * only. Currency symbols, parentheses, units suffixes and null
 * tokens are NOT numbers here; the row is malformed, as in Chavanni.
 */
private fun zerodhaCellDecimal(raw: String?): BigDecimal? {
    val text = raw?.replace(",", "")?.trim().orEmpty()
    if (text.isEmpty()) return null
    // Python Decimal allows underscores only between digits.
    if ('_' in text && !Regex("""[+-]?(\d(_?\d)*)?(\.\d(_?\d)*)?([eE][+-]?\d(_?\d)*)?""")
            .matches(text)
    ) {
        return null
    }
    return try {
        BigDecimal(text.replace("_", ""))
    } catch (e: NumberFormatException) {
        null
    }
}

/**
 * zerodha.py:71-96 `_parse_date`, transliterated: mixed-separator
 * ISO-like first ten chars, then %Y-%m-%d / %d-%m-%Y / %d/%m/%Y /
 * %Y/%m/%d / %d-%b-%Y over the first 11 chars, then ISO basic/week
 * forms. No two-digit years, no Excel serials, no other formats.
 * Returns (date, before1900); a before-1900 date is a hard refusal
 * in the caller, an unparseable one a malformed-row skip.
 */
private fun zerodhaParseDate(raw: String?): Pair<java.time.LocalDate?, Boolean> {
    val s = raw?.trim().orEmpty()
    if (s.isEmpty()) return null to false
    var parsed: java.time.LocalDate? = null
    if (s.length >= 10 && s[4] in "-/" && s[7] in "-/") {
        parsed = try {
            java.time.LocalDate.parse(s.substring(0, 10).replace('/', '-'))
        } catch (e: RuntimeException) {
            null
        }
    }
    if (parsed == null) {
        val candidate = s.take(11).trim()
        // Python %Y is four digits and %b three letters; Java's
        // uuuu/MMM would also read "24" and "April", so the shape
        // is pinned before parsing.
        for ((shape, pattern) in listOf(
            Regex("""\d{4}-\d{1,2}-\d{1,2}""") to "uuuu-M-d",
            Regex("""\d{1,2}-\d{1,2}-\d{4}""") to "d-M-uuuu",
            Regex("""\d{1,2}/\d{1,2}/\d{4}""") to "d/M/uuuu",
            Regex("""\d{4}/\d{1,2}/\d{1,2}""") to "uuuu/M/d",
            Regex("""\d{1,2}-[A-Za-z]{3}-\d{4}""") to "d-MMM-uuuu",
        )) {
            if (!shape.matches(candidate)) continue
            parsed = try {
                java.time.LocalDate.parse(
                    candidate,
                    java.time.format.DateTimeFormatter.ofPattern(
                        pattern, java.util.Locale.ENGLISH,
                    ).withResolverStyle(java.time.format.ResolverStyle.STRICT),
                )
            } catch (e: RuntimeException) {
                null
            }
            if (parsed != null) break
        }
    }
    if (parsed == null) {
        val head = s.take(10)
        parsed = when {
            Regex("""\d{8}""").matches(head) -> try {
                java.time.LocalDate.of(
                    head.substring(0, 4).toInt(),
                    head.substring(4, 6).toInt(),
                    head.substring(6, 8).toInt(),
                )
            } catch (e: RuntimeException) {
                null
            }
            else -> Regex("""(\d{4})-W(\d{2})-(\d)""").matchEntire(head)?.let { m ->
                try {
                    java.time.LocalDate.of(m.groupValues[1].toInt(), 1, 4)
                        .with(java.time.temporal.WeekFields.ISO.weekOfWeekBasedYear(), m.groupValues[2].toLong())
                        .with(java.time.temporal.WeekFields.ISO.dayOfWeek(), m.groupValues[3].toLong())
                } catch (e: RuntimeException) {
                    null
                }
            }
        }
    }
    if (parsed == null) return null to false
    return parsed to (parsed < java.time.LocalDate.of(1900, 1, 1))
}

/** disclosure_rows.py:79-91 `valid_isin` (kind decision only). */
private fun zerodhaValidIsin(isin: String?): String? {
    val code = isin?.trim()?.uppercase().orEmpty()
    if (!Regex("""[A-Z]{2}[A-Z0-9]{9}[0-9]""").matches(code)) return null
    if (!code.startsWith("IN") && !isinCheckDigitValid(code)) return null
    return code
}

private val ZERODHA_KNOWN_ETF_TICKERS = setOf(
    "MON100", "MOM100", "MAFANG", "MASPTOP50", "MOM50", "MOVALUE",
    "MOGSEC", "MONQ50", "MONIFTY500", "MOSMALL250", "MOMOMENTUM",
    "MODEFENCE", "ICICIB22", "HDFCNIFTY", "HDFCSENSEX", "HDFCNIFBAN",
    "HDFCNIF100", "HDFCNEXT50", "HDFCMID150", "HDFCSML250", "HDFCGOLD",
    "HDFCSILVER", "HDFCLIQUID", "UTINEXT50", "EBANK", "EGOLD",
    "ESILVER", "BHARAT22", "GOLDSHARE", "QGOLDHALF", "QNIFTY",
    "BSLNIFTY", "AXISNIFTY", "AXISGOLD", "AXISILVER", "KOTAKNIFTY",
    "KOTAKGOLD", "KOTAKNV20", "KOTAKPSUBK", "KOTAKIT", "KOTAKALPHA",
    "KOTAKMNC", "KOTAKLOVOL", "KOTAKSILV", "TATSILV", "TATAGOLD",
    "LIQUIDADD", "LIQUIDPLUS", "LIQUID1", "LIQUIDCASE", "GOLDCASE",
    "SILVERCASE", "TOP100CASE", "MID150CASE", "NIFTYCASE", "LICNMID100",
    "MANXT50", "MAHKTECH", "EVINDIA", "NIFTY50ADD", "SENSEXADD",
    "MIDQ50ADD", "NIFTYQLITY", "NV20", "NIFTY1", "BANKNIFTY1",
    "MAKEINDIA",
)

/**
 * ledger/models.py:245-291 `is_etf_instrument` as the Zerodha
 * parser calls it (name = ticker = symbol, no category): FoF words
 * veto, an INF ISIN under the equity check is a fund unit, ETF/BEES
 * words and known/suffixed tickers decide. SGB tranche ISINs are
 * judged in [zerodhaInstrumentKind] before this equity hint.
 */
private fun zerodhaIsEtf(checkKind: String, symbol: String, isin: String?): Boolean {
    if (Regex("""(?i)\b(?:fof|fund\s+of\s+funds?|fund-of-funds?|feeder)\b""")
            .containsMatchIn(symbol)
    ) {
        return false
    }
    if (checkKind == "equity" && isin?.startsWith("INF") == true) return true
    if (Regex("""(?i)\b(?:etfs?|exchange\s+traded)\b""").containsMatchIn(symbol)) {
        return true
    }
    if (Regex("""(?i)(?:\bbees\b|[a-z0-9]bees\b)""").containsMatchIn(symbol)) {
        return true
    }
    val ticker = symbol.trim().uppercase()
        .replace(Regex("""(?:-EQ|-BE|\.NS|\.BO)$"""), "")
    return ticker in ZERODHA_KNOWN_ETF_TICKERS ||
        ticker.endsWith("BEES") || ticker.endsWith("ETF") ||
        ticker.endsWith("IETF") || ticker.startsWith("SETF") ||
        ticker.startsWith("NETF") || ticker.startsWith("EBBETF")
}

/**
 * SGB tranche ISINs (Chavanni `sgb_tranches.csv` @82c60bf,
 * `sgb.py tranche_for_isin`). A tranche ISIN is a sovereign gold
 * bond whatever the symbol column calls it; without the table a
 * non-SGB-prefixed symbol fell through to the equity hint.
 */
internal val SGB_TRANCHE_ISINS = setOf(
    "IN0020150085", "IN0020150101", "IN0020150119", "IN0020160027",
    "IN0020160043", "IN0020160076", "IN0020160126", "IN0020170018",
    "IN0020170034", "IN0020170059", "IN0020170067", "IN0020170075",
    "IN0020170083", "IN0020170091", "IN0020170109", "IN0020170117",
    "IN0020170125", "IN0020170133", "IN0020170141", "IN0020170158",
    "IN0020170166", "IN0020180033", "IN0020180249", "IN0020180314",
    "IN0020180389", "IN0020180462", "IN0020180561", "IN0020190073",
    "IN0020190081", "IN0020190107", "IN0020190115", "IN0020190370",
    "IN0020190388", "IN0020190461", "IN0020190537", "IN0020190545",
    "IN0020190552", "IN0020200062", "IN0020200088", "IN0020200104",
    "IN0020200146", "IN0020200161", "IN0020200195", "IN0020200203",
    "IN0020200286", "IN0020200377", "IN0020200385", "IN0020200393",
    "IN0020200427", "IN0020210053", "IN0020210061", "IN0020210087",
    "IN0020210111", "IN0020210129", "IN0020210145", "IN0020210178",
    "IN0020210228", "IN0020210236", "IN0020210319", "IN0020220045",
    "IN0020220078", "IN0020220110", "IN0020220169", "IN0020230069",
    "IN0020230093", "IN0020230168", "IN0020230184",
)

/**
 * instrument_kind.py:74-94 `instrument_kind_for_row` with
 * file_kind=None, as zerodha.py:766-795 calls it: MF segment ->
 * mutual_fund (etf when the symbol says so), else sgb / etf /
 * equity. The SGB tranche-ISIN check (instrument_kind.py:39-52
 * `sgb_instrument`) runs before the ETF/equity hint, so a gold
 * bond printed under an equity-like symbol is still `sgb`.
 */
private fun zerodhaInstrumentKind(
    segment: String,
    symbol: String,
    isin: String?,
): String {
    val code = zerodhaValidIsin(isin)
    if (segment == "MF") {
        return if (zerodhaIsEtf("mutual_fund", symbol, code)) {
            "etf"
        } else {
            "mutual_fund"
        }
    }
    val sgb = (code != null && code in SGB_TRANCHE_ISINS) ||
        symbol.trim().uppercase().startsWith("SGB") ||
        Regex("""(?i)^\s*(?:sgb|sovereign\s+gold\s+bond)\b""")
            .containsMatchIn(symbol)
    if (sgb) return "sgb"
    if (zerodhaIsEtf("equity", symbol, code)) return "etf"
    return "equity"
}

/** zerodha.py `_USED_COLUMNS` + MAX_FIELD_CHARS (models.py:18). */
private val ZERODHA_USED_COLUMNS = listOf(
    "symbol", "segment", "trade_type", "type", "quantity", "price",
    "trade_date", "order_execution_time", "isin", "exchange", "series",
    "trade_id", "order_id",
)
private const val ZERODHA_MAX_FIELD_CHARS = 300

/**
 * Zerodha Console tradebook (equity/ETF/Coin MF), transliterated
 * from zerodha.py parse_zerodha_tradebook: canonical first-wins
 * headers per section (sheet), status judged on trade candidates
 * only, exact segment allowlist with no synonyms, exact
 * buy/b/sell/s, quantity > 0 and price >= 0 (negative is a
 * malformed skip, never a flip or a null-price commit), Chavanni
 * date formats, empty-symbol rows excluded even with an ISIN,
 * ISIN upper-cased as-is, no-ISIN identity EXCHANGE:SYMBOL
 * (default NSE), intra-file trade-id dedup case-sensitive,
 * charges columns ignored (charges unknown, never summed),
 * file-level account (preamble/filename client id, else
 * ZERODHA-PRIMARY; a client_id column is not identity), MF
 * segment kind carried in InstrumentRef + rawFields["kind"],
 * chronological BUY-first sort before occurrence indexing, and
 * coverage period = min/max event date.
 */
object ZerodhaTradebookParser : TabularParser, KnownHeaders {
    override val source = SourceKind.ZERODHA_TRADEBOOK

    override val knownHeaders: Set<String> =
        ZERODHA_HEADER_ALIASES.keys +
            ZERODHA_HEADER_ALIASES.keys.map { it.replace('_', ' ') } +
            setOf("auction", "status", "order status")

    override fun headerConfidence(headers: List<String>): Double {
        // Detection is Chavanni's literal signature ONLY
        // (zerodha.py:929-966 `_is_tradebook_csv_head`): symbol/
        // scrip + trade_date/order_execution_time + trade_type/
        // buy/sell + quantity/qty + price as substrings of the
        // joined heading row. The canonical HEADER_ALIASES are
        // parse-time only: alias-matching them here (the old
        // 0.96) misrouted generic, Groww/Kuvera MF, Upstox and
        // Kotak files whose headings merely alias onto the
        // tradebook shape (scheme_name/date/type/units/nav,
        // scrip_name/side, security/transaction_type/rate...).
        // Coin MF (Scheme Name,ISIN,Date,Type,Units,NAV,Segment)
        // does NOT satisfy the signature and Chavanni does not
        // detect it as Zerodha either; it routes elsewhere and
        // only a forced Zerodha parse reads it via the aliases.
        // A folio column makes it an MF folio statement
        // (Groww/Kuvera), never a tradebook: Zerodha has no folio.
        val folio = headers.any {
            zerodhaNormHeader(it) in setOf("folio", "folio_number", "folio_no")
        }
        if (folio || headers.size < 4) return 0.0
        return if (zerodhaIsTradebookCsvHead(
                headers.joinToString(",").lowercase(),
            )
        ) {
            // Below exact broker recipes (1.0) and depository (0.97).
            0.96
        } else {
            0.0
        }
    }

    private data class ZRow(
        val row: TabularRow,
        val headers: List<String>,
        val data: Map<String, String>,
        val trade: Boolean,
    )

    override fun parse(data: TabularData): ParseResult {
        // Sections: consecutive rows sharing one header list (one
        // per XLSX sheet; CSV is a single section). Rows carry
        // their section headers; data.headers is the first section.
        val sections = mutableListOf<Pair<List<String>, MutableList<TabularRow>>>()
        for (row in data.rows) {
            val headers = row.headers ?: data.headers
            if (sections.isEmpty() || sections.last().first != headers) {
                sections += headers to mutableListOf<TabularRow>()
            }
            sections.last().second += row
        }
        if (sections.isEmpty()) {
            sections += data.headers to mutableListOf<TabularRow>()
        }
        val anyTradebook = sections.any { (headers, _) ->
            zerodhaIsTradebookHeader(zerodhaCanonicalHeaders(headers))
        }
        if (!anyTradebook) {
            val tokens = sections.flatMap { (headers, _) ->
                headers.map(::zerodhaNormHeader)
            }.toSet()
            throw CsvException(
                zerodhaHoldingsOrPnlGuidance(tokens)
                    ?: "Zerodha tradebook header row not found (expected columns: symbol, " +
                    "trade_date/order_execution_time, trade_type, quantity, price)",
            )
        }

        val accountMasked = data.preambleAccountMasked ?: "ZERODHA-PRIMARY"
        // Hash of the FULL client id, captured before masking in
        // the preamble/filename scan; hashing the masked form
        // would collide ABC1234 with XYZ1234 (both XXX1234).
        // The masked-form fallback only covers a TabularData built
        // without the identity scan (legacy/direct construction).
        val hash = data.preambleAccountHash
            ?: zerodhaAccountHash(accountMasked)

        val warnings = data.warnings.toMutableList()
        var skipped = 0
        var malformedRows = 0
        var intraDups = 0
        var zeroPriceRows = 0
        val skippedSegments = linkedMapOf<String, MutableList<Int>>()
        val statusSkips = linkedMapOf<String, Pair<String, MutableList<Int>>>()
        val emptyStatusRows = mutableListOf<Pair<Int, String>>()
        val missingIsinSymbols = sortedSetOf<String>()
        val seenTradeKeys = mutableSetOf<List<String>>()
        // First accepted file row wins per instrument (zerodha.py
        // instruments dict, :782-795): a later row for the same
        // inst_key under another segment does not re-kind it.
        val firstKindByInstKey = mutableMapOf<String, Pair<String, String>>()
        // Staged for the chronological sort: (date, execTime,
        // buyFirst, fileIndex, tx). fileIndex counts symbol rows
        // in file order, as zerodha.py enumerates parse_rows.
        val staged = mutableListOf<
            Tuple5<java.time.LocalDate, String, Int, Int, ParsedTransaction>
            >()
        var parseIndex = 0

        for ((headers, sectionRows) in sections) {
            val canon = zerodhaCanonicalHeaders(headers)
            val knownPositions = headers.indices.filter { idx ->
                val norm = zerodhaNormHeader(headers[idx])
                (ZERODHA_HEADER_ALIASES[norm] ?: norm) in ZERODHA_KNOWN_COLUMNS
            }.toSet()
            val zrows = sectionRows
                .filter { row -> row.fields.any { it.isNotBlank() } }
                .map { row ->
                    val values = row.fields.map { it.trim() }
                    val map = mutableMapOf<String, String>()
                    for (idx in 0 until minOf(canon.size, values.size)) {
                        val key = canon[idx]
                        if (key.isNotEmpty() && key !in map) map[key] = values[idx]
                    }
                    ZRow(row, headers, map, zerodhaIsTradeCandidate(map))
                }
            val statusResult = detectStatusColumns(
                headings = headers,
                rows = zrows.map {
                    StatusRow(it.row.lineNumber, it.row.fields, it.trade)
                },
                knownColumns = knownPositions,
            )
            val statusColumns = statusResult.columns
            val issueByLine = statusResult.issues.groupBy { it.line }
            // Empty status on trade rows, when the column is filled
            // on other trade rows (zerodha.py:618-636,873-885).
            for (idx in statusColumns) {
                val tradeRows = zrows.filter { it.trade }
                val values = tradeRows.map { zrow ->
                    zrow to (zrow.row.fields.getOrNull(idx)?.trim().orEmpty())
                }
                if (values.any { it.second.isNotEmpty() } &&
                    values.any { it.second.isEmpty() }
                ) {
                    for ((zrow, value) in values) {
                        if (value.isEmpty()) {
                            val item = zrow.row.lineNumber to
                                (zrow.data["symbol"]?.trim().orEmpty())
                            if (item !in emptyStatusRows) {
                                emptyStatusRows += item
                            }
                        }
                    }
                }
            }

            for (zrow in zrows) {
                val row = zrow.row
                val line = row.lineNumber
                val map = zrow.data
                val rawSymbol = map["symbol"]?.trim()?.uppercase().orEmpty()
                // Empty symbol: excluded even with an ISIN
                // (zerodha.py:591-592,650-652).
                if (rawSymbol.isEmpty()) {
                    skipped++
                    continue
                }
                parseIndex++
                // Status, on trade candidates only
                // (zerodha.py:654-686). A non-candidate's status
                // word is never judged; segment/malformed rules
                // below decide that row.
                var closedStatus = false
                val closedStatusLabels = mutableListOf<String>()
                var statusQuestion: String? = null
                if (zrow.trade) {
                    for (issue in issueByLine[line].orEmpty()) {
                        statusQuestion = "Order status " +
                            "'${maskPansInText(issue.text).take(40)}' in column " +
                            "'${maskPansInText(issue.columnLabel).take(40)}' is not a " +
                            "recognised executed state; status question: choose " +
                            "whether this status means use these rows or leave " +
                            "these rows out - row kept unclassified for review " +
                            "until answered"
                    }
                    for (idx in statusColumns) {
                        val rawStatus = row.fields.getOrNull(idx)?.trim().orEmpty()
                        if (rawStatus.isEmpty()) continue
                        val display = rawStatus.replace(Regex("""\s+"""), " ")
                        when (statusWordSuggestion(display)) {
                            null -> statusQuestion = "Order status " +
                                "'${maskPansInText(display).take(40)}' is not a " +
                                "recognised executed state; status question: " +
                                "choose whether this status means use these " +
                                "rows or leave these rows out - row kept " +
                                "unclassified for review until answered"
                            StatusMeaning.LEAVE_OUT -> {
                                closedStatus = true
                                closedStatusLabels += display.take(60)
                            }
                            StatusMeaning.USE -> Unit
                        }
                    }
                }
                // Unknown beats closed: a row carrying both a
                // closed word and an unknown status word is a
                // question first (Chavanni raises the mapping
                // question before any row is left out,
                // zerodha.py:618-686), never a silent closed skip
                // that swallows the unknown word.
                if (closedStatus && statusQuestion == null) {
                    for (label in closedStatusLabels) {
                        val entry = statusSkips.getOrPut(normKey(label)) {
                            label to mutableListOf()
                        }
                        if (line !in entry.second) entry.second += line
                    }
                    skipped++
                    continue
                }
                // Over-long used field (zerodha.py:687-704): a
                // trade-word row refuses the file, a note row is
                // a malformed skip.
                val tooLong = ZERODHA_USED_COLUMNS.firstOrNull { col ->
                    (map[col]?.length ?: 0) > ZERODHA_MAX_FIELD_CHARS
                }
                if (tooLong != null) {
                    val word = map["trade_type"]?.trim()?.lowercase().orEmpty()
                    if (word in setOf("buy", "b", "sell", "s")) {
                        throw CsvException(
                            "Zerodha tradebook line $line: $tooLong has more than " +
                                "$ZERODHA_MAX_FIELD_CHARS characters. Correct it and try again.",
                        )
                    }
                    malformedRows++
                    skipped++
                    warnings += "Line $line (${rawSymbol.take(40)}): skipped, " +
                        "$tooLong is too long for a trade."
                    continue
                }
                val symbol = normalizeSymbol(rawSymbol) ?: rawSymbol
                // Segment allowlist exact: Equity/CNC/NSE_EQ are
                // NOT synonyms in the Zerodha path
                // (zerodha.py:61,707-710).
                val segment = map["segment"]?.trim()?.uppercase().orEmpty()
                if (segment !in ALLOWED_SEGMENTS) {
                    skippedSegments.getOrPut(segment) { mutableListOf() } += line
                    skipped++
                    continue
                }
                val tradeType = map["trade_type"]?.trim()?.lowercase().orEmpty()
                val eventType = when (tradeType) {
                    "buy", "b" -> TxType.BUY
                    "sell", "s" -> TxType.SELL
                    else -> {
                        malformedRows++
                        skipped++
                        warnings += "Line $line ($symbol): skipped unsupported " +
                            "trade_type '$tradeType'."
                        continue
                    }
                }
                val qty = zerodhaCellDecimal(map["quantity"])
                val price = zerodhaCellDecimal(map["price"])
                if (qty == null || price == null ||
                    qty.signum() <= 0 || price.signum() < 0
                ) {
                    malformedRows++
                    skipped++
                    warnings += "Line $line ($symbol): skipped malformed quantity/price."
                    continue
                }
                if (price.signum() == 0) zeroPriceRows++
                val dateRaw = map["trade_date"]?.ifEmpty { null }
                    ?: map["order_execution_time"]
                val (tradeDate, before1900) = zerodhaParseDate(dateRaw)
                if (before1900) {
                    throw CsvException(
                        "Zerodha tradebook line $line ($symbol): trade_date must be " +
                            "on or after 1900-01-01.",
                    )
                }
                if (tradeDate == null) {
                    malformedRows++
                    skipped++
                    warnings += "Line $line ($symbol): skipped invalid trade_date."
                    continue
                }
                // ISIN upper-cased as-is, no shape drop
                // (zerodha.py:754).
                val isin = map["isin"]?.trim()?.uppercase()?.ifEmpty { null }
                if (isin == null) missingIsinSymbols += symbol
                val exchange = map["exchange"]?.trim()?.uppercase()
                    ?.ifEmpty { null } ?: "NSE"
                val series = map["series"]?.trim()?.uppercase().orEmpty()
                val tradeId = map["trade_id"]?.trim()?.ifEmpty { null }
                val orderId = map["order_id"]?.trim()?.ifEmpty { null }
                val execTime = map["order_execution_time"]?.trim().orEmpty()
                val amountWarnings = mutableListOf<String>()
                val amount = boundedDerivedAmount(qty, price, amountWarnings)
                warnings += amountWarnings.map { "Line $line ($symbol): $it" }
                val instKey = isin ?: "$exchange:$symbol"
                // Intra-file trade-id dedup, case-sensitive
                // (zerodha.py:767-778). Order id never dedups and
                // never becomes the external identity.
                if (tradeId != null) {
                    val key = listOf(
                        exchange, eventType.name, instKey,
                        tradeDate.toString(), tradeId,
                    )
                    if (!seenTradeKeys.add(key)) {
                        intraDups++
                        skipped++
                        continue
                    }
                }
                // inst_key is ISIN or EXCHANGE:SYMBOL with the row
                // exchange defaulting to NSE even for MF
                // (zerodha.py:754-782); the instrument exchange
                // field is AMFI for MF, carried separately. First
                // accepted file row wins kind + instrument
                // exchange per inst_key.
                val (kind, instExchange) = firstKindByInstKey.getOrPut(instKey) {
                    zerodhaInstrumentKind(segment, symbol, isin) to
                        if (segment == "MF") "AMFI" else exchange
                }
                val rowWarnings = row.repairWarnings.toMutableList()
                if (map["auction"]?.trim()?.lowercase() in setOf("true", "yes", "1")) {
                    rowWarnings += "Auction trade"
                }
                statusQuestion?.let { rowWarnings += it }
                val rawFields = rawFieldMap(headers, row).toMutableMap()
                rawFields["kind"] = kind
                rawFields["instrument_kind"] = kind
                rawFields["instrument_key"] = instKey
                rawFields["exchange"] = instExchange
                if (segment.isNotEmpty()) rawFields["segment"] = segment
                if (series.isNotEmpty()) rawFields["series"] = series
                tradeId?.let { rawFields["trade_id"] = it }
                orderId?.let { rawFields["order_id"] = it }
                if (execTime.isNotEmpty()) {
                    rawFields["order_execution_time"] = execTime
                }
                val tx = finishRow(
                    ParsedTransaction(
                        source = source,
                        sourceRow = line,
                        externalId = tradeId,
                        instrument = InstrumentRef(
                            isin = isin,
                            symbol = symbol,
                            name = symbol,
                            kind = kind,
                            exchange = instExchange,
                            instrumentKey = instKey,
                        ),
                        type = if (statusQuestion != null) {
                            null
                        } else if (kind == "mutual_fund") {
                            mfType(eventType)
                        } else {
                            eventType
                        },
                        rawType = map["trade_type"],
                        tradeDate = tradeDate,
                        quantity = qty,
                        price = price,
                        amount = amount,
                        charges = null,
                        currency = "INR",
                        accountMasked = accountMasked,
                        accountHash = hash,
                        panMasked = data.preamblePanMasked,
                        notes = listOfNotNull(
                            "Exchange: $exchange",
                            segment.ifEmpty { null }?.let { "Segment: $it" },
                            series.ifEmpty { null }?.let { "Series: $it" },
                        ).joinToString("; "),
                        warnings = rowWarnings,
                        rawFields = withAccountHash(rawFields, hash),
                    ),
                )
                staged += Tuple5(
                    tradeDate, execTime,
                    if (eventType == TxType.BUY) 0 else 1,
                    parseIndex, tx,
                )
            }
        }

        // Chronological, BUY before SELL at one timestamp, file
        // order last (zerodha.py:822-843); occurrence indexes are
        // assigned in that sorted order per dedup key
        // (zerodha.py:839-861), so identical twins both import
        // and preview compares their count against the ledger.
        val sorted = staged.sortedWith(
            compareBy({ it.first }, { it.second }, { it.third }, { it.fourth }),
        )
        val seenOccurrence = mutableMapOf<String, Int>()
        val transactions = sorted.map { entry ->
            val tx = entry.fifth
            val dedupKey = tx.chavanniDedupKey()
            if (dedupKey == null) {
                tx
            } else {
                val occurrence = seenOccurrence.getOrDefault(dedupKey, 0)
                seenOccurrence[dedupKey] = occurrence + 1
                tx.copy(
                    rawFields = tx.rawFields + mapOf(
                        "dedup_key" to dedupKey,
                        "occurrence_index" to occurrence.toString(),
                    ),
                )
            }
        }

        if (statusSkips.isNotEmpty()) {
            val total = statusSkips.values.sumOf { it.second.size }
            val bits = statusSkips.values.joinToString("; ") { (label, lines) ->
                "$label (${zerodhaRowRef(lines)})"
            }
            warnings += "Left out $total row(s) with a closed order status " +
                "(non-executed): $bits."
        }
        if (emptyStatusRows.isNotEmpty()) {
            val shown = emptyStatusRows.sortedBy { it.first }.take(10)
                .joinToString { (line, symbol) ->
                    if (symbol.isNotEmpty()) "line $line ($symbol)" else "line $line"
                }
            val rest = emptyStatusRows.size - 10
            warnings += "Status is empty on $shown" +
                (if (rest > 0) " and $rest more" else "") +
                "; those rows were imported."
        }
        if (skippedSegments.isNotEmpty()) {
            val segText = skippedSegments.entries.sortedBy { it.key }
                .joinToString { (segment, lines) ->
                    "$segment:${lines.size} ${zerodhaRowRef(lines)}"
                }
            warnings += "Skipped ${skippedSegments.values.sumOf { it.size }} " +
                "non-delivery segment row(s) ($segText); only EQ/MF/delivery " +
                "rows are imported."
        }
        if (intraDups > 0) {
            warnings += "Skipped $intraDups duplicate row(s) sharing an " +
                "identical trade_id inside the file."
        }
        if (malformedRows > 0) {
            warnings += "Total malformed rows skipped: $malformedRows."
        }
        if (zeroPriceRows > 0) {
            warnings += "$zeroPriceRows row(s) had zero execution price; " +
                "verify cost basis."
        }
        if (missingIsinSymbols.isNotEmpty()) {
            warnings += "No ISIN for symbol(s): " +
                "${missingIsinSymbols.joinToString()}. These rows are saved " +
                "as a share without an ISIN, separate from one with an ISIN, " +
                "unless you confirm they're the same."
        }
        if (transactions.isNotEmpty()) {
            warnings += "Zerodha tradebook carries no charges/taxes; " +
                "charges are unknown (null), not zero"
        }
        if (accountMasked == "ZERODHA-PRIMARY" && transactions.isNotEmpty()) {
            warnings += "No Zerodha client id was found in the file " +
                "preamble or file name, so these trades are recorded " +
                "under ZERODHA-PRIMARY (unidentified account). If the " +
                "same trades are later imported from a file that " +
                "names the account, they will be shown as " +
                "duplicate-or-conflict questions, not imported twice."
        }
        // Coverage is over classified trades only: an
        // unknown-status row is kept unclassified for review and
        // must not stretch the statement period (its date may be
        // a cancelled order's, not a trade's).
        val dates = transactions.filter { it.type != null }
            .mapNotNull { it.tradeDate }
        return ParseResult(
            source = source,
            transactions = transactions,
            panMasked = data.preamblePanMasked,
            accountMasked = accountMasked,
            accountHash = hash,
            periodStart = dates.minOrNull(),
            periodEnd = dates.maxOrNull(),
            warnings = warnings,
            skippedRows = skipped,
        )
    }
}

/** zerodha.py:495-501 `_row_ref`. */
private fun zerodhaRowRef(lines: List<Int>): String {
    val shown = lines.take(10).joinToString()
    val rest = lines.size - 10
    return "line${if (lines.size != 1) "s" else ""} $shown" +
        if (rest > 0) " and $rest more" else ""
}

/** zerodha.py:462-492 `_is_trade_candidate`. */
private fun zerodhaIsTradeCandidate(map: Map<String, String>): Boolean {
    if (map["symbol"]?.trim().isNullOrEmpty()) return false
    val segment = map["segment"]?.trim()?.uppercase().orEmpty()
    if (segment !in ALLOWED_SEGMENTS) return false
    val tradeType = map["trade_type"]?.trim()?.lowercase().orEmpty()
    if (tradeType !in setOf("buy", "b", "sell", "s")) return false
    val qty = zerodhaCellDecimal(map["quantity"])
    val price = zerodhaCellDecimal(map["price"])
    if (qty == null || price == null || qty.signum() <= 0 || price.signum() < 0) {
        return false
    }
    val (date, before1900) = zerodhaParseDate(
        map["trade_date"]?.ifEmpty { null } ?: map["order_execution_time"],
    )
    return date != null && !before1900
}

private data class Tuple5<A, B, C, D, E>(
    val first: A,
    val second: B,
    val third: C,
    val fourth: D,
    val fifth: E,
)

/**
 * Groww exports: stock order history and mutual-fund transactions are both
 * handled; the shape is chosen from the headers (scheme/folio/NAV/units
 * means mutual fund).
 */
object GrowwParser : TabularParser, KnownHeaders {
    override val source = SourceKind.GROWW

    private val aliases = mapOf(
        "symbol" to listOf("symbol", "stock symbol", "trading symbol"),
        "name" to listOf("stock name", "scheme name", "fund name", "name", "security name"),
        "isin" to listOf("isin", "isin code"),
        "folio" to listOf("folio", "folio number", "folio no"),
        "type" to listOf("transaction type", "order type", "type", "buy/sell", "action", "narration"),
        "buyQuantity" to listOf("buy quantity", "buy qty"),
        "sellQuantity" to listOf("sell quantity", "sell qty"),
        "quantity" to listOf("filled quantity", "executed quantity", "quantity", "qty", "units", "units allotted"),
        "price" to listOf("price", "avg price", "average price", "nav", "nav (inr)", "price (inr)", "execution price"),
        "amount" to listOf("amount", "amount (inr)", "value", "total amount", "investment amount", "net amount"),
        "tradeDate" to listOf(
            "execution date and time", "execution datetime", "date", "order date",
            "execution date", "transaction date", "trade date",
        ),
        "externalId" to listOf(
            "exchange order id", "order id", "orderid", "transaction id", "reference id",
        ),
        "status" to listOf("status", "order status", "order state", "order result"),
        "exchange" to listOf("exchange"),
        "segment" to listOf("segment", "market segment", "product", "product type"),
        "account" to listOf("account", "account number", "client id", "client_id", "demat account"),
        "charges" to listOf("charges", "brokerage", "fees"),
    )

    override val knownHeaders: Set<String> =
        aliases.values.flatten().toSet() + CHARGE_COMPONENT_HEADERS + CHARGE_TOTAL_HEADERS

    override fun headerConfidence(headers: List<String>): Double {
        if (GROWW_RECIPE.matches(headers)) return 1.0
        // Groww headers are generic words; cap confidence so a distinctive
        // Zerodha/Upstox/Kuvera signature wins, and let the user force
        // Groww in review when detection is ambiguous.
        // Real Groww order history: Stock name, Symbol, ISIN, Type,
        // Quantity, Value, Exchange, Exchange Order Id,
        // Execution date and time, Order status (no Price column).
        val score = signatureConfidence(
            headers,
            listOf(
                "stock name", "symbol", "type", "quantity", "value",
                "exchange order id", "execution date and time", "order status",
            ),
        )
        val mfScore = signatureConfidence(headers, listOf("scheme name", "folio", "nav", "units", "amount"))
        return maxOf(score, mfScore) * 0.85
    }

    override fun parse(data: TabularData): ParseResult {
        requireBrokerHeaders(
            "Groww", data.headers, aliases,
            listOf(
                "date" to listOf("tradeDate"),
                "name/ISIN/ticker" to listOf("name", "isin", "symbol"),
                "quantity" to listOf("quantity", "buyQuantity", "sellQuantity"),
                "price or amount" to listOf("price", "amount"),
                "type" to listOf("type", "buyQuantity", "sellQuantity"),
            ),
        )
        val recipe = GROWW_RECIPE.takeIf { it.matches(data.headers) }
        val usable = usableRows(data, knownHeaders)
        val extraStatus = ExtraStatusColumns(data, usable.rows, knownHeaders)
        var skipped = usable.skipped
        val warnings = (data.warnings + usable.warnings +
            listOfNotNull(netAmountWarning(data)) +
            listOfNotNull(recipe?.let {
                "Matched exact ordered-heading recipe ${it.id}; " +
                    "columns read positionally (amount before charges)"
            })).toMutableList()
        val transactions = mutableListOf<ParsedTransaction>()
        for (row in usable.rows) {
            val rowRecipe = recipe?.takeIf { row.headers == null }
            val r = RowReader(
                row.headers ?: data.headers, row, aliases,
                rowRecipe?.positional() ?: emptyMap(),
            )
            // Recipe status_words (toml:44-49) decide on the fast path;
            // unknown words are a status question, never a guess.
            val recipeStatus = rowRecipe?.statusWords?.entries
                ?.firstOrNull { it.key.equals(r.get("status")?.trim(), true) }?.value
            if (recipeStatus == "leave_out" ||
                (rowRecipe == null && isNonExecuted(r.get("status"))) ||
                extraStatus.leaveOut(row)
            ) {
                skipped++
                warnings += "Line ${row.lineNumber}: skipped non-executed order (status: ${maskPansInText(r.get("status").orEmpty())})"
                continue
            }
            if (!isAllowedSegment(r.get("segment"))) {
                skipped++
                warnings += "Line ${row.lineNumber}: skipped non-delivery segment row " +
                    "(${normalizedSegment(r.get("segment"))}); only EQ/MF/delivery rows are imported - F&O needs its own statement"
                continue
            }
            // Shape is per section: a file can carry a stock section and
            // then an MF section under a reordered header row.
            val normalized = (row.headers ?: data.headers).map(::normalizeHeader).toSet()
            val isMutualFund = listOf("schemename", "fundname", "folio", "folionumber", "nav", "units")
                .any { it in normalized } || r.get("folio") != null
            val rowWarnings = row.repairWarnings.toMutableList()
            val buySell = buySellQuantity(r, isMutualFund, rowWarnings)
            val quantitySigned = decimalCell(r.get("quantity"), rowWarnings)
                ?: buySell?.first
            val quantity = quantitySigned?.abs()
            val price = priceValue(r.get("price"), rowWarnings)
            val amountSigned = decimalCell(r.get("amount"), rowWarnings)
            val statedAmount = amountSigned?.abs()
            // Recipe [words] BUY/SELL decide first; other words fall
            // back to the broker vocabulary (Dividend/Bonus/...) so
            // the exact-heading fast path never narrows the type
            // language the alias path accepts. Unknown stays null.
            val mapped = when (r.get("type")?.trim()?.uppercase()) {
                "BUY" -> TxType.BUY
                "SELL" -> TxType.SELL
                else -> mapTxType(r.get("type"))
            }
            val baseType = when {
                mapped != null && isMutualFund -> mfType(mapped)
                mapped != null -> mapped
                else -> buySell?.second
            }
            val (signedType, signWarnings) = applySignConvention(baseType, r.get("type"), quantitySigned, amountSigned)
            rowWarnings += signWarnings
            val statusQ = statusQuestion(r.get("status"), recipeStatus)
                ?: extraStatus.question(row)
            statusQ?.let { rowWarnings += it }
            val type = if (statusQ != null) null else signedType
            amountMismatchWarning(statedAmount, quantity, price)?.let { rowWarnings += it }
            val (isin, symbol) = isinAndSymbol(r.get("isin"), r.get("symbol"), rowWarnings)
            val charges = chargesSummed(r, rowWarnings)
            val hash = accountHash(
                if (isMutualFund) "mf_folio" else "demat", "Groww",
                r.get("folio") ?: r.get("account"),
            )
            val (tradeDate, dateWarning) = dateCell(r.get("tradeDate"))
            dateWarning?.let { rowWarnings += it }
            val (resolvedQty, resolvedPrice, resolvedAmount) =
                resolveAmounts(type, statedAmount, quantity, price, rowWarnings)
            val tx = finishRow(
                ParsedTransaction(
                    source = source,
                    sourceRow = row.lineNumber,
                    externalId = r.get("externalId"),
                    instrument = InstrumentRef(
                        isin = isin,
                        symbol = symbol,
                        name = r.get("name"),
                        folioMasked = maskAccountRef(r.get("folio")),
                    ),
                    type = type,
                    rawType = r.get("type"),
                    tradeDate = tradeDate,
                    quantity = resolvedQty,
                    price = resolvedPrice,
                    amount = resolvedAmount,
                    charges = charges,
                    currency = "INR",
                    accountMasked = maskAccountRef(r.get("folio") ?: r.get("account"))
                        ?: data.preambleAccountMasked,
                    panMasked = data.preamblePanMasked,
                    notes = r.get("exchange")?.let { "Exchange: $it" },
                    warnings = rowWarnings,
                    rawFields = withAccountHash(
                        rawFieldMap(row.headers ?: data.headers, row), hash,
                    ),
                ),
            )
            // No trade-id dedup, no sort: mapped/recipe readers keep
            // file order and occurrence-index repeats (mapped.py).
            transactions += tx
        }
        return ParseResult(
            source, transactions,
            panMasked = data.preamblePanMasked,
            warnings = warnings + listOfNotNull(
                emptyStatusWarning(data, usable.rows, aliases),
            ), skippedRows = skipped,
        )
    }
}

/** Kuvera mutual-fund transaction report. See README for assumed columns. */
object KuveraParser : TabularParser, KnownHeaders {
    override val source = SourceKind.KUVERA

    private val aliases = mapOf(
        "name" to listOf("name of the fund", "scheme name", "fund name", "scheme", "fund", "name"),
        "isin" to listOf("isin"),
        "folio" to listOf("folio", "folio number", "folio no"),
        "type" to listOf("transaction type", "type", "order", "transaction", "action"),
        "amount" to listOf("amount (inr)", "amount", "investment amount", "transaction amount", "net amount"),
        "quantity" to listOf("units", "quantity", "units allotted"),
        "price" to listOf("nav", "nav (inr)", "price"),
        "tradeDate" to listOf("date", "transaction date", "trade date"),
        "externalId" to listOf("order id", "transaction id", "reference", "reference id"),
        "status" to listOf("status", "order status", "order state", "order result"),
        "segment" to listOf("segment", "market segment", "product", "product type"),
        "amc" to listOf("amc", "fund house"),
    )

    override val knownHeaders: Set<String> =
        aliases.values.flatten().toSet() + CHARGE_COMPONENT_HEADERS + CHARGE_TOTAL_HEADERS

    // Real Kuvera report: Date, Folio Number, Name of the Fund, ISIN,
    // Order, Units, NAV, Amount (INR).
    override fun headerConfidence(headers: List<String>): Double =
        if (KUVERA_RECIPE.matches(headers)) {
            1.0
        } else {
            signatureConfidence(
                headers,
                listOf(
                    "folio number", "name of the fund", "order", "units", "nav",
                    "amount (inr)", "scheme name", "transaction type",
                ),
            ) * 0.95
        }

    override fun parse(data: TabularData): ParseResult {
        requireBrokerHeaders(
            "Kuvera", data.headers, aliases,
            listOf(
                "date" to listOf("tradeDate"),
                "name/ISIN" to listOf("name", "isin"),
                "quantity" to listOf("quantity"),
                "price or amount" to listOf("price", "amount"),
                "type" to listOf("type"),
            ),
        )
        val recipe = KUVERA_RECIPE.takeIf { it.matches(data.headers) }
        val usable = usableRows(data, knownHeaders)
        val extraStatus = ExtraStatusColumns(data, usable.rows, knownHeaders)
        var skipped = usable.skipped
        val warnings = (data.warnings + usable.warnings +
            listOfNotNull(netAmountWarning(data)) +
            listOfNotNull(recipe?.let {
                "Matched exact ordered-heading recipe ${it.id}; " +
                    "columns read positionally (amount before charges)"
            })).toMutableList()
        val transactions = mutableListOf<ParsedTransaction>()
        for (row in usable.rows) {
            val rowRecipe = recipe?.takeIf { row.headers == null }
            val r = RowReader(
                row.headers ?: data.headers, row, aliases,
                rowRecipe?.positional() ?: emptyMap(),
            )
            if (isNonExecuted(r.get("status")) || extraStatus.leaveOut(row)) {
                skipped++
                warnings += "Line ${row.lineNumber}: skipped non-executed transaction (status: ${maskPansInText(r.get("status").orEmpty())})"
                continue
            }
            if (!isAllowedSegment(r.get("segment"))) {
                skipped++
                warnings += "Line ${row.lineNumber}: skipped non-delivery segment row " +
                    "(${normalizedSegment(r.get("segment"))}); only MF/delivery rows are imported - F&O needs its own statement"
                continue
            }
            val rowWarnings = row.repairWarnings.toMutableList()
            val quantitySigned = decimalCell(r.get("quantity"), rowWarnings)
            val quantity = quantitySigned?.abs()
            val price = priceValue(r.get("price"), rowWarnings)
            val amountSigned = decimalCell(r.get("amount"), rowWarnings)
            // Recipe [words] buy/sell decide first; other Order
            // words fall back to the MF vocabulary (IDCW Payout ->
            // DIVIDEND, SIP/Purchase/Redemption/Switch) so the
            // exact-heading fast path never narrows the language.
            val mappedType = when (r.get("type")?.trim()?.lowercase()) {
                "buy" -> TxType.BUY
                "sell" -> TxType.SELL
                else -> mapTxType(r.get("type"))
            }
            val (signedType, signWarnings) = applySignConvention(
                mfType(mappedType), r.get("type"), quantitySigned, amountSigned,
            )
            rowWarnings += signWarnings
            val statusQ = statusQuestion(r.get("status")) ?: extraStatus.question(row)
            statusQ?.let { rowWarnings += it }
            val type = if (statusQ != null) null else signedType
            amountMismatchWarning(amountSigned?.abs(), quantity, price)?.let { rowWarnings += it }
            val isin = cleanIsin(r.get("isin"), rowWarnings)
            val (tradeDate, dateWarning) = dateCell(r.get("tradeDate"))
            dateWarning?.let { rowWarnings += it }
            val (resolvedQty, resolvedPrice, resolvedAmount) =
                resolveAmounts(type, amountSigned?.abs(), quantity, price, rowWarnings)
            val charges = chargesSummed(r, rowWarnings)
            // Recipe fields: Folio Number is the account (toml fields[1]).
            val hash = accountHash("mf_folio", "Kuvera", r.get("folio"))
            val tx = finishRow(
                ParsedTransaction(
                    source = source,
                    sourceRow = row.lineNumber,
                    externalId = r.get("externalId"),
                    instrument = InstrumentRef(
                        isin = isin,
                        name = r.get("name"),
                        folioMasked = maskAccountRef(r.get("folio")),
                    ),
                    type = type,
                    rawType = r.get("type"),
                    tradeDate = tradeDate,
                    quantity = resolvedQty,
                    price = resolvedPrice,
                    amount = resolvedAmount,
                    charges = charges,
                    currency = "INR",
                    accountMasked = maskAccountRef(r.get("folio"))
                        ?: data.preambleAccountMasked,
                    panMasked = data.preamblePanMasked,
                    notes = r.get("amc")?.let { "AMC: $it" },
                    warnings = rowWarnings,
                    rawFields = withAccountHash(
                        rawFieldMap(row.headers ?: data.headers, row), hash,
                    ),
                ),
            )
            transactions += tx
        }
        return ParseResult(
            source, transactions,
            panMasked = data.preamblePanMasked,
            warnings = warnings + listOfNotNull(
                emptyStatusWarning(data, usable.rows, aliases),
            ), skippedRows = skipped,
        )
    }
}

/** Upstox tradebook / order history. See README for assumed columns. */
object UpstoxParser : TabularParser, KnownHeaders {
    override val source = SourceKind.UPSTOX

    private val aliases = mapOf(
        "symbol" to listOf("symbol", "trading symbol", "scrip", "instrument"),
        "name" to listOf("scrip name", "security name", "company name", "name"),
        "isin" to listOf("isin", "isin code"),
        "type" to listOf("trade type", "transaction type", "buy/sell", "side", "type", "narration"),
        "quantity" to listOf("quantity", "qty", "traded quantity"),
        "price" to listOf("price", "trade price", "average price", "avg price"),
        "amount" to listOf("trade value", "amount", "value", "net amount"),
        "tradeDate" to listOf("trade date", "date", "order date", "execution date"),
        "tradeId" to listOf("trade id", "tradeid", "trade num", "trade number", "trade no"),
        "orderId" to listOf("order id", "orderid"),
        "exchange" to listOf("exchange"),
        "segment" to listOf("segment", "market segment", "product", "product type"),
        "status" to listOf("status", "order status", "order state", "order result"),
        "account" to listOf("account", "account number", "client id", "client_id", "ucc"),
        "tradeTime" to listOf("trade time", "execution time", "order time"),
        "charges" to listOf("charges", "brokerage"),
    )

    override val knownHeaders: Set<String> =
        aliases.values.flatten().toSet() + CHARGE_COMPONENT_HEADERS + CHARGE_TOTAL_HEADERS

    // Real Upstox tradebook: Trade Date, Trade Time, Scrip Name, ISIN,
    // Exchange, Segment, Side, Quantity, Price, Trade Value, Trade Num.
    override fun headerConfidence(headers: List<String>): Double =
        if (UPSTOX_RECIPE.matches(headers)) {
            1.0
        } else {
            signatureConfidence(
                headers,
                listOf(
                    "scrip name", "side", "trade num", "trade value", "trade time",
                    "isin", "quantity", "price",
                ),
            ) * 0.95
        }

    override fun parse(data: TabularData): ParseResult {
        requireBrokerHeaders(
            "Upstox", data.headers, aliases,
            listOf(
                "date" to listOf("tradeDate"),
                "name/ISIN/ticker" to listOf("name", "isin", "symbol"),
                "quantity" to listOf("quantity"),
                "price or amount" to listOf("price", "amount"),
                "type" to listOf("type"),
            ),
        )
        val recipe = UPSTOX_RECIPE.takeIf { it.matches(data.headers) }
        val usable = usableRows(data, knownHeaders)
        val extraStatus = ExtraStatusColumns(data, usable.rows, knownHeaders)
        var skipped = usable.skipped
        val warnings = (data.warnings + usable.warnings +
            listOfNotNull(netAmountWarning(data)) +
            listOfNotNull(recipe?.let {
                "Matched exact ordered-heading recipe ${it.id}; " +
                    "columns read positionally (amount before charges)"
            })).toMutableList()
        val transactions = mutableListOf<ParsedTransaction>()
        for (row in usable.rows) {
            val rowRecipe = recipe?.takeIf { row.headers == null }
            val r = RowReader(
                row.headers ?: data.headers, row, aliases,
                rowRecipe?.positional() ?: emptyMap(),
            )
            if (isNonExecuted(r.get("status")) || extraStatus.leaveOut(row)) {
                skipped++
                warnings += "Line ${row.lineNumber}: skipped non-executed order (status: ${maskPansInText(r.get("status").orEmpty())})"
                continue
            }
            // Allowlist, not the old FO/CDS/MCX denylist: NFO/BFO/CUR/
            // FUTIDX etc. are non-delivery too (zerodha.py:61).
            if (!isAllowedSegment(r.get("segment"))) {
                skipped++
                warnings += "Line ${row.lineNumber}: skipped non-delivery segment row " +
                    "(${normalizedSegment(r.get("segment"))}); only EQ/MF/delivery rows are imported - F&O needs its own statement"
                continue
            }
            val rowWarnings = row.repairWarnings.toMutableList()
            val quantitySigned = decimalCell(r.get("quantity"), rowWarnings)
            val quantity = quantitySigned?.abs()
            val price = priceValue(r.get("price"), rowWarnings)
            val amountSigned = decimalCell(r.get("amount"), rowWarnings)
            val mappedType = when (r.get("type")?.trim()?.uppercase()) {
                "BUY" -> TxType.BUY
                "SELL" -> TxType.SELL
                else -> mapTxType(r.get("type"))
            }
            val (signedType, signWarnings) = applySignConvention(
                mappedType, r.get("type"), quantitySigned, amountSigned,
            )
            rowWarnings += signWarnings
            val statusQ = statusQuestion(r.get("status")) ?: extraStatus.question(row)
            statusQ?.let { rowWarnings += it }
            val type = if (statusQ != null) null else signedType
            amountMismatchWarning(amountSigned?.abs(), quantity, price)?.let { rowWarnings += it }
            val (isin, symbol) = isinAndSymbol(r.get("isin"), r.get("symbol"), rowWarnings)
            val charges = chargesSummed(r, rowWarnings)
            val hash = accountHash("demat", "Upstox", r.get("account"))
            val (tradeDate, dateWarning) = dateCell(r.get("tradeDate"))
            dateWarning?.let { rowWarnings += it }
            val (resolvedQty, resolvedPrice, resolvedAmount) =
                resolveAmounts(type, amountSigned?.abs(), quantity, price, rowWarnings)
            val tx = finishRow(
                ParsedTransaction(
                    source = source,
                    sourceRow = row.lineNumber,
                    externalId = r.get("tradeId") ?: r.get("orderId"),
                    instrument = InstrumentRef(
                        isin = isin,
                        symbol = symbol,
                        name = r.get("name"),
                    ),
                    type = type,
                    rawType = r.get("type"),
                    tradeDate = tradeDate,
                    quantity = resolvedQty,
                    price = resolvedPrice,
                    amount = resolvedAmount,
                    charges = charges,
                    currency = "INR",
                    accountMasked = maskAccountRef(r.get("account"))
                        ?: data.preambleAccountMasked,
                    panMasked = data.preamblePanMasked,
                    warnings = rowWarnings,
                    notes = listOfNotNull(
                        r.get("exchange")?.let { "Exchange: $it" },
                        r.get("segment")?.let { "Segment: $it" },
                    ).joinToString("; ").ifEmpty { null },
                    rawFields = withAccountHash(
                        rawFieldMap(row.headers ?: data.headers, row), hash,
                    ),
                ),
            )
            transactions += tx
        }
        return ParseResult(
            source, transactions,
            panMasked = data.preamblePanMasked,
            warnings = warnings + listOfNotNull(
                emptyStatusWarning(data, usable.rows, aliases),
            ), skippedRows = skipped,
        )
    }
}

/**
 * Kotak Neo exchange gate. The recipe marks Exchange "ignore"
 * (kotak_neo_transaction_statement.toml:11-12), so Chavanni would
 * read an NFO row as a share trade; Homefolio never imports F&O as
 * equity (same guard as the segment allowlist above), so a
 * derivative/commodity/currency exchange is a counted skip.
 */
private val KOTAK_NON_EQUITY_EXCHANGES = setOf(
    "NFO", "BFO", "MCX", "CDS", "NCDEX", "ICEX", "NSE_FO", "BSE_FO",
    "NSEFO", "BSEFO", "FO", "FUT", "OPT", "FUTURES", "OPTIONS",
    "DERIVATIVES", "COMMODITY", "COMMODITIES", "CURRENCY", "FOREX",
    "FX", "NSE_CD", "BSE_CD", "CD", "MCX_SX", "NSE_COM", "BSE_COM",
)

private fun kotakNonEquityExchange(raw: String?): String? {
    val value = raw?.trim()?.uppercase()?.replace("&", "")
        ?.replace(Regex("""[\s\-]+"""), "_")?.ifEmpty { null } ?: return null
    return value.takeIf { it in KOTAK_NON_EQUITY_EXCHANGES }
}

/**
 * Kotak trade date, recipe date_order = "dmy"
 * (kotak_neo_transaction_statement.toml:13): numeric dates are
 * day-first and a month-first-looking value (05/20/2025) is refused
 * as unparseable, never reinterpreted. ISO and month-name dates are
 * unambiguous and still read.
 */
private fun kotakDateCell(raw: String?): Pair<java.time.LocalDate?, String?> {
    val value = raw?.trim()?.ifEmpty { null } ?: return null to null
    fun invalid(): Pair<java.time.LocalDate?, String?> =
        null to "Trade date '${maskPansInText(value).take(30)}' is not a " +
            "valid DMY (day/month/year) date; needs review"
    // mapped_columns.py _classify_date_text: ISO year-first stamps
    // (either separator) are fixed dates; a timezone converts the
    // moment to its IST calendar date.
    val iso = Regex(
        """^(\d{4})[-/](\d{1,2})[-/](\d{1,2})""" +
            """(?:[T ](\d{1,2}):(\d{2})(?::(\d{2})(?:\.\d+)?)?""" +
            """\s*(Z|[+-]\d{2}:?\d{2})?)?$""",
        RegexOption.IGNORE_CASE,
    ).matchEntire(value)
    if (iso != null) {
        val g = iso.groupValues
        val date = runCatching {
            java.time.LocalDate.of(g[1].toInt(), g[2].toInt(), g[3].toInt())
        }.getOrNull() ?: return invalid()
        val zone = g[7]
        if (zone.isEmpty() || g[4].isEmpty()) return date to null
        val offset = if (zone.equals("Z", ignoreCase = true)) {
            java.time.ZoneOffset.UTC
        } else {
            val digits = zone.drop(1).replace(":", "")
            val sign = if (zone.startsWith("-")) -1 else 1
            runCatching {
                java.time.ZoneOffset.ofHoursMinutes(
                    sign * digits.take(2).toInt(),
                    sign * digits.drop(2).toInt(),
                )
            }.getOrNull() ?: return invalid()
        }
        val moment = runCatching {
            java.time.LocalDateTime.of(
                date,
                java.time.LocalTime.of(
                    g[4].toInt(), g[5].toInt(),
                    g[6].ifEmpty { "0" }.toInt(),
                ),
            ).atOffset(offset)
        }.getOrNull() ?: return invalid()
        return moment.atZoneSameInstant(
            java.time.ZoneId.of("Asia/Kolkata"),
        ).toLocalDate() to null
    }
    val datePart = value.substringBefore('T').substringBefore(' ').trim()
    val numeric = Regex("""^(\d{1,2})[/\-.](\d{1,2})[/\-.](\d{2}|\d{4})$""")
        .matchEntire(datePart)
    if (numeric != null) {
        val (day, month, yearRaw) = numeric.destructured
        // _expand_two_digit_year: 70-99 are 19xx, 00-69 are 20xx.
        val year = if (yearRaw.length == 2) {
            val yy = yearRaw.toInt()
            if (yy >= 70) 1900 + yy else 2000 + yy
        } else {
            yearRaw.toInt()
        }
        val parsed = runCatching {
            java.time.LocalDate.of(year, month.toInt(), day.toInt())
        }.getOrNull()
        return if (parsed != null) parsed to null else invalid()
    }
    // Month-name forms only ("15-Apr-2025"); a bare numeric string in
    // any other shape is not guessed at. A two-digit year follows
    // the same 70 pivot (parseDate alone would read 99 as 2099).
    if (value.any { it.isLetter() }) {
        val pivoted = Regex("""(?i)([-/ ])(\d{2})$""").replace(value) { m ->
            val yy = m.groupValues[2].toInt()
            if (yy >= 70) "${m.groupValues[1]}${1900 + yy}" else m.value
        }
        parseDate(pivoted)?.let { return it to null }
    }
    return null to "Trade date '${maskPansInText(value).take(30)}' could not " +
        "be read as a DMY (day/month/year) date; needs review"
}

/**
 * Kotak charges three-way reconciliation. The recipe maps Total
 * Charges -> fees and STT/CTT -> stt separately
 * (kotak_neo_transaction_statement.toml:11-12) and ignores
 * GST/Brokerage/Misc.; those three are read only to prove what
 * Total Charges contains. Oracle fees = Total Charges alone
 * (mapped.py:1325-1347,1897: stt_value is detail only), so STT
 * is never added on top:
 *  - Total ~= GST+Brokerage+Misc.      -> Total alone
 *  - Total ~= GST+Brokerage+Misc.+STT  -> Total alone (STT already
 *    inside it; adding it again would double-count), with a warning
 *  - anything else                     -> unknown (null) + question
 * No absolutising and no partial sums: a negative, unparseable or
 * blank cell in any of the five columns makes charges unknown.
 * First element is false when the five columns are not all present
 * exactly once, so the caller falls back to [chargesSummed]; a
 * reconciled unknown is (true, null) with its warning added.
 */
private fun kotakCharges(
    reader: RowReader,
    row: TabularRow,
    warnings: MutableList<String>,
): Pair<Boolean, BigDecimal?> {
    val columns = listOf(
        "GST" to "gst", "Brokerage" to "brokerage", "Misc." to "misc",
        "Total Charges" to "totalcharges", "STT/CTT" to "sttctt",
    )
    if (columns.any { reader.columnCount(it.second) != 1 }) {
        return false to null
    }
    val values = mutableMapOf<String, BigDecimal>()
    val bad = mutableListOf<String>()
    for ((label, normalized) in columns) {
        val raw = reader.columnIndex(normalized)
            ?.let { row.fields.getOrNull(it)?.trim()?.ifEmpty { null } }
        if (raw == null) {
            bad += "$label is blank"
            continue
        }
        val value = decimalCell(raw, warnings)
        when {
            value == null -> bad += "$label could not be read"
            value.signum() < 0 -> bad += "$label is negative"
            else -> values[label] = value
        }
    }
    if (bad.isNotEmpty()) {
        warnings += "Charges unknown (null), not a partial sum: " +
            bad.joinToString("; ") +
            " - verify the charge columns in review"
        return true to null
    }
    val components = values.getValue("GST")
        .add(values.getValue("Brokerage")).add(values.getValue("Misc."))
    val total = values.getValue("Total Charges")
    val stt = values.getValue("STT/CTT")
    val tolerance = BigDecimal("0.05")
    return true to when {
        total.subtract(components).abs() <= tolerance -> total
        total.subtract(components.add(stt)).abs() <= tolerance -> {
            warnings += "Total Charges ($total) already includes " +
                "STT/CTT ($stt): GST+Brokerage+Misc.+STT/CTT = " +
                "${components.add(stt)}; kept Total Charges alone so " +
                "STT is not counted twice - verify in review"
            total
        }
        else -> {
            warnings += "Charges question: Total Charges ($total) " +
                "matches neither GST+Brokerage+Misc. ($components) " +
                "nor that plus STT/CTT (${components.add(stt)}); " +
                "charges are unknown (null), not guessed - answer " +
                "in review"
            null
        }
    }
}

/**
 * Kotak Neo Transaction Statement (CSV), transliterating Chavanni's
 * bundled `kotak_neo_transaction_statement.toml` recipe
 * (status community, exact 16 columns, Total Charges = fees with
 * STT/CTT separate, DMY dates, Buy/Sell words only). Only the exact
 * recipe auto-routes here; the tolerant alias path below is for a
 * parser the user forced, never for detection.
 */
object KotakNeoParser : TabularParser, KnownHeaders {
    override val source = SourceKind.KOTAK_NEO

    private val aliases = mapOf(
        "symbol" to listOf("symbol", "trading symbol", "scrip"),
        "name" to listOf("security name", "scrip name", "company name", "name"),
        "isin" to listOf("isin", "isin code"),
        "type" to listOf("transaction type", "trade type", "buy/sell", "side", "type"),
        "quantity" to listOf("quantity", "qty", "traded quantity"),
        "price" to listOf("market rate", "price", "trade price", "rate", "avg price"),
        "amount" to listOf("total", "trade value", "amount", "value"),
        "tradeDate" to listOf("trade date", "date", "order date", "execution date"),
        "tradeId" to listOf("trade id", "trade num", "trade number", "trade no"),
        "orderId" to listOf("order id", "order number", "order no"),
        "exchange" to listOf("exchange"),
        "segment" to listOf("segment", "market segment", "product", "product type"),
        "orderSource" to listOf("order source"),
        "status" to listOf("status", "order status", "order state"),
        "account" to listOf("account", "account number", "client id", "client_id", "ucc"),
        "tradeTime" to listOf("trade time", "order time"),
        "charges" to listOf("charges", "misc.", "misc"),
    )

    override val knownHeaders: Set<String> =
        aliases.values.flatten().toSet() + CHARGE_COMPONENT_HEADERS + CHARGE_TOTAL_HEADERS +
            setOf("stt/ctt", "misc.", "misc", "order source", "order time")

    // Exact recipe only: a renamed/reordered Kotak-like export is
    // not auto-routed here (it reaches the column mapper, or this
    // parser when the user forces it and the alias path applies).
    override fun headerConfidence(headers: List<String>): Double =
        if (KOTAK_NEO_RECIPE.matches(headers)) 1.0 else 0.0

    override fun parse(data: TabularData): ParseResult {
        requireBrokerHeaders(
            "Kotak Neo", data.headers, aliases,
            listOf(
                "date" to listOf("tradeDate"),
                "name/ISIN/ticker" to listOf("name", "isin", "symbol"),
                "quantity" to listOf("quantity"),
                "price or amount" to listOf("price", "amount"),
                "type" to listOf("type"),
            ),
        )
        val recipe = KOTAK_NEO_RECIPE.takeIf { it.matches(data.headers) }
        val usable = usableRows(data, knownHeaders)
        val extraStatus = ExtraStatusColumns(data, usable.rows, knownHeaders)
        var skipped = usable.skipped
        val warnings = (data.warnings + usable.warnings +
            listOfNotNull(recipe?.let {
                "Matched exact ordered-heading recipe ${it.id}; " +
                    "columns read positionally (amount before charges)"
            })).toMutableList()
        val transactions = mutableListOf<ParsedTransaction>()
        for (row in usable.rows) {
            val rowRecipe = recipe?.takeIf { row.headers == null }
            val r = RowReader(
                row.headers ?: data.headers, row, aliases,
                rowRecipe?.positional() ?: emptyMap(),
            )
            if (isNonExecuted(r.get("status")) || extraStatus.leaveOut(row)) {
                skipped++
                warnings += "Line ${row.lineNumber}: skipped non-executed order (status: ${maskPansInText(r.get("status").orEmpty())})"
                continue
            }
            if (!isAllowedSegment(r.get("segment"))) {
                skipped++
                warnings += "Line ${row.lineNumber}: skipped non-delivery segment row " +
                    "(${normalizedSegment(r.get("segment"))}); only EQ/MF/delivery rows are imported - F&O needs its own statement"
                continue
            }
            val nonEquityExchange = kotakNonEquityExchange(r.get("exchange"))
            if (nonEquityExchange != null) {
                skipped++
                warnings += "Line ${row.lineNumber}: skipped F&O/non-equity " +
                    "exchange row ($nonEquityExchange); only equity rows " +
                    "are imported - F&O needs its own statement"
                continue
            }
            val rowWarnings = row.repairWarnings.toMutableList()
            val quantitySigned = decimalCell(r.get("quantity"), rowWarnings)
            val quantity = quantitySigned?.abs()
            val price = priceValue(r.get("price"), rowWarnings)
            val amountSigned = decimalCell(r.get("amount"), rowWarnings)
            // Recipe words are Buy/Sell only
            // (kotak_neo_transaction_statement.toml:17-19, matched
            // case-folded as in mapped.py:581-592); any other wording
            // is needs-review, never mapped by synonym.
            val typeWord = r.get("type")?.trim()
                ?.replace(Regex("\\s+"), " ")?.lowercase()
            val mappedType = when (typeWord) {
                "buy" -> TxType.BUY
                "sell" -> TxType.SELL
                else -> null
            }
            if (mappedType == null) {
                rowWarnings += "Transaction type " +
                    "'${maskPansInText(r.get("type").orEmpty()).take(40)}' " +
                    "is not Buy/Sell; needs review"
            }
            val (signedType, signWarnings) = applySignConvention(
                mappedType, r.get("type"), quantitySigned, amountSigned,
            )
            rowWarnings += signWarnings
            val statusQ = statusQuestion(r.get("status")) ?: extraStatus.question(row)
            statusQ?.let { rowWarnings += it }
            val type = if (statusQ != null) null else signedType
            amountMismatchWarning(amountSigned?.abs(), quantity, price)?.let { rowWarnings += it }
            val (isin, symbol) = isinAndSymbol(r.get("isin"), r.get("symbol"), rowWarnings)
            // Total Charges (fees) and STT/CTT (stt) are separate
            // recipe fields; kotakCharges reconciles them against
            // GST/Brokerage/Misc. (STT stays in rawFields, oracle
            // detail["stt"], never folded into charges). Without all
            // five columns (forced alias path), chargesSummed reads
            // the component/total columns that are present.
            val (kotakReconciled, kotakChargeValue) =
                kotakCharges(r, row, rowWarnings)
            val charges = if (kotakReconciled) {
                kotakChargeValue
            } else {
                chargesSummed(r, rowWarnings)
            }
            val hash = accountHash("demat", "Kotak Neo", r.get("account"))
            val (tradeDate, dateWarning) = kotakDateCell(r.get("tradeDate"))
            dateWarning?.let { rowWarnings += it }
            val (resolvedQty, resolvedPrice, resolvedAmount) =
                resolveAmounts(type, amountSigned?.abs(), quantity, price, rowWarnings)
            transactions += finishRow(
                ParsedTransaction(
                    source = source,
                    sourceRow = row.lineNumber,
                    externalId = r.get("tradeId") ?: r.get("orderId"),
                    instrument = InstrumentRef(
                        isin = isin,
                        symbol = symbol,
                        name = r.get("name"),
                    ),
                    type = type,
                    rawType = r.get("type"),
                    tradeDate = tradeDate,
                    quantity = resolvedQty,
                    price = resolvedPrice,
                    amount = resolvedAmount,
                    charges = charges,
                    currency = "INR",
                    accountMasked = maskAccountRef(r.get("account"))
                        ?: data.preambleAccountMasked,
                    panMasked = data.preamblePanMasked,
                    warnings = rowWarnings,
                    notes = listOfNotNull(
                        r.get("exchange")?.let { "Exchange: $it" },
                        r.get("orderSource")?.let { "Order source: $it" },
                    ).joinToString("; ").ifEmpty { null },
                    rawFields = withAccountHash(
                        rawFieldMap(row.headers ?: data.headers, row), hash,
                    ),
                ),
            )
        }
        return ParseResult(
            source, transactions,
            panMasked = data.preamblePanMasked,
            warnings = warnings + listOfNotNull(
                emptyStatusWarning(data, usable.rows, aliases),
            ),
            skippedRows = skipped,
        )
    }
}

/**
 * Generic Homefolio / Chavanni CSV: the documented interchange format.
 * Canonical columns (aliases in code, full spec in README):
 * date, type, symbol, isin, name, quantity, price, amount, charges,
 * currency, folio, account, external_id, settlement_date, notes, pan.
 * A PAN column, if present, is masked immediately and never stored raw.
 */
object GenericCsvParser : TabularParser, KnownHeaders {
    override val source = SourceKind.GENERIC_CSV

    private val aliases = mapOf(
        "tradeDate" to listOf("trade_date", "trade date", "date", "transaction date"),
        "settlementDate" to listOf("settlement date", "settlement_date", "settlement"),
        "type" to listOf("type", "event type", "transaction type", "trade type", "action", "narration", "particulars"),
        "buyQuantity" to listOf("buy quantity", "buy qty", "buy units"),
        "sellQuantity" to listOf("sell quantity", "sell qty", "sell units"),
        "kind" to listOf("kind", "asset class", "instrument type"),
        "symbol" to listOf("symbol", "ticker", "trading symbol"),
        "isin" to listOf("isin"),
        "name" to listOf("name", "instrument", "scheme name", "security name", "description"),
        "quantity" to listOf("quantity", "qty", "units", "shares"),
        "price" to listOf("price", "nav", "nav (inr)", "rate", "unit price", "avg price", "average price"),
        "amount" to listOf("amount", "amount (inr)", "total amount", "value", "total", "consideration"),
        // Charges are read by chargesSummed (every component column
        // summed, total+components questioned), not a first-alias
        // pick; the alias only documents the canonical column.
        "charges" to listOf("charges"),
        "currency" to listOf("currency", "ccy"),
        "folio" to listOf("folio", "folio number", "folio no"),
        "account" to listOf("account", "account number", "demat account", "client id"),
        "externalId" to listOf("external id", "external_id", "reference", "reference id", "trade id", "order id"),
        "notes" to listOf("notes", "note", "remarks"),
        "status" to listOf("status", "order status", "order state", "order result"),
        "pan" to listOf("pan"),
    )

    override val knownHeaders: Set<String> =
        aliases.values.flatten().toSet() + CHARGE_COMPONENT_HEADERS + CHARGE_TOTAL_HEADERS

    override fun headerConfidence(headers: List<String>): Double =
        signatureConfidence(headers, listOf("date", "type", "symbol", "isin", "quantity", "price", "amount")) * 0.6

    override fun parse(data: TabularData): ParseResult {
        var panMasked: String? = data.preamblePanMasked
        val pansSeen = linkedSetOf<String>()
        data.preamblePanMasked?.let { pansSeen += it }
        val usable = usableRows(data, knownHeaders)
        val extraStatus = ExtraStatusColumns(data, usable.rows, knownHeaders)
        var skipped = usable.skipped
        val fileWarnings = (data.warnings + usable.warnings).toMutableList()
        val transactions = mutableListOf<ParsedTransaction>()
        for (row in usable.rows) {
            val r = RowReader(row.headers ?: data.headers, row, aliases)
            val rowPan = maskPan(r.get("pan")) ?: data.preamblePanMasked
            if (panMasked == null) panMasked = rowPan
            rowPan?.let { pansSeen += it }
            if (isNonExecuted(r.get("status")) || extraStatus.leaveOut(row)) {
                skipped++
                fileWarnings += "Line ${row.lineNumber}: skipped non-executed row " +
                    "(status: ${maskPansInText(r.get("status").orEmpty())})"
                continue
            }
            val rowWarnings = row.repairWarnings.toMutableList()
            // Chavanni universal CSV carries kind=mutual_fund with
            // BUY/SELL wording; in an MF context those are
            // purchase/redemption (folio presence says the same).
            val kind = r.get("kind")?.lowercase().orEmpty()
            val isMutualFund = "mutual" in kind || kind == "mf" || r.get("folio") != null
            val buySell = buySellQuantity(r, isMutualFund, rowWarnings)
            val quantitySigned = decimalCell(r.get("quantity"), rowWarnings)
                ?: buySell?.first
            val quantity = quantitySigned?.abs()
            val price = priceValue(r.get("price"), rowWarnings)
            val amountSigned = decimalCell(r.get("amount"), rowWarnings)
            val mapped = mapTxType(r.get("type"))
            val baseType = when {
                mapped != null && isMutualFund -> mfType(mapped)
                mapped != null -> mapped
                else -> buySell?.second
            }
            val (signedType, signWarnings) = applySignConvention(
                baseType, r.get("type"), quantitySigned, amountSigned,
            )
            rowWarnings += signWarnings
            val statusQ = statusQuestion(r.get("status")) ?: extraStatus.question(row)
            statusQ?.let { rowWarnings += it }
            val type = if (statusQ != null) null else signedType
            amountMismatchWarning(amountSigned?.abs(), quantity, price)?.let { rowWarnings += it }
            val (isin, symbol) = isinAndSymbol(r.get("isin"), r.get("symbol"), rowWarnings)
            val charges = chargesSummed(r, rowWarnings)
            val (tradeDate, dateWarning) = dateCell(r.get("tradeDate"))
            dateWarning?.let { rowWarnings += it }
            val (resolvedQty, resolvedPrice, resolvedAmount) =
                resolveAmounts(type, amountSigned?.abs(), quantity, price, rowWarnings)
            transactions += finishRow(
                ParsedTransaction(
                    source = source,
                    sourceRow = row.lineNumber,
                    externalId = r.get("externalId"),
                    instrument = InstrumentRef(
                        isin = isin,
                        symbol = symbol,
                        name = r.get("name"),
                        folioMasked = maskAccountRef(r.get("folio")),
                    ),
                    type = type,
                    rawType = r.get("type"),
                    tradeDate = tradeDate,
                    settlementDate = dateCell(r.get("settlementDate")).first,
                    quantity = resolvedQty,
                    price = resolvedPrice,
                    amount = resolvedAmount,
                    charges = charges,
                    currency = r.get("currency")?.uppercase(),
                    accountMasked = maskAccountRef(r.get("account"))
                        ?: data.preambleAccountMasked,
                    panMasked = rowPan,
                    warnings = rowWarnings,
                    notes = r.get("notes")?.let(::maskPansInText),
                    rawFields = rawFieldMap(row.headers ?: data.headers, row),
                ),
            )
        }
        return ParseResult(
            source = source,
            transactions = transactions,
            panMasked = panMasked,
            warnings = fileWarnings + listOfNotNull(
                emptyStatusWarning(data, usable.rows, aliases),
            ) + if (pansSeen.size > 1) {
                listOf(
                    "File contains ${pansSeen.size} PANs (${pansSeen.joinToString()}); " +
                        "each row keeps its own masked PAN - verify holder attribution in review",
                )
            } else {
                emptyList()
            },
            skippedRows = skipped,
        )
    }
}

/**
 * Depository tabular statements that are NOT CDSL CSV: XLSX exports
 * and NSDL/other shapes. CDSL UDiFF/Easi CSV bytes route to the
 * literal port in DepositoryParity.kt (parseCdslCsvLiteral,
 * cdsl_dpc9.py:763-1237) before this reader is consulted.
 *
 * Depository (CDSL Easi/Easiest, NSDL IDeAS-style) tabular statements:
 * transaction-cum-holding CSV/XLSX, in both the legacy column names and
 * the ISO-tag UDiFF names (cross-checked against the Chavanni CDSL CSV
 * parser). This is NOT a broker tradebook: a credit/debit says units
 * moved, not what they cost, so rows import as TRANSFER_IN/OUT with
 * price/amount unknown (null) unless the file states an amount, and a
 * holdings section imports as holdings - never as dated trades.
 *
 * Multi-section files (SOT table, then SOH table under its own header)
 * are read section by section. Holdings quantity is the stated total /
 * current balance when present, otherwise free+locked+pledged+earmarked,
 * with the breakup cross-checked against the total. Pledge/earmark/
 * freeze movements change encumbrance, not ownership: they stay
 * unclassified for review. Unknown direction/narration rows likewise
 * stay in the preview counted, never silently skipped or guessed.
 */
object DepositoryTabularParser : TabularParser, KnownHeaders {
    override val source = SourceKind.CDSL_CAS

    private val aliases = mapOf(
        "isin" to listOf("isin", "isin code"),
        "name" to listOf(
            "security description", "security name", "company name",
            "scrip name", "instrument name", "name",
        ),
        "boId" to listOf("bo id", "boid", "beneficiary owner id", "bnfclownrid"),
        "dpId" to listOf("dp id", "dpid"),
        "clientId" to listOf("client id", "clientid"),
        "pan" to listOf("pan"),
        "tradeDate" to listOf(
            "txn date", "transaction date", "date", "execdt",
            "execution date", "value date",
        ),
        "direction" to listOf(
            "debit/credit", "dr/cr", "debit credit", "credit/debit", "cdtdbtind",
        ),
        "quantity" to listOf("quantity", "qty", "possbookd"),
        "narration" to listOf(
            "description", "narration", "particulars", "remarks", "txndesc",
        ),
        "bookingCode" to listOf("bookgnrrtncd", "booking narration code"),
        "acctType" to listOf("accttp", "account type"),
        "recordType" to listOf("rcrdtp", "record type"),
        "curBal" to listOf("curbal"),
        "totalQty" to listOf(
            "total holding quantity", "holding quantity", "total quantity",
            "current balance",
        ),
        "freeQty" to listOf("free quantity", "free balance"),
        "lockedQty" to listOf("locked quantity", "locked balance", "lockin quantity"),
        "pledgedQty" to listOf("pledged quantity", "pledged balance"),
        "earmarkedQty" to listOf("earmarked quantity", "earmarked balance"),
        "price" to listOf("market price", "closing price", "price", "nav"),
        "value" to listOf("market value (inr)", "market value", "current value", "value"),
        "amount" to listOf("amount", "amount (inr)"),
        "settlementId" to listOf("settlement id", "sctiessttlmtxid", "settlement number"),
        "txnId" to listOf("txnid", "transaction id"),
        "counterBo" to listOf("counter party bo id", "cntrbnfclownrid"),
        "stmtDate" to listOf("stmtdt", "statement date", "as on date", "holding date"),
        "periodFrom" to listOf("stmtfrmdt"),
        "periodTo" to listOf("stmttodt"),
        "src" to listOf("src", "source"),
        "rejectCode" to listOf("rjctnrsncd"),
        "status" to listOf("status", "order status", "order state", "order result"),
    )

    override val knownHeaders: Set<String> = aliases.values.flatten().toSet()

    private fun sectionOf(headers: List<String>): String? {
        val normalized = headers.map(::normalizeHeader).toSet()
        if ("isin" !in normalized) return null
        return when {
            setOf("bnfclownrid", "execdt", "cdtdbtind", "possbookd")
                .all { it in normalized } -> "SOT_ISO"
            setOf("bnfclownrid", "curbal", "stmtdt").all { it in normalized } -> "SOH_ISO"
            normalized.any { it in setOf("debitcredit", "drcr", "creditdebit") } &&
                "quantity" in normalized -> "SOT"
            normalized.any {
                it in setOf(
                    "totalholdingquantity", "freequantity", "holdingquantity",
                    "currentbalance", "pledgedquantity", "lockedquantity",
                )
            } -> "SOH"
            else -> null
        }
    }

    override fun headerConfidence(headers: List<String>): Double =
        if (sectionOf(headers) != null) 0.97 else 0.0

    // ISO UDiFF sub-balance / encumbrance codes: internal reclassification,
    // never an ownership change (Chavanni's excluded/internal sets).
    private val excludedAcctTypes = setOf("PSB", "PLGB", "PLEEB", "ERMK", "PDV", "PDC", "PRC")
    private val internalBookingCodes = setOf("LIR", "PLGS", "DRPSB", "PLGC", "PLGA", "ERMK")
    private val expectedDirection = mapOf(
        "ONCR" to TxType.TRANSFER_IN, "OFCR" to TxType.TRANSFER_IN,
        "IDTCR" to TxType.TRANSFER_IN, "DST" to TxType.TRANSFER_IN,
        "DMTCB" to TxType.TRANSFER_IN, "DMTCC" to TxType.TRANSFER_IN,
        "DMTCL" to TxType.TRANSFER_IN, "IPO" to TxType.TRANSFER_IN,
        "BON" to TxType.TRANSFER_IN, "BONUS" to TxType.TRANSFER_IN,
        "ONDR" to TxType.TRANSFER_OUT, "EPDR" to TxType.TRANSFER_OUT,
        "OFDR" to TxType.TRANSFER_OUT, "IDTDR" to TxType.TRANSFER_OUT,
    )

    override fun parse(data: TabularData): ParseResult {
        val warnings = data.warnings.toMutableList()
        var section = sectionOf(data.headers)
        if (section == null) {
            return ParseResult(
                source = source,
                warnings = warnings +
                    "Headers do not look like a CDSL/NSDL depository statement " +
                    "(no Debit/Credit + Quantity or holdings-balance columns); " +
                    "nothing was imported - check the file or pick the format in review",
                skippedRows = data.rows.count { row -> row.fields.any { it.isNotBlank() } },
            )
        }
        var detectedSource = SourceKind.CDSL_CAS
        val allCells = (data.headers + data.rows.flatMap { it.fields })
            .joinToString(" ").uppercase()
        if ("NSDL" in allCells && "CDSL" !in allCells) detectedSource = SourceKind.NSDL_CAS

        val transactions = mutableListOf<ParsedTransaction>()
        val holdings = mutableListOf<ParsedHolding>()
        // ISO holdings: summary (S) and breakup (B) rows for the same
        // account/ISIN/date must never double-count.
        val isoSoh = linkedMapOf<String, MutableList<Pair<String, BigDecimal>>>()
        val isoSohMeta = mutableMapOf<String, ParsedHolding>()
        val seenHoldingRows = mutableSetOf<String>()
        val pansSeen = linkedSetOf<String>()
        var firstPanMasked: String? = null
        var periodStart: java.time.LocalDate? = null
        var periodEnd: java.time.LocalDate? = null
        var skipped = 0
        var internalSkipped = 0
        var rejectedSkipped = 0
        var currentHeaders = data.headers

        for (rawRow in data.rows) {
            val row = repairUnquotedGrouping(rawRow, currentHeaders)
            val cells = row.fields.map { it.trim() }
            if (cells.all { it.isEmpty() }) continue
            val rowSection = sectionOf(cells)
            val hasIsinCell = cells.any {
                Regex("""[A-Z]{2}[A-Z0-9]{9}[0-9]""").matches(it.uppercase())
            }
            if (rowSection != null && !hasIsinCell) {
                section = rowSection
                currentHeaders = cells
                skipped++
                warnings += "Line ${row.lineNumber}: depository section header row; " +
                    "following rows read as $rowSection"
                continue
            }
            val firstText = cells.firstOrNull { it.isNotEmpty() }.orEmpty()
            val firstNormalized = normalizeHeader(firstText)
            val isBalanceRow = cells.any { cell ->
                val text = cell.trim().lowercase()
                text == "opening balance" || text == "closing balance" ||
                    text.startsWith("opening balance ") ||
                    text.startsWith("closing balance ")
            }
            if (firstNormalized in setOf("total", "grandtotal", "subtotal", "nettotal", "totalvalue") ||
                Regex("""^(grand\s+|sub\s*|net\s+)?total\b""")
                    .containsMatchIn(firstText.lowercase()) ||
                isBalanceRow ||
                listOf(
                    "note:", "disclaimer", "generated on", "generated by",
                    "page ", "end of statement", "computer generated",
                    "this statement",
                ).any { firstText.lowercase().startsWith(it) }
            ) {
                skipped++
                warnings += "Line ${row.lineNumber}: totals/footnote row skipped"
                continue
            }

            val r = RowReader(currentHeaders, row, aliases)
            val rowWarnings = row.repairWarnings.toMutableList()
            when (r.get("src")?.trim()?.uppercase()) {
                "NSDL" -> detectedSource = SourceKind.NSDL_CAS
                "CDSL" -> detectedSource = SourceKind.CDSL_CAS
            }
            val rowPan = maskPan(r.get("pan")) ?: data.preamblePanMasked
            if (firstPanMasked == null) firstPanMasked = rowPan
            rowPan?.let { pansSeen += it }
            val accountMasked = maskAccountRef(
                r.get("boId") ?: listOfNotNull(r.get("dpId"), r.get("clientId"))
                    .joinToString("").ifEmpty { null },
            ) ?: data.preambleAccountMasked
            if (isNonExecuted(r.get("status"))) {
                skipped++
                warnings += "Line ${row.lineNumber}: skipped non-executed " +
                    "depository row (status: ${maskPansInText(r.get("status").orEmpty())})"
                continue
            }
            val isin = cleanIsin(r.get("isin"), rowWarnings)
            val name = r.get("name")?.let(::maskPansInText)
            dateCell(r.get("periodFrom")).first?.let {
                if (periodStart == null || it < periodStart) periodStart = it
            }
            dateCell(r.get("periodTo")).first?.let {
                if (periodEnd == null || it > periodEnd) periodEnd = it
            }
            val stmtDate = dateCell(r.get("stmtDate")).first
            if (stmtDate != null && (periodEnd == null || stmtDate > periodEnd)) {
                periodEnd = stmtDate
            }

            if (section == "SOH" || section == "SOH_ISO") {
                if (section == "SOH_ISO") {
                    val recordType = r.get("recordType")?.trim()?.uppercase().orEmpty()
                    val curBal = decimalCell(r.get("curBal"), rowWarnings)
                    if (recordType !in setOf("S", "B") || curBal == null || stmtDate == null) {
                        skipped++
                        warnings += "Line ${row.lineNumber}: depository holdings row " +
                            "not imported (record type/balance/statement date missing or unsupported)"
                        continue
                    }
                    val key = "${accountMasked.orEmpty()}|${isin.orEmpty()}|$stmtDate"
                    isoSoh.getOrPut(key) { mutableListOf() } += recordType to curBal
                    isoSohMeta.putIfAbsent(
                        key,
                        ParsedHolding(
                            source = detectedSource,
                            sourceRow = row.lineNumber,
                            instrument = InstrumentRef(isin = isin, name = name),
                            asOfDate = stmtDate,
                            accountMasked = accountMasked,
                            panMasked = rowPan,
                            rawFields = rawFieldMap(currentHeaders, row),
                        ),
                    )
                    continue
                }
                val totalQty = decimalCell(r.get("totalQty"), rowWarnings)
                val partColumns = listOf("freeQty", "lockedQty", "pledgedQty", "earmarkedQty")
                    .filter { r.has(it) }
                val parts = partColumns.map { decimalCell(r.get(it), rowWarnings) }
                val partsSum = if (partColumns.isNotEmpty() && parts.all { it != null }) {
                    parts.filterNotNull().fold(BigDecimal.ZERO) { acc, v -> acc + v }
                } else {
                    null
                }
                if (partColumns.isNotEmpty() && partsSum == null) {
                    rowWarnings += "Holdings breakup (free/locked/pledged/earmarked) " +
                        "has a blank or unreadable cell; breakup not summed"
                }
                var quantity = totalQty
                if (quantity == null && partsSum != null) {
                    quantity = partsSum
                    rowWarnings += "Holdings quantity summed from " +
                        "free+locked+pledged+earmarked balances; verify in review"
                } else if (quantity != null && partsSum != null &&
                    quantity.subtract(partsSum).abs() > BigDecimal("0.001")
                ) {
                    rowWarnings += "Stated total quantity differs from " +
                        "free+locked+pledged+earmarked breakup; stated total kept - verify in review"
                }
                if (quantity != null && quantity.signum() < 0) {
                    rowWarnings += "Negative holdings quantity treated as unknown; " +
                        "a short/erroneous position must not become a long holding"
                    quantity = null
                }
                if (quantity?.signum() == 0) {
                    rowWarnings += "Zero holdings balance; verify this is a closed position"
                }
                if (isin == null) {
                    rowWarnings += "Holdings row has no valid ISIN; kept for review by name only"
                }
                val value = valueValue(r.get("value"), rowWarnings)
                var price = priceValue(r.get("price"), rowWarnings)
                if (price == null && value != null && quantity != null &&
                    quantity.signum() > 0
                ) {
                    price = boundedDerivedPrice(value, quantity, 4, rowWarnings, "value")
                }
                if (quantity != null && price != null && value != null &&
                    quantity.multiply(price).subtract(value).abs() >
                    maxOf(BigDecimal("2.00"), value.abs().multiply(BigDecimal("0.01")))
                ) {
                    rowWarnings += "Holdings value does not match quantity x price; " +
                        "verify quantity/price/value columns are not swapped"
                }
                val holdingKey = "${accountMasked.orEmpty()}|${isin.orEmpty()}|" +
                    "${quantity?.toPlainString().orEmpty()}|${value?.toPlainString().orEmpty()}|" +
                    "${stmtDate?.toString().orEmpty()}"
                if (!seenHoldingRows.add(holdingKey)) {
                    skipped++
                    warnings += "Line ${row.lineNumber}: exact duplicate holdings row skipped"
                    continue
                }
                val existingIndex = holdings.indexOfFirst {
                    it.accountMasked == accountMasked && it.instrument.isin != null &&
                        it.instrument.isin == isin && it.asOfDate == stmtDate
                }
                val holding = finishHolding(
                    ParsedHolding(
                        source = detectedSource,
                        sourceRow = row.lineNumber,
                        instrument = InstrumentRef(isin = isin, name = name),
                        quantity = quantity,
                        price = price,
                        currentValue = value,
                        asOfDate = stmtDate,
                        accountMasked = accountMasked,
                        panMasked = rowPan,
                        confidence = if (isin != null && quantity != null) 0.9 else 0.5,
                        warnings = rowWarnings.map(::maskPansInText).distinct(),
                        rawFields = rawFieldMap(currentHeaders, row),
                    ),
                )
                if (existingIndex >= 0) {
                    // Same ISIN/account/date snapshot again: a corrected
                    // duplicate, never an addition. Summing would double
                    // the position (100 + 100 = 200). Keep the later
                    // row, name the duplicate, cap confidence.
                    skipped++
                    holdings[existingIndex] = holding.copy(
                        warnings = holding.warnings +
                            "Duplicate/corrected holdings snapshot for this " +
                            "ISIN/account; later row kept, quantities not summed",
                        confidence = minOf(holding.confidence, 0.7),
                    )
                    warnings += "Line ${row.lineNumber}: duplicate/corrected " +
                        "holdings snapshot replaced the earlier row for the " +
                        "same ISIN/account (not summed)"
                } else {
                    holdings += holding
                }
                continue
            }

            // Transaction section (SOT / SOT_ISO).
            val rejectCode = r.get("rejectCode")?.trim()?.uppercase().orEmpty()
            if (rejectCode.isNotEmpty() && rejectCode != "DFT") {
                rejectedSkipped++
                skipped++
                continue
            }
            val acctType = r.get("acctType")?.trim()?.uppercase().orEmpty()
            val bookingCode = r.get("bookingCode")?.trim()?.uppercase().orEmpty()
            if (acctType in excludedAcctTypes || bookingCode in internalBookingCodes) {
                internalSkipped++
                skipped++
                continue
            }
            val (tradeDate, dateWarning) = dateCell(r.get("tradeDate"))
            dateWarning?.let { rowWarnings += it }
            val directionRaw = r.get("direction")?.trim()?.uppercase().orEmpty()
            val direction = when (directionRaw) {
                "CR", "C", "CREDIT", "IN" -> TxType.TRANSFER_IN
                "DR", "D", "DEBIT", "OUT" -> TxType.TRANSFER_OUT
                else -> null
            }
            if (direction == null) {
                rowWarnings += "Debit/Credit marker '${maskPansInText(directionRaw).take(20)}' " +
                    "not recognised; direction not guessed"
            }
            val quantitySigned = decimalCell(r.get("quantity"), rowWarnings)
            if (quantitySigned != null && quantitySigned.signum() < 0) {
                rowWarnings += "Negative quantity read as its magnitude; direction " +
                    "taken from the Debit/Credit marker"
            }
            val quantity = quantitySigned?.abs()
            if (quantity?.signum() == 0) {
                rowWarnings += "Quantity is zero on a depository row; verify this " +
                    "is not an administrative row"
            }
            val narration = r.get("narration")?.trim()?.ifEmpty { null }
            val narrationLower = narration?.lowercase().orEmpty()
            val encumbrance = listOf(
                "pledge", "unpledge", "earmark", "freeze", "unfreeze",
            ).any { it in narrationLower } ||
                (("lock-in" in narrationLower || "lock in" in narrationLower) &&
                    bookingCode !in setOf("DMTCL", "IPO"))
            val specific = mapTxType(narration)
            val expected = expectedDirection[bookingCode]
            if (expected != null && direction != null && expected != direction) {
                rowWarnings += "Booking code $bookingCode implies $expected but the " +
                    "Debit/Credit marker says $direction; classify manually in review"
            }
            if (acctType in setOf("PB", "SFK")) {
                rowWarnings += "Unsupported depository balance type $acctType; classify manually in review"
            }
            if (isin == null) {
                rowWarnings += "Depository row has no valid ISIN; kept for review by name only"
            }
            val type = when {
                encumbrance -> {
                    rowWarnings += "Pledge/earmark/freeze row: ownership does not " +
                        "change; classify manually or exclude"
                    null
                }
                expected != null && direction != null && expected != direction -> null
                acctType in setOf("PB", "SFK") -> null
                bookingCode in setOf("BON", "BONUS") -> TxType.CORPORATE_ACTION
                specific in setOf(
                    TxType.CORPORATE_ACTION, TxType.DIVIDEND,
                    TxType.DIVIDEND_REINVEST,
                    TxType.INTEREST, TxType.CHARGE,
                ) -> specific
                direction != null -> direction
                specific in setOf(TxType.BUY, TxType.PURCHASE) -> {
                    rowWarnings += "Direction inferred from narration wording; verify in review"
                    TxType.TRANSFER_IN
                }
                specific in setOf(TxType.SELL, TxType.REDEMPTION) -> {
                    rowWarnings += "Direction inferred from narration wording; verify in review"
                    TxType.TRANSFER_OUT
                }
                else -> specific
            }
            if (type == TxType.CORPORATE_ACTION && direction == TxType.TRANSFER_OUT) {
                rowWarnings += "Corporate-action debit leg; verify it pairs with " +
                    "the credit leg before importing"
            }
            val statedAmount = decimalCell(r.get("amount"), rowWarnings)?.abs()
            val statedPrice = priceValue(r.get("price"), rowWarnings)
            val (resolvedQty, resolvedPrice, resolvedAmount) =
                resolveAmounts(type, statedAmount, quantity, statedPrice, rowWarnings)
            val notes = listOfNotNull(
                narration?.let { "Narration: ${maskPansInText(it)}" },
                bookingCode.ifEmpty { null }?.let { "Booking code: $it" },
                acctType.ifEmpty { null }?.let { "Balance type: $it" },
                r.get("counterBo")?.let { "Counter BO: ${maskAccountRef(it)}" },
            ).joinToString("; ").ifEmpty { null }
            transactions += finishRow(
                ParsedTransaction(
                    source = detectedSource,
                    sourceRow = row.lineNumber,
                    externalId = r.get("settlementId") ?: r.get("txnId"),
                    instrument = InstrumentRef(isin = isin, name = name),
                    type = type,
                    rawType = narration ?: directionRaw.ifEmpty { null },
                    tradeDate = tradeDate,
                    quantity = resolvedQty,
                    price = resolvedPrice,
                    amount = resolvedAmount,
                    currency = "INR",
                    accountMasked = accountMasked,
                    panMasked = rowPan,
                    confidence = if (type != null && isin != null) 0.85 else 0.5,
                    notes = notes,
                    warnings = rowWarnings,
                    rawFields = rawFieldMap(currentHeaders, row),
                ),
            )
        }

        for ((key, entries) in isoSoh) {
            val meta = isoSohMeta[key] ?: continue
            val summaries = entries.filter { it.first == "S" }.map { it.second }.distinct()
            val quantity: BigDecimal?
            val holdingWarnings = mutableListOf<String>()
            val breakupValues = entries.filter { it.first == "B" }.map { it.second }
            if (breakupValues.size !=
                breakupValues.map { it.stripTrailingZeros() }.distinct().size
            ) {
                holdingWarnings += "Exact duplicate breakup balance row summed; " +
                    "verify it is not a page repeat double-counting a sub-balance"
            }
            when {
                summaries.size > 1 -> {
                    skipped++
                    warnings += "Conflicting depository summary balances for " +
                        "${meta.instrument.isin ?: "unknown ISIN"} on ${meta.asOfDate}; holding not imported"
                    continue
                }
                summaries.size == 1 -> {
                    quantity = summaries.single()
                    if (entries.any { it.first == "B" }) {
                        holdingWarnings += "Breakup balance rows ignored in favour of " +
                            "the summary balance (not double-counted)"
                    }
                }
                else -> quantity = entries.fold(BigDecimal.ZERO) { acc, e -> acc + e.second }
            }
            holdings += finishHolding(
                meta.copy(
                    source = detectedSource,
                    quantity = quantity?.takeIf { it.signum() >= 0 },
                    confidence = if (meta.instrument.isin != null) 0.9 else 0.5,
                    warnings = holdingWarnings + listOfNotNull(
                        if (quantity != null && quantity.signum() < 0) {
                            "Negative holdings quantity treated as unknown; verify in review"
                        } else {
                            null
                        },
                    ),
                ),
            )
        }

        if (internalSkipped > 0) {
            warnings += "Skipped $internalSkipped internal pledge/earmark/pending " +
                "sub-balance row(s); they do not change ownership"
        }
        if (rejectedSkipped > 0) {
            warnings += "Skipped $rejectedSkipped rejected depository transaction row(s)"
        }
        if (transactions.isNotEmpty()) {
            warnings += "Depository statement rows carry quantities without execution " +
                "prices; cost basis is unknown unless a broker tradebook matches them"
        }
        if (holdings.isNotEmpty() && transactions.isEmpty()) {
            warnings += "Holdings-only depository statement: closing balances, " +
                "no trade dates or costs"
        }
        if (pansSeen.size > 1) {
            warnings += "File contains ${pansSeen.size} PANs (${pansSeen.joinToString()}); " +
                "each row keeps its own masked PAN - verify holder attribution in review"
        }
        if (transactions.isEmpty() && holdings.isEmpty()) {
            warnings += "No depository holdings/transaction rows recognised; " +
                "check this is a transaction-cum-holding statement"
        }
        return ParseResult(
            source = detectedSource,
            transactions = transactions,
            holdings = holdings,
            panMasked = firstPanMasked,
            periodStart = periodStart,
            periodEnd = periodEnd,
            warnings = warnings.map(::maskPansInText).distinct(),
            skippedRows = skipped,
        ).withCanonicalDepositoryMasks()
    }
}

/** CDSL Easi DPC9 files are tilde-delimited line-typed records, not CSV. */
internal fun looksLikeDpc9(bytes: ByteArray): Boolean {
    // cdsl_dpc9.py detect_dpc9: file starts with 01~ after
    // BOM/whitespace, on a csv_guard decode_head_text head so a
    // UTF-16 or Windows-1252 DPC9 file is still claimed. Homefolio
    // superset: a majority of typed records also counts, for
    // exports with a covering header line.
    val text = decodeHeadText(bytes)
    if (text.trimStart('\uFEFF', ' ', '\t', '\r', '\n').startsWith("01~")) {
        return true
    }
    val lines = text.lineSequence().filter { it.isNotBlank() }.take(50).toList()
    if (lines.isEmpty()) return false
    val typed = lines.count { Regex("""^(01|02|03|04|05|07)~""").containsMatchIn(it.trim()) }
    return typed >= 2 && typed * 2 >= lines.size
}

/**
 * Literal transliteration of Chavanni parse_cdsl_dpc9
 * (cdsl_dpc9.py:272-560) in DepositoryParity.kt, incl. the
 * truncation guard and per-BO maps. The previous heuristic reader
 * guessed hybrid shapes Chavanni rejects (rows ending in their
 * quantity, <9-field hybrid rows).
 */
internal fun parseDepositoryDpc9(bytes: ByteArray): ParseResult =
    parseCdslDpc9Literal(bytes)
