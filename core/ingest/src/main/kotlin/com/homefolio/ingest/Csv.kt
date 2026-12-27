package com.homefolio.ingest

import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/**
 * Strict CSV reader (RFC 4180 core):
 *  - quoted fields, `""` escapes, embedded commas/newlines inside quotes
 *  - CRLF, LF or CR record separators
 *  - BOM-aware decoding: UTF-8 / UTF-16LE / UTF-16BE; otherwise strict
 *    UTF-8 with a Windows-1252 fallback (common in Indian broker exports),
 *    reported as a warning rather than silently mangling text
 *  - unterminated quotes, stray quotes and NUL bytes are hard errors
 *    ([CsvException]) — a silently mis-parsed money file is worse than a
 *    rejected one
 *  - ragged rows are errors in strict mode, padded-with-warning otherwise
 *  - size/row caps so a hostile or accidental huge file fails fast
 *
 * The delimiter is a comma unless the first record clearly uses tabs or
 * semicolons (some exports do); the choice is reported in [CsvDocument].
 */

class CsvException(message: String) : Exception(maskPansInText(message))

data class CsvRow(
    /** 1-based physical line where the record starts. */
    val lineNumber: Int,
    val fields: List<String>,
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
        val normalised = if (expected == null) {
            rows
        } else {
            rows.map { row ->
                when {
                    row.fields.size == expected -> row
                    row.fields.all { it.isBlank() } -> row
                    strictColumnCount -> throw CsvException(
                        "Line ${row.lineNumber}: expected $expected columns, found ${row.fields.size}",
                    )
                    row.fields.size < expected -> {
                        warnings += "Line ${row.lineNumber}: ${row.fields.size} columns, " +
                            "expected $expected; missing cells treated as unknown"
                        row.copy(fields = row.fields + List(expected - row.fields.size) { "" })
                    }
                    else -> {
                        // Extra cells usually mean an unquoted comma in a name.
                        // Keep them (parsers read by header index) but warn.
                        warnings += "Line ${row.lineNumber}: ${row.fields.size} columns, " +
                            "expected $expected; extra cells kept"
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
        // BOM sniffing first.
        when {
            bytes.startsWith(0xEF, 0xBB, 0xBF) ->
                return Decoded(String(bytes, 3, bytes.size - 3, StandardCharsets.UTF_8), "UTF-8", emptyList())
            bytes.startsWith(0xFF, 0xFE) ->
                return Decoded(String(bytes, 2, bytes.size - 2, StandardCharsets.UTF_16LE), "UTF-16LE", emptyList())
            bytes.startsWith(0xFE, 0xFF) ->
                return Decoded(String(bytes, 2, bytes.size - 2, StandardCharsets.UTF_16BE), "UTF-16BE", emptyList())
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
        for (candidate in listOf(',', '\t', ';')) {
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
            fields += field.toString()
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
