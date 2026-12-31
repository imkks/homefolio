package com.homefolio.app.journey

import com.homefolio.ingest.InstrumentRef
import com.homefolio.ingest.ParseResult
import com.homefolio.ingest.ParsedTransaction
import com.homefolio.ingest.SourceKind
import com.homefolio.ingest.TxType
import java.math.BigDecimal
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * ANR regression ("kill the app or wait" during import):
 * staging a large statement against a large ledger must be
 * indexed, not file x ledger pairs with a SHA per pair, and
 * every heavy leg must run off the main thread. The timing
 * bound is generous for CI but orders of magnitude below the
 * old quadratic scan (4000 x 4000 dedupEdge calls).
 */
class AnrOnboardingImportTest {

    private fun largeResult(rows: Int): ParseResult = ParseResult(
        source = SourceKind.ZERODHA_TRADEBOOK,
        transactions = (0 until rows).map { i ->
            ParsedTransaction(
                source = SourceKind.ZERODHA_TRADEBOOK,
                instrument = InstrumentRef(
                    symbol = "SYM$i",
                    exchange = "NSE",
                    name = "Synthetic $i",
                ),
                type = TxType.BUY,
                tradeDate = LocalDate.of(2026, 1, 1).plusDays((i % 300).toLong()),
                quantity = BigDecimal("10"),
                price = BigDecimal("100"),
                amount = BigDecimal("1000"),
                externalId = "T$i",
                accountMasked = "XXXX5678",
                panMasked = "XXXXX1234F",
            )
        },
    )

    @Test
    fun `large statement stages and re-stages indexed not quadratic`() =
        runBlocking {
            val world = JourneyWorld()
            val result = largeResult(4000)

            val stageStart = System.nanoTime()
            val first = world.stage(result, "large.csv", "large-1".toByteArray())
            val stageMs = (System.nanoTime() - stageStart) / 1_000_000
            assertEquals(4000, first.commitCount)
            assertEquals(0, first.blockingReviewCount)
            assertTrue(first.blockers.isEmpty(), first.blockers.toString())
            assertTrue(stageMs < 15_000, "stage took ${stageMs}ms")

            // Repeated getter reads (composition) reuse the
            // cached row plan instead of replanning per read.
            val getterStart = System.nanoTime()
            repeat(200) {
                assertEquals(4000, first.commitCount)
                assertTrue(first.blockers.isEmpty())
                assertEquals(0, first.blockingReviewCount)
            }
            val getterMs = (System.nanoTime() - getterStart) / 1_000_000
            assertTrue(getterMs < 5_000, "getters took ${getterMs}ms")

            val addStart = System.nanoTime()
            assertEquals(4000, world.add(first).inserted)
            val addMs = (System.nanoTime() - addStart) / 1_000_000
            assertTrue(addMs < 30_000, "add took ${addMs}ms")

            // Same rows, different file bytes: every row is a
            // duplicate against the 4000-row ledger, found via
            // the fingerprint/external/identity indexes.
            val restageStart = System.nanoTime()
            val again = world.stage(result, "large-again.csv", "large-2".toByteArray())
            val restageMs = (System.nanoTime() - restageStart) / 1_000_000
            assertEquals(4000, again.preview!!.duplicateCount)
            assertEquals(0, again.commitCount)
            assertTrue(restageMs < 15_000, "re-stage took ${restageMs}ms")
        }

    @Test
    fun `heavy import legs run off main with progress and cancel`() {
        val holder = journeySource(
            "src/main/java/com/homefolio/app/ui/state/HomefolioState.kt",
        )
        // Staging + hash + commit plan on Default; parse on IO.
        assertTrue("Checking against your ledger" in holder)
        assertTrue(
            holder.countOccurrences("withContext(Dispatchers.Default)") >= 5,
            "staging/hash/plan/mapper CPU must be on Default",
        )
        assertTrue("fun cancelBusyImport()" in holder)
        assertTrue("importCommitting" in holder)
        assertTrue("progressStage" in holder)
        // Price runner prelude off Main.
        assertTrue(
            "withContext(Dispatchers.IO) {\n                            PriceRefreshRunner.run" in holder,
        )
        // Onboarding: startImport must not flip onboarded
        // (that rerouted to Summary mid-picker and lost the
        // picked file); prep is joined before queueing.
        val startImport = holder.substringAfter("fun startImport()")
            .substringBefore("private fun startEmpty()")
        assertTrue("setOnboarded" !in startImport, startImport)
        assertTrue("firstRunImportPrep?.join()" in holder)

        val repo = journeySource(
            "src/main/java/com/homefolio/app/data/persistence/" +
                "RoomImportRepository.kt",
        )
        assertTrue(
            repo.countOccurrences("Dispatchers.Default") >= 3,
            "commit/undo/preview mapping must be off Main",
        )

        val repositories = journeySource(
            "src/main/java/com/homefolio/app/data/repository/Repositories.kt",
        )
        assertTrue(
            ".flowOn(kotlinx.coroutines.Dispatchers.Default)" in repositories,
            "snapshot build must not run on Main",
        )

        val pipeline = journeySource(
            "../core/ingest/src/main/kotlin/com/homefolio/ingest/Pipeline.kt",
        )
        assertTrue("existingByFingerprint" in pipeline)
        assertTrue("existingByIdentity" in pipeline)
        assertTrue("rowLegacyFingerprints" in pipeline)
        assertTrue("incomingPanCache" in pipeline)
        assertTrue(
            "candidateFingerprint == tx.legacyFingerprint()" !in pipeline,
            "no SHA per candidate pair",
        )

        val main = journeySource(
            "src/main/java/com/homefolio/app/MainActivity.kt",
        )
        val importTap = main.substringAfter("onImportStatement = {")
            .substringBefore("onStartManually")
        assertTrue("routed = true" in importTap, importTap)
        assertTrue("state.startImport()" in importTap)
        assertTrue("launchPicker()" in importTap)

        val review = journeySource(
            "src/main/java/com/homefolio/app/feature/importreview/" +
                "ImportReviewScreen.kt",
        )
        assertTrue("REVIEW_ROW_CAP" in review)
        assertTrue("ImportPromptDialogs(" in review)
        assertTrue("cancelBusyImport" in review)

        val firstRun = journeySource(
            "src/main/java/com/homefolio/app/feature/firstrun/" +
                "FirstRunScreen.kt",
        )
        assertTrue("importProgressStage" in firstRun && "Reading your statement" in firstRun)
        assertTrue("importStatus" in firstRun)
        assertTrue("Cancel import" in firstRun)
    }

    private fun String.countOccurrences(needle: String): Int =
        split(needle).size - 1
}
