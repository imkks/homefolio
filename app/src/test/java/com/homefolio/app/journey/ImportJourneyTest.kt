package com.homefolio.app.journey

import com.homefolio.app.data.importing.ImportStage
import com.homefolio.app.data.importing.NeedsReviewEdit
import com.homefolio.app.data.importing.RowConflictChoice
import com.homefolio.app.data.importing.StatementImportException
import com.homefolio.app.feature.inbox.ShareImportIntent
import com.homefolio.app.ui.state.ImportUiState
import com.homefolio.ingest.Classification
import com.homefolio.ingest.ClassifiedTransaction
import com.homefolio.ingest.ImportPreview
import com.homefolio.ingest.InstrumentRef
import com.homefolio.ingest.ParseResult
import com.homefolio.ingest.ParsedHolding
import com.homefolio.ingest.ParsedTransaction
import com.homefolio.ingest.SourceKind
import com.homefolio.ingest.TxType
import com.homefolio.ingest.WrongPdfPasswordException
import com.homefolio.ledger.PriceQuote
import com.homefolio.model.Reversal
import java.math.BigDecimal
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * E2E import journeys, synthetic only, state trace (see
 * JourneyHarness for what is real vs source-traced): fresh
 * onboarding multi-file sequence with password + admin auto-drop,
 * CAMS/Zerodha/CDSL duplicate/conflict/ISIN-less blocking exits,
 * re-import Add 0, wrong password / cancel / corrupt / share.
 */
class ImportJourneyTest {

    private fun bd(expected: String, actual: BigDecimal?) =
        assertEquals(0, BigDecimal(expected).compareTo(actual), "expected $expected got $actual")

    private fun camsBytes() = "%PDF-1.7 cams-synthetic".toByteArray()
    private fun cdslBytes() = "%PDF-1.7 cdsl-synthetic".toByteArray()

    /** Parse + stage + Add one file, asserting Add was unblocked. */
    private suspend fun JourneyWorld.importFile(
        name: String,
        bytes: ByteArray,
        result: ParseResult,
    ): ImportUiState {
        val state = stage(result, name, bytes)
        assertEquals(0, state.blockingReviewCount, "$name blocking: ${state.needsReview}")
        assertTrue(state.blockers.isEmpty(), "$name blockers: ${state.blockers}")
        add(state)
        return state
    }

    @Test
    fun `fresh onboarding multi-file sequence password admin drop add holdings overview`() =
        runBlocking {
            // Wiring trace: first-run import + multi-pick queue.
            val inbox = journeySource(
                "src/main/java/com/homefolio/app/feature/inbox/InboxScreen.kt",
            )
            assertTrue("OpenMultipleDocuments()" in inbox)
            val holder = journeySource(
                "src/main/java/com/homefolio/app/ui/state/HomefolioState.kt",
            )
            assertTrue("sortedWith(" in holder && "it.fileName?.lowercase()" in holder)
            assertTrue("QueuedImportStatus.QUEUED" in holder)
            assertTrue("fun advanceImportQueue()" in holder)

            val world = JourneyWorld()
            assertTrue(world.snapshot().holdings.isEmpty())
            bd("0", world.snapshot().netWorth)

            // Picked in reverse; queue reads filename order, one
            // preview at a time (holder rule mirrored here).
            val picked = listOf("03-cdsl.pdf", "01-cams.pdf", "02-zerodha.csv")
            val order = picked.sortedBy { it.lowercase() }
            assertEquals(listOf("01-cams.pdf", "02-zerodha.csv", "03-cdsl.pdf"), order)

            // 1) CAMS: password prompt, wrong re-prompts, right opens.
            val camsExtractor = FakePdfExtractor(CAMS_TEXT, correctPassword = "ABCDE1234F")
            val camsParser = journeyParser(camsExtractor)
            assertThrows(WrongPdfPasswordException::class.java) {
                camsParser.parse(camsBytes(), "01-cams.pdf", "application/pdf", null)
            }
            assertThrows(WrongPdfPasswordException::class.java) {
                camsParser.parse(
                    camsBytes(), "01-cams.pdf", "application/pdf",
                    "WRONGPASS1".toCharArray(),
                )
            }
            assertTrue(world.data.events.isEmpty(), "wrong password writes nothing")
            val cams = camsParser.parse(
                camsBytes(), "01-cams.pdf", "application/pdf",
                "ABCDE1234F".toCharArray(),
            )
            assertEquals(SourceKind.CAMS_CAS, cams.source)
            // 18 admin/MISC rows auto-dropped at parse: never
            // staged, never needs-review, never blocking Add.
            assertEquals(1, cams.transactions.size, cams.toString())
            assertTrue(cams.skippedRows >= 18, "skipped=${cams.skippedRows}")
            assertTrue(cams.warnings.any { "administrative" in it.lowercase() })
            val camsState = world.importFile("01-cams.pdf", camsBytes(), cams)
            assertEquals(1, camsState.commitCount)
            assertTrue(camsState.needsReview.isEmpty())

            // 2) Zerodha tradebook CSV.
            val zerodhaParser = journeyParser(FakePdfExtractor(""))
            val zerodha = zerodhaParser.parse(
                ZERODHA_CSV.toByteArray(), "02-zerodha.csv", "text/csv", null,
            )
            assertEquals(SourceKind.ZERODHA_TRADEBOOK, zerodha.source)
            assertEquals(1, zerodha.transactions.size)
            world.importFile("02-zerodha.csv", ZERODHA_CSV.toByteArray(), zerodha)

            // 3) CDSL holdings snapshot, same password journey.
            val cdslParser = journeyParser(
                FakePdfExtractor(CDSL_TEXT, correctPassword = "ABCDE1234F"),
            )
            val cdsl = cdslParser.parse(
                cdslBytes(), "03-cdsl.pdf", "application/pdf",
                "ABCDE1234F".toCharArray(),
            )
            assertEquals(SourceKind.CDSL_CAS, cdsl.source)
            assertEquals(2, cdsl.holdings.size, cdsl.toString())
            world.importFile("03-cdsl.pdf", cdslBytes(), cdsl)

            // Holdings after the sequence; unpriced overview is
            // honestly unknown, never zero.
            val unpriced = world.snapshot()
            val byName = unpriced.holdings.associateBy { it.name }
            assertEquals(3, unpriced.holdings.size, byName.keys.toString())
            bd("125", unpriced.holdings.first {
                it.quantity.compareTo(BigDecimal("125")) == 0
            }.quantity)
            assertTrue(unpriced.holdings.any { it.quantity.compareTo(BigDecimal("110")) == 0 })
            assertTrue(unpriced.holdings.any { it.quantity.compareTo(BigDecimal("15")) == 0 })
            assertNull(unpriced.netWorth)
            assertEquals(3, unpriced.missingPriceCount)

            // Priced overview (statement prices): exact total.
            val prices = world.data.instruments.associate { instrument ->
                val price = when (instrument.isin) {
                    "INF204K01UN5" -> BigDecimal("420")
                    "INE002A01018" -> BigDecimal("2600")
                    else -> BigDecimal("1700")
                }
                instrument.id to PriceQuote(
                    instrument.id, price, asOfDate = JourneyWorld.AS_OF,
                )
            }
            world.source.replaceAll(world.data.copy(prices = prices))
            val priced = world.snapshot()
            bd("364000", priced.netWorth)
            assertEquals(0, priced.missingPriceCount)

            // Trace: previews and adds interleaved in queue order.
            assertEquals(
                listOf(
                    "preview:01-cams.pdf", "add:01-cams.pdf",
                    "preview:02-zerodha.csv", "add:02-zerodha.csv",
                    "preview:03-cdsl.pdf", "add:03-cdsl.pdf",
                ),
                world.trace.map { it.substringBefore(" new=").substringBefore(" inserted=") },
            )
        }

    @Test
    fun `duplicate conflict and isin-less rows each have a user exit`() = runBlocking {
        val world = JourneyWorld()
        val parser = journeyParser(FakePdfExtractor(""))
        val zerodha = parser.parse(
            ZERODHA_CSV.toByteArray(), "zerodha.csv", "text/csv", null,
        )
        world.importFile("zerodha.csv", ZERODHA_CSV.toByteArray(), zerodha)
        val eventsAfterSeed = world.data.events.size

        // Duplicate row in a different file: Add 0, nothing doubles.
        val dupCsv = ZERODHA_CSV.replace("10:15:00", "11:15:00")
        val dup = parser.parse(dupCsv.toByteArray(), "zerodha-again.csv", "text/csv", null)
        val dupState = world.stage(dup, "zerodha-again.csv", dupCsv.toByteArray())
        assertEquals(1, dupState.preview!!.duplicateCount, dupState.preview.toString())
        assertEquals(0, dupState.commitCount)
        assertEquals(0, world.add(dupState).inserted)
        assertEquals(eventsAfterSeed, world.data.events.size)

        // Conflict (same trade, corrected price): undecided adds
        // nothing; keep-both and replace are explicit exits.
        val conflictCsv = ZERODHA_CSV
            .replace("2500.00", "2600.00").replace("T1001", "T1002")
        val conflict = parser.parse(
            conflictCsv.toByteArray(), "zerodha-fixed.csv", "text/csv", null,
        )
        val undecided = world.stage(conflict, "zerodha-fixed.csv", conflictCsv.toByteArray())
        assertEquals(1, undecided.preview!!.conflictCount, undecided.preview.toString())
        assertEquals(0, undecided.commitCount)
        // Add stays disabled until a choice; the plan itself
        // would skip the conflict, never auto-import it.
        val undecidedPlan = com.homefolio.app.data.importing.planImportRows(
            undecided.preview!!,
        )
        assertTrue(undecidedPlan.insertIndexes.isEmpty())
        assertEquals(1, undecidedPlan.conflictsSkipped)

        val keepBoth = world.stage(conflict, "zerodha-fixed.csv", conflictCsv.toByteArray())
            .copy(conflictChoices = mapOf(0 to RowConflictChoice.KEEP_BOTH))
        assertEquals(1, keepBoth.commitCount)
        assertEquals(1, world.add(keepBoth).inserted)
        assertTrue(
            world.snapshot().holdings.any {
                it.quantity.compareTo(BigDecimal("20")) == 0
            },
        )

        // Replace in a fresh world: quantity unchanged, reversal kept.
        val world2 = JourneyWorld()
        world2.importFile("zerodha.csv", ZERODHA_CSV.toByteArray(), zerodha)
        val replace = world2.stage(conflict, "zerodha-fixed.csv", conflictCsv.toByteArray())
            .copy(conflictChoices = mapOf(0 to RowConflictChoice.REPLACE_EXISTING))
        val replaced = world2.add(replace)
        assertEquals(1, replaced.inserted)
        assertEquals(1, replaced.conflictsReplaced)
        assertTrue(world2.data.events.any { it is Reversal })
        // Reversal is dated today; snapshot as of today, not the
        // fixed fixture date, or it is excluded as future-dated.
        assertTrue(
            world2.snapshot(maxOf(JourneyWorld.AS_OF, com.homefolio.model.BusinessDates.today())).holdings.any {
                it.quantity.compareTo(BigDecimal("10")) == 0
            },
            "replace holdings: " + world2.snapshot(maxOf(JourneyWorld.AS_OF, com.homefolio.model.BusinessDates.today())).holdings.map {
                it.name + "=" + it.quantity
            } + " events=" + world2.data.events,
        )

        // ISIN-less, unknown-type row beside a good row:
        // unfixable rows never block Add — they start excluded,
        // are counted skipped, and the good row still adds.
        val mixed = ParseResult(
            source = SourceKind.CDSL_CAS,
            transactions = listOf(
                ParsedTransaction(
                    source = SourceKind.CDSL_CAS,
                    instrument = InstrumentRef(name = "Mystery Holding"),
                    type = null,
                    rawType = "Pledge Creation",
                    tradeDate = LocalDate.of(2026, 12, 1),
                    quantity = BigDecimal("10"),
                    confidence = 0.4,
                ),
                ParsedTransaction(
                    source = SourceKind.CDSL_CAS,
                    instrument = InstrumentRef(
                        isin = "INE040A01034", name = "HDFC BANK LTD",
                    ),
                    type = TxType.BUY,
                    tradeDate = LocalDate.of(2026, 12, 1),
                    quantity = BigDecimal("5"),
                    price = BigDecimal("1700"),
                    amount = BigDecimal("8500"),
                    accountMasked = "XXXX5678",
                    panMasked = "XXXXX1234F",
                ),
            ),
            holdings = listOf(
                // Identity-less holding: never counted, never blocks.
                ParsedHolding(
                    source = SourceKind.CDSL_CAS,
                    instrument = InstrumentRef(),
                    quantity = BigDecimal("99"),
                ),
            ),
        )
        val mixedState = world.stage(mixed, "cdsl-mixed.pdf", "mixed".toByteArray())
        assertEquals(1, mixedState.needsReview.size, mixedState.needsReview.toString())
        assertEquals(1, mixedState.unfixableReviewCount)
        assertEquals(0, mixedState.blockingReviewCount)
        assertEquals(
            false,
            mixedState.reviewEdits.getValue(0).included,
            "unfixable row starts excluded",
        )
        assertEquals(1, mixedState.commitCount, "identity-less holding must not count")
        val mixedResult = world.add(mixedState)
        assertEquals(1, mixedResult.inserted)
        assertEquals(1, mixedResult.excludedCount)

        // Fixable needs-review row: edit quantity, then Add.
        val fixable = ParseResult(
            source = SourceKind.CAMS_CAS,
            transactions = listOf(
                ParsedTransaction(
                    source = SourceKind.CAMS_CAS,
                    instrument = InstrumentRef(
                        isin = "INF204K01UN5",
                        name = "Parag Parikh Flexi Cap Fund",
                        folioMasked = "XXXXXX7890",
                    ),
                    type = TxType.PURCHASE,
                    tradeDate = LocalDate.of(2026, 12, 2),
                    quantity = null,
                    amount = BigDecimal("4000"),
                    panMasked = "XXXXX1234F",
                ),
            ),
        )
        val fixState = world.stage(fixable, "cams-fix.pdf", "fix".toByteArray())
        assertEquals(1, fixState.blockingReviewCount, fixState.needsReview.toString())
        val fixed = fixState.copy(
            reviewEdits = mapOf(
                0 to NeedsReviewEdit(
                    included = true,
                    dateText = "02/12/2026",
                    quantityText = "10",
                    amountText = "4000",
                ),
            ),
        )
        assertEquals(0, fixed.blockingReviewCount)
        assertEquals(1, world.add(fixed).inserted)

        // Partly-settled depository remainder: unanswered blocks,
        // Add and Skip answers both unblock.
        val settledTx = ParsedTransaction(
            source = SourceKind.CDSL_CAS,
            instrument = InstrumentRef(isin = "INE002A01018", name = "RELIANCE"),
            type = TxType.TRANSFER_IN,
            tradeDate = LocalDate.of(2026, 12, 3),
            quantity = BigDecimal("10"),
        )
        val settledPreview = ImportPreview(
            source = SourceKind.CDSL_CAS,
            fileName = "cdsl-settled.pdf",
            transactions = listOf(
                ClassifiedTransaction(
                    0, settledTx,
                    Classification.Settled(
                        settledQuantity = BigDecimal("6"),
                        remainderQuantity = BigDecimal("4"),
                        allocations = emptyList(),
                        reason = "6 of 10 settled by broker trades",
                    ),
                ),
            ),
        )
        val unanswered = ImportUiState(
            preview = settledPreview,
            phase = com.homefolio.app.ui.state.ImportPhase.PREVIEW,
        )
        assertTrue(unanswered.blockers.isNotEmpty(), unanswered.blockers.toString())
        assertTrue(
            unanswered.copy(settledRemainderAnswers = mapOf(0 to true))
                .blockers.isEmpty(),
        )
        assertTrue(
            unanswered.copy(settledRemainderAnswers = mapOf(0 to false))
                .blockers.isEmpty(),
        )
    }

    @Test
    fun `re-import same file adds zero and Add reads zero`() = runBlocking {
        val world = JourneyWorld()
        val camsParser = journeyParser(
            FakePdfExtractor(CAMS_TEXT, correctPassword = "ABCDE1234F"),
        )
        val cams = camsParser.parse(
            camsBytes(), "cams.pdf", "application/pdf", "ABCDE1234F".toCharArray(),
        )
        world.importFile("cams.pdf", camsBytes(), cams)
        val cdslParser = journeyParser(
            FakePdfExtractor(CDSL_TEXT, correctPassword = "ABCDE1234F"),
        )
        val cdsl = cdslParser.parse(
            cdslBytes(), "cdsl.pdf", "application/pdf", "ABCDE1234F".toCharArray(),
        )
        world.importFile("cdsl.pdf", cdslBytes(), cdsl)
        val events = world.data.events.size

        // Same bytes, even renamed: already imported, Add 0 —
        // including the holdings-only CDSL file, whose holdings
        // must not inflate the Add count.
        for ((name, bytes, result) in listOf(
            Triple("cams-copy.pdf", camsBytes(), cams),
            Triple("cdsl-copy.pdf", cdslBytes(), cdsl),
        )) {
            val again = world.stage(result, name, bytes)
            assertTrue(again.preview!!.alreadyImported, name)
            assertEquals(0, again.commitCount, "$name Add must read 0")
            assertEquals(0, again.blockingReviewCount, name)
            val result2 = world.add(again)
            assertTrue(result2.alreadyImported, name)
            assertEquals(0, result2.inserted, name)
        }
        assertEquals(events, world.data.events.size)
    }

    @Test
    fun `wrong password cancel corrupt and share intent journeys`() = runBlocking {
        val world = JourneyWorld()

        // Saved password unlocks; a supplied wrong one never
        // falls through to saved ones.
        val extractor = FakePdfExtractor(CAMS_TEXT, correctPassword = "ABCDE1234F")
        val parser = journeyParser(extractor)
        val unlocked = parser.parseWithSavedPasswords(
            camsBytes(), "cams.pdf", "application/pdf", null,
        ) { listOf("ABCDE1234F".toCharArray()) }
        assertEquals(1, unlocked.transactions.size)
        assertTrue(unlocked.warnings.any { "saved CAS password" in it })
        val attemptsBefore = extractor.attempts
        assertThrows(WrongPdfPasswordException::class.java) {
            parser.parseWithSavedPasswords(
                camsBytes(), "cams.pdf", "application/pdf",
                "WRONGPASS1".toCharArray(),
            ) { listOf("ABCDE1234F".toCharArray()) }
        }
        assertEquals(attemptsBefore + 1, extractor.attempts)

        // Cancel at review: nothing written, next file still stages.
        val staged = world.stage(unlocked, "cams.pdf", camsBytes())
        world.cancel(staged)
        assertTrue(world.data.events.isEmpty())
        val zerodha = journeyParser(FakePdfExtractor("")).parse(
            ZERODHA_CSV.toByteArray(), "zerodha.csv", "text/csv", null,
        )
        world.importFile("zerodha.csv", ZERODHA_CSV.toByteArray(), zerodha)
        assertEquals(1, world.data.events.size)

        // Cancel exits exist at every prompt (source trace).
        val holder = journeySource(
            "src/main/java/com/homefolio/app/ui/state/HomefolioState.kt",
        )
        for (fn in listOf(
            "fun cancelPasswordPrompt()",
            "fun cancelSheetChoice()",
            "fun cancelColumnMapping()",
            "fun cancelImport()",
            "Import cancelled. Nothing was added.",
        )) {
            assertTrue(fn in holder, fn)
        }

        // Corrupt / wrong-kind files: staged error, nothing added.
        val eventsBefore = world.data.events.size
        val empty = assertThrows(StatementImportException::class.java) {
            parser.parse(ByteArray(0), "cams.pdf", "application/pdf", null)
        }
        assertEquals(ImportStage.READ, empty.stage)
        val html = assertThrows(StatementImportException::class.java) {
            parser.parse(
                "<!DOCTYPE html><html>login</html>".toByteArray(),
                "cams.pdf", "application/pdf", null,
            )
        }
        assertEquals(ImportStage.ROUTE, html.stage)
        assertEquals(eventsBefore, world.data.events.size)

        // Share intent: single, multiple, text-only, duplicates.
        assertEquals(
            listOf("content://mail/cas.pdf"),
            ShareImportIntent.uriStrings(
                ShareImportIntent.ACTION_SEND, "content://mail/cas.pdf", emptyList(),
            ),
        )
        assertEquals(
            listOf("content://mail/a.pdf", "content://mail/b.csv"),
            ShareImportIntent.uriStrings(
                ShareImportIntent.ACTION_SEND_MULTIPLE, null,
                listOf(
                    "content://mail/a.pdf", "content://mail/b.csv",
                    "content://mail/a.pdf", " ",
                ),
            ),
        )
        assertTrue(
            ShareImportIntent.uriStrings(
                ShareImportIntent.ACTION_SEND, null, emptyList(),
            ).isEmpty(),
        )
        assertTrue(
            ShareImportIntent.uriStrings(
                "android.intent.action.MAIN", "content://mail/cas.pdf", emptyList(),
            ).isEmpty(),
        )
        // Manifest + activity wiring trace.
        val manifest = journeySource("src/main/AndroidManifest.xml")
        assertTrue("android.intent.action.SEND_MULTIPLE" in manifest)
        assertTrue("application/pdf" in manifest)
        val main = journeySource(
            "src/main/java/com/homefolio/app/MainActivity.kt",
        )
        assertTrue("extractSharedImportUris" in main)
        assertTrue("state.importPickedFiles(sharedImportUris)" in main)
        assertTrue("locked != false" in main, "never import behind lock")
        assertFalse("EXTRA_TEXT" in main, "text shares import nothing")
    }
}
