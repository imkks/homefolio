package com.homefolio.app.data.importing

import android.content.Context
import com.homefolio.ingest.CasPositionedAtom
import com.homefolio.ingest.ExtractedText
import com.homefolio.ingest.PdfExtractionException
import com.homefolio.ingest.PdfTextExtractor
import com.homefolio.ingest.WrongPdfPasswordException
import com.homefolio.ingest.isPasswordProtectedPdf
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper

/**
 * Password spellings worth trying before declaring a password wrong.
 *
 * Registrar CAS passwords are the holder's PAN in capital letters, but
 * people type/paste it lower-case or with stray spaces, and the PDF
 * then rejects a password that is "right" in every human sense. The
 * exact spelling is always tried first, so a genuinely case-sensitive
 * password is unaffected; variants only run after it fails.
 */
internal object PdfPasswordVariants {
    fun of(password: CharArray?): List<String?> {
        if (password == null) return listOf(null)
        val exact = String(password)
        val trimmed = exact.trim()
        return listOf(
            exact,
            trimmed,
            trimmed.uppercase(),
            trimmed.replace(Regex("\\s+"), "").uppercase(),
            // PAN typed with hyphens, or a date-of-birth password
            // typed with separators (01/01/1990 for 01011990).
            trimmed.replace(Regex("[^A-Za-z0-9]"), "").uppercase(),
        ).distinct()
    }
}

internal enum class PdfLoadFailure {
    /** Prompt (again) for the password. */
    WRONG_PASSWORD,

    /** Encryption scheme this PdfBox cannot open at all. */
    UNSUPPORTED_ENCRYPTION,

    /** Damaged / truncated / not really a PDF. */
    CORRUPT_OR_NOT_PDF,
}

/**
 * Classify a [PDDocument.load] failure. Pure (name + message only) so
 * it is unit-testable: PdfBox-Android classes cannot load on the JVM
 * unit-test classpath (they call android.util.Log from static init).
 *
 * The old code mapped every non-[InvalidPasswordException] failure to
 * "damaged or not a statement PDF", which dead-ended encrypted files
 * whose failure PdfBox reports differently (wrapped decrypt errors,
 * unsupported handlers) with no password prompt and no way forward.
 */
internal fun classifyPdfLoadFailure(
    errorClassName: String,
    errorMessage: String?,
    looksEncrypted: Boolean,
    passwordSupplied: Boolean,
): PdfLoadFailure = classifyPdfLoadFailures(
    listOf(errorClassName to errorMessage),
    looksEncrypted,
    passwordSupplied,
)

/**
 * Cause-chain overload: PdfBox often wraps the real decrypt failure
 * (an IOException around a BadPadding / InvalidPassword cause), so
 * classifying only the outer exception dead-ended the variant loop
 * before the uppercase-PAN spelling was ever tried.
 */
internal fun classifyPdfLoadFailure(
    error: Throwable,
    looksEncrypted: Boolean,
    passwordSupplied: Boolean,
): PdfLoadFailure {
    val chain = mutableListOf<Pair<String, String?>>()
    var current: Throwable? = error
    var depth = 0
    while (current != null && depth < 8) {
        chain += current.javaClass.name to current.message
        val cause = current.cause
        if (cause === current) break
        current = cause
        depth++
    }
    return classifyPdfLoadFailures(chain, looksEncrypted, passwordSupplied)
}

private fun classifyPdfLoadFailures(
    chain: List<Pair<String, String?>>,
    looksEncrypted: Boolean,
    passwordSupplied: Boolean,
): PdfLoadFailure {
    val names = chain.map { it.first }
    val messages = chain.map { it.second.orEmpty().lowercase() }
    fun anyMessage(vararg needles: String): Boolean =
        messages.any { message -> needles.any { it in message } }
    if (names.any { it.endsWith("InvalidPasswordException") } ||
        anyMessage(
            "password is incorrect",
            "incorrect password",
            "invalid password",
            "wrong password",
        )
    ) {
        return PdfLoadFailure.WRONG_PASSWORD
    }
    if (looksEncrypted && anyMessage(
            "security handler",
            "public key",
            "public-key",
            "crypt filter",
            "not supported",
            "unsupported",
            "aes-256",
            "aes256",
            "revision 5",
            "revision 6",
            "r=5",
            "r=6",
            "algorithm",
        )
    ) {
        return PdfLoadFailure.UNSUPPORTED_ENCRYPTION
    }
    // Wrapped decrypt failures: the password spelling may still be
    // the problem, so these must continue the variant loop rather
    // than surface as a damaged file.
    if (names.any {
            it.endsWith("BadPaddingException") ||
                it.endsWith("IllegalBlockSizeException")
        } ||
        anyMessage(
            "cannot decrypt",
            "decryption failed",
            "decrypt failed",
            "failed to decrypt",
            "bad padding",
            "illegal block size",
            "mac verification",
            "password required",
            "no password",
        )
    ) {
        return PdfLoadFailure.WRONG_PASSWORD
    }
    // Encrypted file, no password tried yet, load failed some other
    // way: prompting is the only move that can succeed, and a wrong
    // entry then surfaces the corrupt-file message on the next pass.
    if (looksEncrypted && !passwordSupplied) {
        return PdfLoadFailure.WRONG_PASSWORD
    }
    return PdfLoadFailure.CORRUPT_OR_NOT_PDF
}

/** Null, empty and whitespace-only passwords all mean "not supplied". */
internal fun isBlankPdfPassword(password: CharArray?): Boolean =
    password == null || password.all { it.isWhitespace() }

/**
 * PdfBox-Android implementation of the ingest [PdfTextExtractor] seam.
 * Runs on the caller's (IO) thread, extracts page by page, and never
 * retains or logs the password. A wrong/missing password surfaces as
 * [WrongPdfPasswordException] so the UI can re-prompt; every other
 * failure names its stage in plain language. Nothing is written
 * anywhere on failure.
 *
 * Also implements [AlternatePdfTextExtractor]: positioned-cell
 * extraction is the primary seam for depository AND mutual-fund
 * CAS (the casparser/MFCentral positioned-atom path Chavanni
 * uses, cas_pdf.py:792-852, mfcentral_cas.py:338-460), sorted text
 * for other statements; when the primary parses to a suspiciously
 * low yield the parser retries the other layouts — never the
 * layout that was already primary — before giving up.
 */
internal enum class PdfExtractionMode { SORTED, LAYOUT, CONTENT_ORDER, POSITIONED }

/**
 * Alternate layouts in retry order for a primary that was (or was
 * not) positioned extraction. The primary layout is never retried:
 * it already produced the low yield that triggered the retry.
 */
/**
 * Positioned extraction is primary for every CAS Chavanni reads
 * through positioned atoms: CDSL/NSDL depository CAS and
 * CAMS/KFintech/MFCentral MF CAS. [headUpper] is the first ~60
 * lines of the sorted pass, uppercased. A statement that merely
 * mentions a registrar in a footer still gets positioned text —
 * harmless, because sorted/layout/content-order remain the
 * alternate retries when the positioned yield is low.
 */
internal fun positionedPrimaryForHead(headUpper: String): Boolean {
    val depository = ("CDSL" in headUpper || "NSDL" in headUpper ||
        "CENTRAL DEPOSITORY" in headUpper ||
        "NATIONAL SECURITIES DEPOSITORY" in headUpper) &&
        ("DP ID" in headUpper || "BO ID" in headUpper ||
            "CLIENT ID" in headUpper || "BENEFICIARY" in headUpper ||
            "DEMAT" in headUpper)
    val mutualFund = "MFCENTRAL" in headUpper ||
        "MF CENTRAL" in headUpper || "CAMSCASWS" in headUpper ||
        "KFINCASWS" in headUpper ||
        (("CAMS" in headUpper || "KFINTECH" in headUpper ||
            "KFIN TECHNOLOGIES" in headUpper) &&
            ("CONSOLIDATED ACCOUNT" in headUpper ||
                "FOLIO" in headUpper)) ||
        (("CONSOLIDATED ACCOUNT STATEMENT" in headUpper ||
            "CONSOLIDATED ACCOUNT SUMMARY" in headUpper) &&
            ("FOLIO" in headUpper ||
                "OPENING UNIT BALANCE" in headUpper ||
                "CLOSING UNIT BALANCE" in headUpper))
    return depository || mutualFund
}

internal fun pdfAlternateModes(primaryWasPositioned: Boolean): List<PdfExtractionMode> =
    if (primaryWasPositioned) {
        listOf(
            PdfExtractionMode.SORTED,
            PdfExtractionMode.LAYOUT,
            PdfExtractionMode.CONTENT_ORDER,
        )
    } else {
        listOf(
            PdfExtractionMode.POSITIONED,
            PdfExtractionMode.LAYOUT,
            PdfExtractionMode.CONTENT_ORDER,
        )
    }


/**
 * Issuer evidence tokens preserved from the sorted pass:
 * positioned extraction drops vertical watermarks
 * (CAMSCASWS/KFINCASWS), so source detection on positioned
 * text alone loses the decisive marker. Marker tokens only.
 */
internal fun casSourceEvidence(text: String): String {
    val upper = text.uppercase()
    val markers = listOf(
        "CAMSCASWS", "KFINCASWS", "NSDLCASWS", "CDSLCASWS",
        "MFCENTRALDETAILCAS", "MFCENTRALCASSUMMARY",
        "CENTRAL DEPOSITORY SERVICES",
        "NATIONAL SECURITIES DEPOSITORY",
        "NSDL CONSOLIDATED ACCOUNT STATEMENT",
    )
    return markers.filter { it in upper }.joinToString("\n")
}

class PdfBoxTextExtractor(context: Context) : AlternatePdfTextExtractor {

    private val appContext = context.applicationContext

    @Volatile
    private var resourcesReady = false

    @Volatile
    private var lastPrimaryWasPositioned = false

    @Volatile
    private var lastSourceEvidence: String = ""

    init {
        ensureResources()
    }

    /**
     * PDFBoxResourceLoader.init must not take the whole state holder
     * down if it fails once (it runs in a property initializer there);
     * retry lazily on each extraction and fail that import instead.
     */
    private fun ensureResources(): Boolean {
        if (resourcesReady) return true
        synchronized(this) {
            if (!resourcesReady) {
                resourcesReady = runCatching {
                    PDFBoxResourceLoader.init(appContext)
                }.isSuccess
            }
        }
        return resourcesReady
    }

    override fun extract(pdfBytes: ByteArray, password: CharArray?): ExtractedText {
        val sorted = extract(pdfBytes, password, Mode.SORTED)
        // Positioned extraction is PRIMARY for depository and MF
        // CAS (Chavanni/casparser consumes positioned atoms, not
        // flat text): when the sorted pass identifies a CAS,
        // re-extract with column cells and return that as the
        // primary text. Other statements keep sorted text;
        // positioned remains alternate attempt 1 for them.
        val head = sorted.fullText.lines().take(60)
            .joinToString("\n").uppercase()
        lastPrimaryWasPositioned = false
        lastSourceEvidence = casSourceEvidence(sorted.fullText)
        if (!positionedPrimaryForHead(head)) {
            return sorted.copy(sourceEvidence = lastSourceEvidence)
        }
        val positioned = runCatching {
            extract(pdfBytes, password, Mode.POSITIONED)
        }.getOrNull()
        lastPrimaryWasPositioned =
            positioned != null && positioned.fullText.isNotBlank()
        return if (positioned != null && positioned.fullText.isNotBlank()) {
            positioned.copy(
                warnings = sorted.warnings + positioned.warnings,
                sourceEvidence = lastSourceEvidence,
            )
        } else {
            sorted.copy(sourceEvidence = lastSourceEvidence)
        }
    }

    override fun extractAlternate(
        pdfBytes: ByteArray,
        password: CharArray?,
        attempt: Int,
    ): ExtractedText? {
        val mode = pdfAlternateModes(lastPrimaryWasPositioned)
            .getOrNull(attempt - 1) ?: return null
        return extract(pdfBytes, password, Mode.valueOf(mode.name))
            .copy(sourceEvidence = lastSourceEvidence)
    }

    private enum class Mode { SORTED, LAYOUT, CONTENT_ORDER, POSITIONED }

    private fun extract(
        pdfBytes: ByteArray,
        password: CharArray?,
        mode: Mode,
    ): ExtractedText {
        if (!ensureResources()) {
            throw PdfExtractionException(
                "The PDF reader could not start on this phone (stage: extract). " +
                    "Restart the app and pick the statement again; nothing was added.",
            )
        }
        val document = openDocument(pdfBytes, password)
        document.use { doc ->
            // CDSL/NSDL e-CAS PDFs open with the holder's password but
            // carry a permission bit blocking text extraction. The
            // user supplied the password for their own statement, so
            // remove security in memory (casparser/pypdfium, which
            // Chavanni uses, ignores that bit). Without this the
            // correct password was reported as wrong/blocked.
            if (doc.isEncrypted && !isBlankPdfPassword(password)) {
                runCatching { doc.setAllSecurityToBeRemoved(true) }
            }
            val permission = runCatching { doc.currentAccessPermission }.getOrNull()
            if (doc.isEncrypted && permission != null && !permission.canExtractContent()) {
                // Opened with an empty user password but extraction is
                // permission-locked: only the owner password (for a
                // CAS, usually the PAN, sometimes date of birth)
                // unlocks the text. A blank password is no password:
                // re-prompt instead of dead-ending.
                if (isBlankPdfPassword(password)) {
                    throw WrongPdfPasswordException()
                }
                // Password opened the document: attempt extraction
                // anyway (casparser/Chavanni ignores the permission
                // bit). Gating here rejected the correct CDSL
                // password. Blank output is handled below.
            }
            val positioned = if (mode == Mode.POSITIONED) {
                PositionedTextStripper()
            } else {
                null
            }
            val stripper = (positioned ?: PDFTextStripper()).apply {
                lineSeparator = "\n"
                wordSeparator = " "
                when (mode) {
                    Mode.SORTED -> sortByPosition = true
                    Mode.LAYOUT -> {
                        // Preserve column gaps as tabs/spaces and insert
                        // word breaks at smaller gaps, so tight CAS
                        // tables stop merging amount/units/NAV tokens.
                        sortByPosition = true
                        addMoreFormatting = true
                        spacingTolerance = 0.25f
                    }
                    Mode.CONTENT_ORDER -> sortByPosition = false
                    Mode.POSITIONED -> sortByPosition = true
                }
            }
            val totalPages = doc.numberOfPages
            val pageLimit = minOf(totalPages, MAX_PAGES)
            var failedPages = 0
            var firstFailure: String? = null
            var totalChars = 0
            var truncatedForSize = false
            val pages = ArrayList<String>(pageLimit)
            val positionedPages =
                ArrayList<List<CasPositionedAtom>>(pageLimit)
            for (page in 1..pageLimit) {
                if (totalChars > MAX_EXTRACTED_CHARS) {
                    truncatedForSize = true
                    break
                }
                stripper.startPage = page
                stripper.endPage = page
                val text = try {
                    positioned?.resetCells()
                    val raw = stripper.getText(doc)
                    positioned?.renderLines() ?: raw
                } catch (e: Exception) {
                    // One bad page must not lose the whole statement,
                    // but never swallow an Error (OOM) page after page.
                    failedPages++
                    if (firstFailure == null) firstFailure = e.javaClass.simpleName
                    ""
                }
                totalChars += text.length
                pages += text
                // Word-box atoms for the casparser CAMS/KFintech
                // port (geometry seam; empty in flat modes).
                positionedPages += positioned?.atomsSnapshot(page)
                    ?: emptyList()
            }
            val blankPages = pages.count { it.isBlank() }
            val allBlank = pages.all { it.isBlank() }
            if (allBlank && doc.isEncrypted && isBlankPdfPassword(password)) {
                // Encrypted, opened without a password, yet no text:
                // extraction is almost certainly restricted. Prompt
                // once; a scanned file then reports as scanned after
                // the password is entered.
                throw WrongPdfPasswordException()
            }
            // Most actionable warning first: the UI shows warnings[0]
            // when nothing was recognised.
            val warnings = mutableListOf<String>()
            if (allBlank) {
                warnings += "No text could be read from this PDF (stage: extract). " +
                    "Scanned or photographed statements are not supported; " +
                    "download the original CAS PDF from the registrar or " +
                    "forward the email attachment as-is instead."
            } else if (blankPages * 2 >= pages.size && totalChars < MIN_USEFUL_CHARS) {
                warnings += "Most pages of this PDF contain no readable text " +
                    "(stage: extract) — it looks like a scanned/image " +
                    "statement. Download the original CAS PDF from the " +
                    "registrar instead."
            }
            if (failedPages > 0) {
                warnings += "Text could not be read from $failedPages page(s) of " +
                    "this PDF (${firstFailure ?: "read error"}); transactions " +
                    "on those pages are missing from this import."
            }
            if (totalPages > MAX_PAGES) {
                warnings += "This PDF has $totalPages pages; only the first " +
                    "$MAX_PAGES pages were read."
            }
            if (truncatedForSize) {
                warnings += "This PDF contains an unusual amount of text; " +
                    "reading stopped after ${pages.size} page(s) to keep " +
                    "the import responsive. Later pages are missing."
            }
            return ExtractedText(
                pages = pages,
                warnings = warnings,
                positionedPages = positionedPages,
            )
        }
    }

    private fun openDocument(pdfBytes: ByteArray, password: CharArray?): PDDocument {
        val looksEncrypted = isPasswordProtectedPdf(pdfBytes) ||
            looksEncryptedPdf(pdfBytes)
        val variants = PdfPasswordVariants.of(password)
        var lastWrongPassword = false
        var corruptFailure: Exception? = null
        for ((index, candidate) in variants.withIndex()) {
            try {
                val document = if (candidate == null) {
                    PDDocument.load(pdfBytes)
                } else {
                    PDDocument.load(pdfBytes, candidate)
                }
                return document
            } catch (e: InvalidPasswordException) {
                lastWrongPassword = true
                continue
            } catch (e: Exception) {
                when (
                    classifyPdfLoadFailure(
                        e,
                        looksEncrypted,
                        passwordSupplied = !isBlankPdfPassword(password),
                    )
                ) {
                    // Wrapped decrypt error for this spelling: the
                    // next variant (trimmed / uppercase PAN / bare
                    // date of birth) may still open it.
                    PdfLoadFailure.WRONG_PASSWORD -> {
                        lastWrongPassword = true
                        continue
                    }
                    PdfLoadFailure.UNSUPPORTED_ENCRYPTION ->
                        throw PdfExtractionException(
                            "This PDF uses an encryption type Homefolio cannot open " +
                                "(stage: decrypt). Remove its password in a PDF " +
                                "reader, or download the statement again from the " +
                                "registrar, then import that copy. Nothing was added.",
                        )
                    PdfLoadFailure.CORRUPT_OR_NOT_PDF -> {
                        // A generic load failure on an encrypted file
                        // can still be this spelling failing to
                        // decrypt; try the remaining variants and
                        // only then report the file as damaged.
                        if (corruptFailure == null) corruptFailure = e
                        if (looksEncrypted && index < variants.lastIndex) {
                            continue
                        }
                        throw corruptPdfException(pdfBytes, looksEncrypted, e)
                    }
                }
            }
        }
        // Every spelling failed. A corrupt-file failure seen along
        // the way is the more honest diagnostic (the correct
        // spelling may have been among the variants and still could
        // not open a damaged file); otherwise it is simply the
        // wrong password and the UI should re-prompt.
        // Wrong-password diagnostic wins on an encrypted file: the
        // user can act on it (re-type PAN/DOB); "corrupt" dead-ends.
        if (!lastWrongPassword) {
            corruptFailure?.let {
                throw corruptPdfException(pdfBytes, looksEncrypted, it)
            }
        }
        check(lastWrongPassword)
        throw WrongPdfPasswordException()
    }

    private fun corruptPdfException(
        pdfBytes: ByteArray,
        looksEncrypted: Boolean,
        cause: Exception,
    ): PdfExtractionException = PdfExtractionException(
        "This PDF could not be opened (stage: open, " +
            "${pdfBytes.size / 1024} KB file). It may be a " +
            "truncated or incomplete download" +
            if (looksEncrypted) {
                ", or the password may be wrong — for a CAS " +
                    "it is usually your PAN in capital letters, " +
                    "and some registrars use date of birth instead"
            } else {
                ""
            } +
            ". Re-download the original email attachment " +
            "and pick that file. Nothing was added.",
    ).apply { initCause(cause) }

    private companion object {
        const val MAX_PAGES = 500
        const val MAX_EXTRACTED_CHARS = 8_000_000
        const val MIN_USEFUL_CHARS = 400
    }
}


/**
 * Pure, JVM-testable positioned text atom (matches casparser
 * `pageobj.py` / `extract.py` geometry without requiring PdfBox-Android).
 */
internal data class PositionedTextAtom(
    val y: Float,
    val x: Float,
    val endX: Float,
    val text: String,
    val fontName: String = "",
    val isVertical: Boolean = false,
    val height: Float = 8f,
)

internal object PositionedLineBuilder {
    // casparser extract.py:88: Mangal is the Devanagari overlay font
    // NSDL/CDSL CAS PDFs draw on top of English text.
    private val NON_LATIN_FONT_KEYWORDS = listOf("Mangal", "Nirmala", "KohinoorDevanagari", "Devanagari")

    // casparser pageobj.py:52: sub-pixel baseline jitter tolerance.
    const val Y_LINE_TOL = 2.0f

    // casparser extract.py:131: gap > 1.5pt separates words.
    const val WORD_GAP_PT = 1.5f

    // casparser pageobj.py:410: folio and units can sit only 5.3pt apart;
    // the previous 14pt threshold collapsed adjacent table columns.
    const val COLUMN_GAP_PT = 5.0f

    fun isNonLatinFont(fontName: String): Boolean {
        val base = fontName.substringAfter('+', fontName)
        return NON_LATIN_FONT_KEYWORDS.any { base.contains(it, ignoreCase = true) }
    }

    /**
     * Drop non-Latin overlay fonts, rotated vertical watermarks
     * (`CAMSCASWS...` / `NSDLCASWS...`), and duplicate overlapping
     * shadow/accessibility text layers (pageobj.py:206-226).
     */
    fun filterAndDedupe(atoms: List<PositionedTextAtom>): List<PositionedTextAtom> {
        val kept = mutableListOf<PositionedTextAtom>()
        val keptByText = mutableMapOf<String, MutableList<PositionedTextAtom>>()
        for (a in atoms) {
            val trimmed = a.text.trim()
            if (trimmed.isEmpty()) continue
            if (a.isVertical) continue
            if (isNonLatinFont(a.fontName)) continue
            val same = keptByText.getOrPut(trimmed) { mutableListOf() }
            val isDuplicate = same.any { k ->
                kotlin.math.abs(a.y - k.y) <= Y_LINE_TOL &&
                    a.x < k.endX && k.x < a.endX
            }
            if (isDuplicate) continue
            val normalized = a.copy(text = trimmed)
            same += normalized
            kept += normalized
        }
        return kept
    }

    /**
     * Cluster filtered atoms by baseline y, sort left-to-right, and join
     * with `'\t'` across column boundaries (`gap >= COLUMN_GAP_PT`) or
     * `' '` between words in the same cell.
     */
    fun buildLines(rawAtoms: List<PositionedTextAtom>): String {
        val atoms = filterAndDedupe(rawAtoms)
        if (atoms.isEmpty()) return ""
        val lines = mutableListOf<MutableList<PositionedTextAtom>>()
        for (atom in atoms.sortedWith(compareBy({ it.y }, { it.x }))) {
            val line = lines.lastOrNull()
            if (line != null && kotlin.math.abs(line.first().y - atom.y) <= Y_LINE_TOL) {
                line += atom
            } else {
                lines += mutableListOf(atom)
            }
        }
        return lines.joinToString("\n") { line ->
            val sorted = line.sortedBy { it.x }
            buildString {
                var prevEnd: Float? = null
                for (atom in sorted) {
                    val gap = prevEnd?.let { atom.x - it }
                    when {
                        prevEnd == null -> Unit
                        gap != null && gap >= COLUMN_GAP_PT -> append('\t')
                        gap != null && gap >= WORD_GAP_PT -> append(' ')
                        gap != null && gap < -1.0f -> append(' ')
                        else -> append(' ')
                    }
                    append(atom.text)
                    prevEnd = maxOf(prevEnd ?: atom.endX, atom.endX)
                }
            }
        }
    }
}

/**
 * Positioned extraction seam (Chavanni casparser equivalent):
 * walks individual TextPositions inside each writeString call so a
 * whole table row passed in one call still splits cleanly on column
 * x-gaps instead of flattening into a single cell.
 */
internal class PositionedTextStripper : PDFTextStripper() {
    private val atoms = mutableListOf<PositionedTextAtom>()

    fun resetCells() = atoms.clear()

    override fun writeString(
        text: String,
        textPositions: MutableList<com.tom_roush.pdfbox.text.TextPosition>,
    ) {
        if (text.isNotBlank() && textPositions.isNotEmpty()) {
            var runText = StringBuilder()
            var runY = 0f
            var runX = 0f
            var runEndX = 0f
            var runFont = ""
            var runVertical = false
            var runHeight = 8f
            var hasRun = false

            fun flush() {
                if (!hasRun) return
                val s = runText.toString().trim()
                if (s.isNotEmpty()) {
                    atoms += PositionedTextAtom(
                        y = runY,
                        x = runX,
                        endX = runEndX,
                        text = s,
                        fontName = runFont,
                        isVertical = runVertical,
                        height = runHeight,
                    )
                }
                runText = StringBuilder()
                hasRun = false
            }

            for (pos in textPositions) {
                val unicode = pos.unicode ?: continue
                if (unicode.isEmpty()) continue
                val fontName = runCatching { pos.font?.name.orEmpty() }.getOrDefault("")
                if (PositionedLineBuilder.isNonLatinFont(fontName)) continue
                val matrix = runCatching { pos.textMatrix }.getOrNull()
                val vertical = if (matrix != null) {
                    kotlin.math.abs(matrix.shearY) > kotlin.math.abs(matrix.scaleX)
                } else {
                    false
                }
                if (vertical) continue

                val px = pos.xDirAdj
                val py = pos.yDirAdj
                val pEndX = px + pos.widthDirAdj
                val gap = if (hasRun) px - runEndX else 0f
                val newRun = hasRun && (
                    kotlin.math.abs(py - runY) > PositionedLineBuilder.Y_LINE_TOL ||
                        gap >= PositionedLineBuilder.COLUMN_GAP_PT
                    )
                if (newRun) flush()
                val pHeight = runCatching { pos.heightDir }
                    .getOrDefault(8f).takeIf { it > 0f } ?: 8f
                if (!hasRun) {
                    runY = py
                    runX = px
                    runEndX = pEndX
                    runFont = fontName
                    runVertical = false
                    runHeight = pHeight
                    hasRun = true
                } else {
                    runHeight = maxOf(runHeight, pHeight)
                    if (gap >= PositionedLineBuilder.WORD_GAP_PT &&
                        runText.isNotEmpty() && !runText.last().isWhitespace() &&
                        !unicode.first().isWhitespace()
                    ) {
                        runText.append(' ')
                    }
                    runEndX = maxOf(runEndX, pEndX)
                }
                runText.append(unicode)
            }
            flush()
        }
        super.writeString(text, textPositions)
    }

    fun renderLines(): String = PositionedLineBuilder.buildLines(atoms)

    /**
     * Word-box atoms for the core casparser port. Filter/dedupe is
     * the port's job (extract.py overlay dedup); vertical and
     * non-Latin runs were already dropped while walking positions.
     */
    fun atomsSnapshot(page: Int): List<CasPositionedAtom> =
        atoms.map { atom ->
            CasPositionedAtom(
                page = page,
                baselineY = atom.y,
                x0 = atom.x,
                x1 = atom.endX,
                height = atom.height,
                text = atom.text,
                fontName = atom.fontName,
                isVertical = atom.isVertical,
            )
        }
}

