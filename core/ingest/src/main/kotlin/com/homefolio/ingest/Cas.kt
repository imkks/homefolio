package com.homefolio.ingest

import java.math.BigDecimal
import java.math.RoundingMode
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
    /**
     * Positioned word-box atoms per page (PdfBox), when the extractor
     * ran positioned mode. This is the geometry seam for the
     * casparser CAMS/KFintech port (CamsCasPort.kt); flat-text
     * extractors leave it empty and the heuristic parser is the
     * labelled fallback.
     */
    val positionedPages: List<List<CasPositionedAtom>> = emptyList(),
    /**
     * Issuer evidence preserved from the sorted pass (watermark
     * markers such as CAMSCASWS/KFINCASWS, MFCentral template
     * markers, depository issuer names). Positioned extraction
     * drops vertical watermarks, so without this the source
     * detection on positioned text loses the decisive marker
     * and a footer mention can relabel the statement. Marker
     * tokens only; never holder data.
     */
    val sourceEvidence: String = "",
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

    fun parseText(text: String, sourceEvidence: String = ""): ParseResult {
        val normalized = normalizeCasText(text)
        // Hybrid statements (e.g. an MFCentral summary that mentions
        // NSDL/DP/holdings) can score higher on header markers for the
        // wrong parser. When both parsers claim the text strongly,
        // choose by row yield/identity quality instead of markers:
        // a folio-bearing MF holding beats the same row read as a
        // folio-less depository holding, and vice versa for demat rows.
        val scored = all.map { it to it.detectionConfidence(normalized) }
            .sortedByDescending { it.second }
        // Routing gate: a bare CDSL/NSDL mention in the head (MF CAS
        // statements name the depositories for demat folios, DP IDs
        // and UCCs) must never steal an MF CAS. Depository routing
        // requires depository LAYOUT markers; MF issuer/structure
        // markers win unless that layout is present. Chavanni
        // cas_pdf.py:871-877 routes on casparser file_type/accounts,
        // i.e. on layout, not on a bare depository word.
        val upperText = normalized.uppercase()
        val headText = normalized.lines().take(30)
            .joinToString("\n").uppercase()
        val depositoryLayout =
            "HOLDING STATEMENT AS ON" in upperText ||
                "MUTUAL FUND UNITS HELD AS ON" in upperText ||
                "MUTUAL FUND FOLIOS (F)" in upperText ||
                Regex("""(?m)^\s*(CDSL|NSDL)\s+DEMAT\s+ACCOUNT\b[^\n]*DP\s*ID\s*:""")
                    .containsMatchIn(upperText) ||
                Regex("""DP\s*NAME\s*:[^\n]*(BO\s*ID|DP\s*ID)\s*:""")
                    .containsMatchIn(upperText)
        val evidenceUpper = sourceEvidence.uppercase()
        val depositoryIssuer = "CENTRAL DEPOSITORY SERVICES" in evidenceUpper ||
            "NATIONAL SECURITIES DEPOSITORY" in evidenceUpper ||
            "CENTRAL DEPOSITORY SERVICES" in headText ||
            "NATIONAL SECURITIES DEPOSITORY" in headText ||
            "NSDL CONSOLIDATED ACCOUNT STATEMENT" in headText ||
            (("CDSL" in headText || "NSDL" in headText) && depositoryLayout)
        val mfIssuer = "CAMSCASWS" in upperText ||
            "KFINCASWS" in upperText ||
            "CAMSCASWS" in evidenceUpper ||
            "KFINCASWS" in evidenceUpper ||
            "MFCENTRAL" in headText || "MF CENTRAL" in headText ||
            normalized.lines().take(12).withIndex().any { (index, line) ->
                val u = line.uppercase()
                ("CAMS" in u || "KFINTECH" in u || "KFIN TECHNOLOGIES" in u ||
                    "KARVY" in u) &&
                    ("CONSOLIDATED ACCOUNT" in u || "ACCOUNT STATEMENT" in u ||
                        "ACCOUNT SUMMARY" in u || index < 3)
            }
        val mfUnitBalanceStructure = "OPENING UNIT BALANCE" in upperText ||
            "CLOSING UNIT BALANCE" in upperText
        val mfStructure = mfUnitBalanceStructure ||
            ("FOLIO NO" in upperText && "CONSOLIDATED ACCOUNT STATEMENT" in upperText)
        val fullDepositoryIssuer = "CENTRAL DEPOSITORY SERVICES" in headText ||
            "NATIONAL SECURITIES DEPOSITORY" in headText ||
            "CENTRAL DEPOSITORY SERVICES" in evidenceUpper ||
            "NATIONAL SECURITIES DEPOSITORY" in evidenceUpper
        // An MF issuer title or unit-balance structure wins even
        // when the MF statement also prints a "Holding Statement
        // as on" section and names CDSL/NSDL for demat folios:
        // layout words alone must not steal it. Only a full
        // depository issuer name in the head overrides that. The
        // weaker folio+statement structure still needs no
        // depository layout, so a CDSL MF-folio section (folio
        // numbers under a consolidated statement title) stays
        // depository.
        val forcedMf = !fullDepositoryIssuer &&
            (mfIssuer || mfUnitBalanceStructure ||
                (!depositoryLayout && mfStructure))
        val forcedDepository =
            !forcedMf &&
                depositoryIssuer &&
                depositoryLayout
        val result = if (forcedMf) {
            MutualFundCasParser.parse(normalized, sourceEvidence)
        } else if (forcedDepository) {
            DepositoryCasParser.parse(normalized)
        } else if (scored.size > 1 && scored[0].second >= 0.7 &&
            scored[1].second >= 0.7 && scored[0].second - scored[1].second <= 0.15
        ) {
            fun rowScore(parsed: ParseResult): Double {
                var score = parsed.transactions.size * 2.0 +
                    parsed.holdings.size * 2.0 - parsed.skippedRows * 0.5
                for (tx in parsed.transactions) {
                    if (tx.instrument.folioMasked != null) score += 1.5
                    if (tx.accountMasked != null) score += 0.5
                    if (tx.instrument.isin?.let(::isinCheckDigitValid) == true) {
                        score += 1.0
                    }
                }
                for (holding in parsed.holdings) {
                    if (holding.instrument.folioMasked != null) score += 1.5
                    if (holding.accountMasked != null) score += 0.5
                    if (holding.instrument.isin?.let(::isinCheckDigitValid) == true) {
                        score += 1.0
                    }
                }
                return score
            }
            val candidates = scored.take(2).map {
                if (it.first == MutualFundCasParser) {
                    MutualFundCasParser.parse(normalized, sourceEvidence)
                } else {
                    it.first.parse(normalized)
                }
            }
            // Tie keeps the marker winner (first candidate).
            if (rowScore(candidates[1]) > rowScore(candidates[0])) {
                candidates[1]
            } else {
                candidates[0]
            }
        } else {
            if (scored.first().first == MutualFundCasParser) {
                MutualFundCasParser.parse(normalized, sourceEvidence)
            } else {
                scored.first().first.parse(normalized)
            }
        }
        // Depository refusal (preview.py:191-240): out-of-range
        // numbers / over-long fields refuse the whole statement,
        // exactly as on the MF path; never a partial import.
        if (result.source in setOf(
                SourceKind.NSDL_CAS, SourceKind.CDSL_CAS,
            )
        ) {
            refuseOutOfRangeCas(result)
        }
        // Some extractors/viewers return a "password protected" notice page
        // as text instead of failing. Name that explicitly instead of a
        // generic "nothing recognised" so the UI can ask for the password.
        val marker = PASSWORD_MARKER.containsMatchIn(normalized)
        // MF CAS reversal matching is staged per scheme inside
        // MutualFundCasParser (cas_pdf.py:1018-1068, MfCasStaged);
        // the global exact-match pass below would cancel across
        // schemes/folios, so it now serves depository results only.
        val cancelled = if (result.source in setOf(
                SourceKind.CAMS_CAS, SourceKind.KFINTECH_CAS,
                SourceKind.MFCENTRAL_CAS,
            )
        ) {
            result
        } else {
            cancelReversalPairs(result)
        }
        return if (marker && cancelled.transactions.isEmpty() &&
            cancelled.holdings.isEmpty()
        ) {
            cancelled.copy(
                warnings = cancelled.warnings +
                    "Extracted text says the statement is password-protected; " +
                    "the PDF password is needed before this CAS can be imported",
            )
        } else {
            cancelled
        }
    }
}

/**
 * MF CAS reversal exact-match cancellation (cas_pdf.py staged
 * buffer, transliterated): a reversal row exactly matching an
 * earlier opposite leg cancels BOTH legs, not a taxable trade.
 */
internal fun cancelReversalPairs(result: ParseResult): ParseResult {
    val reversalWords = listOf(
        "reversal", "reversed", "rejection", "rejected", "dishonour",
        "dishonor", "bounced", "cancellation", "cancelled", "canceled",
    )
    fun isReversal(tx: ParsedTransaction): Boolean {
        val text = listOfNotNull(tx.rawType, tx.notes)
            .joinToString(" ").lowercase()
        return reversalWords.any { it in text }
    }
    val drop = mutableSetOf<Int>()
    var pairs = 0
    for ((i, tx) in result.transactions.withIndex()) {
        if (i in drop || !isReversal(tx)) continue
        val match = result.transactions.withIndex()
            .firstOrNull { (j, other) ->
                // Round 4: staged matching searches backwards only
                // (cas_pdf.py:1027) and within one account; a later
                // leg or another demat account must not cancel.
                j < i && j !in drop && !isReversal(other) &&
                    other.accountMasked == tx.accountMasked &&
                    other.instrument.identityKey() ==
                        tx.instrument.identityKey() &&
                    other.instrument.folioMasked ==
                        tx.instrument.folioMasked &&
                    other.quantity != null && tx.quantity != null &&
                    other.quantity.compareTo(tx.quantity) == 0 &&
                    other.amount != null && tx.amount != null &&
                    other.amount.compareTo(tx.amount) == 0 &&
                    other.type?.reversed() == tx.type &&
                    tx.type in setOf(
                        TxType.PURCHASE, TxType.REDEMPTION,
                        TxType.BUY, TxType.SELL,
                    ) &&
                    other.price != null && tx.price != null &&
                    other.price.compareTo(tx.price) == 0
            }
        if (match != null) {
            drop += i
            drop += match.index
            pairs++
        }
    }
    if (pairs == 0) return result
    return result.copy(
        transactions = result.transactions
            .filterIndexed { i, _ -> i !in drop },
        warnings = result.warnings +
            "$pairs reversal pair(s) cancelled exactly " +
            "(both legs removed, not a taxable opposite trade)",
        skippedRows = result.skippedRows + drop.size,
    )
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
private val DATE_TOKEN =
    """\d{4}[-/]\d{1,2}[-/]\d{1,2}|\d{1,2}[-/ ][A-Za-z]{3,9}[-/ ]\d{2,4}|""" +
        """[A-Za-z]{3,9} \d{1,2},? \d{4}|\d{1,2}[-/.]\d{1,2}[-/.]\d{2,4}"""

/**
 * PDF text extraction is not clean ASCII: NBSP/narrow spaces between
 * columns, a Unicode minus, en-dashes in dates, zero-width characters and
 * form feeds at page breaks all appear in real email CAS PDFs. Normalise
 * once so every pattern below sees one alphabet. Form feeds become a
 * sentinel line so page-break logic can see them; the sentinel never
 * reaches a model (boilerplate lines are skipped, raw fields come from
 * transaction lines only).
 */
internal fun normalizeCasText(text: String): String = text
    // Splice line-end / soft hyphens across wrapped tokens (notably
    // 12-char ISINs split like "INF179K01\u00AD\nWN9" or "\u0002\n").
    .replace(Regex("""[\u00AD\u0002\uFFFE]\r?\n"""), "")
    .replace("\u0002", "")
    .replace("\uFFFE", "")
    .replace("\u000C", "\n\u0001\n")
    .replace(Regex("""[\u00A0\u2000-\u200A\u202F\u205F\u3000]"""), " ")
    .replace(Regex("""[\u200B-\u200D\uFEFF\u00AD]"""), "")
    .replace('\u2212', '-')
    .replace(Regex("""[\u2010-\u2015]"""), "-")
    .replace(Regex("""[\u2018\u2019]"""), "'")
    .replace(Regex("""[\u201C\u201D]"""), "\"")

private val PERIOD_PATTERNS = listOf(
    // MFCentral: "(From Date: 01-Apr-2023 To Date: 31-Mar-2024)"
    Regex("""(?i)from\s+date\s*[:\-]?\s*($DATE_TOKEN)\s+to\s+date\s*[:\-]?\s*($DATE_TOKEN)"""),
    // CAMS/KFintech: "Period: 01-Apr-2023 to 31-Mar-2024",
    // "Statement Period 01/04/2023 - 31/03/2024", "From 01-Apr-2023 To ..."
    Regex("""(?i)(?:statement\s+)?period\s*[:\-]?\s*($DATE_TOKEN)\s*(?:to|-|–)\s*($DATE_TOKEN)"""),
    Regex("""(?i)\bfrom\s+($DATE_TOKEN)\s+to\s+($DATE_TOKEN)"""),
)
private val AS_ON_PATTERN = Regex(
    """(?i)(?:as\s+on(?:\s+date)?|statement\s+date)\s*[:\-]?\s*($DATE_TOKEN)""",
)

private fun parsePeriod(text: String): Pair<LocalDate?, LocalDate?> {
    for (pattern in PERIOD_PATTERNS) {
        val match = pattern.find(text) ?: continue
        val start = parseCasDate(match.groupValues[1], null)
        val end = parseCasDate(match.groupValues[2], null)
        if (start != null && end != null) return start to end
    }
    // Summary CAS: only an "as on" date. That is the statement/NAV date,
    // never a purchase date, so it fills periodEnd only.
    val asOn = AS_ON_PATTERN.find(text)?.groupValues?.get(1)
    return null to parseCasDate(asOn, null)
}

/**
 * CAS date parsing on top of [parseDate]: dotted dates, `yyyy/MM/dd`,
 * `MMM dd, yyyy`, and two-digit years with a pivot. A detailed CAS can
 * reach back to inception, so `01-Apr-99` is 1999, not 2099; when the
 * statement period is known, a two-digit year that would land after the
 * period end is read as 19xx. Day-first for numeric dates (Indian
 * registrars); ambiguous MM/dd is never guessed.
 */
internal fun parseCasDate(raw: String?, periodEnd: LocalDate?): LocalDate? {
    var value = raw?.trim()?.trim(',', '(', ')')?.trim() ?: return null
    if (value.isEmpty()) return null
    val twoDigitYear = Regex(
        """^(\d{1,2}[-/. ](?:\d{1,2}|[A-Za-z]{3,9})[-/. ])(\d{2})$""",
    ).find(value)
    if (twoDigitYear != null) {
        val yy = twoDigitYear.groupValues[2].toInt()
        val century = when {
            periodEnd != null && 2000 + yy > periodEnd.year + 1 -> 1900
            periodEnd == null && yy >= 70 -> 1900
            else -> 2000
        }
        value = twoDigitYear.groupValues[1] + (century + yy).toString()
    }
    // parseDate covers dd.MM.yyyy / MMM dd, yyyy / dd-MMM-yyyy etc., but
    // not yyyy/MM/dd; normalise that one shape to ISO first.
    val isoSlash = Regex("""^(\d{4})/(\d{1,2})/(\d{1,2})$""").find(value)
    if (isoSlash != null) {
        value = "%04d-%02d-%02d".format(
            isoSlash.groupValues[1].toInt(),
            isoSlash.groupValues[2].toInt(),
            isoSlash.groupValues[3].toInt(),
        )
    }
    return parseDate(value)
}

/**
 * CAS number parsing on top of [parseDecimal]: trailing-minus negatives
 * (`5,000.00-`, printed by some registrar layouts), an attached currency
 * prefix inside accounting parentheses (`(₹1,000.00)`), and dash
 * placeholders for "no value in this column" (`--`). Indian grouping
 * (`1,00,000.00`) is handled by [parseDecimal]'s comma stripping;
 * grouping *shape* is validated separately so a misread column warns.
 */
internal fun parseCasDecimal(raw: String?): BigDecimal? {
    var value = raw?.trim() ?: return null
    if (value in setOf("-", "--", "---", "–", "—")) return null
    // Space-grouped Indian figures ("1 00 000.00", "50 000.00",
    // "1 000.000") are one number, not a first group plus noise.
    if (Regex("""^\(?[+-]?\d{1,2}(?: \d{2})* \d{3}(?:\.\d+)?\)?-?$""")
            .matches(value)
    ) {
        value = value.replace(" ", "")
    }
    var negative = false
    if (value.length > 1 && value.endsWith("-") && value[value.length - 2].isDigit()) {
        negative = true
        value = value.dropLast(1)
    }
    // "(-5,000.00)" is an accounting negative printed twice, not a
    // positive: parseDecimal would negate the inner minus back.
    val doubleNegative = value.startsWith("(") && value.endsWith(")") &&
        value.substring(1).trimStart().startsWith("-")
    val parsed = parseDecimal(value) ?: return null
    val signed = if (doubleNegative) parsed.abs().negate() else parsed
    return if (negative) signed.negate() else signed
}

/** True when comma grouping is neither Indian (1,00,000) nor western. */
internal fun hasMalformedGrouping(raw: String): Boolean {
    val core = raw.trim().trim('(', ')', '+', '-')
        .replace(Regex("""(?i)^(₹|rs\.?|inr)"""), "")
        .substringBefore('.')
    if (',' !in core) return false
    val groups = core.split(',')
    if (groups.any { it.isEmpty() || !it.all { c -> c.isDigit() } }) return true
    val western = groups.first().length in 1..3 && groups.drop(1).all { it.length == 3 }
    val indian = groups.last().length == 3 &&
        groups.drop(1).dropLast(1).all { it.length == 2 } &&
        groups.first().length in 1..2
    return !western && !indian
}

/** ISIN Luhn check digit. Synthetic fixtures fail this; real CAS ISINs pass. */
internal fun isinCheckDigitValid(isin: String): Boolean {
    if (isin.length != 12) return false
    val digits = StringBuilder()
    for (ch in isin.uppercase()) {
        when {
            ch.isDigit() -> digits.append(ch)
            ch in 'A'..'Z' -> digits.append(ch - 'A' + 10)
            else -> return false
        }
    }
    var sum = 0
    for ((index, ch) in digits.toString().reversed().withIndex()) {
        var digit = ch - '0'
        if (index % 2 == 1) {
            digit *= 2
            if (digit > 9) digit -= 9
        }
        sum += digit
    }
    return sum % 10 == 0
}

/**
 * PAN labels that are never the holder of record for the folio that
 * follows: nominee, co-holder, second/joint applicant or holder.
 * Guardian is handled separately (it may be the only PAN printed for
 * a minor folio, but must not override the minor's own PAN).
 */
internal fun isNonHolderPanLine(lowerLine: String): Boolean =
    "nominee" in lowerLine || "advisor" in lowerLine ||
        "adviser" in lowerLine || "distributor" in lowerLine ||
        "co-holder" in lowerLine ||
        "coholder" in lowerLine || "co holder" in lowerLine ||
        "second applicant" in lowerLine || "applicant 2" in lowerLine ||
        "second holder" in lowerLine || "holder 2" in lowerLine ||
        "joint holder" in lowerLine || "joint applicant" in lowerLine

/**
 * First holder PAN in the text, skipping nominee/co-holder/
 * advisor labels. Null when only non-holder PANs are printed:
 * unknown holder, never a nominee/advisor PAN by fallback.
 */
internal fun firstHolderPanMasked(text: String): String? {
    for (rawLine in text.lines()) {
        val line = rawLine.trim()
        if (line.isEmpty()) continue
        val lower = line.lowercase()
        if (isNonHolderPanLine(lower)) continue
        findMaskedPan(line)?.let { return it }
    }
    return null
}

/**
 * Raw first holder PAN for immediate hashing/masking by the
 * caller (never stored), same non-holder skipping as
 * [firstHolderPanMasked].
 */
fun firstHolderPanRaw(text: String): String? {
    for (rawLine in text.lines()) {
        val line = rawLine.trim()
        if (line.isEmpty()) continue
        if (isNonHolderPanLine(line.lowercase())) continue
        CAS_PAN_TOKEN.find(line)?.value?.let { return it }
    }
    return null
}

private val CAS_PAN_TOKEN = Regex(
    """(?i)(?<![A-Z0-9])[A-Z]{5}[0-9]{4}[A-Z](?![A-Z0-9])""",
)

/**
 * PAN identity hash for the first PAN in [text]. The raw PAN is
 * hashed immediately (holderIdentityHash) and never stored; two
 * holders sharing the masked last-four digits stay distinct in
 * scheme-merge / account identity.
 */
internal fun findPanIdentityHash(text: String): String? =
    CAS_PAN_TOKEN.find(text)?.value?.let(::holderIdentityHash)

/**
 * Mask raw folio/account numbers in free text (descriptions,
 * raw fields, warnings): labelled folio/account/client/BO
 * references and bare 8-11 digit runs (the folio length
 * range sanitizeRawFields' 12+ digit rule misses). Amounts
 * with decimals/commas and ISINs are not bare digit runs and
 * survive.
 */
internal fun maskFoliosInText(text: String): String {
    var out = Regex(
        """(?i)\b(folio|account|client|bo|dp)\s*(?:no\.?|number|id)?\s*[:\-]?\s*(\d[\d/\-]{5,}\d)""",
    ).replace(text) { match ->
        val raw = match.groupValues[2]
        val masked = maskAccountRef(raw.replace(Regex("[/\\-]"), ""))
            ?: "XXXX"
        "${match.groupValues[1]} $masked"
    }
    out = Regex("""(?<![0-9A-Za-z.,])\d{8,11}(?![0-9A-Za-z.,])""")
        .replace(out) { match ->
            "X".repeat(match.value.length - 4) + match.value.takeLast(4)
        }
    return out
}

/**
 * Raw-field sanitising for CAS rows: [sanitizeRawFields] plus
 * folio masking of free-text values (description/narration/
 * advisor/name/note), where an 8-11 digit folio can hide.
 * Numeric fields are untouched.
 */
internal fun sanitizeCasRawFields(
    fields: Map<String, String>,
): Map<String, String> = sanitizeRawFields(
    fields.mapValues { (key, value) ->
        val k = key.lowercase()
        if (listOf(
                "description", "narration", "advisor", "name",
                "note", "rawtype", "particular", "line",
            ).any { it in k }
        ) {
            maskFoliosInText(value)
        } else {
            value
        }
    },
)

private fun cleanSchemeName(raw: String): String? {
    // Scheme headers carry registrar furniture that is not part of the
    // name: ISIN, PAN/KYC status, advisor, registrar/RTA, folio, and
    // "(formerly ...)" old names. A raw PAN must never survive into a
    // stored name either, so PAN-shaped tokens are removed outright
    // (masking would leave a recognisable fragment glued to the name).
    var cleaned = maskPansInText(raw)
    cleaned = cleaned
        .replace(Regex("""(?i)\(\s*advisor\s*:[^)]*\)"""), " ")
        .replace(Regex("""(?i)\(\s*(?:formerly|erstwhile)\b[^)]*\)"""), " ")
        .replace(Regex("""(?i)\b(?:registrar|rta)\s*[:\-]\s*[A-Za-z0-9 &.\-]+$"""), " ")
        .replace(Regex("""(?i)\bpan\s*kyc\s*[:\-]?\s*(?:ok|not\s+ok)?\b"""), " ")
        .replace(Regex("""(?i)\bkyc\s*[:\-]?\s*(?:ok|not\s+ok)?\b"""), " ")
        .replace(Regex("""(?i)\bpan\s*[:\-]?\s*X{5}[0-9]{4}[A-Z]\b"""), " ")
        .replace(Regex("""(?i)\bX{5}[0-9]{4}[A-Z]\b"""), " ")
        .replace(Regex("""(?i)\bfolio\s*(?:no\.?|number)\s*[:\-]?\s*[0-9A-Za-z][0-9A-Za-z/\-]*"""), " ")
        .replace(Regex("""(?i)\bfolio\s*[:\-]\s*\d[0-9A-Za-z/\-]*"""), " ")
        .replace(ISIN_PATTERN, " ")
        .replace(ANY_ISIN_PATTERN, " ")
        .replace(Regex("""(?i)\bISIN\b\s*:?"""), " ")
        .replace(Regex("""(?i)^\s*scheme(?:\s+name)?\s*[:\-]\s*"""), "")
        .replace(Regex("""^\s*[-–:]\s*"""), "")
        .replace(Regex("""\s+"""), " ")
        .trim(' ', '-', ':', '(', ')', ',')
    // A leftover fragment of pure punctuation/registrar words is not a name.
    if (cleaned.length < 3 || cleaned.none { it.isLetter() }) return null
    return cleaned
}

// ---------------------------------------------------------------------------
// CAMS / KFintech / MFCentral detailed + summary CAS (mutual funds)
// ---------------------------------------------------------------------------

/**
 * MF CAS from extracted text (email CAS PDFs from CAMS, KFintech and
 * MFCentral). The layout family, cross-checked against the Chavanni
 * oracle parsers (casparser for CAMS/KFintech, a positioned-text parser
 * for MFCentral):
 *
 * ```
 * AMC heading
 * Folio No: 12345678   PAN: XXXXX1234F   KYC: OK
 * Scheme Name (Advisor: ...)  ISIN: INF...
 * Opening Unit Balance: 100.000
 * Date  Transaction  Amount (INR)  Units  Price (INR)  Balance Units
 * 01-Apr-2023  Purchase - SIP  5,000.00  50.000  100.0000  150.000
 * Closing Unit Balance: 150.000
 * NAV on 31-Mar-2024: INR 120.5000   Valuation on 31-Mar-2024: INR ...
 * ```
 *
 * Extracted text loses column positions, so this parser reconstructs
 * what it can and flags the rest instead of guessing:
 *  - column order comes from the printed table header when present
 *    (registrars do swap Units/NAV/Amount), otherwise from arithmetic
 *    (amount ~ units x NAV), decimal-place shape (amount 2dp, units
 *    3dp, NAV 4dp) and balance continuity; a remap always warns;
 *  - scheme names and transaction narrations wrap across lines and
 *    page breaks, with headers/footers/page markers in between;
 *  - opening + signed units is reconciled against every printed
 *    balance and the closing balance; a mismatch warns on the row and
 *    lowers confidence (NeedsReview downstream), never silently passes;
 *  - unknown narrations import as type=null rows for review, never
 *    dropped and never guessed; only administrative zero rows,
 *    balance/total rows and page-break duplicate prints are skipped,
 *    each counted in [ParseResult.skippedRows] with a warning;
 *  - summary CAS (holdings only, no transactions) imports holdings
 *    with an explicit holdings-only warning: cost and acquisition
 *    date are unknown, so the opening lot needs review.
 */
object MutualFundCasParser : CasTextParser {
    override val source: SourceKind = SourceKind.CAMS_CAS

    /**
     * Source from header/template evidence only
     * (detect.py:61-77 watermarks; mfcentral_cas.py:241-295
     * probe + negative guards). A footer/disclaimer mention
     * of another registrar never relabels the statement:
     * "schemes serviced by KFintech" in a CAMS footer is not
     * a KFintech statement. [sourceEvidence] carries the
     * watermark markers positioned extraction dropped.
     * MFCentral header evidence wins over registrar names in
     * the same header area (an MFCentral CAS lists CAMS /
     * KFintech as registrars); CAMS/KFintech watermarks are
     * negative guards against MFCentral (oracle order).
     */
    fun detectSource(
        text: String,
        sourceEvidence: String = "",
    ): SourceKind {
        val upper = text.uppercase()
        val evidence = sourceEvidence.uppercase()
        if ("CAMSCASWS" in evidence || "CAMSCASWS" in upper) {
            return SourceKind.CAMS_CAS
        }
        if ("KFINCASWS" in evidence || "KFINCASWS" in upper) {
            return SourceKind.KFINTECH_CAS
        }
        val lines = text.lines()
        val headLines = lines.take(30)
        // MFCentral template markers (mfcentral_cas.py:57-58),
        // in evidence or the head, beat registrar header names.
        val mfCentralMarker = Regex(
            """MFCENTRAL(?:DETAILCAS|CASSUMMARY)""",
        )
        if (mfCentralMarker.containsMatchIn(evidence) ||
            headLines.any { mfCentralMarker.containsMatchIn(it.uppercase()) }
        ) {
            return SourceKind.MFCENTRAL_CAS
        }
        for ((index, rawLine) in headLines.withIndex()) {
            val line = rawLine.uppercase()
            if (("MFCENTRAL" in line || "MF CENTRAL" in line) &&
                (index < 3 || "CONSOLIDATED" in line ||
                    "ACCOUNT" in line || "STATEMENT" in line ||
                    "SUMMARY" in line || "DETAIL" in line ||
                    "AS ON" in line)
            ) {
                return SourceKind.MFCENTRAL_CAS
            }
        }
        // Registrar named in a header/template line.
        for ((index, rawLine) in headLines.withIndex()) {
            val line = rawLine.uppercase()
            val isHeader = index < 3 ||
                "CONSOLIDATED ACCOUNT" in line ||
                "ACCOUNT STATEMENT" in line ||
                "ACCOUNT SUMMARY" in line ||
                (("CAMS" in line || "KFINTECH" in line ||
                    "KFIN TECHNOLOGIES" in line || "KARVY" in line) &&
                    ("CAS" in line || "STATEMENT" in line ||
                        "SUMMARY" in line))
            if (!isHeader) continue
            when {
                "KFINTECH" in line || "KFIN TECHNOLOGIES" in line ||
                    "KARVY" in line -> return SourceKind.KFINTECH_CAS
                "CAMS" in line -> return SourceKind.CAMS_CAS
            }
        }
        // Template line anywhere (repeated page header), still
        // not a bare footer mention.
        for (rawLine in lines) {
            val line = rawLine.uppercase()
            if ("CONSOLIDATED ACCOUNT" !in line) continue
            when {
                "KFINTECH" in line || "KFIN TECHNOLOGIES" in line ||
                    "KARVY" in line -> return SourceKind.KFINTECH_CAS
                "CAMS" in line -> return SourceKind.CAMS_CAS
                "MFCENTRAL" in line || "MF CENTRAL" in line ->
                    return SourceKind.MFCENTRAL_CAS
            }
        }
        // No header evidence: default CAMS (the casparser
        // template family), never the footer registrar.
        return SourceKind.CAMS_CAS
    }

    override fun detectionConfidence(text: String): Double {
        val upper = text.uppercase()
        var score = 0.0
        if ("CONSOLIDATED ACCOUNT STATEMENT" in upper ||
            "CONSOLIDATED ACCOUNT SUMMARY" in upper
        ) score += 0.3
        if ("CAMS" in upper || "KFINTECH" in upper || "KFIN TECHNOLOGIES" in upper ||
            "MFCENTRAL" in upper || "MF CENTRAL" in upper
        ) score += 0.3
        if ("FOLIO" in upper) score += 0.2
        if ("OPENING UNIT BALANCE" in upper || "CLOSING UNIT BALANCE" in upper) score += 0.2
        return score.coerceAtMost(1.0)
    }

    private enum class Col { AMOUNT, UNITS, NAV, BALANCE, CHARGES }
    private enum class SummaryCol { UNITS, NAV, VALUE, COST }

    // A structural figure, including space-grouped Indian grouping
    // ("1 000.000", "1 00 000.00") as a single capture.
    private val casNumber =
        """\(?[+-]?(?:\d{1,2}(?: \d{2})* \d{3}|\d[\d,]*)(?:\.\d+)?\)?-?"""
    private val folioLabelPattern = Regex(
        """(?i)\bFolio\s*(?:No\.?|Number)?\s*(?:[:\-]\s*|\s+)(.*)$""",
    )
    private val schemeLabelPattern = Regex("""(?i)^Scheme(?:\s+Name)?\s*[:\-]\s*(.+)$""")
    private val dateStartPattern = Regex("""^\s*($DATE_TOKEN)\b""")
    private val numericToken = Regex(
        """^\(?(?:₹|Rs\.?|INR)?[+-]?[\d,]+(?:\.\d+)?\)?-?$""",
        RegexOption.IGNORE_CASE,
    )
    private val dashToken = Regex("""^[-–—]{1,3}$""")
    private val openingPattern = Regex(
        """(?i)Opening\s+(?:Unit\s+)?Balance\s*[:\-]?\s*($casNumber)""",
    )
    private val closingPattern = Regex(
        """(?i)Closing\s+(?:Unit\s+)?Balance\s*[:\-]?\s*($casNumber)""",
    )
    private val navPattern = Regex(
        """(?i)\bNAV\s*(?:(?:as\s+)?on\s+($DATE_TOKEN))?\s*[:\-]?\s*(?:INR|Rs\.?|₹)?\s*""" +
            """($casNumber)(?:\s*\(\s*($DATE_TOKEN)\s*\))?""",
    )
    private val valuationPattern = Regex(
        """(?i)(?:Valuation|Market\s+Value|Current\s+Value|Closing\s+Value)\s*""" +
            """(?:(?:as\s+)?on\s+($DATE_TOKEN))?\s*[:\-]?\s*(?:INR|Rs\.?|₹)?\s*""" +
            """($casNumber)""",
    )
    private val costPattern = Regex(
        """(?i)(?:Total\s+Cost(?:\s+Value)?|Cost\s+Value|Acquisition\s+Cost)\s*""" +
            """(?:(?:as\s+)?on\s+(?:$DATE_TOKEN))?\s*[:\-]?\s*(?:INR|Rs\.?|₹)?\s*""" +
            """($casNumber)""",
    )
    private val avgCostPattern = Regex(
        """(?i)(?:Average\s+Cost|Avg\.?\s+(?:Cost|NAV)|Average\s+NAV)\s*[:\-]?\s*""" +
            """(?:INR|Rs\.?|₹)?\s*($casNumber)""",
    )
    private val noTxnPattern = Regex(
        """(?i)No\s+Transactions?\s+during\s+this\s+statement\s+period""",
    )
    private val pagePattern = Regex("""(?i)^Page\s*\d+\s*(?:of|/)\s*\d+$""")
    private val totalLinePattern = Regex(
        """(?i)^(?:grand\s+|portfolio\s+|folio\s+|sub\s*-?\s*)?total\b""",
    )
    private val amcPattern = Regex(
        """(?i)^.+\b(?:Mutual\s+Fund|Fund\s+House|MF|Asset\s+Management(?:\s+Company)?(?:\s+Ltd\.?)?)\s*$""",
    )

    private class CasTxRow(
        val dateText: String,
        var description: String,
        val slots: Map<Col, String?>,
        var rawLine: String,
        val lineNumber: Int,
        val columnWarning: String? = null,
        var boilerplateBefore: Boolean = false,
        val orderUsed: List<Col>? = null,
    ) {
        fun slot(col: Col): String? = slots[col]
        fun signature(): String {
            // mfcentral_cas.py:984-991 exact_same compares parsed
            // date/Decimals, not printed tokens: "1,000.00" and
            // "1000.0" (or 01-Apr-2023 vs 01/04/2023) are the same
            // repeat print. Normalise before comparing.
            fun num(col: Col): String? = slot(col)?.let { token ->
                parseCasDecimal(token)?.stripTrailingZeros()
                    ?.toPlainString() ?: token
            }
            return listOf(
                parseCasDate(dateText, null)?.toString() ?: dateText,
                description.lowercase().replace(Regex("""\s+"""), " "),
                num(Col.AMOUNT), num(Col.UNITS), num(Col.NAV),
                num(Col.BALANCE),
            ).joinToString("|")
        }
    }

    /** Printed table header -> column order, or null when not a header. */
    private fun parseColumnHeader(line: String): List<Col>? {
        val lower = line.lowercase()
            .replace(Regex("""\(\s*(?:inr|rs\.?|₹)\s*\)"""), " ")
        if (!Regex("""\bdate\b""").containsMatchIn(lower)) return null
        if (!Regex("""\b(?:transaction|description|narration|particulars)\b""")
                .containsMatchIn(lower)
        ) return null
        val found = mutableListOf<Pair<Int, Col>>()
        fun add(pattern: String, col: Col) {
            Regex(pattern).find(lower)?.let { found += it.range.first to col }
        }
        add("""\bamount\b""", Col.AMOUNT)
        // "Balance Units" / "Unit Balance" is the balance column, not units.
        val withoutBalanceUnits = lower
            .replace(Regex("""\bbalance\s+units?\b"""), "balance")
            .replace(Regex("""\bunits?\s+balance\b"""), "balance")
        Regex("""\bunits?\b""").find(withoutBalanceUnits)?.let {
            found += it.range.first to Col.UNITS
        }
        add("""\b(?:nav|price)\b""", Col.NAV)
        add("""\bbalance\b""", Col.BALANCE)
        add("""\b(?:stamp\s+duty|charges?)\b""", Col.CHARGES)
        val cols = found.sortedBy { it.first }.map { it.second }.distinct()
        // A usable header names amount + units + at least one of NAV/balance.
        if (Col.AMOUNT !in cols || Col.UNITS !in cols ||
            (Col.NAV !in cols && Col.BALANCE !in cols)
        ) return null
        return cols
    }

    private fun isHeaderFragment(line: String): Boolean {
        val lower = line.lowercase()
        val keywords = listOf(
            "date", "transaction", "description", "narration", "amount",
            "units", "unit", "nav", "price", "balance", "inr", "rs",
        )
        return keywords.count { Regex("""\b$it\b""").containsMatchIn(lower) } >= 2 &&
            !dateStartPattern.containsMatchIn(line) &&
            line.split(Regex("""\s+""")).none { numericToken.matches(it) }
    }

    /** Summary-table header (no date/transaction/amount): units/NAV/value/cost. */
    private fun parseSummaryHeader(line: String): List<SummaryCol>? {
        val lower = line.lowercase()
            .replace(Regex("""\(\s*(?:inr|rs\.?|₹)\s*\)"""), " ")
        if (Regex("""\b(?:date|transaction|description|narration|amount)\b""")
                .containsMatchIn(lower)
        ) return null
        val found = mutableListOf<Pair<Int, SummaryCol>>()
        fun add(pattern: String, col: SummaryCol) {
            Regex(pattern).find(lower)?.let { found += it.range.first to col }
        }
        add("""\b(?:closing\s+)?(?:units?|balance)\b""", SummaryCol.UNITS)
        add("""\b(?:nav|price)\b""", SummaryCol.NAV)
        add("""\b(?:valuation|market\s+value|current\s+value|value)\b""", SummaryCol.VALUE)
        add("""\b(?:total\s+cost|cost\s+value|cost)\b""", SummaryCol.COST)
        val cols = found.sortedBy { it.first }.map { it.second }.distinct()
        return if (SummaryCol.UNITS in cols && SummaryCol.VALUE in cols) cols else null
    }

    private fun isBoilerplate(line: String): Boolean {
        val lower = line.lowercase().trim()
        if (line == "\u0001") return true
        if (pagePattern.matches(line)) return true
        if (lower in setOf(
            "consolidated account statement", "consolidated account summary",
            "statement of account", "soa holdings", "demat holdings",
            "soa holdings demat holdings", "demat holdings soa holdings",
        )) return true
        if (Regex("""^-*\s*no\b.*\bfolios?\s+found\s*-*$""").matches(lower)) return true
        if (Regex("""^(?:\(\s*(?:inr|rs\.?|₹)\s*\)\s*|(?:inr|rs\.?|₹)\s*)+$""")
                .matches(lower)
        ) return true
        val prefixes = listOf(
            "this is a system generated", "this is a computer generated",
            "system generated statement", "computer generated statement",
            "powered by mfcentral", "disclaimer", "for any query",
            "please verify", "generated on", "note:", "notes:",
            "computer age management services", "kfin technologies",
            "kfintech", "cams investor services",
        )
        if (prefixes.any { lower.startsWith(it) }) return true
        if (Regex("""(?i)^(?:e-?mail|website|web|phone|tel|mobile)\s*[:\-]""")
                .containsMatchIn(line)
        ) return true
        if (Regex("""(?i)^mfcentral(?:detailcas|cassummary)""").containsMatchIn(line)) {
            return true
        }
        return false
    }

    private fun decimalPlaces(token: String): Int =
        token.trim('(', ')').substringAfter('.', "").trimEnd('-').length

    /**
     * Merge spaced accounting parentheses and space-grouped Indian
     * figures ("1 00 000.00", "50 000.00", "1 000.000") into single
     * tokens. Indian grouping: first group 1-2 digits, optional
     * 2-digit middle groups, final 3-digit group (decimal allowed).
     * The merge is greedy, so callers that can arbitrate by
     * arithmetic should also try the unmerged tokens (narration
     * numbers like "12 34" before a 567.890 amount must not merge).
     */
    private fun regroupTokens(tokens: List<String>): List<String> {
        val regrouped = mutableListOf<String>()
        var j = 0
        while (j < tokens.size) {
            val token = tokens[j]
            when {
                token == "(" && j + 2 < tokens.size &&
                    numericToken.matches(tokens[j + 1]) && tokens[j + 2] == ")" -> {
                    regrouped += "(" + tokens[j + 1] + ")"
                    j += 3
                }
                token == "(" && j + 1 < tokens.size &&
                    numericToken.matches(tokens[j + 1]) &&
                    tokens[j + 1].endsWith(")") -> {
                    regrouped += "(" + tokens[j + 1]
                    j += 2
                }
                Regex("""^\d{1,2}$""").matches(token) -> {
                    var k = j + 1
                    while (k < tokens.size &&
                        Regex("""^\d{2}$""").matches(tokens[k])
                    ) k++
                    val last = tokens.getOrNull(k)
                    if (last != null &&
                        Regex("""^\d{3}(?:\.\d+)?$""").matches(last) &&
                        (k + 1 >= tokens.size ||
                            numericToken.matches(tokens[k + 1]) ||
                            dashToken.matches(tokens[k + 1]))
                    ) {
                        regrouped += tokens.subList(j, k + 1).joinToString("")
                        j = k + 1
                    } else {
                        regrouped += token
                        j++
                    }
                }
                else -> {
                    regrouped += token
                    j++
                }
            }
        }
        return regrouped
    }

    /** Penalty for a slot assignment; lower is more consistent. */
    private fun slotScore(
        slots: Map<Col, String?>,
        runningBalance: BigDecimal?,
    ): Double {
        fun value(col: Col): BigDecimal? =
            slots[col]?.let(::parseCasDecimal)?.abs()
        val amount = value(Col.AMOUNT)
        val units = value(Col.UNITS)
        val nav = value(Col.NAV)
        val balance = slots[Col.BALANCE]?.let(::parseCasDecimal)
        var penalty = 0.0
        if (amount != null && units != null && nav != null &&
            amount.signum() > 0 && units.signum() > 0 && nav.signum() > 0
        ) {
            penalty += amount.subtract(units.multiply(nav)).abs()
                .divide(amount, 6, RoundingMode.HALF_UP).toDouble()
                .coerceAtMost(2.0)
        }
        if (amount != null && amount.signum() == 0 &&
            (units?.signum() ?: 0) > 0
        ) penalty += 0.5
        val expectedDp = mapOf(Col.AMOUNT to 2, Col.UNITS to 3, Col.NAV to 4)
        for ((col, dp) in expectedDp) {
            val token = slots[col] ?: continue
            if (decimalPlaces(token) != dp) penalty += 0.01
        }
        if (runningBalance != null && balance != null && units != null) {
            val deltaIn = runningBalance.add(units).subtract(balance).abs()
            val deltaOut = runningBalance.subtract(units).subtract(balance).abs()
            if (minOf(deltaIn, deltaOut) > BigDecimal("0.005")) penalty += 0.05
        }
        return penalty
    }

    /**
     * Split a dated line into description + trailing numeric slots.
     * [order] is the printed header order when known; otherwise the
     * default Amount/Units/NAV/Balance is assumed and then challenged
     * by arithmetic + decimal shape + balance continuity, because some
     * registrar layouts print Units/NAV/Amount. A printed header is
     * challengeable too (PDF extraction scrambles header order), but
     * only when arithmetic AND balance continuity uniquely prove a
     * permutation. Balance mismatch alone never remaps a row whose
     * product and decimal shape already fit: that warns instead.
     */
    private fun parseTxRow(
        line: String,
        lineNumber: Int,
        order: List<Col>?,
        runningBalance: BigDecimal?,
    ): CasTxRow? {
        val dateMatch = dateStartPattern.find(line) ?: return null
        val rest = line.substring(dateMatch.range.last + 1).trim()
        if (rest.isEmpty()) return null
        var tokens = rest.split(Regex("""\s+""")).filter { it.isNotEmpty() }
        // Merge a detached currency token into the number after it
        // ("₹ 5,000.00"). A detached sign is NOT merged: "Purchase -
        // 5,000.00" uses the dash as a separator, not a minus.
        val merged = mutableListOf<String>()
        var i = 0
        while (i < tokens.size) {
            val token = tokens[i]
            if (Regex("""(?i)^(₹|rs\.?|inr)$""").matches(token) &&
                i + 1 < tokens.size && numericToken.matches(tokens[i + 1])
            ) {
                merged += token + tokens[i + 1]
                i += 2
            } else {
                merged += token
                i++
            }
        }
        tokens = merged
        val regrouped = regroupTokens(tokens)
        val attempt = parseTxTokens(
            regrouped, dateMatch.groupValues[1], line, lineNumber,
            order, runningBalance,
        )
        if (regrouped == tokens) return attempt
        // Greedy regrouping may have swallowed narration numbers into
        // the amount; arithmetic/balance arbitrate between readings.
        val plain = parseTxTokens(
            tokens, dateMatch.groupValues[1], line, lineNumber,
            order, runningBalance,
        ) ?: return attempt
        if (attempt == null) return plain
        val regroupedScore = slotScore(attempt.slots, runningBalance)
        val plainScore = slotScore(plain.slots, runningBalance)
        return if (plainScore < regroupedScore - 0.02) plain else attempt
    }

    private fun parseTxTokens(
        tokens: List<String>,
        dateText: String,
        line: String,
        lineNumber: Int,
        order: List<Col>?,
        runningBalance: BigDecimal?,
    ): CasTxRow? {
        // Trailing numeric/dash slots are the columns. Dash = printed
        // "no value" (IDCW payout units, bonus amount, stamp-duty NAV).
        var split = tokens.size
        val trailing = mutableListOf<String>()
        while (split > 0 && trailing.size < 5) {
            val token = tokens[split - 1]
            if (numericToken.matches(token) || dashToken.matches(token)) {
                trailing.add(0, token)
                split--
            } else {
                break
            }
        }
        if (trailing.size < 3) return null
        if (trailing.all { dashToken.matches(it) }) return null
        val description = tokens.take(split).joinToString(" ")
            .trim(' ', '-', ':', ',')
        var effectiveOrder = order ?: listOf(Col.AMOUNT, Col.UNITS, Col.NAV, Col.BALANCE)
        if (order == null && trailing.size == 5) {
            // Unlabelled fifth column between amount and units is the
            // stamp-duty/charges column some layouts print; accept it
            // only when amount ~ units x NAV and charges are small.
            val amount = parseCasDecimal(trailing[0])?.abs()
            val charges = parseCasDecimal(trailing[1])?.abs()
            val units = parseCasDecimal(trailing[2])?.abs()
            val nav = parseCasDecimal(trailing[3])?.abs()
            if (amount != null && charges != null && units != null && nav != null &&
                amount.signum() > 0 &&
                amount.subtract(units.multiply(nav)).abs() <=
                maxOf(BigDecimal("2.00"), amount.multiply(BigDecimal("0.02"))) &&
                charges <= amount.multiply(BigDecimal("0.05"))
            ) {
                effectiveOrder = listOf(
                    Col.AMOUNT, Col.CHARGES, Col.UNITS, Col.NAV, Col.BALANCE,
                )
            }
        }
        // More trailing numbers than columns: the extras belong to the
        // narration (instalment numbers, rates), keep the last ones.
        val slotTokens = if (trailing.size > effectiveOrder.size) {
            trailing.takeLast(effectiveOrder.size)
        } else {
            trailing
        }
        val descWithExtras = if (trailing.size > effectiveOrder.size) {
            (tokens.take(split) + trailing.dropLast(effectiveOrder.size))
                .joinToString(" ").trim(' ', '-', ':', ',')
        } else {
            description
        }
        var columnWarning: String? = null
        val slots: MutableMap<Col, String?>
        if (order != null && slotTokens.size < effectiveOrder.size &&
            slotTokens.size >= 3
        ) {
            // Fewer numbers than the printed header has columns (a dash
            // column lost in extraction): arbitrate which column is
            // missing by arithmetic/balance/shape instead of shifting
            // the balance into NAV by position.
            val candidates = effectiveOrder.indices.map { drop ->
                val cols = effectiveOrder.filterIndexed { index, _ -> index != drop }
                val map = mutableMapOf<Col, String?>()
                cols.forEachIndexed { index, col ->
                    map[col] = slotTokens.getOrNull(index)
                        ?.takeUnless { dashToken.matches(it) }
                }
                // Only single-column drops are arbitrated; a row short
                // by more than one column keeps leading mapping below.
                if (cols.size == slotTokens.size) map else null
            }.filterNotNull()
            val scored = candidates
                .map { it to slotScore(it, runningBalance) }
                .sortedBy { it.second }
            val leading = mutableMapOf<Col, String?>()
            effectiveOrder.forEachIndexed { index, col ->
                leading[col] = slotTokens.getOrNull(index)
                    ?.takeUnless { dashToken.matches(it) }
            }
            val best = scored.firstOrNull()
            if (best != null && best.first != leading &&
                best.second < slotScore(leading, runningBalance) - 0.02 &&
                (scored.size < 2 || scored[1].second - best.second >= 0.005)
            ) {
                slots = best.first
                columnWarning = "Row has fewer numeric columns than the printed " +
                    "header; missing column inferred by arithmetic/balance " +
                    "check - verify in review"
            } else {
                slots = leading
            }
        } else {
            slots = mutableMapOf()
            effectiveOrder.forEachIndexed { index, col ->
                slots[col] = slotTokens.getOrNull(index)
                    ?.takeUnless { dashToken.matches(it) }
            }
        }
        // Challenge Amount/Units/NAV assignment. With no header the
        // default order is challenged on product/shape/balance; with
        // a header, only arithmetic+balance together can overrule it.
        val threeCols = listOf(Col.AMOUNT, Col.UNITS, Col.NAV)
        val threeTokens = threeCols.map { slots[it] }
        if (threeTokens.all { it != null } &&
            effectiveOrder.containsAll(threeCols)
        ) {
            val remapped = challengeColumnOrder(
                threeTokens.filterNotNull(), runningBalance, slots,
                headerOrder = order != null,
            )
            if (remapped != null) {
                slots.putAll(remapped)
                columnWarning = if (order != null) {
                    "Printed column header order contradicts amount/units/NAV " +
                        "arithmetic and balance continuity; columns reordered " +
                        "by arithmetic/balance check - verify in review"
                } else {
                    "Amount/Units/NAV columns did not match the usual " +
                        "order; reordered by arithmetic/balance check - verify in review"
                }
            }
        }
        return CasTxRow(
            dateText = dateText,
            description = descWithExtras,
            slots = slots,
            rawLine = line,
            lineNumber = lineNumber,
            columnWarning = columnWarning,
            orderUsed = order,
        )
    }

    /**
     * Returns a corrected Amount/Units/NAV assignment when the
     * assumed one is inconsistent and exactly one permutation is
     * consistent (product, decimal shape, balance continuity).
     * Null = keep assumed (either it already fits, or no unique fix
     * exists - the row then warns instead of being guessed).
     * [three] is in assumed Amount/Units/NAV order.
     */
    private fun challengeColumnOrder(
        three: List<String>,
        runningBalance: BigDecimal?,
        slots: Map<Col, String?>,
        headerOrder: Boolean,
    ): Map<Col, String?>? {
        val values = three.map { parseCasDecimal(it) }
        if (values.any { it == null }) return null
        val magnitudes = values.map { it!!.abs() }
        // Degenerate rows (bonus 0 amount, IDCW 0 units) fit every
        // permutation; never remap them.
        if (magnitudes.any { it.signum() == 0 }) return null
        val balance = slots[Col.BALANCE]?.let(::parseCasDecimal)
        fun productError(perm: List<Int>): Double {
            val amount = magnitudes[perm[0]]
            val units = magnitudes[perm[1]]
            val nav = magnitudes[perm[2]]
            return amount.subtract(units.multiply(nav)).abs()
                .divide(amount, 6, RoundingMode.HALF_UP).toDouble()
        }
        fun shapePenalty(perm: List<Int>): Double {
            val expectedDp = listOf(2, 3, 4)
            var penalty = 0.0
            for (position in 0..2) {
                if (decimalPlaces(three[perm[position]]) != expectedDp[position]) {
                    penalty += 0.01
                }
            }
            return penalty
        }
        fun balanceFits(perm: List<Int>): Boolean? {
            if (runningBalance == null || balance == null) return null
            val units = magnitudes[perm[1]]
            val deltaIn = runningBalance.add(units).subtract(balance).abs()
            val deltaOut = runningBalance.subtract(units).subtract(balance).abs()
            return minOf(deltaIn, deltaOut) <= BigDecimal("0.005")
        }
        fun score(perm: List<Int>): Double {
            var penalty = productError(perm) + shapePenalty(perm)
            if (balanceFits(perm) == false) penalty += 0.05
            return penalty
        }
        val assumed = listOf(0, 1, 2)
        // Product and decimal shape already fit the assumed order:
        // a balance mismatch alone must warn, never swap Units/NAV
        // (the product is commutative, so balance is the only thing
        // a swap would "fix" - by rewriting quantity and price).
        if (productError(assumed) <= 0.02 && shapePenalty(assumed) == 0.0) {
            return null
        }
        val permutations = listOf(
            listOf(0, 1, 2), listOf(0, 2, 1), listOf(1, 0, 2),
            listOf(1, 2, 0), listOf(2, 0, 1), listOf(2, 1, 0),
        )
        val scored = permutations.map { it to score(it) }.sortedBy { it.second }
        val assumedScore = score(assumed)
        val best = scored.first()
        if (best.first == assumed) return null
        if (headerOrder) {
            // Overruling a printed header needs both proofs: product
            // fits the permutation (and not the header), and balance
            // continuity fits the permutation (and not the header).
            if (productError(best.first) > 0.02) return null
            if (productError(assumed) <= 0.02 &&
                shapePenalty(assumed) <= shapePenalty(best.first)
            ) return null
            if (balanceFits(best.first) != true) return null
            if (balanceFits(assumed) == true) return null
        } else {
            if (best.second > 0.02) return null
            if (assumedScore - best.second < 0.02) return null
        }
        if (scored[1].second - best.second < 0.005) return null
        return mapOf(
            Col.AMOUNT to three[best.first[0]],
            Col.UNITS to three[best.first[1]],
            Col.NAV to three[best.first[2]],
        )
    }

    private data class Classification(
        val type: TxType?,
        val warnings: List<String> = emptyList(),
        val skipAsAdministrative: Boolean = false,
        /** Chavanni raw type name (casparser TransactionType). */
        val rawType: String = "UNKNOWN",
        /** cas_pdf.py:1018-1023 reversal staged for matching. */
        val reversal: Boolean = false,
    )

    /**
     * Narration classification transliterated from Chavanni
     * mfcentral_cas.py:648-776 `_classify_transaction` (same order,
     * same regexes/fallbacks), mapped to Homefolio [TxType] via
     * cas_pdf.py:56-73 TXN_MAP. Model divergences: BONUS ->
     * CORPORATE_ACTION (TXN_MAP BUY; Homefolio nil-cost bonus lot),
     * SEGREGATION ->
     * CORPORATE_ACTION, SWITCH_*_MERGER/GIFT/TRANSMISSION ->
     * TRANSFER_*. Unknown non-zero narration stays type=null for
     * review where Chavanni raises (mfcentral_cas.py:773-776;
     * documented intentional divergence). Extra Homefolio
     * narrations (interest/split/charge words) fall back to
     * [mapTxType] only after every Chavanni branch.
     */
    private fun classifyCas(
        description: String,
        signedUnits: BigDecimal?,
        signedAmount: BigDecimal?,
    ): Classification {
        // mfcentral_cas.py:653 low = collapse whitespace, casefold.
        val low = description.lowercase()
            .replace(Regex("""\s+"""), " ").trim()
        val zeroUnits = signedUnits == null || signedUnits.signum() == 0
        val amountZero = signedAmount == null || signedAmount.signum() == 0
        val hasOutWord = Regex("""\bout\b""").containsMatchIn(low)
        val warnings = mutableListOf<String>()

        fun result(
            raw: String,
            type: TxType?,
            reversal: Boolean = false,
        ): Classification {
            // cas_pdf.py:1018-1023: raw REVERSAL, or buy-like
            // (BUY incl. BONUS, DIVIDEND_REINVEST, SWITCH_IN,
            // SWITCH_IN_MERGER) with negative signed units, stages
            // as a reversal. Provisional type is the unmatched
            // non-taxable transfer (cas_pdf.py:1056); MfCasStaged
            // cancels it against an exact prior leg when present.
            val isReversal = reversal || raw == "REVERSAL" ||
                (raw in setOf(
                    "PURCHASE", "PURCHASE_SIP", "BONUS",
                    "DIVIDEND_REINVEST", "SWITCH_IN", "SWITCH_IN_MERGER",
                ) && (signedUnits?.signum() ?: 0) < 0)
            if (!isReversal) {
                // cas_pdf.py:1125-1130 negative dividend payout is
                // skipped there; Homefolio surfaces it for review.
                if (raw == "DIVIDEND_PAYOUT" &&
                    (signedAmount?.signum() ?: 0) < 0
                ) {
                    warnings += "Negative dividend payout amount; " +
                        "classify manually in review"
                    return Classification(null, warnings, rawType = raw)
                }
                return Classification(type, warnings, rawType = raw)
            }
            if (zeroUnits && amountZero) {
                // cas_pdf.py:1024-1026 moved nothing.
                return Classification(
                    null, warnings, skipAsAdministrative = true,
                    rawType = raw, reversal = true,
                )
            }
            val provisional = when {
                (signedUnits?.signum() ?: 0) < 0 -> TxType.TRANSFER_OUT
                (signedUnits?.signum() ?: 0) > 0 -> TxType.TRANSFER_IN
                else -> null
            }
            return Classification(
                provisional, warnings, rawType = raw, reversal = true,
            )
        }

        // mfcentral_cas.py:657-673 zero-unit tax rows first (never
        // misclassify "Redemption (Less STT)" etc. with units).
        if (zeroUnits) {
            if ("stamp duty" in low) {
                return result("STAMP_DUTY_TAX", TxType.CHARGE)
            }
            if (Regex("""\bstt\b""").containsMatchIn(low) ||
                "securities transaction tax" in low
            ) {
                return result("STT_TAX", TxType.CHARGE)
            }
            if (("dividend" in low || "idcw" in low) &&
                ("payout" in low || "paid" in low || "net of tds" in low ||
                    "less tds" in low) &&
                !Regex("""\btds\s+on\b|\btax\s+deducted\b""").containsMatchIn(low)
            ) {
                return result("DIVIDEND_PAYOUT", TxType.DIVIDEND)
            }
            if (Regex("""\btds\b""").containsMatchIn(low) ||
                "tax deducted" in low || "withholding tax" in low
            ) {
                // cas_pdf.py:1083-1084 drops TDS before staging.
                // Homefolio keeps it visible as a type=null review
                // copy (unlike MISC, auto-excluded): TDS withheld is a tax
                // credit, not an expense, so it must never commit
                // as a CHARGE/Fee. Flagged decision for
                // Keshav/Shantanu to reverse explicitly.
                warnings += "TDS withheld is a tax credit, not an " +
                    "expense; review copy only, not committable " +
                    "as a charge"
                return result("TDS_TAX", null)
            }
        }

        // mfcentral_cas.py:673-693 zero-unit administrative rows
        // (before SIP/Reversal so SIPCancelled -> MISC, skipped
        // counted; cas_pdf.py:1083-1084 drops MISC silently).
        // "Address Updated from KRA" matches "address updated";
        // a bare KRA/KYC-update row matches "kyc" or falls to the
        // zero-unit MISC fallback at the end of classifyCas.
        if (zeroUnits && listOf(
                "sipcancelled", "sip cancelled", "sip canceled",
                "address updated", "registration of nominee", "nominee",
                "bank mandate", "change of", "kyc", "contact", "email",
                "mobile", "mandate", "lien", "pledge", "unpledge",
            ).any { it in low } &&
            "dividend" !in low && "idcw" !in low
        ) {
            return Classification(
                null, warnings, skipAsAdministrative = true, rawType = "MISC",
            )
        }
        // Homefolio extras: registration rows move nothing.
        if (zeroUnits && amountZero && listOf(
                "sip registration", "stp registration", "swp registration",
                "registration of sip", "earmark",
            ).any { it in low }
        ) {
            return Classification(
                null, warnings, skipAsAdministrative = true, rawType = "MISC",
            )
        }
        // Pledge/lien/earmark with units: ownership does not change;
        // Chavanni classify raises unknown, Homefolio reviews it.
        if (!zeroUnits &&
            listOf("pledge", "unpledge", "earmark", "lien").any { it in low }
        ) {
            warnings += "Pledge/lien/earmark row: ownership does not change; " +
                "classify manually or exclude in review"
            return Classification(null, warnings, rawType = "UNKNOWN")
        }

        // mfcentral_cas.py:697-700 IDCW reinvestment before trade verbs.
        if (("dividend" in low || "idcw" in low) &&
            ("reinvest" in low || "re-invest" in low)
        ) {
            if (zeroUnits && !amountZero) {
                warnings += "IDCW reinvestment row with amount but no units " +
                    "printed; quantity unknown - verify in review"
            }
            return result("DIVIDEND_REINVEST", TxType.DIVIDEND_REINVEST)
        }

        // mfcentral_cas.py:702-706 reversal wording before trade
        // verbs, plus casparser _classify.py:60-63 REVERSAL_RE
        // (mismatch / insufficient balance / payment not received /
        // dishonoured) — CAMS/KFintech rows use that wording and
        // must stage as reversals, not fall through to a trade verb.
        if (listOf(
                "reversal", "reversed", "rejection", "rejected",
                "dishonour", "bounced",
            ).any { it in low } ||
            CASPARSER_REVERSAL_RE.containsMatchIn(low)
        ) {
            return result("REVERSAL", null)
        }
        // Homefolio dead-trade wording not in Chavanni classify
        // (cancellation/cancelled/dishonor): a named trade with
        // negative units is the cas_pdf.py negative-buy reversal;
        // the balance-proof gate in finalizeTx decides whether a
        // positive-magnitude dead row may stage at all.
        val deadWording = listOf(
            "cancellation", "cancelled", "canceled", "dishonor",
        ).any { it in low }

        // mfcentral_cas.py:708-718 gift / transmission direction:
        // out iff signed units negative or \bout\b, else in.
        if (Regex("""\bgift\b""").containsMatchIn(low)) {
            warnings += "Gift/transmission leg: cost and acquisition date " +
                "belong to the previous owner - verify in review"
            return if ((signedUnits?.signum() ?: 0) < 0 || hasOutWord) {
                result("GIFT_OUT", TxType.TRANSFER_OUT)
            } else {
                result("GIFT_IN", TxType.TRANSFER_IN)
            }
        }
        if (Regex("""\btransmission\b""").containsMatchIn(low)) {
            warnings += "Gift/transmission leg: cost and acquisition date " +
                "belong to the previous owner - verify in review"
            return if ((signedUnits?.signum() ?: 0) < 0 || hasOutWord) {
                result("TRANSMISSION_OUT", TxType.TRANSFER_OUT)
            } else {
                result("TRANSMISSION_IN", TxType.TRANSFER_IN)
            }
        }

        // mfcentral_cas.py:720-724 merger / amalgamation.
        if ("merger" in low || "amalgamation" in low) {
            warnings += "Scheme merger leg imported as a transfer; " +
                "original cost/acquisition date carry over - verify in review"
            return if ((signedUnits?.signum() ?: 0) < 0 || hasOutWord) {
                result("SWITCH_OUT_MERGER", TxType.TRANSFER_OUT)
            } else {
                result("SWITCH_IN_MERGER", TxType.TRANSFER_IN)
            }
        }

        // mfcentral_cas.py:726-734 switch / STP / systematic transfer.
        if ("switch" in low || Regex("""\bstp\b""").containsMatchIn(low) ||
            "systematic transfer" in low
        ) {
            val explicit = hasOutWord || "switch-out" in low ||
                "stp-out" in low || Regex("""\bin\b""").containsMatchIn(low)
            if (!explicit) {
                warnings += "Switch/STP direction inferred from signed units " +
                    "for this narration; " +
                    "verify in review"
            }
            return if ((signedUnits?.signum() ?: 0) < 0 || hasOutWord ||
                "switch-out" in low || "stp-out" in low
            ) {
                result("SWITCH_OUT", TxType.SWITCH_OUT)
            } else {
                result("SWITCH_IN", TxType.SWITCH_IN)
            }
        }
        // Lateral shift is a switch leg in CAMS wording; direction
        // by in/out word then signed units (mfcentral_cas.py:750
        // lateral shift out -> REDEMPTION, :759 in -> PURCHASE in
        // the branches below when no switch word is present).

        // mfcentral_cas.py:736-740 segregation / side pocket.
        if ("segregat" in low || "side pocket" in low) {
            return if ((signedUnits?.signum() ?: 0) < 0 ||
                "redemption" in low
            ) {
                result("REDEMPTION", TxType.REDEMPTION)
            } else {
                result("SEGREGATION", TxType.CORPORATE_ACTION)
            }
        }

        // mfcentral_cas.py:742-743 bonus.
        if (Regex("""\bbonus\b""").containsMatchIn(low)) {
            return result("BONUS", TxType.CORPORATE_ACTION)
        }

        // mfcentral_cas.py:745-748 SIP / systematic investment.
        if (Regex("""\bsip\b""").containsMatchIn(low) ||
            "systematic investment" in low
        ) {
            if (zeroUnits && amountZero) {
                return Classification(
                    null, warnings, skipAsAdministrative = true,
                    rawType = "MISC",
                )
            }
            if (zeroUnits) {
                warnings += "Purchase/SIP row with amount but no units; " +
                    "classify manually in review"
                return Classification(null, warnings, rawType = "PURCHASE_SIP")
            }
            return result("PURCHASE_SIP", TxType.PURCHASE)
        }

        // mfcentral_cas.py:750-758 redemption family.
        if ("redemption" in low || Regex("""\bswp\b""").containsMatchIn(low) ||
            "systematic withdrawal" in low || "withdrawal" in low ||
            "repurchase" in low || "lateral shift out" in low
        ) {
            return result("REDEMPTION", TxType.REDEMPTION)
        }

        // mfcentral_cas.py:760-766 purchase family.
        if ("purchase" in low || "allotment" in low ||
            "subscription" in low || Regex("""\bnfo\b""").containsMatchIn(low) ||
            "lateral shift in" in low
        ) {
            if (zeroUnits && !amountZero) {
                warnings += "Purchase/SIP row with amount but no units; " +
                    "classify manually in review"
                return Classification(null, warnings, rawType = "PURCHASE")
            }
            if (zeroUnits && amountZero) {
                warnings += "Zero-amount zero-unit purchase row; " +
                    "classify manually in review"
                return Classification(null, warnings, rawType = "PURCHASE")
            }
            return result("PURCHASE", TxType.PURCHASE)
        }

        // mfcentral_cas.py:768-772 generic dividend/IDCW fallback.
        if ("dividend" in low || "idcw" in low ||
            "income distribution" in low
        ) {
            return if (!zeroUnits && (signedUnits?.signum() ?: 0) > 0) {
                warnings += "IDCW/dividend row credits units; imported as " +
                    "dividend reinvestment - verify in review"
                result("DIVIDEND_REINVEST", TxType.DIVIDEND_REINVEST)
            } else if (!zeroUnits) {
                warnings += "IDCW/dividend row has negative units; " +
                    "classify manually in review"
                Classification(null, warnings, rawType = "DIVIDEND_PAYOUT")
            } else {
                result("DIVIDEND_PAYOUT", TxType.DIVIDEND)
            }
        }

        // Dead wording with no named trade (bare cancellation):
        // stage as reversal by sign, like REVERSAL above.
        if (deadWording) {
            return result("REVERSAL", null)
        }

        // Homefolio fallback narrations Chavanni classify does not
        // name (interest, split, standalone charge words).
        val fallback = mapTxType(description)
        if (fallback != null) {
            if (fallback == TxType.CHARGE && !zeroUnits) {
                warnings += "Tax/charge narration with units moving; " +
                    "classify manually in review"
                return Classification(null, warnings, rawType = "UNKNOWN")
            }
            if (fallback == TxType.CORPORATE_ACTION &&
                (signedUnits?.signum() ?: 0) < 0
            ) {
                warnings += "Corporate-action row has negative units " +
                    "(reversal?); classify manually in review"
                return Classification(null, warnings, rawType = "UNKNOWN")
            }
            if ((signedAmount?.signum() ?: 0) < 0 &&
                fallback in setOf(TxType.DIVIDEND, TxType.INTEREST)
            ) {
                warnings += "Negative $fallback amount; classify manually in review"
                return Classification(null, warnings, rawType = "UNKNOWN")
            }
            val raw = when (fallback) {
                TxType.PURCHASE, TxType.BUY -> "PURCHASE"
                TxType.REDEMPTION, TxType.SELL -> "REDEMPTION"
                TxType.SWITCH_IN -> "SWITCH_IN"
                TxType.SWITCH_OUT -> "SWITCH_OUT"
                TxType.DIVIDEND -> "DIVIDEND_PAYOUT"
                TxType.DIVIDEND_REINVEST -> "DIVIDEND_REINVEST"
                else -> "UNKNOWN"
            }
            return result(raw, fallback)
        }

        // mfcentral_cas.py:769-770 zero-unit -> MISC (skipped
        // counted); non-zero unknown -> review row, never guessed.
        if (zeroUnits) {
            return Classification(
                null, warnings, skipAsAdministrative = true, rawType = "MISC",
            )
        }
        return Classification(null, warnings, rawType = "UNKNOWN")
    }

    private fun isSchemeFragment(line: String): Boolean {
        val lower = line.lowercase()
        if (line.firstOrNull()?.isLowerCase() == true) return true
        val starters = listOf(
            "growth", "idcw", "dividend", "direct", "regular", "plan",
            "option", "payout", "reinvestment", "bonus",
        )
        return starters.any { lower == it || lower.startsWith("$it ") || lower.startsWith("$it-") }
    }

    private fun looksLikeSchemeName(line: String): Boolean {
        val lower = line.lowercase()
        if (line.length > 140) return false
        val words = listOf(
            "fund", "plan", "growth", "idcw", "direct", "regular",
            "index", "equity", "debt", "liquid", "flexi", "hybrid",
            "elss", "etf", "fof", "option", "scheme",
        )
        return words.any { Regex("""\b$it\b""").containsMatchIn(lower) }
    }

    override fun parse(text: String): ParseResult = parse(text, "")

    fun parse(text: String, sourceEvidence: String): ParseResult {
        // Positioned extraction is primary for MF CAS too
        // (casparser/MFCentral positioned atoms in Chavanni): tab
        // cells keep a blank Amount/Units/NAV/Balance column as an
        // explicit dash slot instead of shifting the row. Flat text
        // passes through unchanged.
        val normalized = positionedCellsToLines(normalizeCasText(text))
        val detectedSource = detectSource(normalized, sourceEvidence)
        // Heuristic path label: the casparser port (CamsCasPort.kt)
        // is primary for CAMS/KFintech whenever positioned atoms
        // exist; this text parser is the fallback only and scores
        // below it in StatementImport.parseScore.
        val parserPath = if (detectedSource == SourceKind.MFCENTRAL_CAS) {
            "mfcentral-heuristic"
        } else {
            "heuristic-fallback"
        }
        val (periodStart, periodEnd) = parsePeriod(normalized)
        val firstPanMasked = firstHolderPanMasked(normalized)
        val warnings = mutableListOf<String>()
        if (detectionConfidence(normalized) < 0.5) {
            warnings += "Statement does not clearly look like a CAMS/KFintech/MFCentral CAS; parsed best-effort"
        }
        val isSummaryMarker = Regex(
            """(?i)mfcentralcassummary|consolidated\s+account\s+summary|summary\s+cas""",
        ).containsMatchIn(normalized)

        val transactions = mutableListOf<ParsedTransaction>()
        val holdings = mutableListOf<ParsedHolding>()

        // A CAS can cover more than one PAN (joint holders, family
        // statements, merged downloads). Attribute each folio/scheme
        // block to the nearest preceding PAN; ParseResult.panMasked
        // stays the first PAN.
        var currentPanMasked: String? = null
        var blockPanMasked: String? = null
        // PAN identity hashes (raw PAN never stored): holders who
        // share masked last-four digits stay distinct.
        var currentPanIdentityHash: String? = null
        var blockPanIdentityHash: String? = null
        val cancelledLegs = mutableListOf<MfCasStaged.CancelledLeg>()
        val pansSeen = linkedSetOf<String>()
        var folioMasked: String? = null
        // Raw folio identity, compared internally only and never
        // stored in output: two folios can share the same last four
        // digits (same mask) yet be different accounts.
        var folioRawKey: String? = null
        // Account identity is AMC + folio (cas_pdf.py:976
        // account_key("mf_folio", amc, folio_no); mfcentral_cas.py:
        // 1095,1123 folios_map key (amc, folio)). The same folio
        // number under two AMCs is two accounts; masks disambiguate.
        var currentAmc: String = "Mutual Fund"
        var amcKnown = false
        var blockAmc: String = currentAmc
        val folioMaskByRawKey = mutableMapOf<Pair<String, String>, String>()
        // Staged per-scheme buffer (MfCasStaged): rows classify /
        // dedupe / sign-fix / running-balance in finalizeTx, then
        // reversal + stamp/STT allocation + emit at block end.
        val schemeBuffer = mutableListOf<ParsedTransaction>()
        var blockEmittedCount = 0
        var blockFirstTxDate: LocalDate? = null
        var schemeName: String? = null
        var schemeIsin: String? = null
        var schemeStartLine: Int? = null
        var openingUnits: BigDecimal? = null
        var closingUnits: BigDecimal? = null
        var lastBalance: BigDecimal? = null
        var runningBalance: BigDecimal? = null
        var nav: BigDecimal? = null
        var navDate: LocalDate? = null
        var valuation: BigDecimal? = null
        var valuationDate: LocalDate? = null
        var costValue: BigDecimal? = null
        var averageCost: BigDecimal? = null
        var noTransactions = false
        var blockSummaryRow = false
        var inDematSection = false
        var blockTxnCount = 0
        var balanceMismatches = 0
        var blockWarnings = mutableListOf<String>()
        var pendingNameLines = mutableListOf<String>()
        var columnOrder: List<Col>? = null
        // A header already consumed by a previous scheme's rows is
        // stale for the next folio/scheme/AMC block; an unconsumed
        // header printed just before its scheme is kept.
        var columnOrderUsed = false
        var summaryOrder: List<SummaryCol>? = null
        var pendingTx: CasTxRow? = null
        var pendingDated: CasTxRow? = null
        var lastTxSignature: String? = null
        var boilerplateSinceTx = false
        var blankSinceTx = false
        var footerMode = false
        var folioLabelPending = false
        var skippedRows = 0
        var unrecognisedTxLines = 0
        // cas_pdf.py:147 _merge_scheme_rows: split scheme blocks for
        // one (folio, ISIN) merge at the end (holdings summed, staged
        // emit re-run over the concatenated transactions).
        // Merge identity: AMC + folio identity + PAN identity + ISIN
        // (cas_pdf.py:976); mask alone would merge across AMCs/holders.
        val schemeBlockCounts = mutableMapOf<List<String?>, Int>()

        fun resetBlock() {
            openingUnits = null; closingUnits = null; lastBalance = null
            runningBalance = null; nav = null; navDate = null
            valuation = null; valuationDate = null; costValue = null
            averageCost = null; noTransactions = false; blockSummaryRow = false
            blockTxnCount = 0; blockEmittedCount = 0; blockFirstTxDate = null
            balanceMismatches = 0; blockWarnings = mutableListOf()
            lastTxSignature = null
        }

        fun flushHolding() {
            val blockIsin = schemeIsin?.uppercase()
            val blockFolio = folioMasked
            if (blockIsin != null && blockFolio != null &&
                (blockTxnCount > 0 || closingUnits != null ||
                    openingUnits != null || valuation != null)
            ) {
                val key = listOf(
                    canonicalAmcKey(blockAmc),
                    mfFolioIdentityHash(blockAmc, folioRawKey),
                    blockFolio, blockIsin, blockPanIdentityHash,
                )
                schemeBlockCounts[key] = (schemeBlockCounts[key] ?: 0) + 1
            }
            // Staged emit for this scheme block first: reversal
            // matching + stamp/STT allocation need the whole block
            // (cas_pdf.py:993-1155; MfCasStaged).
            if (schemeBuffer.isNotEmpty()) {
                val staged = MfCasStaged.emit(
                    schemeBuffer.toList(),
                    dropReprintedStampDuty =
                        detectedSource == SourceKind.KFINTECH_CAS,
                )
                schemeBuffer.clear()
                transactions += staged.transactions
                warnings += staged.warnings
                skippedRows += staged.skippedRows
                cancelledLegs += staged.cancelledLegs
                blockEmittedCount = staged.transactions.count {
                    it.rawFields["emitDropped"] != "true"
                }
                blockFirstTxDate = staged.transactions
                    .mapNotNull { it.tradeDate }.minOrNull()
            } else {
                blockEmittedCount = 0
                blockFirstTxDate = null
            }
            // mfcentral_cas.py:1456-1471 unclosed scheme: the
            // statement prints a closing balance for every scheme,
            // so one without it was cut short.
            if (closingUnits == null && !blockSummaryRow &&
                (schemeName != null || schemeIsin != null) &&
                (blockEmittedCount > 0 ||
                    (openingUnits?.signum() ?: 0) != 0)
            ) {
                warnings += "This statement may be damaged and some " +
                    "transactions may be missing: it has no closing " +
                    "balance for a scheme " +
                    "(folio ${folioMasked ?: "unknown"}). Download it " +
                    "again and compare before you commit."
            }
            // cas_pdf.py:1165-1167 epoch valuation date -> period end.
            if (valuationDate == LocalDate.of(1970, 1, 1)) {
                valuationDate = periodEnd
            }
            if (navDate == LocalDate.of(1970, 1, 1)) navDate = periodEnd
            val quantity = (closingUnits ?: lastBalance ?: openingUnits)
                ?.takeIf { it.signum() >= 0 }
            if (schemeName == null && schemeIsin == null &&
                (openingUnits != null || closingUnits != null ||
                    valuation != null || blockTxnCount > 0)
            ) {
                warnings += "Balance/valuation lines found without a scheme " +
                    "header and not imported; verify the statement layout in review"
            }
            if ((schemeName != null || schemeIsin != null) &&
                (quantity != null || valuation != null)
            ) {
                val opening = openingUnits
                val closing = closingUnits
                val running = runningBalance
                // Opening-lot source gating (cas_pdf.py:1171-1245):
                // summary CAS with no emitted transactions -> closing
                // balance is an opening lot; a no-transaction block
                // likewise; MFCentral detailed -> period opening
                // balance is an opening lot dated period-start-1
                // (distinct holding below). CAMS/KFintech detailed
                // gets NO opening lot: Chavanni emits only the
                // closing snapshot and reconciles the shortfall
                // against the ledger, so the distinct holding below
                // is snapshot-reconcile only (openingLot=false).
                // Downstream shortfall reconcile is Pipeline/
                // repository-owned; until it lands the snapshot
                // holding carries openingUnits for it.
                // Detailed zero-emitted = snapshot only, no
                // opening lot (cas_pdf.py:1218-1245 summary-only
                // gate; MFCentral detailed opening is the
                // distinct holding below, cas_pdf.py:1268).
                val closingIsOpeningLot = blockSummaryRow ||
                    (isSummaryMarker && blockEmittedCount == 0 &&
                        (quantity?.signum() ?: 0) > 0)
                holdings += ParsedHolding(
                    source = detectedSource,
                    sourceRow = schemeStartLine,
                    instrument = InstrumentRef(
                        isin = schemeIsin, name = schemeName, folioMasked = folioMasked,
                    ),
                    quantity = quantity,
                    averageCost = averageCost ?: run {
                        // cas_pdf.py:74-79 _real_total_cost: zero is none.
                        val cost = costValue?.takeIf { it.signum() > 0 }
                        if (cost != null && quantity != null && quantity.signum() > 0) {
                            cost.divide(quantity, 4, RoundingMode.HALF_UP)
                        } else {
                            null
                        }
                    },
                    // cas_pdf.py:1316-1320 summary nav_val falls
                    // back to cost_amt/close when no NAV is printed,
                    // where cost_amt is the real cost or, with no
                    // cost printed, the valuation value. The value
                    // fallback prices the lot; it does not make the
                    // cost known (costKnown stays false, costValue
                    // stays absent — classified divergence from the
                    // oracle OPENING_LOT amount=value).
                    price = nav ?: if (closingIsOpeningLot &&
                        quantity != null && quantity.signum() > 0
                    ) {
                        (costValue?.takeIf { it.signum() > 0 }
                            ?: valuation?.takeIf { it.signum() > 0 })
                            ?.divide(quantity, 4, RoundingMode.HALF_UP)
                    } else {
                        null
                    },
                    currentValue = valuation,
                    asOfDate = valuationDate ?: navDate ?: periodEnd,
                    panMasked = blockPanMasked ?: currentPanMasked,
                    confidence = when {
                        balanceMismatches > 0 -> 0.5
                        // A misread ISIN mints a bogus instrument; never
                        // promote it above the review threshold.
                        schemeIsin != null && !isinCheckDigitValid(schemeIsin!!) -> 0.6
                        blockSummaryRow -> 0.65
                        // cas_pdf.py:1022-1025: ISIN-less scheme
                        // kept by name/folio at full standing.
                        closing != null &&
                            (schemeIsin != null || schemeName != null) -> 0.9
                        else -> 0.65
                    },
                    warnings = buildList {
                        addAll(blockWarnings)
                        if (blockSummaryRow) {
                            add(
                                "Summary holding (holdings-only for this scheme, " +
                                    "even inside a mixed statement): imports as an " +
                                    "opening lot with unknown purchase date/cost - " +
                                    "verify in review",
                            )
                        }
                        if (closing == null) {
                            add(
                                "Closing unit balance not found for this scheme; " +
                                    "statement may be truncated or holdings-only - " +
                                    "quantity taken from " +
                                    if (lastBalance != null) {
                                        "last transaction balance"
                                    } else {
                                        "opening balance"
                                    },
                            )
                        }
                        val last = lastBalance
                        if (closing != null && last != null &&
                            closing.subtract(last).abs() > BigDecimal("0.005")
                        ) {
                            add(
                                "Closing unit balance ($closing) does not match the last " +
                                    "transaction balance ($last); a transaction row may " +
                                    "have been missed or misread - verify in review",
                            )
                        }
                        if (closing != null && running != null && opening != null &&
                            closing.subtract(running).abs() > BigDecimal("0.005")
                        ) {
                            add(
                                "Opening balance plus transactions ($running) does not " +
                                    "match closing unit balance ($closing); a row may " +
                                    "have been missed, duplicated or misread - verify in review",
                            )
                        }
                        if (closing != null && closing.signum() < 0) {
                            add("Closing unit balance is negative; quantity treated as unknown")
                        }
                        if (opening != null && opening.signum() > 0) {
                            add(
                                if (blockTxnCount == 0) {
                                    "Holdings-only scheme: opening/closing balance with " +
                                        "no transactions in this statement; purchase date " +
                                        "and cost are unknown - opening lot needs review"
                                } else {
                                    "Opening unit balance ($opening) predates the " +
                                        "statement period; its purchase date and cost " +
                                        "are unknown - opening lot needs review"
                                },
                            )
                        }
                        if (noTransactions && blockTxnCount > 0) {
                            add(
                                "Statement says no transactions in the period but " +
                                    "transaction rows were read; verify in review",
                            )
                        }
                        val value = valuation
                        val navValue = nav
                        if (closing != null && value != null && navValue != null &&
                            closing.multiply(navValue).subtract(value).abs() >
                            maxOf(BigDecimal("2.00"), value.abs().multiply(BigDecimal("0.01")))
                        ) {
                            add("Valuation does not match closing units x NAV; verify columns in review")
                        }
                        // No ISIN-not-found warning: oracle keeps
                        // the scheme by name (cas_pdf.py:1022-1025).
                    }.distinct(),
                    rawFields = sanitizeCasRawFields(
                        buildMap {
                            opening?.let { put("openingUnits", it.toPlainString()) }
                            closing?.let { put("closingUnits", it.toPlainString()) }
                            lastBalance?.let { put("lastBalance", it.toPlainString()) }
                            running?.let { put("computedBalance", it.toPlainString()) }
                            navDate?.let { put("navDate", it.toString()) }
                            valuationDate?.let { put("valuationDate", it.toString()) }
                            costValue?.let { put("costValue", it.toPlainString()) }
                            periodStart?.let { put("periodStart", it.toString()) }
                            periodEnd?.let { put("periodEnd", it.toString()) }
                            if (noTransactions) put("noTransactions", "true")
                            // Downstream covered-by-transactions rules must
                            // exempt opening lots (summary holdings and the
                            // distinct opening holding below): transactions
                            // in another folio/block do not explain them.
                            put(
                                "holdingKind",
                                if (blockSummaryRow) "summary-opening" else "closing",
                            )
                            put("openingLot", closingIsOpeningLot.toString())
                            if (amcKnown) put("amc", blockAmc)
                            if (closingIsOpeningLot) {
                                // cas_pdf.py:178-186 _opening_quality +
                                // summary cost_known gate (1233-1242).
                                put(
                                    "costKnown",
                                    ((costValue?.signum() ?: 0) > 0).toString(),
                                )
                                put("acquiredKnown", "false")
                                if (blockSummaryRow || isSummaryMarker) {
                                    put("summaryCas", "true")
                                }
                            }
                            if (balanceMismatches > 0) {
                                put("balanceMismatches", balanceMismatches.toString())
                            }
                            put("parserPath", parserPath)
                        },
                    ) + buildMap {
                        mfFolioIdentityHash(blockAmc, folioRawKey)
                            ?.let { put("mfIdentityHash", it) }
                        mfFolioIdentityHashLegacy(blockAmc, folioRawKey)
                            ?.let { put("mfIdentityHashLegacy", it) }
                        (blockPanIdentityHash ?: currentPanIdentityHash)
                            ?.let { put("holderIdentityHash", it) }
                    },
                )
                // Opening balance predates the period. MFCentral
                // detailed: distinct opening-lot holding
                // (cas_pdf.py:1171-1216). CAMS/KFintech detailed:
                // snapshot-reconcile holding only, never an opening
                // lot (cas_pdf.py emits the closing snapshot; the
                // shortfall reconcile is downstream-owned).
                val mfCentralOpeningLot =
                    detectedSource == SourceKind.MFCENTRAL_CAS &&
                        !isSummaryMarker
                if (opening != null && opening.signum() > 0 &&
                    !blockSummaryRow &&
                    (blockEmittedCount > 0 || mfCentralOpeningLot)
                ) {
                    holdings += ParsedHolding(
                        source = detectedSource,
                        sourceRow = schemeStartLine,
                        instrument = InstrumentRef(
                            isin = schemeIsin, name = schemeName,
                            folioMasked = folioMasked,
                        ),
                        quantity = opening,
                        averageCost = null,
                        price = null,
                        currentValue = null,
                        // cas_pdf.py:1179-1185 MFCentral opening lot
                        // date: period start - 1, else first txn - 1,
                        // else snapshot date. CAMS/KFintech snapshot
                        // reconcile keeps the period start.
                        asOfDate = if (mfCentralOpeningLot) {
                            periodStart?.minusDays(1)
                                ?: blockFirstTxDate?.minusDays(1)
                                ?: valuationDate ?: navDate ?: periodEnd
                        } else {
                            periodStart
                        },
                        panMasked = blockPanMasked ?: currentPanMasked,
                        confidence = when {
                            balanceMismatches > 0 -> 0.5
                            schemeIsin != null &&
                                !isinCheckDigitValid(schemeIsin!!) -> 0.6
                            else -> 0.65
                        },
                        warnings = buildList {
                            addAll(blockWarnings)
                            add(
                                if (mfCentralOpeningLot) {
                                    "Opening lot: opening unit balance " +
                                        "($opening) predates the statement " +
                                        "period; purchase date and cost " +
                                        "are unknown - opening lot " +
                                        "needs review"
                                } else {
                                    "Opening unit balance ($opening) " +
                                        "predates the statement period; " +
                                        "snapshot reconcile only for " +
                                        "CAMS/KFintech detailed CAS - " +
                                        "opening lot needs review"
                                },
                            )
                            // ISIN-less scheme kept by name
                            // (cas_pdf.py:1022-1025); opening-lot
                            // warning above is the review reason.
                        }.distinct(),
                        rawFields = sanitizeCasRawFields(
                            buildMap {
                                put(
                                    "holdingKind",
                                    if (mfCentralOpeningLot) {
                                        "opening"
                                    } else {
                                        "snapshot-reconcile"
                                    },
                                )
                                put(
                                    "openingLot",
                                    mfCentralOpeningLot.toString(),
                                )
                                if (!mfCentralOpeningLot) {
                                    put("snapshotReconcile", "true")
                                    put("committable", "false")
                                }
                                put("openingUnits", opening.toPlainString())
                                if (amcKnown) put("amc", blockAmc)
                                put("parserPath", parserPath)
                                // cas_pdf.py:1203-1207 opening quality.
                                put("costKnown", "false")
                                put("acquiredKnown", "false")
                                if (mfCentralOpeningLot) {
                                    put("periodOpeningBalance", "true")
                                }
                                closing?.let {
                                    put("closingUnits", it.toPlainString())
                                }
                                periodStart?.let {
                                    put("periodStart", it.toString())
                                }
                                periodEnd?.let {
                                    put("periodEnd", it.toString())
                                }
                            },
                        ) + buildMap {
                            mfFolioIdentityHash(blockAmc, folioRawKey)
                                ?.let { put("mfIdentityHash", it) }
                            mfFolioIdentityHashLegacy(blockAmc, folioRawKey)
                                ?.let { put("mfIdentityHashLegacy", it) }
                            (blockPanIdentityHash
                                ?: currentPanIdentityHash)
                                ?.let { put("holderIdentityHash", it) }
                        },
                    )
                }
            }
            resetBlock()
        }

        fun startScheme(name: String?, isin: String?, lineNumber: Int) {
            // A column header consumed by the previous scheme must not
            // poison this scheme's rows when its own header is absent.
            if (columnOrderUsed &&
                (schemeName != null || schemeIsin != null)
            ) {
                columnOrder = null
                columnOrderUsed = false
            }
            schemeName = name
            schemeIsin = isin
            schemeStartLine = lineNumber
            blockPanMasked = currentPanMasked
            blockPanIdentityHash = currentPanIdentityHash
            blockAmc = currentAmc
            pendingNameLines = mutableListOf()
            if (isin != null && !isinCheckDigitValid(isin)) {
                blockWarnings += "ISIN $isin fails its check digit; it may have " +
                    "been misread from the PDF - verify in review"
            }
            if (isin != null && !isin.startsWith("INF")) {
                blockWarnings += "ISIN $isin is not a mutual-fund (INF) ISIN; " +
                    "this may be a demat holding inside the CAS - verify in review"
            }
        }

        // Finalise a buffered transaction row. Buffering exists so a
        // wrapped narration continuation on the next line (possibly
        // after a page header/footer) joins the description before
        // classification, instead of being dropped or misread as a
        // scheme name.
        fun finalizeTx(row: CasTxRow) {
            // Malformed digit grouping ("100,00") is neither Indian
            // nor western: the magnitude cannot be trusted (100x
            // error), so the value is unknown for review, not kept.
            fun slotValue(col: Col): BigDecimal? {
                val token = row.slot(col) ?: return null
                if (hasMalformedGrouping(token)) return null
                return parseCasDecimal(token)
            }
            var signedUnits = slotValue(Col.UNITS)
            val signedAmount = slotValue(Col.AMOUNT)
            val navRaw = slotValue(Col.NAV)
            val balance = slotValue(Col.BALANCE)
            // Printed CHARGES column: not `charges` directly. It
            // restates the stamp duty / STT a same-date tax row may
            // also print, so MfCasStaged routes it by leg kind and
            // never adds it on top of an allocation (double-counted
            // stamp) or folds sell-side STT into fees.
            val printedCharges = slotValue(Col.CHARGES)?.abs()
            // Dead-trade gate, narrowed to wording Chavanni does
            // NOT stage: oracle reversal wording (mfcentral_cas.py:
            // 702-706 + casparser _classify.py:60-63 REVERSAL_RE:
            // reversal/reversed/rejection/dishonoured/mismatch/
            // insufficient balance/payment not received, plus
            // rejected/bounced) always stages for MfCasStaged
            // reversal matching (cas_pdf.py:1018-1068) — matched
            // legs cancel, unmatched stage as non-taxable transfers,
            // no balance proof or exact prior leg required (the
            // prior leg may be in an earlier statement). A buy-like
            // leg with negative signed units likewise stages
            // (cas_pdf.py:1019-1023). Only bare cancelled/canceled/
            // cancellation/dishonor wording with no reversal proof
            // keeps the balance-proof gate: flip only when the
            // printed balance proves units moved opposite to the
            // named trade, else skip counted instead of inventing
            // a disposal/acquisition.
            val descLowerDead = row.description.lowercase()
            val oracleReversalWording = listOf(
                "reversal", "reversed", "rejection", "rejected",
                "dishonour", "bounced",
            ).any { it in descLowerDead } ||
                CASPARSER_REVERSAL_RE.containsMatchIn(descLowerDead)
            val deadWording = listOf(
                "cancelled", "canceled", "cancellation", "dishonor",
            ).any { it in descLowerDead }
            val namedTypeDead = mapTxType(row.description)
            val buyLikeNegative = (signedUnits?.signum() ?: 0) < 0 &&
                namedTypeDead in setOf(
                    TxType.PURCHASE, TxType.BUY, TxType.SWITCH_IN,
                    TxType.DIVIDEND_REINVEST,
                    TxType.TRANSFER_IN, TxType.CORPORATE_ACTION,
                )
            if (deadWording && !oracleReversalWording &&
                !buyLikeNegative &&
                (signedUnits?.signum() ?: 0) != 0
            ) {
                val namedDelta = when (namedTypeDead) {
                    TxType.PURCHASE, TxType.BUY, TxType.SWITCH_IN,
                    TxType.DIVIDEND_REINVEST,
                    TxType.TRANSFER_IN, TxType.CORPORATE_ACTION,
                    -> signedUnits!!.abs()
                    TxType.REDEMPTION, TxType.SELL, TxType.SWITCH_OUT,
                    TxType.TRANSFER_OUT,
                    -> signedUnits!!.abs().negate()
                    else -> null
                }
                val balanceDelta = if (balance != null &&
                    runningBalance != null
                ) {
                    balance.subtract(runningBalance)
                } else {
                    null
                }
                val provenOpposite = namedDelta != null &&
                    balanceDelta != null &&
                    balanceDelta.add(namedDelta).abs() <=
                    BigDecimal("0.005") &&
                    balanceDelta.signum() != 0
                if (!provenOpposite) {
                    skippedRows++
                    warnings += "Line ${row.lineNumber}: cancelled " +
                        "row skipped (no balance proof of an " +
                        "opposite movement)"
                    if (balance != null) {
                        runningBalance = balance
                        lastBalance = balance
                    }
                    return
                }
            }
            // Staged order (mfcentral_cas.py:965-1030
            // _finalize_scheme): classify -> page-break dedupe ->
            // sign-fix -> running balance; reversal/allocation/emit
            // at block end in MfCasStaged.
            var classification =
                classifyCas(row.description, signedUnits, signedAmount)
            if (classification.skipAsAdministrative) {
                skippedRows++
                warnings += "Line ${row.lineNumber}: administrative row " +
                    "skipped (cancelled/admin)"
                return
            }
            val runningBefore = runningBalance
            val unitsMagnitude0 = signedUnits?.abs()
            // mfcentral_cas.py:984-1001 page-break duplicate: exact
            // repeat of the previous row after a page break, balance
            // proving units did not move again (zero-unit tax/admin
            // repeats included). MFCentral drops it; CAMS/KFintech
            // keep it flagged for preview dedup (Homefolio design).
            val exactRepeat = row.signature() == lastTxSignature &&
                row.boilerplateBefore
            val duplicateProven = exactRepeat && balance != null &&
                runningBefore != null &&
                runningBefore.subtract(balance).abs() <= BigDecimal("0.0005") &&
                (unitsMagnitude0 == null || unitsMagnitude0.signum() == 0 ||
                    (runningBefore.add(unitsMagnitude0).subtract(balance).abs() >
                        BigDecimal("0.0005") &&
                        runningBefore.subtract(unitsMagnitude0)
                            .subtract(balance).abs() > BigDecimal("0.0005")))
            val zeroUnitRepeat = exactRepeat &&
                (unitsMagnitude0 == null || unitsMagnitude0.signum() == 0) &&
                (balance == null || runningBefore == null ||
                    runningBefore.subtract(balance).abs() <=
                    BigDecimal("0.0005"))
            if (detectedSource == SourceKind.MFCENTRAL_CAS &&
                (duplicateProven || zeroUnitRepeat)
            ) {
                skippedRows++
                warnings += "Line ${row.lineNumber}: page-break " +
                    "duplicate print dropped"
                return
            }
            val isDuplicatePrint = duplicateProven &&
                unitsMagnitude0 != null && unitsMagnitude0.signum() > 0
            // mfcentral_cas.py:1003-1012 sign-fix ONLY when uniquely
            // determined by printed balance (tolerance 0.0005), then
            // re-derive direction (mfcentral_cas.py:935-963
            // _reclassify_after_sign_flip; PURCHASE keeps its type
            // and stages as a cas_pdf.py reversal).
            var signFixed = false
            val classificationBeforeSignFix = classification
            val printedUnits = signedUnits
            if (printedUnits != null && printedUnits.signum() != 0 &&
                balance != null && runningBefore != null &&
                runningBefore.add(printedUnits).subtract(balance).abs() >
                BigDecimal("0.0005") &&
                runningBefore.subtract(printedUnits).subtract(balance).abs() <=
                BigDecimal("0.0005")
            ) {
                signedUnits = printedUnits.negate()
                signFixed = true
                classification =
                    classifyCas(row.description, signedUnits, signedAmount)
                // mfcentral_cas.py:935-963 _reclassify_after_sign_flip
                // re-derives only switch/gift/transmission/merger
                // direction; a segregation leg keeps its pre-flip
                // type (SEGREGATION or REDEMPTION) instead of being
                // reclassified by the flipped sign.
                val descLowerSeg = row.description.lowercase()
                if ("segregat" in descLowerSeg ||
                    "side pocket" in descLowerSeg
                ) {
                    classification = classificationBeforeSignFix
                }
                // Round 4: _reclassify_after_sign_flip derives
                // direction from the flipped sign ONLY. Re-running
                // classifyCas lets an explicit "out" word override
                // it ("Gift Out" printed negative, balance proves
                // positive: oracle GIFT_IN, wording gave GIFT_OUT).
                val directionalPairs = mapOf(
                    "SWITCH_IN" to "SWITCH_OUT",
                    "SWITCH_IN_MERGER" to "SWITCH_OUT_MERGER",
                    "GIFT_IN" to "GIFT_OUT",
                    "TRANSMISSION_IN" to "TRANSMISSION_OUT",
                )
                val beforeRaw = classificationBeforeSignFix.rawType
                val pair: Pair<String, String>? =
                    directionalPairs[beforeRaw]?.let { beforeRaw to it }
                        ?: directionalPairs.entries
                            .firstOrNull { it.value == beforeRaw }
                            ?.let { it.key to it.value }
                if (pair != null && signedUnits != null) {
                    val flippedRaw = if (signedUnits.signum() < 0) {
                        pair.second
                    } else {
                        pair.first
                    }
                    classification = Classification(
                        type = when (flippedRaw) {
                            "SWITCH_IN" -> TxType.SWITCH_IN
                            "SWITCH_OUT" -> TxType.SWITCH_OUT
                            else -> if (flippedRaw.endsWith("_OUT") ||
                                flippedRaw.endsWith("_OUT_MERGER")
                            ) {
                                TxType.TRANSFER_OUT
                            } else {
                                TxType.TRANSFER_IN
                            }
                        },
                        warnings = classification.warnings,
                        rawType = flippedRaw,
                        reversal = false,
                    )
                }
                if (classification.skipAsAdministrative) {
                    skippedRows++
                    return
                }
            }
            val rowWarnings = classification.warnings.toMutableList()
            if (signFixed && detectedSource != SourceKind.MFCENTRAL_CAS) {
                // MFCentral prints unsigned units, so its sign-fix
                // (mfcentral_cas.py:1015-1028) is silent there.
                // CAMS/KFintech print signed units: a flip means
                // the printed sign contradicted the printed
                // balance movement, which must not pass silently
                // just because the flip reconciles it.
                rowWarnings += "Balance check failed: printed units " +
                    "sign does not match the printed balance " +
                    "movement; units sign flipped to $signedUnits " +
                    "to reconcile - verify in review"
            }
            row.columnWarning?.let { rowWarnings += it }
            if (isDuplicatePrint) {
                rowWarnings += "Identical row repeated across a page break " +
                    "with an unchanged balance; likely a duplicate print - " +
                    "verify in review"
            }
            var type = classification.type
            val unitsMagnitude = signedUnits?.abs()
            val amountMagnitude = signedAmount?.abs()
            // Merger direction guard kept from Homefolio review
            // design: balance delta decides when sign-fix could not
            // (delta magnitude differs from units), and a merger leg
            // with no balance/sign/explicit direction is unknown,
            // not guessed as merger-in.
            val descLowerMerger = row.description.lowercase()
            if (("merger" in descLowerMerger || "amalgamation" in descLowerMerger) &&
                type in setOf(TxType.TRANSFER_IN, TxType.TRANSFER_OUT, null)
            ) {
                val explicitDirection = Regex(
                    """\b(?:switch|transfer|shift)\s+(?:in|out)\b""",
                ).containsMatchIn(descLowerMerger)
                val balanceDelta = if (balance != null && runningBefore != null) {
                    balance.subtract(runningBefore)
                } else {
                    null
                }
                when {
                    balanceDelta != null && balanceDelta.signum() != 0 -> {
                        val byDelta = if (balanceDelta.signum() > 0) {
                            TxType.TRANSFER_IN
                        } else {
                            TxType.TRANSFER_OUT
                        }
                        if (byDelta != type) {
                            rowWarnings += "Merger leg direction taken from " +
                                "balance movement ($runningBefore -> $balance); " +
                                "verify in review"
                            type = byDelta
                        }
                    }
                    balanceDelta != null -> {
                        rowWarnings += "Merger leg with unchanged balance; " +
                            "direction unknown - classify manually in review"
                        type = null
                    }
                    !explicitDirection && (signedUnits?.signum() ?: 0) >= 0 -> {
                        rowWarnings += "Merger leg direction cannot be proven " +
                            "from balance or signed units; classify manually " +
                            "in review"
                        type = null
                    }
                }
            }
            // Running balance from signed units, not from type
            // (casparser _reconcile_balances: running += units;
            // cas_pdf.py staged signed_units). Type-derived delta
            // hid sign errors: a redemption printed with positive
            // units, or a segregation/gift leg whose type direction
            // disagrees with the printed sign, reconciled cleanly
            // against the wrong movement. Unknown units = unknown
            // delta (balance check skipped, printed balance resyncs).
            val deltaForType = signedUnits
            // Some layouts print the ISIN inside the transaction row
            // instead of (or as well as) a scheme header.
            val descIsin = ISIN_PATTERN.find(row.description)?.value?.uppercase()
            // Scheme-header identity wins: an ISIN inside the narration
            // is usually the switch/merger TARGET scheme, and using it
            // would land the disposal on the wrong scheme.
            val instrumentIsin = schemeIsin ?: descIsin
            if (descIsin != null && schemeIsin != null && descIsin != schemeIsin) {
                rowWarnings += "Transaction narration ISIN $descIsin differs " +
                    "from the scheme header ISIN $schemeIsin; scheme header " +
                    "ISIN used - verify in review"
            }
            if (instrumentIsin != null && !isinCheckDigitValid(instrumentIsin)) {
                rowWarnings += "ISIN $instrumentIsin fails its check digit; " +
                    "it may have been misread from the PDF - verify in review"
            }
            if (instrumentIsin == null && schemeName == null) {
                rowWarnings += "Transaction found before any scheme header; instrument unknown"
            }
            if (folioMasked == null) {
                rowWarnings += "Folio not identified for this transaction"
            }
            for (col in listOf(Col.AMOUNT, Col.UNITS, Col.NAV, Col.BALANCE)) {
                val token = row.slot(col)
                if (token != null && hasMalformedGrouping(token)) {
                    rowWarnings += "Number '$token' has malformed digit grouping; " +
                        "value may have been misread - verify in review"
                }
            }
            // Balance reconciliation: opening + signed units must meet
            // every printed balance. Resync to the printed balance so
            // one bad row does not cascade, but count the mismatch.
            var balanceMismatch = false
            if (balance != null) {
                if (runningBefore != null && deltaForType != null &&
                    !isDuplicatePrint
                ) {
                    val expected = runningBefore.add(deltaForType)
                    if (expected.subtract(balance).abs() > BigDecimal("0.005")) {
                        balanceMismatch = true
                        balanceMismatches++
                        rowWarnings += "Balance check failed: previous balance " +
                            "$runningBefore plus this row's units gives $expected, " +
                            "statement prints $balance; a row may be missing, " +
                            "duplicated or misread - verify in review"
                    }
                }
                runningBalance = balance
                lastBalance = balance
            } else if (runningBefore != null && deltaForType != null) {
                runningBalance = runningBefore.add(deltaForType)
            }
            // Amount vs units x NAV (stamp duty/STT/exit load and IDCW
            // reinvestment net of TDS explain small gaps; a large one
            // means misread columns).
            val navMagnitude = navRaw?.abs()
            var arithmeticMismatch = false
            if (amountMagnitude != null && unitsMagnitude != null &&
                navMagnitude != null && amountMagnitude.signum() > 0 &&
                unitsMagnitude.signum() > 0 &&
                type !in setOf(
                    TxType.DIVIDEND, TxType.CHARGE, TxType.INTEREST,
                    TxType.CORPORATE_ACTION,
                )
            ) {
                val tolerance = maxOf(
                    BigDecimal("2.00"),
                    amountMagnitude.multiply(
                        if ("tds" in row.description.lowercase()) {
                            BigDecimal("0.15")
                        } else {
                            BigDecimal("0.02")
                        },
                    ),
                )
                if (amountMagnitude.subtract(unitsMagnitude.multiply(navMagnitude))
                        .abs() > tolerance
                ) {
                    arithmeticMismatch = true
                    rowWarnings += "Amount does not match units x NAV beyond " +
                        "charges/rounding; verify columns in review"
                }
            }
            if (navRaw != null && navRaw.signum() == 0 &&
                type !in setOf(TxType.DIVIDEND, TxType.CHARGE, TxType.INTEREST)
            ) {
                rowWarnings += "NAV is zero on this row; price treated as unknown"
            }
            if (navRaw != null && navRaw.signum() < 0) {
                rowWarnings += "NAV printed negative/parenthesised; " +
                    "magnitude used - verify in review"
            }
            // Sign contradiction: inflow narration with a parenthesised
            // (negative) amount but positive units. Balance movement
            // decides the leg; the contradiction must not pass silently.
            var signContradiction = false
            if (type in setOf(
                    TxType.PURCHASE, TxType.BUY, TxType.SWITCH_IN,
                    TxType.DIVIDEND_REINVEST, TxType.TRANSFER_IN,
                ) && (signedAmount?.signum() ?: 0) < 0 &&
                (signedUnits?.signum() ?: 0) > 0
            ) {
                signContradiction = true
                rowWarnings += "Sign contradiction: amount is " +
                    "parenthesised/negative but units are positive on an " +
                    "inflow row; verify in review"
            }
            val tradeDate = parseCasDate(row.dateText, periodEnd)
            var dateOutsidePeriod = false
            if (tradeDate != null && periodStart != null && tradeDate < periodStart) {
                dateOutsidePeriod = true
                rowWarnings += "Transaction date $tradeDate is before the statement " +
                    "period start $periodStart; verify in review"
            }
            if (tradeDate != null && periodEnd != null && tradeDate > periodEnd) {
                dateOutsidePeriod = true
                rowWarnings += "Transaction date $tradeDate is after the statement " +
                    "period end $periodEnd; verify in review"
            }
            // IDCW payout rows print 0.000, dash, or no units: the
            // units column is not applicable, so quantity is
            // unknown (null), never a fake 0 (the casparser-port
            // path keeps oracle quantity 0 for its differential;
            // this heuristic path follows the model rule). A
            // printed non-zero magnitude is kept. Tax / review /
            // interest rows likewise keep quantity null when zero
            // — keyed on raw type so the now type=null TDS copy
            // does not gain a fake 0 quantity.
            val units = if (type == TxType.DIVIDEND) {
                unitsMagnitude?.takeIf { it.signum() > 0 }
            } else {
                unitsMagnitude?.takeUnless {
                    it.signum() == 0 && (
                        type in setOf(TxType.CHARGE, TxType.INTEREST) ||
                            classification.rawType in setOf(
                                "STAMP_DUTY_TAX", "STT_TAX", "TDS_TAX",
                                "MISC", "UNKNOWN",
                            )
                        )
                }
            }
            blockTxnCount++
            lastTxSignature = row.signature()
            schemeBuffer += finishRow(
                ParsedTransaction(
                    source = detectedSource,
                    sourceRow = row.lineNumber,
                    instrument = InstrumentRef(
                        isin = instrumentIsin, name = schemeName, folioMasked = folioMasked,
                    ),
                    type = when (type) {
                        TxType.BUY -> TxType.PURCHASE
                        TxType.SELL -> TxType.REDEMPTION
                        else -> type
                    },
                    rawType = maskFoliosInText(
                            maskPansInText(row.description.trim()),
                        ).ifEmpty { null },
                    tradeDate = tradeDate,
                    quantity = units,
                    price = navMagnitude?.takeIf { it.signum() > 0 },
                    amount = amountMagnitude,
                    // charges/fees are set by MfCasStaged.emit
                    // (oracle fees: allocated stamp duty or 0).
                    currency = "INR",
                    panMasked = blockPanMasked ?: currentPanMasked,
                    confidence = when {
                        balanceMismatch || arithmeticMismatch ||
                            row.columnWarning != null -> 0.5
                        // Bad ISIN / zero amount on a money row must not
                        // sit above the review threshold.
                        instrumentIsin != null &&
                            !isinCheckDigitValid(instrumentIsin) -> 0.6
                        amountMagnitude?.signum() == 0 && type in setOf(
                            TxType.PURCHASE, TxType.BUY, TxType.REDEMPTION,
                            TxType.SELL, TxType.DIVIDEND, TxType.INTEREST,
                            TxType.DIVIDEND_REINVEST,
                            TxType.SWITCH_IN, TxType.SWITCH_OUT,
                        ) -> 0.6
                        // Material warnings (inferred direction, reversal
                        // flip, sign contradiction, out-of-period date,
                        // malformed grouping) cap confidence so review
                        // sorting cannot bury the row.
                        signContradiction || dateOutsidePeriod ||
                            rowWarnings.isNotEmpty() -> 0.65
                        // cas_pdf.py:1022-1025 name identity is
                        // full standing, same as ISIN identity.
                        (instrumentIsin != null || schemeName != null) &&
                            type != null -> 0.9
                        else -> 0.6
                    },
                    warnings = rowWarnings,
                    rawFields = sanitizeCasRawFields(
                        buildMap {
                            put("line", row.rawLine)
                            balance?.let { put("balance", it.toPlainString()) }
                            signedUnits?.let { put("signedUnits", it.toPlainString()) }
                            signedAmount?.let { put("signedAmount", it.toPlainString()) }
                            printedCharges?.let {
                                put("printedCharges", it.toPlainString())
                            }
                            row.orderUsed?.let {
                                put("columnOrder", it.joinToString(",") { c -> c.name })
                            }
                            put("mfRawType", classification.rawType)
                            if (classification.reversal) {
                                put("mfReversal", "true")
                                put("casReversal", "true")
                            }
                            if (signFixed) put("signFixed", "true")
                            if (amcKnown) put("amc", blockAmc)
                            // cas_pdf.py:1116-1144 detail flags.
                            when (classification.rawType) {
                                "BONUS" -> put("bonusCredit", "true")
                                "SWITCH_OUT_MERGER" -> put("merger", "true")
                                "SWITCH_IN_MERGER" -> {
                                    put("merger", "true")
                                    put("costKnown", "false")
                                    put("acquiredKnown", "false")
                                }
                                "SEGREGATION" -> {
                                    put("acquiredKnown", "false")
                                    if ((amountMagnitude?.signum() ?: 0) <= 0) {
                                        put("costKnown", "false")
                                    }
                                }
                                "GIFT_IN", "GIFT_OUT" ->
                                    put("transferReason", "gift")
                                "TRANSMISSION_IN", "TRANSMISSION_OUT" ->
                                    put("transferReason", "transmission")
                            }
                            if (classification.rawType in
                                setOf("GIFT_IN", "TRANSMISSION_IN")
                            ) {
                                put("costKnown", "false")
                                put("acquiredKnown", "false")
                            }
                            put("parserPath", parserPath)
                        },
                    ) + buildMap {
                        mfFolioIdentityHash(blockAmc, folioRawKey)
                            ?.let { put("mfIdentityHash", it) }
                        mfFolioIdentityHashLegacy(blockAmc, folioRawKey)
                            ?.let { put("mfIdentityHashLegacy", it) }
                        (blockPanIdentityHash ?: currentPanIdentityHash)
                            ?.let { put("holderIdentityHash", it) }
                    },
                ),
            )
        }

        fun flushPendingTx() {
            pendingTx?.let { finalizeTx(it) }
            pendingTx = null
            blankSinceTx = false
        }

        fun warnUnrecognised(line: String, lineNumber: Int) {
            skippedRows++
            unrecognisedTxLines++
            if (unrecognisedTxLines <= 10) {
                warnings += "Line $lineNumber: transaction-like row not " +
                    "recognised and not imported"
            }
        }

        fun pendingName(): String? =
            cleanSchemeName(pendingNameLines.joinToString(" "))

        fun resolveSchemeName(lineName: String?): String? {
            val pending = pendingName()
            return when {
                lineName == null -> pending
                pending == null -> lineName
                isSchemeFragment(lineName) ||
                    pendingNameLines.lastOrNull()?.endsWith("-") == true ||
                    lineName.split(Regex("""\s+""")).size <= 2 ->
                    cleanSchemeName("$pending $lineName")
                else -> lineName
            }
        }

        fun expirePendingDated() {
            pendingDated?.let { warnUnrecognised(it.rawLine, it.lineNumber) }
            pendingDated = null
        }

        // Folio identity preserves leading zeros and does not merge
        // spaced digit groups: casparser FOLIO_LINE_RE captures one
        // digit group with optional /suffix (cams_detailed.py:
        // 223-235), so "012345678" is a different folio from
        // "12345678" and "1234 5678" is folio 1234. Only whitespace
        // around '/' collapses (accounts.py normalize_folio).
        fun folioRawKeyOf(token: String): String =
            normalizeFolioPreservingZeros(token.trim(',', ';'))

        // Mask for a folio token, disambiguated when a different raw
        // folio already claimed the same last-four mask. The raw
        // folio is compared internally only, never stored in output.
        fun maskedFolio(token: String): String? {
            val rawKey = folioRawKeyOf(token)
            // AMC + folio identity (cas_pdf.py:976): same folio
            // number under another AMC is a different account.
            val identityKey = currentAmc.lowercase() to rawKey
            folioMaskByRawKey[identityKey]?.let { return it }
            val base = maskAccountRef(rawKey) ?: return null
            var candidate = base
            var suffix = 2
            while (candidate in folioMaskByRawKey.values) {
                candidate = "$base-${suffix++}"
            }
            if (candidate != base) {
                val note = "Two folio accounts (AMC + folio) share the " +
                    "same last four digits; masked folio identities " +
                    "were disambiguated " +
                    "($base, $candidate) - verify in review"
                if (note !in warnings) warnings += note
            }
            folioMaskByRawKey[identityKey] = candidate
            return candidate
        }

        fun clearFolio() {
            folioMasked = null
            folioRawKey = null
        }

        val lines = normalized.lines()
        fun nextMeaningful(from: Int): String? {
            for (j in from + 1 until minOf(lines.size, from + 6)) {
                val candidate = lines[j].trim()
                if (candidate.isEmpty() || isBoilerplate(candidate)) continue
                return candidate
            }
            return null
        }


        // Cash rows with dash units/NAV columns lost in extraction:
        // "IDCW Payout 714.00" (amount only), "IDCW Payout 714.00
        // 100.000" (amount + balance), "IDCW Payout 2024 714.00"
        // (year in narration), "IDCW Reinvestment 650.00" (amount
        // only, units not printed). Income must not be dropped just
        // because the row has fewer than three numeric columns.
        fun cashRow(line: String, lineNumber: Int): CasTxRow? {
            val dateMatch = dateStartPattern.find(line) ?: return null
            val rest = line.substring(dateMatch.range.last + 1).trim()
            if (rest.isEmpty()) return null
            val tokens = regroupTokens(
                rest.split(Regex("""\s+""")).filter { it.isNotEmpty() },
            )
            val numericIndices = tokens.indices.filter {
                numericToken.matches(tokens[it])
            }
            if (numericIndices.isEmpty()) return null
            // A year in the narration is not a column when a real
            // amount follows it.
            val yearIndices = numericIndices.filter { idx ->
                Regex("""^(?:19|20)\d\d$""").matches(tokens[idx]) &&
                    numericIndices.any { it > idx }
            }.toSet()
            val candidates = numericIndices.filter { it !in yearIndices }
            if (candidates.size !in 1..2) return null
            // Amount/balance must be the trailing columns.
            val lastCandidate = candidates.last()
            if (tokens.drop(lastCandidate + 1).any {
                    !dashToken.matches(it)
                }
            ) return null
            val narrationTokens = tokens.filterIndexed { idx, token ->
                idx !in candidates && !dashToken.matches(token)
            }
            val narration = narrationTokens.joinToString(" ")
                .trim(' ', '-', ':', ',')
            val lower = narration.lowercase()
            val isReinvest = ("idcw" in lower || "dividend" in lower) &&
                ("reinvest" in lower || "re-invest" in lower ||
                    "re invest" in lower)
            val cashType = mapTxType(narration)
            if (!isReinvest && cashType !in setOf(
                    TxType.DIVIDEND, TxType.CHARGE, TxType.INTEREST,
                )
            ) return null
            val amountToken = tokens[candidates[0]]
            if (candidates.size == 1) {
                return CasTxRow(
                    dateMatch.groupValues[1], narration,
                    mapOf(Col.AMOUNT to amountToken), line, lineNumber,
                )
            }
            val secondToken = tokens[candidates[1]]
            val second = parseCasDecimal(secondToken)
            if (second == null) return null
            if (second.signum() == 0) {
                // Zero units column, not a balance.
                return CasTxRow(
                    dateMatch.groupValues[1], narration,
                    mapOf(Col.AMOUNT to amountToken), line, lineNumber,
                )
            }
            val secondIsBalance = when {
                runningBalance != null &&
                    second.subtract(runningBalance!!).abs() <=
                    BigDecimal("0.005") -> true
                isReinvest -> runningBalance != null &&
                    runningBalance!!.signum() > 0 &&
                    second > runningBalance
                else -> decimalPlaces(secondToken) == 3 ||
                    decimalPlaces(amountToken) == 2 &&
                    decimalPlaces(secondToken) != 2
            }
            return if (secondIsBalance) {
                CasTxRow(
                    dateMatch.groupValues[1], narration,
                    mapOf(Col.AMOUNT to amountToken, Col.BALANCE to secondToken),
                    line, lineNumber,
                )
            } else if (isReinvest) {
                CasTxRow(
                    dateMatch.groupValues[1], narration,
                    mapOf(Col.AMOUNT to amountToken, Col.UNITS to secondToken),
                    line, lineNumber,
                )
            } else {
                null
            }
        }

        var index = 0
        while (index < lines.size) {
            val line = lines[index].trim()
            val lineNumber = index + 1
            if (line.isEmpty()) {
                if (pendingTx != null) blankSinceTx = true
                index++
                continue
            }
            if (line.lowercase() in setOf(
                    "demat holdings", "soa holdings demat holdings",
                )
            ) {
                inDematSection = true
                boilerplateSinceTx = true
                index++
                continue
            }
            if (isBoilerplate(line)) {
                boilerplateSinceTx = true
                val lower = line.lowercase()
                if (lower.startsWith("disclaimer") || lower.startsWith("note") ||
                    lower.startsWith("this is a")
                ) {
                    footerMode = true
                }
                if (line == "\u0001" || pagePattern.matches(line)) footerMode = false
                index++
                continue
            }
            // Repeated statement-period / investor header on later pages.
            if (PERIOD_PATTERNS.any { it.containsMatchIn(line) } &&
                folioLabelPattern.find(line) == null &&
                ISIN_PATTERN.find(line) == null
            ) {
                boilerplateSinceTx = true
                index++
                continue
            }
            val hasNumericToken = line.split(Regex("""\s+"""))
                .any { numericToken.matches(it) }
            if (!hasNumericToken) {
                val header = parseColumnHeader(line)
                if (header != null) {
                    columnOrder = header
                    columnOrderUsed = false
                    boilerplateSinceTx = true
                    index++
                    continue
                }
                if (isHeaderFragment(line) && index + 1 < lines.size) {
                    val combined = line + " " + lines[index + 1].trim()
                    val wrapped = parseColumnHeader(combined)
                    if (wrapped != null) {
                        columnOrder = wrapped
                        columnOrderUsed = false
                        boilerplateSinceTx = true
                        index += 2
                        continue
                    }
                }
                val summaryHeader = parseSummaryHeader(line)
                if (summaryHeader != null) {
                    summaryOrder = summaryHeader
                    boilerplateSinceTx = true
                    index++
                    continue
                }
            }

            val isDated = dateStartPattern.containsMatchIn(line)
            if (!isDated) {
                val lowerForPan = line.lowercase()
                if ("minor" in lowerForPan || "guardian" in lowerForPan) {
                    val note = "Minor/guardian folio: rows are attributed " +
                        "to the minor/holder PAN, not the guardian PAN; " +
                        "verify holder in review"
                    if (note !in warnings) warnings += note
                }
                findMaskedPan(line)?.let { found ->
                    when {
                        // Nominee/co-holder/second applicant/holder 2
                        // are never the holder of record and must not
                        // steal attribution for following folios.
                        isNonHolderPanLine(lowerForPan) -> {
                            if (currentPanMasked != null &&
                                found != currentPanMasked
                            ) {
                                val note = "Joint/nominee holding: " +
                                    "non-holder PAN present; rows " +
                                    "attributed to the first holder - " +
                                    "verify in review"
                                if (note !in warnings) warnings += note
                            }
                        }
                        // Guardian PAN must not split a minor folio
                        // already attributed to the minor; it is used
                        // only when no holder PAN has been seen.
                        "guardian" in lowerForPan &&
                            currentPanMasked != null &&
                            found != currentPanMasked -> Unit
                        else -> {
                            currentPanMasked = found
                            currentPanIdentityHash =
                                findPanIdentityHash(line)
                            pansSeen += found
                        }
                    }
                }
            }

            // Folio value wrapped onto the line after a bare label.
            if (folioLabelPending) {
                folioLabelPending = false
                val token = line.split(Regex("""\s+""")).firstOrNull()
                if (token != null && Regex("""^[0-9A-Za-z][0-9A-Za-z/\-]*$""")
                        .matches(token) && !looksLikeSchemeName(line)
                ) {
                    val masked = maskedFolio(token)
                    if (folioRawKeyOf(token) != folioRawKey) {
                        expirePendingDated()
                        flushPendingTx()
                        flushHolding()
                        schemeName = null; schemeIsin = null
                        folioMasked = masked
                        folioRawKey = folioRawKeyOf(token)
                        if (columnOrderUsed) {
                            columnOrder = null; columnOrderUsed = false
                        }
                        blockPanMasked = currentPanMasked
                    blockPanIdentityHash = currentPanIdentityHash
                        pendingNameLines = mutableListOf()
                    }
                    index++
                    continue
                }
            }

            // Folio header (repeated identically at page breaks: that
            // must not split the scheme block or reset balances).
            val folioMatch = folioLabelPattern.find(line)?.takeIf {
                val lower = line.lowercase()
                lower.startsWith("folio") || "folio no" in lower ||
                    "folio number" in lower
            }
            val folioRest = folioMatch?.groupValues?.get(1)?.trim()
            val folioTokenHasDigit = folioRest.isNullOrEmpty() ||
                folioRest.split(Regex("""\s+""")).firstOrNull()
                    ?.any { it.isDigit() } == true
            if (folioMatch != null && !isDated && folioTokenHasDigit) {
                inDematSection = false
                val rest = folioMatch.groupValues[1].trim()
                if (rest.isEmpty()) {
                    folioLabelPending = true
                    index++
                    continue
                }
                val restTokens = rest.split(Regex("""\s+"""))
                    .filter { it.isNotEmpty() }
                var folioToken = restTokens.first()
                var consumed = 1
                if (restTokens.getOrNull(1) == "/" &&
                    restTokens.getOrNull(2) != null
                ) {
                    folioToken += "/" + restTokens[2]
                    consumed = 3
                }
                // Spaced digit groups are NOT merged ("1234 5678"
                // is folio 1234, casparser FOLIO_LINE_RE); the next
                // token stays in afterFolio and is not scheme name.
                val masked = maskedFolio(folioToken)
                // Compare raw folio identity internally: folios that
                // share the same last four digits are different
                // accounts even though their masks collide.
                if (folioRawKeyOf(folioToken) != folioRawKey) {
                    expirePendingDated()
                    flushPendingTx()
                    flushHolding()
                    schemeName = null; schemeIsin = null
                    folioMasked = masked
                    folioRawKey = folioRawKeyOf(folioToken)
                    if (columnOrderUsed) {
                        columnOrder = null; columnOrderUsed = false
                    }
                    blockPanMasked = currentPanMasked
                    blockPanIdentityHash = currentPanIdentityHash
                    pendingNameLines = mutableListOf()
                } else if (blockPanMasked == null) {
                    blockPanMasked = currentPanMasked
                    blockPanIdentityHash = currentPanIdentityHash
                }
                val afterFolio = restTokens.drop(consumed).joinToString(" ")
                val afterFolioIsin = ISIN_PATTERN.find(afterFolio)
                    ?.value?.uppercase()
                if (afterFolioIsin != null) {
                    // Folio + ISIN + scheme name on one line: keep all
                    // three instead of discarding the scheme identity.
                    if (afterFolioIsin != schemeIsin || schemeName == null) {
                        if (schemeName != null || schemeIsin != null) {
                            flushPendingTx()
                            flushHolding()
                        }
                        startScheme(
                            cleanSchemeName(afterFolio), afterFolioIsin,
                            lineNumber,
                        )
                    }
                } else if (schemeName == null && looksLikeSchemeName(afterFolio)) {
                    pendingNameLines = mutableListOf(afterFolio)
                }
                footerMode = false
                index++
                continue
            }

            val schemeLabelMatch = schemeLabelPattern.find(line)
            if (schemeLabelMatch != null) {
                expirePendingDated()
                if (closingUnits != null || blockTxnCount > 0) {
                    flushPendingTx()
                    flushHolding()
                    schemeName = null; schemeIsin = null
                }
                cleanSchemeName(schemeLabelMatch.groupValues[1])?.let {
                    pendingNameLines = mutableListOf(it)
                }
                footerMode = false
                index++
                continue
            }

            // Totals are not transactions and not scheme valuation.
            // "Total Cost Value" for one scheme is cost data, handled
            // as a structural line below; grand/portfolio totals skip.
            val lowerLine = line.lowercase()
            val isGrandTotal = lowerLine.startsWith("grand total") ||
                lowerLine.startsWith("portfolio total")
            if ((totalLinePattern.containsMatchIn(line) &&
                    costPattern.find(line) == null) || isGrandTotal
            ) {
                expirePendingDated()
                flushPendingTx()
                skippedRows++
                warnings += "Line $lineNumber: totals row skipped"
                index++
                continue
            }

            // Opening/closing/NAV/valuation/cost structural lines,
            // possibly prefixed with the scheme name/ISIN on the same
            // line ("INF... Scheme Opening Unit Balance: 100.000").
            val structuralMatches = listOfNotNull(
                openingPattern.find(line), closingPattern.find(line),
                navPattern.find(line), valuationPattern.find(line),
                costPattern.find(line), avgCostPattern.find(line),
                noTxnPattern.find(line),
            )
            if (!isDated && structuralMatches.isNotEmpty()) {
                expirePendingDated()
                flushPendingTx()
                val prefix = line.substring(
                    0, structuralMatches.minOf { it.range.first },
                ).trim()
                val prefixIsin = ISIN_PATTERN.find(prefix)?.value?.uppercase()
                val prefixName = cleanSchemeName(prefix)
                when {
                    prefixIsin != null && prefixIsin != schemeIsin -> {
                        flushHolding()
                        startScheme(resolveSchemeName(prefixName), prefixIsin, lineNumber)
                    }
                    openingPattern.containsMatchIn(line) &&
                        (closingUnits != null || blockTxnCount > 0 || noTransactions) &&
                        (schemeName != null || schemeIsin != null) &&
                        (prefixName != null || prefixIsin != null ||
                            pendingNameLines.isNotEmpty()) -> {
                        // New scheme block; its header was name-only.
                        flushHolding()
                        startScheme(resolveSchemeName(prefixName), prefixIsin, lineNumber)
                    }
                    openingPattern.containsMatchIn(line) &&
                        (closingUnits != null || blockTxnCount > 0) &&
                        (schemeName != null || schemeIsin != null) -> {
                        // Opening balance with no new scheme header:
                        // keep the current identity rather than wiping
                        // it to unknown; the block boundary is unclear.
                        flushHolding()
                        startScheme(schemeName, schemeIsin, lineNumber)
                        blockWarnings += "Opening balance found without a " +
                            "new scheme header; attributed to the previous " +
                            "scheme - verify in review"
                    }
                    schemeName == null && schemeIsin == null &&
                        (prefixName != null || pendingNameLines.isNotEmpty()) -> {
                        startScheme(resolveSchemeName(prefixName), prefixIsin, lineNumber)
                    }
                    prefixName != null && schemeName == null -> schemeName = prefixName
                }
                openingPattern.find(line)?.let {
                    openingUnits = parseCasDecimal(it.groupValues[1])
                    if (blockTxnCount == 0) runningBalance = openingUnits
                }
                closingPattern.find(line)?.let {
                    closingUnits = parseCasDecimal(it.groupValues[1])
                }
                navPattern.find(line)?.let {
                    nav = parseCasDecimal(it.groupValues[2])?.abs()
                    navDate = parseCasDate(
                        it.groupValues[1].ifEmpty { it.groupValues[3] }, periodEnd,
                    ) ?: navDate
                }
                valuationPattern.find(line)?.let {
                    valuation = parseCasDecimal(it.groupValues[2])?.abs()
                    valuationDate = parseCasDate(it.groupValues[1], periodEnd)
                        ?: valuationDate
                }
                costPattern.find(line)?.let {
                    costValue = parseCasDecimal(it.groupValues[1])?.abs()
                }
                avgCostPattern.find(line)?.let {
                    averageCost = parseCasDecimal(it.groupValues[1])?.abs()
                }
                if (noTxnPattern.containsMatchIn(line)) noTransactions = true
                footerMode = false
                index++
                continue
            }

            if (isDated) {
                footerMode = false
                // Dated balance rows are structural, not transactions:
                // "01-Apr-2023 Opening Balance 100.000",
                // "31-Mar-2024 Closing Balance 150.000".
                val datedOpening = openingPattern.find(line)
                val datedClosing = closingPattern.find(line)
                val balanceAsOn = Regex(
                    """(?i)balance\s+(?:as\s+)?on\s+(?:$DATE_TOKEN)\s*[:\-]?\s*""" +
                        """($casNumber)""",
                ).find(line)
                if (datedOpening != null || datedClosing != null ||
                    balanceAsOn != null
                ) {
                    expirePendingDated()
                    flushPendingTx()
                    skippedRows++
                    // A dated balance row printed as a table row carries
                    // amount/units/NAV/balance columns; the unit balance
                    // is the last column, not the amount the label
                    // pattern captures first.
                    val trailingNumerics = line.split(Regex("""\s+"""))
                        .filter { numericToken.matches(it) }
                    fun balanceValue(captured: String): BigDecimal? =
                        if (trailingNumerics.size >= 3) {
                            parseCasDecimal(trailingNumerics.last())
                        } else {
                            parseCasDecimal(captured)
                        }
                    datedOpening?.let {
                        openingUnits = balanceValue(it.groupValues[1])
                        if (blockTxnCount == 0) runningBalance = openingUnits
                    }
                    datedClosing?.let {
                        closingUnits = balanceValue(it.groupValues[1])
                    }
                    balanceAsOn?.let {
                        closingUnits = balanceValue(it.groupValues[1])
                    }
                    index++
                    continue
                }
                // A new dated row ends the previous narration; finalise
                // it first so balance continuity checks below see the
                // true running balance.
                flushPendingTx()
                val row = cashRow(line, lineNumber)
                    ?: parseTxRow(line, lineNumber, columnOrder, runningBalance)
                if (row == null) {
                    val dateMatch = dateStartPattern.find(line)!!
                    val descPart = line.substring(dateMatch.range.last + 1)
                        .trim().trim(' ', '-', ':', ',')
                    val numericCount = line.split(Regex("""\s+"""))
                        .count { numericToken.matches(it) }
                    val next = nextMeaningful(index)
                    val nextContinues = next != null &&
                        (numericToken.matches(next.split(Regex("""\s+""")).first()) ||
                            dashToken.matches(next.split(Regex("""\s+""")).first()) ||
                            parseTxRow(
                                "${dateMatch.groupValues[1]} $descPart $next",
                                lineNumber, columnOrder, runningBalance,
                            ) != null)
                    if (descPart.isNotEmpty() && numericCount < 3 && nextContinues) {
                        // Narration/columns wrap to the next line.
                        expirePendingDated()
                        pendingDated = CasTxRow(
                            dateMatch.groupValues[1], descPart, emptyMap(),
                            line, lineNumber,
                        )
                    } else if (numericCount >= 2 ||
                        mapTxType(descPart) != null ||
                        descPart.lowercase().let { desc ->
                            listOf(
                                "switch", "stp", "swp", "sip", "idcw",
                                "dividend", "bonus", "merger", "reversal",
                            ).any { it in desc }
                        }
                    ) {
                        warnUnrecognised(line, lineNumber)
                    }
                    index++
                    continue
                }
                if (totalLinePattern.containsMatchIn(row.description) ||
                    row.description.lowercase().startsWith("balance")
                ) {
                    expirePendingDated()
                    flushPendingTx()
                    skippedRows++
                    warnings += "Line $lineNumber: balance/totals row skipped"
                    index++
                    continue
                }
                expirePendingDated()
                flushPendingTx()
                // Name-only scheme header (no ISIN/opening line) whose
                // first transaction has now arrived.
                if (pendingNameLines.isNotEmpty() &&
                    (schemeName == null && schemeIsin == null ||
                        closingUnits != null)
                ) {
                    if (schemeName != null || schemeIsin != null) flushHolding()
                    startScheme(pendingName(), null, lineNumber)
                }
                if (columnOrder != null) columnOrderUsed = true
                row.boilerplateBefore = boilerplateSinceTx
                boilerplateSinceTx = false
                pendingTx = row
                index++
                continue
            }

            // Continuation of a dated row whose columns wrapped.
            if (pendingDated != null) {
                val pending = pendingDated!!
                val combined = "${pending.dateText} ${pending.description} $line"
                val row = parseTxRow(
                    combined, pending.lineNumber, columnOrder, runningBalance,
                )
                if (row != null) {
                    pendingDated = null
                    flushPendingTx()
                    row.boilerplateBefore = boilerplateSinceTx
                    boilerplateSinceTx = false
                    pendingTx = row
                    index++
                    continue
                }
                val structuralPlain = ISIN_PATTERN.containsMatchIn(line) ||
                    folioLabelPattern.containsMatchIn(line) ||
                    openingPattern.containsMatchIn(line) ||
                    closingPattern.containsMatchIn(line) ||
                    amcPattern.matches(line)
                if (!structuralPlain && line.length <= 140) {
                    pending.description = "${pending.description} $line".trim()
                    pending.rawLine = "${pending.rawLine} $line"
                    index++
                    continue
                }
                expirePendingDated()
            }

            // Scheme header / summary row carrying an ISIN.
            val isinInLine = ISIN_PATTERN.find(line)?.value?.uppercase()
            if (isinInLine != null) {
                val summary = parseSummaryRow(line, summaryOrder)
                if (isinInLine == schemeIsin && closingUnits == null &&
                    summary == null
                ) {
                    // Do not flush a pending transaction: its narration
                    // may continue after the repeated page header.
                    // Repeated scheme header at a page break: merge a
                    // name fragment, never reset balances/transactions.
                    val fragment = cleanSchemeName(line)
                    if (schemeName == null) {
                        schemeName = fragment
                    } else if (fragment != null &&
                        fragment.lowercase() !in schemeName!!.lowercase() &&
                        isSchemeFragment(fragment)
                    ) {
                        schemeName = "$schemeName $fragment"
                    }
                    footerMode = false
                    index++
                    continue
                }
                expirePendingDated()
                flushPendingTx()
                // An opening/closing balance printed before its scheme
                // header belongs to this scheme; flushing would drop it.
                if (schemeName != null || schemeIsin != null) flushHolding()
                startScheme(
                    resolveSchemeName(summary?.name ?: cleanSchemeName(line)),
                    isinInLine, lineNumber,
                )
                if (summary != null) {
                    // A detailed scheme header can carry trailing
                    // units/NAV/value; when an opening balance, column
                    // header or transaction follows, it is a header
                    // snapshot, not a summary holding, and must not
                    // wipe the scheme identity at the opening line.
                    val nextLine = nextMeaningful(index)
                    val detailedFollows = nextLine != null &&
                        (openingPattern.containsMatchIn(nextLine) ||
                            parseColumnHeader(nextLine) != null ||
                            dateStartPattern.containsMatchIn(nextLine))
                    if (detailedFollows) {
                        nav = summary.nav ?: nav
                        blockWarnings += "Scheme header carried trailing " +
                            "units/NAV/value figures; treated as a detailed " +
                            "scheme header, not a summary holding - verify " +
                            "in review"
                    } else {
                        blockSummaryRow = true
                        if (inDematSection) {
                            clearFolio()
                            blockWarnings += "Demat holding inside an MF CAS; " +
                                "imported as a holding without a folio - verify in review"
                        }
                        closingUnits = summary.units
                        nav = summary.nav ?: nav
                        valuation = summary.value ?: valuation
                        costValue = summary.cost ?: costValue
                    }
                    summary.folioToken?.let {
                        folioMasked = maskedFolio(it)
                        folioRawKey = folioRawKeyOf(it)
                    }
                }
                footerMode = false
                index++
                continue
            }

            // Summary row without an ISIN (name + units/NAV/value).
            if (summaryOrder != null || looksLikeSchemeName(line)) {
                val summary = parseSummaryRow(line, summaryOrder)
                if (summary != null && summary.name != null) {
                    flushPendingTx()
                    flushHolding()
                    startScheme(summary.name, null, lineNumber)
                    val nextLine = nextMeaningful(index)
                    val detailedFollows = nextLine != null &&
                        (openingPattern.containsMatchIn(nextLine) ||
                            parseColumnHeader(nextLine) != null ||
                            dateStartPattern.containsMatchIn(nextLine))
                    if (detailedFollows) {
                        nav = summary.nav
                        blockWarnings += "Scheme header carried trailing " +
                            "units/NAV/value figures; treated as a detailed " +
                            "scheme header, not a summary holding - verify " +
                            "in review"
                    } else {
                        blockSummaryRow = true
                        closingUnits = summary.units
                        nav = summary.nav
                        valuation = summary.value
                        costValue = summary.cost
                    }
                    summary.folioToken?.let {
                        folioMasked = maskedFolio(it)
                        folioRawKey = folioRawKeyOf(it)
                    }
                    footerMode = false
                    index++
                    continue
                }
            }

            // AMC heading ends the previous folio/scheme. A wrapped
            // narration ("Switch to Axis Mutual Fund") is handled as a
            // transaction continuation below, not an AMC heading.
            if (amcPattern.matches(line) &&
                line.length <= 140 &&
                line.split(Regex("""\s+""")).size <= 8 &&
                // mfcentral_cas.py:564-595 _is_amc_line guards.
                listOf(
                    "folio no", "advisor:", "opening unit balance",
                    "closing unit balance", "valuation", "nav as on",
                    "nav on", "kyc", "pan :", "pan:", "email",
                    "from date", "no transaction",
                    "consolidated account statement",
                ).none { it in line.lowercase() } &&
                ISIN_PATTERN.find(line) == null &&
                // Bare "MF" ending (mfcentral_cas.py:108-111) is an
                // AMC heading only when a folio line follows; a
                // name-only scheme ending in MF stays a scheme.
                (!line.uppercase().endsWith(" MF") ||
                    nextMeaningful(index)?.lowercase()
                        ?.startsWith("folio") == true) &&
                (pendingTx == null || blankSinceTx || closingUnits != null)
            ) {
                expirePendingDated()
                flushPendingTx()
                if (schemeName != null || schemeIsin != null) {
                    flushHolding()
                    schemeName = null; schemeIsin = null
                }
                // mfcentral_cas.py:1189-1195 AMC heading flushes the
                // scheme and clears folio/PAN/KYC for the next AMC;
                // cas_pdf.py:178-182 _normalize_amc.
                clearFolio()
                val amcName = line.replace(Regex("""\s+"""), " ").trim()
                currentAmc = if (amcName.isEmpty() ||
                    amcName.uppercase() == "UNKNOWN"
                ) {
                    "Mutual Fund"
                } else {
                    amcName
                }
                amcKnown = true
                blockAmc = currentAmc
                if (columnOrderUsed) {
                    columnOrder = null; columnOrderUsed = false
                }
                pendingNameLines = mutableListOf()
                footerMode = false
                index++
                continue
            }

            if (Regex("""(?i)^(kyc|pan\s*kyc|pan|advisor|registrar|rta)\b""")
                    .containsMatchIn(line)
            ) {
                index++
                continue
            }

            if (footerMode) {
                val next = nextMeaningful(index)
                val schemeAfterFooter = looksLikeSchemeName(line) && next != null &&
                    (openingPattern.containsMatchIn(next) ||
                        ISIN_PATTERN.containsMatchIn(next))
                if (!schemeAfterFooter) {
                    index++
                    continue
                }
                footerMode = false
            }

            // Wrapped transaction narration continuation.
            if (pendingTx != null) {
                val pending = pendingTx!!
                val next = nextMeaningful(index)
                val nextIsSchemeStart = next != null &&
                    (openingPattern.containsMatchIn(next) ||
                        schemeLabelPattern.containsMatchIn(next) ||
                        ISIN_PATTERN.containsMatchIn(next) ||
                        folioLabelPattern.containsMatchIn(next) ||
                        closingPattern.containsMatchIn(next) ||
                        amcPattern.matches(next) ||
                        parseSummaryHeader(next) != null)
                val lineIsSchemeStart = looksLikeSchemeName(line) &&
                    nextIsSchemeStart
                val descLower = pending.description.lowercase()
                val descIncomplete = descLower.endsWith("-") ||
                    listOf(
                        " to", " from", " for", " switch", " stp", " idcw",
                        " dividend", " systematic", " lateral",
                    ).any { descLower.endsWith(it) } ||
                    line.firstOrNull()?.isLowerCase() == true
                val looksLikeAddress = Regex("""\b\d{6}\b""").containsMatchIn(line) ||
                    line.firstOrNull()?.isDigit() == true
                // Repeated investor page header (name/address lines
                // before a PAN/period line) is not narration.
                var pageHeaderLikely = false
                if (boilerplateSinceTx && !descIncomplete) {
                    for (j in index + 1 until minOf(lines.size, index + 6)) {
                        val ahead = lines[j].trim()
                        if (ahead.isEmpty() || isBoilerplate(ahead)) continue
                        if (dateStartPattern.containsMatchIn(ahead) ||
                            closingPattern.containsMatchIn(ahead) ||
                            openingPattern.containsMatchIn(ahead)
                        ) break
                        if (findMaskedPan(ahead) != null ||
                            PERIOD_PATTERNS.any { it.containsMatchIn(ahead) } ||
                            Regex("""(?i)^(investor|pan|e-?mail)\b""")
                                .containsMatchIn(ahead)
                        ) {
                            pageHeaderLikely = true
                            break
                        }
                    }
                }
                if (pageHeaderLikely) {
                    index++
                    continue
                }
                // Only join lines that plausibly continue the
                // narration: incomplete description, lowercase or
                // scheme-fragment start, or narration vocabulary.
                // A bare address/name line after a complete narration
                // ("MG Road Bengaluru" after "Purchase") is not a
                // continuation.
                val lineLower = line.lowercase()
                val narrationLike = descIncomplete ||
                    isSchemeFragment(line) ||
                    line.firstOrNull()?.isLowerCase() == true ||
                    line.startsWith("(") ||
                    listOf(
                        "instalment", "installment", "sip", "switch",
                        "redemption", "purchase", "idcw", "dividend",
                        "bonus", "merger", "reversal", "cancelled",
                        "rejected", "dishonour", "payout", "reinvestment",
                        "stamp duty", "tds", "systematic", "transfer",
                    ).any { it in lineLower }
                if (!lineIsSchemeStart && !looksLikeAddress && narrationLike &&
                    line.length <= 140 && (!blankSinceTx || descIncomplete)
                ) {
                    pending.description = "${pending.description} $line".trim()
                    pending.rawLine = "${pending.rawLine} $line"
                    blankSinceTx = false
                    index++
                    continue
                }
                flushPendingTx()
            }

            // Scheme-name fragment after an ISIN header line
            // ("Direct Plan - Growth Option" on its own line).
            if (schemeIsin != null && blockTxnCount == 0 &&
                openingUnits == null && closingUnits == null &&
                isSchemeFragment(line)
            ) {
                cleanSchemeName(line)?.let { fragment ->
                    schemeName = listOfNotNull(schemeName, fragment)
                        .joinToString(" ")
                }
                index++
                continue
            }

            // Buffer candidate scheme-name lines inside a folio; they
            // are only used when an ISIN/opening line confirms them,
            // so investor/address lines cannot become scheme names.
            if (folioMasked != null || pendingNameLines.isNotEmpty()) {
                val addressLike = Regex("""\b\d{6}\b""").containsMatchIn(line) ||
                    line.firstOrNull()?.isDigit() == true
                if (!addressLike && line.firstOrNull()?.isLetter() == true &&
                    (looksLikeSchemeName(line) || isSchemeFragment(line) ||
                        pendingNameLines.isNotEmpty())
                ) {
                    pendingNameLines += line
                    if (pendingNameLines.size > 3) pendingNameLines.removeAt(0)
                }
            }
            index++
        }
        flushPendingTx()
        expirePendingDated()
        flushHolding()

        if (pansSeen.size > 1) {
            warnings += "Statement contains ${pansSeen.size} PANs (${pansSeen.joinToString()}); " +
                "rows are attributed to the nearest preceding PAN - verify holder attribution in review"
        }
        if (unrecognisedTxLines > 10) {
            warnings += "$unrecognisedTxLines transaction-like rows were not recognised " +
                "and not imported (first 10 listed above)"
        }
        if (transactions.isEmpty() && holdings.isNotEmpty()) {
            warnings += if (isSummaryMarker) {
                "This is a summary CAS: holdings only, no transaction history, " +
                    "purchase dates or cost. Holdings import as opening lots " +
                    "needing review; request a detailed CAS for FIFO lots"
            } else {
                "No transactions recognised; holdings import as opening lots " +
                    "with unknown purchase date/cost - verify this is not a " +
                    "detailed CAS whose transaction rows were misread"
            }
        }
        if (transactions.isEmpty() && holdings.isEmpty()) {
            warnings += "No folio/scheme/transaction rows recognised; check this is a " +
                "detailed (not summary) CAS, or that the PDF text layer is readable"
        }
        // Unmatched switch legs: pair switch-out with switch-in for
        // the same holder inside this statement, allowing settlement
        // lag (switch-in a few days later) and exit load / charges
        // (amount a little lower). Legs never pair across holders.
        // Leftovers may belong to another AMC/statement and must be
        // visible in review.
        val switchIns = transactions
            .filter { it.type == TxType.SWITCH_IN }.toMutableList()
        for (out in transactions.filter { it.type == TxType.SWITCH_OUT }) {
            val match = switchIns
                .filter { candidate ->
                    candidate.amount != null && out.amount != null &&
                        (candidate.panMasked == null ||
                            out.panMasked == null ||
                            candidate.panMasked == out.panMasked) &&
                        run {
                            val tolerance = maxOf(
                                BigDecimal("1.00"),
                                out.amount!!.multiply(BigDecimal("0.02")),
                            )
                            candidate.amount!!.subtract(out.amount!!).abs() <=
                                tolerance
                        } &&
                        run {
                            val outDate = out.tradeDate
                            val inDate = candidate.tradeDate
                            outDate == null || inDate == null ||
                                (inDate >= outDate.minusDays(1) &&
                                    inDate <= outDate.plusDays(7))
                        }
                }
                .minWithOrNull(
                    compareBy(
                        { candidate ->
                            candidate.amount!!.subtract(out.amount!!).abs()
                        },
                        { candidate ->
                            val outDate = out.tradeDate
                            val inDate = candidate.tradeDate
                            if (outDate == null || inDate == null) {
                                Long.MAX_VALUE
                            } else {
                                kotlin.math.abs(
                                    inDate.toEpochDay() - outDate.toEpochDay(),
                                )
                            }
                        },
                    ),
                )
            if (match != null) {
                switchIns.remove(match)
            } else {
                warnings += "Unmatched switch-out leg on ${out.tradeDate} " +
                    "; " +
                    "counterpart switch-in not in this statement - verify in review"
            }
        }
        for (leftover in switchIns) {
            warnings += "Unmatched switch-in leg on ${leftover.tradeDate} " +
                "; " +
                "counterpart switch-out not in this statement - verify in review"
        }
        // Exact duplicate holding blocks (a repeated folio page) must
        // not double the snapshot; differing quantities are kept.
        val dedupedHoldings = mutableListOf<ParsedHolding>()
        for (holding in holdings) {
            fun sameDecimal(a: BigDecimal?, b: BigDecimal?): Boolean =
                if (a == null || b == null) a == null && b == null
                else a.compareTo(b) == 0
            // Dedup identity includes account/folio identity and
            // amounts: same scheme/quantity under another AMC,
            // folio, holder, or at a different cost/value is a
            // different holding, not a repeated page.
            val duplicate = dedupedHoldings.any { existing ->
                existing.instrument == holding.instrument &&
                    existing.accountMasked == holding.accountMasked &&
                    canonicalAmcKey(existing.rawFields["amc"]) ==
                    canonicalAmcKey(holding.rawFields["amc"]) &&
                    existing.rawFields["mfIdentityHash"] ==
                    holding.rawFields["mfIdentityHash"] &&
                    existing.rawFields["holderIdentityHash"] ==
                    holding.rawFields["holderIdentityHash"] &&
                    holding.quantity != null &&
                    sameDecimal(existing.quantity, holding.quantity) &&
                    sameDecimal(existing.currentValue, holding.currentValue) &&
                    sameDecimal(existing.price, holding.price) &&
                    sameDecimal(existing.averageCost, holding.averageCost) &&
                    existing.rawFields["costValue"]?.let(::parseDecimal)
                        ?.let { a ->
                            holding.rawFields["costValue"]
                                ?.let(::parseDecimal)?.let { b ->
                                    a.compareTo(b) == 0
                                } ?: false
                        } != false &&
                    existing.asOfDate == holding.asOfDate &&
                    existing.panMasked == holding.panMasked &&
                    existing.rawFields["holdingKind"] ==
                    holding.rawFields["holdingKind"]
            }
            if (duplicate) {
                skippedRows++
                warnings += "Duplicate holding block " +
                    "skipped; identical folio/scheme snapshot already read"
            } else {
                dedupedHoldings += holding
            }
        }
        // cas_pdf.py:147-187 _merge_scheme_rows within each folio.
        val (mergedHoldings, foldedSchemeRows) =
            mergeMfSchemeHoldings(dedupedHoldings)
        if (foldedSchemeRows > 0) {
            warnings += "$foldedSchemeRows split scheme row(s) merged " +
                "by AMC + folio identity + PAN identity + ISIN " +
                "(units/value summed)"
        }
        // Transactions of a merged scheme are concatenated before
        // reversal matching / stamp-STT allocation in Chavanni;
        // re-run the staged emit over each split scheme's rows so a
        // reversal or tax row in one block can match/allocate
        // against a leg in the other.
        for ((key, count) in schemeBlockCounts) {
            if (count < 2) continue
            val indices = transactions.indices.filter { idx ->
                val tx = transactions[idx]
                canonicalAmcKey(tx.rawFields["amc"]) == key[0] &&
                    tx.rawFields["mfIdentityHash"] == key[1] &&
                    tx.instrument.folioMasked == key[2] &&
                    tx.instrument.isin?.uppercase() == key[3] &&
                    tx.rawFields["holderIdentityHash"] == key[4]
            }
            if (indices.size < 2) continue
            val subset = indices.map { transactions[it] }
            val staged = MfCasStaged.emit(
                subset,
                dropReprintedStampDuty =
                    detectedSource == SourceKind.KFINTECH_CAS,
            )
            val insertAt = indices.first()
            for (idx in indices.asReversed()) transactions.removeAt(idx)
            transactions.addAll(insertAt, staged.transactions)
            skippedRows += staged.skippedRows
            warnings += staged.warnings
            // Cross-block reversal pairs only surface in this
            // merged re-emit; legs each block already produced
            // must not double-count (occurrence-aware removal in
            // Pipeline counts legs). Multiset-subtract the legs
            // already collected, add only the excess.
            val alreadyCollected = cancelledLegs
                .groupingBy { it }.eachCount().toMutableMap()
            for (leg in staged.cancelledLegs) {
                val seen = alreadyCollected[leg] ?: 0
                if (seen > 0) {
                    alreadyCollected[leg] = seen - 1
                } else {
                    cancelledLegs += leg
                }
            }
        }
        // cas_pdf.py:1247-1253 period-opening warning (MFCentral).
        if (mergedHoldings.any {
                it.rawFields["periodOpeningBalance"] == "true"
            }
        ) {
            warnings += "One or more schemes have an Opening Unit " +
                "Balance from before the statement start date; these " +
                "opening lots carry no purchase dates or cost and add " +
                "only units not already covered by earlier statements " +
                "in the same folio. Watch for unlinked broker overlaps " +
                "or import an earlier CAMS/KFintech Detailed CAS for " +
                "full cost basis."
        }
        if (cancelledLegs.isNotEmpty()) {
            warnings += "${cancelledLegs.size} cancelled leg(s) " +
                "recorded for cross-statement matching; a stored " +
                "copy will be shown for removal in review"
        }
        val result = ParseResult(
            source = detectedSource,
            transactions = transactions,
            holdings = mergedHoldings,
            panMasked = firstPanMasked,
            periodStart = periodStart,
            periodEnd = periodEnd,
            warnings = warnings,
            skippedRows = skippedRows,
            cancelled = cancelledLegs.map { it.toModel() },
        )
        // preview.py:191-240 refusal (out-of-range numbers,
        // >300-char name/account fields) for MF CAS.
        refuseOutOfRangeCas(result)
        return result
    }

    private data class SummaryRow(
        val name: String?,
        val units: BigDecimal?,
        val nav: BigDecimal?,
        val value: BigDecimal?,
        val cost: BigDecimal?,
        val folioToken: String? = null,
    )

    /**
     * Summary-CAS scheme row: `ISIN  Scheme Name  Units  NAV  Value`
     * (optionally with a cost column or a leading folio number). Only
     * accepted when units x NAV reconciles with the value (or a printed
     * summary header fixes the order), so a scheme header that merely
     * ends in numbers is never misread as a holding.
     */
    private fun parseSummaryRow(line: String, order: List<SummaryCol>?): SummaryRow? {
        if (openingPattern.containsMatchIn(line) ||
            closingPattern.containsMatchIn(line) ||
            valuationPattern.containsMatchIn(line) ||
            navPattern.containsMatchIn(line)
        ) return null
        val rawTokens = line.split(Regex("""\s+""")).filter { it.isNotEmpty() }
        val regrouped = regroupTokens(rawTokens)
        if (regrouped != rawTokens) {
            // Space-grouped figures merge greedily; keep whichever
            // reading reconciles.
            return parseSummaryTokens(regrouped, order)
                ?: parseSummaryTokens(rawTokens, order)
        }
        return parseSummaryTokens(rawTokens, order)
    }

    private fun parseSummaryTokens(
        tokens: List<String>,
        order: List<SummaryCol>?,
    ): SummaryRow? {
        var split = tokens.size
        val trailing = mutableListOf<String>()
        while (split > 0 && trailing.size < 4) {
            val token = tokens[split - 1]
            if (numericToken.matches(token) || dashToken.matches(token)) {
                trailing.add(0, token)
                split--
            } else {
                break
            }
        }
        if (trailing.size < 3) return null
        // Leading folio token (before the scheme name, or right after
        // the ISIN) is folio identity, not part of the scheme name.
        val nameTokens = tokens.take(split).toMutableList()
        var leadingFolio: String? = null
        val folioIndex = nameTokens.indices.firstOrNull { idx ->
            val token = nameTokens[idx].trim(',', ';')
            token.length >= 6 && token.all { it.isDigit() } &&
                (idx == 0 || ISIN_PATTERN.matches(nameTokens[idx - 1]))
        }
        if (folioIndex != null && nameTokens.size > folioIndex + 1) {
            leadingFolio = nameTokens.removeAt(folioIndex).trim(',', ';')
        }
        val name = cleanSchemeName(nameTokens.joinToString(" "))
        fun value(token: String?): BigDecimal? =
            token?.takeUnless { dashToken.matches(it) || hasMalformedGrouping(it) }
                ?.let(::parseCasDecimal)?.abs()
        fun reconciles(units: BigDecimal?, nav: BigDecimal?, total: BigDecimal?): Boolean {
            if (units == null || total == null) return false
            if (units.signum() == 0) return total.signum() == 0
            if (nav == null) return false
            return units.multiply(nav).subtract(total).abs() <=
                maxOf(BigDecimal("2.00"), total.multiply(BigDecimal("0.02")))
        }
        if (order != null && trailing.size == order.size) {
            val byCol = order.zip(trailing).toMap()
            val units = value(byCol[SummaryCol.UNITS])
            val nav = value(byCol[SummaryCol.NAV])
            val total = value(byCol[SummaryCol.VALUE])
            if (units != null && (total == null || reconciles(units, nav, total))) {
                return SummaryRow(
                    name, units, nav, total, value(byCol[SummaryCol.COST]),
                    leadingFolio,
                )
            }
            return null
        }
        if (trailing.size == 3) {
            val units = value(trailing[0])
            val nav = value(trailing[1])
            val total = value(trailing[2])
            return if (reconciles(units, nav, total)) {
                SummaryRow(name, units, nav, total, null, leadingFolio)
            } else {
                null
            }
        }
        // Four trailing numbers: Units NAV Cost Value, or
        // Folio Units NAV Value (folio is a bare integer).
        val units = value(trailing[0])
        val nav = value(trailing[1])
        val cost = value(trailing[2])
        val total = value(trailing[3])
        if (reconciles(units, nav, total)) {
            return SummaryRow(name, units, nav, total, cost, leadingFolio)
        }
        val folioUnits = value(trailing[1])
        val folioNav = value(trailing[2])
        if (!trailing[0].contains('.') && reconciles(folioUnits, folioNav, total)) {
            return SummaryRow(name, folioUnits, folioNav, total, null, trailing[0])
        }
        return null
    }
}


// ---------------------------------------------------------------------------
// NSDL / CDSL CAS (demat)
// ---------------------------------------------------------------------------

/**
 * Depository CAS from extracted text, modelled on the real CDSL/NSDL
 * e-CAS layout (and on Chavanni, which reads the same statements via
 * casparser into accounts -> equities / mutual_funds / bonds holdings):
 *
 *  - A summary, then per-DP-account holdings tables whose columns are
 *    ISIN | Security | Current Balance | Free Balance | Pledge |
 *    Earmark/Lock-in | Rate/Price | Value (order varies), an MF
 *    section with Folio | ISIN | Scheme | Units | NAV | Value, and
 *  - a transaction statement grouped by security (ISIN group header,
 *    then Date | Particulars | Credit | Debit | Balance rows), or with
 *    the ISIN repeated per row. Direction is carried by the populated
 *    Credit/Debit column or by By/To particulars; no price/amount is
 *    printed, so none is invented.
 *
 * Column meaning comes from the printed header when one is recognised;
 * otherwise holdings map by reconciliation (quantity x rate = value,
 * value last) and never by blind first-three position, which read
 * Free Balance as price and Pledge Balance as value on real files.
 */
object DepositoryCasParser : CasTextParser {
    override val source: SourceKind = SourceKind.NSDL_CAS

    fun detectSource(text: String): SourceKind {
        // Issuer markers in the header area win; a stray mention of the
        // other depository in a particulars/disclaimer line must not
        // relabel the whole statement.
        val head = text.lines().take(60).joinToString("\n").uppercase()
        val cdslHead = listOf("CDSL", "CENTRAL DEPOSITORY").sumOf {
            head.split(it).size - 1
        }
        val nsdlHead = listOf("NSDL", "NATIONAL SECURITIES DEPOSITORY").sumOf {
            head.split(it).size - 1
        }
        if (cdslHead != nsdlHead) {
            return if (cdslHead > nsdlHead) SourceKind.CDSL_CAS else SourceKind.NSDL_CAS
        }
        val upper = text.uppercase()
        val cdsl = listOf("CDSL", "CENTRAL DEPOSITORY").sumOf { upper.split(it).size - 1 }
        val nsdl = listOf("NSDL", "NATIONAL SECURITIES DEPOSITORY").sumOf {
            upper.split(it).size - 1
        }
        return if (cdsl >= nsdl && cdsl > 0) SourceKind.CDSL_CAS else SourceKind.NSDL_CAS
    }

    override fun detectionConfidence(text: String): Double {
        val upper = text.uppercase()
        var score = 0.0
        if ("NSDL" in upper || "NATIONAL SECURITIES DEPOSITORY" in upper) score += 0.4
        if ("CDSL" in upper || "CENTRAL DEPOSITORY" in upper) score += 0.4
        if ("DP ID" in upper || "CLIENT ID" in upper || "BO ID" in upper ||
            "BENEFICIARY" in upper || "DEMAT" in upper
        ) score += 0.3
        if ("CURRENT BALANCE" in upper || "FREE BALANCE" in upper) score += 0.2
        if ("HOLDING" in upper) score += 0.1
        return score.coerceAtMost(1.0)
    }

    private val dpPattern = Regex(
        """(?i)\bD\.?\s*P\.?\s*(?:ID|Name)?\s*[:\-]?\s*([A-Za-z0-9]{4,})""",
    )
    private val clientPattern = Regex(
        """(?i)(?:Client|BO|Beneficiary\s+Owner)\s*ID\.?\s*[:\-]?\s*([A-Za-z0-9]+)""",
    )
    private val combinedIdPattern = Regex(
        """(?i)DP\s*(?:ID)?\s*/\s*Client\s*(?:ID)?\s*[:\-]?\s*([A-Za-z0-9]{8,})""",
    )
    private val boIdPattern = Regex("""\b(1[0-9]{15}|IN[0-9]{14})\b""")
    private val pureNumber = Regex("""^\(?-?[\d,]+(?:\.\d+)?\)?-?$""")
    private val nilToken = Regex("""(?i)^(?:-{1,3}|NA|N/A|Nil)$""")
    private val pctToken = Regex("""^-?[\d,]+(?:\.\d+)?%$""")
    private val dateAnywhere = Regex("""\b($DATE_TOKEN)\b""")
    private val folioPattern = Regex(
        """(?i)\bFolio\s*(?:No\.?|Number)?\s*[:\-]?\s*([A-Za-z0-9/\-]{4,})""",
    )

    private enum class Section { UNKNOWN, SUMMARY, HOLDINGS, TRANSACTIONS }
    private enum class HCol {
        CURRENT, FREE, PLEDGE, EARMARK, LOCKIN, QUANTITY, RATE, VALUE,
        FACE, AVG_COST, TOTAL_COST, OTHER,
    }

    /** Printed holdings header -> column order, by header-word position. */
    private fun holdingsHeaderColumns(line: String): List<HCol>? {
        val upper = line.uppercase()
        if ("ISIN" !in upper) return null
        if ("BALANCE" !in upper && "QUANTITY" !in upper && "UNITS" !in upper &&
            "VALUE" !in upper
        ) return null
        val found = mutableListOf<Pair<Int, HCol>>()
        fun add(needle: String, col: HCol) {
            var from = 0
            while (true) {
                val idx = upper.indexOf(needle, from)
                if (idx < 0) break
                found += idx to col
                from = idx + needle.length
            }
        }
        add("CURRENT BALANCE", HCol.CURRENT)
        add("FREE BALANCE", HCol.FREE)
        add("PLEDGE", HCol.PLEDGE)
        add("EARMARK", HCol.EARMARK)
        add("LOCK-IN", HCol.LOCKIN); add("LOCK IN", HCol.LOCKIN)
        add("LOCKED", HCol.LOCKIN)
        add("QUANTITY", HCol.QUANTITY); add("QTY", HCol.QUANTITY)
        add("UNITS", HCol.QUANTITY)
        add("RATE", HCol.RATE); add("PRICE", HCol.RATE); add("NAV", HCol.RATE)
        add("FACE VALUE", HCol.FACE)
        add("AVG COST", HCol.AVG_COST); add("AVERAGE COST", HCol.AVG_COST)
        add("TOTAL COST", HCol.TOTAL_COST)
        // Plain BALANCE/VALUE only when not part of a longer header.
        for (m in Regex("""\bBALANCE\b""").findAll(upper)) {
            val before = upper.substring(maxOf(0, m.range.first - 10), m.range.first)
            if (!before.endsWith("CURRENT ") && !before.endsWith("FREE ")) {
                found += m.range.first to HCol.QUANTITY
            }
        }
        for (m in Regex("""\bVALUE\b""").findAll(upper)) {
            val before = upper.substring(maxOf(0, m.range.first - 11), m.range.first)
            if (!before.endsWith("FACE ") && !before.endsWith("TOTAL COST ")) {
                found += m.range.first to HCol.VALUE
            }
        }
        val cols = found.sortedBy { it.first }.map { it.second }
        return cols.takeIf { it.size >= 2 && HCol.VALUE in it }
    }

    override fun parse(rawText: String): ParseResult {
        // Normalize once while preserving tab column boundaries and page
        // break sentinels (\u0001). The faithful CDSL/NSDL parser uses
        // tabs directly (keeping multi-word names like "ICICI PRUDENTIAL
        // NIFTY 50 ETF" inside one cell); the legacy heuristic reader
        // still gets positionedCellsToLines() so blank Credit/Debit
        // columns stay explicit nil tokens.
        val normalized = normalizeCasText(rawText)
        val text = positionedCellsToLines(normalized)
        val detectedSource = detectSource(text)
        // Consolidated-layout zero-holdings fallback: the legacy
        // reader may rescue holdings the faithful transliteration
        // missed, but a consolidated demat CAS is holdings only in
        // Chavanni (_parse_demat_cas, cas_pdf.py:277) — its
        // transaction section must never leak in as transfers
        // through the fallback. Dropped rows are counted/named.
        fun consolidatedFallback(
            faithful: ParseResult,
            issuer: String,
        ): ParseResult {
            val legacy = parseLegacy(text, detectedSource)
            val dropped = legacy.transactions.size
            return legacy.copy(
                transactions = emptyList(),
                warnings = faithful.warnings +
                    "$issuer consolidated layout read no holdings; fell back to " +
                    "the generic depository reader for holdings only - " +
                    "verify every row in review" +
                    legacy.warnings +
                    if (dropped > 0) {
                        listOf(
                            "$dropped transaction-section row(s) were not " +
                                "imported: a consolidated demat CAS imports " +
                                "closing holdings only",
                        )
                    } else {
                        emptyList()
                    },
                skippedRows = legacy.skippedRows + dropped,
            ).withCanonicalDepositoryMasks()
        }
        // Real CDSL CAS layout: faithful casparser/Chavanni transliteration
        // (CdslCas.kt). Legacy heuristic parser below remains for NSDL and
        // non-consolidated variants; it is only a fallback when the
        // faithful parser reads no holdings at all.
        if (detectedSource == SourceKind.CDSL_CAS && CdslCasParser.looksLikeCdslCas(normalized)) {
            val faithful = CdslCasParser.parse(normalized)
            if (faithful.holdings.isNotEmpty()) {
                return faithful.withCanonicalDepositoryMasks()
            }
            return consolidatedFallback(faithful, "CDSL")
        }
        // NSDL consolidated CAS in the casparser layout (summary
        // roster + HOLDING STATEMENT + MUTUAL FUND UNITS HELD /
        // Mutual Fund Folios (F) / Equities (E)): holdings only,
        // converted per _parse_demat_cas with the NSDL balance-shortfall
        // rule, instead of the legacy reader importing its transaction
        // section as transfers. Legacy remains for non-consolidated NSDL
        // variants and as the zero-holdings fallback.
        if (detectedSource == SourceKind.NSDL_CAS &&
            CdslCasParser.looksLikeNsdlCas(normalized)
        ) {
            val faithful = CdslCasParser.parse(normalized, SourceKind.NSDL_CAS)
            if (faithful.holdings.isNotEmpty()) {
                return faithful.withCanonicalDepositoryMasks()
            }
            return consolidatedFallback(faithful, "NSDL")
        }
        return parseLegacy(text, detectedSource).withCanonicalDepositoryMasks()
    }

    private fun parseLegacy(text: String, detectedSource: SourceKind): ParseResult {
        val (periodStart, periodEnd) = parsePeriod(text)
        val firstPanMasked = firstHolderPanMasked(text)
        val warnings = mutableListOf<String>()
        val transactions = mutableListOf<ParsedTransaction>()
        val holdingsRaw = mutableListOf<ParsedHolding>()
        var section = Section.UNKNOWN
        var headerCols: List<HCol>? = null
        var currentPanMasked: String? = null
        var currentDp: String? = null
        var currentClient: String? = null
        var groupIsin: String? = null
        var groupName: String? = null
        var pendingName: String? = null
        var skippedRows = 0
        val pansSeen = linkedSetOf<String>()
        var sawNoHoldings = false
        // Per-BO maps (cdsl_dpc9.py:280-283 pattern): a second demat
        // account must not inherit the first account's PAN, holdings
        // header columns or transaction group.
        val panByAccount = linkedMapOf<String, String>()
        val headerByAccount = linkedMapOf<String, List<HCol>>()

        fun accountMasked(): String? = maskAccountRef(
            listOfNotNull(currentDp, currentClient).joinToString("")
                .ifEmpty { null },
        )

        fun updateIdentity(line: String) {
            val beforeAccount = listOfNotNull(currentDp, currentClient)
                .joinToString("")
            val lower = line.lowercase()
            if (!isNonHolderPanLine(lower) &&
                !("guardian" in lower && currentPanMasked != null)
            ) {
                findMaskedPan(line)?.let { currentPanMasked = it; pansSeen += it }
            }
            combinedIdPattern.find(line)?.let {
                currentDp = null; currentClient = it.groupValues[1]
            } ?: run {
                dpPattern.find(line)?.let {
                    val v = it.groupValues[1]
                    // "DP Name: Zerodha" style captures a word, not an id:
                    // ids are numeric (CDSL) or IN-prefixed (NSDL).
                    if (v.any { c -> c.isDigit() }) currentDp = v
                }
                clientPattern.find(line)?.let { currentClient = it.groupValues[1] }
            }
            if (currentClient == null) {
                boIdPattern.find(line)?.let { currentClient = it.groupValues[1] }
            }
            val afterAccount = listOfNotNull(currentDp, currentClient)
                .joinToString("")
            if (afterAccount.isNotEmpty() && afterAccount != beforeAccount) {
                // New BO account: restore its own PAN/header if seen
                // before, else start clean — never carry the previous
                // account's PAN or stale headerCols across.
                if (beforeAccount.isNotEmpty()) {
                    currentPanMasked?.let { panByAccount[beforeAccount] = it }
                    headerCols?.let { headerByAccount[beforeAccount] = it }
                }
                currentPanMasked = panByAccount[afterAccount]
                    ?: findMaskedPan(line)?.also { pansSeen += it }
                    // PAN printed just before the first DP/BO line
                    // belongs to this account, not to nobody.
                    ?: currentPanMasked.takeIf { beforeAccount.isEmpty() }
                headerCols = headerByAccount[afterAccount]
                groupIsin = null
                groupName = null
                pendingName = null
            }
            if (afterAccount.isNotEmpty()) {
                currentPanMasked?.let { panByAccount[afterAccount] = it }
            }
        }

        // Trailing numeric run, tolerating nil dashes and a % column.
        fun trailingNumbers(tokens: List<String>): Pair<List<String?>, List<String>> {
            var toks = tokens
            if (toks.isNotEmpty() && pctToken.matches(toks.last())) {
                toks = toks.dropLast(1)
            }
            val run = mutableListOf<String?>()
            for (token in toks.asReversed()) {
                when {
                    pureNumber.matches(token) -> run.add(0, token)
                    nilToken.matches(token) -> run.add(0, null)
                    else -> break
                }
            }
            // A lone nil at the front of the run is a column, keep it;
            // name tokens are everything before the run.
            return run to toks.dropLast(run.size)
        }

        fun num(token: String?): BigDecimal? = token?.let(::parseMagnitude)

        fun reconciles(qty: BigDecimal?, rate: BigDecimal?, value: BigDecimal?): Boolean {
            if (qty == null || rate == null || value == null) return false
            return qty.multiply(rate).subtract(value).abs() <=
                maxOf(BigDecimal("2.00"), value.abs().multiply(BigDecimal("0.01")))
        }

        val lines = text.lines()
        var index = 0
        while (index < lines.size) {
            val rawLine = lines[index]
            val lineNumber = index + 1
            index++
            var line = rawLine.trim()
            if (line.isEmpty() || line == "\u0001") continue
            val upper = line.uppercase()
            updateIdentity(line)

            if (Regex("""(?i)\bno\s+(?:holdings|securities|transactions)\b""")
                    .containsMatchIn(line)
            ) {
                sawNoHoldings = true
                continue
            }
            // --- section switches (identity already read above) ---
            when {
                "TRANSACTION" in upper &&
                    ("DETAIL" in upper || "STATEMENT" in upper ||
                        "HISTORY" in upper || upper.trimEnd().endsWith("TRANSACTIONS") ||
                        "FOR THE PERIOD" in upper) -> {
                    section = Section.TRANSACTIONS; groupIsin = null
                    headerCols = null // holdings header is stale here
                    if (ANY_ISIN_PATTERN.find(line) == null) continue
                }
                ("HOLDING" in upper || "MUTUAL FUND FOLIO" in upper ||
                    "YOUR INVESTMENTS" in upper) &&
                    ANY_ISIN_PATTERN.find(line) == null &&
                    !upper.startsWith("TOTAL") -> {
                    // Summary/valuation mentions must not yank us out of
                    // a transaction section mid-table.
                    if (section != Section.TRANSACTIONS ||
                        "HOLDING" in upper
                    ) section = Section.HOLDINGS
                    groupIsin = null
                    continue
                }
                ("SUMMARY" in upper || "PORTFOLIO VALUE" in upper) &&
                    ANY_ISIN_PATTERN.find(line) == null &&
                    section == Section.UNKNOWN -> {
                    section = Section.SUMMARY
                    headerCols = null
                    continue
                }
            }
            val header = holdingsHeaderColumns(line)
            if (header != null) {
                headerCols = header
                if (section != Section.TRANSACTIONS) section = Section.HOLDINGS
                continue
            }
            if (upper.contains("PARTICULARS") &&
                (upper.contains("CREDIT") || upper.contains("DEBIT"))
            ) {
                section = Section.TRANSACTIONS
                headerCols = null
                continue
            }

            val isinMatch = ANY_ISIN_PATTERN.find(line)
            val dateMatch = dateAnywhere.find(line)
            val date = dateMatch?.groupValues?.get(1)?.let { parseCasDate(it, periodEnd) }

            // --- grouped transaction header: ISIN + name, no date/numbers
            if (section == Section.TRANSACTIONS && isinMatch != null && date == null) {
                val after = line.substring(isinMatch.range.last + 1).trim()
                val (nums, _) = trailingNumbers(
                    after.split(Regex("""\s+""")).filter { it.isNotEmpty() },
                )
                if (nums.isEmpty() || "SECURITY" in upper || "SCRIP" in upper) {
                    groupIsin = isinMatch.value.uppercase()
                    groupName = cleanSchemeName(
                        after.replace(Regex("""(?i)security\s*name\s*[:\-]?"""), " ")
                            .replace(Regex("""(?i)isin\s*[:\-]?"""), " "),
                    ) ?: cleanSchemeName(
                        line.substring(0, isinMatch.range.first)
                            .replace(Regex("""(?i)security\s*name\s*[:\-]?"""), " "),
                    )
                    continue
                }
            }

            val isTransactionRow = section == Section.TRANSACTIONS ||
                (date != null && isinMatch != null && section != Section.HOLDINGS)

            if (isTransactionRow && (isinMatch != null || groupIsin != null) &&
                date != null
            ) {
                // ---- transaction row ----
                val isin = (isinMatch?.value ?: groupIsin)!!.uppercase()
                val lower = line.lowercase()
                if ("opening balance" in lower || "closing balance" in lower) {
                    continue
                }
                val afterIsin = if (isinMatch != null) {
                    line.substring(isinMatch.range.last + 1).trim()
                } else {
                    line.substring(dateMatch!!.range.last + 1).trim()
                }
                val tokens = afterIsin.split(Regex("""\s+"""))
                    .filter { it.isNotEmpty() }
                val (numbers, nameTokens) = trailingNumbers(tokens)
                // Particulars = text after the security name. When the
                // ISIN is on the row the name precedes the particulars;
                // classify on the whole non-numeric tail but never let a
                // name word (Dividend Yield fund) decide: particulars
                // verbs are matched as phrases below.
                val tail = nameTokens.joinToString(" ")
                val tailLower = tail.lowercase()
                val encumbrance = listOf(
                    "pledge", "unpledge", "earmark", "freeze", "unfreeze",
                    "lock in", "lock-in", "margin",
                ).any { it in tailLower }
                val specific = when {
                    Regex("""(?i)\bbonus\b""").containsMatchIn(tail) &&
                        !Regex("""(?i)dividend\s+yield""").containsMatchIn(tail) ->
                        TxType.CORPORATE_ACTION
                    Regex("""(?i)\b(?:split|sub[-\s]?division|consolidation)\b""")
                        .containsMatchIn(tail) -> TxType.CORPORATE_ACTION
                    Regex("""(?i)\bmerger\b|\bamalgamation\b""")
                        .containsMatchIn(tail) ->
                        if (" out" in tailLower) TxType.TRANSFER_OUT
                        else TxType.TRANSFER_IN
                    Regex("""(?i)\binterest\b""").containsMatchIn(tail) &&
                        "interest bearing" !in tailLower &&
                        "interest-bearing" !in tailLower -> TxType.INTEREST
                    Regex("""(?i)\bdividend\b""").containsMatchIn(tail) &&
                        "dividend yield" !in tailLower -> TxType.DIVIDEND
                    Regex("""(?i)\btransmission\b|\bgift\b""")
                        .containsMatchIn(tail) ->
                        if (Regex("""(?i)\bto\b""").containsMatchIn(tail) &&
                            "gift in" !in tailLower
                        ) TxType.TRANSFER_OUT else TxType.TRANSFER_IN
                    else -> null
                }
                // Pay-in/pay-out are from the clearing corporation's
                // side: pay-in delivers securities OUT of the BO
                // account (debit), pay-out receives them IN (credit).
                // The old mapping had both inverted, and its
                // credit-first order let a stray "by" win over pay-in.
                val direction = when {
                    Regex("""(?i)pay[-\s]?out""").containsMatchIn(tail) ->
                        TxType.TRANSFER_IN
                    Regex("""(?i)pay[-\s]?in""").containsMatchIn(tail) ->
                        TxType.TRANSFER_OUT
                    Regex("""(?i)\bcredit\b|\bCR\b|on[-\s]?market\s+purchase|purchase|bought|\bby\b""")
                        .containsMatchIn(tail) -> TxType.TRANSFER_IN
                    Regex("""(?i)\bdebit\b|\bDR\b|on[-\s]?market\s+sale|\bsale\b|\bsold\b|\bto\b""")
                        .containsMatchIn(tail) -> TxType.TRANSFER_OUT
                    else -> null
                }
                var type = when {
                    encumbrance -> null
                    specific != null -> specific
                    else -> direction
                }
                // Credit | Debit | Balance: blanks collapse in extracted
                // text, so 2 numbers = movement + balance, 3 = both
                // columns printed (one may be zero/nil) + balance.
                val vals = numbers.map { num(it) }
                var quantity: BigDecimal? = null
                var balance: BigDecimal? = null
                val rowWarnings = mutableListOf<String>()
                when {
                    vals.size >= 3 -> {
                        val credit = vals[vals.size - 3]
                        val debit = vals[vals.size - 2]
                        balance = vals.last()
                        quantity = when {
                            (credit?.signum() ?: 0) > 0 &&
                                (debit?.signum() ?: 0) > 0 -> {
                                rowWarnings += "Both credit and debit columns " +
                                    "are populated; verify in review"
                                credit
                            }
                            (credit?.signum() ?: 0) > 0 -> credit
                            (debit?.signum() ?: 0) > 0 -> debit
                            else -> credit ?: debit
                        }
                    }
                    vals.size == 2 -> {
                        quantity = vals[0]; balance = vals[1]
                    }
                    vals.size == 1 -> quantity = vals[0]
                }
                // Printed Credit/Debit column beats particulars
                // wording: exactly one populated column is the
                // direction the depository itself recorded.
                if (!encumbrance && specific == null && vals.size >= 3) {
                    val credit = vals[vals.size - 3]
                    val debit = vals[vals.size - 2]
                    val columnDirection = when {
                        (credit?.signum() ?: 0) > 0 &&
                            (debit?.signum() ?: 0) <= 0 -> TxType.TRANSFER_IN
                        (debit?.signum() ?: 0) > 0 &&
                            (credit?.signum() ?: 0) <= 0 -> TxType.TRANSFER_OUT
                        else -> null
                    }
                    if (columnDirection != null) type = columnDirection
                }
                // Legacy fixture shape "Debit 5 1650.00" (qty, price) has
                // no balance column; only treat second number as price
                // when a literal Credit/Debit word is present AND the
                // statement has no Particulars header evidence. Real
                // CDSL rows carry particulars, so balance wins there.
                val legacyPriceShape = vals.size == 2 &&
                    Regex("""(?i)\b(credit|debit)\b""").containsMatchIn(tail) &&
                    !Regex("""(?i)by|to|transfer|market|pay""")
                        .containsMatchIn(tailLower.replace("credit", "").replace("debit", ""))
                val cashRow = type in setOf(TxType.DIVIDEND, TxType.INTEREST)
                if (cashRow) {
                    quantity = null
                    balance = null
                }
                val price = if (legacyPriceShape && !cashRow) vals[1] else null
                if (legacyPriceShape) balance = null
                if (encumbrance) {
                    rowWarnings += "Pledge/earmark/freeze row: ownership " +
                        "does not change; classify manually or exclude"
                }
                val name = if (isinMatch != null) {
                    cleanSchemeName(
                        nameTokens.joinToString(" ")
                            .replace(
                                Regex(
                                    """(?i)\b(?:credit|debit|by|to|on[-\s]?market|off[-\s]?market|purchase|sale|transfer|pay[-\s]?(?:in|out))\b.*$""",
                                ),
                                " ",
                            ),
                    ) ?: groupName
                } else {
                    groupName
                }
                transactions += finishRow(
                    ParsedTransaction(
                        source = detectedSource,
                        sourceRow = lineNumber,
                        instrument = InstrumentRef(isin = isin, name = name),
                        type = type,
                        rawType = maskFoliosInText(maskPansInText(tail))
                            .take(120).ifEmpty { null },
                        tradeDate = date,
                        quantity = quantity,
                        price = price,
                        amount = when {
                            cashRow -> vals.lastOrNull()
                            price != null && quantity != null ->
                                quantity.multiply(price)
                            else -> null
                        },
                        currency = "INR",
                        accountMasked = accountMasked(),
                        panMasked = currentPanMasked,
                        confidence = if (type != null && quantity != null) 0.85 else 0.6,
                        warnings = rowWarnings,
                        rawFields = sanitizeCasRawFields(
                            buildMap {
                                put("line", line)
                                balance?.let { put("balance", it.toPlainString()) }
                            },
                        ),
                    ),
                )
                continue
            }

            if (isinMatch == null) {
                // Dated row in a transaction section with no group ISIN:
                // count it, never silently drop.
                if (section == Section.TRANSACTIONS && date != null &&
                    Regex("""(?i)by|to|credit|debit|transfer|purchase|sale|bonus|pledge|pay""")
                        .containsMatchIn(line)
                ) {
                    skippedRows++
                    warnings += "Line $lineNumber: transaction row without " +
                            "an ISIN not imported"
                } else if (section == Section.HOLDINGS) {
                    // Possible wrapped security name for the next ISIN row.
                    val words = line.split(Regex("""\s+"""))
                        .count { t -> t.any { it.isLetter() } }
                    val (nums, _) = trailingNumbers(
                        line.split(Regex("""\s+""")).filter { it.isNotEmpty() },
                    )
                    if (nums.size >= 2 && words >= 2 &&
                        !upper.startsWith("TOTAL")
                    ) {
                        skippedRows++
                        warnings += "Line $lineNumber: holdings row without " +
                            "an ISIN not imported"
                    } else if (words >= 2 && nums.size < 2 &&
                        !upper.startsWith("TOTAL") &&
                        "PAGE" !in upper
                    ) {
                        pendingName = cleanSchemeName(line) ?: pendingName
                    }
                }
                continue
            }

            // ---- holdings row ----
            // Wrapped row: ISIN line with no numbers, numbers next line.
            var rowLine = line
            var afterIsin = line.substring(isinMatch.range.last + 1).trim()
            var tokens = afterIsin.split(Regex("""\s+""")).filter { it.isNotEmpty() }
            var (numbers, nameTokens) = trailingNumbers(tokens)
            if (numbers.isEmpty() && index < lines.size) {
                val next = lines[index].trim()
                val nextTokens = next.split(Regex("""\s+"""))
                    .filter { it.isNotEmpty() }
                val (nextNums, nextName) = trailingNumbers(nextTokens)
                if (nextNums.isNotEmpty() &&
                    ANY_ISIN_PATTERN.find(next) == null &&
                    dateAnywhere.find(next) == null
                ) {
                    index++
                    rowLine = "$line $next"
                    numbers = nextNums
                    nameTokens = nameTokens + nextName
                }
            }
            val isin = isinMatch.value.uppercase()
            val beforeIsin = line.substring(0, isinMatch.range.first).trim()
            val folio = folioPattern.find(rowLine)?.groupValues?.get(1)
                ?.takeIf { it.any { c -> c.isDigit() } }
            val vals = numbers.map { num(it) }
            var quantity: BigDecimal? = null
            var rate: BigDecimal? = null
            var value: BigDecimal? = null
            var avgCost: BigDecimal? = null
            val rowWarnings = mutableListOf<String>()
            val cols = headerCols
            if (cols != null && vals.size == cols.size) {
                val byCol = mutableMapOf<HCol, BigDecimal?>()
                for ((col, v) in cols.zip(vals)) {
                    if (col !in byCol) byCol[col] = v
                }
                quantity = byCol[HCol.CURRENT] ?: byCol[HCol.QUANTITY]
                    ?: byCol[HCol.FREE]
                rate = byCol[HCol.RATE]
                value = byCol[HCol.VALUE]
                avgCost = byCol[HCol.AVG_COST]
                    ?: byCol[HCol.TOTAL_COST]?.let { total ->
                        quantity?.takeIf { it.signum() > 0 }?.let {
                            total.divide(it, 6, java.math.RoundingMode.HALF_UP)
                        }
                    }
            } else if (vals.size >= 3) {
                value = vals.last()
                rate = vals[vals.size - 2]
                // Quantity is the earliest column that reconciles
                // (Current Balance), not blindly the first three.
                quantity = vals.dropLast(2).firstOrNull { reconciles(it, rate, value) }
                    ?: vals.first()
                if (vals.size > 3) {
                    rowWarnings += "Holdings row has ${vals.size} numeric " +
                        "columns (free/pledged/locked balances?); quantity/" +
                        "rate/value mapped by reconciliation - verify in review"
                }
                if (!reconciles(quantity, rate, value)) {
                    rowWarnings += "Holdings value does not match quantity x " +
                        "rate; columns may include free/pledged balances - " +
                        "verify in review"
                }
            } else if (vals.size == 2) {
                quantity = vals[0]; value = vals[1]
                if (quantity != null && quantity.signum() > 0 && value != null) {
                    rate = value.divide(
                        quantity, 6, java.math.RoundingMode.HALF_UP,
                    )
                    rowWarnings += "Rate derived from value / quantity; " +
                        "statement printed no rate column"
                }
            } else if (vals.size == 1) {
                quantity = vals[0]
            }
            // Folio token sitting in the name area (MF section).
            // Maturity year swept into the numeric run (G-Sec/SGB
            // names) belongs back in the name.
            val yearTokens = numbers.filterNotNull().filter {
                Regex("""^(?:19|20)\d\d$""").matches(it)
            }
            var nameArea = (listOf(beforeIsin) + nameTokens + yearTokens)
                .joinToString(" ")
            var folioMasked = folio?.let(::maskAccountRef)
            if (folioMasked == null) {
                val folioToken = (beforeIsin.split(Regex("""\s+""")) + nameTokens)
                    .firstOrNull {
                    it.length >= 5 && it.any { c -> c.isDigit() } &&
                        it.all { c -> c.isDigit() || c == '/' || c == '-' }
                }
                if (folioToken != null && isin.startsWith("INF")) {
                    folioMasked = maskAccountRef(folioToken)
                    nameArea = nameArea.replace(folioToken, " ")
                }
            }
            val name = cleanSchemeName(
                nameArea.replace(Regex("""(?i)folio\s*(?:no\.?)?\s*[:\-]?\s*\S+"""), " ")
                    .replace(Regex("""^\s*\d{1,3}[.)]\s*"""), " "),
            ) ?: pendingName
            pendingName = null
            if (quantity == null && value == null) {
                skippedRows++
                warnings += "Line $lineNumber: ISIN row with no quantity/" +
                            "value not imported"
                continue
            }
            if (!isinCheckDigitValid(isin)) {
                rowWarnings += "ISIN $isin fails its check digit; it may " +
                    "have been misread - verify in review"
            }
            if (value == null) {
                rowWarnings += "Holdings row has no recognisable value column"
            }
            holdingsRaw += ParsedHolding(
                source = detectedSource,
                sourceRow = lineNumber,
                instrument = InstrumentRef(
                    isin = isin, name = name, folioMasked = folioMasked,
                ),
                quantity = quantity,
                averageCost = avgCost,
                price = rate,
                currentValue = value,
                asOfDate = periodEnd,
                accountMasked = accountMasked(),
                panMasked = currentPanMasked,
                confidence = when {
                    !isinCheckDigitValid(isin) -> 0.6
                    quantity != null && value != null &&
                        reconciles(quantity, rate, value) -> 0.9
                    quantity != null && value != null -> 0.75
                    else -> 0.6
                },
                warnings = rowWarnings,
                rawFields = sanitizeCasRawFields(
                    mapOf(
                        "line" to rowLine,
                        // Summary print vs detailed holdings table:
                        // dedup below keeps the detailed row.
                        "section" to if (section == Section.HOLDINGS) {
                            "detailed"
                        } else {
                            "summary"
                        },
                    ),
                ),
            )
        }

        // Merge split rows for one ISIN/account/folio (Chavanni merges
        // casparser rows the same way); identical repeats (summary +
        // detailed print of the same position) keep one copy.
        val holdings = mutableListOf<ParsedHolding>()
        val holdingPos = mutableMapOf<String, Int>()
        for (holding in holdingsRaw) {
            val key = listOf(
                holding.accountMasked, holding.instrument.isin,
                holding.instrument.folioMasked,
            ).joinToString("|") { it.orEmpty() }
            val pos = holdingPos[key]
            if (pos == null) {
                holdingPos[key] = holdings.size
                holdings += holding
                continue
            }
            val prev = holdings[pos]
            val prevDetailed = prev.rawFields["section"] == "detailed"
            val thisDetailed = holding.rawFields["section"] == "detailed"
            if (prevDetailed != thisDetailed) {
                // Same position printed in the summary and again in
                // the detailed table: keep detailed, never sum
                // (double-count) even when summary value is rounded
                // differently so qty/value do not match exactly.
                warnings += "Summary holdings row for " +
                    "${holding.instrument.isin} superseded by the " +
                    "detailed holdings row (kept once)"
                if (thisDetailed) holdings[pos] = holding
                continue
            }
            val sameQty = prev.quantity != null && holding.quantity != null &&
                prev.quantity.compareTo(holding.quantity) == 0
            val sameVal = prev.currentValue != null && holding.currentValue != null &&
                prev.currentValue.compareTo(holding.currentValue) == 0
            if (sameQty && sameVal) {
                warnings += "Duplicate holdings row for " +
                    "${holding.instrument.isin} kept once (summary + detailed print)"
                continue
            }
            val qty = (prev.quantity ?: BigDecimal.ZERO) +
                (holding.quantity ?: BigDecimal.ZERO)
            val valSum = (prev.currentValue ?: BigDecimal.ZERO) +
                (holding.currentValue ?: BigDecimal.ZERO)
            holdings[pos] = prev.copy(
                quantity = qty,
                currentValue = valSum,
                price = if (qty.signum() > 0 && valSum.signum() > 0) {
                    valSum.divide(qty, 6, java.math.RoundingMode.HALF_UP)
                } else {
                    prev.price
                },
                warnings = prev.warnings +
                    "Split holdings rows for ${holding.instrument.isin} combined",
            )
        }

        if (pansSeen.size > 1) {
            warnings += "Statement contains ${pansSeen.size} PANs " +
                "(${pansSeen.joinToString()}); rows are attributed to the " +
                "nearest preceding PAN - verify holder attribution in review"
        }
        if (transactions.isEmpty() && holdings.isEmpty()) {
            warnings += if (sawNoHoldings) {
                "This depository CAS reports no holdings/transactions for " +
                    "the period; nothing to import"
            } else {
                "No ISIN holdings/transaction rows recognised in depository " +
                    "CAS text (stage: parse)"
            }
        } else if (transactions.isEmpty()) {
            warnings += "Depository CAS holdings snapshot: closing balances " +
                "import as opening lots with unknown cost/date; no trade " +
                "history is printed in this statement"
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
