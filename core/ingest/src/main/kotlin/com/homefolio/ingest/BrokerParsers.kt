package com.homefolio.ingest

import java.math.BigDecimal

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
    headers: List<String>,
    private val row: TabularRow,
    aliases: Map<String, List<String>>,
) {
    private val map = HeaderMap(headers, aliases)
    fun get(canonical: String): String? = map.value(row.fields, canonical)
    fun has(canonical: String): Boolean = map.has(canonical)
}

private fun derivedAmount(quantity: BigDecimal?, price: BigDecimal?): BigDecimal? =
    if (quantity != null && price != null) quantity.multiply(price) else null

/** In a mutual-fund context BUY/SELL wording means purchase/redemption. */
private fun mfType(type: TxType?): TxType? = when (type) {
    TxType.BUY -> TxType.PURCHASE
    TxType.SELL -> TxType.REDEMPTION
    else -> type
}

private fun isNonExecuted(status: String?): Boolean {
    // Chavanni status_columns.py: whole-cell vocabulary only. A
    // substring skip ("cancel" inside free text) dropped real rows;
    // unknown whole-cell status is a review question (statusWarning),
    // never a guess. Partially-executed filled qty is a real trade.
    val value = status?.lowercase()?.trim() ?: return false
    if (value.isEmpty()) return false
    if ("partial" in value &&
        ("execut" in value || "filled" in value)
    ) {
        return false
    }
    val key = normKey(value)
    if (key in STATUS_LEAVE_WORDS) return true
    return key in setOf(
        "pending", "open", "placed", "orderplaced", "inprogress", "processing",
        "void", "reversed", "refunded", "chargeback", "bounced",
        "dishonoured", "dishonored", "notsettled", "settlementfailed",
        "cancelledrejected",
    )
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
    val derived = derivedAmount(quantity, price) ?: return null
    if (stated == null) return null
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
        val unclassified = if (type in setOf(TxType.DIVIDEND, TxType.INTEREST, TxType.CHARGE)) {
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
    else -> Triple(quantity, price, statedAmount ?: derivedAmount(quantity, price))
}

/** A status we neither recognise as executed nor as closed: never guess. */
private fun statusWarning(status: String?): String? {
    val value = status?.lowercase()?.trim()?.ifEmpty { null } ?: return null
    if (isNonExecuted(value)) return null
    val known = listOf(
        "execut", "complet", "success", "filled", "confirm", "allot",
        "settled", "done", "approved", "paid", "credited", "debited",
    ).any { it in value }
    if ("partial" in value && ("execut" in value || "filled" in value)) return null
    return if (known && "partial" !in value) {
        null
    } else {
        "Order status '${maskPansInText(status.trim()).take(40)}' is not a recognised " +
            "executed state; row kept for review - verify it actually executed"
    }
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

/** Zerodha Console tradebook (equity/F&O). See README for assumed columns. */
object ZerodhaTradebookParser : TabularParser, KnownHeaders {
    override val source = SourceKind.ZERODHA_TRADEBOOK

    private val aliases = mapOf(
        "symbol" to listOf("symbol", "trading symbol", "instrument"),
        "isin" to listOf("isin", "isin code"),
        "tradeDate" to listOf("trade_date", "trade date", "date", "txn date", "transaction date"),
        "exchange" to listOf("exchange"),
        "segment" to listOf("segment"),
        "series" to listOf("series"),
        "type" to listOf("trade_type", "trade type", "type", "buy/sell"),
        "auction" to listOf("auction"),
        "quantity" to listOf("quantity", "qty", "trade_qty", "traded_qty", "units"),
        "price" to listOf("price", "trade price", "avg price", "average price", "rate", "nav", "execution price"),
        "tradeId" to listOf("trade_id", "trade id", "trade_no", "trade number"),
        "orderId" to listOf("order_id", "order id", "order_no", "order number"),
        "executionTime" to listOf("order_execution_time", "order execution time"),
        "name" to listOf("instrument name", "security name", "company name"),
        "status" to listOf("status", "order status", "order state", "order result"),
        "clientId" to listOf("client_id", "client id", "user_id", "user id"),
        "expiry" to listOf("expiry_date", "expiry date"),
        "strike" to listOf("strike_price", "strike price"),
        "optionType" to listOf("option_type", "option type"),
    )

    override val knownHeaders: Set<String> =
        aliases.values.flatten().toSet() + setOf("trade_id", "order_execution_time", "auction", "series")

    // Distinctive Zerodha columns only: generic quantity/price/trade-date
    // words also appear in Upstox/Groww exports and must not win detection.
    override fun headerConfidence(headers: List<String>): Double =
        signatureConfidence(
            headers,
            listOf(
                "symbol", "trade_type", "trade_id", "order_id",
                "order_execution_time", "auction", "series", "segment",
            ),
        )

    override fun parse(data: TabularData): ParseResult {
        val usable = usableRows(data, knownHeaders)
        var skipped = usable.skipped
        var statusSkipped = 0
        val segmentSkipped = mutableMapOf<String, Int>()
        val fileWarnings = data.warnings + usable.warnings
        val transactions = mutableListOf<ParsedTransaction>()
        for (row in usable.rows) {
            val r = RowReader(row.headers ?: data.headers, row, aliases)
            if (isNonExecuted(r.get("status"))) {
                skipped++
                statusSkipped++
                continue
            }
            // Delivery segments only (Chavanni's allowlist). An F&O/CDS
            // row imported as an equity BUY/SELL corrupts holdings and
            // tax lots; skip it counted and named, never silently.
            val segment = r.get("segment")?.trim()?.uppercase().orEmpty()
            if (segment !in setOf("", "EQ", "MF", "SM", "BE", "BZ", "GB", "SLB")) {
                skipped++
                segmentSkipped[segment] = (segmentSkipped[segment] ?: 0) + 1
                continue
            }
            val warnings = row.repairWarnings.toMutableList()
            val quantitySigned = decimalCell(r.get("quantity"), warnings)
            val quantity = quantitySigned?.abs()
            val price = priceValue(r.get("price"), warnings)
            val baseType = mapTxType(r.get("type"))
            val (type, signWarnings) = applySignConvention(
                if (segment == "MF") mfType(baseType) else baseType,
                r.get("type"), quantitySigned, null,
            )
            warnings += signWarnings
            statusWarning(r.get("status"))?.let { warnings += it }
            val (isin, symbol) = isinAndSymbol(r.get("isin"), r.get("symbol"), warnings)
            if (r.get("auction")?.lowercase() in setOf("true", "yes", "1")) {
                warnings += "Auction trade"
            }
            val (tradeDate, dateWarning) =
                dateCell(r.get("tradeDate") ?: r.get("executionTime"))
            dateWarning?.let { warnings += it }
            val (resolvedQty, resolvedPrice, amount) =
                resolveAmounts(type, null, quantity, price, warnings)
            val notes = listOfNotNull(
                r.get("exchange")?.let { "Exchange: $it" },
                r.get("segment")?.let { "Segment: $it" },
                r.get("series")?.let { "Series: $it" },
                r.get("expiry")?.let { "Expiry: $it" },
                r.get("strike")?.let { "Strike: $it" },
                r.get("optionType")?.let { "Option: $it" },
            ).joinToString("; ").ifEmpty { null }
            transactions += finishRow(
                ParsedTransaction(
                    source = source,
                    sourceRow = row.lineNumber,
                    externalId = r.get("tradeId") ?: r.get("orderId"),
                    instrument = InstrumentRef(isin = isin, symbol = symbol, name = r.get("name")),
                    type = type,
                    rawType = r.get("type"),
                    tradeDate = tradeDate,
                    quantity = resolvedQty,
                    price = resolvedPrice,
                    amount = amount,
                    currency = "INR",
                    accountMasked = maskAccountRef(r.get("clientId"))
                        ?: data.preambleAccountMasked,
                    panMasked = data.preamblePanMasked,
                    notes = notes,
                    warnings = warnings,
                    rawFields = rawFieldMap(row.headers ?: data.headers, row),
                ),
            )
        }
        return ParseResult(
            source = source,
            transactions = transactions,
            panMasked = data.preamblePanMasked,
            warnings = fileWarnings + listOfNotNull(
                "Zerodha tradebook carries no charges/taxes; charges are unknown (null), not zero",
                if (statusSkipped > 0) {
                    "$statusSkipped non-executed Zerodha row(s) skipped by status"
                } else {
                    null
                },
                if (segmentSkipped.isNotEmpty()) {
                    "Skipped ${segmentSkipped.values.sum()} non-delivery segment row(s) " +
                        "(${segmentSkipped.entries.joinToString { "${it.key}:${it.value}" }}); " +
                        "only EQ/MF/delivery rows are imported - F&O needs its own statement"
                } else {
                    null
                },
            ),
            skippedRows = skipped,
        )
    }
}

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
        "charges" to listOf("charges", "brokerage", "fees"),
    )

    override val knownHeaders: Set<String> = aliases.values.flatten().toSet()

    override fun headerConfidence(headers: List<String>): Double {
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
        val usable = usableRows(data, knownHeaders)
        var skipped = usable.skipped
        val warnings = (data.warnings + usable.warnings +
            listOfNotNull(netAmountWarning(data))).toMutableList()
        val transactions = mutableListOf<ParsedTransaction>()
        for (row in usable.rows) {
            val r = RowReader(row.headers ?: data.headers, row, aliases)
            if (isNonExecuted(r.get("status"))) {
                skipped++
                warnings += "Line ${row.lineNumber}: skipped non-executed order (status: ${maskPansInText(r.get("status").orEmpty())})"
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
            val mapped = mapTxType(r.get("type"))
            val baseType = when {
                mapped != null && isMutualFund -> mfType(mapped)
                mapped != null -> mapped
                else -> buySell?.second
            }
            val (type, signWarnings) = applySignConvention(baseType, r.get("type"), quantitySigned, amountSigned)
            rowWarnings += signWarnings
            statusWarning(r.get("status"))?.let { rowWarnings += it }
            amountMismatchWarning(statedAmount, quantity, price)?.let { rowWarnings += it }
            val (isin, symbol) = isinAndSymbol(r.get("isin"), r.get("symbol"), rowWarnings)
            val charges = chargesValue(r.get("charges"), rowWarnings)
            val (tradeDate, dateWarning) = dateCell(r.get("tradeDate"))
            dateWarning?.let { rowWarnings += it }
            val (resolvedQty, resolvedPrice, resolvedAmount) =
                resolveAmounts(type, statedAmount, quantity, price, rowWarnings)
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
                    quantity = resolvedQty,
                    price = resolvedPrice,
                    amount = resolvedAmount,
                    charges = charges,
                    currency = "INR",
                    accountMasked = data.preambleAccountMasked,
                    panMasked = data.preamblePanMasked,
                    notes = r.get("exchange")?.let { "Exchange: $it" },
                    warnings = rowWarnings,
                    rawFields = rawFieldMap(row.headers ?: data.headers, row),
                ),
            )
        }
        return ParseResult(
            source, transactions,
            panMasked = data.preamblePanMasked,
            warnings = warnings, skippedRows = skipped,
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
        "amc" to listOf("amc", "fund house"),
    )

    override val knownHeaders: Set<String> = aliases.values.flatten().toSet()

    // Real Kuvera report: Date, Folio Number, Name of the Fund, ISIN,
    // Order, Units, NAV, Amount (INR).
    override fun headerConfidence(headers: List<String>): Double =
        signatureConfidence(
            headers,
            listOf(
                "folio number", "name of the fund", "order", "units", "nav",
                "amount (inr)", "scheme name", "transaction type",
            ),
        ) * 0.95

    override fun parse(data: TabularData): ParseResult {
        val usable = usableRows(data, knownHeaders)
        var skipped = usable.skipped
        val warnings = (data.warnings + usable.warnings +
            listOfNotNull(netAmountWarning(data))).toMutableList()
        val transactions = mutableListOf<ParsedTransaction>()
        for (row in usable.rows) {
            val r = RowReader(row.headers ?: data.headers, row, aliases)
            if (isNonExecuted(r.get("status"))) {
                skipped++
                warnings += "Line ${row.lineNumber}: skipped non-executed transaction (status: ${maskPansInText(r.get("status").orEmpty())})"
                continue
            }
            val rowWarnings = row.repairWarnings.toMutableList()
            val quantitySigned = decimalCell(r.get("quantity"), rowWarnings)
            val quantity = quantitySigned?.abs()
            val price = priceValue(r.get("price"), rowWarnings)
            val amountSigned = decimalCell(r.get("amount"), rowWarnings)
            val (type, signWarnings) = applySignConvention(
                mfType(mapTxType(r.get("type"))), r.get("type"), quantitySigned, amountSigned,
            )
            rowWarnings += signWarnings
            statusWarning(r.get("status"))?.let { rowWarnings += it }
            amountMismatchWarning(amountSigned?.abs(), quantity, price)?.let { rowWarnings += it }
            val isin = cleanIsin(r.get("isin"), rowWarnings)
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
                        name = r.get("name"),
                        folioMasked = maskAccountRef(r.get("folio")),
                    ),
                    type = type,
                    rawType = r.get("type"),
                    tradeDate = tradeDate,
                    quantity = resolvedQty,
                    price = resolvedPrice,
                    amount = resolvedAmount,
                    currency = "INR",
                    accountMasked = data.preambleAccountMasked,
                    panMasked = data.preamblePanMasked,
                    notes = r.get("amc")?.let { "AMC: $it" },
                    warnings = rowWarnings,
                    rawFields = rawFieldMap(row.headers ?: data.headers, row),
                ),
            )
        }
        return ParseResult(
            source, transactions,
            panMasked = data.preamblePanMasked,
            warnings = warnings, skippedRows = skipped,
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
        "segment" to listOf("segment", "product"),
        "status" to listOf("status", "order status", "order state", "order result"),
        "charges" to listOf("charges", "brokerage"),
    )

    override val knownHeaders: Set<String> = aliases.values.flatten().toSet()

    // Real Upstox tradebook: Trade Date, Trade Time, Scrip Name, ISIN,
    // Exchange, Segment, Side, Quantity, Price, Trade Value, Trade Num.
    override fun headerConfidence(headers: List<String>): Double =
        signatureConfidence(
            headers,
            listOf(
                "scrip name", "side", "trade num", "trade value", "trade time",
                "isin", "quantity", "price",
            ),
        ) * 0.95

    override fun parse(data: TabularData): ParseResult {
        val usable = usableRows(data, knownHeaders)
        var skipped = usable.skipped
        val warnings = (data.warnings + usable.warnings +
            listOfNotNull(netAmountWarning(data))).toMutableList()
        val transactions = mutableListOf<ParsedTransaction>()
        for (row in usable.rows) {
            val r = RowReader(row.headers ?: data.headers, row, aliases)
            if (isNonExecuted(r.get("status"))) {
                skipped++
                warnings += "Line ${row.lineNumber}: skipped non-executed order (status: ${maskPansInText(r.get("status").orEmpty())})"
                continue
            }
            val segment = r.get("segment")?.trim()?.uppercase().orEmpty()
            if (segment in setOf("FO", "F&O", "CDS", "MCX", "COM", "CUR", "FUT", "OPT")) {
                skipped++
                warnings += "Line ${row.lineNumber}: skipped non-delivery segment row " +
                    "($segment); only equity/delivery rows are imported"
                continue
            }
            val rowWarnings = row.repairWarnings.toMutableList()
            val quantitySigned = decimalCell(r.get("quantity"), rowWarnings)
            val quantity = quantitySigned?.abs()
            val price = priceValue(r.get("price"), rowWarnings)
            val amountSigned = decimalCell(r.get("amount"), rowWarnings)
            val (type, signWarnings) = applySignConvention(
                mapTxType(r.get("type")), r.get("type"), quantitySigned, amountSigned,
            )
            rowWarnings += signWarnings
            statusWarning(r.get("status"))?.let { rowWarnings += it }
            amountMismatchWarning(amountSigned?.abs(), quantity, price)?.let { rowWarnings += it }
            val (isin, symbol) = isinAndSymbol(r.get("isin"), r.get("symbol"), rowWarnings)
            val charges = chargesValue(r.get("charges"), rowWarnings)
            val (tradeDate, dateWarning) = dateCell(r.get("tradeDate"))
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
                    accountMasked = data.preambleAccountMasked,
                    panMasked = data.preamblePanMasked,
                    warnings = rowWarnings,
                    notes = listOfNotNull(
                        r.get("exchange")?.let { "Exchange: $it" },
                        r.get("segment")?.let { "Segment: $it" },
                    ).joinToString("; ").ifEmpty { null },
                    rawFields = rawFieldMap(row.headers ?: data.headers, row),
                ),
            )
        }
        return ParseResult(
            source, transactions,
            panMasked = data.preamblePanMasked,
            warnings = warnings, skippedRows = skipped,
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
        "charges" to listOf("charges", "fees", "brokerage", "taxes"),
        "currency" to listOf("currency", "ccy"),
        "folio" to listOf("folio", "folio number", "folio no"),
        "account" to listOf("account", "account number", "demat account", "client id"),
        "externalId" to listOf("external id", "external_id", "reference", "reference id", "trade id", "order id"),
        "notes" to listOf("notes", "note", "remarks"),
        "status" to listOf("status", "order status", "order state", "order result"),
        "pan" to listOf("pan"),
    )

    override val knownHeaders: Set<String> = aliases.values.flatten().toSet()

    override fun headerConfidence(headers: List<String>): Double =
        signatureConfidence(headers, listOf("date", "type", "symbol", "isin", "quantity", "price", "amount")) * 0.6

    override fun parse(data: TabularData): ParseResult {
        var panMasked: String? = data.preamblePanMasked
        val pansSeen = linkedSetOf<String>()
        data.preamblePanMasked?.let { pansSeen += it }
        val usable = usableRows(data, knownHeaders)
        var skipped = usable.skipped
        val fileWarnings = (data.warnings + usable.warnings).toMutableList()
        val transactions = mutableListOf<ParsedTransaction>()
        for (row in usable.rows) {
            val r = RowReader(row.headers ?: data.headers, row, aliases)
            val rowPan = maskPan(r.get("pan")) ?: data.preamblePanMasked
            if (panMasked == null) panMasked = rowPan
            rowPan?.let { pansSeen += it }
            if (isNonExecuted(r.get("status"))) {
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
            val (type, signWarnings) = applySignConvention(
                baseType, r.get("type"), quantitySigned, amountSigned,
            )
            rowWarnings += signWarnings
            statusWarning(r.get("status"))?.let { rowWarnings += it }
            amountMismatchWarning(amountSigned?.abs(), quantity, price)?.let { rowWarnings += it }
            val (isin, symbol) = isinAndSymbol(r.get("isin"), r.get("symbol"), rowWarnings)
            val charges = chargesValue(r.get("charges"), rowWarnings)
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
            warnings = fileWarnings + if (pansSeen.size > 1) {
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
                    price = value.divide(quantity, 4, java.math.RoundingMode.HALF_UP)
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
        )
    }
}

/** CDSL Easi DPC9 files are tilde-delimited line-typed records, not CSV. */
internal fun looksLikeDpc9(bytes: ByteArray): Boolean {
    val text = bytes.toString(Charsets.UTF_8)
    val lines = text.lineSequence().filter { it.isNotBlank() }.take(50).toList()
    if (lines.isEmpty()) return false
    val typed = lines.count { Regex("""^(01|02|03|04|05|07)~""").containsMatchIn(it.trim()) }
    return typed >= 2 && typed * 2 >= lines.size
}

/**
 * Parse a DPC9 statement (record layout cross-checked against Chavanni):
 * 01 account header (BO id / PAN / statement date), 02 share line
 * (ISIN + name for following rows), 04 transaction
 * (date ~ particulars ~ C/D ~ quantity ~ balance) or short holding row,
 * 05 transaction (ISIN ~ name ~ Dr/Cr ~ date ~ quantity ~ price),
 * 07 holding row. Unknown/unparseable records are counted and warned,
 * never silently dropped. Prices are kept as stated; transfer amounts
 * are not derived from them.
 */
internal fun parseDepositoryDpc9(bytes: ByteArray): ParseResult {
    val text = bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF")
    val warnings = mutableListOf<String>()
    val transactions = mutableListOf<ParsedTransaction>()
    val holdings = mutableListOf<ParsedHolding>()
    var accountMasked: String? = null
    var panMasked: String? = null
    val pansSeen = linkedSetOf<String>()
    var stmtDate: java.time.LocalDate? = null
    var currentIsin: String? = null
    var currentName: String? = null
    var shareLineBad = false
    var skipped = 0
    var periodStart: java.time.LocalDate? = null

    fun recordTx(
        lineNumber: Int,
        isin: String?,
        name: String?,
        direction: TxType?,
        narration: String?,
        date: java.time.LocalDate?,
        quantity: BigDecimal?,
        price: BigDecimal?,
        rawParts: List<String>,
    ) {
        val rowWarnings = mutableListOf<String>()
        val lower = narration?.lowercase().orEmpty()
        val encumbrance = listOf("pledge", "unpledge", "earmark", "freeze", "unfreeze")
            .any { it in lower }
        val specific = mapTxType(narration)
        val type = when {
            encumbrance -> {
                rowWarnings += "Pledge/earmark/freeze row: ownership does not " +
                    "change; classify manually or exclude"
                null
            }
            specific in setOf(
                TxType.CORPORATE_ACTION, TxType.DIVIDEND,
                TxType.INTEREST, TxType.CHARGE,
            ) -> specific
            else -> direction
        }
        if (date != null && (periodStart == null || date < periodStart)) periodStart = date
        var signedQuantity = quantity
        if (signedQuantity != null && signedQuantity.signum() < 0) {
            rowWarnings += "Negative quantity read as its magnitude; direction " +
                "taken from the Debit/Credit marker"
            signedQuantity = signedQuantity.abs()
        }
        var signedPrice = price
        if (signedPrice != null && signedPrice.signum() < 0) {
            rowWarnings += "Negative price cell treated as unknown; verify price in review"
            signedPrice = null
        }
        val (resolvedQty, resolvedPrice, resolvedAmount) =
            resolveAmounts(type, null, signedQuantity, signedPrice, rowWarnings)
        transactions += finishRow(
            ParsedTransaction(
                source = SourceKind.CDSL_CAS,
                sourceRow = lineNumber,
                instrument = InstrumentRef(isin = isin, name = name?.let(::maskPansInText)),
                type = type,
                rawType = narration,
                tradeDate = date,
                quantity = resolvedQty,
                price = resolvedPrice,
                amount = resolvedAmount,
                currency = "INR",
                accountMasked = accountMasked,
                panMasked = panMasked,
                confidence = if (type != null && isin != null) 0.85 else 0.5,
                notes = narration?.let { "Narration: ${maskPansInText(it)}" },
                warnings = rowWarnings,
                rawFields = sanitizeRawFields(
                    rawParts.mapIndexed { i, part -> "field${i + 1}" to part }.toMap(),
                ),
            ),
        )
    }

    for ((index, rawLine) in text.lines().withIndex()) {
        val line = rawLine.trim()
        if (line.isEmpty()) continue
        val lineNumber = index + 1
        val parts = line.split("~").map { it.trim() }
        when (parts[0]) {
            "01" -> {
                currentIsin = null
                currentName = null
                shareLineBad = false
                for (part in parts.drop(1)) {
                    when {
                        Regex("""\d{16}""").matches(part) ||
                            Regex("""(?i)IN\d{14}""").matches(part) ->
                            accountMasked = maskAccountRef(part)
                        maskPan(part) != null -> {
                            panMasked = maskPan(part)
                            panMasked?.let { pansSeen += it }
                        }
                        else -> dateCell(part).first?.let { stmtDate = it }
                    }
                }
            }
            "02", "03" -> {
                for (part in parts.drop(1)) {
                    if (Regex("""\d{16}""").matches(part)) {
                        accountMasked = maskAccountRef(part)
                    } else if (maskPan(part) != null) {
                        panMasked = maskPan(part)
                        panMasked?.let { pansSeen += it }
                    }
                }
                if (parts[0] == "02") {
                    val isinIndex = parts.indexOfFirst {
                        Regex("""(?i)IN[A-Z0-9]{10}""").matches(it)
                    }
                    if (isinIndex >= 0) {
                        currentIsin = parts[isinIndex].uppercase()
                        currentName = parts.getOrNull(isinIndex + 1)
                            ?.ifEmpty { null } ?: currentIsin
                        shareLineBad = false
                    } else {
                        currentIsin = null
                        currentName = null
                        shareLineBad = true
                    }
                }
            }
            "04" -> {
                val isinInRow = parts.indexOfFirst {
                    Regex("""(?i)IN[A-Z0-9]{10}""").matches(it)
                }
                val directionInRow = parts.any {
                    it.uppercase() in setOf("CR", "DR", "CREDIT", "DEBIT", "C", "D", "IN", "OUT")
                }
                when {
                    parts.size in 5..7 && isinInRow == 1 && !directionInRow &&
                        parseDecimal(parts[3]) != null -> {
                        // Short holding row: 04~ISIN~name~units~value[~date].
                        // A direction token means transaction shape
                        // (04~ISIN~name~CR~date~qty), never a holding.
                        val unitsSigned = parseDecimal(parts[3])
                        val units = unitsSigned?.takeIf { it.signum() >= 0 }
                        if (unitsSigned == null) {
                            skipped++
                            warnings += "Line $lineNumber: DPC9 holding row with " +
                                "unreadable units not imported"
                        } else {
                            holdings += finishHolding(ParsedHolding(
                                source = SourceKind.CDSL_CAS,
                                sourceRow = lineNumber,
                                instrument = InstrumentRef(
                                    isin = parts[1].uppercase(),
                                    name = parts[2].ifEmpty { null }?.let(::maskPansInText),
                                ),
                                quantity = units,
                                currentValue = parseDecimal(parts[4])
                                    ?.takeIf { it.signum() >= 0 },
                                asOfDate = parts.getOrNull(5)?.let { dateCell(it).first }
                                    ?: stmtDate,
                                accountMasked = accountMasked,
                                panMasked = panMasked,
                                confidence = 0.85,
                                warnings = listOfNotNull(
                                    if (unitsSigned.signum() < 0) {
                                        "Negative holdings quantity treated as unknown; verify in review"
                                    } else {
                                        null
                                    },
                                    if ((parseDecimal(parts[4])?.signum() ?: 0) < 0) {
                                        "Negative holdings value treated as unknown; verify in review"
                                    } else {
                                        null
                                    },
                                ),
                                rawFields = sanitizeRawFields(
                                    parts.mapIndexed { i, part -> "field${i + 1}" to part }.toMap(),
                                ),
                            ))
                        }
                    }
                    isinInRow >= 0 -> {
                        // Hybrid transaction row carrying its own ISIN.
                        val directionToken = parts.firstOrNull {
                            it.uppercase() in setOf("CR", "DR", "CREDIT", "DEBIT", "C", "D", "IN", "OUT")
                        }?.uppercase()
                        val date = parts.firstNotNullOfOrNull { dateCell(it).first }
                        // Dates (ddMMyyyy/yyyyMMdd) and long ids are
                        // decimal-shaped but are not quantity/price.
                        val numbers = parts.filterIndexed { i, part ->
                            i != 0 && i != isinInRow && parseDecimal(part) != null &&
                                !Regex("""\d{16}""").matches(part) &&
                                !(Regex("""\d{8}""").matches(part) &&
                                    dateCell(part).first != null)
                        }.mapNotNull { parseDecimal(it) }
                        val quantity = when {
                            numbers.size >= 3 -> numbers[1]
                            numbers.isNotEmpty() -> numbers[0]
                            else -> null
                        }
                        if (directionToken == null || date == null || quantity == null) {
                            skipped++
                            warnings += "Line $lineNumber: unparseable DPC9 transaction " +
                                "row not imported"
                        } else {
                            val name = parts.getOrNull(isinInRow + 1)
                                ?.takeIf { parseDecimal(it) == null } ?: currentName
                            val narration = parts.drop(isinInRow + 2)
                                .filter { it.isNotEmpty() && parseDecimal(it) == null && it != name }
                                .joinToString(" ").ifEmpty { null }
                            recordTx(
                                lineNumber, parts[isinInRow].uppercase(), name,
                                if (directionToken in setOf("CR", "CREDIT", "C", "IN")) {
                                    TxType.TRANSFER_IN
                                } else {
                                    TxType.TRANSFER_OUT
                                },
                                narration, date, quantity,
                                if (numbers.size >= 3) numbers.getOrNull(2) else numbers.getOrNull(1),
                                parts,
                            )
                        }
                    }
                    currentIsin != null && !shareLineBad && parts.size >= 6 -> {
                        // Documented positional row:
                        // 04~date~particulars~C/D~quantity~balance~ids
                        val date = dateCell(parts[1]).first
                        val directionToken = parts[3].uppercase()
                        val quantity = parseDecimal(parts[4])
                        val balance = parseDecimal(parts[5])
                        if (date == null || quantity == null || quantity.signum() == 0 ||
                            balance == null ||
                            directionToken !in setOf("CR", "DR", "CREDIT", "DEBIT", "C", "D", "IN", "OUT", "BUY", "SELL")
                        ) {
                            skipped++
                            warnings += "Line $lineNumber: unparseable DPC9 transaction " +
                                "row not imported"
                        } else {
                            recordTx(
                                lineNumber, currentIsin, currentName,
                                if (directionToken in setOf("CR", "CREDIT", "C", "IN", "BUY")) {
                                    TxType.TRANSFER_IN
                                } else {
                                    TxType.TRANSFER_OUT
                                },
                                parts[2].ifEmpty { null }, date, quantity, null, parts,
                            )
                        }
                    }
                    else -> {
                        skipped++
                        warnings += "Line $lineNumber: DPC9 transaction row not imported " +
                            "(its share line could not be read)"
                    }
                }
            }
            "05" -> {
                if (parts.size >= 7 && Regex("""(?i)IN[A-Z0-9]{10}""").matches(parts[1]) &&
                    parts[3].uppercase() in setOf("CR", "DR", "IN", "OUT", "C", "D", "BUY", "SELL")
                ) {
                    val date = dateCell(parts[4]).first
                    val quantity = parseDecimal(parts[5])
                    if (date == null || quantity == null || quantity.signum() == 0) {
                        skipped++
                        warnings += "Line $lineNumber: malformed DPC9 transaction row not imported"
                    } else {
                        recordTx(
                            lineNumber, parts[1].uppercase(),
                            parts[2].ifEmpty { null },
                            if (parts[3].uppercase() in setOf("CR", "IN", "C", "BUY")) {
                                TxType.TRANSFER_IN
                            } else {
                                TxType.TRANSFER_OUT
                            },
                            parts.drop(7).filter {
                                it.isNotEmpty() && parseDecimal(it) == null
                            }.joinToString(" ").ifEmpty { null },
                            date, quantity, parseDecimal(parts[6]), parts,
                        )
                    }
                } else {
                    skipped++
                    warnings += "Line $lineNumber: unparseable DPC9 transaction row not imported"
                }
            }
            "07" -> {
                val isinIndex = parts.indexOfFirst {
                    Regex("""(?i)IN[A-Z0-9]{10}""").matches(it)
                }
                val numbers = parts.filterIndexed { i, part ->
                    i != 0 && i != isinIndex && parseDecimal(part) != null &&
                        !Regex("""\d{16}|\d{8}""").matches(part)
                }.mapNotNull { parseDecimal(it) }
                if (isinIndex < 0 || numbers.isEmpty()) {
                    skipped++
                    warnings += "Line $lineNumber: incomplete DPC9 holding row not imported"
                } else {
                    val name = parts.filterIndexed { i, part ->
                        i != 0 && i != isinIndex && part.isNotEmpty() &&
                            parseDecimal(part) == null && maskPan(part) == null
                    }.maxByOrNull { it.length }
                    holdings += finishHolding(ParsedHolding(
                        source = SourceKind.CDSL_CAS,
                        sourceRow = lineNumber,
                        instrument = InstrumentRef(
                            isin = parts[isinIndex].uppercase(),
                            name = name?.let(::maskPansInText),
                        ),
                        quantity = numbers[0].takeIf { it.signum() >= 0 },
                        currentValue = numbers.getOrNull(1)
                            ?.takeIf { it.signum() >= 0 },
                        asOfDate = stmtDate,
                        accountMasked = accountMasked,
                        panMasked = panMasked,
                        confidence = 0.85,
                        warnings = listOfNotNull(
                            if (numbers[0].signum() < 0) {
                                "Negative holdings quantity treated as unknown; verify in review"
                            } else {
                                null
                            },
                            if ((numbers.getOrNull(1)?.signum() ?: 0) < 0) {
                                "Negative holdings value treated as unknown; verify in review"
                            } else {
                                null
                            },
                        ),
                        rawFields = sanitizeRawFields(
                            parts.mapIndexed { i, part -> "field${i + 1}" to part }.toMap(),
                        ),
                    ))
                }
            }
            else -> {
                skipped++
                warnings += "Line $lineNumber: unknown DPC9 record type " +
                    "'${maskPansInText(parts[0]).take(10)}' skipped"
            }
        }
    }
    if (transactions.isNotEmpty()) {
        warnings += "Depository statement rows carry quantities without execution " +
            "prices; cost basis is unknown unless a broker tradebook matches them"
    }
    if (pansSeen.size > 1) {
        warnings += "File contains ${pansSeen.size} PANs (${pansSeen.joinToString()}); " +
            "verify holder attribution in review"
    }
    if (transactions.isEmpty() && holdings.isEmpty()) {
        warnings += "No DPC9 holdings/transaction rows recognised"
    }
    return ParseResult(
        source = SourceKind.CDSL_CAS,
        transactions = transactions,
        holdings = holdings,
        panMasked = pansSeen.firstOrNull(),
        periodStart = periodStart,
        periodEnd = stmtDate,
        warnings = warnings.map(::maskPansInText).distinct(),
        skippedRows = skipped,
    )
}
