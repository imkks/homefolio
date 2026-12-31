package com.homefolio.ingest

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate

class PipelineTest {

    private fun buy(
        externalId: String? = "T1001",
        quantity: String = "10",
        price: String = "2500.50",
        amount: String = "25005.00",
    ) = ParsedTransaction(
        source = SourceKind.ZERODHA_TRADEBOOK,
        externalId = externalId,
        instrument = InstrumentRef(isin = "INE002A01018", symbol = "RELIANCE"),
        type = TxType.BUY,
        tradeDate = LocalDate.of(2024, 4, 1),
        quantity = BigDecimal(quantity),
        price = BigDecimal(price),
        amount = BigDecimal(amount),
        currency = "INR",
    )

    private fun existingFrom(tx: ParsedTransaction, id: String = "ledger-1") = ExistingTransaction(
        id = id,
        source = tx.source,
        externalId = tx.externalId,
        instrument = tx.instrument,
        type = tx.type,
        tradeDate = tx.tradeDate,
        quantity = tx.quantity,
        price = tx.price,
        amount = tx.amount,
        currency = tx.currency,
        accountMasked = tx.accountMasked,
        accountHash = tx.accountHash,
        panMasked = tx.panMasked,
        fingerprint = tx.fingerprint(),
    )

    private fun previewOf(
        transactions: List<ParsedTransaction>,
        existing: List<ExistingTransaction> = emptyList(),
    ) = buildPreview(
        ParseResult(SourceKind.ZERODHA_TRADEBOOK, transactions),
        fileName = "tradebook_${SYNTHETIC_PAN}.csv",
        existing = existing,
    )

    @Test
    fun `new duplicate by external id and fingerprint`() {
        val tx = buy()
        assertEquals(1, previewOf(listOf(tx)).newCount)

        val preview = previewOf(listOf(tx), existing = listOf(existingFrom(tx)))
        assertEquals(1, preview.duplicateCount)
        assertEquals(0, preview.newCount)
        // File name in preview is PAN-sanitised to the bullet form
        // (the X-mask form is PAN-shaped and trips ImportEntity).
        assertFalse(preview.fileName!!.contains(SYNTHETIC_PAN))
        assertTrue(preview.fileName!!.contains("••••••1234"))
    }

    @Test
    fun `same external id with different price is a conflict`() {
        val original = buy()
        val corrected = buy(price = "2400.00", amount = "24000.00")
        val preview = previewOf(listOf(corrected), existing = listOf(existingFrom(original)))
        assertEquals(1, preview.conflictCount)
        val conflict = preview.transactions.single().classification as Classification.Conflict
        assertTrue("price" in conflict.differingFields)
        assertTrue("amount" in conflict.differingFields)
    }

    @Test
    fun `near match without external id is a conflict, rounding is not`() {
        val original = buy(externalId = null)
        val corrected = buy(externalId = null, price = "2400.00", amount = "24000.00")
        assertEquals(
            1,
            previewOf(listOf(corrected), existing = listOf(existingFrom(original))).conflictCount,
        )
        // One paisa difference is within tolerance: not a conflict.
        val rounded = buy(externalId = null, amount = "25005.01")
        val preview = previewOf(listOf(rounded), existing = listOf(existingFrom(original)))
        assertEquals(0, preview.conflictCount)
    }

    @Test
    fun `zerodha twins both new duplicate inside batch classified for other sources`() {
        // Chavanni zerodha.py:838-861: identical twins get
        // occurrence_index 0/1 and preview.py:1301 duplicates a
        // copy only while occurrence < ledger copies, so with no
        // ledger copy both twins import — with distinct trade
        // ids and with none. A repeated trade_id never reaches
        // preview: the parser drops it (zerodha.py:767-772).
        val distinctIds = previewOf(
            listOf(buy(), buy(externalId = "T1002")),
        )
        assertEquals(2, distinctIds.newCount, distinctIds.transactions.toString())
        assertEquals(0, distinctIds.duplicateCount)
        val noIds = previewOf(
            listOf(buy(externalId = null), buy(externalId = null)),
        )
        assertEquals(2, noIds.newCount, noIds.transactions.toString())
        assertEquals(0, noIds.duplicateCount)

        // Batch-internal dedup still applies to other sources:
        // the same row listed twice is one new + one duplicate.
        val groww = buy().copy(source = SourceKind.GROWW)
        val preview = buildPreview(
            ParseResult(SourceKind.GROWW, listOf(groww, groww.copy())),
        )
        assertEquals(1, preview.newCount)
        assertEquals(1, preview.duplicateCount)
        val duplicate = preview.transactions[1].classification as Classification.Duplicate
        assertEquals("batch:0", duplicate.existingId)
    }

    @Test
    fun `fingerprint ignores bigdecimal scale`() {
        assertEquals(
            buy(quantity = "10", price = "2500.5").fingerprint(),
            buy(quantity = "10.00", price = "2500.50").fingerprint(),
        )
    }

    @Test
    fun `commit plan imports new, skips duplicates and unresolved conflicts`() {
        val existingTx = buy()
        val corrected = buy(price = "2400.00", amount = "24000.00")
        val fresh = buy(externalId = "T2002", quantity = "3", price = "100.00", amount = "300.00")
            .copy(tradeDate = LocalDate.of(2024, 4, 2))
        val preview = previewOf(
            listOf(existingTx, corrected, fresh),
            existing = listOf(existingFrom(existingTx)),
        )
        // Row 0 duplicate of the ledger row. That reserves the
        // ledger row (Chavanni preview.py:1075 reserved_ids), so
        // row 1 — the corrected copy in the same file — cannot also
        // claim it as a conflict: it is the extra occurrence (New,
        // visible in review), and row 2 is new.
        assertEquals(1, preview.duplicateCount)
        assertEquals(0, preview.conflictCount)
        assertEquals(2, preview.newCount)
        val plan = buildCommitPlan(preview, existing = listOf(existingFrom(existingTx))) { "commit-1" }
        assertEquals("commit-1", plan.commitId)
        assertEquals(listOf(1, 2), plan.entries.map { it.previewIndex })
        assertEquals(1, plan.skipped.size)
    }

    @Test
    fun `conflict resolutions import-as-new and replace-existing`() {
        val original = buy()
        val corrected = buy(price = "2400.00", amount = "24000.00")
        val existing = listOf(existingFrom(original))
        val preview = previewOf(listOf(corrected), existing = existing)

        val importAsNew = buildCommitPlan(
            preview, existing,
            CommitOptions(conflictResolutions = mapOf(0 to ConflictResolution.IMPORT_AS_NEW)),
        ) { "c1" }
        assertEquals(PlannedAction.Insert, importAsNew.entries.single().action)
        assertTrue(importAsNew.replacedSnapshots.isEmpty())

        val replace = buildCommitPlan(
            preview, existing,
            CommitOptions(conflictResolutions = mapOf(0 to ConflictResolution.REPLACE_EXISTING)),
        ) { "c2" }
        assertEquals(PlannedAction.Replace("ledger-1"), replace.entries.single().action)
        assertEquals(1, replace.replacedSnapshots.size)
        assertEquals("ledger-1", replace.replacedSnapshots.single().id)
    }

    @Test
    fun `undo delete-and-restore and append-reversals`() {
        val original = buy()
        val corrected = buy(price = "2400.00", amount = "24000.00")
        val existing = listOf(existingFrom(original))
        val preview = previewOf(listOf(corrected), existing = existing)
        val plan = buildCommitPlan(
            preview, existing,
            CommitOptions(conflictResolutions = mapOf(0 to ConflictResolution.REPLACE_EXISTING)),
        ) { "commit-9" }
        val token = undoTokenFor(plan, insertedIds = listOf("ledger-2"))
        assertEquals("commit-9", token.commitId)
        assertEquals(1, token.insertedFingerprints.size)

        val deleteUndo = buildUndoPlan(token)
        assertEquals(listOf("ledger-2"), deleteUndo.deleteIds)
        assertEquals(listOf("ledger-1"), deleteUndo.restore.map { it.id })

        val reversalUndo = buildUndoPlan(token, UndoStrategy.APPEND_REVERSALS, plan)
        val reversal = reversalUndo.reversals.single()
        assertEquals(TxType.SELL, reversal.type) // BUY reversed
        assertTrue(reversal.externalId!!.startsWith("undo:commit-9:"))
        assertEquals(listOf("ledger-1"), reversalUndo.restore.map { it.id })
    }

    @Test
    fun `blocked plan mints no undo token and twin reversals are distinct`() {
        val settled = Classification.Settled(
            settledQuantity = BigDecimal("6"),
            remainderQuantity = BigDecimal("4"),
            allocations = emptyList(),
            reason = "partly settles",
        )
        val blocked = buildCommitPlan(
            ImportPreview(
                source = SourceKind.CDSL_CAS,
                transactions = listOf(
                    ClassifiedTransaction(
                        0,
                        buy().copy(
                            source = SourceKind.CDSL_CAS,
                            type = TxType.TRANSFER_IN,
                        ),
                        settled,
                    ),
                ),
            ),
        ) { "c-blocked" }
        assertTrue(blocked.blockers.isNotEmpty())
        assertTrue(
            runCatching { undoTokenFor(blocked, emptyList()) }.isFailure,
        )

        // Build the twin-entry plan directly: two identical
        // entries' reversal legs must not share an external id.
        val tx = buy()
        val twinPlan = CommitPlan(
            commitId = "c-twins",
            source = SourceKind.ZERODHA_TRADEBOOK,
            fileName = null,
            entries = listOf(
                PlannedEntry(0, tx, PlannedAction.Insert),
                PlannedEntry(1, tx.copy(), PlannedAction.Insert),
            ),
            skipped = emptyList(),
            holdings = emptyList(),
            replacedSnapshots = emptyList(),
        )
        val undo = buildUndoPlan(
            undoTokenFor(twinPlan, listOf("l1", "l2")),
            UndoStrategy.APPEND_REVERSALS,
            twinPlan,
        )
        assertEquals(2, undo.reversals.size)
        assertEquals(
            2, undo.reversals.map { it.externalId }.distinct().size,
        )
    }

    @Test
    fun `dividend has no automatic reversal and warns`() {
        val dividend = buy().copy(type = TxType.DIVIDEND, externalId = "D1")
        val preview = previewOf(listOf(dividend))
        val plan = buildCommitPlan(preview) { "commit-div" }
        val token = undoTokenFor(plan, listOf("ledger-div"))
        val undo = buildUndoPlan(token, UndoStrategy.APPEND_REVERSALS, plan)
        assertTrue(undo.reversals.isEmpty())
        assertTrue(undo.warnings.any { "no automatic reversal" in it })
    }

    @Test
    fun `excluded rows and forced duplicates in commit options`() {
        val tx = buy()
        val preview = previewOf(listOf(tx, tx.copy(externalId = "T9999", tradeDate = LocalDate.of(2024, 5, 1))))
        val plan = buildCommitPlan(
            preview,
            options = CommitOptions(excludedIndexes = setOf(1)),
        ) { "c-excl" }
        assertEquals(1, plan.entries.size)
        assertTrue(plan.skipped.any { "Excluded" in it.reason })

        val duplicatePreview = previewOf(listOf(tx), existing = listOf(existingFrom(tx)))
        val forced = buildCommitPlan(
            duplicatePreview,
            options = CommitOptions(includeDuplicates = true),
        ) { "c-force" }
        assertEquals(1, forced.entries.size)
    }

    @Test
    fun `near match treats buy and purchase as equivalent types for conflict detection`() {
        val existing = existingFrom(buy(externalId = null)).copy(
            type = TxType.PURCHASE,
            fingerprint = "0".repeat(64),
        )
        val correctedBrokerBuy = buy(externalId = null, price = "2400.00", amount = "24000.00")
        val preview = previewOf(listOf(correctedBrokerBuy), existing = listOf(existing))
        assertEquals(1, preview.conflictCount)
        val conflict = preview.transactions.single().classification as Classification.Conflict
        assertFalse("type" in conflict.differingFields)
        assertTrue("amount" in conflict.differingFields)
    }

    @Test
    fun `global assignment does not let early row steal later rows only candidate`() {
        // Row A conflicts with both ledger rows; row B is a near
        // duplicate of ledger-1 (and only a conflict against
        // ledger-2). Greedy first-fit gave A->ledger-1 and B a
        // conflict; global assignment must give B the duplicate
        // pairing and A the other ledger row.
        val ledger1 = existingFrom(
            buy(externalId = null, quantity = "10", price = "100", amount = "1000"),
            id = "ledger-1",
        ).copy(fingerprint = "1".repeat(64))
        val ledger2 = existingFrom(
            buy(externalId = null, quantity = "10", price = "200", amount = "2000"),
            id = "ledger-2",
        ).copy(fingerprint = "2".repeat(64))
        val rowA = buy(externalId = null, quantity = "10", price = "150", amount = "1500")
        val rowB = buy(externalId = null, quantity = "10", price = "100", amount = "1000")
            .copy(amount = BigDecimal("1000"))
        // B is identical in material fields to ledger-1 but from
        // another source, so it is a near duplicate of ledger-1
        // only if fingerprint differs; force that via source.
        val rowB2 = rowB.copy(source = SourceKind.GROWW)
        val preview = buildPreview(
            ParseResult(SourceKind.ZERODHA_TRADEBOOK, listOf(rowA, rowB2)),
            existing = listOf(ledger1, ledger2),
        )
        assertEquals(0, preview.newCount, preview.transactions.toString())
        assertEquals(1, preview.duplicateCount)
        assertEquals(1, preview.conflictCount)
        val duplicate = preview.transactions[1].classification
            as Classification.Duplicate
        assertEquals("ledger-1", duplicate.existingId)
    }

    @Test
    fun `exact duplicate reserved first corrected copy is extra occurrence`() {
        // Chavanni preview.py:1075-1123: exact duplicates reserve
        // their ledger row and reserved rows are excluded from the
        // clash pool entirely, conflicts included. One stored row
        // explains at most one file row, so the corrected copy in
        // the same file is New (the extra occurrence), whichever
        // order the file lists the two copies in.
        val original = buy()
        val corrected = buy(price = "2400.00", amount = "24000.00")
        for (rows in listOf(
            listOf(corrected, original),
            listOf(original, corrected),
        )) {
            val preview = previewOf(
                rows,
                existing = listOf(existingFrom(original)),
            )
            assertEquals(1, preview.duplicateCount, preview.transactions.toString())
            assertEquals(0, preview.conflictCount, preview.transactions.toString())
            assertEquals(1, preview.newCount, preview.transactions.toString())
        }
    }

    @Test
    fun `occurrence counting copies against ledger copies`() {
        // Zerodha occurrence copies (no trade id, so the parser
        // keeps all three: zerodha.py:838-861 occurrence 0/1/2):
        // a copy duplicates only while its occurrence is below
        // the ledger copy count (preview.py:1301). Extra copies
        // are genuine twin trades, never batch duplicates.
        val tx = buy(externalId = null)
        // Three copies against one ledger copy: one duplicate
        // of the ledger, two new extra occurrences.
        val threeVsOne = previewOf(
            listOf(tx, tx.copy(), tx.copy()),
            existing = listOf(existingFrom(tx)),
        )
        assertEquals(1, threeVsOne.duplicateCount, threeVsOne.transactions.toString())
        assertEquals(2, threeVsOne.newCount, threeVsOne.transactions.toString())
        val dupTargets = threeVsOne.transactions
            .mapNotNull {
                (it.classification as? Classification.Duplicate)?.existingId
            }
        assertEquals(listOf("ledger-1"), dupTargets)

        // Three copies, no ledger copy: all three import.
        val threeVsNone = previewOf(listOf(tx, tx.copy(), tx.copy()))
        assertEquals(3, threeVsNone.newCount, threeVsNone.transactions.toString())
        assertEquals(0, threeVsNone.duplicateCount)

        // Three copies against two ledger copies: two duplicates
        // of the ledger, one new.
        val threeVsTwo = previewOf(
            listOf(tx, tx.copy(), tx.copy()),
            existing = listOf(
                existingFrom(tx),
                existingFrom(tx, id = "ledger-2"),
            ),
        )
        assertEquals(2, threeVsTwo.duplicateCount)
        assertEquals(1, threeVsTwo.newCount)

        // Other sources keep batch occurrence counting: three
        // copies against one ledger copy are one duplicate of
        // the ledger, one new extra occurrence, one duplicate
        // of that new row (a duplicate row never explains the
        // next copy — the ParserSweepTest failure: 2 duplicates,
        // 0 new); with no ledger copy both extras duplicate the
        // one row that will insert.
        val groww = buy().copy(source = SourceKind.GROWW)
        fun growwPreview(existing: List<ExistingTransaction>) = buildPreview(
            ParseResult(
                SourceKind.GROWW,
                listOf(groww, groww.copy(), groww.copy()),
            ),
            existing = existing,
        )
        val growwVsOne = growwPreview(listOf(existingFrom(groww)))
        assertEquals(2, growwVsOne.duplicateCount, growwVsOne.transactions.toString())
        assertEquals(1, growwVsOne.newCount, growwVsOne.transactions.toString())
        assertEquals(
            listOf("ledger-1", "batch:1"),
            growwVsOne.transactions.mapNotNull {
                (it.classification as? Classification.Duplicate)?.existingId
            },
        )
        val growwVsNone = growwPreview(emptyList())
        assertEquals(1, growwVsNone.newCount)
        assertEquals(2, growwVsNone.duplicateCount)
        assertTrue(
            growwVsNone.transactions.drop(1).all {
                (it.classification as? Classification.Duplicate)
                    ?.existingId == "batch:0"
            },
            growwVsNone.transactions.toString(),
        )
    }

    @Test
    fun `batch internal corrected copy conflicts with earlier new row`() {
        // Zerodha: a corrected copy sharing the trade_id is
        // dropped by the parser (zerodha.py:767-772); with a
        // distinct trade id it is a second execution, so both
        // rows import and neither conflicts with the other.
        val zerodha = previewOf(
            listOf(
                buy(),
                buy(
                    externalId = "T1002",
                    price = "2400.00", amount = "24000.00",
                ),
            ),
        )
        assertEquals(2, zerodha.newCount, zerodha.transactions.toString())
        assertEquals(0, zerodha.conflictCount)

        // Other sources: the corrected copy conflicts with the
        // earlier new row in the same file.
        val original = buy().copy(source = SourceKind.GROWW)
        val corrected = buy(price = "2400.00", amount = "24000.00")
            .copy(source = SourceKind.GROWW)
        val preview = buildPreview(
            ParseResult(SourceKind.GROWW, listOf(original, corrected)),
        )
        assertEquals(1, preview.newCount)
        assertEquals(1, preview.conflictCount)
        val conflict = preview.transactions[1].classification
            as Classification.Conflict
        assertEquals("batch:0", conflict.existingId)
        // Replace supersedes the earlier row; only the corrected
        // copy inserts.
        val plan = buildCommitPlan(
            preview,
            options = CommitOptions(
                conflictResolutions = mapOf(
                    1 to ConflictResolution.REPLACE_EXISTING,
                ),
            ),
        ) { "c-batch-replace" }
        assertEquals(listOf(1), plan.entries.map { it.previewIndex })
        assertEquals(setOf(0), plan.supersededIndexes)
        assertTrue(plan.blockers.isEmpty(), plan.blockers.toString())
    }

    @Test
    fun `replace is one to one and stale target blocks instead of inserting`() {
        val original = buy()
        val corrected = buy(price = "2400.00", amount = "24000.00")
        val corrected2 = buy(price = "2300.00", amount = "23000.00")
        val existing = listOf(existingFrom(original))
        val conflict = Classification.Conflict(
            "ledger-1", listOf("price", "amount"), "differs",
        )
        val preview = ImportPreview(
            source = SourceKind.ZERODHA_TRADEBOOK,
            transactions = listOf(
                ClassifiedTransaction(0, corrected, conflict),
                ClassifiedTransaction(1, corrected2, conflict),
            ),
        )
        val plan = buildCommitPlan(
            preview, existing,
            CommitOptions(
                conflictResolutions = mapOf(
                    0 to ConflictResolution.REPLACE_EXISTING,
                    1 to ConflictResolution.REPLACE_EXISTING,
                ),
            ),
        ) { "c-replace" }
        assertEquals(1, plan.entries.count {
            it.action is PlannedAction.Replace
        })
        assertEquals(1, plan.replacedSnapshots.size)
        assertTrue(plan.blockers.any { "twice" in it }, plan.blockers.toString())

        // Target left the ledger since preview: blocker, no insert.
        val stale = buildCommitPlan(
            previewOf(listOf(corrected), existing = existing),
            existing = emptyList(),
            options = CommitOptions(
                conflictResolutions = mapOf(
                    0 to ConflictResolution.REPLACE_EXISTING,
                ),
            ),
        ) { "c-stale" }
        assertTrue(stale.entries.isEmpty())
        assertTrue(stale.blockers.any { "no longer there" in it })
    }

    @Test
    fun `commit blockers name unanswered remainder and stale new row`() {
        val settled = Classification.Settled(
            settledQuantity = BigDecimal("6"),
            remainderQuantity = BigDecimal("4"),
            allocations = emptyList(),
            reason = "partly settles",
        )
        val preview = ImportPreview(
            source = SourceKind.CDSL_CAS,
            transactions = listOf(
                ClassifiedTransaction(
                    0,
                    buy().copy(
                        source = SourceKind.CDSL_CAS,
                        type = TxType.TRANSFER_IN,
                    ),
                    settled,
                ),
            ),
        )
        assertTrue(
            commitBlockers(preview).any { "Add or Skip" in it },
        )
        assertTrue(
            commitBlockers(
                preview,
                options = CommitOptions(excludedIndexes = setOf(0)),
            ).isEmpty(),
        )
        assertTrue(
            commitBlockers(
                preview,
                options = CommitOptions(includeSettledRemainder = true),
            ).isEmpty(),
        )

        // A row that was New at preview but matches a ledger row
        // added since blocks; preview again.
        val fresh = buy(externalId = null)
        val newPreview = previewOf(listOf(fresh))
        val blockers = commitBlockers(
            newPreview,
            existing = listOf(existingFrom(fresh)),
        )
        assertTrue(blockers.any { "added since" in it }, blockers.toString())
    }

    @Test
    fun `filename pan mask does not trip import entity guard`() {
        val preview = previewOf(listOf(buy()))
        val name = preview.fileName!!
        assertFalse(name.contains(SYNTHETIC_PAN))
        // The X-mask form is itself PAN-shaped and tripped the
        // ImportEntity file_name_sanitised guard.
        assertFalse(
            Regex("""\b[A-Z]{5}[0-9]{4}[A-Z]\b""")
                .containsMatchIn(name.uppercase()),
            name,
        )
        assertTrue(name.contains("••••••1234"), name)
        assertEquals(name, sanitizedImportFileName("tradebook_${SYNTHETIC_PAN}.csv"))
    }

    @Test
    fun `cross source mf purchase conflicts only when incoming file names pan`() {
        // Differential case cross_source_zerodha_mf_then_cas
        // (oracle common.py _cross_source_conflicts): the same MF
        // purchase in a Zerodha MF tradebook, then in a CAMS CAS
        // naming the PAN, is a conflict in another account — not
        // a second import. Reverse order (tradebook naming no
        // PAN after the CAS) stays New: oracle asymmetry.
        val zerodhaRow = ParsedTransaction(
            source = SourceKind.ZERODHA_TRADEBOOK,
            externalId = "777",
            instrument = InstrumentRef(
                isin = "INF879O01027", symbol = "PPFCF",
            ),
            type = TxType.BUY,
            tradeDate = LocalDate.of(2026, 3, 5),
            quantity = BigDecimal("40"),
            price = BigDecimal("125.00"),
            amount = BigDecimal("5000.00"),
            currency = "INR",
            accountMasked = "XXX1234",
        )
        val casRow = ParsedTransaction(
            source = SourceKind.CAMS_CAS,
            instrument = InstrumentRef(
                isin = "INF879O01027",
                name = "Parag Parikh Flexi Cap Fund",
                folioMasked = "XXXXXX3847",
            ),
            type = TxType.PURCHASE,
            tradeDate = LocalDate.of(2026, 3, 5),
            quantity = BigDecimal("40"),
            price = BigDecimal("125"),
            amount = BigDecimal("5000"),
            currency = "INR",
            accountMasked = "XXXXXX3847",
            panMasked = "XXXXX1234F",
            rawFields = mapOf("balance" to "40.000"),
        )
        // Stored Zerodha row carries its account owner's
        // masked PAN (existingTransactions derives it from the
        // account), even though the tradebook named none:
        // oracle cross-source keys on a.owner_pan exactly.
        val casAfterZerodha = buildPreview(
            ParseResult(SourceKind.CAMS_CAS, listOf(casRow)),
            existing = listOf(
                existingFrom(zerodhaRow)
                    .copy(panMasked = "••••••1234"),
            ),
        )
        assertEquals(
            1, casAfterZerodha.conflictCount,
            casAfterZerodha.transactions.toString(),
        )
        assertEquals(0, casAfterZerodha.newCount)

        val zerodhaAfterCas = buildPreview(
            ParseResult(
                SourceKind.ZERODHA_TRADEBOOK, listOf(zerodhaRow),
            ),
            existing = listOf(existingFrom(casRow)),
        )
        assertEquals(
            1, zerodhaAfterCas.newCount,
            zerodhaAfterCas.transactions.toString(),
        )
        assertEquals(0, zerodhaAfterCas.conflictCount)
    }

    @Test
    fun `already imported file short circuits preview and commit`() {
        // Oracle preview.py:834 / commit.py:724: same hash +
        // parser version committed => already_imported, rows
        // duplicate, commit inserts nothing even when a row
        // would otherwise be new or a conflict answer says
        // import. A parser-version change re-reads the file.
        val tx = buy()
        val hash = "a".repeat(64)
        val committed = setOf(
            FileImportKey(hash, INGEST_PARSER_VERSION),
        )
        val preview = buildPreview(
            ParseResult(SourceKind.ZERODHA_TRADEBOOK, listOf(tx)),
            fileHash = hash,
            committedFileKeys = committed,
        )
        assertTrue(preview.alreadyImported)
        assertEquals(1, preview.duplicateCount)
        assertEquals(0, preview.newCount)
        val plan = buildCommitPlan(
            preview,
            options = CommitOptions(includeDuplicates = true),
        ) { "c-already" }
        assertTrue(plan.alreadyImported)
        assertTrue(plan.entries.isEmpty())
        assertTrue(plan.holdings.isEmpty())
        assertTrue(plan.blockers.isEmpty())

        val newParser = buildPreview(
            ParseResult(SourceKind.ZERODHA_TRADEBOOK, listOf(tx)),
            fileHash = hash,
            parserVersion = "next",
            committedFileKeys = committed,
        )
        assertFalse(newParser.alreadyImported)
        assertEquals(1, newParser.newCount)

        val forced = buildPreview(
            ParseResult(SourceKind.ZERODHA_TRADEBOOK, listOf(tx)),
            fileHash = hash,
            committedFileKeys = committed,
            forceReparse = true,
        )
        assertFalse(forced.alreadyImported)
    }

    @Test
    fun `bullet and x mask pan are same holder for dedup`() {
        val original = buy(externalId = null).copy(panMasked = "XXXXX1234F")
        val incoming = buy(externalId = null).copy(
            source = SourceKind.GROWW,
            panMasked = "••••••1234",
        )
        val preview = buildPreview(
            ParseResult(SourceKind.GROWW, listOf(incoming)),
            existing = listOf(
                existingFrom(original).copy(
                    panMasked = "XXXXX1234F",
                    fingerprint = "3".repeat(64),
                ),
            ),
        )
        assertEquals(1, preview.duplicateCount, preview.transactions.toString())

        // A different final letter is a different holder.
        val other = incoming.copy(panMasked = "XXXXX1234K")
        val otherPreview = buildPreview(
            ParseResult(SourceKind.GROWW, listOf(other)),
            existing = listOf(
                existingFrom(original).copy(
                    panMasked = "XXXXX1234F",
                    fingerprint = "3".repeat(64),
                ),
            ),
        )
        assertEquals(1, otherPreview.newCount)
    }

    @Test
    fun `pan gate scopes legacy fallthroughs to own account`() {
        // Same-date amount-differs and 1-2 day date-shift in a
        // proven other folio, with no PAN proof, are New:
        // oracle cross-source only with effective PAN
        // (preview.py:1443-1461), own-account otherwise.
        val storedOtherFolio = existingFrom(
            buy(externalId = null).copy(
                accountMasked = "XXXXXX9999",
            ),
        ).copy(fingerprint = "4".repeat(64))
        val incoming = buy(
            externalId = null, price = "2400", amount = "24000",
        ).copy(accountMasked = "XXXXXX4821")
        val amountDiffers = previewOf(
            listOf(incoming), existing = listOf(storedOtherFolio),
        )
        assertEquals(1, amountDiffers.newCount, amountDiffers.transactions.toString())
        assertEquals(0, amountDiffers.conflictCount)

        val shifted = incoming.copy(
            tradeDate = LocalDate.of(2024, 4, 2),
            price = BigDecimal("2500.50"),
            amount = BigDecimal("25005.00"),
            source = SourceKind.GROWW,
        )
        val dateShift = buildPreview(
            ParseResult(SourceKind.GROWW, listOf(shifted)),
            existing = listOf(storedOtherFolio),
        )
        assertEquals(1, dateShift.newCount, dateShift.transactions.toString())

        // Own account, different source, date shift: conflict.
        val ownShift = buildPreview(
            ParseResult(SourceKind.GROWW, listOf(shifted)),
            existing = listOf(
                storedOtherFolio.copy(accountMasked = "XXXXXX4821"),
            ),
        )
        assertEquals(1, ownShift.conflictCount, ownShift.transactions.toString())
    }

    @Test
    fun `cross source needs candidate owner pan and other account proof`() {
        val casRow = ParsedTransaction(
            source = SourceKind.CAMS_CAS,
            instrument = InstrumentRef(
                isin = "INF879O01027", folioMasked = "XXXXXX3847",
            ),
            type = TxType.PURCHASE,
            tradeDate = LocalDate.of(2026, 3, 5),
            quantity = BigDecimal("40"),
            price = BigDecimal("125"),
            amount = BigDecimal("5000"),
            currency = "INR",
            accountMasked = "XXXXXX3847",
            panMasked = "XXXXX1234F",
        )
        fun candidate(
            account: String?,
            pan: String?,
            openingOnly: Boolean = false,
            amount: String? = "5000",
            type: TxType = TxType.BUY,
        ) = ExistingTransaction(
            id = "ledger-1",
            source = SourceKind.ZERODHA_TRADEBOOK,
            instrument = InstrumentRef(isin = "INF879O01027"),
            type = type,
            tradeDate = LocalDate.of(2026, 3, 5),
            quantity = BigDecimal("40"),
            price = BigDecimal("125"),
            amount = amount?.let { BigDecimal(it) },
            currency = "INR",
            accountMasked = account,
            panMasked = pan,
            fingerprint = "5".repeat(64),
            openingOnly = openingOnly,
        )
        fun previewAgainst(c: ExistingTransaction) = buildPreview(
            ParseResult(SourceKind.CAMS_CAS, listOf(casRow)),
            existing = listOf(c),
        )
        // Proven other account + exact owner PAN: conflict.
        assertEquals(
            1, previewAgainst(candidate("XXX1234", "••••••1234"))
                .conflictCount,
        )
        // Unknown candidate PAN never passes cross-source.
        val unknownPan = previewAgainst(candidate("XXX1234", null))
        assertEquals(1, unknownPan.newCount, unknownPan.transactions.toString())
        // Null account candidate is not proof of another
        // account: no cross-source conflict (it may still
        // near-match as own-or-unknown, here a duplicate).
        val nullAccount = previewAgainst(
            candidate(null, "••••••1234"),
        )
        assertEquals(0, nullAccount.conflictCount)
        // Opening-only candidate excluded from cross-source.
        val opening = previewAgainst(
            candidate("XXX1234", "••••••1234", openingOnly = true),
        )
        assertEquals(1, opening.newCount, opening.transactions.toString())
        // Null stored amount closes as zero (oracle zero rule).
        assertEquals(
            1, previewAgainst(
                candidate("XXX1234", "••••••1234", amount = null),
            ).conflictCount,
        )
        // Segregation is acquisition-side: a segregation row
        // in another folio clashes with a stored purchase.
        val segregation = casRow.copy(
            type = TxType.CORPORATE_ACTION,
            amount = BigDecimal.ZERO,
            rawFields = mapOf("mfRawType" to "SEGREGATION"),
        )
        val segregationPreview = buildPreview(
            ParseResult(SourceKind.CAMS_CAS, listOf(segregation)),
            existing = listOf(candidate("XXX1234", "••••••1234")),
        )
        assertEquals(
            1, segregationPreview.conflictCount,
            segregationPreview.transactions.toString(),
        )
    }

    @Test
    fun `effective pan derives from existing account owner`() {
        // Incoming Zerodha row names no PAN, but its account
        // is already known and owned; that owner PAN is the
        // effective PAN, so the CAS folio copy clashes
        // cross-source (accounts.py effective_pan).
        val incoming = ParsedTransaction(
            source = SourceKind.ZERODHA_TRADEBOOK,
            instrument = InstrumentRef(isin = "INF879O01027"),
            type = TxType.BUY,
            tradeDate = LocalDate.of(2026, 3, 5),
            quantity = BigDecimal("40"),
            price = BigDecimal("125"),
            amount = BigDecimal("5000"),
            currency = "INR",
            accountMasked = "XXX1234",
        )
        val ownAccountRow = ExistingTransaction(
            id = "ledger-own",
            source = SourceKind.ZERODHA_TRADEBOOK,
            instrument = InstrumentRef(isin = "INE002A01018"),
            type = TxType.BUY,
            tradeDate = LocalDate.of(2026, 2, 5),
            quantity = BigDecimal("10"),
            amount = BigDecimal("25000"),
            currency = "INR",
            accountMasked = "XXX1234",
            panMasked = "••••••1234",
            fingerprint = "6".repeat(64),
        )
        val folioCopy = ExistingTransaction(
            id = "ledger-folio",
            source = SourceKind.CAMS_CAS,
            instrument = InstrumentRef(
                isin = "INF879O01027", folioMasked = "XXXXXX3847",
            ),
            type = TxType.PURCHASE,
            tradeDate = LocalDate.of(2026, 3, 5),
            quantity = BigDecimal("40"),
            price = BigDecimal("125"),
            amount = BigDecimal("5000"),
            currency = "INR",
            accountMasked = "XXXXXX3847",
            panMasked = "••••••1234",
            fingerprint = "7".repeat(64),
        )
        val preview = buildPreview(
            ParseResult(SourceKind.ZERODHA_TRADEBOOK, listOf(incoming)),
            existing = listOf(ownAccountRow, folioCopy),
        )
        assertEquals(1, preview.conflictCount, preview.transactions.toString())
        assertEquals(
            "ledger-folio",
            (preview.transactions.single().classification
                as Classification.Conflict).existingId,
        )
        // Without the known own-account row there is no
        // effective PAN and no clash.
        val unknown = buildPreview(
            ParseResult(SourceKind.ZERODHA_TRADEBOOK, listOf(incoming)),
            existing = listOf(folioCopy),
        )
        assertEquals(1, unknown.newCount, unknown.transactions.toString())
    }
}
