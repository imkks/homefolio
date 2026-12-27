package com.homefolio.app.data.importing

import android.content.Context
import com.homefolio.ingest.ExtractedText
import com.homefolio.ingest.PdfExtractionException
import com.homefolio.ingest.PdfTextExtractor
import com.homefolio.ingest.WrongPdfPasswordException
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper

/**
 * PdfBox-Android implementation of the ingest [PdfTextExtractor] seam.
 * Runs on the caller's (IO) thread, extracts page by page in reading
 * order, and never retains or logs the password. A wrong/missing
 * password surfaces as [WrongPdfPasswordException] so the UI can
 * re-prompt; nothing is written anywhere on failure.
 */
class PdfBoxTextExtractor(context: Context) : PdfTextExtractor {

    init {
        PDFBoxResourceLoader.init(context.applicationContext)
    }

    override fun extract(pdfBytes: ByteArray, password: CharArray?): ExtractedText {
        val document = try {
            if (password == null) {
                PDDocument.load(pdfBytes)
            } else {
                PDDocument.load(pdfBytes, String(password))
            }
        } catch (e: InvalidPasswordException) {
            throw WrongPdfPasswordException()
        } catch (e: Exception) {
            throw PdfExtractionException(
                "Could not open this PDF. It may be damaged or not a statement PDF.",
            )
        }
        document.use { doc ->
            if (doc.isEncrypted && password == null) {
                // Opens with an empty user password but is encrypted:
                // extraction may be permission-restricted. Try anyway;
                // empty text is reported by the parser warnings.
            }
            val stripper = PDFTextStripper().apply { sortByPosition = true }
            val totalPages = doc.numberOfPages
            val pageLimit = minOf(totalPages, MAX_PAGES)
            var failedPages = 0
            val pages = (1..pageLimit).map { page ->
                stripper.startPage = page
                stripper.endPage = page
                runCatching { stripper.getText(doc) }.getOrElse {
                    failedPages++
                    ""
                }
            }
            val warnings = mutableListOf<String>()
            if (failedPages > 0) {
                warnings += "Text could not be read from $failedPages page(s) of this PDF; " +
                    "transactions on those pages are missing from this import."
            }
            if (totalPages > MAX_PAGES) {
                warnings += "This PDF has $totalPages pages; only the first $MAX_PAGES pages were read."
            }
            if (pages.all { it.isBlank() }) {
                warnings += "No text could be read from this PDF. Scanned/image " +
                    "statements are not supported; download the original " +
                    "CAS PDF from the registrar instead."
            }
            return ExtractedText(pages = pages, warnings = warnings)
        }
    }

    private companion object {
        const val MAX_PAGES = 500
    }
}
