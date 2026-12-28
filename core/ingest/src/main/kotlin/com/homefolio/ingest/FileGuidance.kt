package com.homefolio.ingest

/**
 * Structured guidance when no parser fits a file, ported from
 * Chavanni `ingest/file_guidance.py`. Only column headings made of
 * fixed words are ever shown; row contents and sheet names stay
 * private. At most the first 50 rows are inspected.
 */

data class SupportedFormat(
    val name: String,
    val format: String,
    val download: String,
)

val SUPPORTED_FORMATS: List<SupportedFormat> = listOf(
    SupportedFormat(
        "CAMS / KFintech / MFCentral mutual fund CAS",
        "Password-protected PDF",
        "Request a Detailed CAS PDF from CAMS, KFintech, or " +
            "MFCentral (not Summary); its password is usually your " +
            "PAN in capitals.",
    ),
    SupportedFormat(
        "NSDL / CDSL demat CAS",
        "Password-protected PDF",
        "Download the monthly consolidated demat CAS PDF from " +
            "NSDL or CDSL.",
    ),
    SupportedFormat(
        "Zerodha / Groww / Kuvera / Upstox export",
        "CSV or XLSX",
        "Export the tradebook/order history (not holdings or P&L) " +
            "from your broker.",
    ),
    SupportedFormat(
        "CDSL Easi DPC9 / CSV",
        "DPC9 or CSV",
        "CDSL Easi transaction-cum-holding CSV, or the DPC9 " +
            "transaction file.",
    ),
    SupportedFormat(
        "Chavanni CSV / statement-v1 JSON",
        "CSV or JSON",
        "One row per transaction with trade_date and event_type " +
            "columns, or a statement-v1 JSON file.",
    ),
    SupportedFormat(
        "Any other broker CSV/XLSX",
        "CSV or XLSX",
        "Columns are matched automatically; verify the matched " +
            "columns in review.",
    ),
)

private val KNOWN_BRANDS = listOf(
    "Groww", "Zerodha", "Upstox", "ICICI Direct", "HDFC Securities",
    "Kotak Securities", "Angel One", "5paisa", "Paytm Money",
    "INDmoney", "Motilal Oswal", "Axis Direct", "SBI Securities",
    "CAMS", "KFintech", "MFCentral", "NSDL", "CDSL",
)

// Every word of a cell must be one of these to show it as a heading.
private val COLUMN_WORDS = (
    "account accounts address amount amounts asset avg average " +
        "balance bo boid buy cap category client code counter credit " +
        "current date dates datetime day debit description detail " +
        "details dt earmarked entry exch exchange execution executed " +
        "folio folios free from fund funds holding holdings id ids in " +
        "instrument isin locked market name names narration nav no " +
        "number numbers order orders out pan particular particulars " +
        "party pledged price prices qty quantity quantities rate " +
        "rates remarks sale script scrip security segment sell series " +
        "settlement share shares side status stock stocks sub symbol " +
        "symbols time timestamp to total trade trading txn type types " +
        "unit units value values"
    ).split(" ").toSet()

/** Mask PANs and personal numbers in a header; never row values. */
fun maskColumnName(name: String?): String {
    val text = maskPansInText(name?.trim()?.replace(Regex("""\s+"""), " ").orEmpty())
    return Regex("""\d{6,}""").replace(text) { match ->
        "******" + match.value.takeLast(4)
    }
}

data class UnknownFileInfo(
    /** csv | excel | pdf | json | other */
    val kind: String,
    val kindLabel: String,
    val columns: List<String>,
    val otherColumns: Int,
    val brand: String?,
    val message: String,
    val canMatchColumns: Boolean,
)

/**
 * Guidance for a file no parser fitted. [headers] are the headings
 * found (if any); only fixed-word headings are echoed back.
 */
fun unknownFileGuidance(
    bytes: ByteArray,
    fileName: String?,
    headers: List<String> = emptyList(),
): UnknownFileInfo {
    val name = fileName.orEmpty()
    val lower = name.lowercase()
    val head = bytes.copyOfRange(0, minOf(bytes.size, 64))
    val headText = head.toString(Charsets.ISO_8859_1).trimStart(
        '\uFEFF', ' ', '\t', '\r', '\n',
    )
    val kind = when {
        headText.startsWith("%PDF-") || lower.endsWith(".pdf") -> "pdf"
        head.size >= 4 && head[0] == 0x50.toByte() && head[1] == 0x4B.toByte() ||
            lower.endsWith(".xlsx") -> "excel"
        lower.endsWith(".xls") -> "excel"
        headText.startsWith("{") || lower.endsWith(".json") -> "json"
        lower.endsWith(".csv") || lower.endsWith(".txt") -> "csv"
        bytes.copyOfRange(0, minOf(bytes.size, 4096))
            .none { it == 0.toByte() } &&
            bytes.copyOfRange(0, minOf(bytes.size, 4096))
                .any { it == ','.code.toByte() || it == '\t'.code.toByte() } -> "csv"
        else -> "other"
    }
    val kindLabel = when (kind) {
        "csv" -> "CSV file"
        "excel" -> "Excel workbook"
        "pdf" -> "PDF"
        "json" -> "JSON file"
        else -> "file"
    }
    val shownColumns = headers.filter { header ->
        val words = unicodeWords(header)
        words.isNotEmpty() && words.all { it in COLUMN_WORDS }
    }.map(::maskColumnName)
    val otherColumns = headers.size - shownColumns.size
    val brandText = (listOf(name) + headers).joinToString(" ").lowercase()
    val brand = KNOWN_BRANDS.firstOrNull { it.lowercase() in brandText }

    val parts = mutableListOf<String>()
    if (lower.endsWith(".xls")) {
        parts += "Legacy .xls format is not supported directly. " +
            "Please download/save as .xlsx or .csv."
    }
    if (kind == "other" && parts.isEmpty()) parts += "Unrecognized file format."
    if (brand != null) {
        parts += "This looks like a $brand export ($kindLabel)."
    } else if (kind != "other") {
        val article = if (kind == "excel") "an" else "a"
        parts += "This looks like $article $kindLabel."
    }
    val colsLower = headers.map { it.trim().lowercase() }.toSet()
    when {
        setOf("quantity available", "average price", "unrealized p&l")
            .all { it in colsLower } ->
            parts += "Its columns look like a holdings snapshot, not a tradebook."
        setOf("entry date", "exit date").all { it in colsLower } ||
            setOf("buy value", "sell value").all { it in colsLower } ->
            parts += "Its columns look like a tax P&L report, not a tradebook."
    }
    if (shownColumns.isNotEmpty()) {
        val others = if (otherColumns > 0) {
            " (and $otherColumns other" +
                (if (otherColumns != 1) "s" else "") + ")"
        } else {
            ""
        }
        parts += "Columns found: ${shownColumns.joinToString()}$others."
    } else if (kind == "csv" || kind == "excel") {
        parts += "No column headings were found."
    } else if (kind == "pdf") {
        parts += "It does not look like a CAMS/KFintech/MFCentral " +
            "or NSDL/CDSL CAS statement."
    }
    if (kind == "csv" || kind == "excel") {
        parts += "Broker CSV/XLSX columns are matched automatically " +
            "when a date, instrument and quantity/amount column " +
            "can be recognised."
    }
    parts += "Supported formats: " + SUPPORTED_FORMATS.joinToString("; ") {
        "${it.name} (${it.format}) — ${it.download}"
    }
    return UnknownFileInfo(
        kind = kind,
        kindLabel = kindLabel,
        columns = shownColumns,
        otherColumns = otherColumns,
        brand = brand,
        message = parts.joinToString(" "),
        canMatchColumns = kind == "csv" || kind == "excel",
    )
}
