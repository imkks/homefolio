package com.homefolio.app.journey

import com.homefolio.app.data.importing.AlternatePdfTextExtractor
import com.homefolio.app.data.importing.defaultReviewEdits
import com.homefolio.app.data.importing.StatementFormatDetector
import com.homefolio.app.data.importing.StatementIdentityResolver
import com.homefolio.app.data.importing.StatementParser
import com.homefolio.app.data.importing.existingTransactions
import com.homefolio.app.data.importing.needsReviewRows
import com.homefolio.app.data.model.PortfolioData
import com.homefolio.app.data.model.PortfolioSnapshot
import com.homefolio.app.data.model.PortfolioSnapshotBuilder
import com.homefolio.app.data.repository.ImportCommitOptions
import com.homefolio.app.data.repository.ImportCommitResult
import com.homefolio.app.data.repository.InMemoryImportRepository
import com.homefolio.app.data.repository.InMemoryPortfolioDataSource
import com.homefolio.app.ui.state.ImportPhase
import com.homefolio.app.ui.state.ImportUiState
import com.homefolio.ingest.ExtractedText
import com.homefolio.ingest.FileImportKey
import com.homefolio.ingest.INGEST_PARSER_VERSION
import com.homefolio.ingest.ParseResult
import com.homefolio.ingest.WrongPdfPasswordException
import com.homefolio.ingest.buildPreview
import java.io.File
import java.time.LocalDate

/**
 * E2E journey harness (synthetic only): a state trace over the
 * same seams the app drives — StatementParser -> buildPreview ->
 * ImportUiState review decisions -> import repository commit ->
 * PortfolioSnapshotBuilder overview — with the in-memory
 * repository standing in for Room (it mirrors Room's plan /
 * blocker / already-imported rules; see InMemoryRepositories).
 *
 * Android-bound legs (picker, PdfBox, Room/SQLCipher, Compose
 * rendering, biometric prompt) cannot run here: there is no
 * Robolectric / Compose-test dependency in the build. Those legs
 * are covered by source-trace assertions on the wiring, and the
 * report names them as device-only. Everything user-visible that
 * is decided in pure state is exercised for real below.
 */
class JourneyWorld(initial: PortfolioData = PortfolioData()) {

    val source = InMemoryPortfolioDataSource(initial)
    val imports = InMemoryImportRepository(source)

    /** Ordered user-visible steps, asserted by journey tests. */
    val trace = mutableListOf<String>()

    /** File keys of committed imports, as the holder derives them. */
    private val committedKeys = mutableSetOf<FileImportKey>()

    val data: PortfolioData get() = source.current

    fun snapshot(asOf: LocalDate = AS_OF): PortfolioSnapshot =
        PortfolioSnapshotBuilder.build(data, asOf)

    /**
     * Mirror of HomefolioStateHolder.stageParsedPreview: classify
     * against the live ledger, resolve identities, collect
     * needs-review rows, land in PREVIEW. Writes nothing.
     */
    fun stage(result: ParseResult, fileName: String, bytes: ByteArray): ImportUiState {
        val fileHash = StatementFormatDetector.sha256Hex(bytes)
        val preview = buildPreview(
            result = result,
            fileName = fileName,
            existing = existingTransactions(data),
            fileHash = fileHash,
            committedFileKeys = committedKeys,
        )
        val resolver = StatementIdentityResolver(data, preview.source)
        preview.transactions.forEach { resolver.resolve(it.transaction) }
        preview.holdings.forEach { resolver.resolve(it) }
        val reviewRows = needsReviewRows(preview, resolver)
        trace += "preview:$fileName new=${preview.newCount} " +
            "dup=${preview.duplicateCount} conflict=${preview.conflictCount} " +
            "review=${reviewRows.size} already=${preview.alreadyImported}"
        return ImportUiState(
            preview = preview,
            phase = ImportPhase.PREVIEW,
            resolver = resolver,
            fileHash = fileHash,
            needsReview = reviewRows,
            reviewEdits = defaultReviewEdits(reviewRows),
        )
    }

    /**
     * The Add tap: refuses exactly where the holder refuses
     * (blocking needs-review rows, plan blockers) before any
     * write, otherwise commits the reviewed decisions.
     */
    suspend fun add(state: ImportUiState): ImportCommitResult {
        check(state.phase == ImportPhase.PREVIEW) { "Add outside preview" }
        check(state.blockingReviewCount == 0) {
            "Add blocked: ${state.blockingReviewCount} needs-review rows"
        }
        check(state.blockers.isEmpty()) { "Add blocked: ${state.blockers}" }
        val preview = checkNotNull(state.preview)
        val batch = imports.preview(preview, checkNotNull(state.resolver))
        val result = imports.commit(
            batch.id,
            ImportCommitOptions(
                fileHash = state.fileHash,
                conflictChoices = state.conflictChoices,
                reviewEdits = state.reviewEdits,
                excludedIndexes = state.excludedIndexes,
                settledRemainderIndexes = state.settledRemainderIndexes,
            ),
        )
        if (!result.alreadyImported && state.fileHash != null) {
            committedKeys += FileImportKey(state.fileHash, INGEST_PARSER_VERSION)
        }
        trace += "add:${preview.fileName} inserted=${result.inserted} " +
            "already=${result.alreadyImported}"
        return result
    }

    /** Cancel/discard a preview: nothing was ever written. */
    fun cancel(state: ImportUiState) {
        trace += "cancel:${state.preview?.fileName}"
    }

    companion object {
        val AS_OF: LocalDate = LocalDate.of(2026, 12, 30)
    }
}

/** Fake PDF extractor: one password opens it, any other re-prompts. */
class FakePdfExtractor(
    private val text: String,
    private val correctPassword: String? = null,
) : AlternatePdfTextExtractor {
    var attempts: Int = 0
        private set

    override fun extract(
        pdfBytes: ByteArray,
        password: CharArray?,
    ): ExtractedText {
        attempts++
        if (correctPassword != null &&
            password?.concatToString() != correctPassword
        ) {
            throw WrongPdfPasswordException()
        }
        return ExtractedText(listOf(text))
    }

    override fun extractAlternate(
        pdfBytes: ByteArray,
        password: CharArray?,
        attempt: Int,
    ): ExtractedText? = null
}

fun journeyParser(extractor: AlternatePdfTextExtractor): StatementParser =
    StatementParser(extractor)

/** Source-trace read, same candidate roots as existing tests. */
fun journeySource(relative: String): String {
    val candidates = listOf(
        File(relative),
        File("app/$relative"),
        File("../app/$relative"),
        File("../$relative"),
    )
    val file = candidates.firstOrNull { it.isFile }
        ?: error("$relative not found from ${File(".").absolutePath}")
    return file.readText()
}

/** Synthetic CAMS CAS: one purchase + 18 admin rows that must auto-drop. */
val CAMS_TEXT: String = buildString {
    appendLine("CAMS Consolidated Account Statement")
    appendLine("PAN: ABCDE1234F")
    appendLine("Period: 01-Apr-2026 to 30-Dec-2026")
    appendLine("Folio No: 12345678 / 90")
    appendLine("INF204K01UN5 - Parag Parikh Flexi Cap Fund Direct Growth")
    appendLine("Opening Unit Balance: 0.000")
    appendLine("01-Apr-2026 Purchase - SIP 50,000.00 125.000 400.0000 125.000")
    for (day in 2..19) {
        appendLine(
            "%02d-Apr-2026 SIP Cancelled 0.00 0.000 400.0000 125.000"
                .format(day),
        )
    }
    appendLine("Closing Unit Balance: 125.000")
    appendLine("NAV on 30-Dec-2026: INR 420.0000 Valuation: INR 52,500.00")
}

/** Synthetic Zerodha tradebook CSV: one equity buy. */
val ZERODHA_CSV: String = """
    symbol,isin,trade_date,exchange,segment,series,trade_type,auction,quantity,price,trade_id,order_id,order_execution_time
    RELIANCE,INE002A01018,2026-04-02,NSE,EQ,EQ,buy,false,10,2500.00,T1001,O1001,2026-04-02 10:15:00
""".trimIndent()

/** Synthetic CDSL CAS: holdings snapshot (Reliance + HDFC + MF folio). */
val CDSL_TEXT: String = """
    CENTRAL DEPOSITORY SERVICES (INDIA) LIMITED
    Consolidated Account Statement
    PAN: ABCDE1234F
    Statement Period: 01-Dec-2026 to 30-Dec-2026
    Holdings as on 30-Dec-2026
    DP ID: 12081600 Client ID: 12345678
    ISIN Security Name Current Balance Free Balance Pledge Balance Rate Value
    INE002A01018 RELIANCE INDUSTRIES LTD 100 100 - 2,600.00 2,60,000.00
    INE040A01034 HDFC BANK LTD 15 15 - 1,700.00 25,500.00
""".trimIndent()

/** Seed CAMS + Zerodha + CDSL through the full journey. */
suspend fun JourneyWorld.seedSynthetic() {
    val cams = journeyParser(FakePdfExtractor(CAMS_TEXT, "ABCDE1234F")).parse(
        "%PDF-1.7 cams-synthetic".toByteArray(), "01-cams.pdf",
        "application/pdf", "ABCDE1234F".toCharArray(),
    )
    add(stage(cams, "01-cams.pdf", "%PDF-1.7 cams-synthetic".toByteArray()))
    val zerodha = journeyParser(FakePdfExtractor("")).parse(
        ZERODHA_CSV.toByteArray(), "02-zerodha.csv", "text/csv", null,
    )
    add(stage(zerodha, "02-zerodha.csv", ZERODHA_CSV.toByteArray()))
    val cdsl = journeyParser(FakePdfExtractor(CDSL_TEXT, "ABCDE1234F")).parse(
        "%PDF-1.7 cdsl-synthetic".toByteArray(), "03-cdsl.pdf",
        "application/pdf", "ABCDE1234F".toCharArray(),
    )
    add(stage(cdsl, "03-cdsl.pdf", "%PDF-1.7 cdsl-synthetic".toByteArray()))
}

/** Statement prices for the seeded instruments. */
fun JourneyWorld.applyStatementPrices() {
    val prices = data.instruments.associate { instrument ->
        val price = when (instrument.isin) {
            "INF204K01UN5" -> java.math.BigDecimal("420")
            "INE002A01018" -> java.math.BigDecimal("2600")
            else -> java.math.BigDecimal("1700")
        }
        instrument.id to com.homefolio.ledger.PriceQuote(
            instrument.id, price, asOfDate = JourneyWorld.AS_OF,
        )
    }
    kotlinx.coroutines.runBlocking {
        source.replaceAll(data.copy(prices = prices))
    }
}
