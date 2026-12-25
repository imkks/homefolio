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

data class TabularRow(val lineNumber: Int, val fields: List<String>)

data class TabularData(
    val headers: List<String>,
    val rows: List<TabularRow>,
    val warnings: List<String> = emptyList(),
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
                headers = header.fields.map { it.trim() },
                rows = document.dataRows.map { TabularRow(it.lineNumber, it.fields) },
                warnings = document.warnings,
            )
        }

        /**
         * Scan up to [maxScan] leading rows for the first row whose headers
         * match at least [minMatches] of [knownHeaders]. Returns tabular
         * data starting there, with preamble lines turned into warnings
         * (PAN-sanitised). Falls back to the first row.
         */
        fun withDetectedHeader(
            document: CsvDocument,
            knownHeaders: Set<String>,
            maxScan: Int = 15,
            minMatches: Int = 3,
        ): TabularData {
            val nonBlank = document.rows.filter { row -> row.fields.any { it.isNotBlank() } }
            val known = knownHeaders.map(::normalizeHeader).toSet()
            val headerIndex = nonBlank.take(maxScan).indexOfFirst { row ->
                row.fields.count { normalizeHeader(it) in known } >= minMatches
            }
            if (headerIndex <= 0) return fromCsv(document)
            val preamble = nonBlank.take(headerIndex)
            val header = nonBlank[headerIndex]
            return TabularData(
                headers = header.fields.map { it.trim() },
                rows = nonBlank.drop(headerIndex + 1).map { TabularRow(it.lineNumber, it.fields) },
                warnings = document.warnings + preamble.map {
                    "Skipped preamble line ${it.lineNumber}: " +
                        maskPansInText(it.fields.joinToString(" ").trim()).take(120)
                },
            )
        }
    }
}

interface TabularParser {
    val source: SourceKind

    /** 0.0..1.0: how strongly these headers look like this format. */
    fun headerConfidence(headers: List<String>): Double

    fun parse(data: TabularData): ParseResult
}

/** All tabular parsers, best-header-match first. Generic is the fallback. */
object TabularParsers {
    val all: List<TabularParser> = listOf(
        ZerodhaTradebookParser,
        GrowwParser,
        KuveraParser,
        UpstoxParser,
        GenericCsvParser,
    )

    fun detect(headers: List<String>): TabularParser =
        all.maxByOrNull { it.headerConfidence(headers) } ?: GenericCsvParser

    /** Parse CSV bytes, auto-detecting the broker format from headers. */
    fun parseCsv(bytes: ByteArray, forced: TabularParser? = null): ParseResult {
        val document = CsvParser.parse(bytes)
        val known = all.flatMap { (it as? KnownHeaders)?.knownHeaders ?: emptySet() }.toSet()
        val data = TabularData.withDetectedHeader(document, known)
        val parser = forced ?: detect(data.headers)
        return parser.parse(data)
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
    if (tx.quantity == null && tx.amount == null) warnings += "Neither quantity nor amount present"
    if (tx.instrument.identityKey() == null) warnings += "Instrument not identified (no ISIN/symbol/name)"
    return tx.copy(
        confidence = minOf(tx.confidence, rowConfidence(tx)),
        warnings = warnings.map(::maskPansInText).distinct(),
    )
}
