package com.homefolio.ingest

import java.math.BigDecimal
import java.time.LocalDate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Synthetic cancelled-leg matching: a statement that reverses a
 * transaction an earlier statement already imported marks the
 * stored copy for removal, occurrence-aware and folio-scoped.
 */
class CancelledLegTest {

    private val isin = "INF000000001"
    private val date: LocalDate = LocalDate.of(2024, 6, 3)

    private fun leg(
        eventType: String = "PURCHASE",
        folio: String? = "XXXXXX4821",
        quantity: String = "100",
        amount: String = "10000",
        mfHash: String? = null,
    ) = CancelledLeg(
        accountKey = "AMC:hash",
        instrumentKey = isin,
        eventType = eventType,
        tradeDate = date,
        quantity = BigDecimal(quantity),
        amount = BigDecimal(amount),
        folioMasked = folio,
        panMasked = "XXXXX1234F",
        mfIdentityHash = mfHash,
    )

    private fun stored(
        id: String,
        type: TxType = TxType.PURCHASE,
        folio: String? = "••••••4821",
        amount: String? = "10005",
        charges: String? = "5",
        quantity: String = "100",
        mfHash: String? = null,
    ) = ExistingTransaction(
        id = id,
        source = SourceKind.CAMS_CAS,
        instrument = InstrumentRef(
            isin = isin, name = "Fund", folioMasked = folio,
        ),
        type = type,
        tradeDate = date,
        quantity = BigDecimal(quantity),
        amount = amount?.let { BigDecimal(it) },
        currency = "INR",
        accountMasked = folio,
        panMasked = "••••••1234",
        charges = charges?.let { BigDecimal(it) },
        mfIdentityHash = mfHash,
    )

    private fun emittedPurchase() = ParsedTransaction(
        source = SourceKind.CAMS_CAS,
        instrument = InstrumentRef(
            isin = isin, name = "Fund", folioMasked = "XXXXXX4821",
        ),
        type = TxType.PURCHASE,
        tradeDate = date,
        quantity = BigDecimal("100"),
        amount = BigDecimal("10000"),
        currency = "INR",
        panMasked = "XXXXX1234F",
    )

    private fun preview(
        transactions: List<ParsedTransaction> = emptyList(),
        cancelled: List<CancelledLeg>,
        existing: List<ExistingTransaction>,
    ) = buildPreview(
        ParseResult(
            source = SourceKind.CAMS_CAS,
            transactions = transactions,
            cancelled = cancelled,
        ),
        existing = existing,
    )

    @Test
    fun `cancelled purchase matches stored copy gross of charges`() {
        // Stored amount is gross + stamp duty; the leg prints gross.
        val result = preview(
            cancelled = listOf(leg(), leg(eventType = "TRANSFER_OUT")),
            existing = listOf(stored("ledger-1")),
        )
        assertEquals(1, result.cancelledRemovalCount)
        assertEquals("ledger-1", result.cancelledMatches.single().existingId)
        assertTrue(
            result.warnings.any { "committing will remove" in it },
            result.warnings.toString(),
        )
        val plan = buildCommitPlan(result, listOf(stored("ledger-1")))
        assertEquals(
            listOf("ledger-1"),
            plan.cancelledRemovals.map { it.id },
        )
        assertTrue(plan.blockers.isEmpty(), plan.blockers.toString())
    }

    @Test
    fun `cancelled reinvestment matches stored reinvestment and legacy purchase`() {
        // New stored form.
        val current = preview(
            cancelled = listOf(leg(eventType = "DIVIDEND_REINVEST")),
            existing = listOf(stored("ledger-1", type = TxType.DIVIDEND_REINVEST)),
        )
        assertEquals(1, current.cancelledRemovalCount)
        assertEquals("ledger-1", current.cancelledMatches.single().existingId)
        // Legacy stored form: before the marker, a reinvestment was
        // stored as a plain purchase and is indistinguishable.
        val legacy = preview(
            cancelled = listOf(leg(eventType = "DIVIDEND_REINVEST")),
            existing = listOf(stored("ledger-1", type = TxType.PURCHASE)),
        )
        assertEquals(1, legacy.cancelledRemovalCount)
        // The converse is exact: a cancelled purchase never explains
        // a stored reinvestment (oracle dedup keys differ).
        val converse = preview(
            cancelled = listOf(leg(eventType = "PURCHASE")),
            existing = listOf(stored("ledger-1", type = TxType.DIVIDEND_REINVEST)),
        )
        assertEquals(0, converse.cancelledRemovalCount)
    }

    @Test
    fun `identical twins keep the genuine copy`() {
        // One stored, one emitted by this statement, one cancelled:
        // the genuine copy is already explained; nothing is removed.
        val twin = preview(
            transactions = listOf(emittedPurchase()),
            cancelled = listOf(leg()),
            existing = listOf(stored("ledger-1")),
        )
        assertEquals(0, twin.cancelledRemovalCount)

        // Both twins stored, statement emits one and cancels one:
        // exactly the excess stored copy is removed.
        val bothStored = preview(
            transactions = listOf(emittedPurchase()),
            cancelled = listOf(leg()),
            existing = listOf(stored("ledger-1"), stored("ledger-2")),
        )
        assertEquals(1, bothStored.cancelledRemovalCount)
    }

    @Test
    fun `removal is folio scoped and needs folio evidence`() {
        val otherFolio = preview(
            cancelled = listOf(leg(folio = "XXXXXX9999")),
            existing = listOf(stored("ledger-1")),
        )
        assertEquals(0, otherFolio.cancelledRemovalCount)

        val noFolio = preview(
            cancelled = listOf(leg(folio = null)),
            existing = listOf(stored("ledger-1")),
        )
        assertEquals(0, noFolio.cancelledRemovalCount)
    }

    @Test
    fun `type groups exact and bonus segregation merger stored forms`() {
        // Purchase is not switch-in: exact groups.
        val switchInVsPurchase = preview(
            cancelled = listOf(leg(eventType = "SWITCH_IN")),
            existing = listOf(stored("ledger-1")),
        )
        assertEquals(0, switchInVsPurchase.cancelledRemovalCount)
        val switchIn = preview(
            cancelled = listOf(leg(eventType = "SWITCH_IN")),
            existing = listOf(
                stored("ledger-1", type = TxType.SWITCH_IN),
            ),
        )
        assertEquals(1, switchIn.cancelledRemovalCount)
        // BONUS leg matches stored nil-cost Buy form (amount 0).
        val bonus = preview(
            cancelled = listOf(leg(eventType = "BONUS", amount = "0")),
            existing = listOf(
                stored(
                    "ledger-2", type = TxType.PURCHASE,
                    amount = "0", charges = null,
                ),
            ),
        )
        assertEquals(1, bonus.cancelledRemovalCount)
        // SEGREGATION leg matches stored TransferIn form.
        val segregation = preview(
            cancelled = listOf(
                leg(eventType = "SEGREGATION", amount = "0"),
            ),
            existing = listOf(
                stored(
                    "ledger-3", type = TxType.TRANSFER_IN,
                    amount = null, charges = null,
                ),
            ),
        )
        assertEquals(1, segregation.cancelledRemovalCount)
        // SWITCH_IN_MERGER leg matches stored Buy/TransferIn forms.
        val mergerBuy = preview(
            cancelled = listOf(leg(eventType = "SWITCH_IN_MERGER")),
            existing = listOf(stored("ledger-4")),
        )
        assertEquals(1, mergerBuy.cancelledRemovalCount)
        val mergerTransfer = preview(
            cancelled = listOf(leg(eventType = "SWITCH_IN_MERGER")),
            existing = listOf(
                stored(
                    "ledger-5", type = TxType.TRANSFER_IN,
                    amount = "10000", charges = null,
                ),
            ),
        )
        assertEquals(1, mergerTransfer.cancelledRemovalCount)
    }

    @Test
    fun `amount equality required and hash scope`() {
        // Null stored amount never matches a non-zero leg.
        val nullAmount = preview(
            cancelled = listOf(leg(eventType = "TRANSFER_OUT")),
            existing = listOf(
                stored(
                    "ledger-9", type = TxType.TRANSFER_OUT,
                    amount = null, charges = null,
                ),
            ),
        )
        assertEquals(0, nullAmount.cancelledRemovalCount)
        // Account identity hash scope: same mask, different hash
        // (another AMC folio) never matches; agreeing suffix does.
        val wrongHash = preview(
            cancelled = listOf(leg(mfHash = "aaaa1111bbbb2222")),
            existing = listOf(stored("ledger-1", mfHash = "cccc3333")),
        )
        assertEquals(0, wrongHash.cancelledRemovalCount)
        val noHash = preview(
            cancelled = listOf(leg(mfHash = "aaaa1111bbbb2222")),
            existing = listOf(stored("ledger-1")),
        )
        assertEquals(0, noHash.cancelledRemovalCount)
        val rightHash = preview(
            cancelled = listOf(leg(mfHash = "aaaa1111bbbb2222")),
            existing = listOf(stored("ledger-1", mfHash = "aaaa1111")),
        )
        assertEquals(1, rightHash.cancelledRemovalCount)
    }

    @Test
    fun `oracle buy leg matches stored purchase copy`() {
        // Real parser legs carry oracle TXN_MAP vocabulary: a
        // cancelled SIP is a BUY leg, its stored copy reads back
        // as PURCHASE. The two must meet.
        val result = preview(
            cancelled = listOf(leg(eventType = "BUY")),
            existing = listOf(stored("ledger-1")),
        )
        assertEquals(1, result.cancelledRemovalCount)
        val redemption = preview(
            cancelled = listOf(leg(eventType = "SELL")),
            existing = listOf(
                stored(
                    "ledger-2", type = TxType.REDEMPTION,
                    amount = "9995", charges = "5",
                ),
            ),
        )
        assertEquals(1, redemption.cancelledRemovalCount)
    }

    @Test
    fun `remembered cancelled leg suppresses reimport resurrection`() {
        // Differential case cancelled_leg_removal_and_reimport:
        // statement B reversed the SIP and committed, so its
        // legs are remembered; statement A (still showing the
        // SIP) imported again classifies it Duplicate, never
        // New. Two statements remembering the same leg suppress
        // one copy (max per statement, not the sum), so a
        // genuine twin copy beyond the suppressed count imports.
        val memory = listOf(
            CancelledLegMemory("batch-b", listOf(leg(eventType = "BUY"))),
            CancelledLegMemory("batch-b2", listOf(leg(eventType = "BUY"))),
        )
        val reimport = buildPreview(
            ParseResult(
                SourceKind.CAMS_CAS,
                listOf(emittedPurchase()),
            ),
            existing = emptyList(),
            cancelledMemory = memory,
        )
        assertEquals(1, reimport.duplicateCount, reimport.transactions.toString())
        assertEquals(0, reimport.newCount)
        val plan = buildCommitPlan(reimport, emptyList())
        assertTrue(plan.entries.isEmpty())
        assertTrue(plan.blockers.isEmpty(), plan.blockers.toString())

        val twins = buildPreview(
            ParseResult(
                SourceKind.CAMS_CAS,
                listOf(emittedPurchase(), emittedPurchase()),
            ),
            existing = emptyList(),
            cancelledMemory = memory,
        )
        assertEquals(1, twins.duplicateCount, twins.transactions.toString())
        assertEquals(1, twins.newCount, twins.transactions.toString())

        // Another folio's identical SIP is not suppressed.
        val otherFolio = buildPreview(
            ParseResult(
                SourceKind.CAMS_CAS,
                listOf(
                    emittedPurchase().copy(
                        instrument = InstrumentRef(
                            isin = isin, name = "Fund",
                            folioMasked = "XXXXXX9999",
                        ),
                    ),
                ),
            ),
            existing = emptyList(),
            cancelledMemory = memory,
        )
        assertEquals(1, otherFolio.newCount)
    }

    @Test
    fun `stale cancelled target blocks the commit plan`() {
        val result = preview(
            cancelled = listOf(leg()),
            existing = listOf(stored("ledger-1")),
        )
        val plan = buildCommitPlan(result, listOf(stored("ledger-other")))
        assertTrue(plan.cancelledRemovals.isEmpty())
        assertTrue(
            plan.blockers.any { "cancels is no longer" in it },
            plan.blockers.toString(),
        )
    }

    @Test
    fun `raw mf types fold through txn map for memory and twins`() {
        // Incoming rows carry the raw casparser type in
        // mfRawType; remembered legs carry TXN_MAP vocabulary.
        // BONUS -> BUY/PURCHASE, GIFT_IN/TRANSMISSION_IN ->
        // TRANSFER_IN, GIFT_OUT/TRANSMISSION_OUT/
        // SWITCH_OUT_MERGER -> TRANSFER_OUT (cas_pdf.py:56-73).
        fun emitted(
            raw: String,
            type: TxType,
            amount: String,
        ) = emittedPurchase().copy(
            type = type,
            amount = BigDecimal(amount),
            rawFields = mapOf("mfRawType" to raw),
        )
        val cases = listOf(
            Triple("BONUS", TxType.CORPORATE_ACTION, "0") to
                leg(eventType = "BUY", amount = "0"),
            Triple("GIFT_IN", TxType.TRANSFER_IN, "10000") to
                leg(eventType = "TRANSFER_IN"),
            Triple("TRANSMISSION_IN", TxType.TRANSFER_IN, "10000") to
                leg(eventType = "TRANSFER_IN"),
            Triple("GIFT_OUT", TxType.TRANSFER_OUT, "10000") to
                leg(eventType = "TRANSFER_OUT"),
            Triple("TRANSMISSION_OUT", TxType.TRANSFER_OUT, "10000") to
                leg(eventType = "TRANSFER_OUT"),
            Triple("SWITCH_OUT_MERGER", TxType.TRANSFER_OUT, "10000") to
                leg(eventType = "TRANSFER_OUT"),
        )
        for ((rawCase, memoryLeg) in cases) {
            val (raw, type, amount) = rawCase
            val reimport = buildPreview(
                ParseResult(
                    SourceKind.CAMS_CAS,
                    listOf(emitted(raw, type, amount)),
                ),
                existing = emptyList(),
                cancelledMemory = listOf(
                    CancelledLegMemory("batch-b", listOf(memoryLeg)),
                ),
            )
            assertEquals(
                1, reimport.duplicateCount,
                "$raw must be suppressed by ${memoryLeg.eventType}: " +
                    reimport.transactions.toString(),
            )
            assertEquals(0, reimport.newCount, raw)
        }

        // Genuine emitted bonus explains a cancelled BUY twin:
        // one stored nil-cost copy, statement emits one bonus
        // and cancels one, nothing is removed.
        val bonusTwin = preview(
            transactions = listOf(
                emitted("BONUS", TxType.CORPORATE_ACTION, "0"),
            ),
            cancelled = listOf(leg(eventType = "BUY", amount = "0")),
            existing = listOf(
                stored(
                    "ledger-1", type = TxType.PURCHASE,
                    amount = "0", charges = null,
                ),
            ),
        )
        assertEquals(0, bonusTwin.cancelledRemovalCount)

        // DIVIDEND_REINVEST stays distinct: an emitted
        // reinvestment does not explain a cancelled purchase,
        // and a remembered reinvestment leg does not suppress
        // a purchase row (or the reverse).
        val reinvestTwin = preview(
            transactions = listOf(
                emitted(
                    "DIVIDEND_REINVEST",
                    TxType.DIVIDEND_REINVEST, "10000",
                ),
            ),
            cancelled = listOf(leg(eventType = "BUY")),
            existing = listOf(stored("ledger-1")),
        )
        assertEquals(1, reinvestTwin.cancelledRemovalCount)
        val reinvestMemory = buildPreview(
            ParseResult(
                SourceKind.CAMS_CAS, listOf(emittedPurchase()),
            ),
            existing = emptyList(),
            cancelledMemory = listOf(
                CancelledLegMemory(
                    "batch-b",
                    listOf(leg(eventType = "DIVIDEND_REINVEST")),
                ),
            ),
        )
        assertEquals(1, reinvestMemory.newCount)
    }

    @Test
    fun `cancelled memory max canonicalises hash mask and isin name`() {
        // Same leg remembered twice in different
        // representations: full hash + ISIN in one statement,
        // folio mask only + scheme name in another. The
        // suppressed count is the max (1), never the sum (2),
        // so a genuine twin copy still imports.
        val hashLeg = leg(
            eventType = "BUY", mfHash = "aaaa1111bbbb2222",
        )
        val maskNameLeg = leg(eventType = "BUY").copy(
            instrumentKey = "Fund",
            mfIdentityHash = null,
        )
        val twins = buildPreview(
            ParseResult(
                SourceKind.CAMS_CAS,
                listOf(
                    emittedPurchase().copy(
                        rawFields = mapOf(
                            "mfIdentityHash" to "aaaa1111bbbb2222",
                        ),
                    ),
                    emittedPurchase().copy(
                        rawFields = mapOf(
                            "mfIdentityHash" to "aaaa1111bbbb2222",
                        ),
                    ),
                ),
            ),
            existing = emptyList(),
            cancelledMemory = listOf(
                CancelledLegMemory("batch-b", listOf(hashLeg)),
                CancelledLegMemory("batch-c", listOf(maskNameLeg)),
            ),
        )
        assertEquals(1, twins.duplicateCount, twins.transactions.toString())
        assertEquals(1, twins.newCount, twins.transactions.toString())
    }

    @Test
    fun `undo token restores cancelled removals`() {
        val result = preview(
            cancelled = listOf(leg(eventType = "BUY")),
            existing = listOf(stored("ledger-1")),
        )
        val plan = buildCommitPlan(result, listOf(stored("ledger-1")))
        assertEquals(
            listOf("ledger-1"), plan.cancelledRemovals.map { it.id },
        )
        val token = undoTokenFor(plan, emptyList())
        assertEquals(
            listOf("ledger-1"), token.cancelledRemovals.map { it.id },
        )
        val undo = buildUndoPlan(token)
        assertEquals(listOf("ledger-1"), undo.restore.map { it.id })
        val reversalUndo = buildUndoPlan(
            token, UndoStrategy.APPEND_REVERSALS, plan,
        )
        assertEquals(
            listOf("ledger-1"), reversalUndo.restore.map { it.id },
        )
    }
}
