package com.homefolio.app.data.importing

import com.homefolio.ingest.ExtractedText
import com.homefolio.ingest.SourceKind
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Onboarding/first-run import entry regression.
 *
 * Keshav, v0.4.8: "on onboarding page the import doesnt work" — the
 * same ExceptionInInitializerError as the CAS crash: first-run
 * Import -> system picker -> StatementParser.parseWithSavedPasswords
 * -> MutualFundCasParser.parse -> first touch of DepositoryParityKt,
 * whose static initializer compiled (?U) patterns Android's ICU
 * regex engine rejects. Import failures also escaped as Errors
 * (catch Exception only), crashing instead of showing a message.
 *
 * This guards the whole entry: first-run wiring stays connected to
 * the picker, the picker parse entry reads a CAS, and parse-stage
 * LinkageErrors are caught in the state holder.
 */
class OnboardingImportEntryTest {

    private fun source(relative: String): String {
        val candidates = listOf(
            File(relative),
            File("app/$relative"),
            File("../app/$relative"),
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("$relative not found from ${File(".").absolutePath}")
        return file.readText()
    }

    @Test
    fun `first run import option launches picker through import host`() {
        val firstRun = source(
            "src/main/java/com/homefolio/app/feature/firstrun/FirstRunScreen.kt",
        )
        assertTrue(
            "Import a statement" in firstRun && "onImportStatement()" in firstRun,
            "first-run import option must invoke onImportStatement",
        )

        val main = source("src/main/java/com/homefolio/app/MainActivity.kt")
        val firstRunRoute = main.substringAfter("Route.FirstRun -> RouteInsets")
            .substringBefore("is Route.Detail -> RouteInsets")
        assertTrue(
            "StatementImportHost" in firstRunRoute,
            "first-run route must host the statement picker",
        )
        assertTrue(
            "onImportStatement" in firstRunRoute &&
                "state.startImport()" in firstRunRoute &&
                "launchPicker()" in firstRunRoute,
            "first-run import must start import state and launch picker",
        )
        assertTrue(
            "onReviewReady = { route = Route.ImportReview }" in firstRunRoute,
            "parsed preview from onboarding must route to Import review",
        )

        val inbox = source(
            "src/main/java/com/homefolio/app/feature/inbox/InboxScreen.kt",
        )
        assertTrue(
            "ActivityResultContracts.OpenMultipleDocuments()" in inbox &&
                "state.importPickedFile(uris.single())" in inbox &&
                "state.importPickedFiles(uris)" in inbox,
            "picker result must reach the import queue",
        )
    }

    @Test
    fun `parse stage linkage errors surface instead of crashing`() {
        val holder = source(
            "src/main/java/com/homefolio/app/ui/state/HomefolioState.kt",
        )
        val tryParse = holder.substringAfter("private suspend fun tryParsePending")
        assertTrue(
            "catch (error: LinkageError)" in tryParse,
            "tryParsePending must catch LinkageError (static-init failures)",
        )
    }

    @Test
    fun `picker parse entry reads a cas statement`() {
        // Exact entry the onboarding picker result flows into:
        // importPickedFile -> tryParsePending ->
        // parseWithSavedPasswords. Fake only the PDF extractor seam
        // (PdfBox cannot run on the JVM classpath).
        val casText = """
            Consolidated Account Statement
            CAMS
            PAN: XXXXX1234F
            Folio No: 12345678 / 90
            Parag Parikh Flexi Cap Fund ISIN: INF204K01UN5
            Opening Unit Balance 0.000
            01-Jan-2026 Purchase 50,000.00 125.000 400.0000 125.000
            Closing Unit Balance 125.000
        """.trimIndent()
        val parser = StatementParser(
            object : AlternatePdfTextExtractor {
                override fun extract(
                    pdfBytes: ByteArray,
                    password: CharArray?,
                ): ExtractedText = ExtractedText(listOf(casText))

                override fun extractAlternate(
                    pdfBytes: ByteArray,
                    password: CharArray?,
                    attempt: Int,
                ): ExtractedText? = null
            },
        )
        val result = parser.parseWithSavedPasswords(
            "%PDF-1.7\nx".toByteArray(),
            "cas.pdf",
            "application/pdf",
            password = null,
        ) { emptyList() }
        assertEquals(SourceKind.CAMS_CAS, result.source)
        assertEquals(1, result.transactions.size)
    }
}
