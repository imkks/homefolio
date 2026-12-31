package com.homefolio.app.data.importing

import com.homefolio.app.data.mapper.ImportIdentityResolver
import com.homefolio.app.data.mapper.MappingContext
import com.homefolio.app.data.model.PortfolioData
import com.homefolio.ingest.CasRefusalException
import com.homefolio.ingest.CasTextParsers
import com.homefolio.ingest.MutualFundCasParser
import com.homefolio.ingest.parseCamsCasAtoms
import com.homefolio.ingest.ColumnMapper
import com.homefolio.ingest.CsvException
import com.homefolio.ingest.CsvParser
import com.homefolio.ingest.ExistingTransaction
import com.homefolio.ingest.ExtractedText
import com.homefolio.ingest.InstrumentRef
import com.homefolio.ingest.KnownHeaders
import com.homefolio.ingest.ParseResult
import com.homefolio.ingest.ParsedHolding
import com.homefolio.ingest.ParsedTransaction
import com.homefolio.ingest.PdfTextExtractor
import com.homefolio.ingest.SheetChoiceRequiredException
import com.homefolio.ingest.SourceKind
import com.homefolio.ingest.StatementV1Parser
import com.homefolio.ingest.StatementValidationException
import com.homefolio.ingest.TabularData
import com.homefolio.ingest.TabularParsers
import com.homefolio.ingest.TabularRow
import com.homefolio.ingest.TxType
import com.homefolio.ingest.WrongPdfPasswordException
import com.homefolio.ingest.XlsxException
import com.homefolio.ingest.XlsxImport
import com.homefolio.ingest.ZipXmlXlsxReader
import com.homefolio.ingest.canonicalAmcKey
import com.homefolio.ingest.canonicalDepositoryMask
import com.homefolio.ingest.firstHolderPanRaw
import com.homefolio.ingest.maskPansInText
import com.homefolio.ingest.isPasswordProtectedPdf
import com.homefolio.model.Account
import com.homefolio.model.AccountType
import com.homefolio.model.AssetClass
import com.homefolio.model.Buy
import com.homefolio.model.Dividend
import com.homefolio.model.DividendReinvest
import com.homefolio.model.Fee
import com.homefolio.model.Instrument
import com.homefolio.model.Interest
import com.homefolio.model.OpeningLot
import com.homefolio.model.Person
import com.homefolio.model.Reversal
import com.homefolio.model.Sell
import com.homefolio.model.TransferIn
import com.homefolio.model.TransferOut
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.ZipException
import java.util.zip.ZipInputStream
import java.util.UUID

/**
 * Real statement import glue: format detection by content (never by
 * file name alone), dispatch to the core:ingest parsers, dedup input
 * derived from the live ledger, and identity resolution that matches
 * or creates people/accounts/instruments for a preview.
 *
 * Nothing here writes to the database. Planned reference data is
 * collected by [StatementIdentityResolver] and inserted by the import
 * repository inside the commit transaction, so abandoning a preview
 * leaves no trace.
 */

enum class StatementFormat { PDF, XLSX, CSV, ZIP, JSON }

/** Stage of the load pipeline a failure belongs to, named in the UI. */
enum class ImportStage { READ, ROUTE, DECRYPT, EXTRACT, PARSE }

/**
 * A statement that could not be loaded at all. [message] is plain,
 * actionable and PAN-masked, and names the failing [stage] so the
 * user (and a bug report) can tell a picker/read problem from a
 * password, extraction or parse problem. The UI must show this
 * message instead of a generic "could not be read".
 */
open class StatementImportException(
    val stage: ImportStage,
    message: String,
    cause: Throwable? = null,
) : Exception(maskPansInText(message), cause)

/**
 * What to tell the user in the password dialog. Registrar/depository
 * CAS PDFs are protected with the holder's PAN; without this hint the
 * dialog is a dead end for anyone who has never opened one. A few
 * registrars/depositories use date of birth instead, so name that
 * possibility second — PAN stays the primary guess.
 */
const val CAS_PASSWORD_HINT: String =
    "For CAMS, KFintech, MFCentral, NSDL and CDSL statements the " +
        "password is usually the first holder's PAN in capital " +
        "letters, nothing added. Some depository copies use PAN + " +
        "date of birth (DDMMYYYY) instead — check the statement " +
        "email if your PAN alone does not work."

/**
 * Encrypted-PDF sniffing beyond the core `/Encrypt` substring: PDF
 * names may hex-escape letters (`/Enc#72ypt`) and AES-256 files also
 * carry a `/Perms` entry. A false positive only costs one prompt; a
 * false negative skips the remembered-password attempt.
 */
fun looksEncryptedPdf(pdfBytes: ByteArray): Boolean {
    if (isPasswordProtectedPdf(pdfBytes)) return true
    val window = 1024 * 1024
    val text = if (pdfBytes.size <= window * 2) {
        pdfBytes.toString(Charsets.ISO_8859_1)
    } else {
        pdfBytes.copyOfRange(0, window).toString(Charsets.ISO_8859_1) +
            pdfBytes.copyOfRange(pdfBytes.size - window, pdfBytes.size)
                .toString(Charsets.ISO_8859_1)
    }
    return ENCRYPT_MARKER.containsMatchIn(text)
}

private val ENCRYPT_MARKER = Regex("""/Enc(?:rypt|#72ypt)\b|/Perms\b""")

object StatementFormatDetector {
    /**
     * Magic bytes win; extension/mime are only a tie-breaker for text.
     *
     * Real email attachments arrive mislabelled in every direction:
     * no extension, `application/octet-stream`, `application/x-pdf`,
     * a mime with parameters, or a few junk bytes before `%PDF-`
     * (the PDF spec allows the header within the first 1024 bytes and
     * PdfBox honours that offset). Routing any of those to the CSV
     * parser produced a useless "nothing recognised".
     */
    fun detect(bytes: ByteArray, fileName: String?, mimeType: String?): StatementFormat {
        if (pdfHeaderOffset(bytes) >= 0) return StatementFormat.PDF
        val name = fileName?.lowercase().orEmpty()
        val mime = mimeType?.lowercase()?.substringBefore(';')?.trim().orEmpty()
        if (bytes.size >= 2 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
            // XLSX and DOCX are both zips with [Content_Types].xml;
            // only a real workbook part (xl/workbook.xml) makes an
            // XLSX, and only when the package is not also carrying a
            // statement file alongside the workbook parts. A zip
            // holding a workbook *and* a PDF is a container: route
            // it as ZIP so the entry choice is made by content
            // (detailed transactions win), not by the workbook scan
            // alone. A DOCX (word/document.xml) is never an XLSX.
            // A file *named* .xlsx whose package cannot be scanned
            // still goes to the XLSX parser so its error names the
            // spreadsheet, not a ZIP.
            val scan = scanZipPackage(bytes)
            return when {
                scan == null ->
                    if (name.endsWith(".xlsx") || mime in XLSX_MIMES) {
                        StatementFormat.XLSX
                    } else {
                        StatementFormat.ZIP
                    }
                scan.hasWorkbook && !scan.hasWordDocument &&
                    !scan.hasStatementEntry -> StatementFormat.XLSX
                // Workbook parts but no workbook.xml: a damaged
                // spreadsheet, not a container — let the XLSX
                // parser name the problem.
                scan.hasXlParts && !scan.hasWordDocument &&
                    !scan.hasStatementEntry &&
                    (name.endsWith(".xlsx") || mime in XLSX_MIMES) ->
                    StatementFormat.XLSX
                else -> StatementFormat.ZIP
            }
        }
        if (StatementV1Parser.looksLikeStatementV1(bytes)) {
            return StatementFormat.JSON
        }
        return when {
            name.endsWith(".pdf") || mime in PDF_MIMES -> StatementFormat.PDF
            name.endsWith(".json") || mime == "application/json" ->
                StatementFormat.JSON
            name.endsWith(".xlsx") || mime in XLSX_MIMES -> StatementFormat.XLSX
            name.endsWith(".zip") || mime in ZIP_MIMES -> StatementFormat.ZIP
            else -> StatementFormat.CSV
        }
    }

    /** Offset of `%PDF-` within the first 1024 bytes, or -1. */
    fun pdfHeaderOffset(bytes: ByteArray): Int {
        val limit = minOf(bytes.size - 4, 1024)
        if (limit < 0) return -1
        for (i in 0..limit) {
            if (bytes[i] == '%'.code.toByte() && bytes[i + 1] == 'P'.code.toByte() &&
                bytes[i + 2] == 'D'.code.toByte() && bytes[i + 3] == 'F'.code.toByte() &&
                bytes[i + 4] == '-'.code.toByte()
            ) {
                return i
            }
        }
        return -1
    }

    /** Package parts seen in a PK file's central directory. */
    internal data class ZipPackageScan(
        val hasWorkbook: Boolean,
        val hasWordDocument: Boolean,
        val hasStatementEntry: Boolean,
        val hasXlParts: Boolean,
    )

    /**
     * List a PK package's entry names from its central directory
     * (no decompression, so a zip bomb cannot make routing itself
     * expensive). Returns null when the directory cannot be read
     * (truncated file, ZIP64, streaming zip), leaving the caller to
     * fall back to name/mime.
     */
    internal fun scanZipPackage(bytes: ByteArray): ZipPackageScan? {
        val names = centralDirectoryNames(bytes) ?: return null
        var hasWorkbook = false
        var hasWordDocument = false
        var hasStatementEntry = false
        var hasXlParts = false
        for (rawName in names) {
            val name = rawName.replace('\\', '/').removePrefix("./")
            val lower = name.lowercase()
            when {
                lower == "xl/workbook.xml" -> {
                    hasWorkbook = true
                    hasXlParts = true
                }
                lower.startsWith("xl/") -> hasXlParts = true
                lower == "word/document.xml" -> hasWordDocument = true
                // Embedded objects inside a workbook/document are
                // part of that package, not a second statement.
                lower.startsWith("word/") ||
                    lower.startsWith("_rels/") ||
                    lower.startsWith("docprops/") ||
                    lower == "[content_types].xml" -> Unit
                else -> {
                    val base = lower.substringAfterLast('/')
                    if (base.endsWith(".pdf") || base.endsWith(".csv") ||
                        base.endsWith(".xlsx") || base.endsWith(".zip")
                    ) {
                        hasStatementEntry = true
                    }
                }
            }
        }
        return ZipPackageScan(
            hasWorkbook, hasWordDocument, hasStatementEntry, hasXlParts,
        )
    }

    private fun centralDirectoryNames(bytes: ByteArray): List<String>? {
        // End of central directory record: signature PK\x05\x06,
        // searched in the last 64 KiB + fixed record (max comment).
        val minSize = 22
        if (bytes.size < minSize) return null
        val searchFrom = maxOf(0, bytes.size - (64 * 1024 + minSize))
        var eocd = -1
        for (i in bytes.size - minSize downTo searchFrom) {
            if (bytes[i] == 'P'.code.toByte() &&
                bytes[i + 1] == 'K'.code.toByte() &&
                bytes[i + 2] == 5.toByte() && bytes[i + 3] == 6.toByte()
            ) {
                // Comment length must land exactly on EOF, so a
                // signature inside file data is not mistaken for it.
                val commentLength = readShortLe(bytes, i + 20)
                if (i + minSize + commentLength == bytes.size) {
                    eocd = i
                    break
                }
            }
        }
        if (eocd < 0) return null
        val totalEntries = readShortLe(bytes, eocd + 10)
        val directorySize = readIntLe(bytes, eocd + 12)
        val directoryOffset = readIntLe(bytes, eocd + 16)
        // ZIP64 markers: fall back to name/mime rather than guess.
        if (totalEntries == 0xFFFF || directoryOffset < 0 ||
            directorySize < 0 ||
            directoryOffset.toLong() + directorySize > eocd
        ) {
            return null
        }
        val names = ArrayList<String>(minOf(totalEntries, MAX_ZIP_ENTRIES_SCANNED))
        var offset = directoryOffset
        var seen = 0
        while (seen < totalEntries) {
            if (offset + 46 > bytes.size ||
                bytes[offset] != 'P'.code.toByte() ||
                bytes[offset + 1] != 'K'.code.toByte() ||
                bytes[offset + 2] != 1.toByte() ||
                bytes[offset + 3] != 2.toByte()
            ) {
                return null
            }
            val nameLength = readShortLe(bytes, offset + 28)
            val extraLength = readShortLe(bytes, offset + 30)
            val commentLength = readShortLe(bytes, offset + 32)
            val nameStart = offset + 46
            if (nameStart + nameLength > bytes.size) return null
            if (names.size < MAX_ZIP_ENTRIES_SCANNED) {
                names += bytes.copyOfRange(nameStart, nameStart + nameLength)
                    .toString(Charsets.UTF_8)
            }
            offset = nameStart + nameLength + extraLength + commentLength
            seen++
        }
        return names
    }

    private fun readShortLe(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8)

    private fun readIntLe(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private const val MAX_ZIP_ENTRIES_SCANNED = 8192
    private val PDF_MIMES = setOf("application/pdf", "application/x-pdf")
    private val XLSX_MIMES = setOf(
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    )
    private val ZIP_MIMES = setOf(
        "application/zip", "application/x-zip-compressed", "application/x-zip",
    )
}

/**
 * Optional second-chance extraction layouts. [attempt] starts at 1;
 * return null when no further layout exists. Used when the primary
 * extraction parses to zero rows or to a suspiciously low yield
 * (see [alternateRetryNeeded]), so the common path pays nothing.
 */
interface AlternatePdfTextExtractor : PdfTextExtractor {
    fun extractAlternate(
        pdfBytes: ByteArray,
        password: CharArray?,
        attempt: Int,
    ): ExtractedText?
}

/**
 * Is this parse yield suspiciously low for the text that was read?
 *
 * The old rule retried alternate layouts only on zero rows, so a
 * detailed CAS whose primary layout garbled the transaction table
 * but still yielded the holdings snapshot (or one stray row from
 * ten pages) was imported as if complete. Retry when:
 * - no rows at all (the original rule), or
 * - holdings only (a summary snapshot, or a detailed CAS whose
 *   transaction table garbled), or
 * - very few rows for the page count / text volume, or
 * - transaction verbs in the text far outnumber parsed
 *   transactions.
 * A healthy detailed CAS never retries; a summary CAS retries
 * once and keeps its primary reading on a tie.
 */
internal fun alternateRetryNeeded(
    extracted: ExtractedText,
    result: ParseResult,
): Boolean {
    val rows = result.transactions.size + result.holdings.size
    if (rows == 0) return true
    val pages = maxOf(extracted.pages.size, 1)
    val readableChars = extracted.fullText.count { !it.isWhitespace() }
    if (result.transactions.isEmpty()) {
        // Holdings-only is itself suspicious: a summary CAS looks
        // exactly like a detailed CAS whose transaction table the
        // primary layout garbled. The alternate pass is cheap next
        // to silently importing a snapshot as the whole history,
        // and a tie keeps the primary result.
        return true
    }
    if (pages >= 4 && rows < pages) return true
    if (readableChars >= 12_000 && readableChars / rows > 6_000) return true
    val signals = transactionSignalCount(extracted.fullText)
    return signals >= 8 && result.transactions.size * 4 < signals
}

private val TRANSACTION_SIGNAL = Regex(
    "(?i)\\b(purchase|redemption|redeem|switch[ -]?(in|out)|sip|" +
        "dividend|buy|sell|bought|sold)\\b",
)

private fun transactionSignalCount(text: String): Int =
    TRANSACTION_SIGNAL.findAll(text).count()

/**
 * Repair the token damage PDF text extraction does to CAS tables
 * before the core parser sees it. Pure and conservative: every rule
 * only inserts a space or maps a look-alike character, and only in
 * shapes that cannot be a legitimate single token in a CAS.
 */
internal fun normalizeExtractedCasText(text: String): String {
    var out = buildString(text.length) {
        for (ch in text) {
            when (ch) {
                // Unicode spaces PdfBox emits from real CAS fonts;
                // Java \s does not match them, so columns glue.
                '\u00A0', '\u2000', '\u2001', '\u2002', '\u2003', '\u2004',
                '\u2005', '\u2006', '\u2007', '\u2008', '\u2009', '\u200A',
                '\u202F', '\u205F', '\u3000' -> append(' ')
                // Zero-width / BOM: drop (soft hyphen \u00AD and line-end
                // markers \u0002/\uFFFE are spliced across line breaks below).
                '\u200B', '\u200C', '\u200D', '\uFEFF' -> Unit
                '\u2212' -> append('-') // minus sign
                '\uFB00' -> append("ff")
                '\uFB01' -> append("fi")
                '\uFB02' -> append("fl")
                '\uFB03' -> append("ffi")
                '\uFB04' -> append("ffl")
                in '\uFF01'..'\uFF5E' -> append(ch - 0xFEE0) // fullwidth ASCII
                else -> append(ch)
            }
        }
    }
    // Splice soft-hyphen / PDF line-end hyphen wrapped tokens before
    // stripping remaining invisible markers (e.g. "INF179K01\u00AD\nWN9").
    out = out.replace(Regex("""[\u00AD\u0002\uFFFE]\r?\n"""), "")
        .replace("\u00AD", "")
        .replace("\u0002", "")
        .replace("\uFFFE", "")
    // Scheme name glued to its ISIN ("FundINF204K01UN5"): the core
    // ISIN pattern requires a non-alphanumeric boundary.
    out = out.replace(Regex("""(?<=[A-Za-z])(?=IN[A-Z0-9]{10}(?![A-Z0-9]))"""), " ")
    out = out.replace(Regex("""(?<=IN[A-Z0-9]{10})(?=[A-Za-z])"""), " ")
    // Date glued to the description ("01-Jan-2026Purchase").
    out = out.replace(
        Regex(
            """(?i)(\d{1,2}[-/ ](?:Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z]*[-/ ]\d{2,4})([A-Za-z])""",
        ),
        "$1 $2",
    )
    // Glued decimal columns: amount(2dp)|units(3dp)|NAV(4dp) and
    // CDSL MF NAV(4dp)|invested(2dp)|value(2dp), units(3dp)|NAV(2dp).
    // Pairwise regex splits misread these: a shorter decimal-place
    // prefix always matches inside a longer one ("39.9037" read as
    // 3dp "39.903" + "743,388.00"), so the whole glued run is
    // segmented at once and scored (see splitGluedDecimalRun).
    // A single long decimal has no second dot, so it is never
    // split; an ambiguous run is left alone for the parser to
    // refuse rather than guessed into wrong amounts.
    out = GLUED_DECIMAL_RUN.replace(out) { match ->
        splitGluedDecimalRun(match.value) ?: match.value
    }
    // Description glued to the amount ("Purchase50,000.00").
    out = out.replace(
        Regex("""([A-Za-z])(\(?-?[\d,]+\.\d{2}\)?(?![\d.]))"""),
        "$1 $2",
    )
    return out
}

private val GLUED_DECIMAL_RUN =
    // Maximal digit/comma/dot run: a structured pattern backtracks
    // to the shortest match ("39.903743,388.00" of the three-column
    // run), leaving the last column glued. Segmentation validates
    // coverage, so single decimals and dates stay untouched.
    Regex("""(?<![\d.,])\d[\d,]*(?:\.\d[\d,]*)+(?![\d.])""")

/**
 * Segment one glued run of decimals ("39.903743,388.0050,000.00")
 * into its printed columns ("39.9037 43,388.00 50,000.00"), or
 * null when no segmentation is uniquely best. Each piece is an
 * integer part (Indian-grouped, plain, or penalised otherwise)
 * plus 2-4 decimal places - the CAS column shapes. Scoring
 * penalises invalid comma grouping, western-only grouping,
 * leading zeros, and decimal-place transitions no CAS table
 * prints (amount->units->NAV, NAV->invested->value). Dates
 * ("01.04.2025") and versions cannot cover the run and stay put.
 */
internal fun splitGluedDecimalRun(run: String): String? {
    if (run.length > 80) return null
    val knownTransitions = setOf(2 to 3, 3 to 4, 4 to 2, 3 to 2, 2 to 2)
    fun groupingPenalty(intPart: String): Int {
        if (',' !in intPart) {
            return if (intPart.length > 1 && intPart.startsWith("0")) 50 else 0
        }
        val groups = intPart.split(',')
        if (groups.any { it.isEmpty() }) return 100
        val indian = groups.last().length == 3 &&
            groups.dropLast(1).all { it.length in 1..2 } &&
            groups.first().length in 1..2 &&
            !groups.first().startsWith("0")
        if (indian) return 0
        val western = groups.first().length in 1..3 &&
            groups.drop(1).all { it.length == 3 } &&
            !groups.first().startsWith("0")
        return if (western) 10 else 100
    }
    data class Segmentation(val score: Int, val pieces: List<String>)
    val results = mutableListOf<Segmentation>()
    var overflow = false
    fun walk(pos: Int, prevDp: Int?, score: Int, pieces: List<String>) {
        if (results.size > 64) {
            overflow = true
            return
        }
        if (pos == run.length) {
            if (pieces.size >= 2) results += Segmentation(score, pieces)
            return
        }
        var i = pos
        while (i < run.length && (run[i].isDigit() || run[i] == ',')) i++
        if (i == pos || i >= run.length || run[i] != '.') return
        val intPart = run.substring(pos, i)
        if (!intPart.first().isDigit() || intPart.endsWith(",")) return
        for (dp in 2..4) {
            val end = i + 1 + dp
            if (end > run.length) continue
            if (!run.substring(i + 1, end).all { it.isDigit() }) continue
            val transition = if (prevDp == null ||
                (prevDp to dp) in knownTransitions
            ) {
                0
            } else {
                5
            }
            walk(
                end, dp,
                score + groupingPenalty(intPart) + transition + 1,
                pieces + run.substring(pos, end),
            )
        }
    }
    walk(0, null, 0, emptyList())
    if (overflow || results.isEmpty()) return null
    val best = results.minOf { it.score }
    val winners = results.filter { it.score == best }
        .map { it.pieces }.distinct()
    return winners.singleOrNull()?.joinToString(" ")
}

/**
 * MF CAS parser-kind seam: which extraction path a source takes.
 * CAMS/KFintech go through the casparser port first (positioned
 * atoms), MFCentral through its heuristic, everything else through
 * the generic CAS routing. NOTE for the Zerodha fixer: if the
 * MF-kind change lands, this is the single place to flip it —
 * parseExtracted and the resolver both key off SourceKind, not
 * off ad-hoc registrar string checks.
 */
internal enum class MfCasParserKind {
    CAMS_KFIN_CASPARSER_PORT,
    MFCENTRAL_HEURISTIC,
    OTHER,
}

internal fun mfCasParserKind(source: SourceKind): MfCasParserKind =
    when (source) {
        SourceKind.CAMS_CAS, SourceKind.KFINTECH_CAS ->
            MfCasParserKind.CAMS_KFIN_CASPARSER_PORT
        SourceKind.MFCENTRAL_CAS -> MfCasParserKind.MFCENTRAL_HEURISTIC
        else -> MfCasParserKind.OTHER
    }

/**
 * Alternate-layout score: identity-bearing rows, complete holding
 * fields, and low skipped/mismatch counts beat raw row count (a
 * garbled layout can invent rows). MF balance/arithmetic warnings
 * penalise wherever they sit (result, transaction and holding
 * warnings — the heuristic puts balance checks on holdings and
 * amount-vs-NAV on transactions, so counting only result warnings
 * let a garbled layout with broken arithmetic win). Casparser-port
 * rows score above heuristic-fallback rows at equal yield.
 */
internal fun casParseScore(
    result: ParseResult,
    includeParserBonus: Boolean = true,
): Int {
    val identified = result.transactions.count {
        it.instrument.identityKey() != null
    } + result.holdings.count { it.instrument.identityKey() != null }
    val withQty = result.holdings.count { it.quantity != null }
    val withPrice = result.holdings.count { it.price != null }
    val withValue = result.holdings.count { it.currentValue != null }
    val withCost = result.holdings.count { it.averageCost != null }
    val withFolio = result.holdings.count {
        it.instrument.folioMasked != null
    }
    val allWarnings = result.warnings +
        result.transactions.flatMap { it.warnings } +
        result.holdings.flatMap { it.warnings }
    val mismatchPhrases = listOf(
        "does not match statement balance",
        "does not match closing unit balance",
        "does not match the last transaction balance",
        "balance check failed",
        "unit-balance discontinuity",
        "closing unit balance mismatch",
        "amount does not match units x nav",
        "valuation does not match closing units x nav",
        "balance/valuation lines found without a scheme",
    )
    val balanceMismatchPenalty = allWarnings.count { warning ->
        val lower = warning.lowercase()
        mismatchPhrases.any { it in lower } ||
            ("add up to" in lower && "statement total is" in lower)
    } * 4
    val casparserRows = result.transactions.count {
        it.rawFields["parserPath"] == "casparser-port"
    } + result.holdings.count {
        it.rawFields["parserPath"] == "casparser-port"
    }
    val casparserBonus = if (includeParserBonus) {
        minOf(casparserRows, 10) * 2
    } else {
        0
    }
    val emitDropped = result.transactions.count {
        it.rawFields["emitDropped"] == "true"
    }
    return identified * 2 + withQty + withPrice + withValue +
        withCost + withFolio - result.skippedRows * 2 -
        balanceMismatchPenalty + casparserBonus - emitDropped +
        result.transactions.size + result.holdings.size
}


/**
 * Depository markers veto the CAMS/KFintech port gate: a
 * CDSL/NSDL statement that mentions CAMS (MF folios serviced
 * by CAMS) is a depository CAS, never a casparser-port MF
 * CAS. Full issuer names / depository layout in the head or
 * preserved evidence decide.
 */
internal fun depositoryVetoForPort(
    text: String,
    sourceEvidence: String = "",
): Boolean {
    val head = text.lines().take(30).joinToString("\n").uppercase()
    val evidence = sourceEvidence.uppercase()
    val upper = text.uppercase()
    if ("CENTRAL DEPOSITORY SERVICES" in head ||
        "CENTRAL DEPOSITORY SERVICES" in evidence ||
        "NATIONAL SECURITIES DEPOSITORY" in head ||
        "NATIONAL SECURITIES DEPOSITORY" in evidence ||
        "NSDL CONSOLIDATED ACCOUNT STATEMENT" in head ||
        "NSDLCASWS" in upper || "CDSLCASWS" in upper
    ) {
        return true
    }
    val depositoryLayout =
        "HOLDING STATEMENT AS ON" in upper ||
            "MUTUAL FUND UNITS HELD AS ON" in upper ||
            Regex(
                """(?m)^\s*(CDSL|NSDL)\s+DEMAT\s+ACCOUNT\b[^\n]*DP\s*ID\s*:""",
            ).containsMatchIn(upper) ||
            Regex("""DP\s*NAME\s*:[^\n]*(BO\s*ID|DP\s*ID)\s*:""")
                .containsMatchIn(upper)
    return depositoryLayout &&
        ("CDSL" in head || "NSDL" in head)
}

/** Port result suspicion: skipped schemes / discontinuities. */
internal fun casPortSuspect(result: ParseResult): Boolean {
    val warnings = result.warnings +
        result.transactions.flatMap { it.warnings } +
        result.holdings.flatMap { it.warnings }
    val suspectPhrases = listOf(
        "skipped", "discarded", "unparseable scheme",
        "does not match", "balance check failed",
        "discontinuity", "mismatch",
    )
    if (warnings.any { warning ->
            val lower = warning.lowercase()
            suspectPhrases.any { it in lower }
        }
    ) {
        return true
    }
    // Balance discontinuity from the port's own figures:
    // computed balance vs printed closing units.
    return result.holdings.any { holding ->
        val computed = holding.rawFields["computedBalance"]
            ?.toBigDecimalOrNull()
        val closing = holding.rawFields["closingUnits"]
            ?.toBigDecimalOrNull()
        computed != null && closing != null &&
            computed.subtract(closing).abs() >
            java.math.BigDecimal("0.005")
    }
}

/**
 * Port vs heuristic: compare yield and warnings before
 * returning the port result. The heuristic is retried when
 * the port skipped schemes, shows balance discontinuities,
 * or yields materially less than the heuristic (partial
 * yield); it wins only on a better unbonused score, so a
 * clean port result is never displaced by heuristic noise.
 */
internal fun chooseCasParseResult(
    ported: ParseResult,
    heuristic: ParseResult,
): ParseResult {
    if (heuristic.source != ported.source) return ported
    val portRows = ported.transactions.size + ported.holdings.size
    val heuristicRows =
        heuristic.transactions.size + heuristic.holdings.size
    val partialYield = heuristic.transactions.size >
        ported.transactions.size ||
        heuristic.holdings.count {
            it.rawFields["holdingKind"] == "closing" ||
                it.rawFields["holdingKind"] == "summary-opening"
        } > ported.holdings.count {
            it.rawFields["holdingKind"] == "closing" ||
                it.rawFields["holdingKind"] == "summary-opening"
        }
    if (!casPortSuspect(ported) && !partialYield) return ported
    val portScore = casParseScore(ported, includeParserBonus = false)
    val heuristicScore =
        casParseScore(heuristic, includeParserBonus = false)
    return if (heuristicRows > 0 && heuristicScore > portScore) {
        heuristic.copy(
            warnings = listOf(
                "The primary CAS reading skipped or misread part " +
                    "of this statement; a second reading was used " +
                    "instead - verify the rows in review.",
            ) + heuristic.warnings,
        )
    } else {
        ported
    }
}

class StatementParser(private val pdfExtractor: PdfTextExtractor) {

    fun isEncryptedPdf(bytes: ByteArray): Boolean = looksEncryptedPdf(bytes)

    /**
     * Parse picked bytes. For PDFs [password] may be null (unprotected)
     * or the user/saved password; a wrong one throws
     * [WrongPdfPasswordException] and nothing is written. Every other
     * load failure throws [StatementImportException] (or a
     * [com.homefolio.ingest.PdfExtractionException]) naming its stage.
     * CSV/XLSX auto-detect the broker format from headers; a ZIP is
     * unwrapped to the statement inside it.
     */
    fun parse(
        bytes: ByteArray,
        fileName: String?,
        mimeType: String?,
        password: CharArray? = null,
        selectedSheet: String? = null,
    ): ParseResult = parseInternal(
        bytes, fileName, mimeType, password,
        selectedSheet = selectedSheet,
        budget = ZipDecompressionBudget(),
        depth = 0,
    )

    /**
     * Reactive saved-password retry, transliterating Chavanni
     * preview.py:2239-2266 `_run_with_saved_pdf_passwords`: parse
     * first with no (or the supplied) password, and only when that
     * fails with a password demand — and no password was supplied —
     * try each saved password in order. The old app flow loaded the
     * saved password proactively only when its encryption sniff
     * fired, so a PDF whose `/Encrypt` marker the sniff missed, or
     * an encrypted CAS inside a ZIP, prompted despite a saved
     * password. A supplied-but-wrong password never falls through
     * to saved ones (preview.py:2250), and a non-PDF/ZIP file never
     * retries. Saved arrays are wiped here; the caller must not
     * reuse them. Divergence: Chavanni retries PDFs only; Homefolio
     * also retries ZIPs because its ZIP path can surface the inner
     * CAS's password demand.
     */
    fun parseWithSavedPasswords(
        bytes: ByteArray,
        fileName: String?,
        mimeType: String?,
        password: CharArray? = null,
        selectedSheet: String? = null,
        savedPasswords: () -> List<CharArray>,
    ): ParseResult {
        try {
            return parse(bytes, fileName, mimeType, password, selectedSheet)
        } catch (first: WrongPdfPasswordException) {
            val supplied = password != null &&
                password.any { !it.isWhitespace() }
            val name = fileName?.lowercase().orEmpty()
            val looksPdfOrZip = name.endsWith(".pdf") ||
                name.endsWith(".zip") ||
                StatementFormatDetector.pdfHeaderOffset(bytes) >= 0 ||
                (bytes.size >= 2 && bytes[0] == 'P'.code.toByte() &&
                    bytes[1] == 'K'.code.toByte())
            if (supplied || !looksPdfOrZip) throw first
            val candidates = savedPasswords()
            try {
                for (candidate in candidates) {
                    if (candidate.all { it.isWhitespace() }) continue
                    try {
                        val result = parse(bytes, fileName, mimeType, candidate, selectedSheet)
                        return result.copy(
                            warnings = listOf(
                                "Unlocked using your saved CAS password.",
                            ) + result.warnings,
                        )
                    } catch (e: WrongPdfPasswordException) {
                        continue
                    }
                }
            } finally {
                candidates.forEach { it.fill('\u0000') }
            }
            throw first
        }
    }

    /**
     * Extract tabular headers/rows for the interactive Column Mapper UI
     * when a CSV or XLSX does not match any built-in broker format.
     */
    fun extractTabularForMapping(
        bytes: ByteArray,
        fileName: String?,
        mimeType: String?,
        selectedSheet: String? = null,
    ): Triple<TabularData, String, String?>? {
        return when (StatementFormatDetector.detect(bytes, fileName, mimeType)) {
            StatementFormat.CSV -> {
                val doc = runCatching { CsvParser.parse(bytes) }.getOrNull() ?: return null
                val known = TabularParsers.all
                    .flatMap { (it as? KnownHeaders)?.knownHeaders ?: emptySet() }.toSet()
                val data = TabularData.withDetectedHeader(doc, known)
                if (data.headers.isEmpty()) null else Triple(data, "csv", null)
            }
            StatementFormat.XLSX -> {
                val book = runCatching { ZipXmlXlsxReader.read(bytes) }.getOrNull() ?: return null
                // Sheet validation: never silently read the first
                // sheet. An explicit choice must match exactly one
                // sheet; without a choice, exactly one visible
                // sheet with content may be read, anything else
                // (several candidates, or only hidden content)
                // asks the user via SheetChoiceRequiredException,
                // which the import flow turns into the sheet picker.
                fun hasContent(sheet: com.homefolio.ingest.SpreadsheetSheet) =
                    sheet.rows.any { r -> r.any { c -> c.isNotBlank() } }
                val sheetInfos = book.sheets.map { sheet ->
                    com.homefolio.ingest.SpreadsheetSheetInfo(
                        name = sheet.name,
                        hidden = sheet.hidden,
                        hasContent = hasContent(sheet),
                    )
                }
                val sheet = if (selectedSheet != null) {
                    val matches = book.sheets.filter { it.name == selectedSheet }
                    when {
                        matches.size == 1 -> matches.single()
                        matches.isEmpty() -> throw SheetChoiceRequiredException(
                            sheetInfos,
                            "The sheet '${maskPansInText(selectedSheet)}' was not " +
                                "found in this workbook. Choose which sheet to read.",
                        )
                        else -> throw SheetChoiceRequiredException(
                            sheetInfos,
                            "This workbook has more than one sheet named " +
                                "'${maskPansInText(selectedSheet)}'. Choose which sheet to read.",
                        )
                    }
                } else {
                    val visibleContent = book.sheets.filter {
                        !it.hidden && hasContent(it)
                    }
                    when {
                        visibleContent.size == 1 -> visibleContent.single()
                        visibleContent.isEmpty() &&
                            book.sheets.none { hasContent(it) } -> return null
                        else -> throw SheetChoiceRequiredException(
                            sheetInfos,
                            "Choose which sheet to read from this workbook.",
                        )
                    }
                }
                val nonBlank = sheet.rows.withIndex().filter { (_, r) -> r.any { it.isNotBlank() } }
                val bestConfidence = nonBlank.take(15).maxByOrNull { (_, row) ->
                    TabularParsers.detect(row).headerConfidence(row)
                }
                val headerEntry = if (bestConfidence != null &&
                    TabularParsers.detect(bestConfidence.value).headerConfidence(bestConfidence.value) > 0.0
                ) {
                    bestConfidence
                } else {
                    nonBlank.take(15).firstOrNull { (_, row) -> row.count { it.isNotBlank() } >= 2 }
                        ?: nonBlank.firstOrNull()
                        ?: return null
                }
                val data = TabularData(
                    headers = headerEntry.value.map { it.trim() }.dropLastWhile { it.isEmpty() },
                    rows = nonBlank.dropWhile { it.index <= headerEntry.index }
                        .map { (idx, r) -> TabularRow(idx + 1, r) },
                    warnings = book.warnings,
                )
                if (data.headers.isEmpty() || data.headers.all { it.isBlank() }) {
                    null
                } else {
                    Triple(data, "excel", sheet.name)
                }
            }
            else -> null
        }
    }

    /**
     * No silent first-sheet: when two visible sheets match a
     * statement format equally well, which one is the statement
     * is the user's question, not a coin flip won by sheet order.
     * A single clear winner still imports directly (core names
     * the other sheets in a warning).
     */
    private fun throwIfAmbiguousSheet(
        bytes: ByteArray,
        selectedSheet: String?,
    ) {
        if (selectedSheet != null) return
        val book = runCatching { ZipXmlXlsxReader.read(bytes) }
            .getOrNull() ?: return
        val visible = book.sheets.filter { sheet ->
            !sheet.hidden &&
                sheet.rows.any { row -> row.any { it.isNotBlank() } }
        }
        if (visible.size < 2) return
        fun bestConfidence(sheet: com.homefolio.ingest.SpreadsheetSheet) =
            sheet.rows
                .filter { row -> row.any { it.isNotBlank() } }
                .take(15)
                .maxOfOrNull { header ->
                    TabularParsers.detect(header).headerConfidence(header)
                } ?: 0.0
        val scored = visible.map { it to bestConfidence(it) }
        val best = scored.maxOf { it.second }
        if (best > 0.0 && scored.count { it.second == best } > 1) {
            throw SheetChoiceRequiredException(
                book.sheets.map { sheet ->
                    com.homefolio.ingest.SpreadsheetSheetInfo(
                        name = sheet.name,
                        hidden = sheet.hidden,
                        hasContent = sheet.rows.any { row ->
                            row.any { it.isNotBlank() }
                        },
                    )
                },
                "More than one sheet in this workbook looks like " +
                    "the statement. Choose which sheet to read.",
            )
        }
    }

    private fun parseInternal(
        bytes: ByteArray,
        fileName: String?,
        mimeType: String?,
        password: CharArray?,
        selectedSheet: String? = null,
        budget: ZipDecompressionBudget,
        depth: Int,
    ): ParseResult {
        if (bytes.isEmpty()) {
            throw StatementImportException(
                ImportStage.READ,
                "That file is empty (0 bytes) — the download probably " +
                    "did not finish. Download the statement attachment " +
                    "again and pick the new copy. Nothing was added.",
            )
        }
        if (looksLikeHtml(bytes)) {
            throw StatementImportException(
                ImportStage.ROUTE,
                "That file is a web page, not a statement — this happens " +
                    "when a download link is saved instead of the " +
                    "attachment. Save the original PDF/CSV attachment " +
                    "from the email and pick that. Nothing was added.",
            )
        }
        return when (StatementFormatDetector.detect(bytes, fileName, mimeType)) {
            StatementFormat.PDF -> parsePdf(bytes, password)
            StatementFormat.ZIP -> parseZip(bytes, password, budget, depth)
            StatementFormat.XLSX -> try {
                throwIfAmbiguousSheet(bytes, selectedSheet)
                XlsxImport.parse(bytes, fileName = fileName, selectedSheet = selectedSheet)
            } catch (e: SheetChoiceRequiredException) {
                // Propagate unwrapped so the UI opens the sheet picker.
                throw e
            } catch (e: CsvException) {
                // Broker parsers refuse a sheet missing required
                // headers with CsvException (shared tabular code);
                // on the XLSX path that is a spreadsheet parse
                // failure, not an uncaught crash.
                throw StatementImportException(
                    ImportStage.PARSE,
                    "That spreadsheet could not be read (stage: parse). " +
                        "Re-export it as .xlsx or .csv from the broker " +
                        "and try again. Nothing was added. (${e.message})",
                    e,
                )
            } catch (e: XlsxException) {
                throw StatementImportException(
                    ImportStage.PARSE,
                    "That spreadsheet could not be read (stage: parse). " +
                        "Re-export it as .xlsx or .csv from the broker " +
                        "and try again. Nothing was added. (${e.message})",
                    e,
                )
            }
            StatementFormat.JSON -> try {
                StatementV1Parser.parse(bytes)
            } catch (e: StatementValidationException) {
                throw StatementImportException(
                    ImportStage.PARSE,
                    "That statement-v1 JSON could not be read " +
                        "(stage: parse). ${e.message} Nothing was added.",
                    e,
                )
            }
            StatementFormat.CSV -> try {
                TabularParsers.parseCsv(bytes, fileName = fileName)
            } catch (e: CsvException) {
                throw StatementImportException(
                    ImportStage.PARSE,
                    "That file could not be read as a statement CSV " +
                        "(stage: parse). If it is a CAS, pick the PDF " +
                        "attachment instead. Nothing was added. (${e.message})",
                    e,
                )
            }
        }
    }

    private fun parsePdf(bytes: ByteArray, password: CharArray?): ParseResult {
        if (StatementFormatDetector.pdfHeaderOffset(bytes) < 0) {
            throw StatementImportException(
                ImportStage.ROUTE,
                "That file is named like a PDF but is not one — it may " +
                    "be an incomplete download. Re-download the original " +
                    "email attachment and pick that file. Nothing was added.",
            )
        }
        val primary = pdfExtractor.extract(bytes, password)
        // preview.py refusal (out-of-range / >300-char field) is
        // terminal: an alternate layout must not discard it and
        // import around the offending row. Nothing is added.
        var best = try {
            parseExtracted(primary)
        } catch (e: CasRefusalException) {
            throw StatementImportException(
                ImportStage.PARSE,
                e.message
                    ?: "This CAS could not be imported. Nothing was added.",
                e,
            )
        }
        var alternateFailed = false
        if (pdfExtractor is AlternatePdfTextExtractor &&
            alternateRetryNeeded(primary, best)
        ) {
            // The primary layout (positioned cells for depository
            // CAS, sorted text otherwise) can interleave
            // multi-column CAS pages and merge tight columns. A zero-row parse is not the only
            // garbled outcome: holdings-only, or a stray row from a
            // long document, is just as suspect. Retry the other
            // layouts and keep the best evidence — most rows wins,
            // a tie keeps the primary reading.
            var attempt = 1
            while (attempt <= MAX_ALTERNATE_ATTEMPTS) {
                val alternate = try {
                    pdfExtractor.extractAlternate(bytes, password, attempt)
                } catch (e: Exception) {
                    // An alternate-layout failure (including a
                    // spurious wrong-password from that pass) must
                    // not lose the primary reading or its
                    // diagnostic; try the next layout instead.
                    alternateFailed = true
                    attempt++
                    continue
                } ?: break
                val candidate = try {
                    parseExtracted(alternate)
                } catch (e: CasRefusalException) {
                    // Terminal too: a refusal in any reading
                    // refuses the file, never a partial import
                    // from the other layout.
                    throw StatementImportException(
                        ImportStage.PARSE,
                        e.message ?: "This CAS could not be " +
                            "imported. Nothing was added.",
                        e,
                    )
                } catch (e: Exception) {
                    alternateFailed = true
                    attempt++
                    continue
                }
                if (parseScore(candidate) > parseScore(best)) {
                    best = candidate.copy(
                        warnings = listOf(
                            "This statement's layout needed a second " +
                                "reading pass; verify the rows in review.",
                        ) + candidate.warnings,
                    )
                    // Good yield now: no need to pay for more layouts,
                    // and an earlier failed layout no longer makes
                    // these rows suspect.
                    if (!alternateRetryNeeded(alternate, candidate)) {
                        alternateFailed = false
                        break
                    }
                }
                attempt++
            }
        }
        if (best.rowCount() == 0) {
            // The primary diagnostic leads even when an alternate
            // pass failed: it describes the best evidence actually
            // read, not the layout that could not be read at all.
            val diagnostic = emptyResultDiagnostic(primary)
            best = best.copy(
                warnings = diagnostic + best.warnings +
                    if (alternateFailed) {
                        listOf(
                            "A second reading pass in another layout " +
                                "also could not be completed " +
                                "(stage: extract).",
                        )
                    } else {
                        emptyList()
                    },
            )
        } else if (alternateFailed) {
            best = best.copy(
                warnings = best.warnings + listOf(
                    "A second reading pass in another layout could " +
                        "not be completed (stage: extract), so these " +
                        "rows may be incomplete — verify them in review.",
                ),
            )
        }
        return best
    }

    private fun ParseResult.rowCount(): Int =
        transactions.size + holdings.size

    private fun parseScore(result: ParseResult): Int =
        casParseScore(result)

    private fun parseExtracted(extracted: ExtractedText): ParseResult {
        // Preserve page boundaries with form-feed (\u000C) so
        // CasTextParsers / CdslCasParser can scope roster (page 2) vs
        // holdings (page >= 3) instead of scanning flat text.
        val normalized = extracted.pages.joinToString("\u000C") {
            normalizeExtractedCasText(it)
        }
        // CAMS/KFintech: casparser port over positioned atoms is
        // primary; the heuristic text parser is the labelled
        // fallback only (parserPath=heuristic-fallback, scored
        // below the port in casParseScore). MFCentral keeps its
        // heuristic (Chavanni's own positioned parser, not
        // casparser). See mfCasParserKind seam. Watermark
        // evidence preserved from the sorted pass decides the
        // source; depository markers veto the port gate even
        // when the statement mentions CAMS.
        if (extracted.positionedPages.any { it.isNotEmpty() } &&
            !depositoryVetoForPort(normalized, extracted.sourceEvidence)
        ) {
            val hint = MutualFundCasParser.detectSource(
                normalized, extracted.sourceEvidence,
            )
            if (mfCasParserKind(hint) ==
                MfCasParserKind.CAMS_KFIN_CASPARSER_PORT
            ) {
                // Holder PAN only: nominee/co-holder/advisor
                // PANs are skipped; else unknown.
                val fallbackPan = firstHolderPanRaw(normalized)
                val ported = parseCamsCasAtoms(
                    extracted.positionedPages,
                    hint,
                    fallbackPan,
                )
                if (ported != null &&
                    ported.transactions.size + ported.holdings.size > 0
                ) {
                    // Compare yield/warnings with the heuristic
                    // before returning the port result; a port
                    // that skipped schemes or broke balance
                    // continuity must not silently win.
                    val heuristic = try {
                        CasTextParsers.parseText(
                            normalized, extracted.sourceEvidence,
                        )
                    } catch (e: CasRefusalException) {
                        // Refusal is terminal when the port is
                        // suspect; a clean port result is not
                        // blocked by heuristic garble.
                        if (casPortSuspect(ported)) throw e
                        null
                    } catch (e: Exception) {
                        if (casPortSuspect(ported)) throw e
                        null
                    }
                    val chosen = if (heuristic != null) {
                        chooseCasParseResult(ported, heuristic)
                    } else {
                        ported
                    }
                    return chosen.copy(
                        warnings = extracted.warnings + chosen.warnings,
                    )
                }
            }
        }
        val result = CasTextParsers.parseText(
            normalized, extracted.sourceEvidence,
        )
        return result.copy(warnings = extracted.warnings + result.warnings)
    }

    /**
     * First warning shown when a PDF loaded but yielded no rows.
     * Empty when extraction already explained itself (scanned file),
     * so the actionable message is never buried under a generic one.
     */
    private fun emptyResultDiagnostic(primary: ExtractedText): List<String> {
        val readableChars = primary.fullText.count { !it.isWhitespace() }
        if (readableChars == 0) return emptyList()
        val upper = primary.fullText.uppercase()
        val looksLikeCas = "CONSOLIDATED ACCOUNT STATEMENT" in upper ||
            "CAMS" in upper || "KFINTECH" in upper || "MFCENTRAL" in upper ||
            "NSDL" in upper || "CDSL" in upper
        return listOf(
            if (looksLikeCas) {
                "Text was read from this CAS (${primary.pages.size} page(s)) " +
                    "but no transactions or holdings were recognised " +
                    "(stage: parse). For an MF CAS, download the " +
                    "detailed CAS for the full period; for a CDSL/NSDL " +
                    "CAS, check the holdings pages are in this copy. " +
                    "Nothing was added."
            } else {
                "Text was read from this PDF (${primary.pages.size} page(s)) " +
                    "but it does not look like a CAMS, KFintech, " +
                    "MFCentral, NSDL or CDSL CAS (stage: parse). Broker " +
                    "P&L/holdings PDFs are not CAS statements; pick the " +
                    "CAS attachment or a broker CSV/XLSX export. " +
                    "Nothing was added."
            },
        )
    }

    /**
     * Some registrars/brokers mail statements inside a ZIP, often
     * several at once: detailed CAS + summary CAS + P&L, sometimes
     * for more than one holder, nested in folders or a nested ZIP,
     * extensionless or misnamed. Picking the largest entry silently
     * imported the P&L. Instead every statement-like entry is
     * routed by content and parsed (in memory only; entry names are
     * never surfaced — they often embed a PAN), the most
     * detailed-looking result wins (transactions over a holdings
     * summary over a P&L), and the result warns how many
     * statement-like files were not imported and whether more than
     * one PAN is involved. Total decompressed bytes and entry count
     * are capped across nesting (zip-bomb guard); only the best
     * result is retained, entry bytes are discarded after parsing.
     */
    private fun parseZip(
        bytes: ByteArray,
        password: CharArray?,
        budget: ZipDecompressionBudget,
        depth: Int,
    ): ParseResult {
        if (depth > MAX_NESTED_ZIP_DEPTH) {
            throw StatementImportException(
                ImportStage.ROUTE,
                "That ZIP is nested too deeply to be a statement " +
                    "(stage: route). Extract the statement PDF and " +
                    "pick it directly. Nothing was added.",
            )
        }
        var candidateCount = 0
        var bestParsed: ParseResult? = null
        var bestParsedScore = Int.MIN_VALUE
        var bestParsedKey: ZipCandidateKey? = null
        var bestParsedPanSuffixes = emptySet<String>()
        var bestEncryptedScore: Int? = null
        var bestEncryptedKey: ZipCandidateKey? = null
        var bestError: Exception? = null
        var bestErrorPriority = Int.MIN_VALUE
        var bestErrorKey: ZipCandidateKey? = null
        var sawDocx = false
        var streamTruncated = false
        val panSuffixes = mutableSetOf<String>()
        // Extracted-workbook parts (xl/workbook.xml etc.) grouped by
        // folder prefix, for a ZIP that carries a workbook's parts
        // alongside a PDF: the workbook is reconstructed and scored
        // by content like any other candidate.
        val workbookParts = mutableMapOf<String, MutableMap<String, ByteArray>>()
        val workbookPartSizes = mutableMapOf<String, Long>()
        val workbookPrefixes = mutableSetOf<String>()
        val workbookTooLarge = mutableSetOf<String>()

        fun recordError(priority: Int, error: Exception, path: String = "") {
            // Deterministic tie-break: equal-priority errors resolve
            // by entry-path hash, never by ZIP entry order, so the
            // same ZIP re-packed in another order reports the same
            // failure. The path itself is never surfaced.
            val key = ZipCandidateKey(
                score = priority,
                contentHash = StatementFormatDetector.sha256Hex(
                    path.toByteArray(Charsets.UTF_8),
                ),
            )
            if (bestErrorKey == null || key > bestErrorKey!!) {
                bestErrorKey = key
                bestErrorPriority = priority
                bestError = error
            }
        }

        fun considerCandidate(path: String, content: ByteArray, kind: ZipCandidateKind) {
            candidateCount++
            panSuffixes += panSuffixesInName(path)
            val nameScore = zipEntryNameScore(path)
            val result = try {
                when (kind) {
                    ZipCandidateKind.PDF, ZipCandidateKind.XLSX,
                    ZipCandidateKind.CSV -> parseInternal(
                        content, fileName = null, mimeType = null,
                        password = password, budget = budget, depth = depth,
                    )
                    ZipCandidateKind.ZIP -> parseInternal(
                        content, fileName = null, mimeType = null,
                        password = password, budget = budget,
                        depth = depth + 1,
                    )
                    ZipCandidateKind.CAS_TEXT -> {
                        val parsed = CasTextParsers.parseText(
                            normalizeExtractedCasText(
                                content.toString(Charsets.UTF_8),
                            ),
                        )
                        if (parsed.rowCount() == 0) {
                            parsed.copy(
                                warnings = listOf(
                                    "Text was read from this statement " +
                                        "file but no transactions or " +
                                        "holdings were recognised " +
                                        "(stage: parse). Nothing was added.",
                                ) + parsed.warnings,
                            )
                        } else {
                            parsed
                        }
                    }
                    ZipCandidateKind.UNKNOWN -> parseInternal(
                        content,
                        fileName = path.substringAfterLast('/'),
                        mimeType = null, password = password,
                        budget = budget, depth = depth,
                    )
                    ZipCandidateKind.DOCX -> {
                        candidateCount--
                        return
                    }
                }
            } catch (e: ZipBudgetExceededException) {
                throw e
            } catch (e: WrongPdfPasswordException) {
                // Encrypted candidate: score it provisionally from
                // its name so a detailed CAS behind a password is
                // not silently passed over for a readable summary.
                val provisional = ENCRYPTED_CANDIDATE_BASE_SCORE + nameScore
                val key = ZipCandidateKey(
                    score = provisional,
                    nameScore = nameScore,
                    contentHash = StatementFormatDetector.sha256Hex(content),
                )
                if (bestEncryptedKey == null || key > bestEncryptedKey!!) {
                    bestEncryptedKey = key
                    bestEncryptedScore = provisional
                }
                return
            } catch (e: Exception) {
                recordError(nameScore + kind.priority, e, path)
                return
            }
            val resultPanSuffixes =
                listOfNotNull(maskedPanSuffix(result.panMasked)) +
                    result.transactions
                        .mapNotNull { maskedPanSuffix(it.panMasked) } +
                    result.holdings
                        .mapNotNull { maskedPanSuffix(it.panMasked) }
            panSuffixes += resultPanSuffixes
            val score = parsedCandidateScore(result, nameScore)
            // Tie-break beyond the capped score (transactions cap
            // at 200, holdings at 100 in parsedCandidateScore):
            // more rows, then the later statement period, then
            // fewer skipped rows/warnings, then content hash.
            // Entry order never decides, so re-packing the same
            // ZIP cannot change which statement imports.
            val key = ZipCandidateKey(
                score = score,
                nameScore = nameScore,
                transactions = result.transactions.size,
                holdings = result.holdings.size,
                periodEndEpochDay = result.periodEnd?.toEpochDay()
                    ?: Long.MIN_VALUE,
                periodStartEpochDay = result.periodStart?.toEpochDay()
                    ?: Long.MIN_VALUE,
                negSkippedRows = -result.skippedRows,
                negWarnings = -result.warnings.size,
                contentHash = StatementFormatDetector.sha256Hex(content),
            )
            if (bestParsedKey == null || key > bestParsedKey!!) {
                bestParsedKey = key
                bestParsedScore = score
                bestParsed = result
                bestParsedPanSuffixes = resultPanSuffixes.toSet()
            }
        }

        fun considerTooLarge(path: String) {
            candidateCount++
            panSuffixes += panSuffixesInName(path)
            recordError(
                zipEntryNameScore(path),
                StatementImportException(
                    ImportStage.READ,
                    "The statement inside that ZIP is too large " +
                        "to import (stage: read). Extract it and " +
                        "pick the statement file directly.",
                ),
                path,
            )
        }

        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    budget.consumeEntry()
                    if (entry.isDirectory) continue
                    val path = entry.name.replace('\\', '/')
                        .trimStart('/').removePrefix("./")
                    val base = path.substringAfterLast('/')
                    if (isSystemZipEntry(path, base)) {
                        readZipEntry(zip, retainLimit = 0, budget = budget)
                        continue
                    }
                    val packagePart = packagePartOf(path)
                    if (packagePart != null && packagePart.isDocxPart) {
                        if (packagePart.remainder == "word/document.xml") {
                            sawDocx = true
                        }
                        readZipEntry(zip, retainLimit = 0, budget = budget)
                        continue
                    }
                    if (packagePart != null) {
                        // Workbook part: retain for reconstruction.
                        if (packagePart.remainder == "xl/workbook.xml") {
                            workbookPrefixes += packagePart.prefix
                        }
                        val read = readZipEntry(
                            zip, retainLimit = MAX_INNER_BYTES, budget = budget,
                        )
                        val prefix = packagePart.prefix
                        if (read.tooLarge || prefix in workbookTooLarge) {
                            workbookTooLarge += prefix
                            workbookParts.remove(prefix)
                        } else if (read.bytes != null) {
                            val total = (workbookPartSizes[prefix] ?: 0L) +
                                read.bytes.size
                            workbookPartSizes[prefix] = total
                            if (total > MAX_WORKBOOK_PARTS_BYTES) {
                                workbookTooLarge += prefix
                                workbookParts.remove(prefix)
                            } else {
                                workbookParts.getOrPut(prefix) { mutableMapOf() }[
                                    packagePart.remainder
                                ] = read.bytes
                            }
                        }
                        continue
                    }
                    val read = readZipEntry(
                        zip, retainLimit = MAX_INNER_BYTES, budget = budget,
                    )
                    if (read.tooLarge) {
                        val lower = base.lowercase()
                        if (lower.endsWith(".pdf") || lower.endsWith(".csv") ||
                            lower.endsWith(".xlsx") || lower.endsWith(".zip") ||
                            '.' !in base
                        ) {
                            considerTooLarge(path)
                        }
                        continue
                    }
                    val content = read.bytes ?: continue
                    when (val kind = classifyZipEntry(path, content)) {
                        null -> Unit // not statement-like; discard
                        ZipCandidateKind.DOCX -> sawDocx = true
                        else -> considerCandidate(path, content, kind)
                    }
                }
            }
        } catch (e: ZipBudgetExceededException) {
            throw e
        } catch (e: IOException) {
            // Corrupt / password-protected ZIP stream. If a usable
            // statement was already read, keep it and warn the ZIP
            // could not be fully read; otherwise this is the error.
            if (bestParsed == null && bestEncryptedScore == null) {
                throw StatementImportException(
                    ImportStage.ROUTE,
                    "That ZIP could not be opened (stage: route) — it may " +
                        "be password-protected or incomplete. Extract the " +
                        "statement PDF from it and pick that file instead. " +
                        "Nothing was added.",
                    e,
                )
            }
            streamTruncated = true
        }

        // Reconstructed workbooks compete by content with the rest.
        for (prefix in workbookPrefixes) {
            if (streamTruncated) {
                // Parts may be incomplete; count it as not imported
                // rather than guess from a partial workbook.
                candidateCount++
                panSuffixes += panSuffixesInName(prefix)
                continue
            }
            val parts = workbookParts[prefix]
            if (prefix in workbookTooLarge || parts.isNullOrEmpty()) {
                considerTooLarge(prefix)
            } else {
                considerCandidate(
                    prefix + "statement.xlsx",
                    rebuildWorkbook(parts),
                    ZipCandidateKind.XLSX,
                )
            }
        }

        val parsed = bestParsed
        // Once a supplied password has unlocked a detailed parse
        // (transactions, CAS/broker-grade score), a still-locked
        // other file must not prompt-loop: import the detailed
        // file and warn that the other was not imported. A
        // holdings-only summary does not get this pass — the
        // locked detailed file is still preferred.
        val passwordSupplied = password != null &&
            password.any { !it.isWhitespace() }
        val blockingEncryptedScore = if (passwordSupplied &&
            parsed != null && parsed.transactions.isNotEmpty() &&
            bestParsedScore >= 70
        ) {
            null
        } else {
            bestEncryptedScore
        }
        if (parsed != null && parsed.rowCount() == 0 &&
            bestError != null && bestErrorPriority > bestParsedScore &&
            (blockingEncryptedScore == null ||
                bestParsedScore >= blockingEncryptedScore)
        ) {
            // Nothing yielded rows and the most detailed-looking
            // file failed outright: its staged error is more
            // actionable than a zero-row P&L diagnostic.
            throw bestError!!
        }
        if (parsed != null &&
            (blockingEncryptedScore == null ||
                bestParsedScore >= blockingEncryptedScore)
        ) {
            val warnings = mutableListOf<String>()
            if (candidateCount > 1) {
                val notImported = candidateCount - 1
                warnings += "This ZIP contained $candidateCount " +
                    "statement-like files; one was imported and " +
                    "$notImported other " +
                    "statement-like " +
                    (if (notImported == 1) "file was" else "files were") +
                    " not imported. Import " +
                    (if (notImported == 1) "it" else "them") +
                    " separately if " +
                    (if (notImported == 1) "it holds" else "they hold") +
                    " transactions you need."
            }
            if (streamTruncated) {
                warnings += "That ZIP could not be read to the end " +
                    "(stage: route), so some files inside it may " +
                    "not have been imported. Extract the statement " +
                    "files and import any that are missing."
            }
            if (panSuffixes.size > 1 &&
                !(bestParsedPanSuffixes == panSuffixes &&
                    parsed.warnings.any { "PANs" in it })
            ) {
                warnings += if (candidateCount > 1) {
                    "The statement-like files in this ZIP appear to " +
                        "cover more than one PAN/holder. Verify holder " +
                        "attribution in review, and import the other " +
                        "holder's statement separately if needed."
                } else {
                    "This statement appears to cover more than one " +
                        "PAN/holder. Verify holder attribution in review."
                }
            }
            return when {
                warnings.isEmpty() -> parsed
                // Zero rows: the parse diagnostic is the message
                // the UI shows first; ZIP warnings follow it.
                parsed.rowCount() == 0 ->
                    parsed.copy(warnings = parsed.warnings + warnings)
                else -> parsed.copy(warnings = warnings + parsed.warnings)
            }
        }
        // A more detailed-looking encrypted candidate beats a
        // readable summary/P&L: prompt for its password instead of
        // silently importing the lesser file.
        if (bestEncryptedScore != null) throw WrongPdfPasswordException()
        bestError?.let { throw it }
        throw StatementImportException(
            ImportStage.ROUTE,
            if (sawDocx) {
                "No statement was found — a Word document (.docx) is " +
                    "not a statement spreadsheet (stage: route). Save " +
                    "or export the statement as PDF, CSV or XLSX and " +
                    "pick that file. Nothing was added."
            } else {
                "That ZIP does not contain a PDF, CSV, XLSX or nested " +
                    "ZIP statement (stage: route). Extract the " +
                    "statement file and pick it directly. " +
                    "Nothing was added."
            },
        )
    }

    /** Deterministic ZIP candidate ordering; see parseZip. */
    private data class ZipCandidateKey(
        val score: Int,
        val nameScore: Int = 0,
        val transactions: Int = 0,
        val holdings: Int = 0,
        val periodEndEpochDay: Long = Long.MIN_VALUE,
        val periodStartEpochDay: Long = Long.MIN_VALUE,
        val negSkippedRows: Int = 0,
        val negWarnings: Int = 0,
        val contentHash: String = "",
    ) : Comparable<ZipCandidateKey> {
        override fun compareTo(other: ZipCandidateKey): Int =
            compareValuesBy(
                this, other,
                { it.score }, { it.transactions }, { it.holdings },
                { it.periodEndEpochDay }, { it.periodStartEpochDay },
                { it.negSkippedRows }, { it.negWarnings },
                { it.nameScore }, { it.contentHash },
            )
    }

    private enum class ZipCandidateKind(val priority: Int) {
        PDF(10), XLSX(5), CSV(5), CAS_TEXT(5), ZIP(0),
        UNKNOWN(-10), DOCX(-20),
    }

    private data class ZipEntryRead(
        val bytes: ByteArray?,
        val tooLarge: Boolean,
    )

    /**
     * Read one entry, counting every decompressed byte against the
     * shared [budget]. Retains at most [retainLimit] bytes; an
     * entry larger than that is drained (still counted) and
     * reported [ZipEntryRead.tooLarge] so the next entry can be
     * considered instead of aborting the whole ZIP.
     */
    private fun readZipEntry(
        zip: ZipInputStream,
        retainLimit: Int,
        budget: ZipDecompressionBudget,
    ): ZipEntryRead {
        val out = if (retainLimit > 0) ByteArrayOutputStream() else null
        var tooLarge = false
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = zip.read(buffer)
            if (read < 0) break
            budget.consumeBytes(read)
            if (out != null && !tooLarge) {
                if (out.size() + read > retainLimit) {
                    tooLarge = true
                } else {
                    out.write(buffer, 0, read)
                }
            }
        }
        return ZipEntryRead(
            bytes = if (tooLarge) null else out?.toByteArray() ?: ByteArray(0),
            tooLarge = tooLarge,
        )
    }

    private fun isSystemZipEntry(path: String, base: String): Boolean {
        val lower = path.lowercase()
        return "__macosx/" in lower || base.startsWith("._") ||
            base == ".DS_Store" || base.equals("Thumbs.db", ignoreCase = true) ||
            base.equals("desktop.ini", ignoreCase = true)
    }

    private data class PackagePart(
        val prefix: String,
        val remainder: String,
        val isDocxPart: Boolean,
    )

    /**
     * A part of an extracted XLSX/DOCX package inside the ZIP
     * (optionally under a folder prefix), or null for a standalone
     * file. A statement file that merely sits in a folder named
     * `xl`/`word` is not a package part.
     */
    private fun packagePartOf(path: String): PackagePart? {
        val segments = path.split('/').filter { it.isNotEmpty() }
        if (segments.any { it == ".." }) return null
        val rootIndex = segments.indexOfFirst {
            it == "xl" || it == "word" || it == "_rels" ||
                it == "docProps" || it == "[Content_Types].xml"
        }
        if (rootIndex < 0) return null
        val remainder = segments.drop(rootIndex).joinToString("/")
        val prefix = if (rootIndex == 0) {
            ""
        } else {
            segments.take(rootIndex).joinToString("/") + "/"
        }
        val lower = remainder.lowercase()
        val isXmlPart = lower.endsWith(".xml") || lower.endsWith(".rels")
        return when {
            remainder == "[Content_Types].xml" ->
                PackagePart(prefix, remainder, isDocxPart = false)
            lower.startsWith("xl/") &&
                (isXmlPart || lower.startsWith("xl/media/") ||
                    lower.startsWith("xl/embeddings/")) ->
                PackagePart(prefix, remainder, isDocxPart = false)
            lower.startsWith("_rels/") && isXmlPart ->
                PackagePart(prefix, remainder, isDocxPart = false)
            lower.startsWith("docprops/") && isXmlPart ->
                PackagePart(prefix, segments.drop(rootIndex)
                    .joinToString("/"), isDocxPart = false)
            lower.startsWith("word/") &&
                (isXmlPart || lower.startsWith("word/media/") ||
                    lower.startsWith("word/embeddings/")) ->
                PackagePart(prefix, remainder, isDocxPart = true)
            else -> null
        }
    }

    /** Re-zip extracted workbook parts into XLSX bytes. */
    private fun rebuildWorkbook(parts: Map<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(out).use { zip ->
            val ordered = parts.keys.sortedWith(
                compareBy(
                    { name: String ->
                        when (name) {
                            "[Content_Types].xml" -> 0
                            "xl/workbook.xml" -> 1
                            else -> 2
                        }
                    },
                    { name: String -> name },
                ),
            )
            for (name in ordered) {
                zip.putNextEntry(java.util.zip.ZipEntry(name))
                zip.write(parts.getValue(name))
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    /**
     * Route one ZIP entry by content, not by name alone: PDF magic,
     * workbook/document package parts, nested ZIP, CAS text and
     * delimited statement text are recognised extensionless and
     * under wrong names. Null means not statement-like.
     */
    private fun classifyZipEntry(
        path: String,
        content: ByteArray,
    ): ZipCandidateKind? {
        val base = path.substringAfterLast('/').lowercase()
        val namedStatement = base.endsWith(".pdf") || base.endsWith(".csv") ||
            base.endsWith(".xlsx") || base.endsWith(".zip")
        if (content.isEmpty()) {
            return if (namedStatement) ZipCandidateKind.UNKNOWN else null
        }
        if (StatementFormatDetector.pdfHeaderOffset(content) >= 0) {
            return ZipCandidateKind.PDF
        }
        if (content.size >= 2 && content[0] == 'P'.code.toByte() &&
            content[1] == 'K'.code.toByte()
        ) {
            val scan = StatementFormatDetector.scanZipPackage(content)
            return when {
                scan != null && scan.hasWorkbook && !scan.hasWordDocument &&
                    !scan.hasStatementEntry -> ZipCandidateKind.XLSX
                scan != null && scan.hasWordDocument && !scan.hasWorkbook &&
                    !scan.hasStatementEntry -> ZipCandidateKind.DOCX
                // Damaged workbook named .xlsx: route by name so
                // the spreadsheet error is the one recorded.
                scan != null && scan.hasXlParts && !scan.hasWorkbook &&
                    !scan.hasStatementEntry && base.endsWith(".xlsx") ->
                    ZipCandidateKind.UNKNOWN
                // Nested container (workbook+PDF, statements inside),
                // a named zip/xlsx, or an extensionless package:
                // consider it and let the inner choice decide.
                scan != null && (scan.hasStatementEntry || scan.hasWorkbook) ->
                    ZipCandidateKind.ZIP
                namedStatement || '.' !in base -> ZipCandidateKind.ZIP
                else -> null
            }
        }
        if (looksLikeHtml(content)) {
            return if (namedStatement) ZipCandidateKind.UNKNOWN else null
        }
        val textKind = sniffStatementText(content)
        if (textKind != null) return textKind
        return if (namedStatement) ZipCandidateKind.UNKNOWN else null
    }

    /** CAS text or delimited statement text, or null. */
    private fun sniffStatementText(content: ByteArray): ZipCandidateKind? {
        val head = content.copyOfRange(0, minOf(content.size, 16 * 1024))
        if (head.any { it == 0.toByte() }) return null
        val text = head.toString(Charsets.ISO_8859_1)
        val lower = text.lowercase()
        if ("consolidated account statement" in lower) {
            return ZipCandidateKind.CAS_TEXT
        }
        val lines = text.lineSequence()
            .filter { it.isNotBlank() }.take(20).toList()
        val delimiterLines = lines.count { line ->
            listOf(',', ';', '\t', '|').any { delimiter ->
                line.count { it == delimiter } >= 2
            }
        }
        val hasKeyword = STATEMENT_TEXT_KEYWORDS.any { it in lower }
        return if ((delimiterLines >= 2 && hasKeyword) ||
            delimiterLines >= 4
        ) {
            ZipCandidateKind.CSV
        } else {
            null
        }
    }

    /**
     * Name hints for ranking only — never surfaced. Detailed /
     * transaction / tradebook names rank up; summary, holdings and
     * P&L names rank down, so size alone never decides.
     */
    private fun zipEntryNameScore(path: String): Int {
        val name = path.lowercase().replace('_', ' ').replace('-', ' ')
        var score = 0
        if ("detailed" in name || "transaction" in name) score += 45
        if ("tradebook" in name || "order book" in name) score += 35
        if (CAS_NAME.containsMatchIn(name) ||
            "consolidated" in name || "account statement" in name
        ) {
            score += 30
        }
        if ("statement" in name) score += 12
        if ("summary" in name) score -= 40
        if ("p&l" in name || "pnl" in name || "profit" in name ||
            "capital gain" in name
        ) {
            score -= 50
        }
        if ("holdings" in name || "holding" in name ||
            "portfolio snapshot" in name
        ) {
            score -= 25
        }
        if ("dividend" in name || "interest certificate" in name) score -= 20
        return score
    }

    /**
     * Content score for a parsed candidate: transactions are the
     * detailed evidence, a holdings snapshot is summary evidence,
     * and a zero-row P&L is weakest. CAS sources outrank generic
     * tabular parses at equal yield.
     */
    private fun parsedCandidateScore(
        result: ParseResult,
        nameScore: Int,
    ): Int {
        val sourceScore = when (result.source) {
            SourceKind.CAMS_CAS, SourceKind.KFINTECH_CAS,
            SourceKind.MFCENTRAL_CAS, SourceKind.NSDL_CAS,
            SourceKind.CDSL_CAS -> 70
            SourceKind.ZERODHA_TRADEBOOK, SourceKind.GROWW,
            SourceKind.KUVERA, SourceKind.UPSTOX, SourceKind.KOTAK_NEO -> 45
            SourceKind.XLSX, SourceKind.GENERIC_CSV,
            SourceKind.COLUMN_MAPPING, SourceKind.CHAVANNI_CSV,
            SourceKind.STATEMENT_V1 -> 15
            SourceKind.UNKNOWN -> 0
        }
        return sourceScore + nameScore +
            minOf(result.transactions.size, 200) * 3 +
            minOf(result.holdings.size, 100) +
            if (result.rowCount() == 0) -30 else 0
    }

    /** Last-four PAN digits named in an entry path; values only. */
    private fun panSuffixesInName(path: String): Set<String> =
        PAN_IN_NAME.findAll(path.uppercase())
            .map { it.groupValues[1] }.toSet()

    private fun looksLikeHtml(bytes: ByteArray): Boolean {
        val head = bytes.copyOfRange(0, minOf(bytes.size, 512))
            .toString(Charsets.ISO_8859_1).trimStart().lowercase()
        return head.startsWith("<!doctype html") || head.startsWith("<html")
    }

    private companion object {
        const val MAX_ALTERNATE_ATTEMPTS = 3
        const val MAX_INNER_BYTES = 64 * 1024 * 1024
        const val MAX_WORKBOOK_PARTS_BYTES = 64L * 1024 * 1024
        const val MAX_NESTED_ZIP_DEPTH = 3
        const val ENCRYPTED_CANDIDATE_BASE_SCORE = 85
        val CAS_NAME = Regex("\\bcas\\b")
        val PAN_IN_NAME = Regex("\\b[A-Z]{5}([0-9]{4})[A-Z]\\b")
        val STATEMENT_TEXT_KEYWORDS = listOf(
            "date", "symbol", "isin", "quantity", "amount", "folio",
            "transaction", "trade", "scheme", "units", "nav",
            "purchase", "redemption", "holding", "statement",
        )
    }
}

/**
 * Shared decompression budget for one picked file: total bytes and
 * entry count across the outer ZIP and every nested ZIP inside it,
 * so nesting cannot multiply the cap. Exceeding it is fatal to the
 * import (a zip bomb must not fall back to a lesser candidate).
 */
private class ZipDecompressionBudget(
    private var remainingBytes: Long = MAX_TOTAL_DECOMPRESSED_BYTES,
    private var remainingEntries: Int = MAX_ZIP_ENTRIES_TOTAL,
) {
    fun consumeBytes(count: Int) {
        remainingBytes -= count
        if (remainingBytes < 0) {
            throw ZipBudgetExceededException(
                ImportStage.READ,
                "That ZIP expands to more than 128 MB, too much " +
                    "for a statement (stage: read). Extract the " +
                    "statement PDF and pick it directly. " +
                    "Nothing was added.",
            )
        }
    }

    fun consumeEntry() {
        remainingEntries--
        if (remainingEntries < 0) {
            throw ZipBudgetExceededException(
                ImportStage.ROUTE,
                "That ZIP contains too many files to be a " +
                    "statement (stage: route). Extract the " +
                    "statement PDF and pick it directly. " +
                    "Nothing was added.",
            )
        }
    }

    private companion object {
        const val MAX_TOTAL_DECOMPRESSED_BYTES = 128L * 1024 * 1024
        const val MAX_ZIP_ENTRIES_TOTAL = 1024
    }
}

private class ZipBudgetExceededException(
    stage: ImportStage,
    message: String,
) : StatementImportException(stage, message)

/**
 * Ledger events as dedup input. The stored ingest fingerprint
 * (`ingest:<sha256>` dedup key) is passed through, so re-importing the
 * same statement classifies every row Duplicate exactly; material
 * fields are also filled for near-match conflict detection. Import
 * provenance (the batch that created or duplicate-matched the event)
 * supplies the exact source kind and external id the ledger event
 * itself does not store, so the same-external-id, proven-distinct
 * trade-id and cross-source date-shift rules in buildPreview can
 * fire against stored rows, not only within one file.
 */
fun existingTransactions(data: PortfolioData): List<ExistingTransaction> {
    val reversedIds = data.events.filterIsInstance<Reversal>()
        .map { it.reversesEventId }.toSet()
    return data.events
        .filter { it !is Reversal && it.id !in reversedIds }
        .map { event ->
            val instrument = data.instrumentsById[event.meta.instrumentId]
            val isMutualFund = instrument?.assetClass == AssetClass.MUTUAL_FUND
            val (type, quantity, price, amount) = when (event) {
                is Buy -> Quad(
                    if (isMutualFund) TxType.PURCHASE else TxType.BUY,
                    event.quantity, event.pricePerUnit,
                    event.resolvedTotalCost?.amount,
                )
                is Sell -> Quad(
                    if (isMutualFund) TxType.REDEMPTION else TxType.SELL,
                    event.quantity, event.pricePerUnit,
                    event.resolvedProceeds?.amount,
                )
                is DividendReinvest -> Quad(
                    TxType.DIVIDEND_REINVEST,
                    event.quantity, event.pricePerUnit,
                    // Lot cost incl. charges, mirroring Buy: the
                    // cancelled-leg gross recovery subtracts the
                    // separately-stated charges back out to reach
                    // the printed dividend amount.
                    event.resolvedTotalCost?.amount,
                )
                is Dividend -> Quad(TxType.DIVIDEND, event.quantityHeld, null, event.amount.amount)
                is Interest -> Quad(TxType.INTEREST, null, null, event.amount.amount)
                is Fee -> Quad(TxType.CHARGE, null, null, event.amount.amount)
                is TransferIn -> Quad(
                    TxType.TRANSFER_IN, event.quantity, event.costPerUnit,
                    event.resolvedTotalCost?.amount,
                )
                is TransferOut -> Quad(TxType.TRANSFER_OUT, event.quantity, null, null)
                is OpeningLot -> Quad(
                    if (isMutualFund) TxType.PURCHASE else TxType.BUY,
                    event.quantity, event.costPerUnit,
                    event.resolvedTotalCost?.amount,
                )
                else -> Quad(null, null, null, null)
            }
            val account = data.accountsById[event.meta.accountId]
            // Owner PAN of the account when the event itself
            // carries no person: cross-source matching keys on
            // the account owner's PAN (oracle a.owner_pan), and
            // an unknown candidate PAN must not pass it.
            val person = data.peopleById[event.meta.personId]
                ?: account?.let { data.peopleById[it.personId] }
            val provenance = data.importProvenance[event.id]
            // Exact source from import provenance when known.
            // Without it (manual entry, reassigned/restored copy)
            // transfers still carry a marker source: settlement
            // must tell a depository delivery (CAS import) from a
            // manual gift or broker transfer.
            val sourceKind = provenance?.let {
                runCatching { SourceKind.valueOf(it.sourceKind) }
                    .getOrNull()
            } ?: when {
                event is TransferIn || event is TransferOut ->
                    if (event.meta.source ==
                        com.homefolio.model.EventSource.CAS_IMPORT
                    ) {
                        SourceKind.CDSL_CAS
                    } else {
                        SourceKind.GENERIC_CSV
                    }
                else -> SourceKind.UNKNOWN
            }
            // The label suffix is one identity slot: an MF folio
            // identity hash (CAS) or a broker account hash
            // (Zerodha/Upstox/Kotak/Kuvera, persisted by
            // resolveAccount). Provenance decides which; without
            // it, MF-folio accounts carry the folio hash and
            // demat/other accounts the account hash.
            val identitySuffix = account?.label
                ?.let { ACCOUNT_HASH_SUFFIX.find(it) }
                ?.groupValues?.get(1)
            val suffixIsAccountHash = when (sourceKind) {
                SourceKind.ZERODHA_TRADEBOOK, SourceKind.UPSTOX,
                SourceKind.KOTAK_NEO, SourceKind.KUVERA -> true
                SourceKind.CAMS_CAS, SourceKind.KFINTECH_CAS,
                SourceKind.MFCENTRAL_CAS -> false
                else -> account?.type != AccountType.MF_FOLIO
            }
            ExistingTransaction(
                id = event.id.toString(),
                source = sourceKind,
                externalId = provenance?.externalId
                    ?.trim()?.ifEmpty { null },
                instrument = restoredInstrumentRef(
                    instrument = instrument,
                    folioMasked = if (
                        account?.type == AccountType.MF_FOLIO
                    ) {
                        account.identifierMasked
                    } else {
                        null
                    },
                    sourceKind = sourceKind,
                ),
                accountMasked = account?.identifierMasked,
                panMasked = person?.panMasked,
                type = type,
                tradeDate = event.meta.businessDate,
                quantity = quantity,
                price = price,
                amount = amount,
                currency = "INR",
                // Charges inside the resolved amount, so
                // cancelled-leg matching can recover the gross
                // amount the statement printed.
                charges = when (event) {
                    is Buy -> event.fees?.amount
                    is DividendReinvest -> event.fees?.amount
                    is Sell -> event.fees?.amount
                    else -> null
                },
                // Identity hash suffix from the stored account
                // label: folio hash for cancelled-leg scoping, or
                // broker account hash so masked-collision
                // accounts (ABC1234 vs XYZ1234, both XXX1234)
                // stay distinct in dedup. Prefix agreement with
                // the parser's full hash is Pipeline's
                // identityHashesAgree.
                openingOnly = event is OpeningLot,
                mfIdentityHash = identitySuffix
                    .takeUnless { suffixIsAccountHash },
                accountHash = identitySuffix
                    .takeIf { suffixIsAccountHash },
                fingerprint = event.meta.dedupKey
                    ?.removePrefix("ingest:")
                    // A reassigned copy keeps the original fingerprint
                    // before its :reassign: suffix, so re-importing the
                    // statement still dedups against the copy.
                    ?.substringBefore(":reassign:")
                    ?.takeIf { it.length == 64 },
            )
        }
}

/**
 * Stored instrument -> dedup [InstrumentRef], restoring the
 * parser identity the ledger row itself does not carry.
 *
 * Legacy Zerodha Coin rows keyed AMFI:SYMBOL (exchange AMFI, no
 * explicit inst_key); the parity parser keys the same scheme
 * NSE:SYMBOL with exchange AMFI and kind mutual_fund/etf. The
 * deterministic instrument id still records which identity
 * created the row, so reconstruction restores
 * instrumentKey/exchange/kind from it: a legacy AMFI:SYMBOL row
 * and its new NSE:SYMBOL twin then dedup as one instrument
 * instead of a bare symbol that matches anything. BSE/NSE
 * equity ids restore their own exchange; an MF-asset Zerodha
 * row without a deterministic id (manual/restored) restores
 * the Coin form. Anything else stays bare — never guessed.
 */
private fun restoredInstrumentRef(
    instrument: Instrument?,
    folioMasked: String?,
    sourceKind: SourceKind,
): InstrumentRef {
    val symbol = instrument?.symbol?.trim()?.uppercase()
        ?.ifEmpty { null }
    val base = InstrumentRef(
        isin = instrument?.isin,
        symbol = instrument?.symbol,
        name = instrument?.name,
        folioMasked = folioMasked,
    )
    if (instrument == null || symbol == null) return base
    fun deterministic(identity: String) =
        StatementIdentityResolver.deterministicId(
            "instrument:$identity",
        )
    val isMutualFund =
        instrument.assetClass == AssetClass.MUTUAL_FUND
    val mfKind = if (isMutualFund) "mutual_fund" else "etf"
    return when {
        instrument.id == deterministic("AMFI:$symbol") ->
            base.copy(
                kind = mfKind,
                exchange = "AMFI",
                instrumentKey = instrument.isin
                    ?.trim()?.uppercase()?.ifEmpty { null }
                    ?: "NSE:$symbol",
            )
        instrument.id == deterministic("NSE:$symbol") ->
            if (isMutualFund) {
                base.copy(
                    kind = "mutual_fund",
                    exchange = "AMFI",
                    instrumentKey = "NSE:$symbol",
                )
            } else {
                base.copy(
                    kind = "equity",
                    exchange = "NSE",
                    instrumentKey = "NSE:$symbol",
                )
            }
        instrument.id == deterministic("BSE:$symbol") ->
            base.copy(
                kind = "equity",
                exchange = "BSE",
                instrumentKey = "BSE:$symbol",
            )
        sourceKind == SourceKind.ZERODHA_TRADEBOOK &&
            isMutualFund ->
            base.copy(
                kind = "mutual_fund",
                exchange = "AMFI",
                instrumentKey = instrument.isin
                    ?.trim()?.uppercase()?.ifEmpty { null }
                    ?: "NSE:$symbol",
            )
        else -> base
    }
}

private data class Quad(
    val type: TxType?,
    val quantity: java.math.BigDecimal?,
    val price: java.math.BigDecimal?,
    val amount: java.math.BigDecimal?,
)

private val ACCOUNT_HASH_SUFFIX =
    Regex("·([0-9a-f]{8})$")

/** Last four PAN digits from any masked form (XXXXX1234F, ••••••4821). */
internal fun maskedPanSuffix(masked: String?): String? =
    masked?.filter { it.isDigit() }?.takeLast(4)?.takeIf { it.length == 4 }

/** Display/storage masked form used across the app: ••••••4821. */
internal fun displayMaskedPan(masked: String?): String? =
    maskedPanSuffix(masked)?.let { "••••••$it" }

/**
 * Canonical identity of a masked account/folio reference. The same
 * folio arrives as `XXXXXX4821`, `••••••4821`, `XXXX-4821` or
 * `**4821` depending on source; comparing verbatim created a second
 * account (and a second deterministic id) for one folio. A masked
 * reference keys on its visible part only — mask glyph and mask
 * length are presentation, and two folios that mask to the same
 * visible part were already indistinguishable. An unmasked
 * reference keys on its full value and never equals a masked one.
 * Label prefixes ("Folio ••4821") are dropped.
 */
internal fun canonicalMaskedRefKey(ref: String?): String? {
    if (ref.isNullOrBlank()) return null
    val upper = ref.uppercase()
    var alnum = upper.replace(Regex("[•·*]"), "X")
        .replace(Regex("[^A-Z0-9]"), "")
    for (label in listOf(
        "FOLIONO", "FOLIO", "ACCOUNTNO", "ACCOUNT",
        "CLIENTID", "CLIENT", "BOID", "DPID",
    )) {
        if (alnum.startsWith(label) && alnum.length > label.length) {
            alnum = alnum.removePrefix(label)
            break
        }
    }
    if (alnum.isEmpty()) return null
    val visible = alnum.trimStart('X')
    return if (visible.length < alnum.length) {
        "masked:" + visible.ifEmpty { alnum }
    } else {
        "full:$alnum"
    }
}

/**
 * Display form of a masked reference: `XXXX` + visible part.
 * A full (unmasked) reference — e.g. a CAMS folio printed in
 * full — is masked to its last 4 here: raw account numbers are
 * never stored (AccountEntity init rejects them, so returning
 * the raw ref made Room commit throw) and never shown in a label.
 */
internal fun canonicalMaskedRefDisplay(ref: String?): String? {
    val key = canonicalMaskedRefKey(ref) ?: return null
    val full = key.removePrefix("full:")
    return when {
        key.startsWith("masked:") ->
            "XXXX" + key.removePrefix("masked:")
        // Digit-bearing full ref = a real folio/client number.
        full.any { it.isDigit() } -> "XXXX" + full.takeLast(4)
        // No digits = an unidentified-account placeholder label
        // (ZERODHA-PRIMARY), not a number; it must round-trip
        // verbatim or dedup/conflict matching loses the account.
        else -> ref?.trim()
    }
}

/**
 * Matches parsed rows to stored people/accounts/instruments, creating
 * deterministic-id reference data for anything new. Deterministic ids
 * (name-based UUIDs) make re-imports resolve to the same rows even
 * before the first commit lands, and INSERT-IGNORE keeps it safe.
 */
class StatementIdentityResolver(
    private val data: PortfolioData,
    private val source: SourceKind,
) : ImportIdentityResolver {

    val plannedPeople = linkedMapOf<UUID, Person>()
    val plannedAccounts = linkedMapOf<UUID, Account>()
    val plannedInstruments = linkedMapOf<UUID, Instrument>()

    override fun resolve(transaction: ParsedTransaction): MappingContext? =
        resolve(
            transaction.panMasked, transaction.accountMasked,
            transaction.instrument, transaction.rawFields["kind"],
            transaction.rawFields["amc"],
            transaction.rawFields["mfIdentityHash"],
            transaction.rawFields["holderIdentityHash"],
            transaction.rawFields["mfIdentityHashLegacy"],
            // Full-reference account hash (ABC1234 vs XYZ1234
            // mask identically); rawFields mirror is the
            // fallback for rows rebuilt from raw fields.
            transaction.accountHash
                ?: transaction.rawFields["account_hash"],
        )

    fun resolve(holding: ParsedHolding): MappingContext? =
        resolve(
            holding.panMasked, holding.accountMasked,
            holding.instrument, holding.rawFields["kind"],
            holding.rawFields["amc"],
            holding.rawFields["mfIdentityHash"],
            holding.rawFields["holderIdentityHash"],
            holding.rawFields["mfIdentityHashLegacy"],
            holding.rawFields["account_hash"]
                ?: holding.rawFields["accountHash"],
        )

    private fun resolve(
        panMasked: String?,
        accountMasked: String?,
        ref: InstrumentRef,
        kindHint: String? = null,
        amc: String? = null,
        mfIdentityHash: String? = null,
        holderIdentityHash: String? = null,
        mfIdentityHashLegacy: String? = null,
        accountHash: String? = null,
    ): MappingContext? {
        if (ref.identityKey() == null) return null
        val person = resolvePerson(panMasked, holderIdentityHash)
        if (person == null) {
            // Ambiguous holder: review question, not a silent merge.
            val instrument = resolveInstrument(ref, kindHint)
            return MappingContext(
                accountId = deterministicId("account:ambiguous-holder"),
                instrumentId = instrument.id,
                personId = null,
                reviewReason = ambiguousHolderReason,
            )
        }
        val instrument = resolveInstrument(ref, kindHint)
        val account = resolveAccount(
            person, accountMasked ?: ref.folioMasked,
            instrument.assetClass, amc, mfIdentityHash,
            mfIdentityHashLegacy, accountHash,
        )
        return MappingContext(
            accountId = account.id,
            instrumentId = instrument.id,
            personId = person.id,
        )
    }

    // Legacy generic accounts (institution = registrar label, no
    // AMC/folio-hash identity) claimed by one AMC in this session
    // must not be re-claimed by a second AMC sharing the folio mask.
    private val legacyAccountClaims = mutableMapOf<UUID, String>()

    private var ambiguousHolderReason: String =
        "Holder could not be identified uniquely; assign the person in review"

    private fun resolvePerson(
        panMasked: String?,
        holderIdentityHash: String? = null,
    ): Person? {
        val suffix = maskedPanSuffix(panMasked)
        val known = data.people + plannedPeople.values
        // Holder identity hash distinguishes holders who share
        // masked PAN digits: a planned hash-person wins before
        // suffix ambiguity is declared, and new holders are
        // planned under the hash id, never merged by suffix.
        val hashId = holderIdentityHash?.trim()?.lowercase()
            ?.takeIf { it.isNotEmpty() }
            ?.let { deterministicId("person:pan-hash:$it") }
        if (hashId != null) {
            known.firstOrNull { it.id == hashId }?.let { return it }
        }
        if (suffix != null) {
            val suffixMatches = known.filter {
                maskedPanSuffix(it.panMasked) == suffix
            }.distinctBy { it.id }
            if (hashId != null && suffixMatches.any {
                    it.id in plannedPeople && it.id != hashId &&
                        it.id != deterministicId("person:pan:$suffix")
                }
            ) {
                // Another holder with the same PAN digits was
                // already planned under a different identity
                // hash: this is a distinct person, not a merge
                // and not an ambiguity.
                val person = Person(
                    id = hashId,
                    displayName = "Holder ••$suffix",
                    panMasked = displayMaskedPan(panMasked),
                    relationship = "Statement holder",
                )
                plannedPeople[person.id] = person
                return person
            }
            if (suffixMatches.size > 1) {
                ambiguousHolderReason = "PAN ending $suffix matches " +
                    "${suffixMatches.size} people; assign the holder in review " +
                    "instead of merging them"
                return null
            }
            suffixMatches.firstOrNull()?.let { return it }
            // Sample/manual accounts carry the masked identifier.
            val accountPersonIds = (data.accounts + plannedAccounts.values)
                .filter { maskedPanSuffix(it.identifierMasked) == suffix }
                .mapNotNull { it.personId }.distinct()
            if (accountPersonIds.size > 1) {
                ambiguousHolderReason = "PAN ending $suffix matches accounts " +
                    "of ${accountPersonIds.size} people; assign the holder in review"
                return null
            }
            known.firstOrNull { it.id == accountPersonIds.firstOrNull() }
                ?.let { return it }
            val person = Person(
                id = hashId ?: deterministicId("person:pan:$suffix"),
                displayName = "Holder ••$suffix",
                panMasked = displayMaskedPan(panMasked),
                relationship = "Statement holder",
            )
            plannedPeople[person.id] = person
            return person
        }
        // No PAN: only attribute when exactly one person is known.
        // Several people + no PAN is a review question, never a
        // silent merge into a default holder.
        if (known.isEmpty()) {
            val person = Person(
                id = deterministicId("person:import-default"),
                displayName = "You",
                relationship = "Statement holder",
            )
            plannedPeople[person.id] = person
            return person
        }
        known.singleOrNull()?.let { return it }
        ambiguousHolderReason = "Statement has no PAN and ${known.size} " +
            "people are known; assign the holder in review"
        return null
    }

    private fun resolveAccount(
        person: Person,
        maskedRef: String?,
        assetClass: AssetClass,
        amc: String? = null,
        mfIdentityHash: String? = null,
        mfIdentityHashLegacy: String? = null,
        accountHash: String? = null,
    ): Account {
        // Account identity is AMC + folio identity hash
        // (cas_pdf.py:976 account_key("mf_folio", amc, folio_no));
        // the display identifier stays masked. The same folio
        // number/mask under two AMCs is two accounts. Broker
        // rows carry the same idea as accountHash (hash of the
        // full client id): ABC1234 and XYZ1234 both mask to
        // XXX1234 but are two accounts. Either hash persists
        // as the label's ·<8hex> suffix (the mfIdentityHash
        // pattern) and reads back in existingTransactions;
        // the folio hash wins the slot when both are present,
        // as no parser emits both for one row.
        val amcName = amc?.replace(Regex("\\s+"), " ")?.trim()
            ?.takeIf { it.isNotEmpty() && it.uppercase() != "UNKNOWN" }
        val cleanAccountHash = accountHash?.trim()?.lowercase()
            ?.ifEmpty { null }
        val identitySuffix = mfIdentityHash?.trim()?.lowercase()
            ?.ifEmpty { null }?.take(8)
            ?: cleanAccountHash?.take(8)
        val legacySuffix = mfIdentityHashLegacy?.take(8)
        val amcKey = amcName?.let(::canonicalAmcKey)
        val known = data.accounts + plannedAccounts.values
        // X-mask canonicalisation for every source: depository rows
        // emit ••••••<last4>, MF folios XXXXXX<last4>, manual
        // accounts either; all are the same account. Matching keys
        // on the visible part (canonicalMaskedRefKey); the planned
        // display keeps the depository bullet form for demat
        // sources and the X form elsewhere.
        val canonicalKey = canonicalMaskedRefKey(maskedRef)
        val canonicalRef = if (source == SourceKind.NSDL_CAS ||
            source == SourceKind.CDSL_CAS
        ) {
            canonicalDepositoryMask(maskedRef)
        } else {
            canonicalMaskedRefDisplay(maskedRef)
        }
        if (canonicalKey != null) {
            // Stored display is always masked (see
            // canonicalMaskedRefDisplay), so a full incoming ref
            // also matches its stored masked tail; the hash/AMC
            // guards below still decide between collisions.
            val maskedTailKey = canonicalKey
                .takeIf {
                    it.startsWith("full:") &&
                        it.removePrefix("full:").any { c -> c.isDigit() }
                }
                ?.let { "masked:" + it.removePrefix("full:").takeLast(4) }
            val candidates = known.filter {
                val storedKey = canonicalMaskedRefKey(it.identifierMasked)
                it.personId == person.id &&
                    (storedKey == canonicalKey || storedKey == maskedTailKey)
            }
            if (amcName != null || identitySuffix != null) {
                // Candidate match requires hash-suffix agreement
                // when a hash is present: institution (AMC) alone
                // must never merge a different folio that shares
                // the mask. Legacy-hash suffix agreement also
                // matches accounts created before canonical AMC.
                // AMC spelling variants compare by canonical key.
                fun hashAgrees(account: Account): Boolean {
                    if (identitySuffix == null) return true
                    val labelSuffix = ACCOUNT_HASH_SUFFIX
                        .find(account.label)?.groupValues?.get(1)
                    return labelSuffix == identitySuffix ||
                        (legacySuffix != null &&
                            labelSuffix == legacySuffix)
                }
                candidates.firstOrNull {
                    hashAgrees(it) &&
                        ACCOUNT_HASH_SUFFIX.containsMatchIn(it.label)
                }?.let { return it }
                // No hash suffix on the candidate: canonical AMC
                // match only when it is the sole candidate, so
                // two same-mask folios never merge by AMC alone.
                if (candidates.size == 1 && amcKey != null &&
                    canonicalAmcKey(candidates[0].institution) == amcKey &&
                    !ACCOUNT_HASH_SUFFIX.containsMatchIn(
                        candidates[0].label,
                    )
                ) {
                    return candidates[0]
                }
                // Legacy generic account (registrar-label
                // institution, no AMC identity): reuse only when
                // it is the sole candidate and no other AMC has
                // claimed it in this session. Same for a legacy
                // broker account created before accountHash was
                // persisted (source-label institution, no label
                // suffix): the first identified import claims
                // it, a second masked-collision account in the
                // same session plans distinct instead of merging.
                val genericLabels = setOf(
                    "CAMS", "KFintech", "MFCentral", "NSDL", "CDSL",
                )
                val legacy = candidates.filter {
                    it.institution == null ||
                        it.institution in genericLabels ||
                        (cleanAccountHash != null &&
                            it.institution == sourceLabel(source) &&
                            !ACCOUNT_HASH_SUFFIX
                                .containsMatchIn(it.label))
                }
                if (legacy.size == 1 && candidates.size == 1) {
                    // Claim by identity, not AMC alone: a second
                    // folio/account under the same AMC sharing
                    // the mask must not re-claim the legacy row.
                    val claimKey = identitySuffix
                        ?: amcKey.orEmpty()
                    val claimedBy = legacyAccountClaims[legacy[0].id]
                    if (claimedBy == null || claimedBy == claimKey) {
                        legacyAccountClaims[legacy[0].id] = claimKey
                        return legacy[0]
                    }
                }
                // Otherwise fall through and plan a distinct
                // AMC-scoped account instead of merging masks.
            } else {
                candidates.firstOrNull()?.let { return it }
            }
        }
        val type = when (source) {
            SourceKind.CAMS_CAS, SourceKind.KFINTECH_CAS,
            SourceKind.MFCENTRAL_CAS, SourceKind.KUVERA -> AccountType.MF_FOLIO
            SourceKind.NSDL_CAS, SourceKind.CDSL_CAS,
            SourceKind.ZERODHA_TRADEBOOK, SourceKind.UPSTOX,
            SourceKind.KOTAK_NEO -> AccountType.DEMAT
            SourceKind.GROWW -> if (assetClass == AssetClass.MUTUAL_FUND) {
                AccountType.MF_FOLIO
            } else {
                AccountType.DEMAT
            }
            else -> if (assetClass == AssetClass.MUTUAL_FUND) {
                AccountType.MF_FOLIO
            } else if (assetClass == AssetClass.EQUITY ||
                assetClass == AssetClass.SGB
            ) {
                AccountType.DEMAT
            } else {
                AccountType.OTHER
            }
        }
        val label = buildString {
            append(amcName ?: sourceLabel(source))
            if (canonicalRef != null) append(" ").append(canonicalRef)
            if (identitySuffix != null) {
                append(" ·").append(identitySuffix)
            }
        }
        known.firstOrNull {
            it.personId == person.id && it.label == label
        }?.let { return it }
        val account = Account(
            id = deterministicId(
                "account:${person.id}:$type:" +
                    (mfIdentityHash?.let { "mf:$it" }
                        ?: cleanAccountHash?.let { "acct:$it" }
                        ?: amcKey?.let {
                            "amc:$it:${canonicalKey ?: label}"
                        }
                        ?: (canonicalKey ?: label)),
            ),
            personId = person.id,
            type = type,
            label = label,
            institution = amcName ?: sourceLabel(source),
            identifierMasked = canonicalRef,
        )
        plannedAccounts[account.id] = account
        return account
    }

    private fun resolveInstrument(ref: InstrumentRef, kindHint: String? = null): Instrument {
        val known = data.instruments + plannedInstruments.values
        ref.isin?.uppercase()?.let { isin ->
            known.firstOrNull { it.isin?.uppercase() == isin }?.let { return it }
        }
        // Symbol/name matching must never merge two different ISINs
        // (same ticker reused, same fund name in another plan): only
        // match a known instrument whose ISIN is absent or identical.
        val refIsin = ref.isin?.trim()?.uppercase()?.ifEmpty { null }
        fun isinCompatible(knownIsin: String?): Boolean =
            refIsin == null || knownIsin.isNullOrBlank() ||
                knownIsin.trim().uppercase() == refIsin
        // Legacy AMFI:SYMBOL alias: Coin MF rows once keyed
        // AMFI:SYMBOL, the parity parser keys NSE:SYMBOL with
        // exchange AMFI. A mutual-fund/etf ref matches the
        // stored instrument under either deterministic
        // identity before the generic symbol match, so an
        // equity twin sharing the symbol cannot win and the
        // scheme never splits into two instruments. Equity
        // refs do not cross-match the AMFI identity.
        val aliasSymbol = ref.symbol?.trim()?.uppercase()
            ?.ifEmpty { null }
        val isMfRef = kindHint == "mutual_fund" ||
            kindHint == "etf" ||
            ref.exchange?.trim()?.uppercase() == "AMFI" ||
            ref.identityKey()?.startsWith("AMFI:") == true
        if (aliasSymbol != null && isMfRef) {
            known.firstOrNull {
                (it.id == deterministicId(
                    "instrument:AMFI:$aliasSymbol",
                ) || it.id == deterministicId(
                    "instrument:NSE:$aliasSymbol",
                )) && isinCompatible(it.isin)
            }?.let { return it }
        }
        ref.symbol?.trim()?.uppercase()?.let { symbol ->
            known.firstOrNull {
                it.symbol?.uppercase() == symbol && isinCompatible(it.isin)
            }?.let { return it }
        }
        val name = ref.name?.trim()?.takeIf { it.isNotEmpty() }
        if (name != null) {
            known.firstOrNull {
                it.name.equals(name, ignoreCase = true) && isinCompatible(it.isin)
            }?.let { return it }
        }
        val displayName = name ?: ref.symbol ?: ref.isin ?: "Unknown instrument"
        val isinUpper = ref.isin?.trim()?.uppercase()
        val isGrowwMf = source == SourceKind.GROWW && (
            ref.folioMasked != null ||
                (ref.symbol.isNullOrBlank() && isinUpper?.startsWith("INF") == true) ||
                (ref.symbol.isNullOrBlank() &&
                    displayName.contains("FUND", ignoreCase = true) &&
                    !displayName.contains("ETF", ignoreCase = true))
            )
        val isDematMf = source in setOf(SourceKind.NSDL_CAS, SourceKind.CDSL_CAS) &&
            isinUpper?.startsWith("INF") == true &&
            (ref.folioMasked != null ||
                (displayName.contains("FUND", ignoreCase = true) &&
                    !displayName.contains("ETF", ignoreCase = true)))
        val assetClass = when {
            kindHint == "mutual_fund" -> AssetClass.MUTUAL_FUND
            kindHint == "etf" -> AssetClass.EQUITY
            kindHint == "sgb" -> AssetClass.SGB
            kindHint == "equity" -> AssetClass.EQUITY
            com.homefolio.tax.SgbTranches.lookup(ref.isin, ref.symbol) != null ||
                displayName.contains("GOLDBOND", ignoreCase = true) ||
                displayName.contains("SGB", ignoreCase = true) -> AssetClass.SGB
            source in MF_SOURCES || isGrowwMf || isDematMf -> AssetClass.MUTUAL_FUND
            source in EQUITY_SOURCES -> AssetClass.EQUITY
            else -> AssetClass.OTHER
        }
        // A legacy-form AMFI:SYMBOL ref plans under the new
        // NSE:SYMBOL identity, so the next parity-parser row
        // resolves to this same instrument.
        val plannedIdentity = if (
            aliasSymbol != null && isMfRef &&
            ref.identityKey() == "AMFI:$aliasSymbol"
        ) {
            "NSE:$aliasSymbol"
        } else {
            ref.identityKey()
        }
        val instrument = Instrument(
            id = deterministicId("instrument:$plannedIdentity"),
            assetClass = assetClass,
            name = displayName,
            isin = isinUpper,
            symbol = ref.symbol?.trim()?.uppercase(),
        )
        plannedInstruments[instrument.id] = instrument
        return instrument
    }

    companion object {
        private val MF_SOURCES = setOf(
            SourceKind.CAMS_CAS, SourceKind.KFINTECH_CAS,
            SourceKind.MFCENTRAL_CAS, SourceKind.KUVERA,
        )
        private val EQUITY_SOURCES = setOf(
            SourceKind.NSDL_CAS, SourceKind.CDSL_CAS,
            SourceKind.ZERODHA_TRADEBOOK, SourceKind.UPSTOX,
            SourceKind.KOTAK_NEO, SourceKind.GROWW,
        )

        fun deterministicId(key: String): UUID =
            UUID.nameUUIDFromBytes("homefolio:$key".toByteArray(Charsets.UTF_8))

        fun sourceLabel(source: SourceKind): String = when (source) {
            SourceKind.CAMS_CAS -> "CAMS"
            SourceKind.KFINTECH_CAS -> "KFintech"
            SourceKind.MFCENTRAL_CAS -> "MFCentral"
            SourceKind.NSDL_CAS -> "NSDL"
            SourceKind.CDSL_CAS -> "CDSL"
            SourceKind.ZERODHA_TRADEBOOK -> "Zerodha"
            SourceKind.GROWW -> "Groww"
            SourceKind.KUVERA -> "Kuvera"
            SourceKind.UPSTOX -> "Upstox"
            SourceKind.KOTAK_NEO -> "Kotak Neo"
            SourceKind.GENERIC_CSV -> "Imported CSV"
            SourceKind.COLUMN_MAPPING -> "Matched columns"
            SourceKind.CHAVANNI_CSV -> "Chavanni CSV"
            SourceKind.STATEMENT_V1 -> "Statement JSON"
            SourceKind.XLSX -> "Imported spreadsheet"
            SourceKind.UNKNOWN -> "Imported statement"
        }
    }
}
