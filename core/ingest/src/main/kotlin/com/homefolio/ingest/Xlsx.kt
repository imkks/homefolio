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

open class XlsxException(message: String) : Exception(maskPansInText(message))

/** One sheet a user can choose, as Chavanni's sheet question lists them. */
data class SpreadsheetSheetInfo(
    val name: String,
    val hidden: Boolean,
    val hasContent: Boolean,
)

/**
 * The workbook has more than one sheet that could be the statement
 * (or only hidden sheets): Chavanni asks which sheet to read
 * (`mapped.py` analyze_mapping sheet_question) instead of guessing.
 * [sheets] is what the UI should offer; retry with
 * `XlsxImport.parse(..., selectedSheet = name)`.
 */
class SheetChoiceRequiredException(
    val sheets: List<SpreadsheetSheetInfo>,
    message: String,
) : XlsxException(message)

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
        val duplicateNames = sheetRefs.map { it.name.lowercase() }
            .groupingBy { it }.eachCount().filterValues { it > 1 }.keys
        if (duplicateNames.isNotEmpty()) {
            throw XlsxException(
                "XLSX workbook declares duplicate sheet name(s): " +
                    duplicateNames.joinToString(),
            )
        }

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

    /**
     * Rich-text runs under [element], excluding phonetic guides:
     * `<rPh><t>…</t></rPh>` is pronunciation help (openpyxl does
     * not include it in the cell value), and joining every
     * descendant <t> duplicated it into names/symbols.
     */
    private fun Element.richText(): String {
        val out = StringBuilder()
        fun walk(node: org.w3c.dom.Node) {
            if (node is Element) {
                when (node.localName ?: node.tagName) {
                    "rPh" -> return
                    "t" -> {
                        out.append(node.textContent)
                        return
                    }
                }
            }
            val children = node.childNodes
            for (i in 0 until children.length) walk(children.item(i))
        }
        walk(this)
        return out.toString()
    }

    private fun parseSharedStrings(bytes: ByteArray): List<String> {
        val document = parseXml(bytes)
        return document.documentElement.children("si").map { si ->
            // Rich text splits a string over several <t> runs.
            si.richText()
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
        // Keyed by Excel row number (r attribute): sheetData omits
        // blank rows, and compacting them would shift every later
        // row number away from what the user sees in Excel
        // (Chavanni enumerates iter_rows with real row numbers).
        val byRow = mutableMapOf<Int, List<String>>()
        var cellCount = 0
        var formulaWithoutValue = 0
        var nextRow = 1
        for (rowElement in document.documentElement.children("row")) {
            val rowNumber = rowElement.getAttribute("r").toIntOrNull() ?: nextRow
            if (rowNumber < 1 || rowNumber > MAX_ROWS) {
                throw XlsxException(
                    "XLSX row number out of range: $rowNumber (limit $MAX_ROWS)",
                )
            }
            nextRow = rowNumber + 1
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
                val cellText = cellValue(
                    cell, sharedStrings, dateStyleIndexes, warnings, date1904,
                )
                if (cellText.formulaWithoutValue) formulaWithoutValue++
                cells[column] = cellText.text
            }
            byRow[rowNumber] = List(maxColumn + 1) { cells[it] ?: "" }
        }
        if (formulaWithoutValue > 0) {
            // One notice per sheet, as Chavanni's formula_notice
            // (mapped_columns.py _read_xlsx_local), not one per cell.
            warnings += "This sheet has $formulaWithoutValue formula cell" +
                (if (formulaWithoutValue == 1) "" else "s") +
                " without a saved value; those cells were read as blank."
        }
        val last = byRow.keys.maxOrNull() ?: return emptyList()
        return List(last) { byRow[it + 1] ?: emptyList() }
    }

    private data class CellText(
        val text: String,
        val formulaWithoutValue: Boolean = false,
    )

    private fun cellValue(
        cell: Element,
        sharedStrings: List<String>,
        dateStyleIndexes: Set<Int>,
        warnings: MutableList<String>,
        date1904: Boolean = false,
    ): CellText {
        val type = cell.getAttribute("t")
        if (type == "inlineStr") {
            return CellText(cell.richText())
        }
        val raw = cell.firstChildText("v")?.trim()
        if (raw.isNullOrEmpty()) {
            return CellText("", formulaWithoutValue = cell.firstChildText("f") != null)
        }
        return CellText(when (type) {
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
                    // Keep the time fraction (openpyxl returns a
                    // datetime): execution time orders same-day
                    // trades and must not be silently dropped.
                    excelSerialToDate(serial, date1904)?.let { date ->
                        val seconds = Math.round(
                            (serial - serial.toLong()) * 86_400.0,
                        )
                        if (seconds in 1 until 86_400) {
                            "%s %02d:%02d:%02d".format(
                                date, seconds / 3600,
                                (seconds % 3600) / 60, seconds % 60,
                            )
                        } else {
                            date.toString()
                        }
                    } ?: raw
                } else {
                    // Normalise 10.0 -> "10" so downstream parsing/fingerprints agree.
                    parseDecimal(raw)?.stripTrailingZeros()?.toPlainString() ?: raw
                }
            }
        })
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
 * XLSX -> tabular -> broker parser.
 *
 * Sheet choice follows Chavanni's column mapper (`mapped.py`
 * analyze_mapping/parse_mapped, `mapped_columns.py`
 * _read_xlsx_local): a hidden sheet is read only when the user
 * chose it by name, and when no broker format fits and several
 * visible sheets could be the statement, the sheet is a question
 * ([SheetChoiceRequiredException]), never a guess. A single
 * visible content sheet, or a sheet whose headers confidently
 * match a broker format, imports directly and any other content
 * sheets are named in a warning instead of silently dropped.
 */
object XlsxImport {

    /** Sheets the UI can offer, in workbook order. */
    fun sheetChoices(
        bytes: ByteArray,
        reader: SpreadsheetReader = ZipXmlXlsxReader,
    ): List<SpreadsheetSheetInfo> = reader.read(bytes).sheets.map { sheet ->
        SpreadsheetSheetInfo(
            name = sheet.name,
            hidden = sheet.hidden,
            hasContent = sheet.rows.any { row -> row.any { it.isNotBlank() } },
        )
    }

    fun parse(
        bytes: ByteArray,
        reader: SpreadsheetReader = ZipXmlXlsxReader,
        forced: TabularParser? = null,
        selectedSheet: String? = null,
        requireSheetChoice: Boolean = false,
        fileName: String? = null,
    ): ParseResult {
        val spreadsheet = reader.read(bytes)
        val infos = spreadsheet.sheets.map { sheet ->
            SpreadsheetSheetInfo(
                name = sheet.name,
                hidden = sheet.hidden,
                hasContent = sheet.rows.any { row -> row.any { it.isNotBlank() } },
            )
        }
        // Zerodha tradebook workbook (zerodha.py:293-351,504-640):
        // scan ALL sheets, hidden included, for the first
        // canonical tradebook header per sheet and concatenate
        // the sections -- but only when the detection signature
        // is present (zerodha.py:929-966 literal substrings on
        // the heading row). Canonical aliases alone are
        // parse-time: a Coin MF / generic / other-broker sheet
        // whose headings merely alias onto the tradebook shape
        // must not be swept into a Zerodha concatenation, and a
        // workbook with no signature sheet keeps the generic
        // sheet-choice routing below. A forced Zerodha parse is
        // the user's own choice, so aliases suffice there. An
        // exact broker-recipe header in a section keeps the
        // generic routing (that sheet is that broker's).
        if (forced == null || forced is ZerodhaTradebookParser) {
            val sheetsToScan = if (selectedSheet != null) {
                spreadsheet.sheets.filter { it.name == selectedSheet }
            } else {
                spreadsheet.sheets
            }
            class Section(
                val sheet: SpreadsheetSheet,
                val headerIndex: Int,
                val headers: List<String>,
            ) {
                val dataRows: List<List<String>> = sheet.rows
                    .drop(headerIndex + 1)
                    .filter { row -> row.any { it.isNotBlank() } }
                /** Literal detection signature on the heading row. */
                val signature: Boolean = headers.size >= 4 &&
                    zerodhaIsTradebookCsvHead(
                        headers.joinToString(",").lowercase(),
                    )
                /** Identical-copy fingerprint: headings + trimmed rows. */
                val fingerprint: String = (
                    listOf(headers.map { it.trim().lowercase() }) +
                        dataRows.map { row ->
                            row.map { it.trim() }.dropLastWhile { it.isEmpty() }
                        }
                    ).joinToString("\n") { it.joinToString("|") }
                val hasTradeIds: Boolean = run {
                    val canon = zerodhaCanonicalHeaders(headers)
                    val idx = canon.indexOf("trade_id")
                    idx >= 0 && dataRows.any {
                        it.getOrNull(idx)?.isNotBlank() == true
                    }
                }
            }
            val canonicalSections = sheetsToScan.mapNotNull { sheet ->
                val headerIndex = sheet.rows.indexOfFirst { row ->
                    row.none {
                        zerodhaNormHeader(it) in
                            setOf("folio", "folio_number", "folio_no")
                    } && zerodhaIsTradebookHeader(
                        zerodhaCanonicalHeaders(row),
                    )
                }
                if (headerIndex < 0) {
                    null
                } else {
                    Section(
                        sheet, headerIndex,
                        sheet.rows[headerIndex].map { it.trim() }
                            .dropLastWhile { it.isEmpty() },
                    )
                }
            }
            val detectedSections = if (forced is ZerodhaTradebookParser) {
                canonicalSections
            } else {
                canonicalSections.filter { it.signature }
            }
            val exactOther = detectedSections.any { section ->
                ChavanniCsvParser.looksLikeChavanniCsv(section.headers) ||
                    TabularParsers.all.any { parser ->
                        parser !is ZerodhaTradebookParser &&
                            parser.headerConfidence(section.headers) >= 0.97
                    }
            }
            if (detectedSections.isNotEmpty() && !exactOther) {
                // A duplicate copy sheet (identical headings and
                // rows, no trade_id to dedup on) is one statement
                // printed twice, not two sets of trades: keep the
                // first section, warn, drop the copy. With
                // trade_ids the parser's intra-file dedup decides.
                val sections = mutableListOf<Section>()
                val duplicateWarnings = mutableListOf<String>()
                val duplicateSheets = mutableSetOf<String>()
                for (section in detectedSections) {
                    val twin = sections.firstOrNull {
                        it.fingerprint == section.fingerprint &&
                            !it.hasTradeIds && !section.hasTradeIds
                    }
                    if (twin != null) {
                        duplicateSheets += section.sheet.name
                        duplicateWarnings +=
                            "Sheet '${maskPansInText(section.sheet.name)}' is " +
                            "an identical copy of sheet " +
                            "'${maskPansInText(twin.sheet.name)}' with no " +
                            "trade_id column to tell the rows apart; the " +
                            "copy was not imported twice - if these are " +
                            "genuinely separate trades, import that sheet " +
                            "separately"
                    } else {
                        sections += section
                    }
                }
                // Client id: scan every sheet's preamble (rows
                // above its tradebook header; a cover sheet with
                // no header is all preamble), as _scan_workbook
                // does, not just the imported sections' preambles.
                val headerIndexBySheet = canonicalSections.associate {
                    it.sheet.name to it.headerIndex
                }
                val preambleRows = spreadsheet.sheets.flatMap { sheet ->
                    val headerIndex = headerIndexBySheet[sheet.name]
                    if (headerIndex == null) sheet.rows
                    else sheet.rows.take(headerIndex)
                }
                val clientId = preambleRows.firstNotNullOfOrNull {
                    zerodhaDetectClientIdInCells(it)
                }
                val rows = sections.flatMapIndexed { sectionIndex, section ->
                    section.sheet.rows.withIndex()
                        .filter { (index, row) ->
                            index > section.headerIndex &&
                                row.any { it.isNotBlank() }
                        }
                        .map { (index, row) ->
                            TabularRow(
                                index + 1, row,
                                headers = if (sectionIndex == 0) {
                                    null
                                } else {
                                    section.headers
                                },
                            )
                        }
                }
                // Content sheets that contributed no section
                // (non-canonical, canonical-but-no-signature, or
                // not selected) are named, never silently dropped.
                val usedSheets = sections.map { it.sheet.name }.toSet()
                val notImported = spreadsheet.sheets.filter { sheet ->
                    sheet.name !in usedSheets &&
                        sheet.name !in duplicateSheets &&
                        sheet.rows.any { row -> row.any { it.isNotBlank() } }
                }
                val data = TabularData(
                    headers = sections.first().headers,
                    rows = rows,
                    warnings = spreadsheet.warnings + sections.map { section ->
                        "Sheet '${maskPansInText(section.sheet.name)}' used for import" +
                            if (section.sheet.hidden) " (hidden sheet)" else ""
                    } + duplicateWarnings + notImported.map { sheet ->
                        "Sheet '${maskPansInText(sheet.name)}' was not " +
                            "imported (no Zerodha tradebook signature " +
                            "heading); import it separately if it " +
                            "holds transactions"
                    },
                    preamblePanMasked =
                        extractPreambleIdentity(preambleRows).first,
                    preambleAccountMasked = clientId?.let(::maskAccountRef),
                    preambleAccountHash = zerodhaAccountHash(clientId),
                )
                return ZerodhaTradebookParser.parse(
                    data.withZerodhaFileNameIdentity(
                        ZerodhaTradebookParser, fileName,
                    ),
                )
            }
            if (forced is ZerodhaTradebookParser && canonicalSections.isEmpty()) {
                val tokens = spreadsheet.sheets.flatMap { sheet ->
                    sheet.rows.flatMap { row -> row.map(::zerodhaNormHeader) }
                }.toSet()
                throw XlsxException(
                    zerodhaHoldingsOrPnlGuidance(tokens)
                        ?: "Zerodha tradebook header row not found (expected " +
                        "columns: symbol, trade_date/order_execution_time, " +
                        "trade_type, quantity, price). sheets=" +
                        spreadsheet.sheets.map { it.name },
                )
            }
        }
        val visibleContent = spreadsheet.sheets.filter { sheet ->
            !sheet.hidden && sheet.rows.any { row -> row.any { it.isNotBlank() } }
        }
        val candidateSheets: List<SpreadsheetSheet> = when {
            selectedSheet != null -> {
                val chosen = spreadsheet.sheets.filter { it.name == selectedSheet }
                when {
                    chosen.isEmpty() -> throw XlsxException(
                        "The sheet '${maskPansInText(selectedSheet)}' was not " +
                            "found in this workbook. Sheets: " +
                            infos.joinToString { "'${maskPansInText(it.name)}'" },
                    )
                    chosen.size > 1 -> throw SheetChoiceRequiredException(
                        infos,
                        "More than one sheet is named " +
                            "'${maskPansInText(selectedSheet)}'; choose the sheet " +
                            "to read from this workbook.",
                    )
                    else -> chosen
                }
            }
            visibleContent.isEmpty() -> throw SheetChoiceRequiredException(
                infos,
                "Choose the sheet to read from this workbook: " +
                    infos.joinToString {
                        "'${maskPansInText(it.name)}'" +
                            if (it.hidden) " (hidden)" else ""
                    } +
                    ". Hidden sheets are read only when you choose them.",
            )
            requireSheetChoice && visibleContent.size > 1 ->
                throw SheetChoiceRequiredException(
                    infos,
                    "Choose the sheet to read from this workbook: " +
                        visibleContent.joinToString {
                            "'${maskPansInText(it.name)}'"
                        },
                )
            else -> visibleContent
        }

        var best: Triple<TabularData, TabularParser, Double>? = null
        var bestSheetName: String? = null
        var bestPreambleRows = 0
        var bestPreamble: List<List<String>> = emptyList()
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
        val chosenSheet = spreadsheet.sheets.firstOrNull { it.name == bestSheetName }
        // Same routing as CSV: Chavanni headings first, then the
        // column mapper when no broker format fits the sheet.
        val result = when {
            forced == null &&
                ChavanniCsvParser.looksLikeChavanniCsv(data.headers) ->
                ChavanniCsvParser.parse(data)
            forced == null && confidence < 0.4 -> {
                if (selectedSheet == null && visibleContent.size > 1) {
                    // Generic mapping must not guess which of several
                    // sheets is the statement (Chavanni sheet question).
                    throw SheetChoiceRequiredException(
                        infos,
                        "Choose the sheet to read from this workbook: " +
                            visibleContent.joinToString {
                                "'${maskPansInText(it.name)}'"
                            },
                    )
                }
                val mapping = ColumnMapper.defaultMapping(data)
                    .copy(sourceFileKind = "excel", sheet = bestSheetName)
                val analysis = ColumnMapper.analyze(data, mapping)
                // Gate on the effective mapping, as the CSV route
                // does: defaultMapping guesses no type source, so
                // reading its raw fields refused sheets whose type
                // comes from quantity sign / buy-sell columns.
                val effective = analysis.mapping
                val identityOk = effective.fields.any {
                    it in setOf(
                        MappedField.NAME, MappedField.ISIN, MappedField.TICKER,
                    )
                }
                if (MappedField.DATE in effective.fields && identityOk &&
                    effective.typeSource != null
                ) {
                    val mapped = ColumnMapper.parse(data, analysis.mapping)
                    val questions = analysis.questions.filter { it.blocking }
                    if (questions.isEmpty()) {
                        mapped
                    } else {
                        mapped.copy(
                            warnings = mapped.warnings + questions.map {
                                "Column matching question: ${it.message}"
                            },
                        )
                    }
                } else {
                    // Unknown sheet: mapping questions, nothing imported
                    // through fixed aliases (Chavanni never guesses).
                    ParseResult(
                        source = SourceKind.UNKNOWN,
                        transactions = emptyList(),
                        holdings = emptyList(),
                        warnings = data.warnings +
                            analysis.questions.map {
                                "Column matching question: ${it.message}"
                            } +
                            "Columns could not be matched confidently; " +
                            "match the columns yourself - nothing was added.",
                        skippedRows = data.rows.size,
                    )
                }
            }
            else -> parser.parse(data.withZerodhaFileNameIdentity(parser, fileName))
        }
        val extraWarnings = mutableListOf<String>()
        if (chosenSheet?.hidden == true && selectedSheet != null) {
            extraWarnings += "The sheet '${maskPansInText(chosenSheet.name)}' " +
                "is hidden in this workbook; it was read because you chose it."
        }
        mixedExcelTextDateWarning(data)?.let { extraWarnings += it }
        if (confidence < 0.4 && result.source == parser.source) {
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

    /**
     * Excel dates arrive as ISO text; dates stored as text keep
     * their printed order. A column holding both can hide a
     * day/month swap (Chavanni warns in _evaluate).
     */
    private fun mixedExcelTextDateWarning(data: TabularData): String? {
        val iso = Regex("""^\d{4}-\d{2}-\d{2}([T ].*)?$""")
        val textDate = Regex(
            """^(\d{1,2}[./-]\d{1,2}[./-]\d{2,4}|\d{1,2}[- ][A-Za-z]{3,9}[- ]\d{2,4}).*$""",
        )
        for ((idx, header) in data.headers.withIndex()) {
            if (!header.lowercase().contains("date")) continue
            var isoRow: TabularRow? = null
            var textRow: TabularRow? = null
            for (row in data.rows) {
                val value = row.fields.getOrNull(idx)?.trim().orEmpty()
                if (value.isEmpty()) continue
                if (isoRow == null && iso.matches(value)) isoRow = row
                if (textRow == null && textDate.matches(value)) textRow = row
            }
            if (isoRow != null && textRow != null) {
                return "The $header column has both Excel dates " +
                    "(row ${isoRow.lineNumber}) and dates stored as text " +
                    "(row ${textRow.lineNumber}); check the day and month order."
            }
        }
        return null
    }
}
