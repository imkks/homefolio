package com.homefolio.ingest

import java.math.BigDecimal
import java.time.LocalDate

/**
 * Consolidated Account Statement (CAS) ingestion.
 *
 * PDFs are never parsed in this pure-JVM module. The Android app injects:
 *  - a [PdfTextExtractor] (PdfBox-Android later), and
 *  - a [PasswordProvider] (Android Keystore-backed storage later; the user
 *    types the CAS password once and it is kept in Keystore, never here).
 * This module then parses the extracted text. CAS layouts vary by registrar
 * and over time, so text parsing is explicitly best-effort: every record
 * carries a confidence and warnings, and review must surface low-confidence
 * rows instead of silently committing them.
 *
 * Password handling rules: a password exists only as a [CharArray] for the
 * duration of one extraction, is wiped afterwards, and is never logged,
 * stored in a model, or put in an exception message. The hint passed to the
 * provider is the sanitised file name (PAN already masked).
 */

data class PasswordRequest(
    /** Sanitised file name or statement label; never contains a PAN. */
    val hint: String,
    val purpose: String = "Open password-protected CAS PDF",
)

fun interface PasswordProvider {
    /** Return null when no password is available / user declined. */
    fun passwordFor(request: PasswordRequest): CharArray?
}

data class ExtractedText(
    val pages: List<String>,
    val warnings: List<String> = emptyList(),
) {
    val fullText: String get() = pages.joinToString("\n")
}

open class PdfExtractionException(message: String) : Exception(maskPansInText(message))
class WrongPdfPasswordException : PdfExtractionException("Incorrect or missing PDF password")

interface PdfTextExtractor {
    /**
     * Extract text page by page. Implementations must not retain or log
     * [password], and must throw [WrongPdfPasswordException] (not a generic
     * error) when the password is wrong/missing so the UI can re-prompt.
     */
    fun extract(pdfBytes: ByteArray, password: CharArray?): ExtractedText
}

interface CasTextParser {
    val source: SourceKind
    fun detectionConfidence(text: String): Double
    fun parse(text: String): ParseResult
}

object CasTextParsers {
    val all: List<CasTextParser> = listOf(MutualFundCasParser, DepositoryCasParser)

    fun detect(text: String): CasTextParser =
        all.maxByOrNull { it.detectionConfidence(text) } ?: MutualFundCasParser

    fun parseText(text: String): ParseResult {
        val result = detect(text).parse(text)
        // Some extractors/viewers return a "password protected" notice page
        // as text instead of failing. Name that explicitly instead of a
        // generic "nothing recognised" so the UI can ask for the password.
        val marker = PASSWORD_MARKER.containsMatchIn(text)
        return if (marker && result.transactions.isEmpty() && result.holdings.isEmpty()) {
            result.copy(
                warnings = result.warnings +
                    "Extracted text says the statement is password-protected; " +
                    "the PDF password is needed before this CAS can be imported",
            )
        } else {
            result
        }
    }
}

private val PASSWORD_MARKER = Regex(
    """(?i)password[\s-]*(?:is\s+)?(?:protected|required)|enter\s+(?:the\s+)?password|document\s+is\s+encrypted""",
)

/**
 * Heuristic: does this PDF declare an encryption dictionary? The trailer
 * (and, for linearized files, the first-page trailer) references it as
 * `/Encrypt`. Used only to decide whether to prompt for a password before
 * the first extraction attempt; a false negative still falls back to
 * prompting when the extractor throws [WrongPdfPasswordException], and a
 * false positive merely prompts once for an unprotected file.
 */
fun isPasswordProtectedPdf(pdfBytes: ByteArray): Boolean {
    // ISO-8859-1 keeps bytes 1:1 so the ASCII marker survives conversion.
    // The trailer lives at the end (linearized files also carry one at
    // the start), so scan head+tail instead of copying a huge PDF into
    // a String. A miss is safe: extraction failure still prompts.
    val window = 1024 * 1024
    val text = if (pdfBytes.size <= window * 2) {
        pdfBytes.toString(Charsets.ISO_8859_1)
    } else {
        pdfBytes.copyOfRange(0, window).toString(Charsets.ISO_8859_1) +
            pdfBytes.copyOfRange(pdfBytes.size - window, pdfBytes.size)
                .toString(Charsets.ISO_8859_1)
    }
    return text.contains("/Encrypt")
}

/** Glue: bytes -> (password) -> extracted text -> parsed preview data. */
class CasImportService(
    private val extractor: PdfTextExtractor,
    private val passwordProvider: PasswordProvider,
) {
    fun parsePdf(pdfBytes: ByteArray, fileName: String?): ParseResult {
        val hint = sanitizeFileName(fileName) ?: "CAS statement"
        // Do not prompt for a password the file does not need: only ask
        // upfront when the PDF declares /Encrypt. If the marker heuristic
        // misses, a WrongPdfPasswordException from the no-password attempt
        // still routes into the prompt flow below.
        if (!isPasswordProtectedPdf(pdfBytes)) {
            try {
                val extracted = extractor.extract(pdfBytes, null)
                val result = CasTextParsers.parseText(extracted.fullText)
                return result.copy(warnings = extracted.warnings + result.warnings)
            } catch (e: WrongPdfPasswordException) {
                // Fall through to the password flow.
            }
        }
        var password = passwordProvider.passwordFor(PasswordRequest(hint))
        try {
            val extracted = try {
                extractor.extract(pdfBytes, password)
            } catch (e: WrongPdfPasswordException) {
                // One re-prompt: the first password may have been a stale
                // stored one. A second failure propagates to the UI.
                password?.fill('\u0000')
                password = passwordProvider.passwordFor(
                    PasswordRequest(hint, "CAS PDF password was incorrect; try again"),
                ) ?: throw e
                extractor.extract(pdfBytes, password)
            }
            val result = CasTextParsers.parseText(extracted.fullText)
            return result.copy(warnings = extracted.warnings + result.warnings)
        } finally {
            password?.fill('\u0000')
        }
    }
}

// ---------------------------------------------------------------------------
// Shared CAS text helpers
// ---------------------------------------------------------------------------

private val ISIN_PATTERN = Regex("""(?i)(?<![A-Z0-9])IN[A-Z0-9]{10}(?![A-Z0-9])""")

// Depository statements can hold foreign securities too; a non-IN ISIN
// line must not be silently ignored just because it is not Indian.
private val ANY_ISIN_PATTERN = Regex("""(?i)(?<![A-Z0-9])[A-Z]{2}[A-Z0-9]{9}[0-9](?![A-Z0-9])""")
private val DATE_TOKEN = """\d{1,2}[-/ ][A-Za-z]{3,9}[-/ ]\d{2,4}|\d{1,2}[-/]\d{1,2}[-/]\d{2,4}|\d{4}-\d{2}-\d{2}"""
private val PERIOD_PATTERN = Regex(
    """(?i)(?:from|period:?)\s*($DATE_TOKEN)\s*(?:to|-|–)\s*($DATE_TOKEN)""",
)

private fun parsePeriod(text: String): Pair<LocalDate?, LocalDate?> {
    val match = PERIOD_PATTERN.find(text) ?: return null to null
    return parseDate(match.groupValues[1]) to parseDate(match.groupValues[2])
}

private fun cleanSchemeName(raw: String): String? {
    val cleaned = maskPansInText(raw)
        .replace(ISIN_PATTERN, " ")
        .replace(Regex("""(?i)\bISIN\b\s*:?"""), " ")
        .replace(Regex("""^\s*[-–:]\s*"""), "")
        .replace(Regex("""\s+"""), " ")
        .trim(' ', '-', ':', '(', ')')
    return cleaned.ifEmpty { null }
}

// ---------------------------------------------------------------------------
// CAMS / KFintech / MFCentral detailed CAS (mutual funds)
// ---------------------------------------------------------------------------

/**
 * Detailed MF CAS from extracted text. Assumed layout (see README):
 * folio header lines, a scheme line carrying the ISIN, opening/closing unit
 * balances, and transaction rows `date  description  amount  units  NAV
 * [balance]` with redemption amounts/units in parentheses. MFCentral,
 * CAMS and KFintech statements share this broad shape; the registrar is
 * detected from header keywords.
 */
object MutualFundCasParser : CasTextParser {
    override val source: SourceKind = SourceKind.CAMS_CAS

    fun detectSource(text: String): SourceKind {
        val upper = text.uppercase()
        return when {
            "MFCENTRAL" in upper || "MF CENTRAL" in upper -> SourceKind.MFCENTRAL_CAS
            "KFINTECH" in upper || "KFIN TECHNOLOGIES" in upper || "KARVY" in upper -> SourceKind.KFINTECH_CAS
            else -> SourceKind.CAMS_CAS
        }
    }

    override fun detectionConfidence(text: String): Double {
        val upper = text.uppercase()
        var score = 0.0
        if ("CONSOLIDATED ACCOUNT STATEMENT" in upper) score += 0.3
        if ("CAMS" in upper || "KFINTECH" in upper || "MFCENTRAL" in upper || "MF CENTRAL" in upper) score += 0.3
        if ("FOLIO" in upper) score += 0.2
        if ("OPENING UNIT BALANCE" in upper || "CLOSING UNIT BALANCE" in upper) score += 0.2
        return score.coerceAtMost(1.0)
    }

    private val folioPattern = Regex(
        """(?i)Folio\s*(?:No\.?|Number)?\s*[:\-]?\s*([0-9A-Za-z][0-9A-Za-z/\-]*(?:\s*/\s*[0-9A-Za-z]+)?)""",
    )
    private val schemeLabelPattern = Regex("""(?i)^Scheme(?:\s+Name)?\s*[:\-]\s*(.+)$""")
    private val dateStartPattern = Regex("""^\s*($DATE_TOKEN)\b""")
    private val numericToken = Regex("""^\(?-?[\d,]+(?:\.\d+)?\)?$""")

    private data class CasTxRow(
        val dateText: String,
        val description: String,
        val amountText: String,
        val unitsText: String,
        val navText: String,
        val balanceText: String,
    )

    /**
     * Fallback for rows the strict decimal pattern misses: integer
     * amount/units/NAV ("Bonus 0 10 100", "Purchase 5,000 50 100.0000").
     * Takes the last 4 (amount, units, NAV, balance) or last 3 numeric
     * tokens, whichever is arithmetically sane, and only when the
     * description carries a recognisable transaction verb - otherwise
     * the row is reported as unrecognised instead of guessed.
     */
    private fun fallbackTxRow(line: String): CasTxRow? {
        val dateMatch = dateStartPattern.find(line) ?: return null
        val rest = line.substring(dateMatch.range.last + 1).trim()
        val tokens = rest.split(Regex("""\s+""")).filter { it.isNotEmpty() }
        for (take in listOf(4, 3)) {
            if (tokens.size <= take) continue
            val numbers = tokens.takeLast(take)
            if (!numbers.all { numericToken.matches(it) }) continue
            val description = tokens.dropLast(take).joinToString(" ")
            if (mapTxType(description) == null) continue
            val amount = parseMagnitude(numbers[0]) ?: continue
            val units = parseMagnitude(numbers[1]) ?: continue
            val nav = parseDecimal(numbers[2]) ?: continue
            val sane = amount.signum() == 0 || units.signum() == 0 ||
                amount.subtract(units.multiply(nav)).abs() <=
                maxOf(BigDecimal("2.00"), amount.multiply(BigDecimal("0.02")))
            if (!sane) continue
            return CasTxRow(
                dateMatch.groupValues[1], description, numbers[0], numbers[1],
                numbers[2], if (take == 4) numbers[3] else "",
            )
        }
        return null
    }
    private val txPattern = Regex(
        """^\s*($DATE_TOKEN)\s+(.+?)\s+(\(?-?[\d,]+\.\d+\)?)\s+(\(?-?[\d,]+\.\d+\)?)\s+([\d,]+\.\d+)(?:\s+(\(?-?[\d,]+\.\d+\)?))?\s*$""",
    )
    private val closingPattern = Regex("""(?i)Closing\s+(?:Unit\s+)?Balance\s*[:\-]?\s*(\(?-?[\d,]+\.?\d*\)?)""")
    private val navPattern = Regex(
        """(?i)NAV\s*(?:on\s+($DATE_TOKEN))?\s*[:\-]?\s*(?:INR|Rs\.?)?\s*([\d,]+\.\d+)""",
    )
    private val valuationPattern = Regex(
        """(?i)(?:Valuation|Market\s+Value|Current\s+Value)\s*(?:on\s+$DATE_TOKEN)?\s*[:\-]?\s*(?:INR|Rs\.?)?\s*([\d,]+\.\d+)""",
    )

    override fun parse(text: String): ParseResult {
        val detectedSource = detectSource(text)
        val (periodStart, periodEnd) = parsePeriod(text)
        val firstPanMasked = findMaskedPan(text)
        val warnings = mutableListOf<String>()
        if (detectionConfidence(text) < 0.5) {
            warnings += "Statement does not clearly look like a CAMS/KFintech/MFCentral CAS; parsed best-effort"
        }

        val transactions = mutableListOf<ParsedTransaction>()
        val holdings = mutableListOf<ParsedHolding>()

        // A CAS can cover more than one PAN (joint holders, family
        // statements, merged downloads). Attribute each folio/scheme block
        // to the nearest preceding PAN instead of stamping the first PAN
        // on every row; ParseResult.panMasked stays the first PAN.
        var currentPanMasked: String? = null
        var blockPanMasked: String? = null
        val pansSeen = linkedSetOf<String>()
        var folioMasked: String? = null
        var schemeName: String? = null
        var schemeIsin: String? = null
        var closingUnits: BigDecimal? = null
        var lastBalance: BigDecimal? = null
        var nav: BigDecimal? = null
        var navDate: LocalDate? = null
        var valuation: BigDecimal? = null
        var schemeStartLine: Int? = null
        var pendingSchemeName: String? = null
        var skippedRows = 0
        var unrecognisedTxLines = 0

        fun flushHolding() {
            val quantity = (closingUnits ?: lastBalance)?.takeIf { it.signum() >= 0 }
            if (schemeName != null || schemeIsin != null) {
                if (quantity != null || valuation != null) {
                    holdings += ParsedHolding(
                        source = detectedSource,
                        sourceRow = schemeStartLine,
                        instrument = InstrumentRef(isin = schemeIsin, name = schemeName, folioMasked = folioMasked),
                        quantity = quantity,
                        price = nav,
                        currentValue = valuation,
                        asOfDate = navDate ?: periodEnd,
                        panMasked = blockPanMasked ?: currentPanMasked,
                        confidence = if (closingUnits != null && schemeIsin != null) 0.9 else 0.65,
                        warnings = buildList {
                            if (closingUnits == null) {
                                add("Closing balance not found; quantity taken from last transaction balance")
                            }
                            val closing = closingUnits
                            val last = lastBalance
                            if (closing != null && last != null &&
                                closing.subtract(last).abs() > BigDecimal("0.0015")
                            ) {
                                add(
                                    "Closing unit balance ($closing) does not match the last " +
                                        "transaction balance ($last); a transaction row may " +
                                        "have been missed or misread - verify in review",
                                )
                            }
                            if (closing != null && closing.signum() < 0) {
                                add("Closing unit balance is negative; quantity treated as unknown")
                            }
                            val value = valuation
                            val navValue = nav
                            if (closing != null && value != null && navValue != null &&
                                closing.multiply(navValue).subtract(value).abs() >
                                maxOf(BigDecimal("2.00"), value.multiply(BigDecimal("0.01")))
                            ) {
                                add("Valuation does not match closing units x NAV; verify columns in review")
                            }
                        },
                    )
                }
            }
            closingUnits = null; lastBalance = null; nav = null; navDate = null; valuation = null
        }

        val lines = text.lines()
        for ((index, rawLine) in lines.withIndex()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val lineNumber = index + 1

            // PAN header lines re-attribute following blocks. Transaction
            // rows are not PAN carriers, so do not scan them.
            if (!txPattern.matches(line)) {
                findMaskedPan(line)?.let { found ->
                    currentPanMasked = found
                    pansSeen += found
                }
            }

            schemeLabelPattern.find(line)?.let { match ->
                pendingSchemeName = cleanSchemeName(match.groupValues[1])
            }
            if (!txPattern.matches(line)) folioPattern.find(line)?.let { match ->
                // A new folio ends the previous scheme block.
                if (folioMasked != null && maskAccountRef(match.groupValues[1]) != folioMasked) {
                    flushHolding()
                    schemeName = null; schemeIsin = null
                }
                folioMasked = maskAccountRef(match.groupValues[1])
                blockPanMasked = currentPanMasked
            }

            val isinInLine = ISIN_PATTERN.find(line)?.value?.uppercase()
            val looksLikeScheme = isinInLine != null &&
                !txPattern.matches(line) &&
                !line.contains(Regex("""(?i)closing|opening|valuation"""))
            if (looksLikeScheme && isinInLine != schemeIsin) {
                flushHolding()
                schemeIsin = isinInLine
                // Scheme name may be on its own "Scheme:" line with the
                // ISIN alone on the next; keep the pending name then.
                schemeName = cleanSchemeName(line) ?: pendingSchemeName
                pendingSchemeName = null
                schemeStartLine = lineNumber
                blockPanMasked = currentPanMasked
                // A summary scheme line may carry closing/NAV/valuation
                // on the same line; do not lose them to the continue.
                closingPattern.find(line)?.let {
                    closingUnits = parseDecimal(it.groupValues[1])
                }
                navPattern.find(line)?.let {
                    nav = parseDecimal(it.groupValues[2])
                    navDate = parseDate(it.groupValues[1].ifEmpty { null }) ?: navDate
                }
                valuationPattern.find(line)?.let {
                    valuation = parseDecimal(it.groupValues[1])
                }
                continue
            }

            closingPattern.find(line)?.let {
                closingUnits = parseDecimal(it.groupValues[1])
            }
            navPattern.find(line)?.let {
                nav = parseDecimal(it.groupValues[2])
                navDate = parseDate(it.groupValues[1].ifEmpty { null }) ?: navDate
            }
            valuationPattern.find(line)?.let {
                valuation = parseDecimal(it.groupValues[1])
            }

            val txMatch = txPattern.find(line)
            val txRow = if (txMatch != null) {
                val (d, desc, amt, units, navT, bal) = txMatch.destructured
                CasTxRow(d, desc, amt, units, navT, bal)
            } else {
                fallbackTxRow(line)
            }
            if (txRow == null) {
                // A dated line with numbers/verbs that we cannot read is
                // a dropped transaction until proven otherwise: count
                // and warn instead of silently continuing.
                val looksLikeTx = dateStartPattern.containsMatchIn(line) &&
                    !line.contains(Regex("""(?i)opening|closing|valuation|period""")) &&
                    line.split(Regex("""\s+""")).count { numericToken.matches(it) } >= 2
                if (looksLikeTx) {
                    skippedRows++
                    unrecognisedTxLines++
                    if (unrecognisedTxLines <= 10) {
                        warnings += "Line $lineNumber: transaction-like row not recognised " +
                            "and not imported: ${maskPansInText(line).take(120)}"
                    }
                }
                continue
            }
            val (dateText, description, amountText, unitsText, navText, balanceText) = txRow
            val rowWarnings = mutableListOf<String>()
            // Administrative zero rows (SIP cancelled, nominee/KYC
            // updates) are not transactions; skip them counted.
            val signedUnits = parseDecimal(unitsText)
            val signedAmount = parseDecimal(amountText)
            val descriptionLower = description.lowercase()
            val administrative = listOf(
                "sip cancelled", "sip canceled", "sipcancelled", "nominee",
                "kyc", "mandate", "address updated",
            ).any { it in descriptionLower }
            if (administrative && (signedUnits?.signum() ?: 0) == 0 &&
                (signedAmount?.signum() ?: 0) == 0
            ) {
                skippedRows++
                warnings += "Line $lineNumber: administrative row skipped: " +
                    maskPansInText(description.trim()).take(80)
                continue
            }
            var type = mapTxType(description)
            // Bare "Switch"/"STP"/"Transfer" narrations get direction
            // from the signed units, with a warning.
            if (type == null && listOf("switch", "stp", "transfer").any { it in descriptionLower }) {
                val out = (signedUnits?.signum() ?: 0) < 0
                type = when {
                    "transfer" in descriptionLower ->
                        if (out) TxType.TRANSFER_OUT else TxType.TRANSFER_IN
                    out -> TxType.SWITCH_OUT
                    else -> TxType.SWITCH_IN
                }
                rowWarnings += "Direction inferred from signed units for narration " +
                    "'${maskPansInText(description.trim())}'; verify in review"
            }
            // Reversal/rejection narrations and negative-unit inflow
            // rows are the opposite leg, not a fresh purchase: a
            // "Purchase Reversal (5,000) (50)" must not double-count.
            val reversalWording = listOf(
                "reversal", "reversed", "rejection", "rejected",
                "dishonour", "dishonor", "bounced",
            ).any { it in descriptionLower }
            val negativeInflow = (signedUnits?.signum() ?: 0) < 0 && type in setOf(
                TxType.PURCHASE, TxType.BUY, TxType.SWITCH_IN, TxType.TRANSFER_IN,
            )
            if (reversalWording || negativeInflow) {
                val flipped = type?.reversed()
                if (flipped != null) {
                    rowWarnings += "Row is a reversal/negative inflow; imported as " +
                        "opposite leg ($type -> $flipped) - verify in review"
                    type = flipped
                } else if (type != null) {
                    rowWarnings += "Row has reversal wording/negative amount but no " +
                        "reversible type; classify manually in review"
                    type = null
                }
            }
            // A negative dividend/charge is a clawback/refund, not income.
            if ((signedAmount?.signum() ?: 0) < 0 &&
                type in setOf(TxType.DIVIDEND, TxType.INTEREST, TxType.CHARGE)
            ) {
                rowWarnings += "Negative ${type} amount; classify manually in review"
                type = null
            }
            if ("merger" in descriptionLower || "amalgamation" in descriptionLower) {
                rowWarnings += "Scheme merger leg imported as a transfer; " +
                    "original cost/acquisition date carry over - verify in review"
            }
            if (schemeIsin == null && schemeName == null) {
                rowWarnings += "Transaction found before any scheme header; instrument unknown"
            }
            if (folioMasked == null) rowWarnings += "Folio not identified for this transaction"
            lastBalance = parseDecimal(balanceText.ifEmpty { null }) ?: lastBalance
            // Amount vs units x NAV sanity (stamp duty/STT/exit load
            // explain small gaps; a large one means misread columns).
            val amountMagnitude = parseMagnitude(amountText)
            val unitsMagnitude = parseMagnitude(unitsText)
            val navValue = parseDecimal(navText)
            if (amountMagnitude != null && unitsMagnitude != null && navValue != null &&
                amountMagnitude.signum() > 0 && unitsMagnitude.signum() > 0 &&
                amountMagnitude.subtract(unitsMagnitude.multiply(navValue)).abs() >
                maxOf(BigDecimal("2.00"), amountMagnitude.multiply(BigDecimal("0.02")))
            ) {
                rowWarnings += "Amount does not match units x NAV beyond charges/rounding; verify columns in review"
            }
            // IDCW payout / TDS / stamp-duty rows print 0.000 units: that
            // is "no units move", i.e. quantity unknown/not-applicable
            // (null), not a zero-unit transaction.
            val units = parseMagnitude(unitsText)?.takeUnless {
                it.signum() == 0 && type in setOf(TxType.DIVIDEND, TxType.CHARGE, TxType.INTEREST)
            }
            transactions += finishRow(
                ParsedTransaction(
                    source = detectedSource,
                    sourceRow = lineNumber,
                    instrument = InstrumentRef(isin = schemeIsin, name = schemeName, folioMasked = folioMasked),
                    type = when (type) {
                        TxType.BUY -> TxType.PURCHASE
                        TxType.SELL -> TxType.REDEMPTION
                        else -> type
                    },
                    rawType = description.trim(),
                    tradeDate = parseDate(dateText),
                    quantity = units,
                    price = parseDecimal(navText),
                    amount = parseMagnitude(amountText),
                    currency = "INR",
                    panMasked = blockPanMasked ?: currentPanMasked,
                    confidence = if (schemeIsin != null && type != null) 0.9 else 0.6,
                    warnings = rowWarnings,
                    rawFields = sanitizeRawFields(mapOf("line" to line)),
                ),
            )
        }
        flushHolding()

        if (pansSeen.size > 1) {
            warnings += "Statement contains ${pansSeen.size} PANs (${pansSeen.joinToString()}); " +
                "rows are attributed to the nearest preceding PAN - verify holder attribution in review"
        }
        if (unrecognisedTxLines > 10) {
            warnings += "$unrecognisedTxLines transaction-like rows were not recognised " +
                "and not imported (first 10 listed above)"
        }
        if (transactions.isEmpty() && holdings.isEmpty()) {
            warnings += "No folio/scheme/transaction rows recognised; check this is a detailed (not summary) CAS"
        }
        return ParseResult(
            source = detectedSource,
            transactions = transactions,
            holdings = holdings,
            panMasked = firstPanMasked,
            periodStart = periodStart,
            periodEnd = periodEnd,
            warnings = warnings,
            skippedRows = skippedRows,
        )
    }
}

// ---------------------------------------------------------------------------
// NSDL / CDSL CAS (demat)
// ---------------------------------------------------------------------------

/**
 * Depository CAS from extracted text. Assumed layout: DP/Client identifiers,
 * a holdings section with `ISIN  name  quantity  price  value` rows, and a
 * transaction section with dated ISIN rows marked credit/debit (or
 * purchase/sale). Real NSDL/CDSL layouts vary a lot between summary and
 * detailed statements, so confidence is capped and warnings say so.
 */
object DepositoryCasParser : CasTextParser {
    override val source: SourceKind = SourceKind.NSDL_CAS

    fun detectSource(text: String): SourceKind =
        if ("CDSL" in text.uppercase() || "CENTRAL DEPOSITORY" in text.uppercase()) {
            SourceKind.CDSL_CAS
        } else {
            SourceKind.NSDL_CAS
        }

    override fun detectionConfidence(text: String): Double {
        val upper = text.uppercase()
        var score = 0.0
        if ("NSDL" in upper || "NATIONAL SECURITIES DEPOSITORY" in upper) score += 0.4
        if ("CDSL" in upper || "CENTRAL DEPOSITORY" in upper) score += 0.4
        if ("DP ID" in upper || "CLIENT ID" in upper || "DEMAT" in upper) score += 0.3
        if ("HOLDINGS" in upper) score += 0.2
        return score.coerceAtMost(1.0)
    }

    private val dpPattern = Regex("""(?i)DP\s*ID\s*[:\-]?\s*([A-Za-z0-9]+)""")
    private val clientPattern = Regex(
        """(?i)(?:Client|BO|Beneficiary\s+Owner)\s*ID\s*[:\-]?\s*([A-Za-z0-9]+)""",
    )
    private val pureNumber = Regex("""^\(?-?[\d,]+(?:\.\d+)?\)?$""")
    private val dateAtStart = Regex("""^\s*($DATE_TOKEN)\b""")
    private val actionWords = Regex(
        """(?i)\b(credit|debit|purchase|sale|buy|sell|bonus|split|dividend|idcw|interest|redemption)\b""",
    )

    override fun parse(text: String): ParseResult {
        val detectedSource = detectSource(text)
        val (periodStart, periodEnd) = parsePeriod(text)
        val firstPanMasked = findMaskedPan(text)
        val warnings = mutableListOf(
            "Depository CAS layout varies; holdings/transactions are best-effort and need review",
        )

        val transactions = mutableListOf<ParsedTransaction>()
        val holdings = mutableListOf<ParsedHolding>()
        var inTransactionSection = false
        // Multi-account / multi-PAN statements: attribute rows to the
        // nearest preceding DP/Client/PAN header, not the first one seen.
        var currentPanMasked: String? = null
        var currentDp: String? = null
        var currentClient: String? = null
        val pansSeen = linkedSetOf<String>()
        var skippedRows = 0
        fun accountMasked(): String? = maskAccountRef(
            listOfNotNull(currentDp, currentClient).joinToString("").ifEmpty { null },
        )

        for ((index, rawLine) in text.lines().withIndex()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val upper = line.uppercase()
            if ("TRANSACTION" in upper &&
                ("DETAIL" in upper || "STATEMENT" in upper || "HISTORY" in upper ||
                    upper.endsWith("TRANSACTIONS"))
            ) {
                inTransactionSection = true
                continue
            }
            if ("HOLDING" in upper && ANY_ISIN_PATTERN.find(line) == null) {
                inTransactionSection = false
                continue
            }
            if (ANY_ISIN_PATTERN.find(line) == null) {
                findMaskedPan(line)?.let { currentPanMasked = it; pansSeen += it }
                dpPattern.find(line)?.let { currentDp = it.groupValues[1] }
                clientPattern.find(line)?.let { currentClient = it.groupValues[1] }
                // A dated credit/debit line with no ISIN is a dropped
                // transaction until proven otherwise: count and warn.
                if (inTransactionSection && dateAtStart.containsMatchIn(line) &&
                    actionWords.containsMatchIn(line)
                ) {
                    skippedRows++
                    warnings += "Line ${index + 1}: transaction row without an ISIN " +
                        "not imported: ${maskPansInText(line).take(120)}"
                }
                continue
            }
            val isinMatch = ANY_ISIN_PATTERN.find(line)!!
            val isin = isinMatch.value.uppercase()
            val lineNumber = index + 1
            val afterIsin = line.substring(isinMatch.range.last + 1).trim()
            // Numbers are the trailing pure-number tokens. Security names
            // contain numbers of their own - an SGB tranche reads
            // "2.5% GOLDBONDS 2028 SR III 10 12440.61 124406.10" and the
            // quantity is 10 (grams), not 2.5 or 2028.
            val tokens = afterIsin.split(Regex("""\s+""")).filter { it.isNotEmpty() }
            val trailing = mutableListOf<String>()
            for (token in tokens.asReversed()) {
                if (pureNumber.matches(token)) trailing.add(0, token) else break
            }
            val numbers = trailing
            val name = cleanSchemeName(
                tokens.dropLast(trailing.size).joinToString(" ")
                    .replace(actionWords, " "),
            )
            val date = dateAtStart.find(line)?.groupValues?.get(1)?.let(::parseDate)

            if (inTransactionSection || date != null) {
                // A specific action (bonus/split/dividend/interest/...)
                // beats the generic Credit/Debit direction word: a bonus
                // credit is a corporate action, not a transfer in, and an
                // SGB interest credit is interest, not a transfer.
                val specific = mapTxType(line)
                // Pledge/earmark/freeze movements change encumbrance,
                // not ownership: never import them as transfers.
                val encumbrance = listOf(
                    "pledge", "unpledge", "earmark", "freeze", "unfreeze", "lock in", "lock-in",
                ).any { it in line.lowercase() }
                val type = when {
                    encumbrance -> null
                    specific != null &&
                        specific !in setOf(TxType.TRANSFER_IN, TxType.TRANSFER_OUT) -> specific
                    Regex("""(?i)\bcredit\b""").containsMatchIn(line) -> TxType.TRANSFER_IN
                    Regex("""(?i)\bdebit\b""").containsMatchIn(line) -> TxType.TRANSFER_OUT
                    else -> specific
                }
                // Cash-income rows carry one trailing number: the amount.
                // Unit rows carry quantity [price].
                val cashRow = type in setOf(TxType.DIVIDEND, TxType.INTEREST, TxType.CHARGE)
                val quantity = if (cashRow) null else numbers.getOrNull(0)?.let(::parseMagnitude)
                val price = if (cashRow) null else numbers.getOrNull(1)?.let(::parseDecimal)
                val amount = when {
                    cashRow -> numbers.getOrNull(0)?.let(::parseMagnitude)
                    quantity != null && price != null -> quantity.multiply(price)
                    else -> null
                }
                transactions += finishRow(
                    ParsedTransaction(
                        source = detectedSource,
                        sourceRow = lineNumber,
                        instrument = InstrumentRef(isin = isin, name = name),
                        type = type,
                        rawType = actionWords.findAll(line).map { it.value }
                            .joinToString(" ").ifEmpty { null },
                        tradeDate = date,
                        quantity = quantity,
                        price = price,
                        amount = amount,
                        currency = "INR",
                        accountMasked = accountMasked(),
                        panMasked = currentPanMasked,
                        confidence = 0.65,
                        warnings = buildList {
                            add("Depository transaction row parsed best-effort; verify quantity/price columns")
                            if (encumbrance) {
                                add("Pledge/earmark/freeze row: ownership does not change; classify manually or exclude")
                            }
                            if (numbers.size > 3) {
                                add(
                                    "Row has ${numbers.size} numeric columns; only the first " +
                                        "ones were read as quantity/price - verify in review",
                                )
                            }
                        },
                        rawFields = sanitizeRawFields(mapOf("line" to line)),
                    ),
                )
            } else {
                // Holdings row: trailing numbers are quantity [price [value]].
                val quantity = numbers.getOrNull(0)?.let(::parseMagnitude)
                val price = numbers.getOrNull(1)?.let(::parseDecimal)
                val value = numbers.getOrNull(2)?.let(::parseDecimal)
                holdings += ParsedHolding(
                    source = detectedSource,
                    sourceRow = lineNumber,
                    instrument = InstrumentRef(isin = isin, name = name),
                    quantity = quantity,
                    price = price,
                    currentValue = value,
                    asOfDate = periodEnd,
                    accountMasked = accountMasked(),
                    panMasked = currentPanMasked,
                    confidence = if (quantity != null && value != null) 0.8 else 0.6,
                    warnings = buildList {
                        if (value == null) {
                            add("Holdings row has no recognisable value column")
                        }
                        if (numbers.size > 3) {
                            add(
                                "Holdings row has ${numbers.size} numeric columns " +
                                    "(free/pledged/locked balances?); first three read as " +
                                    "quantity/price/value - verify in review",
                            )
                        }
                        if (quantity != null && price != null && value != null &&
                            quantity.multiply(price).subtract(value).abs() >
                            maxOf(BigDecimal("2.00"), value.abs().multiply(BigDecimal("0.01")))
                        ) {
                            add("Holdings value does not match quantity x price; verify columns in review")
                        }
                    },
                    rawFields = sanitizeRawFields(mapOf("line" to line)),
                )
            }
        }

        if (pansSeen.size > 1) {
            warnings += "Statement contains ${pansSeen.size} PANs (${pansSeen.joinToString()}); " +
                "rows are attributed to the nearest preceding PAN - verify holder attribution in review"
        }
        if (transactions.isEmpty() && holdings.isEmpty()) {
            warnings += "No ISIN holdings/transaction rows recognised in depository CAS text"
        }
        return ParseResult(
            source = detectedSource,
            transactions = transactions,
            holdings = holdings,
            panMasked = firstPanMasked,
            periodStart = periodStart,
            periodEnd = periodEnd,
            warnings = warnings,
            skippedRows = skippedRows,
        )
    }
}
