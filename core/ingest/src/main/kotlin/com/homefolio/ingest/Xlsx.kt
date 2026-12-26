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
        val sheetRefs = parseWorkbookSheets(workbook, entries["xl/_rels/workbook.xml.rels"])
        if (sheetRefs.isEmpty()) throw XlsxException("XLSX workbook declares no sheets")

        val sheets = sheetRefs.map { (name, path) ->
            val xml = entries[path] ?: entries.entries
                .firstOrNull { it.key.endsWith(path.substringAfterLast('/')) }?.value
                ?: throw XlsxException("XLSX sheet '$name' is missing ($path)")
            SpreadsheetSheet(name, parseSheet(xml, sharedStrings, dateStyleIndexes, warnings))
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
                        entries[name] = out.toByteArray()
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

    private fun parseWorkbookSheets(workbookXml: ByteArray, relsXml: ByteArray?): List<Pair<String, String>> {
        val relationships = mutableMapOf<String, String>()
        if (relsXml != null) {
            parseXml(relsXml).documentElement.children("Relationship").forEach { rel ->
                relationships[rel.getAttribute("Id")] = rel.getAttribute("Target")
            }
        }
        val document = parseXml(workbookXml)
        return document.documentElement.children("sheet").mapIndexed { index, sheet ->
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
            name to path.replace("xl/xl/", "xl/")
        }
    }

    private fun parseSheet(
        xml: ByteArray,
        sharedStrings: List<String>,
        dateStyleIndexes: Set<Int>,
        warnings: MutableList<String>,
    ): List<List<String>> {
        val document = parseXml(xml)
        val rows = mutableListOf<List<String>>()
        for (rowElement in document.documentElement.children("row")) {
            val cells = mutableMapOf<Int, String>()
            var maxColumn = -1
            for (cell in rowElement.children("c")) {
                val ref = cell.getAttribute("r")
                val column = if (ref.isNullOrBlank()) maxColumn + 1 else columnIndex(ref)
                if (column < 0) continue
                maxColumn = maxOf(maxColumn, column)
                cells[column] = cellValue(cell, sharedStrings, dateStyleIndexes, warnings)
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
            "s" -> sharedStrings.getOrNull(raw.toIntOrNull() ?: -1) ?: ""
            "b" -> if (raw == "1" || raw.equals("true", ignoreCase = true)) "TRUE" else "FALSE"
            "str", "e" -> if (type == "e") "" else raw
            else -> {
                val styleIndex = cell.getAttribute("s").toIntOrNull()
                val serial = raw.toDoubleOrNull()
                if (styleIndex != null && styleIndex in dateStyleIndexes && serial != null) {
                    excelSerialToDate(serial)?.toString() ?: raw
                } else {
                    // Normalise 10.0 -> "10" so downstream parsing/fingerprints agree.
                    parseDecimal(raw)?.stripTrailingZeros()?.toPlainString() ?: raw
                }
            }
        }
    }

    /** Excel serial (1900 system, incl. its fictitious 1900-02-29) to date. */
    internal fun excelSerialToDate(serial: Double): LocalDate? {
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
        for (sheet in spreadsheet.sheets) {
            val nonBlank = sheet.rows.withIndex().filter { (_, row) -> row.any { it.isNotBlank() } }
            // Header may not be row 1 (title lines); try the first 15 rows.
            for ((headerIndex, header) in nonBlank.take(15)) {
                val parser = forced ?: TabularParsers.detect(header)
                val confidence = parser.headerConfidence(header)
                if (best == null || confidence > best.third) {
                    val data = TabularData(
                        headers = header.map { it.trim() },
                        rows = nonBlank.dropWhile { it.index <= headerIndex }
                            .map { (index, row) -> TabularRow(index + 1, row) },
                        warnings = spreadsheet.warnings +
                            "Sheet '${maskPansInText(sheet.name)}' used for import",
                    )
                    best = Triple(data, parser, confidence)
                }
            }
        }
        val (data, parser, confidence) = best
            ?: throw XlsxException("XLSX contains no readable rows")
        val result = parser.parse(data)
        return if (confidence < 0.4) {
            result.copy(
                warnings = result.warnings +
                    "Spreadsheet headers only weakly match ${parser.source}; verify the format in review",
            )
        } else {
            result
        }
    }
}
