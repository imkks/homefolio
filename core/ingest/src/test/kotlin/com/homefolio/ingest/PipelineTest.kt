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
        // File name in preview is PAN-sanitised.
        assertFalse(preview.fileName!!.contains(SYNTHETIC_PAN))
        assertTrue(preview.fileName!!.contains(SYNTHETIC_PAN_MASKED))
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
    fun `duplicate inside the same batch is classified`() {
        val tx = buy()
        val preview = previewOf(listOf(tx, tx.copy()))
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
        // Row 0 duplicate, row 1 conflict (same external id), row 2 new.
        val plan = buildCommitPlan(preview, existing = listOf(existingFrom(existingTx))) { "commit-1" }
        assertEquals("commit-1", plan.commitId)
        assertEquals(1, plan.entries.size)
        assertEquals(2, plan.entries.single().previewIndex)
        assertEquals(2, plan.skipped.size)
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
}
