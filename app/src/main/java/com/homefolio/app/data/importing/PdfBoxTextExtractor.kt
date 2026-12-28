package com.homefolio.app.data.importing

import android.content.Context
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
 * Also implements [AlternatePdfTextExtractor]: when the primary
 * sort-by-position extraction parses to a suspiciously low yield
 * (multi-column CAS layouts interleave, tight column gaps merge
 * tokens), the parser retries with layout-preserving and
 * content-order extraction before giving up.
 */
class PdfBoxTextExtractor(context: Context) : AlternatePdfTextExtractor {

    private val appContext = context.applicationContext

    @Volatile
    private var resourcesReady = false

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

    override fun extract(pdfBytes: ByteArray, password: CharArray?): ExtractedText =
        extract(pdfBytes, password, Mode.SORTED)

    override fun extractAlternate(
        pdfBytes: ByteArray,
        password: CharArray?,
        attempt: Int,
    ): ExtractedText? = when (attempt) {
        1 -> extract(pdfBytes, password, Mode.LAYOUT)
        2 -> extract(pdfBytes, password, Mode.CONTENT_ORDER)
        else -> null
    }

    private enum class Mode { SORTED, LAYOUT, CONTENT_ORDER }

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
                throw PdfExtractionException(
                    "This PDF opened, but its permissions block text extraction " +
                        "even with that password (stage: decrypt). Download the " +
                        "original CAS from the registrar, or remove the password " +
                        "in a PDF reader and import the unlocked copy.",
                )
            }
            val stripper = PDFTextStripper().apply {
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
                }
            }
            val totalPages = doc.numberOfPages
            val pageLimit = minOf(totalPages, MAX_PAGES)
            var failedPages = 0
            var firstFailure: String? = null
            var totalChars = 0
            var truncatedForSize = false
            val pages = ArrayList<String>(pageLimit)
            for (page in 1..pageLimit) {
                if (totalChars > MAX_EXTRACTED_CHARS) {
                    truncatedForSize = true
                    break
                }
                stripper.startPage = page
                stripper.endPage = page
                val text = try {
                    stripper.getText(doc)
                } catch (e: Exception) {
                    // One bad page must not lose the whole statement,
                    // but never swallow an Error (OOM) page after page.
                    failedPages++
                    if (firstFailure == null) firstFailure = e.javaClass.simpleName
                    ""
                }
                totalChars += text.length
                pages += text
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
            return ExtractedText(pages = pages, warnings = warnings)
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
                // Opened, but only with user permissions that block
                // extraction: another spelling may be the owner
                // password (exact vs uppercase PAN), so keep trying
                // variants instead of dead-ending in extract().
                val permission = runCatching {
                    document.currentAccessPermission
                }.getOrNull()
                if (document.isEncrypted && permission != null &&
                    !permission.canExtractContent() &&
                    index < variants.lastIndex
                ) {
                    runCatching { document.close() }
                    continue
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
        corruptFailure?.let {
            throw corruptPdfException(pdfBytes, looksEncrypted, it)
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
