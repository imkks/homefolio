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

private val NON_EXECUTED = listOf("cancel", "reject", "fail", "pending", "expired", "void")

private fun isNonExecuted(status: String?): Boolean {
    val value = status?.lowercase() ?: return false
    return NON_EXECUTED.any { it in value }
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
        type to listOf(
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
        "expiry" to listOf("expiry_date", "expiry date"),
        "strike" to listOf("strike_price", "strike price"),
        "optionType" to listOf("option_type", "option type"),
    )

    override val knownHeaders: Set<String> =
        aliases.values.flatten().toSet() + setOf("trade_id", "order_execution_time", "auction", "series")

    override fun headerConfidence(headers: List<String>): Double =
        signatureConfidence(headers, listOf("symbol", "trade_date", "trade_type", "quantity", "price", "trade_id", "order_id", "segment"))

    override fun parse(data: TabularData): ParseResult {
        val transactions = data.rows.map { row ->
            val r = RowReader(data.headers, row, aliases)
            val quantitySigned = parseDecimal(r.get("quantity"))
            val quantity = quantitySigned?.abs()
            val price = parseDecimal(r.get("price"))?.abs()
            val (type, signWarnings) = applySignConvention(
                mapTxType(r.get("type")), r.get("type"), quantitySigned, null,
            )
            val warnings = signWarnings.toMutableList()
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
            finishRow(
                ParsedTransaction(
                    source = source,
                    sourceRow = row.lineNumber,
                    externalId = r.get("tradeId") ?: r.get("orderId"),
                    instrument = InstrumentRef(isin = r.get("isin")?.uppercase(), symbol = r.get("symbol")),
                    type = type,
                    rawType = r.get("type"),
                    tradeDate = parseDate(r.get("tradeDate") ?: r.get("executionTime")),
                    quantity = quantity,
                    price = price,
                    amount = derivedAmount(quantity, price),
                    currency = "INR",
                    notes = notes,
                    warnings = warnings,
                    rawFields = rawFieldMap(data.headers, row),
                ),
            )
        }
        return ParseResult(
            source = source,
            transactions = transactions,
            warnings = data.warnings +
                "Zerodha tradebook carries no charges/taxes; charges are unknown (null), not zero",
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
        "quantity" to listOf("quantity", "qty", "units", "units allotted"),
        "price" to listOf("price", "avg price", "average price", "nav", "execution price"),
        "amount" to listOf("amount", "value", "total amount", "investment amount", "net amount"),
        "tradeDate" to listOf("date", "order date", "execution date", "transaction date", "trade date"),
        "externalId" to listOf("order id", "orderid", "transaction id", "reference id"),
        "status" to listOf("status", "order status"),
        "exchange" to listOf("exchange"),
        "charges" to listOf("charges", "brokerage", "fees"),
    )

    override val knownHeaders: Set<String> = aliases.values.flatten().toSet()

    override fun headerConfidence(headers: List<String>): Double {
        // Groww headers are generic words; cap confidence so a distinctive
        // Zerodha/Upstox/Kuvera signature wins, and let the user force
        // Groww in review when detection is ambiguous.
        val score = signatureConfidence(headers, listOf("stock name", "order type", "quantity", "price", "status"))
        val mfScore = signatureConfidence(headers, listOf("scheme name", "folio", "nav", "units", "amount"))
        return maxOf(score, mfScore) * 0.85
    }

    override fun parse(data: TabularData): ParseResult {
        val normalized = data.headers.map(::normalizeHeader).toSet()
        val isMutualFund = listOf("schemename", "fundname", "folio", "folionumber", "nav", "units")
            .any { it in normalized }
        var skipped = 0
        val warnings = data.warnings.toMutableList()
        val transactions = mutableListOf<ParsedTransaction>()
        for (row in data.rows) {
            val r = RowReader(data.headers, row, aliases)
            if (isNonExecuted(r.get("status"))) {
                skipped++
                warnings += "Line ${row.lineNumber}: skipped non-executed order (status: ${r.get("status")})"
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
            if (statedAmount != null && derivedAmount(quantity, price) != null &&
                statedAmount.subtract(derivedAmount(quantity, price)).abs() > BigDecimal("1.00")
            ) {
                rowWarnings += "Stated amount differs from quantity x price by more than 1.00; stated amount kept"
            }
            transactions += finishRow(
                ParsedTransaction(
                    source = source,
                    sourceRow = row.lineNumber,
                    externalId = r.get("externalId"),
                    instrument = InstrumentRef(
                        isin = r.get("isin")?.uppercase(),
                        symbol = r.get("symbol"),
                        name = r.get("name"),
                        folioMasked = maskAccountRef(r.get("folio")),
                    ),
                    type = type,
                    rawType = r.get("type"),
                    tradeDate = parseDate(r.get("tradeDate")),
                    quantity = quantity,
                    price = price,
                    amount = statedAmount ?: derivedAmount(quantity, price),
                    charges = parseMagnitude(r.get("charges")),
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
        "name" to listOf("scheme name", "fund name", "scheme", "fund", "name"),
        "isin" to listOf("isin"),
        "folio" to listOf("folio", "folio number", "folio no"),
        "type" to listOf("transaction type", "type", "transaction", "action"),
        "amount" to listOf("amount", "investment amount", "transaction amount", "net amount"),
        "quantity" to listOf("units", "quantity", "units allotted"),
        "price" to listOf("nav", "price"),
        "tradeDate" to listOf("date", "transaction date", "trade date"),
        "externalId" to listOf("order id", "transaction id", "reference", "reference id"),
        "status" to listOf("status"),
        "amc" to listOf("amc", "fund house"),
    )

    override val knownHeaders: Set<String> = aliases.values.flatten().toSet()

    override fun headerConfidence(headers: List<String>): Double =
        signatureConfidence(headers, listOf("scheme name", "folio number", "transaction type", "amount", "units", "nav")) * 0.9

    override fun parse(data: TabularData): ParseResult {
        var skipped = 0
        val warnings = data.warnings.toMutableList()
        val transactions = mutableListOf<ParsedTransaction>()
        for (row in data.rows) {
            val r = RowReader(data.headers, row, aliases)
            if (isNonExecuted(r.get("status"))) {
                skipped++
                warnings += "Line ${row.lineNumber}: skipped non-executed transaction (status: ${r.get("status")})"
                continue
            }
            val quantitySigned = parseDecimal(r.get("quantity"))
            val quantity = quantitySigned?.abs()
            val price = parseDecimal(r.get("price"))?.abs()
            val amountSigned = parseDecimal(r.get("amount"))
            val (type, signWarnings) = applySignConvention(
                mfType(mapTxType(r.get("type"))), r.get("type"), quantitySigned, amountSigned,
            )
            transactions += finishRow(
                ParsedTransaction(
                    source = source,
                    sourceRow = row.lineNumber,
                    externalId = r.get("externalId"),
                    instrument = InstrumentRef(
                        isin = r.get("isin")?.uppercase(),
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
                    warnings = signWarnings,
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
        "type" to listOf("trade type", "transaction type", "buy/sell", "type", "side"),
        "quantity" to listOf("quantity", "qty", "traded quantity"),
        "price" to listOf("price", "trade price", "average price", "avg price"),
        "amount" to listOf("amount", "value", "trade value", "net amount"),
        "tradeDate" to listOf("trade date", "date", "order date", "execution date"),
        "tradeId" to listOf("trade id", "tradeid"),
        "orderId" to listOf("order id", "orderid"),
        "exchange" to listOf("exchange"),
        "segment" to listOf("segment", "product"),
        "status" to listOf("status", "order status"),
        "charges" to listOf("charges", "brokerage"),
    )

    override val knownHeaders: Set<String> = aliases.values.flatten().toSet()

    override fun headerConfidence(headers: List<String>): Double =
        signatureConfidence(headers, listOf("symbol", "isin", "trade date", "trade type", "quantity", "price", "trade id", "exchange")) * 0.95

    override fun parse(data: TabularData): ParseResult {
        var skipped = 0
        val warnings = data.warnings.toMutableList()
        val transactions = mutableListOf<ParsedTransaction>()
        for (row in data.rows) {
            val r = RowReader(data.headers, row, aliases)
            if (isNonExecuted(r.get("status"))) {
                skipped++
                warnings += "Line ${row.lineNumber}: skipped non-executed order (status: ${r.get("status")})"
                continue
            }
            val quantitySigned = parseDecimal(r.get("quantity"))
            val quantity = quantitySigned?.abs()
            val price = parseDecimal(r.get("price"))?.abs()
            val amountSigned = parseDecimal(r.get("amount"))
            val (type, signWarnings) = applySignConvention(
                mapTxType(r.get("type")), r.get("type"), quantitySigned, amountSigned,
            )
            transactions += finishRow(
                ParsedTransaction(
                    source = source,
                    sourceRow = row.lineNumber,
                    externalId = r.get("tradeId") ?: r.get("orderId"),
                    instrument = InstrumentRef(
                        isin = r.get("isin")?.uppercase(),
                        symbol = r.get("symbol"),
                        name = r.get("name"),
                    ),
                    type = type,
                    rawType = r.get("type"),
                    tradeDate = parseDate(r.get("tradeDate")),
                    quantity = quantity,
                    price = price,
                    amount = parseMagnitude(r.get("amount")) ?: derivedAmount(quantity, price),
                    charges = parseMagnitude(r.get("charges")),
                    currency = "INR",
                    warnings = signWarnings,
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
        "tradeDate" to listOf("date", "trade date", "trade_date", "transaction date"),
        "settlementDate" to listOf("settlement date", "settlement_date", "settlement"),
        "type" to listOf("type", "transaction type", "trade type", "action"),
        "symbol" to listOf("symbol", "ticker", "trading symbol"),
        "isin" to listOf("isin"),
        "name" to listOf("name", "instrument", "scheme name", "security name", "description"),
        "quantity" to listOf("quantity", "qty", "units", "shares"),
        "price" to listOf("price", "nav", "rate", "unit price"),
        "amount" to listOf("amount", "value", "total", "consideration"),
        "charges" to listOf("charges", "fees", "brokerage", "taxes"),
        "currency" to listOf("currency", "ccy"),
        "folio" to listOf("folio", "folio number", "folio no"),
        "account" to listOf("account", "account number", "demat account", "client id"),
        "externalId" to listOf("external id", "external_id", "reference", "reference id", "trade id", "order id"),
        "notes" to listOf("notes", "note", "remarks"),
        "pan" to listOf("pan"),
    )

    override val knownHeaders: Set<String> = aliases.values.flatten().toSet()

    override fun headerConfidence(headers: List<String>): Double =
        signatureConfidence(headers, listOf("date", "type", "symbol", "isin", "quantity", "price", "amount")) * 0.6

    override fun parse(data: TabularData): ParseResult {
        var panMasked: String? = null
        val pansSeen = linkedSetOf<String>()
        val transactions = data.rows.map { row ->
            val r = RowReader(data.headers, row, aliases)
            val rowPan = maskPan(r.get("pan"))
            if (panMasked == null) panMasked = rowPan
            rowPan?.let { pansSeen += it }
            val quantitySigned = parseDecimal(r.get("quantity"))
            val quantity = quantitySigned?.abs()
            val price = parseDecimal(r.get("price"))?.abs()
            val amountSigned = parseDecimal(r.get("amount"))
            val (type, signWarnings) = applySignConvention(
                mapTxType(r.get("type")), r.get("type"), quantitySigned, amountSigned,
            )
            finishRow(
                ParsedTransaction(
                    source = source,
                    sourceRow = row.lineNumber,
                    externalId = r.get("externalId"),
                    instrument = InstrumentRef(
                        isin = r.get("isin")?.uppercase(),
                        symbol = r.get("symbol"),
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
                    charges = parseMagnitude(r.get("charges")),
                    currency = r.get("currency")?.uppercase(),
                    accountMasked = maskAccountRef(r.get("account")),
                    panMasked = rowPan,
                    warnings = signWarnings,
                    notes = r.get("notes")?.let(::maskPansInText),
                    rawFields = rawFieldMap(data.headers, row),
                ),
            )
        }
        return ParseResult(
            source = source,
            transactions = transactions,
            panMasked = panMasked,
            warnings = data.warnings + if (pansSeen.size > 1) {
                listOf(
                    "File contains ${pansSeen.size} PANs (${pansSeen.joinToString()}); " +
                        "each row keeps its own masked PAN - verify holder attribution in review",
                )
            } else {
                emptyList()
            },
        )
    }
}
