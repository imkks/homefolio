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

// Closed / not-yet-executed order states (cross-checked against the
// Chavanni status vocabulary). "Partially executed" deliberately does
// not match: its filled quantity is a real trade.
private val NON_EXECUTED = listOf(
    "cancel", "reject", "fail", "pending", "expir", "void", "unfilled",
    "not executed", "declined", "in progress", "processing",
)

private fun isNonExecuted(status: String?): Boolean {
    val value = status?.lowercase()?.trim() ?: return false
    if ("partial" in value && ("execut" in value || "filled" in value)) return false
    return NON_EXECUTED.any { it in value } || value == "open" ||
        Regex("""\bplaced\b""").containsMatchIn(value)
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
    return isin to symbol
}

/** Charges are a positive magnitude; a negative cell is a credit/refund
 *  whose meaning we do not guess - unknown (null) plus a warning. */
private fun chargesValue(raw: String?, warnings: MutableList<String>): BigDecimal? {
    val signed = parseDecimal(raw) ?: return null
    if (signed.signum() < 0) {
        warnings += "Negative charges cell treated as unknown (possible credit/refund); verify in review"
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
    return if (stated.subtract(derived).abs() > tolerance) {
        "Stated amount differs from quantity x price beyond rounding; stated amount kept - verify in review"
    } else {
        null
    }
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
        "isin" to listOf("isin"),
        "tradeDate" to listOf("trade_date", "trade date", "date"),
        "exchange" to listOf("exchange"),
        "segment" to listOf("segment"),
        "series" to listOf("series"),
        "type" to listOf("trade_type", "trade type", "type", "buy/sell"),
        "auction" to listOf("auction"),
        "quantity" to listOf("quantity", "qty"),
        "price" to listOf("price", "trade price"),
        "tradeId" to listOf("trade_id", "trade id"),
        "orderId" to listOf("order_id", "order id"),
        "executionTime" to listOf("order_execution_time", "order execution time"),
        "name" to listOf("instrument name", "security name", "company name"),
        "status" to listOf("status", "order status"),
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
        val usable = usableRows(data)
        var skipped = usable.skipped
        val fileWarnings = data.warnings + usable.warnings
        val transactions = mutableListOf<ParsedTransaction>()
        for (row in usable.rows) {
            val r = RowReader(data.headers, row, aliases)
            if (isNonExecuted(r.get("status"))) {
                skipped++
                continue
            }
            val quantitySigned = parseDecimal(r.get("quantity"))
            val quantity = quantitySigned?.abs()
            val price = parseDecimal(r.get("price"))?.abs()
            val (type, signWarnings) = applySignConvention(
                mapTxType(r.get("type")), r.get("type"), quantitySigned, null,
            )
            val warnings = signWarnings.toMutableList()
            val (isin, symbol) = isinAndSymbol(r.get("isin"), r.get("symbol"), warnings)
            if (r.get("auction")?.lowercase() in setOf("true", "yes", "1")) {
                warnings += "Auction trade"
            }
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
                    tradeDate = parseDate(r.get("tradeDate") ?: r.get("executionTime")),
                    quantity = quantity,
                    price = price,
                    amount = derivedAmount(quantity, price),
                    currency = "INR",
                    accountMasked = maskAccountRef(r.get("clientId")),
                    notes = notes,
                    warnings = warnings,
                    rawFields = rawFieldMap(data.headers, row),
                ),
            )
        }
        return ParseResult(
            source = source,
            transactions = transactions,
            warnings = fileWarnings + listOfNotNull(
                "Zerodha tradebook carries no charges/taxes; charges are unknown (null), not zero",
                if (skipped > usable.skipped) {
                    "${skipped - usable.skipped} non-executed Zerodha row(s) skipped by status"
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
        "isin" to listOf("isin"),
        "folio" to listOf("folio", "folio number", "folio no"),
        "type" to listOf("transaction type", "order type", "type", "buy/sell", "action"),
        "quantity" to listOf("filled quantity", "executed quantity", "quantity", "qty", "units", "units allotted"),
        "price" to listOf("price", "avg price", "average price", "nav", "execution price"),
        "amount" to listOf("amount", "value", "total amount", "investment amount", "net amount"),
        "tradeDate" to listOf(
            "execution date and time", "execution datetime", "date", "order date",
            "execution date", "transaction date", "trade date",
        ),
        "externalId" to listOf(
            "exchange order id", "order id", "orderid", "transaction id", "reference id",
        ),
        "status" to listOf("status", "order status"),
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
        val normalized = data.headers.map(::normalizeHeader).toSet()
        val isMutualFund = listOf("schemename", "fundname", "folio", "folionumber", "nav", "units")
            .any { it in normalized }
        val usable = usableRows(data)
        var skipped = usable.skipped
        val warnings = (data.warnings + usable.warnings +
            listOfNotNull(netAmountWarning(data))).toMutableList()
        val transactions = mutableListOf<ParsedTransaction>()
        for (row in usable.rows) {
            val r = RowReader(data.headers, row, aliases)
            if (isNonExecuted(r.get("status"))) {
                skipped++
                warnings += "Line ${row.lineNumber}: skipped non-executed order (status: ${maskPansInText(r.get("status").orEmpty())})"
                continue
            }
            val quantitySigned = parseDecimal(r.get("quantity"))
            val quantity = quantitySigned?.abs()
            val price = parseDecimal(r.get("price"))?.abs()
            val amountSigned = parseDecimal(r.get("amount"))
            val statedAmount = amountSigned?.abs()
            val baseType = if (isMutualFund) mfType(mapTxType(r.get("type"))) else mapTxType(r.get("type"))
            val (type, signWarnings) = applySignConvention(baseType, r.get("type"), quantitySigned, amountSigned)
            val rowWarnings = signWarnings.toMutableList()
            amountMismatchWarning(statedAmount, quantity, price)?.let { rowWarnings += it }
            val (isin, symbol) = isinAndSymbol(r.get("isin"), r.get("symbol"), rowWarnings)
            val charges = chargesValue(r.get("charges"), rowWarnings)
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
                    tradeDate = parseDate(r.get("tradeDate")),
                    quantity = quantity,
                    price = price,
                    amount = statedAmount ?: derivedAmount(quantity, price),
                    charges = charges,
                    currency = "INR",
                    notes = r.get("exchange")?.let { "Exchange: $it" },
                    warnings = rowWarnings,
                    rawFields = rawFieldMap(data.headers, row),
                ),
            )
        }
        return ParseResult(source, transactions, warnings = warnings, skippedRows = skipped)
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
        "price" to listOf("nav", "price"),
        "tradeDate" to listOf("date", "transaction date", "trade date"),
        "externalId" to listOf("order id", "transaction id", "reference", "reference id"),
        "status" to listOf("status"),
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
        val usable = usableRows(data)
        var skipped = usable.skipped
        val warnings = (data.warnings + usable.warnings +
            listOfNotNull(netAmountWarning(data))).toMutableList()
        val transactions = mutableListOf<ParsedTransaction>()
        for (row in usable.rows) {
            val r = RowReader(data.headers, row, aliases)
            if (isNonExecuted(r.get("status"))) {
                skipped++
                warnings += "Line ${row.lineNumber}: skipped non-executed transaction (status: ${maskPansInText(r.get("status").orEmpty())})"
                continue
            }
            val quantitySigned = parseDecimal(r.get("quantity"))
            val quantity = quantitySigned?.abs()
            val price = parseDecimal(r.get("price"))?.abs()
            val amountSigned = parseDecimal(r.get("amount"))
            val (type, signWarnings) = applySignConvention(
                mfType(mapTxType(r.get("type"))), r.get("type"), quantitySigned, amountSigned,
            )
            val rowWarnings = signWarnings.toMutableList()
            amountMismatchWarning(amountSigned?.abs(), quantity, price)?.let { rowWarnings += it }
            val isin = cleanIsin(r.get("isin"), rowWarnings)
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
                    tradeDate = parseDate(r.get("tradeDate")),
                    quantity = quantity,
                    price = price,
                    amount = parseMagnitude(r.get("amount")) ?: derivedAmount(quantity, price),
                    currency = "INR",
                    notes = r.get("amc")?.let { "AMC: $it" },
                    warnings = rowWarnings,
                    rawFields = rawFieldMap(data.headers, row),
                ),
            )
        }
        return ParseResult(source, transactions, warnings = warnings, skippedRows = skipped)
    }
}

/** Upstox tradebook / order history. See README for assumed columns. */
object UpstoxParser : TabularParser, KnownHeaders {
    override val source = SourceKind.UPSTOX

    private val aliases = mapOf(
        "symbol" to listOf("symbol", "trading symbol", "scrip", "instrument"),
        "name" to listOf("scrip name", "security name", "company name", "name"),
        "isin" to listOf("isin"),
        "type" to listOf("trade type", "transaction type", "buy/sell", "side", "type"),
        "quantity" to listOf("quantity", "qty", "traded quantity"),
        "price" to listOf("price", "trade price", "average price", "avg price"),
        "amount" to listOf("trade value", "amount", "value", "net amount"),
        "tradeDate" to listOf("trade date", "date", "order date", "execution date"),
        "tradeId" to listOf("trade id", "tradeid", "trade num", "trade number", "trade no"),
        "orderId" to listOf("order id", "orderid"),
        "exchange" to listOf("exchange"),
        "segment" to listOf("segment", "product"),
        "status" to listOf("status", "order status"),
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
        val usable = usableRows(data)
        var skipped = usable.skipped
        val warnings = (data.warnings + usable.warnings +
            listOfNotNull(netAmountWarning(data))).toMutableList()
        val transactions = mutableListOf<ParsedTransaction>()
        for (row in usable.rows) {
            val r = RowReader(data.headers, row, aliases)
            if (isNonExecuted(r.get("status"))) {
                skipped++
                warnings += "Line ${row.lineNumber}: skipped non-executed order (status: ${maskPansInText(r.get("status").orEmpty())})"
                continue
            }
            val quantitySigned = parseDecimal(r.get("quantity"))
            val quantity = quantitySigned?.abs()
            val price = parseDecimal(r.get("price"))?.abs()
            val amountSigned = parseDecimal(r.get("amount"))
            val (type, signWarnings) = applySignConvention(
                mapTxType(r.get("type")), r.get("type"), quantitySigned, amountSigned,
            )
            val rowWarnings = signWarnings.toMutableList()
            amountMismatchWarning(amountSigned?.abs(), quantity, price)?.let { rowWarnings += it }
            val (isin, symbol) = isinAndSymbol(r.get("isin"), r.get("symbol"), rowWarnings)
            val charges = chargesValue(r.get("charges"), rowWarnings)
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
                    tradeDate = parseDate(r.get("tradeDate")),
                    quantity = quantity,
                    price = price,
                    amount = parseMagnitude(r.get("amount")) ?: derivedAmount(quantity, price),
                    charges = charges,
                    currency = "INR",
                    warnings = rowWarnings,
                    notes = listOfNotNull(
                        r.get("exchange")?.let { "Exchange: $it" },
                        r.get("segment")?.let { "Segment: $it" },
                    ).joinToString("; ").ifEmpty { null },
                    rawFields = rawFieldMap(data.headers, row),
                ),
            )
        }
        return ParseResult(source, transactions, warnings = warnings, skippedRows = skipped)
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
        "type" to listOf("type", "event type", "transaction type", "trade type", "action"),
        "kind" to listOf("kind", "asset class", "instrument type"),
        "symbol" to listOf("symbol", "ticker", "trading symbol"),
        "isin" to listOf("isin"),
        "name" to listOf("name", "instrument", "scheme name", "security name", "description"),
        "quantity" to listOf("quantity", "qty", "units", "shares"),
        "price" to listOf("price", "nav", "rate", "unit price"),
        "amount" to listOf("amount", "amount (inr)", "total amount", "value", "total", "consideration"),
        "charges" to listOf("charges", "fees", "brokerage", "taxes"),
        "currency" to listOf("currency", "ccy"),
        "folio" to listOf("folio", "folio number", "folio no"),
        "account" to listOf("account", "account number", "demat account", "client id"),
        "externalId" to listOf("external id", "external_id", "reference", "reference id", "trade id", "order id"),
        "notes" to listOf("notes", "note", "remarks"),
        "status" to listOf("status", "order status"),
        "pan" to listOf("pan"),
    )

    override val knownHeaders: Set<String> = aliases.values.flatten().toSet()

    override fun headerConfidence(headers: List<String>): Double =
        signatureConfidence(headers, listOf("date", "type", "symbol", "isin", "quantity", "price", "amount")) * 0.6

    override fun parse(data: TabularData): ParseResult {
        var panMasked: String? = null
        val pansSeen = linkedSetOf<String>()
        val usable = usableRows(data)
        var skipped = usable.skipped
        val fileWarnings = (data.warnings + usable.warnings).toMutableList()
        val transactions = mutableListOf<ParsedTransaction>()
        for (row in usable.rows) {
            val r = RowReader(data.headers, row, aliases)
            val rowPan = maskPan(r.get("pan"))
            if (panMasked == null) panMasked = rowPan
            rowPan?.let { pansSeen += it }
            if (isNonExecuted(r.get("status"))) {
                skipped++
                fileWarnings += "Line ${row.lineNumber}: skipped non-executed row " +
                    "(status: ${maskPansInText(r.get("status").orEmpty())})"
                continue
            }
            val quantitySigned = parseDecimal(r.get("quantity"))
            val quantity = quantitySigned?.abs()
            val price = parseDecimal(r.get("price"))?.abs()
            val amountSigned = parseDecimal(r.get("amount"))
            // Chavanni universal CSV carries kind=mutual_fund with
            // BUY/SELL wording; in an MF context those are
            // purchase/redemption (folio presence says the same).
            val kind = r.get("kind")?.lowercase().orEmpty()
            val isMutualFund = "mutual" in kind || kind == "mf" || r.get("folio") != null
            val baseType = mapTxType(r.get("type"))
            val (type, signWarnings) = applySignConvention(
                if (isMutualFund) mfType(baseType) else baseType,
                r.get("type"), quantitySigned, amountSigned,
            )
            val rowWarnings = signWarnings.toMutableList()
            amountMismatchWarning(amountSigned?.abs(), quantity, price)?.let { rowWarnings += it }
            val (isin, symbol) = isinAndSymbol(r.get("isin"), r.get("symbol"), rowWarnings)
            val charges = chargesValue(r.get("charges"), rowWarnings)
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
                    tradeDate = parseDate(r.get("tradeDate")),
                    settlementDate = parseDate(r.get("settlementDate")),
                    quantity = quantity,
                    price = price,
                    amount = parseMagnitude(r.get("amount")) ?: derivedAmount(quantity, price),
                    charges = charges,
                    currency = r.get("currency")?.uppercase(),
                    accountMasked = maskAccountRef(r.get("account")),
                    panMasked = rowPan,
                    warnings = rowWarnings,
                    notes = r.get("notes")?.let(::maskPansInText),
                    rawFields = rawFieldMap(data.headers, row),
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
