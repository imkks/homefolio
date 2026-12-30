package com.homefolio.ingest

import java.math.BigDecimal
import java.time.LocalDate

/**
 * `statement-v1` JSON and Chavanni universal CSV, ported from
 * Chavanni `parsers/standard_statement.py`, `parsers/chavanni_csv.py`
 * and the shared `statement_schema.py` validation.
 *
 * Strict where Chavanni is strict: unknown top-level/event keys,
 * non-string decimals in JSON, bad PAN/date/decimal shapes are
 * errors naming `events[i].field`. Kinds Homefolio cannot model
 * yet (epf/ppf/nps/fixed_deposit/custom) are skipped and counted
 * with a warning instead of being imported as the wrong asset —
 * the rest of the file still imports.
 */

class StatementValidationException(message: String) :
    Exception(maskPansInText(message))

private val ALLOWED_KINDS = setOf(
    "equity", "etf", "mutual_fund", "sgb", "epf", "ppf", "custom",
    "nps", "fixed_deposit",
)
private val SUPPORTED_KINDS = setOf("equity", "etf", "mutual_fund", "sgb")
private val ALLOWED_EVENT_TYPES = setOf(
    "OPENING_LOT", "BUY", "SELL", "DIVIDEND", "DIVIDEND_REINVEST",
    "SWITCH_IN", "SWITCH_IN_MERGER", "SWITCH_OUT", "SWITCH_OUT_MERGER",
    "SEGREGATION", "REDEMPTION", "SGB_ISSUE", "CONTRIBUTION",
    "WITHDRAWAL", "INTEREST", "VALUATION", "TRANSFER_IN",
    "TRANSFER_OUT", "RSU_VEST",
)
private val EVENT_KEYS = setOf(
    "account", "pan", "institution", "kind", "isin", "amfi_code",
    "ticker", "exchange", "name", "fd_reference", "annual_rate_pct",
    "opening_date", "maturity_date", "principal",
    "projected_maturity_value", "event_type", "trade_date",
    "quantity", "price", "amount", "fees", "employee_amount",
    "employer_amount", "voluntary_amount", "taxable_corpus", "pran",
    "nps_tier", "tier", "scheme_code", "pension_fund_manager",
    "asset_class", "nps_charge", "nps_scheme_change", "change_id",
    "nps_change_id", "original_acq_date", "cost_known",
    "acquired_known", "currency", "foreign_tax_withheld",
    "dividend_tax_date", "dividend_tax_country", "rsu_vest_key",
    "linked_vest_key", "vested_shares", "withheld_shares",
    "salary_tax_withheld", "employer_tax_inr_per_share",
    "grant_number", "vest_date", "vest_period", "change_amount",
)
private val SNAPSHOT_KEYS = setOf(
    "account", "pan", "institution", "kind", "isin", "amfi_code",
    "ticker", "exchange", "name", "fd_reference", "pran", "nps_tier",
    "tier", "scheme_code", "pension_fund_manager", "asset_class",
    "as_of", "currency", "reported_units", "reported_value",
)
private val DECIMAL_FIELDS = setOf(
    "quantity", "price", "amount", "fees", "employee_amount",
    "employer_amount", "voluntary_amount", "taxable_corpus",
    "annual_rate_pct", "principal", "projected_maturity_value",
    "reported_units", "reported_value", "foreign_tax_withheld",
    "vested_shares", "withheld_shares", "salary_tax_withheld",
    "employer_tax_inr_per_share", "change_amount",
)
private val BOOLEAN_FIELDS = setOf(
    "nps_charge", "nps_scheme_change", "cost_known", "acquired_known",
)
private val DECIMAL_RE = Regex("""^[+-]?\d+(?:\.\d+)?$""")
private val PAN_RE = Regex("""^[A-Z]{5}\d{4}[A-Z]$""")
private val ISIN_RE = Regex("""^[A-Z]{2}[A-Z0-9]{9}[0-9]$""")
private const val MAX_FIELD_CHARS = 300
private const val MAX_TITLE_CHARS = 2_000
private const val MAX_STATEMENT_BYTES = 25 * 1024 * 1024
private const val MAX_STATEMENT_ROWS = 200_000
// ledger/mutations.py:522-523 via check_event_decimal_bounds: a
// crafted 1E+999999 or a 10,000-digit decimal string must be
// refused here, not expanded downstream.
private const val MAX_INTEGER_DIGITS = 15
private const val MAX_DECIMAL_PLACES = 8
private const val MIN_YEAR = 1900
private const val MAX_YEAR = 2100

object StatementV1Parser {

    fun looksLikeStatementV1(bytes: ByteArray): Boolean {
        val head = bytes.copyOfRange(0, minOf(bytes.size, 4096))
            .toString(Charsets.UTF_8).removePrefix("\uFEFF").trimStart()
        return head.startsWith("{") && "\"statement-v1\"" in head
    }

    fun parse(bytes: ByteArray): ParseResult {
        if (bytes.size > MAX_STATEMENT_BYTES) {
            throw StatementValidationException(
                "Statement JSON is too large (${bytes.size} bytes, " +
                    "limit $MAX_STATEMENT_BYTES).",
            )
        }
        // Strict UTF-8: String(bytes, UTF_8) silently replaces
        // malformed bytes, which could mangle a name or number.
        val text = try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                .decode(java.nio.ByteBuffer.wrap(bytes)).toString()
        } catch (e: java.nio.charset.CharacterCodingException) {
            throw StatementValidationException(
                "Statement JSON is not valid UTF-8 text.",
            )
        }
        val decoded = MiniJson.parse(text.removePrefix("\uFEFF"))
        val payload = decoded as? Map<*, *>
            ?: throw StatementValidationException(
                "Statement payload must be a JSON object.",
            )
        @Suppress("UNCHECKED_CAST")
        val root = payload as Map<String, Any?>
        val unknownTop = root.keys - setOf(
            "format", "events", "snapshots", "transcribed_by_agent",
            "title", "notes",
        )
        if (unknownTop.isNotEmpty()) {
            throw StatementValidationException(
                "Unknown top-level field(s): ${unknownTop.sorted().joinToString()}.",
            )
        }
        if (root["format"] != "statement-v1") {
            throw StatementValidationException(
                "Unsupported statement format '${root["format"]}'; " +
                    "expected 'statement-v1'.",
            )
        }
        val events = root["events"] as? List<*>
            ?: throw StatementValidationException("events must be a JSON array.")
        val snapshots = (root["snapshots"] ?: emptyList<Any>()) as? List<*>
            ?: throw StatementValidationException("snapshots must be a JSON array.")
        val transcribed = root["transcribed_by_agent"]
        if (transcribed != null && transcribed !is Boolean) {
            throw StatementValidationException(
                "transcribed_by_agent must be a boolean.",
            )
        }
        for (field in listOf("title", "notes")) {
            val value = root[field] ?: continue
            if (value !is String) {
                throw StatementValidationException("$field must be a string.")
            }
            if (value.length > MAX_TITLE_CHARS) {
                throw StatementValidationException(
                    "$field has more than $MAX_TITLE_CHARS characters.",
                )
            }
        }
        if (events.size + snapshots.size > MAX_STATEMENT_ROWS) {
            throw StatementValidationException(
                "Statement has ${events.size + snapshots.size} rows, " +
                    "limit $MAX_STATEMENT_ROWS.",
            )
        }
        val eventRows = events.mapIndexed { idx, raw ->
            normalizeRow(raw, "events[$idx]", EVENT_KEYS, strict = true)
        }
        val snapshotRows = snapshots.mapIndexed { idx, raw ->
            normalizeRow(raw, "snapshots[$idx]", SNAPSHOT_KEYS, strict = true)
        }
        return build(
            eventRows, snapshotRows,
            source = SourceKind.STATEMENT_V1,
            strictDecimals = true,
            extraWarnings = if (transcribed == true) {
                listOf(
                    "This statement was transcribed by an agent; " +
                        "spot-check rows against the original in review",
                )
            } else {
                emptyList()
            },
        )
    }

    private fun normalizeRow(
        raw: Any?,
        prefix: String,
        allowedKeys: Set<String>,
        strict: Boolean,
    ): Map<String, String> {
        val row = raw as? Map<*, *>
            ?: throw StatementValidationException("$prefix: Expected a JSON object.")
        val unknown = row.keys.map { it.toString() }.filter { it !in allowedKeys }
        if (unknown.isNotEmpty()) {
            throw StatementValidationException(
                "$prefix.${unknown.sorted().first()}: Unknown field(s): " +
                    unknown.sorted().joinToString(),
            )
        }
        val out = mutableMapOf<String, String>()
        for ((key, value) in row) {
            val name = key.toString()
            if (value == null) continue
            out[name] = when {
                name in BOOLEAN_FIELDS -> when {
                    value is Boolean -> value.toString()
                    value is String && !strict -> value.trim()
                    else -> throw StatementValidationException(
                        "$prefix.$name: $name must be a boolean (true or false).",
                    )
                }
                name in DECIMAL_FIELDS && strict && value !is String ->
                    throw StatementValidationException(
                        "$prefix.$name: $name must be a decimal string " +
                            "(e.g. '100.50'), not a JSON number.",
                    )
                value is String -> value.trim()
                strict -> throw StatementValidationException(
                    "$prefix.$name: $name must be a string.",
                )
                else -> value.toString().trim()
            }
        }
        for ((field, value) in out) {
            if (value.length > MAX_FIELD_CHARS) {
                throw StatementValidationException(
                    "$prefix.$field: $field has more than " +
                        "$MAX_FIELD_CHARS characters.",
                )
            }
        }
        return out
    }

    /** ISO 6166 check digit (Luhn over letters as 10-35). */
    private fun isinCheckDigitOk(code: String): Boolean {
        val digits = buildString {
            for (ch in code) append(Character.digit(ch, 36).toString())
        }
        var total = 0
        for ((pos, ch) in digits.reversed().withIndex()) {
            val n = (ch - '0') * if (pos % 2 == 0) 1 else 2
            total += n / 10 + n % 10
        }
        return total % 10 == 0
    }

    internal fun build(
        eventRows: List<Map<String, String>>,
        snapshotRows: List<Map<String, String>>,
        source: SourceKind,
        strictDecimals: Boolean,
        rowNumbers: List<Int>? = null,
        extraWarnings: List<String> = emptyList(),
    ): ParseResult {
        if (eventRows.size + snapshotRows.size > MAX_STATEMENT_ROWS) {
            throw StatementValidationException(
                "Statement has ${eventRows.size + snapshotRows.size} rows, " +
                    "limit $MAX_STATEMENT_ROWS.",
            )
        }
        val warnings = extraWarnings.toMutableList()
        var skipped = 0
        // PAN inference per account group: one PAN fills blank rows;
        // several PANs make blank rows ambiguous (warned, unattributed).
        fun groupKey(row: Map<String, String>): String =
            "${row["kind"]?.lowercase() ?: "equity"}|" +
                "${row["institution"]?.lowercase().orEmpty()}|" +
                (row["account"] ?: row["pran"] ?: "").uppercase()
        val groupPans = (eventRows + snapshotRows).groupBy(::groupKey)
            .mapValues { (_, rows) ->
                rows.mapNotNull {
                    it["pan"]?.uppercase()?.takeIf { pan -> PAN_RE.matches(pan) }
                }.toSet()
            }

        fun panFor(row: Map<String, String>, label: String): String? {
            val pan = row["pan"]?.uppercase()?.ifEmpty { null }
            if (pan != null) {
                if (!PAN_RE.matches(pan)) {
                    throw StatementValidationException(
                        "$label.pan: invalid PAN format.",
                    )
                }
                return maskPan(pan)
            }
            val pans = groupPans[groupKey(row)].orEmpty()
            return when {
                pans.size == 1 -> maskPan(pans.single())
                pans.size > 1 -> {
                    warnings += "$label: account has rows for more than " +
                        "one PAN; add the PAN to this row - left " +
                        "unattributed in review"
                    null
                }
                else -> null
            }
        }

        fun decimal(
            row: Map<String, String>,
            field: String,
            label: String,
        ): BigDecimal? {
            val raw = row[field]?.trim()?.ifEmpty { null } ?: return null
            if (strictDecimals && !DECIMAL_RE.matches(raw)) {
                throw StatementValidationException(
                    "$label.$field: '$raw' is not a decimal string.",
                )
            }
            val value = parseDecimal(raw) ?: throw StatementValidationException(
                "$label.$field: '$raw' is not a number we can read.",
            )
            // Bounds before any absolutising/expansion downstream:
            // integer digits and decimal places, as in Chavanni's
            // check_event_decimal_bounds call sites. The integer
            // bound is on the printed digits (parse_event_decimal,
            // ledger/mutations.py:702-706 len(int_part)): leading
            // zeros count, so "0000000000000001" and a 16-zero
            // printed zero are refused even though the value fits.
            val printedIntDigits = raw
                .replace(Regex("""(?i)(?:₹|rs\.?|inr)"""), "")
                .substringBefore('e').substringBefore('E')
                .substringBefore('.')
                .count { it.isDigit() }
            val integerDigits = if (value.signum() == 0) {
                1
            } else {
                value.precision() - value.scale()
            }
            if (printedIntDigits > MAX_INTEGER_DIGITS ||
                integerDigits > MAX_INTEGER_DIGITS ||
                value.scale() > MAX_DECIMAL_PLACES
            ) {
                throw StatementValidationException(
                    "$label.$field: '$raw' is out of range (at most " +
                        "$MAX_INTEGER_DIGITS integer digits and " +
                        "$MAX_DECIMAL_PLACES decimal places).",
                )
            }
            return value
        }

        fun identity(
            row: Map<String, String>,
            label: String,
        ): Triple<String, InstrumentRef, String?> {
            val kind = row["kind"]?.lowercase()?.ifEmpty { null } ?: "equity"
            if (kind !in ALLOWED_KINDS) {
                throw StatementValidationException(
                    "$label.kind: unsupported asset kind '$kind'.",
                )
            }
            val isin = row["isin"]?.uppercase()?.ifEmpty { null }
            if (isin != null && (!ISIN_RE.matches(isin) || !isinCheckDigitOk(isin))) {
                throw StatementValidationException(
                    "$label.isin: '$isin' isn't a valid ISIN.",
                )
            }
            val ticker = row["ticker"]?.uppercase()?.ifEmpty { null }
            val name = row["name"]?.ifEmpty { null } ?: ticker ?: isin
                ?: row["scheme_code"]?.uppercase()?.ifEmpty { null }
                ?: throw StatementValidationException(
                    "$label.name: missing instrument name, ticker, and isin.",
                )
            val account = row["account"]?.ifEmpty { null }
                ?: row["pran"]?.ifEmpty { null }
            return Triple(
                kind,
                InstrumentRef(
                    isin = isin,
                    symbol = ticker,
                    name = name,
                    folioMasked = if (kind == "mutual_fund") {
                        maskAccountRef(account)
                    } else {
                        null
                    },
                ),
                account,
            )
        }

        fun checkDateBounds(date: LocalDate, label: String, field: String) {
            if (date.year !in MIN_YEAR..MAX_YEAR) {
                throw StatementValidationException(
                    "$label.$field: year ${date.year} is out of range " +
                        "($MIN_YEAR-$MAX_YEAR).",
                )
            }
        }

        fun validateRowBounds(row: Map<String, String>, label: String) {
            // Every decimal/boolean/date field present is validated
            // even on rows whose kind is not modelled yet: skipping
            // a kind must not skip its malformed values.
            for (field in DECIMAL_FIELDS) {
                if (!row[field].isNullOrBlank()) decimal(row, field, label)
            }
            for (field in BOOLEAN_FIELDS) {
                val value = row[field]?.trim()?.ifEmpty { null } ?: continue
                if (value.lowercase() !in setOf("true", "false")) {
                    throw StatementValidationException(
                        "$label.$field: $field must be a boolean (true or false).",
                    )
                }
            }
            val currency = row["currency"]?.trim()?.uppercase()
                ?.ifEmpty { null }
            // statement_schema.py allows INR/USD only: any other
            // currency is malformed on every row, modelled or not.
            // USD itself is refused only on a kind Homefolio would
            // import (no FX ledger yet, so dollars must not import
            // as rupees); on an unmodelled kind the row is skipped
            // and counted like any other unmodelled row, not a
            // whole-file refusal.
            val rowKind = row["kind"]?.lowercase()?.ifEmpty { null }
                ?: "equity"
            if (currency != null && currency != "INR" &&
                (currency != "USD" || rowKind in SUPPORTED_KINDS)
            ) {
                throw StatementValidationException(
                    "$label.currency: currency '$currency' is not " +
                        "modelled yet; only INR rows can be imported.",
                )
            }
            for (field in listOf(
                "opening_date", "maturity_date", "original_acq_date",
                "dividend_tax_date", "vest_date",
            )) {
                val value = row[field]?.trim()?.ifEmpty { null } ?: continue
                val date = runCatching { LocalDate.parse(value) }.getOrNull()
                    ?: throw StatementValidationException(
                        "$label.$field: dates must look like 2024-06-15 " +
                            "(year-month-day), not '$value'.",
                    )
                checkDateBounds(date, label, field)
            }
            val pan = row["pan"]?.uppercase()?.ifEmpty { null }
            if (pan != null && !PAN_RE.matches(pan)) {
                throw StatementValidationException("$label.pan: invalid PAN format.")
            }
            for ((field, value) in row) {
                if (field in EVENT_KEYS || field in SNAPSHOT_KEYS) {
                    if (value.length > MAX_FIELD_CHARS) {
                    throw StatementValidationException(
                        "$label.$field: $field has more than " +
                                "$MAX_FIELD_CHARS characters.",
                        )
                    }
                }
            }
        }

        val transactions = mutableListOf<ParsedTransaction>()
        val holdings = mutableListOf<ParsedHolding>()
        var panMasked: String? = null
        eventRows.forEachIndexed { idx, row ->
            if (row.values.all { it.isBlank() }) return@forEachIndexed
            val label = if (source == SourceKind.CHAVANNI_CSV) {
                "Chavanni CSV line ${rowNumbers?.getOrNull(idx) ?: idx + 2}"
            } else {
                "events[$idx]"
            }
            validateRowBounds(row, label)
            val (kind, instrument, account) = identity(row, label)
            // Missing/blank event_type is a BUY in Chavanni
            // (statement_schema.py:630), not a refusal.
            val eventType = row["event_type"]?.uppercase()?.ifEmpty { null }
                ?: "BUY"
            if (eventType !in ALLOWED_EVENT_TYPES) {
                throw StatementValidationException(
                    "$label.event_type: unsupported event type '$eventType'.",
                )
            }
            // Field-misuse gates (statement_schema.py:642-652,
            // 574-575, 842): FD summary terms belong only on a
            // fixed-deposit VALUATION, fd_reference only on fixed
            // deposits, NPS columns only on kind 'nps'. Silently
            // ignoring them imports a row the author meant as
            // something else. Applies even to unmodelled kinds.
            val fdSummary = eventType == "VALUATION" &&
                kind == "fixed_deposit"
            if (!fdSummary) {
                val fdFields = listOf(
                    "annual_rate_pct", "opening_date", "maturity_date",
                    "principal", "projected_maturity_value",
                ).filter { !row[it].isNullOrBlank() }
                if (fdFields.isNotEmpty()) {
                    throw StatementValidationException(
                        "$label.${fdFields.first()}: Use " +
                            "${fdFields.joinToString()} only on " +
                            "fixed-deposit VALUATION rows. Clear these " +
                            "fields or upload the balance as an FD snapshot.",
                    )
                }
            }
            if (!row["fd_reference"].isNullOrBlank() &&
                kind != "fixed_deposit"
            ) {
                throw StatementValidationException(
                    "$label.fd_reference: fd_reference applies only " +
                        "to fixed deposits.",
                )
            }
            if (kind != "nps" && (
                    !row["voluntary_amount"].isNullOrBlank() ||
                        row["nps_charge"]?.lowercase() in
                        setOf("true", "1", "yes") ||
                        row["nps_scheme_change"]?.lowercase() in
                        setOf("true", "1", "yes")
                    )
            ) {
                throw StatementValidationException(
                    "$label: NPS columns apply only to kind 'nps'.",
                )
            }
            // VALUATION is only for EPF/PPF/FD/custom
            // (statement_schema.py:668-672); an equity/MF balance
            // belongs in snapshots[], not as a dated event.
            if (eventType == "VALUATION" && kind in SUPPORTED_KINDS) {
                throw StatementValidationException(
                    "$label.event_type: VALUATION is only for EPF, " +
                        "PPF, fixed deposits and custom assets; put " +
                        "this balance in snapshots instead.",
                )
            }
            val tradeDateRaw = row["trade_date"]?.ifEmpty { null }
                ?: throw StatementValidationException(
                    "$label.trade_date: missing trade_date.",
                )
            val tradeDate = runCatching { LocalDate.parse(tradeDateRaw) }
                .getOrNull() ?: throw StatementValidationException(
                "$label.trade_date: dates must look like 2024-06-15 " +
                    "(year-month-day), not '$tradeDateRaw'.",
            )
            checkDateBounds(tradeDate, label, "trade_date")
            if (kind !in SUPPORTED_KINDS) {
                skipped++
                warnings += "$label: kind '$kind' is not modelled yet; " +
                    "row left out - add it manually"
                return@forEachIndexed
            }
            val rowPan = panFor(row, label)
            if (panMasked == null) panMasked = rowPan
            val quantity = decimal(row, "quantity", label)?.abs()
            val price = decimal(row, "price", label)
            // Blank amount is quantity x price to the paise,
            // half-even (statement_schema.py:720-745 Decimal
            // quantize). Cash rows (dividend/interest) carry no
            // units to multiply, so they keep a null amount.
            val statedAmount = decimal(row, "amount", label)?.abs()
            val amount = statedAmount
                ?: if (quantity != null && price != null &&
                    eventType !in setOf("DIVIDEND", "INTEREST")
                ) {
                    // statement_schema.py:807 bounds the derived
                    // amount (check_event_decimal_bounds): two
                    // in-bound inputs can multiply past 15 integer
                    // digits, and this layer refuses, not nulls.
                    val derived = quantity.multiply(price).abs()
                        .setScale(2, java.math.RoundingMode.HALF_EVEN)
                    if (derivedDecimalOutOfRange(derived)) {
                        throw StatementValidationException(
                            "$label.amount: derived amount " +
                                "(quantity x price) is out of range " +
                                "(at most $MAX_INTEGER_DIGITS integer " +
                                "digits and $MAX_DECIMAL_PLACES " +
                                "decimal places).",
                        )
                    }
                    derived
                } else {
                    null
                }
            val fees = decimal(row, "fees", label)?.abs()
            val isMf = kind == "mutual_fund"
            val rowWarnings = mutableListOf<String>()
            if (row["cost_known"]?.lowercase() == "false") {
                rowWarnings += "Acquisition cost is marked unknown; " +
                    "verify cost basis in review"
            }
            val type = when (eventType) {
                "BUY", "SGB_ISSUE" -> TxType.BUY
                "SELL" -> TxType.SELL
                "OPENING_LOT" -> {
                    rowWarnings += "Opening lot from statement"
                    if (isMf) TxType.PURCHASE else TxType.BUY
                }
                "DIVIDEND" -> TxType.DIVIDEND
                "DIVIDEND_REINVEST" -> TxType.DIVIDEND_REINVEST
                "SWITCH_IN" -> TxType.SWITCH_IN
                "SWITCH_OUT" -> TxType.SWITCH_OUT
                "SWITCH_IN_MERGER", "RSU_VEST" -> TxType.TRANSFER_IN
                "SWITCH_OUT_MERGER" -> TxType.TRANSFER_OUT
                "SEGREGATION" -> TxType.CORPORATE_ACTION
                "REDEMPTION" -> TxType.REDEMPTION
                "INTEREST" -> TxType.INTEREST
                "TRANSFER_IN" -> TxType.TRANSFER_IN
                "TRANSFER_OUT" -> TxType.TRANSFER_OUT
                "VALUATION" -> null
                else -> null // CONTRIBUTION / WITHDRAWAL
            }
            if (type == null) {
                skipped++
                warnings += "$label: event type '$eventType' for kind " +
                    "'$kind' is not modelled yet; row left out"
                return@forEachIndexed
            }
            transactions += finishRow(
                ParsedTransaction(
                    source = source,
                    sourceRow = rowNumbers?.getOrNull(idx),
                    instrument = instrument,
                    type = type,
                    rawType = eventType,
                    tradeDate = tradeDate,
                    quantity = quantity,
                    price = price,
                    amount = amount,
                    charges = fees,
                    currency = "INR",
                    accountMasked = maskAccountRef(account),
                    panMasked = rowPan,
                    warnings = rowWarnings,
                    rawFields = buildMap {
                        put("kind", kind)
                        row["institution"]?.takeIf { it.isNotBlank() }
                            ?.let { put("institution", it) }
                        row["original_acq_date"]?.takeIf { it.isNotBlank() }
                            ?.let { put("original_acq_date", it) }
                        row["amfi_code"]?.takeIf { it.isNotBlank() }
                            ?.let { put("amfi_code", it) }
                    },
                ),
            )
        }
        snapshotRows.forEachIndexed { idx, row ->
            val label = "snapshots[$idx]"
            validateRowBounds(row, label)
            val (kind, instrument, account) = identity(row, label)
            if (kind !in SUPPORTED_KINDS) {
                skipped++
                warnings += "$label: kind '$kind' is not modelled yet; " +
                    "snapshot left out"
                return@forEachIndexed
            }
            val asOf = row["as_of"]?.let {
                runCatching { LocalDate.parse(it) }.getOrNull()
            } ?: throw StatementValidationException(
                "$label.as_of: missing or invalid as_of date " +
                    "(YYYY-MM-DD).",
            )
            checkDateBounds(asOf, label, "as_of")
            // parse_event_date (ledger/mutations.py:728-733, used
            // for snapshots at statement_schema.py:1079) refuses a
            // date after today in IST: a future-dated snapshot is
            // not a holding yet and must not import as one.
            val todayIst = LocalDate.now(
                java.time.ZoneId.of("Asia/Kolkata"),
            )
            if (asOf.isAfter(todayIst)) {
                throw StatementValidationException(
                    "$label.as_of: as_of $asOf is after today " +
                        "($todayIst); a future-dated snapshot " +
                        "cannot be imported.",
                )
            }
            val units = decimal(row, "reported_units", label)
                ?: throw StatementValidationException(
                    "$label.reported_units: missing reported_units.",
                )
            // Negative snapshot figures are refused, never
            // absolutised (statement_schema.py:944,953).
            if (units.signum() < 0) {
                throw StatementValidationException(
                    "$label.reported_units: reported_units cannot be negative.",
                )
            }
            val reportedValue = decimal(row, "reported_value", label)
            if (reportedValue != null && reportedValue.signum() < 0) {
                throw StatementValidationException(
                    "$label.reported_value: reported_value cannot be negative.",
                )
            }
            val rowPan = panFor(row, label)
            if (panMasked == null) panMasked = rowPan
            holdings += ParsedHolding(
                source = source,
                instrument = instrument,
                quantity = units,
                currentValue = reportedValue,
                asOfDate = asOf,
                accountMasked = maskAccountRef(account),
                panMasked = rowPan,
                rawFields = mapOf("kind" to kind),
            )
        }
        if (transactions.isEmpty() && holdings.isEmpty()) {
            warnings += "Statement contained no transaction rows or snapshots."
        }
        return ParseResult(
            source = source,
            transactions = transactions,
            holdings = holdings,
            panMasked = panMasked,
            warnings = warnings,
            skippedRows = skipped,
        )
    }
}

/**
 * Chavanni universal CSV (account,pan,kind,isin,ticker,name,
 * event_type,trade_date,quantity,price,amount,fees,...). Detected
 * by its trade_date + event_type headings, never by filename.
 */
object ChavanniCsvParser {
    private val DECIMAL_COMMA_RE = Regex("""^-?\d+,(?:\d{1,2}|\d{4,})$""")
    private val SHORTENED_NUMBER_RE = Regex("""^\d(?:\.\d+)?E\+\d+$""", RegexOption.IGNORE_CASE)

    fun looksLikeChavanniCsv(headers: List<String>): Boolean {
        val normalized = headers.map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }.toSet()
        if ("trade_date" !in normalized ||
            normalized.none { it in setOf("name", "ticker", "isin") }
        ) {
            return false
        }
        if ("event_type" in normalized) return true
        // event_type may be omitted entirely (rows default to BUY,
        // statement_schema.py:630); recognise that shape only when
        // every heading is a universal-CSV column, so a broker file
        // that merely has a trade_date column is not captured.
        return normalized.all { it in EVENT_KEYS }
    }

    fun parse(data: TabularData): ParseResult {
        val headers = data.headers.map { it.trim().lowercase() }
        if ("format_version" in headers) {
            throw StatementValidationException(
                "That is an exported ledger CSV, not a Chavanni CSV " +
                    "statement; import the original statement instead.",
            )
        }
        val rows = mutableListOf<Map<String, String>>()
        val rowNumbers = mutableListOf<Int>()
        for (row in data.rows) {
            if (row.fields.all { it.isBlank() }) continue
            val map = headers.indices.associate { i ->
                headers[i] to (row.fields.getOrNull(i)?.trim() ?: "")
            }.filterKeys { it.isNotEmpty() }
            checkSpreadsheetChanges(map, row.lineNumber)
            rows += map
            rowNumbers += row.lineNumber
        }
        return StatementV1Parser.build(
            rows, emptyList(),
            source = SourceKind.CHAVANNI_CSV,
            strictDecimals = false,
            rowNumbers = rowNumbers,
            extraWarnings = data.warnings,
        )
    }

    /** Refuse values a spreadsheet changed on its own, and say how. */
    private fun checkSpreadsheetChanges(row: Map<String, String>, line: Int) {
        for (field in listOf("trade_date", "original_acq_date")) {
            val value = row[field]?.ifEmpty { null } ?: continue
            if (runCatching { LocalDate.parse(value) }.isFailure) {
                throw StatementValidationException(
                    "Chavanni CSV line $line: $field is \"$value\", but " +
                        "dates must look like 2024-06-15 (year-month-day). " +
                        "Spreadsheets change dates when they open a CSV: " +
                        "format the column as Text, correct the dates " +
                        "and save again.",
                )
            }
        }
        for (field in DECIMAL_FIELDS) {
            val value = row[field]?.ifEmpty { null } ?: continue
            if (DECIMAL_COMMA_RE.matches(value)) {
                throw StatementValidationException(
                    "Chavanni CSV line $line: $field is \"$value\". " +
                        "Use a dot for decimals: ${value.replace(',', '.')}",
                )
            }
        }
        for (field in listOf("account", "pran", "fd_reference")) {
            val value = row[field]?.ifEmpty { null } ?: continue
            if (SHORTENED_NUMBER_RE.matches(value)) {
                throw StatementValidationException(
                    "Chavanni CSV line $line: $field is \"$value\". A " +
                        "spreadsheet shortened the number. Format the " +
                        "column as Text, enter the full number and " +
                        "save again.",
                )
            }
        }
    }
}

/** Minimal strict JSON reader: no constants, depth/size capped. */
internal object MiniJson {
    fun parse(text: String): Any? {
        if (text.length > MAX_STATEMENT_BYTES) {
            throw StatementValidationException("Statement JSON is too large.")
        }
        val parser = Parser(text)
        val value = parser.value(0)
        parser.skipWs()
        if (!parser.atEnd()) {
            throw StatementValidationException(
                "Statement is not valid JSON: trailing content.",
            )
        }
        return value
    }

    private class Parser(private val text: String) {
        private var pos = 0
        private var nodes = 0
        fun atEnd(): Boolean = pos >= text.length
        fun skipWs() {
            while (pos < text.length && text[pos] in " \t\r\n") pos++
        }

        private fun fail(msg: String): Nothing =
            throw StatementValidationException("Statement is not valid JSON: $msg.")

        fun value(depth: Int): Any? {
            if (depth > 64) fail("nesting too deep")
            if (++nodes > 2_000_000) fail("too many values")
            skipWs()
            if (atEnd()) fail("unexpected end")
            return when (text[pos]) {
                '{' -> obj(depth)
                '[' -> arr(depth)
                '"' -> string()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                else -> number()
            }
        }

        private fun literal(word: String, result: Any?): Any? {
            if (!text.startsWith(word, pos)) fail("invalid literal")
            pos += word.length
            return result
        }

        private fun obj(depth: Int): Map<String, Any?> {
            pos++
            val out = linkedMapOf<String, Any?>()
            skipWs()
            if (!atEnd() && text[pos] == '}') {
                pos++
                return out
            }
            while (true) {
                skipWs()
                if (atEnd() || text[pos] != '"') fail("expected object key")
                val key = string()
                if (key in out) fail("duplicate key '$key'")
                skipWs()
                if (atEnd() || text[pos] != ':') fail("expected ':'")
                pos++
                out[key] = value(depth + 1)
                skipWs()
                if (atEnd()) fail("unterminated object")
                when (text[pos]) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return out
                    }
                    else -> fail("expected ',' or '}'")
                }
            }
        }

        private fun arr(depth: Int): List<Any?> {
            pos++
            val out = mutableListOf<Any?>()
            skipWs()
            if (!atEnd() && text[pos] == ']') {
                pos++
                return out
            }
            while (true) {
                out += value(depth + 1)
                skipWs()
                if (atEnd()) fail("unterminated array")
                when (text[pos]) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return out
                    }
                    else -> fail("expected ',' or ']'")
                }
            }
        }

        private fun string(): String {
            pos++
            val sb = StringBuilder()
            while (true) {
                if (atEnd()) fail("unterminated string")
                val ch = text[pos++]
                when (ch) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (atEnd()) fail("unterminated escape")
                        when (val esc = text[pos++]) {
                            '"', '\\', '/' -> sb.append(esc)
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > text.length) fail("bad \\u escape")
                                val hex = text.substring(pos, pos + 4)
                                // toIntOrNull(16) would accept a sign;
                                // JSON hex digits are 0-9a-fA-F only.
                                if (hex.any { it !in "0123456789abcdefABCDEF" }) {
                                    fail("bad \\u escape")
                                }
                                val code = hex.toInt(16)
                                pos += 4
                                when {
                                    code in 0xD800..0xDBFF -> {
                                        // High surrogate must pair.
                                        if (pos + 6 > text.length ||
                                            text[pos] != '\\' || text[pos + 1] != 'u'
                                        ) {
                                            fail("unpaired surrogate in \\u escape")
                                        }
                                        val lowHex = text.substring(pos + 2, pos + 6)
                                        if (lowHex.any {
                                                it !in "0123456789abcdefABCDEF"
                                            }
                                        ) {
                                            fail("bad \\u escape")
                                        }
                                        val low = lowHex.toInt(16)
                                        if (low !in 0xDC00..0xDFFF) {
                                            fail("unpaired surrogate in \\u escape")
                                        }
                                        sb.append(code.toChar())
                                        sb.append(low.toChar())
                                        pos += 6
                                    }
                                    code in 0xDC00..0xDFFF ->
                                        fail("unpaired surrogate in \\u escape")
                                    else -> sb.append(code.toChar())
                                }
                            }
                            else -> fail("invalid escape '\\$esc'")
                        }
                    }
                    else -> {
                        if (ch < ' ') fail("control character in string")
                        sb.append(ch)
                    }
                }
            }
        }

        private fun number(): Any {
            val start = pos
            if (!atEnd() && text[pos] == '-') pos++
            while (!atEnd() && text[pos] in "0123456789.eE+-") pos++
            val raw = text.substring(start, pos)
            // Strict JSON number grammar: 01, 1., 1e, +1, --1 and
            // 1.2.3 are not numbers, however lenient a reader is.
            if (!Regex("""^-?(0|[1-9]\d*)(\.\d+)?([eE][+-]?\d+)?$""")
                    .matches(raw)
            ) {
                fail("invalid number '$raw'")
            }
            // Kept as a marker type so decimal fields can refuse it.
            return JsonNumber(raw)
        }
    }

    data class JsonNumber(val raw: String)
}
