package com.homefolio.ingest

/**
 * Parser contracts.
 *
 * A tabular source (CSV or XLSX sheet) is normalised to [TabularData] so
 * broker parsers work identically for both. CAS PDFs go through extracted
 * text instead (see Cas.kt). Parsers never throw for a bad *row*: the row
 * becomes a low-confidence transaction or a warning, so review can show it.
 * They throw [CsvException]/[IllegalArgumentException] only when the file
 * is not the claimed format at all.
 */

data class TabularRow(
    val lineNumber: Int,
    val fields: List<String>,
    /** Section headers in force for this row, when a multi-section export
     *  repeats/reorders its columns mid-file; null = the file headers. */
    val headers: List<String>? = null,
    /** Repairs applied to this row (e.g. unquoted grouping re-joined);
     *  parsers surface these as row warnings so confidence is capped. */
    val repairWarnings: List<String> = emptyList(),
)

data class TabularData(
    val headers: List<String>,
    val rows: List<TabularRow>,
    val warnings: List<String> = emptyList(),
    /** Holder identity stated in preamble lines above the header
     *  ("Client ID: ...", "PAN: ..."), already masked. Rows inherit it
     *  when they carry no identity of their own. */
    val preamblePanMasked: String? = null,
    val preambleAccountMasked: String? = null,
    /**
     * Hash of the FULL preamble account reference, taken before
     * masking (Zerodha client id). The masked form collides
     * across accounts (ABC1234 vs XYZ1234); the hash does not.
     */
    val preambleAccountHash: String? = null,
) {
    companion object {
        fun fromCsv(document: CsvDocument): TabularData {
            val header = document.headerRow
                ?: return TabularData(emptyList(), emptyList(), document.warnings + "No header row found")
            // Some broker exports put title/account lines above the header.
            // If the first row maps to nothing recognisable, scan the next
            // few rows for a plausible header (handled by callers via
            // findHeaderRow); here we keep the simple, predictable rule.
            return TabularData(
                headers = header.fields.map { it.trim() }
                    .dropLastWhile { it.isEmpty() },
                rows = document.dataRows.map { TabularRow(it.lineNumber, it.fields) },
                warnings = document.warnings,
            )
        }

        /**
         * Scan up to [maxScan] leading rows for the header row. The first
         * row with [minMatches] known headers is NOT enough: exports put a
         * summary block ("Name, Date, Amount") or a long account preamble
         * above the real header, and taking the summary row reads every
         * field from the wrong column. Score every candidate, then take
         * the first row close to the best score (so a strong first section
         * of a multi-section file still wins over a marginally stronger
         * second section). Preamble lines become warnings (PAN-sanitised).
         */
        fun withDetectedHeader(
            document: CsvDocument,
            knownHeaders: Set<String>,
            maxScan: Int = 50,
            minMatches: Int = 3,
        ): TabularData {
            val nonBlank = document.rows.filter { row -> row.fields.any { it.isNotBlank() } }
            val known = knownHeaders.map(::normalizeHeader).toSet()
            val scores = nonBlank.take(maxScan).map { row ->
                row.fields.count { normalizeHeader(it) in known }
            }
            val firstCandidate = scores.indexOfFirst { it >= minMatches }
            if (firstCandidate < 0) return fromCsv(document)
            // Only a summary block sits a few rows above the real header;
            // a stronger header far below is a second section, and taking
            // it would swallow the first section as "preamble".
            val window = scores.subList(
                firstCandidate, minOf(scores.size, firstCandidate + 11),
            )
            val best = window.maxOrNull() ?: 0
            val headerIndex = firstCandidate +
                window.indexOfFirst { it >= maxOf(minMatches, best - 2) }
            if (headerIndex <= 0) return fromCsv(document)
            val preamble = nonBlank.take(headerIndex)
            val header = nonBlank[headerIndex]
            val (preamblePan, preambleAccount) = extractPreambleIdentity(
                preamble.map { it.fields },
            )
            return TabularData(
                headers = header.fields.map { it.trim() }
                    .dropLastWhile { it.isEmpty() },
                rows = nonBlank.drop(headerIndex + 1).map { TabularRow(it.lineNumber, it.fields) },
                warnings = document.warnings + preamble.map {
                    "Skipped preamble line ${it.lineNumber}: " +
                        maskPreambleText(it.fields.joinToString(" ").trim()).take(120)
                },
                preamblePanMasked = preamblePan,
                preambleAccountMasked = preambleAccount,
            )
        }
    }
}

/**
 * Holder identity from preamble rows above a header: a PAN anywhere
 * (masked) and a labelled client/BO/account/folio reference. The
 * preamble is quoted in warnings; the identity itself must be captured
 * onto rows, not discarded, or every row loses holder attribution.
 */
internal fun extractPreambleIdentity(
    preambleRows: List<List<String>>,
): Pair<String?, String?> {
    var panMasked: String? = null
    var accountMasked: String? = null
    val labelPattern = Regex(
        """(?i)(?:client|bo|beneficiary\s+owner|demat\s+account|account|folio|dp)""" +
            """\s*(?:id|no\.?|number)?\s*[:#\-]?\s*([A-Za-z0-9][A-Za-z0-9/\-]{3,})""",
    )
    // Zerodha Console title line: "Equity tradebook for ABC1234"
    // (zerodha.py:62-64) - no client label, but it names the account.
    val tradebookPattern = Regex(
        """(?i)tradebook\s+(?:for|of)\s+((?=[A-Z0-9]*\d)[A-Z]{2,3}[A-Z0-9]{3,5})\b""",
    )
    for (fields in preambleRows) {
        val joined = fields.joinToString(" ").trim()
        if (panMasked == null) panMasked = findMaskedPan(joined)
        if (accountMasked == null) {
            // Two-cell form: "BO ID" | "1200000087654321".
            val labelCell = fields.firstOrNull()?.trim().orEmpty()
            val valueCell = fields.getOrNull(1)?.trim().orEmpty()
            accountMasked = when {
                Regex("""(?i)(client|bo|beneficiary owner|account|folio|dp)\s*(id|no\.?|number)?""")
                    .matches(labelCell) && valueCell.isNotEmpty() &&
                    maskPan(valueCell) == null ->
                    maskAccountRef(valueCell)
                else -> (labelPattern.find(joined)?.groupValues?.get(1)
                    ?: tradebookPattern.find(joined)?.groupValues?.get(1))
                    ?.takeIf { maskPan(it) == null }
                    ?.let(::maskAccountRef)
            }
        }
    }
    return panMasked to accountMasked
}

/**
 * Zerodha client id from a Console download name
 * (`tradebook-ABC1234.csv`, zerodha.py:66-72,532-536), masked.
 * Only ever applied to a file already detected as a Zerodha
 * tradebook with no preamble/column identity.
 */
internal fun zerodhaClientMaskedFromFileName(fileName: String?): String? =
    zerodhaClientIdFromFileName(fileName)?.let(::maskAccountRef)

/** Raw Zerodha client id from the file name, for hashing before masking. */
internal fun zerodhaClientIdFromFileName(fileName: String?): String? {
    val name = fileName?.substringAfterLast('/')?.substringAfterLast('\\')
        ?: return null
    return Regex(
        """(?i)tradebook[-_]((?=[A-Z0-9]*\d)[A-Z]{2,3}[A-Z0-9]{3,5})\b""",
    ).find(name)?.groupValues?.get(1)?.uppercase()
}

/**
 * Fill a missing preamble account from the Zerodha file name,
 * hashing the full client id before masking. Identity only:
 * a tradebook-*.csv name never routes a file to Zerodha by
 * itself (detection is the literal heading signature), so a
 * non-canonical file with that name reaches the column mapper
 * instead of a hard Zerodha refusal.
 */
internal fun TabularData.withZerodhaFileNameIdentity(
    parser: TabularParser,
    fileName: String?,
): TabularData =
    if (parser is ZerodhaTradebookParser && preambleAccountMasked == null) {
        zerodhaClientIdFromFileName(fileName)?.let { id ->
            copy(
                preambleAccountMasked = maskAccountRef(id),
                preambleAccountHash = zerodhaAccountHash(id),
            )
        } ?: this
    } else {
        this
    }

interface TabularParser {
    val source: SourceKind

    /** 0.0..1.0: how strongly these headers look like this format. */
    fun headerConfidence(headers: List<String>): Double

    fun parse(data: TabularData): ParseResult
}

/**
 * Zerodha CSV section (zerodha.py:240-292 `_rows_from_csv`): scan
 * every row, with no 15/50-row limit, for the first canonical
 * tradebook header; rows above it are preamble (client id per
 * zerodha.py:206-223), rows below are data. A folio heading makes
 * it an MF folio statement, not a tradebook. Null when no
 * canonical header exists.
 */
private fun zerodhaCsvHeaderIndex(nonBlank: List<CsvRow>): Int =
    nonBlank.indexOfFirst { row ->
        row.fields.none {
            zerodhaNormHeader(it) in setOf("folio", "folio_number", "folio_no")
        } && zerodhaIsTradebookHeader(zerodhaCanonicalHeaders(row.fields))
    }

/**
 * Row-width validation for a file actually routed to Zerodha
 * (csv_guard `validate_csv_rows` subset, see [validateCsvRowWidths]):
 * extra filled cells / unquoted grouping shifting columns and
 * short merged rows refuse the file. Run only after routing, so
 * a generic/Groww/Kuvera file whose headings merely alias onto
 * the tradebook shape is never refused by Zerodha's guard.
 */
internal fun validateZerodhaCsvWidths(document: CsvDocument) {
    val nonBlank = document.rows.filter { row -> row.fields.any { it.isNotBlank() } }
    val headerIndex = zerodhaCsvHeaderIndex(nonBlank)
    if (headerIndex < 0) return
    val header = nonBlank[headerIndex]
    validateCsvRowWidths(
        headingCells = header.fields.take(header.rawFieldCount),
        rows = nonBlank.drop(headerIndex + 1),
        label = "Zerodha tradebook",
        delimiter = document.delimiter,
    )
}

internal fun zerodhaTabularData(document: CsvDocument): TabularData? {
    val nonBlank = document.rows.filter { row -> row.fields.any { it.isNotBlank() } }
    val headerIndex = zerodhaCsvHeaderIndex(nonBlank)
    if (headerIndex < 0) return null
    val preamble = nonBlank.take(headerIndex)
    val header = nonBlank[headerIndex]
    val clientId = preamble.firstNotNullOfOrNull {
        zerodhaDetectClientIdInCells(it.fields)
    }
    val preamblePan = extractPreambleIdentity(preamble.map { it.fields }).first
    return TabularData(
        headers = header.fields.map { it.trim() }.dropLastWhile { it.isEmpty() },
        rows = nonBlank.drop(headerIndex + 1)
            .map { TabularRow(it.lineNumber, it.fields) },
        warnings = document.warnings + preamble.map {
            "Skipped preamble line ${it.lineNumber}: " +
                maskPreambleText(it.fields.joinToString(" ").trim()).take(120)
        },
        preamblePanMasked = preamblePan,
        preambleAccountMasked = clientId?.let(::maskAccountRef),
        // Hash the full client id before masking: ABC1234 and
        // XYZ1234 mask identically but are different accounts.
        preambleAccountHash = zerodhaAccountHash(clientId),
    )
}

/** All tabular parsers, best-header-match first. Generic is the fallback. */
object TabularParsers {
    val all: List<TabularParser> = listOf(
        ZerodhaTradebookParser,
        GrowwParser,
        KuveraParser,
        UpstoxParser,
        KotakNeoParser,
        DepositoryTabularParser,
        GenericCsvParser,
    )

    fun detect(headers: List<String>): TabularParser =
        all.maxByOrNull { it.headerConfidence(headers) } ?: GenericCsvParser

    /** Parse CSV bytes, auto-detecting the broker format from headers. */
    fun parseCsv(
        bytes: ByteArray,
        forced: TabularParser? = null,
        fileName: String? = null,
    ): ParseResult {
        // CDSL DPC9 is tilde-delimited line-typed records; feeding it to
        // the CSV reader would collapse every row into one mystery cell.
        if ((forced == null || forced is DepositoryTabularParser) && looksLikeDpc9(bytes)) {
            return parseDepositoryDpc9(bytes)
        }
        // CDSL UDiFF/Easi CSV: literal port of Chavanni parse_cdsl_csv
        // (cdsl_dpc9.py:763-1237) gated by _is_cdsl_csv_head
        // (cdsl_dpc9.py:1240-1258), not the alias tabular reader.
        if ((forced == null || forced is DepositoryTabularParser) &&
            looksLikeCdslCsv(bytes)
        ) {
            return parseCdslCsvLiteral(bytes)
        }
        val document = CsvParser.parse(bytes)
        val known = all.flatMap { (it as? KnownHeaders)?.knownHeaders ?: emptySet() }.toSet()
        var data = TabularData.withDetectedHeader(document, known)
        // Chavanni universal CSV is recognised by its headings, not
        // squeezed through the generic alias parser.
        if (forced == null && ChavanniCsvParser.looksLikeChavanniCsv(data.headers)) {
            return ChavanniCsvParser.parse(data)
        }
        // Zerodha detection is Chavanni's literal signature only
        // (zerodha.py:929-966 `_is_tradebook_csv_head` + detect):
        // symbol/scrip + trade_date/order_execution_time +
        // trade_type/buy/sell + quantity/qty + price substrings
        // in a row among the first 40, at least 4 cells. The
        // canonical HEADER_ALIASES are parse-time only; routing
        // on them misrouted generic/Groww/Kuvera/Upstox/Kotak
        // files. Coin MF (Scheme Name,ISIN,Date,Type,Units,NAV,
        // Segment) does not satisfy the signature and Chavanni
        // does not detect it as Zerodha. A folio heading is an
        // MF folio statement, never a tradebook. An exact broker
        // recipe / depository header still wins. Neither the
        // Console title line nor a tradebook-*.csv file name
        // routes by itself: they only name the account once the
        // signature has routed the file, so a non-canonical
        // tradebook-*.csv reaches the column mapper below
        // instead of a hard Zerodha refusal.
        val zerodhaData = if (forced == null || forced is ZerodhaTradebookParser) {
            zerodhaTabularData(document)
        } else {
            null
        }
        val folioHeaded = data.headers.any {
            zerodhaNormHeader(it) in setOf("folio", "folio_number", "folio_no")
        }
        val csvHeadSignature = document.rows.take(40).any { row ->
            row.fields.size >= 4 &&
                row.fields.none {
                    zerodhaNormHeader(it) in
                        setOf("folio", "folio_number", "folio_no")
                } &&
                zerodhaIsTradebookCsvHead(
                    row.fields.joinToString(",").lowercase(),
                )
        }
        val exactOther = all.any { parser ->
            parser !is ZerodhaTradebookParser &&
                (parser.headerConfidence(data.headers) >= 0.97 ||
                    (zerodhaData != null &&
                        parser.headerConfidence(zerodhaData.headers) >= 0.97))
        }
        val zerodhaRouted = forced == null && csvHeadSignature &&
            !folioHeaded && !exactOther
        if (zerodhaRouted || forced is ZerodhaTradebookParser) {
            // Parse-time section scan has no row limit
            // (zerodha.py:240-292 _rows_from_csv); row widths
            // are validated once the file is Zerodha's.
            if (zerodhaData != null) {
                validateZerodhaCsvWidths(document)
                data = zerodhaData
            }
        }
        val parser = forced ?: if (zerodhaRouted) {
            ZerodhaTradebookParser
        } else {
            detect(data.headers)
        }
        // No broker format fits: match the columns instead of
        // forcing the file through fixed aliases (column mapper).
        if (forced == null && !zerodhaRouted && parser.headerConfidence(data.headers) < 0.4) {
            val mapping = ColumnMapper.defaultMapping(data)
                .copy(sourceFileKind = "csv")
            val analysis = ColumnMapper.analyze(data, mapping)
            // The gate must read the effective mapping: defaultMapping
            // guesses nothing, so its typeSource is always null and
            // this branch was dead for CSV. analyze proves the type
            // source (a TYPE column means TypeSource.COLUMN) and the
            // amount basis/date order the file itself establishes.
            val effective = analysis.mapping
            val identityOk = effective.fields.any {
                it in setOf(MappedField.NAME, MappedField.ISIN, MappedField.TICKER)
            }
            if (MappedField.DATE in effective.fields && identityOk &&
                effective.typeSource != null
            ) {
                val mapped = ColumnMapper.parse(data, effective)
                val questions = analysis.questions.filter { it.blocking }
                return if (questions.isEmpty()) {
                    mapped
                } else {
                    mapped.copy(
                        warnings = mapped.warnings + questions.map {
                            "Column matching question: ${it.message}"
                        },
                    )
                }
            }
            // Chavanni mapper never auto-detects: unknown CSV is a
            // blocking mapping question, never a generic-alias import.
            val guidance = unknownFileGuidance(bytes, null, data.headers)
            return ParseResult(
                source = SourceKind.UNKNOWN,
                transactions = emptyList(),
                holdings = emptyList(),
                warnings = listOf(
                    guidance.message,
                    "Columns could not be matched confidently " +
                        "(stage: map). Match the columns or export " +
                        "the broker tradebook/statement format; " +
                        "nothing was added.",
                ),
                skippedRows = data.rows.size,
            )
        }
        val result = parser.parse(data.withZerodhaFileNameIdentity(parser, fileName))
        val extra = mutableListOf<String>()
        // Duplicate header spellings: the first column wins in HeaderMap,
        // so a second "Amount" column would be silently ignored.
        val duplicateHeaders = data.headers.map(::normalizeHeader)
            .filter { it.isNotEmpty() }.groupingBy { it }.eachCount()
            .filterValues { it > 1 }.keys
        if (duplicateHeaders.isNotEmpty()) {
            extra += "Duplicate header column(s) ${duplicateHeaders.joinToString()}; " +
                "only the first of each was read - verify no values were dropped"
        }
        // A holdings/P&L snapshot is not a transaction export; importing
        // its rows as trades invents dates and directions.
        val normalized = data.headers.map(::normalizeHeader).toSet()
        val holdingsLike = normalized.any {
            it in setOf(
                "quantityavailable", "unrealisedpl", "unrealizedpl", "unrealisedprofit",
                "currentvalue", "investedvalue", "daychange", "holdingquantity",
            )
        } && normalized.none { it in setOf("tradetype", "transactiontype", "type", "side", "debitcredit") }
        if (holdingsLike && parser !is DepositoryTabularParser) {
            extra += "Headers look like a holdings/P&L snapshot, not a transaction " +
                "export; rows are not dated trades - import a tradebook/statement instead"
        }
        if (forced == null) {
            val ranked = all.map { it to it.headerConfidence(data.headers) }
                .sortedByDescending { it.second }
            val confidence = ranked.firstOrNull()?.second ?: 0.0
            val runnerUp = ranked.getOrNull(1)
            when {
                confidence < 0.4 -> extra +=
                    "CSV headers only weakly match ${parser.source}; verify the format in review"
                // Wrong-parser-wins is the classic silent misread (Groww MF
                // vs Kuvera, generic vs broker): name both candidates.
                runnerUp != null && confidence - runnerUp.second < 0.10 &&
                    runnerUp.second >= 0.4 -> extra +=
                    "CSV headers match both ${parser.source} and ${runnerUp.first.source}; " +
                        "imported as ${parser.source} - verify the format in review"
            }
        }
        return if (extra.isEmpty()) result else result.copy(warnings = result.warnings + extra)
    }
}

/** Implemented by parsers that can contribute header vocabulary for scans. */
interface KnownHeaders {
    val knownHeaders: Set<String>
}

internal fun confidenceFromMatches(matched: Int, required: Int): Double =
    if (required == 0) 0.0 else (matched.toDouble() / required).coerceIn(0.0, 1.0)

internal fun rawFieldMap(headers: List<String>, row: TabularRow): Map<String, String> =
    sanitizeRawFields(
        headers.indices.associate { i ->
            (headers[i].ifBlank { "column${i + 1}" }) to (row.fields.getOrNull(i) ?: "")
        },
    )

/** Confidence from how many core fields a parsed row actually has. */
internal fun rowConfidence(tx: ParsedTransaction): Double {
    val core = listOf(
        tx.type != null,
        tx.tradeDate != null,
        tx.instrument.identityKey() != null,
        tx.quantity != null,
        tx.price != null || tx.amount != null,
    )
    return core.count { it }.toDouble() / core.size
}

internal fun finishRow(tx: ParsedTransaction): ParsedTransaction {
    val warnings = tx.warnings.toMutableList()
    if (tx.type == null) warnings += "Transaction type not recognised" +
        (tx.rawType?.let { ": ${maskPansInText(it)}" } ?: "")
    if (tx.tradeDate == null) warnings += "Trade date missing or unparseable"
    // mapped.py:1295 and ledger/mutations.py:732: the trade date
    // can't be after today (IST). Chavanni refuses the row; here it
    // is kept unclassified for review, never silently imported.
    val futureDated = tx.tradeDate != null && tx.tradeDate.isAfter(
        java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")),
    )
    if (futureDated) {
        warnings += "Trade date ${tx.tradeDate} is after today; " +
            "left unclassified - verify the date in review"
    }
    if (tx.quantity == null && tx.amount == null) warnings += "Neither quantity nor amount present"
    if (tx.instrument.identityKey() == null) warnings += "Instrument not identified (no ISIN/symbol/name)"
    if (tx.quantity?.signum() == 0 && tx.type in setOf(
            TxType.BUY, TxType.SELL, TxType.PURCHASE, TxType.REDEMPTION,
            TxType.DIVIDEND_REINVEST,
            TxType.SWITCH_IN, TxType.SWITCH_OUT, TxType.TRANSFER_IN, TxType.TRANSFER_OUT,
        )
    ) {
        warnings += "Quantity is zero on a ${tx.type} row; verify this is not an administrative row"
    }
    // Column-swap guard: quantity x price is unchanged when the two
    // columns are swapped, so the amount cross-check cannot catch it.
    // A fractional quantity on an equity BUY/SELL (delivery shares are
    // whole; MF units use PURCHASE/REDEMPTION) is the visible symptom.
    if (tx.type in setOf(TxType.BUY, TxType.SELL) && tx.quantity != null &&
        tx.quantity.remainder(java.math.BigDecimal.ONE).signum() != 0
    ) {
        warnings += "Fractional quantity on a ${tx.type} row; verify quantity/price " +
            "columns are not swapped"
    }
    if (tx.price?.signum() == 0 && tx.type in setOf(
            TxType.BUY, TxType.SELL, TxType.PURCHASE, TxType.REDEMPTION,
            TxType.DIVIDEND_REINVEST,
        )
    ) {
        warnings += "Price is zero on a ${tx.type} row; verify cost basis in review"
    }
    if (tx.amount?.signum() == 0 && tx.type in setOf(
            TxType.BUY, TxType.SELL, TxType.PURCHASE, TxType.REDEMPTION,
            TxType.DIVIDEND, TxType.DIVIDEND_REINVEST, TxType.INTEREST,
        )
    ) {
        warnings += "Amount is zero on a ${tx.type} row; verify this is not an administrative row"
    }
    // A negative magnitude reaching here was not absolutised by the
    // parser; name it instead of letting it import as a positive.
    if ((tx.quantity?.signum() ?: 0) < 0) {
        warnings += "Negative quantity on a ${tx.type ?: "unclassified"} row; " +
            "direction/quantity must be verified in review"
    }
    if ((tx.price?.signum() ?: 0) < 0) {
        warnings += "Negative price on a ${tx.type ?: "unclassified"} row; " +
            "price must be verified in review"
    }
    if ((tx.amount?.signum() ?: 0) < 0) {
        warnings += "Negative amount on a ${tx.type ?: "unclassified"} row; " +
            "direction/amount must be verified in review"
    }
    // A misread ISIN mints a bogus instrument and defeats dedup against
    // the correct ISIN; the check digit catches most single-char errors.
    val isin = tx.instrument.isin
    if (isin != null && !isinCheckDigitValid(isin)) {
        warnings += "ISIN $isin fails its check digit; verify the ISIN in review"
    }
    // Free-text fields can embed a PAN (a narration, a name column, an
    // exchange/notes cell). Mask here, centrally, so no parser can leak
    // one into storage, review UI or logs via rawType/notes/instrument.
    return tx.copy(
        type = if (futureDated) null else tx.type,
        instrument = tx.instrument.copy(
            symbol = tx.instrument.symbol?.let(::maskPansInText),
            name = tx.instrument.name?.let(::maskPansInText),
        ),
        // A misaligned column can put a PAN in the id cell too.
        externalId = tx.externalId?.let(::maskPansInText),
        rawType = tx.rawType?.let(::maskPansInText),
        notes = tx.notes?.let(::maskPansInText),
        confidence = minOf(
            tx.confidence, rowConfidence(tx), materialWarningCap(warnings),
        ),
        warnings = warnings.map(::maskPansInText).distinct(),
    )
}

/**
 * Confidence cap implied by a row's warnings. Material warnings
 * (sign flips, mismatches, unrecognised status, grouping repairs)
 * must cap confidence, or review sorting/filtering by confidence
 * buries exactly the rows that need a human. Severe warnings cap at
 * 0.6, material ones at 0.7; benign notes do not cap.
 */
internal fun materialWarningCap(warnings: List<String>): Double {
    val text = warnings.joinToString(" ").lowercase()
    val severe = listOf(
        "check digit", "does not match", "balance check failed",
        "not recognised", "missing or unparseable", "neither quantity",
        "not identified", "classify manually", "no valid isin",
        "without an isin", "negative", "after today",
    ).any { it in text }
    if (severe) return 0.6
    val material = listOf(
        "opposite leg", "reversal", "mismatch", "differs from",
        "quantity is zero", "price is zero", "amount is zero",
        "fractional quantity", "swapped", "grouping", "unquoted",
        "duplicate", "corrected", "breakup", "summed", "merged",
        "inferred", "outside", "period", "malformed", "pledge",
        "not a recognised", "verify in review", "verify quantity",
        "verify columns", "best-effort", "best effort",
    ).any { it in text }
    return if (material) 0.7 else 1.0
}

/** Holding counterpart of [finishRow]: masking, sign/check-digit
 *  warnings, and the same material-warning confidence cap. */
internal fun finishHolding(holding: ParsedHolding): ParsedHolding {
    val warnings = holding.warnings.toMutableList()
    // Snapshot counterpart of finishRow's future trade date: a
    // holding as of a date after today (IST) is not a holding yet.
    // The date is kept for review; quantity is nulled so the commit
    // gate (quantity > 0) cannot import it as a current holding.
    val futureDated = holding.asOfDate != null && holding.asOfDate.isAfter(
        java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")),
    )
    if (futureDated) {
        warnings += "Holdings as-of date ${holding.asOfDate} is after " +
            "today; quantity treated as unknown - verify in review"
    }
    if ((holding.quantity?.signum() ?: 0) < 0) {
        warnings += "Negative holdings quantity; treated as unknown - verify in review"
    }
    if ((holding.price?.signum() ?: 0) < 0) {
        warnings += "Negative holdings price; verify in review"
    }
    if ((holding.currentValue?.signum() ?: 0) < 0) {
        warnings += "Negative holdings value; verify in review"
    }
    val isin = holding.instrument.isin
    if (isin != null && !isinCheckDigitValid(isin)) {
        warnings += "ISIN $isin fails its check digit; verify the ISIN in review"
    }
    if (isin == null) {
        warnings += "Holdings row has no valid ISIN; kept for review by name only"
    }
    return holding.copy(
        instrument = holding.instrument.copy(
            symbol = holding.instrument.symbol?.let(::maskPansInText),
            name = holding.instrument.name?.let(::maskPansInText),
        ),
        quantity = holding.quantity?.takeIf {
            it.signum() >= 0 && !futureDated
        },
        price = holding.price?.takeIf { it.signum() >= 0 },
        currentValue = holding.currentValue?.takeIf { it.signum() >= 0 },
        confidence = minOf(holding.confidence, materialWarningCap(warnings)),
        warnings = warnings.map(::maskPansInText).distinct(),
    )
}

/** Rows a broker parser should actually read, plus what was left out. */
internal data class UsableRows(
    val rows: List<TabularRow>,
    val warnings: List<String>,
    val skipped: Int,
)

/**
 * Drop rows that are not transactions but that multi-section exports
 * repeat inside the data: a repeated header row (Zerodha equity + F&O
 * sections, page-break headers in XLSX), a totals/footer row, a footnote
 * or section banner, and a *reordered* section header (following rows are
 * then read against the new column order, recorded on each row). Each
 * dropped row is counted and warned, never silently swallowed, and never
 * parsed as a low-confidence mystery transaction.
 */
internal fun usableRows(
    data: TabularData,
    knownHeaders: Set<String> = emptySet(),
): UsableRows {
    var currentHeaders = data.headers
    val known = knownHeaders.map(::normalizeHeader).toSet()
    val rows = mutableListOf<TabularRow>()
    val warnings = mutableListOf<String>()
    var skipped = 0
    for (row in data.rows) {
        val cells = row.fields.map { it.trim() }
        val normalizedCells = cells.map(::normalizeHeader)
        val headerKey = currentHeaders.map(::normalizeHeader)
        val isHeaderRepeat = cells.size >= headerKey.size &&
            normalizedCells.take(headerKey.size) == headerKey &&
            headerKey.any { it.isNotEmpty() }
        val nonBlank = cells.filter { it.isNotEmpty() }
        val firstIndex = cells.indexOfFirst { it.isNotEmpty() }
        val firstCell = if (firstIndex >= 0) normalizedCells[firstIndex] else null
        val firstText = nonBlank.firstOrNull()?.lowercase().orEmpty()
        // "Total", "Total for FY 2023-24", "Grand Total:" - but not a
        // security named "Total Energies" on a real trade row (its other
        // cells carry a type/date, not just numbers).
        val isTotalRow = (
            firstCell in setOf(
                "total", "grandtotal", "subtotal", "nettotal", "totalvalue",
                "totalamount", "totalquantity", "netamount",
            ) || Regex("""^(grand\s+|sub\s*|net\s+)?total\b""").containsMatchIn(firstText)
            ) && cells.drop(firstIndex + 1).all {
            it.isEmpty() || parseDecimal(it) != null ||
                normalizeHeader(it) in setOf("inr", "rs", "rupees")
        }
        // Opening/closing balance rows are snapshots, not transactions,
        // wherever the label sits (date column or type column).
        val isBalanceRow = cells.any { cell ->
            val text = cell.trim().lowercase()
            text == "opening balance" || text == "closing balance" ||
                text.startsWith("opening balance ") ||
                text.startsWith("closing balance ") ||
                text == "balance brought forward" ||
                text == "balance carried forward" ||
                text == "opening units" || text == "closing units"
        }
        val isFootnote = listOf(
            "note:", "notes:", "note -", "disclaimer", "source:", "generated on",
            "generated at", "generated by", "page ", "end of statement",
            "end of report", "this is a computer", "computer generated",
            "this statement", "figures in", "all amounts", "values in",
            "amounts in", "statement period", "report generated",
            "thank you", "registered office", "this is an electronically",
            "electronically generated", "no signature",
        ).any { firstText.startsWith(it) }
        // A lone banner cell ("Equity", "Mutual Funds") between sections.
        // Only recognised section words: a lone symbol cell may be a
        // truncated trade and must stay a NeedsReview row, not a banner.
        val isBanner = data.headers.size >= 3 && nonBlank.size == 1 &&
            firstCell in setOf(
                "equity", "equities", "mutualfund", "mutualfunds", "derivatives",
                "futuresandoptions", "commodity", "currency", "debt", "bonds",
                "holdings", "transactions", "summary", "demat", "folio",
                "stock", "stocks", "shares", "etf", "etfs",
            )
        // A new section header: most cells are known header words and it
        // is not the header already in force (that is the repeat above).
        val knownMatches = normalizedCells.count { it.isNotEmpty() && it in known }
        // A reordered repeat of the same columns is a section header
        // too (same set, different order) - only an exact repeat is
        // the header-repeat case above.
        val isSectionHeader = known.isNotEmpty() && !isHeaderRepeat &&
            knownMatches >= 3 && nonBlank.isNotEmpty() &&
            knownMatches * 5 >= nonBlank.size * 3 &&
            normalizedCells.take(headerKey.size) != headerKey
        when {
            isHeaderRepeat -> {
                skipped++
                warnings += "Line ${row.lineNumber}: repeated header row skipped"
            }
            isSectionHeader -> {
                skipped++
                currentHeaders = cells
                warnings += "Line ${row.lineNumber}: new section header row; " +
                    "following rows read against its column order - verify in review"
            }
            isTotalRow -> {
                skipped++
                warnings += "Line ${row.lineNumber}: totals/footer row skipped"
            }
            isBalanceRow -> {
                skipped++
                warnings += "Line ${row.lineNumber}: opening/closing balance row skipped"
            }
            isFootnote || isBanner -> {
                skipped++
                warnings += "Line ${row.lineNumber}: footnote/section banner row skipped: " +
                    maskPreambleText(nonBlank.joinToString(" ")).take(80)
            }
            else -> {
                val repaired = repairUnquotedGrouping(row, currentHeaders)
                rows += if (currentHeaders === data.headers) {
                    repaired
                } else {
                    repaired.copy(headers = currentHeaders)
                }
            }
        }
    }
    return UsableRows(rows, warnings, skipped)
}

/**
 * Unquoted Indian/western grouping ("1,00,000.00" typed into a CSV
 * without quotes) splits one amount cell into fragments and shifts
 * every later column. When a row has exactly the excess cells a
 * grouping split explains, and re-joining consecutive fragments at a
 * numeric column yields a validly grouped number, re-join them and
 * flag the row (confidence is capped via the repair warning) instead
 * of importing amount=1. Anything else is left untouched.
 */
internal fun repairUnquotedGrouping(row: TabularRow, headers: List<String>): TabularRow {
    val excess = row.fields.size - headers.size
    if (excess <= 0 || headers.isEmpty()) return row
    val numericHeader = Regex(
        """(?i)amount|price|quantity|qty|units|nav|value|total|rate|balance""",
    )
    for (start in headers.indices) {
        val end = start + excess // inclusive fragment index
        if (end >= row.fields.size) break
        if (!numericHeader.containsMatchIn(headers[start]) && start != headers.lastIndex) {
            continue
        }
        val fragments = row.fields.subList(start, end + 1).map { it.trim() }
        val joined = fragments.joinToString(",")
        val fragmentsNumeric = fragments.all { fragment ->
            fragment.replace(Regex("""^[\(\-\+₹]"""), "")
                .replace(Regex("""\)$"""), "")
                .let { it.isNotEmpty() && it.all { c -> c.isDigit() || c == '.' } }
        }
        if (fragmentsNumeric && isValidGroupedNumber(joined) &&
            parseDecimal(joined) != null
        ) {
            val fields = row.fields.subList(0, start) + joined +
                row.fields.subList(end + 1, row.fields.size)
            return row.copy(
                fields = fields,
                repairWarnings = row.repairWarnings +
                    "Unquoted digit grouping in column '${headers[start]}' " +
                    "re-joined as $joined; verify the amount in review",
            )
        }
    }
    return row
}

/**
 * Preamble/banner text quoted in warnings can carry a full BO/client/
 * account number (not just a PAN). Mask any long alphanumeric reference
 * that contains a digit to its last 4 characters before quoting it.
 */
internal fun maskPreambleText(text: String): String =
    Regex("""(?<![A-Za-z0-9])[A-Za-z0-9]{8,}(?![A-Za-z0-9])""")
        .replace(maskPansInText(text)) { match ->
            if (match.value.any { it.isDigit() }) {
                "X".repeat(match.value.length - 4) + match.value.takeLast(4)
            } else {
                match.value
            }
        }
