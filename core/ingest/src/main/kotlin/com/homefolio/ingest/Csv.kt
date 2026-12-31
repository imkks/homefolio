package com.homefolio.ingest

import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/**
 * Strict CSV reader (RFC 4180 core):
 *  - quoted fields, `""` escapes, embedded commas/newlines inside quotes
 *  - CRLF, LF or CR record separators
 *  - BOM-aware decoding: UTF-8 / UTF-16LE / UTF-16BE, plus UTF-16
 *    without a BOM when the NUL-byte pattern proves it (Excel's
 *    "Unicode text" export); otherwise strict UTF-8 with a
 *    Windows-1252 fallback (common in Indian broker exports),
 *    reported as a warning rather than silently mangling text.
 *    A declared BOM encoding that is malformed is an error, never
 *    replacement-character text. UTF-32 is refused by name.
 *  - unterminated quotes, stray quotes and NUL bytes are hard errors
 *    ([CsvException]) — a silently mis-parsed money file is worse than a
 *    rejected one
 *  - ragged rows are errors in strict mode, padded-with-warning otherwise
 *  - size/row caps so a hostile or accidental huge file fails fast
 *
 * The delimiter is a comma unless the first records clearly use tabs,
 * semicolons or pipes (some exports do); the choice is reported in
 * [CsvDocument].
 */

class CsvException(message: String) : Exception(maskPansInText(message))

/**
 * Chavanni file_guidance.py `decode_marked_utf8` (98be544): the text
 * of a file that opens with the UTF-8 BOM, or null when it has none.
 * A marked file is never read as another encoding; damaged bytes
 * are refused naming the line instead of garbling names.
 */
internal fun decodeMarkedUtf8(bytes: ByteArray): String? {
    if (bytes.size < 3 ||
        (bytes[0].toInt() and 0xFF) != 0xEF ||
        (bytes[1].toInt() and 0xFF) != 0xBB ||
        (bytes[2].toInt() and 0xFF) != 0xBF
    ) {
        return null
    }
    val body = bytes.copyOfRange(3, bytes.size)
    val decoder = StandardCharsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
    return try {
        decoder.decode(ByteBuffer.wrap(body)).toString()
    } catch (e: java.nio.charset.CharacterCodingException) {
        val offset = firstInvalidUtf8Offset(body)
        // Python: line = len(body[:exc.start + 1].splitlines()).
        // bytes.splitlines() also breaks on VT, FF, FS, GS, RS and
        // NEL (0x85), not just CR/LF, and a prefix ending in a
        // break has no trailing empty line.
        val upto = if (offset >= 0) offset + 1 else body.size
        var breaks = 0
        var i = 0
        while (i < upto) {
            val b = body[i].toInt() and 0xFF
            if (b == 0x0A || b == 0x0D || b == 0x0B || b == 0x0C ||
                b == 0x1C || b == 0x1D || b == 0x1E || b == 0x85
            ) {
                breaks++
                if (b == 0x0D && i + 1 < upto &&
                    (body[i + 1].toInt() and 0xFF) == 0x0A
                ) {
                    i++
                }
            }
            i++
        }
        val endsWithBreak = upto > 0 && run {
            val last = body[upto - 1].toInt() and 0xFF
            last == 0x0A || last == 0x0D || last == 0x0B ||
                last == 0x0C || last == 0x1C || last == 0x1D ||
                last == 0x1E || last == 0x85
        }
        val line = if (endsWithBreak) maxOf(breaks, 1) else breaks + 1
        throw CsvException(
            "Line $line has a damaged character. The file is marked " +
                "as UTF-8 text, so Homefolio won't guess at it. " +
                "Download it again, or correct that line and save it " +
                "as UTF-8.",
        )
    }
}

/**
 * Chavanni csv_guard.py `_utf16_without_bom_encoding`: UTF-16LE/BE
 * when the probe has a meaningful NUL-byte share in one parity lane
 * (dominant lane at least 2 and at least a quarter of the probe),
 * so a single stray NUL in a UTF-8 file is not misread as UTF-16.
 */
private fun utf16WithoutBomEncoding(probe: ByteArray): Charset? {
    if (probe.isEmpty() || probe.none { it.toInt() == 0 }) return null
    var even = 0
    var odd = 0
    for ((index, byte) in probe.withIndex()) {
        if (byte.toInt() == 0) {
            if (index % 2 == 0) even++ else odd++
        }
    }
    val dominant = maxOf(even, odd)
    if (dominant < 2 || dominant * 4 < probe.size) return null
    return if (odd >= even) {
        StandardCharsets.UTF_16LE
    } else {
        StandardCharsets.UTF_16BE
    }
}

private fun decodeStrictOrNull(
    bytes: ByteArray,
    charset: Charset,
): String? {
    val decoder = charset.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
    return try {
        decoder.decode(ByteBuffer.wrap(bytes)).toString()
    } catch (e: java.nio.charset.CharacterCodingException) {
        null
    }
}

/**
 * Chavanni csv_guard.py `decode_statement_text`: a UTF-8-marked
 * file is only ever read as UTF-8 (damaged bytes refused by
 * [decodeMarkedUtf8]); UTF-16 (BOM, or NUL-byte parity without one
 * - checked before UTF-8 because ASCII UTF-16 without a BOM is
 * legal NUL-interleaved UTF-8) decodes strictly; anything else is
 * strict UTF-8 with a Windows-1252 fallback, never replacement
 * characters garbling names.
 */
internal fun decodeStatementText(bytes: ByteArray, label: String): String {
    val text = decodeMarkedUtf8(bytes) ?: run {
        val bomCharset = when {
            bytes.size >= 2 &&
                (bytes[0].toInt() and 0xFF) == 0xFF &&
                (bytes[1].toInt() and 0xFF) == 0xFE ->
                StandardCharsets.UTF_16LE
            bytes.size >= 2 &&
                (bytes[0].toInt() and 0xFF) == 0xFE &&
                (bytes[1].toInt() and 0xFF) == 0xFF ->
                StandardCharsets.UTF_16BE
            else -> null
        }
        if (bomCharset != null) {
            decodeStrictOrNull(
                bytes.copyOfRange(2, bytes.size), bomCharset,
            ) ?: throw CsvException(
                "$label is not valid UTF-16 text. Save the file " +
                    "as UTF-8 and try again.",
            )
        } else {
            val utf16 = utf16WithoutBomEncoding(
                bytes.copyOfRange(0, minOf(bytes.size, 400)),
            )
            if (utf16 != null) {
                if (bytes.size % 2 != 0) {
                    throw CsvException(
                        "$label looks like truncated UTF-16 text. " +
                            "Save the file as UTF-8 and try again.",
                    )
                }
                decodeStrictOrNull(bytes, utf16) ?: throw CsvException(
                    "$label is not valid UTF-16 text. Save the file " +
                        "as UTF-8 and try again.",
                )
            } else {
                decodeStrictOrNull(bytes, StandardCharsets.UTF_8)
                    ?.removePrefix("\uFEFF")
                    ?: decodeStrictOrNull(
                        bytes, Charset.forName("windows-1252"),
                    )
                    ?: throw CsvException(
                        "$label is not valid UTF-8, UTF-16, or " +
                            "Windows-1252 text. Save the file as " +
                            "UTF-8 and try again.",
                    )
            }
        }
    }
    // csv_guard.py: a CR-only file's breaks become LF.
    return if ("\n" in text) text else text.replace('\r', '\n')
}

/**
 * Chavanni csv_guard.py `decode_head_text`: best-effort prefix
 * decode for format detection across UTF-16 (BOM or NUL parity),
 * UTF-8 and Windows-1252. Detection only, so a corrupt byte near
 * the top falls back to replacement characters: the file is still
 * claimed by its parser and refused clearly by the strict decode.
 */
internal fun decodeHeadText(
    bytes: ByteArray,
    maxBytes: Int = 32768,
): String {
    val chunk = bytes.copyOfRange(0, minOf(bytes.size, maxBytes))
    val text = when {
        chunk.size >= 3 &&
            (chunk[0].toInt() and 0xFF) == 0xEF &&
            (chunk[1].toInt() and 0xFF) == 0xBB &&
            (chunk[2].toInt() and 0xFF) == 0xBF ->
            // Windows-1252 would turn the mark into letters in
            // front of the first heading.
            String(chunk, StandardCharsets.UTF_8).removePrefix("\uFEFF")
        chunk.size >= 2 &&
            ((chunk[0].toInt() and 0xFF) == 0xFF &&
                (chunk[1].toInt() and 0xFF) == 0xFE ||
                (chunk[0].toInt() and 0xFF) == 0xFE &&
                (chunk[1].toInt() and 0xFF) == 0xFF) ->
            String(
                chunk.copyOfRange(0, chunk.size - chunk.size % 2),
                StandardCharsets.UTF_16,
            )
        else -> {
            val utf16 = utf16WithoutBomEncoding(
                chunk.copyOfRange(0, minOf(chunk.size, 400)),
            )
            if (utf16 != null) {
                String(
                    chunk.copyOfRange(0, chunk.size - chunk.size % 2),
                    utf16,
                )
            } else {
                // A multi-byte UTF-8 character cut by the head
                // limit is trimmed (up to 3 bytes), not misread
                // as Windows-1252.
                val maxTrim = if (bytes.size > maxBytes) {
                    minOf(3, maxOf(0, chunk.size - 1))
                } else {
                    0
                }
                var decoded: String? = null
                for (trim in 0..maxTrim) {
                    decoded = decodeStrictOrNull(
                        chunk.copyOfRange(0, chunk.size - trim),
                        StandardCharsets.UTF_8,
                    )?.removePrefix("\uFEFF")
                    if (decoded != null) break
                }
                decoded
                    ?: decodeStrictOrNull(
                        chunk, Charset.forName("windows-1252"),
                    )
                    ?: String(chunk, StandardCharsets.UTF_8)
                        .removePrefix("\uFEFF")
            }
        }
    }
    return if ("\n" in text) text else text.replace('\r', '\n')
}

/** Offset of the first byte that is not valid UTF-8, or -1. */
private fun firstInvalidUtf8Offset(bytes: ByteArray): Int {
    var i = 0
    while (i < bytes.size) {
        val b = bytes[i].toInt() and 0xFF
        val length = when {
            b < 0x80 -> 1
            b in 0xC2..0xDF -> 2
            b in 0xE0..0xEF -> 3
            b in 0xF0..0xF4 -> 4
            else -> return i
        }
        if (i + length > bytes.size) return i
        for (j in 1 until length) {
            val cont = bytes[i + j].toInt() and 0xFF
            if (cont !in 0x80..0xBF) return i
        }
        // Overlong / surrogate / out-of-range second-byte bounds.
        if (length > 1) {
            val second = bytes[i + 1].toInt() and 0xFF
            val bad = when (b) {
                0xE0 -> second < 0xA0
                0xED -> second > 0x9F
                0xF0 -> second < 0x90
                0xF4 -> second > 0x8F
                else -> false
            }
            if (bad) return i
        }
        i += length
    }
    return -1
}

data class CsvRow(
    /** 1-based physical line where the record starts. */
    val lineNumber: Int,
    val fields: List<String>,
    /**
     * Cells the record actually carried, before [CsvParser] padded a
     * short row to the modal width. Width validation (Chavanni
     * csv_guard `validate_csv_rows`) must see the original count:
     * padding first would hide a short merged row entirely.
     */
    val rawFieldCount: Int = fields.size,
)

data class CsvDocument(
    val rows: List<CsvRow>,
    val delimiter: Char,
    val encodingName: String,
    val warnings: List<String> = emptyList(),
) {
    /** First non-blank row, treated as the header by broker parsers. */
    val headerRow: CsvRow? get() = rows.firstOrNull { row -> row.fields.any { it.isNotBlank() } }

    /** Rows after [headerRow], blank rows removed. */
    val dataRows: List<CsvRow>
        get() {
            val header = headerRow ?: return emptyList()
            return rows.dropWhile { it !== header }.drop(1)
                .filter { row -> row.fields.any { it.isNotBlank() } }
        }
}

object CsvParser {
    const val MAX_BYTES: Int = 25 * 1024 * 1024
    const val MAX_ROWS: Int = 200_000
    const val MAX_FIELD_CHARS: Int = 64 * 1024
    const val MAX_FIELDS: Int = 10_000_000

    fun parse(
        bytes: ByteArray,
        strictColumnCount: Boolean = false,
        charset: Charset? = null,
    ): CsvDocument {
        if (bytes.size > MAX_BYTES) {
            throw CsvException("File too large for CSV import (${bytes.size} bytes, limit $MAX_BYTES)")
        }
        val (text, encoding, decodeWarnings) = decode(bytes, charset)
        return parseText(text, strictColumnCount, encoding, decodeWarnings)
    }

    fun parseText(
        text: String,
        strictColumnCount: Boolean = false,
        encodingName: String = "UTF-8",
        initialWarnings: List<String> = emptyList(),
    ): CsvDocument {
        if (text.contains('\u0000')) throw CsvException("File contains NUL bytes; not a text CSV")
        val clean = text.removePrefix("\uFEFF")
        val delimiter = detectDelimiter(clean)
        val rows = tokenize(clean, delimiter)
        if (rows.size > MAX_ROWS) throw CsvException("Too many rows (${rows.size}, limit $MAX_ROWS)")

        val warnings = initialWarnings.toMutableList()
        // Expected width is the modal row width, not the first row's: broker
        // exports often carry a one-cell title line above the real header.
        val expected = rows.filter { row -> row.fields.any { it.isNotBlank() } }
            .groupingBy { it.fields.size }.eachCount()
            .entries.maxWithOrNull(compareBy({ it.value }, { it.key }))?.key
        // Rows above the first modal-width row are preamble/title
        // lines (e.g. Zerodha "Tradebook for AB1234" above the
        // header): the tabular layer already warns "Skipped
        // preamble line", so a width warning here would double-
        // report a line that is not a data row at all. Pad them
        // silently; ragged rows at/after the header still warn.
        val firstModalIndex = if (expected == null) {
            -1
        } else {
            rows.indexOfFirst { row ->
                row.fields.size == expected &&
                    row.fields.any { it.isNotBlank() }
            }
        }
        val normalised = if (expected == null) {
            rows
        } else {
            rows.mapIndexed { index, row ->
                when {
                    row.fields.size == expected -> row
                    row.fields.all { it.isBlank() } -> row
                    strictColumnCount -> throw CsvException(
                        "Line ${row.lineNumber}: expected $expected columns, found ${row.fields.size}",
                    )
                    row.fields.size < expected -> {
                        if (index > firstModalIndex) {
                            warnings += "Line ${row.lineNumber}: ${row.fields.size} columns, " +
                                "expected $expected; missing cells treated as unknown"
                        }
                        row.copy(fields = row.fields + List(expected - row.fields.size) { "" })
                    }
                    else -> {
                        // Extra cells usually mean an unquoted comma in a name.
                        // Keep them (parsers read by header index) but warn.
                        if (index > firstModalIndex) {
                            warnings += "Line ${row.lineNumber}: ${row.fields.size} columns, " +
                                "expected $expected; extra cells kept"
                        }
                        row
                    }
                }
            }
        }
        return CsvDocument(normalised, delimiter, encodingName, warnings)
    }

    private data class Decoded(val text: String, val encoding: String, val warnings: List<String>)

    private fun decode(bytes: ByteArray, forced: Charset?): Decoded {
        if (forced != null) {
            return Decoded(String(bytes, forced), forced.name(), emptyList())
        }
        // UTF-32 BOMs first: FF FE is also the UTF-16LE BOM, and
        // reading UTF-32LE as UTF-16LE would interleave NULs.
        if (bytes.startsWith(0xFF, 0xFE, 0x00, 0x00) ||
            bytes.startsWith(0x00, 0x00, 0xFE, 0xFF)
        ) {
            throw CsvException(
                "File is UTF-32 text; re-save it as UTF-8 or UTF-16 CSV",
            )
        }
        // BOM sniffing: the BOM declares the encoding, so malformed
        // bytes under it are an error, not replacement characters.
        when {
            bytes.startsWith(0xEF, 0xBB, 0xBF) -> return Decoded(
                decodeMarkedUtf8(bytes)!!,
                "UTF-8", emptyList(),
            )
            bytes.startsWith(0xFF, 0xFE) -> return Decoded(
                decodeStrict(bytes, 2, StandardCharsets.UTF_16LE, "UTF-16LE"),
                "UTF-16LE", emptyList(),
            )
            bytes.startsWith(0xFE, 0xFF) -> return Decoded(
                decodeStrict(bytes, 2, StandardCharsets.UTF_16BE, "UTF-16BE"),
                "UTF-16BE", emptyList(),
            )
        }
        // UTF-16 without a BOM: ASCII-heavy CSV text has a NUL in
        // every second byte, all on the same side. That pattern
        // proves the encoding; guessing from a few NULs would not.
        sniffUtf16(bytes)?.let { charset ->
            val label = if (charset == StandardCharsets.UTF_16LE) {
                "UTF-16LE"
            } else {
                "UTF-16BE"
            }
            return Decoded(
                decodeStrict(bytes, 0, charset, label),
                label,
                listOf("File has no byte-order mark; decoded as $label " +
                    "from its NUL-byte pattern"),
            )
        }
        val strictUtf8 = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            Decoded(strictUtf8.decode(ByteBuffer.wrap(bytes)).toString(), "UTF-8", emptyList())
        } catch (e: java.nio.charset.CharacterCodingException) {
            Decoded(
                String(bytes, Charset.forName("windows-1252")),
                "windows-1252",
                listOf("File is not valid UTF-8; decoded as Windows-1252"),
            )
        }
    }

    private fun decodeStrict(
        bytes: ByteArray,
        offset: Int,
        charset: Charset,
        label: String,
    ): String {
        val decoder = charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            decoder.decode(
                ByteBuffer.wrap(bytes, offset, bytes.size - offset),
            ).toString()
        } catch (e: java.nio.charset.CharacterCodingException) {
            throw CsvException("File declares $label but is not valid $label text")
        }
    }

    /** UTF-16LE/BE when >=1/4 of sampled pairs have a NUL on one side only. */
    private fun sniffUtf16(bytes: ByteArray): Charset? {
        val sample = minOf(bytes.size, 4096)
        if (sample < 4) return null
        var evenNul = 0
        var oddNul = 0
        var i = 0
        while (i + 1 < sample) {
            if (bytes[i].toInt() == 0) evenNul++
            if (bytes[i + 1].toInt() == 0) oddNul++
            i += 2
        }
        val pairs = sample / 2
        return when {
            oddNul >= 2 && oddNul >= pairs / 4 && evenNul == 0 -> StandardCharsets.UTF_16LE
            evenNul >= 2 && evenNul >= pairs / 4 && oddNul == 0 -> StandardCharsets.UTF_16BE
            else -> null
        }
    }

    private fun ByteArray.startsWith(vararg prefix: Int): Boolean =
        size >= prefix.size && prefix.indices.all { (this[it].toInt() and 0xFF) == prefix[it] }

    private fun detectDelimiter(text: String): Char {
        // Score candidates over the first lines, not just line 1: a
        // title/preamble line ("Report; generated on ...") must not
        // outvote the tab/semicolon header and data rows below it.
        // A candidate scores by how many lines use it at least twice
        // (a real table row), then by total occurrences.
        val lines = text.lineSequence().filter { it.isNotBlank() }.take(15).toList()
        var best = ','
        var bestScore = 0 to 0
        for (candidate in listOf(',', '\t', ';', '|')) {
            var linesWith = 0
            var total = 0
            for (line in lines) {
                var inQuotes = false
                var count = 0
                for (ch in line) {
                    when {
                        ch == '"' -> inQuotes = !inQuotes
                        !inQuotes && ch == candidate -> count++
                    }
                }
                if (count >= 2) linesWith++
                total += count
            }
            val score = linesWith to total
            if (score.first > bestScore.first ||
                (score.first == bestScore.first && score.second > bestScore.second)
            ) {
                best = candidate
                bestScore = score
            }
        }
        return if (bestScore.second > 0) best else ','
    }

    /** `="1001"` (already unquoted once) -> `1001`; else unchanged. */
    private fun unwrapExcelText(value: String): String {
        val trimmed = value.trim()
        if (trimmed.length < 3 || !trimmed.startsWith("=\"") ||
            !trimmed.endsWith('"')
        ) {
            return value
        }
        val inner = trimmed.substring(2, trimmed.length - 1)
        // A lone quote inside means this was not one Excel text
        // formula; leave the cell exactly as printed.
        if (inner.replace("\"\"", "").contains('"')) return value
        return inner.replace("\"\"", "\"")
    }

    private fun tokenize(text: String, delimiter: Char): List<CsvRow> {
        val rows = mutableListOf<CsvRow>()
        var fields = mutableListOf<String>()
        val field = StringBuilder()
        var inQuotes = false
        var quotedField = false
        var afterQuote = false
        var totalFields = 0
        var line = 1
        var recordStartLine = 1
        var i = 0

        fun endField() {
            totalFields++
            if (totalFields > MAX_FIELDS) {
                throw CsvException("Too many cells (limit $MAX_FIELDS)")
            }
            if (field.length > MAX_FIELD_CHARS) {
                throw CsvException("Line $recordStartLine: field exceeds $MAX_FIELD_CHARS characters")
            }
            // Excel text formula kept as a quoted cell: "=""1001"""
            // is the text 1001 (Chavanni csv_guard.py
            // _unwrap_excel_text), not a formula to import literally.
            val rawField = field.toString()
            fields += if (quotedField) unwrapExcelText(rawField) else rawField
            field.setLength(0)
            quotedField = false
            afterQuote = false
        }

        fun endRecord() {
            endField()
            if (rows.size >= MAX_ROWS) {
                throw CsvException("Too many rows (limit $MAX_ROWS)")
            }
            rows += CsvRow(recordStartLine, fields.toList())
            fields = mutableListOf()
        }

        while (i < text.length) {
            val ch = text[i]
            if (inQuotes) {
                when {
                    ch == '"' && i + 1 < text.length && text[i + 1] == '"' -> {
                        field.append('"'); i += 2
                    }
                    ch == '"' -> {
                        inQuotes = false; afterQuote = true; i++
                    }
                    else -> {
                        if (ch == '\n') line++
                        field.append(ch); i++
                    }
                }
                continue
            }
            when {
                // Excel text formula, unquoted form: ="1001" and
                // ="a,b" are the text inside the quotes (Chavanni
                // csv_guard.py _unwrap_excel_text). Enter quoted
                // mode so a delimiter inside stays in the cell;
                // the closing quote then ends the field as usual.
                ch == '=' && !quotedField && !afterQuote &&
                    field.all { it == ' ' || it == '\t' } &&
                    i + 1 < text.length && text[i + 1] == '"' -> {
                    field.setLength(0)
                    inQuotes = true; quotedField = true; i += 2
                }
                // Excel/broker exports pad cells: ` "a,b" , c` is a
                // quoted field with surrounding spaces, not damage.
                ch == '"' && !quotedField && field.all { it == ' ' || it == '\t' } -> {
                    field.setLength(0)
                    inQuotes = true; quotedField = true; i++
                }
                ch == '"' -> throw CsvException("Line $line: unexpected quote inside unquoted field")
                afterQuote && (ch == ' ' || ch == '\t') -> i++
                afterQuote && ch != delimiter && ch != '\r' && ch != '\n' ->
                    throw CsvException("Line $line: unexpected text after closing quote")
                ch == delimiter -> {
                    endField(); i++
                }
                ch == '\r' || ch == '\n' -> {
                    if (ch == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++
                    i++; line++
                    endRecord()
                    recordStartLine = line
                }
                else -> {
                    field.append(ch); i++
                }
            }
        }
        if (inQuotes) throw CsvException("Line $recordStartLine: unterminated quoted field")
        if (field.isNotEmpty() || fields.isNotEmpty() || quotedField) endRecord()
        return rows
    }
}

/** csv_guard.py:17-19 `CSV_FIX_HELP`. */
internal const val CSV_FIX_HELP: String =
    "Open the file in Excel or LibreOffice, check that line, and save it as CSV or XLSX."

private val CSV_GUARD_DATE_TOKENS = setOf("date", "time", "timestamp", "datetime", "day")
private val CSV_GUARD_NUMBER_TOKENS = setOf(
    "qty", "quantity", "units", "unit", "shares", "share", "price", "rate", "nav",
    "amount", "value", "total", "fees", "fee", "brokerage", "commission", "charges",
    "charge", "stt", "gst", "stamp", "sebi", "dp", "cgst", "sgst", "igst", "cess",
    "id", "no", "number", "ref", "reference", "code",
)
private val CSV_GUARD_DATE_RE = Regex(
    """^(?:\d{4}[-/]\d{1,2}[-/]\d{1,2}(?:$|[T ])|""" +
        """\d{1,2}[./-]\d{1,2}[./-]\d{2,4}$|""" +
        """\d{1,2}[- /][A-Za-z]{3,9}[- /]\d{2,4}$|""" +
        """[A-Za-z]{3,9}\s+\d{1,2},?\s+\d{2,4}$)""",
)
private val CSV_GUARD_PAN_RE = Regex("""^[A-Z]{5}[0-9]{4}[A-Z]$""")
private val CSV_GUARD_ISIN_RE = Regex("""^[A-Z]{2}[A-Z0-9]{9}[0-9]$""")

/** csv_guard.py:336-343 `_heading_kind`: "date", "number" or null. */
private fun csvGuardHeadingKind(heading: String): String? {
    val tokens = unicodeWords(heading).toSet()
    return when {
        tokens.any { it in CSV_GUARD_DATE_TOKENS } -> "date"
        tokens.any { it in CSV_GUARD_NUMBER_TOKENS } -> "number"
        else -> null
    }
}

private fun csvGuardLooksLikeNumber(text: String): Boolean {
    val cleaned = text.replace(",", "").trim()
    if (cleaned.isEmpty()) return false
    return try {
        java.math.BigDecimal(cleaned.replace("_", ""))
        true
    } catch (e: NumberFormatException) {
        false
    }
}

/**
 * csv_guard.py:384-419 `_short_row_looks_like_merged_data`: a short
 * row is damaged only if a cell holds a whole row or several data
 * fields (a quoted cell swallowing the delimiters). A short footer
 * note is not.
 */
private fun csvGuardShortRowLooksMerged(
    texts: List<String>,
    headingCells: List<String>,
    delimiter: Char,
): Boolean {
    if (texts.none { delimiter in it || '\n' in it || '\r' in it }) return false
    val parts = mutableListOf<String>()
    for (cell in texts) {
        val normalized = cell.replace("\r\n", "\n").replace('\r', '\n')
        for (line in normalized.split('\n')) {
            parts += line.split(delimiter)
        }
    }
    val stripped = parts.map { it.trim() }
    if (stripped.any {
            it.isNotEmpty() &&
                (CSV_GUARD_ISIN_RE.matches(it) || CSV_GUARD_PAN_RE.matches(it))
        }
    ) {
        return true
    }
    if (stripped.size != headingCells.size) return false
    val kinds = headingCells.map(::csvGuardHeadingKind)
    val hasDate = stripped.indices.any { idx ->
        stripped[idx].isNotEmpty() && kinds[idx] == "date" &&
            CSV_GUARD_DATE_RE.containsMatchIn(stripped[idx])
    }
    val hasNumber = stripped.indices.any { idx ->
        stripped[idx].isNotEmpty() && kinds[idx] == "number" &&
            csvGuardLooksLikeNumber(stripped[idx])
    }
    if (hasDate && hasNumber) return true
    return stripped.any {
        it.isNotEmpty() && CSV_GUARD_DATE_RE.containsMatchIn(it)
    } && hasNumber
}

/**
 * csv_guard.py:531-626 `validate_csv_rows`, the row-width subset:
 * a data row with filled cells beyond the heading width (an
 * unquoted grouping comma shifting every later column is the
 * classic cause) refuses the file, and so does a short row whose
 * cells hold a merged whole row. Extra *blank* cells and short
 * footer notes pass, as in Chavanni. Heading-quote / multiline
 * heading checks are not ported here (Homefolio's tokenizer
 * already refuses stray quotes outright).
 */
internal fun validateCsvRowWidths(
    headingCells: List<String>,
    rows: List<CsvRow>,
    label: String,
    delimiter: Char = ',',
) {
    val width = headingCells.size
    if (width == 0) return
    for (row in rows) {
        val texts = row.fields
        if (texts.drop(width).any { it.isNotBlank() }) {
            throw CsvException(
                "$label line ${row.lineNumber}: this row has more filled " +
                    "cells than the heading row. $CSV_FIX_HELP",
            )
        }
        if (row.rawFieldCount < width &&
            csvGuardShortRowLooksMerged(
                texts.take(row.rawFieldCount), headingCells, delimiter,
            )
        ) {
            throw CsvException(
                "$label line ${row.lineNumber}: this row has fewer cells " +
                    "than the heading row. $CSV_FIX_HELP",
            )
        }
    }
}
