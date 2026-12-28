package com.homefolio.ingest

import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.time.LocalDate
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Minimal pure-JVM XLSX reader (ZIP + XML from the JDK; no POI dependency).
 *
 * Supports what broker exports actually use: shared strings, inline
 * strings, numbers, booleans, blank cells, multiple sheets, and Excel
 * serial dates (via styles.xml number formats). Formulas are read as their
 * cached value when present; a formula with no cached value becomes blank
 * (unknown = null downstream) with a warning. Legacy .xls (BIFF) is not
 * supported and is rejected explicitly.
 *
 * XML parsing is hardened against XXE (DOCTYPE/external entities off) and
 * zip entry count/size are capped.
 */

data class SpreadsheetSheet(
    val name: String,
    /** Row-major cell text; missing cells are "". Row 1 is index 0. */
    val rows: List<List<String>>,
    val hidden: Boolean = false,
)

data class Spreadsheet(
    val sheets: List<SpreadsheetSheet>,
    val warnings: List<String> = emptyList(),
)

interface SpreadsheetReader {
    fun read(bytes: ByteArray): Spreadsheet
}

class XlsxException(message: String) : Exception(maskPansInText(message))

object ZipXmlXlsxReader : SpreadsheetReader {
    private const val MAX_ENTRIES = 200
    private const val MAX_ENTRY_BYTES = 50 * 1024 * 1024
    private const val MAX_TOTAL_BYTES = 100 * 1024 * 1024
    private const val MAX_ROWS = 200_000
    private const val MAX_CELLS = 5_000_000
    private const val MAX_COLUMN = 16_383 // XFD, Excel's last column

    override fun read(bytes: ByteArray): Spreadsheet {
        if (bytes.size < 4 || bytes[0] != 'P'.code.toByte() || bytes[1] != 'K'.code.toByte()) {
            throw XlsxException("Not an XLSX file (missing ZIP signature); legacy .xls is not supported")
        }
        val entries = unzip(bytes)
        val warnings = mutableListOf<String>()

        val sharedStrings = entries["xl/sharedStrings.xml"]?.let { parseSharedStrings(it) } ?: emptyList()
        val dateStyleIndexes = entries["xl/styles.xml"]?.let { parseDateStyles(it) } ?: emptySet()

        val workbook = entries["xl/workbook.xml"]
            ?: throw XlsxException("XLSX is missing xl/workbook.xml")
        val (sheetRefs, date1904) =
            parseWorkbookSheets(workbook, entries["xl/_rels/workbook.xml.rels"])
        if (sheetRefs.isEmpty()) throw XlsxException("XLSX workbook declares no sheets")

        val sheets = sheetRefs.map { ref ->
            val xml = entries[ref.path] ?: entries.entries
                .firstOrNull { it.key.endsWith(ref.path.substringAfterLast('/')) }?.value
                ?: throw XlsxException("XLSX sheet '${ref.name}' is missing (${ref.path})")
            SpreadsheetSheet(
                maskPansInText(ref.name),
                parseSheet(xml, sharedStrings, dateStyleIndexes, warnings, date1904),
                hidden = ref.hidden,
            )
        }
        return Spreadsheet(sheets, warnings)
    }

    private fun unzip(bytes: ByteArray): Map<String, ByteArray> {
        val entries = mutableMapOf<String, ByteArray>()
        var total = 0L
        val buffer = ByteArray(8192)
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var entry = zip.nextEntry
            var count = 0
            while (entry != null) {
                count++
                if (count > MAX_ENTRIES) throw XlsxException("XLSX has too many entries (limit $MAX_ENTRIES)")
                if (!entry.isDirectory) {
                    val name = entry.name.trimStart('/')
                    val keep = name == "xl/workbook.xml" || name == "xl/_rels/workbook.xml.rels" ||
                        name == "xl/sharedStrings.xml" || name == "xl/styles.xml" ||
                        (name.startsWith("xl/worksheets/") && name.endsWith(".xml"))
                    val out = if (keep) java.io.ByteArrayOutputStream() else null
                    var entryBytes = 0L
                    while (true) {
                        val n = zip.read(buffer)
                        if (n <= 0) break
                        entryBytes += n
                        if (entryBytes > MAX_ENTRY_BYTES) {
                            throw XlsxException("XLSX entry ${entry.name} too large (limit $MAX_ENTRY_BYTES bytes)")
                        }
                        total += n
                        if (total > MAX_TOTAL_BYTES) {
                            throw XlsxException("XLSX uncompressed size exceeds limit")
                        }
                        out?.write(buffer, 0, n)
                    }
                    if (out != null) {
                        // A duplicated part (two workbook.xml entries)
                        // is ambiguous about which one is authoritative.
                        if (entries.put(name, out.toByteArray()) != null) {
                            throw XlsxException("XLSX contains a duplicate entry: $name")
                        }
                    }
                }
                entry = zip.nextEntry
            }
        }
        return entries
    }

    private fun parseXml(bytes: ByteArray): Document {
        // Explicit DOCTYPE / ENTITY check so XXE is blocked even on Android's
        // Harmony XML parser, which does not support Xerces' disallow-doctype-decl.
        val charset = when {
            bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() -> Charsets.UTF_16BE
            bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() -> Charsets.UTF_16LE
            else -> Charsets.UTF_8
        }
        val text = String(bytes, charset)
        if (text.contains("<!DOCTYPE", ignoreCase = true) ||
            text.contains("<!ENTITY", ignoreCase = true)
        ) {
            throw XlsxException("XML DOCTYPE/ENTITY declarations are not allowed inside XLSX")
        }
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { isXIncludeAware = false }
            isExpandEntityReferences = false
        }
        return try {
            val builder = factory.newDocumentBuilder()
            builder.setEntityResolver { _, _ ->
                throw org.xml.sax.SAXException("External entities are not allowed")
            }
            builder.parse(ByteArrayInputStream(bytes))
        } catch (e: XlsxException) {
            throw e
        } catch (e: Exception) {
            throw XlsxException("Malformed XML inside XLSX: ${e.message}")
        }
    }

    private fun Element.children(tag: String): List<Element> {
        val result = mutableListOf<Element>()
        val nodes = getElementsByTagNameNS("*", tag)
        for (i in 0 until nodes.length) result += nodes.item(i) as Element
        return result
    }

    private fun Element.firstChildText(tag: String): String? {
        val nodes = getElementsByTagNameNS("*", tag)
        return if (nodes.length == 0) null else nodes.item(0).textContent
    }

    private fun parseSharedStrings(bytes: ByteArray): List<String> {
        val document = parseXml(bytes)
        return document.documentElement.children("si").map { si ->
            // Rich text splits a string over several <t> runs.
            si.children("t").joinToString("") { it.textContent }
        }
    }

    /** Indexes into cellXfs whose number format is a date. */
    private fun parseDateStyles(bytes: ByteArray): Set<Int> {
        val document = parseXml(bytes)
        val customFormats = mutableMapOf<String, String>()
        document.documentElement.children("numFmt").forEach { fmt ->
            customFormats[fmt.getAttribute("numFmtId")] = fmt.getAttribute("formatCode")
        }
        val builtInDateIds = (14..22).map { it.toString() }.toSet() + setOf("45", "46", "47")
        val cellXfs = document.documentElement.children("cellXfs").firstOrNull() ?: return emptySet()
        val result = mutableSetOf<Int>()
        cellXfs.children("xf").forEachIndexed { index, xf ->
            val formatId = xf.getAttribute("numFmtId")
            val custom = customFormats[formatId]?.lowercase()
            val isDate = formatId in builtInDateIds ||
                (custom != null && ("yyyy" in custom || "yy" in custom) &&
                    ("dd" in custom || "mm" in custom))
            if (isDate) result += index
        }
        return result
    }

    private data class SheetRef(val name: String, val path: String, val hidden: Boolean)

    private fun parseWorkbookSheets(
        workbookXml: ByteArray,
        relsXml: ByteArray?,
    ): Pair<List<SheetRef>, Boolean> {
        val relationships = mutableMapOf<String, String>()
        if (relsXml != null) {
            parseXml(relsXml).documentElement.children("Relationship").forEach { rel ->
                relationships[rel.getAttribute("Id")] = rel.getAttribute("Target")
            }
        }
        val document = parseXml(workbookXml)
        // 1904 date system (old Mac Excel): serials are 1,462 days
        // behind the 1900 system; ignoring it shifts every date ~4y.
        val date1904 = document.documentElement.children("workbookPr")
            .firstOrNull()?.getAttribute("date1904")
            ?.lowercase() in setOf("1", "true")
        val refs = document.documentElement.children("sheet").mapIndexed { index, sheet ->
            val name = sheet.getAttribute("name").ifEmpty { "Sheet${index + 1}" }
            val relId = sheet.getAttributeNS(
                "http://schemas.openxmlformats.org/officeDocument/2006/relationships", "id",
            ).ifEmpty { sheet.getAttribute("r:id") }
            val target = relationships[relId] ?: "worksheets/sheet${index + 1}.xml"
            val path = when {
                target.startsWith("/") -> target.trimStart('/')
                target.startsWith("xl/") -> target
                else -> "xl/$target"
            }
            SheetRef(
                name = name,
                path = path.replace("xl/xl/", "xl/"),
                hidden = sheet.getAttribute("state").lowercase() in setOf("hidden", "veryhidden"),
            )
        }
        return refs to date1904
    }

    private fun parseSheet(
        xml: ByteArray,
        sharedStrings: List<String>,
        dateStyleIndexes: Set<Int>,
        warnings: MutableList<String>,
        date1904: Boolean = false,
    ): List<List<String>> {
        val document = parseXml(xml)
        val rows = mutableListOf<List<String>>()
        var cellCount = 0
        for (rowElement in document.documentElement.children("row")) {
            if (rows.size >= MAX_ROWS) {
                throw XlsxException("XLSX sheet has too many rows (limit $MAX_ROWS)")
            }
            val cells = mutableMapOf<Int, String>()
            var maxColumn = -1
            for (cell in rowElement.children("c")) {
                cellCount++
                if (cellCount > MAX_CELLS) {
                    throw XlsxException("XLSX sheet has too many cells (limit $MAX_CELLS)")
                }
                val ref = cell.getAttribute("r")
                val column = if (ref.isNullOrBlank()) maxColumn + 1 else columnIndex(ref)
                if (column < 0) continue
                // A crafted ref like ZZZZZZ1 must not allocate a
                // hundred-million-cell row list.
                if (column > MAX_COLUMN) {
                    throw XlsxException("XLSX cell reference out of range: $ref")
                }
                maxColumn = maxOf(maxColumn, column)
                cells[column] = cellValue(cell, sharedStrings, dateStyleIndexes, warnings, date1904)
            }
            rows += List(maxColumn + 1) { cells[it] ?: "" }
        }
        return rows
    }

    private fun cellValue(
        cell: Element,
        sharedStrings: List<String>,
        dateStyleIndexes: Set<Int>,
        warnings: MutableList<String>,
        date1904: Boolean = false,
    ): String {
        val type = cell.getAttribute("t")
        if (type == "inlineStr") {
            return cell.children("t").joinToString("") { it.textContent }
        }
        val raw = cell.firstChildText("v")?.trim()
        if (raw.isNullOrEmpty()) {
            if (cell.firstChildText("f") != null) {
                warnings += "Formula cell ${cell.getAttribute("r")} has no cached value; treated as unknown"
            }
            return ""
        }
        return when (type) {
            "s" -> sharedStrings.getOrNull(raw.toIntOrNull() ?: -1) ?: run {
                warnings += "Shared-string index $raw out of range; cell treated as unknown"
                ""
            }
            "b" -> if (raw == "1" || raw.equals("true", ignoreCase = true)) "TRUE" else "FALSE"
            "str" -> raw
            "e" -> {
                warnings += "Error cell ${cell.getAttribute("r")} ($raw) treated as unknown"
                ""
            }
            else -> {
                val styleIndex = cell.getAttribute("s").toIntOrNull()
                val serial = raw.toDoubleOrNull()
                if (styleIndex != null && styleIndex in dateStyleIndexes && serial != null) {
                    excelSerialToDate(serial, date1904)?.toString() ?: raw
                } else {
                    // Normalise 10.0 -> "10" so downstream parsing/fingerprints agree.
                    parseDecimal(raw)?.stripTrailingZeros()?.toPlainString() ?: raw
                }
            }
        }
    }

    /**
     * Excel serial to date. 1900 system includes its fictitious
     * 1900-02-29; 1904 system counts from 1904-01-01 (serial 0).
     */
    internal fun excelSerialToDate(serial: Double, date1904: Boolean = false): LocalDate? {
        if (date1904) {
            if (serial < 0 || serial > 2957003) return null
            return LocalDate.of(1904, 1, 1).plusDays(serial.toLong())
        }
        if (serial < 1 || serial > 2958465) return null
        val days = serial.toLong()
        // Serial 1 = 1900-01-01; serials after 59 are shifted by the fake
        // leap day, so the epoch offset differs either side of it.
        val epoch = if (days <= 59) LocalDate.of(1899, 12, 31) else LocalDate.of(1899, 12, 30)
        return epoch.plusDays(days)
    }

    private fun columnIndex(cellRef: String): Int {
        var index = 0
        var seenLetter = false
        for (ch in cellRef) {
            if (ch.isLetter()) {
                seenLetter = true
                // More than 3 letters is beyond XFD; bail out before
                // the multiplication can overflow into a valid column.
                if (index > MAX_COLUMN) return MAX_COLUMN + 1
                index = index * 26 + (ch.uppercaseChar() - 'A' + 1)
            } else {
                break
            }
        }
        return if (seenLetter) index - 1 else -1
    }
}

/**
 * XLSX -> tabular -> broker parser. Picks the sheet whose header row best
 * matches a known format (exports often add a cover/summary sheet first).
 */
object XlsxImport {
    fun parse(
        bytes: ByteArray,
        reader: SpreadsheetReader = ZipXmlXlsxReader,
        forced: TabularParser? = null,
    ): ParseResult {
        val spreadsheet = reader.read(bytes)
        var best: Triple<TabularData, TabularParser, Double>? = null
        var bestSheetName: String? = null
        var bestPreambleRows = 0
        var bestPreamble: List<List<String>> = emptyList()
        val visibleSheets = spreadsheet.sheets.filter { !it.hidden }
        val candidateSheets = visibleSheets.ifEmpty { spreadsheet.sheets }
        for (sheet in candidateSheets) {
            val nonBlank = sheet.rows.withIndex().filter { (_, row) -> row.any { it.isNotBlank() } }
            // Header may not be row 1 (title lines); try the first 15 rows.
            for ((headerIndex, header) in nonBlank.take(15)) {
                val parser = forced ?: TabularParsers.detect(header)
                val confidence = parser.headerConfidence(header)
                if (best == null || confidence > best.third) {
                    bestSheetName = sheet.name
                    bestPreambleRows = nonBlank.count { it.index < headerIndex }
                    bestPreamble = nonBlank.filter { it.index < headerIndex }
                        .map { it.value }
                    val (preamblePan, preambleAccount) =
                        extractPreambleIdentity(bestPreamble)
                    val data = TabularData(
                        headers = header.map { it.trim() }
                            .dropLastWhile { it.isEmpty() },
                        rows = nonBlank.dropWhile { it.index <= headerIndex }
                            .map { (index, row) -> TabularRow(index + 1, row) },
                        warnings = spreadsheet.warnings +
                            "Sheet '${maskPansInText(sheet.name)}' used for import",
                        preamblePanMasked = preamblePan,
                        preambleAccountMasked = preambleAccount,
                    )
                    best = Triple(data, parser, confidence)
                }
            }
        }
        val (data, parser, confidence) = best
            ?: throw XlsxException("XLSX contains no readable rows")
        val result = parser.parse(data)
        val extraWarnings = mutableListOf<String>()
        if (confidence < 0.4) {
            extraWarnings +=
                "Spreadsheet headers only weakly match ${parser.source}; verify the format in review"
        }
        if (bestPreambleRows > 0) {
            extraWarnings += "$bestPreambleRows row(s) above the header in sheet " +
                "'${maskPansInText(bestSheetName.orEmpty())}' were not imported"
        }
        // Other sheets with content are not imported; say so instead of
        // silently dropping a second data sheet (equity + F&O exports).
        val otherSheets = spreadsheet.sheets.filter { sheet ->
            sheet.name != bestSheetName && sheet.rows.any { row -> row.any { it.isNotBlank() } }
        }
        if (otherSheets.isNotEmpty()) {
            extraWarnings += "Only sheet '${maskPansInText(bestSheetName.orEmpty())}' was imported; " +
                "sheet(s) ${otherSheets.joinToString { "'${maskPansInText(it.name)}'" }} " +
                "were not imported - import them separately if they hold transactions"
        }
        return if (extraWarnings.isEmpty()) {
            result
        } else {
            result.copy(warnings = result.warnings + extraWarnings)
        }
    }
}
