package com.homefolio.app.data.importing

import com.homefolio.app.data.mapper.ImportIdentityResolver
import com.homefolio.app.data.mapper.MappingContext
import com.homefolio.app.data.model.PortfolioData
import com.homefolio.app.data.repository.ImportCommitOptions
import com.homefolio.app.data.repository.InMemoryImportRepository
import com.homefolio.app.data.repository.InMemoryPortfolioDataSource
import com.homefolio.ingest.Classification
import com.homefolio.ingest.ClassifiedTransaction
import com.homefolio.ingest.ImportPreview
import com.homefolio.ingest.InstrumentRef
import com.homefolio.ingest.ParsedHolding
import com.homefolio.ingest.ParsedTransaction
import com.homefolio.ingest.SourceKind
import com.homefolio.ingest.TxType
import com.homefolio.model.Account
import com.homefolio.model.AccountType
import com.homefolio.model.AssetClass
import com.homefolio.model.Buy
import com.homefolio.model.EventMeta
import com.homefolio.model.EventSource
import com.homefolio.model.Instrument
import com.homefolio.model.Money
import com.homefolio.model.Person
import com.homefolio.model.Reversal
import com.homefolio.model.Split
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ImportReviewDecisionsTest {

    private val instrumentRef = InstrumentRef(
        isin = "INF204K01UN5",
        name = "Parag Parikh Flexi Cap Fund",
    )

    private fun tx(
        quantity: String? = "100",
        amount: String? = "10000",
        type: TxType? = TxType.PURCHASE,
        date: LocalDate? = LocalDate.of(2026, 12, 1),
    ) = ParsedTransaction(
        source = SourceKind.CAMS_CAS,
        instrument = instrumentRef,
        type = type,
        tradeDate = date,
        quantity = quantity?.let { BigDecimal(it) },
        amount = amount?.let { BigDecimal(it) },
    )

    private fun previewOf(
        vararg rows: Pair<ParsedTransaction, Classification>,
        holdings: List<ParsedHolding> = emptyList(),
    ) = ImportPreview(
        source = SourceKind.CAMS_CAS,
        transactions = rows.mapIndexed { index, (transaction, classification) ->
            ClassifiedTransaction(index, transaction, classification)
        },
        holdings = holdings,
    )

    private fun assertAmount(expected: String, actual: BigDecimal?) {
        assertEquals(0, BigDecimal(expected).compareTo(actual), "expected $expected was $actual")
    }

    // ---------------------------------------------------------- conflicts

    @Test
    fun `undecided conflict keeps existing and never auto-imports`() {
        val existingId = UUID.randomUUID()
        val preview = previewOf(
            tx() to Classification.New,
            tx(amount = "11000") to Classification.Conflict(
                existingId.toString(), listOf("amount"), "amount differs",
            ),
            tx() to Classification.Duplicate(existingId.toString(), "same"),
        )
        val plan = planImportRows(preview)
        assertEquals(setOf(0), plan.insertIndexes)
        assertEquals(1, plan.conflictsSkipped)
        assertTrue(plan.replaceExistingIds.isEmpty())
    }

    @Test
    fun `per-row choices are independent`() {
        val first = UUID.randomUUID()
        val second = UUID.randomUUID()
        val preview = previewOf(
            tx(amount = "11000") to Classification.Conflict(
                first.toString(), listOf("amount"), "differs",
            ),
            tx(amount = "12000") to Classification.Conflict(
                second.toString(), listOf("amount"), "differs",
            ),
            tx(amount = "13000") to Classification.Conflict(
                UUID.randomUUID().toString(), listOf("amount"), "differs",
            ),
        )
        val plan = planImportRows(
            preview,
            choices = mapOf(
                0 to RowConflictChoice.KEEP_BOTH,
                1 to RowConflictChoice.REPLACE_EXISTING,
                // row 2 undecided: keeps existing even though others insert
            ),
        )
        assertEquals(setOf(0, 1), plan.insertIndexes)
        assertEquals(mapOf(1 to second), plan.replaceExistingIds)
        assertEquals(1, plan.conflictsKeptBoth)
        assertEquals(1, plan.conflictsReplaced)
        assertEquals(1, plan.conflictsSkipped)
    }

    @Test
    fun `legacy keep-both applies only without a per-row choice`() {
        val preview = previewOf(
            tx(amount = "11000") to Classification.Conflict(
                UUID.randomUUID().toString(), listOf("amount"), "differs",
            ),
            tx(amount = "12000") to Classification.Conflict(
                UUID.randomUUID().toString(), listOf("amount"), "differs",
            ),
        )
        val plan = planImportRows(
            preview,
            choices = mapOf(0 to RowConflictChoice.KEEP_EXISTING),
            legacyIncludeConflicts = true,
        )
        assertEquals(setOf(1), plan.insertIndexes)
        assertEquals(1, plan.conflictsSkipped)
    }

    @Test
    fun `batch-internal replace supersedes the earlier statement row`() {
        val preview = previewOf(
            tx() to Classification.New,
            tx(amount = "11000") to Classification.Conflict(
                "batch:0", listOf("amount"), "differs within file",
            ),
        )
        val plan = planImportRows(
            preview,
            choices = mapOf(1 to RowConflictChoice.REPLACE_EXISTING),
        )
        assertEquals(setOf(1), plan.insertIndexes)
        assertEquals(setOf(0), plan.supersededIndexes)
        assertTrue(plan.replaceExistingIds.isEmpty())
    }

    @Test
    fun `excluded rows never insert whatever the choice`() {
        val preview = previewOf(
            tx() to Classification.New,
            tx(amount = "11000") to Classification.Conflict(
                UUID.randomUUID().toString(), listOf("amount"), "differs",
            ),
        )
        val plan = planImportRows(
            preview,
            choices = mapOf(1 to RowConflictChoice.KEEP_BOTH),
            excludedIndexes = setOf(0, 1),
        )
        assertTrue(plan.insertIndexes.isEmpty())
        assertEquals(1, plan.conflictsSkipped)
    }

    // ------------------------------------------------------- needs review

    @Test
    fun `needs-review rows split fixable from unfixable`() {
        val context = MappingContext(UUID.randomUUID(), UUID.randomUUID())
        val resolver = ImportIdentityResolver { context }
        val preview = previewOf(
            tx(quantity = null) to Classification.New,
            tx(type = null) to Classification.New,
            tx() to Classification.New,
            tx(quantity = null) to Classification.Duplicate(
                UUID.randomUUID().toString(), "same",
            ),
        )
        val rows = needsReviewRows(preview, resolver)
        assertEquals(listOf(0, 1), rows.map { it.index })
        assertTrue(rows[0].fixableByEdit)
        assertFalse(rows[1].fixableByEdit)
    }

    @Test
    fun `edit fixes missing quantity and is marked as edited`() {
        val original = tx(quantity = null)
        val validation = validateNeedsReviewEdit(
            original,
            NeedsReviewEdit(
                dateText = "02/12/2026",
                quantityText = "50",
                amountText = "5,000",
            ),
            today = LocalDate.of(2026, 12, 26),
        )
        assertTrue(validation.isValid, validation.errors.toString())
        assertAmount("50", validation.transaction!!.quantity)
        assertAmount("5000", validation.transaction!!.amount)
        assertEquals(LocalDate.of(2026, 12, 2), validation.transaction!!.tradeDate)
        assertTrue(
            validation.transaction!!.warnings.any { "Edited in review" in it },
        )
    }

    @Test
    fun `edit validation rejects bad date quantity and amount`() {
        val original = tx(quantity = null)
        val today = LocalDate.of(2026, 12, 26)
        fun errors(edit: NeedsReviewEdit) =
            validateNeedsReviewEdit(original, edit, today).errors

        assertTrue(errors(NeedsReviewEdit(quantityText = "")).isNotEmpty())
        assertTrue(errors(NeedsReviewEdit(quantityText = "-5")).isNotEmpty())
        assertTrue(errors(NeedsReviewEdit(quantityText = "0")).isNotEmpty())
        assertTrue(errors(NeedsReviewEdit(quantityText = "abc")).isNotEmpty())
        assertTrue(
            errors(
                NeedsReviewEdit(quantityText = "5", dateText = "31/02/2026"),
            ).isNotEmpty(),
        )
        assertTrue(
            errors(
                NeedsReviewEdit(quantityText = "5", dateText = "01/01/2027"),
            ).any { "future" in it },
        )
        assertTrue(
            errors(
                NeedsReviewEdit(quantityText = "5", amountText = "100.123"),
            ).isNotEmpty(),
        )
        // Blank date stays unknown; it is not an error by itself.
        assertTrue(
            validateNeedsReviewEdit(
                original,
                NeedsReviewEdit(quantityText = "5", amountText = "500"),
                today,
            ).isValid,
        )
    }

    @Test
    fun `dividend edit requires an amount`() {
        val dividend = tx(quantity = null, amount = null, type = TxType.DIVIDEND)
        val missing = validateNeedsReviewEdit(
            dividend,
            NeedsReviewEdit(dateText = "02/12/2026"),
            today = LocalDate.of(2026, 12, 26),
        )
        assertFalse(missing.isValid)
        val fixed = validateNeedsReviewEdit(
            dividend,
            NeedsReviewEdit(dateText = "02/12/2026", amountText = "1250.50"),
            today = LocalDate.of(2026, 12, 26),
        )
        assertTrue(fixed.isValid, fixed.errors.toString())
    }

    @Test
    fun `quantity times price mismatch warns but does not block`() {
        val original = tx(quantity = null, amount = "10000")
            .copy(price = BigDecimal("100"))
        val validation = validateNeedsReviewEdit(
            original,
            NeedsReviewEdit(quantityText = "50", amountText = "10000"),
            today = LocalDate.of(2026, 12, 26),
        )
        assertTrue(validation.isValid)
        assertTrue(validation.warnings.isNotEmpty())
    }

    // ----------------------------------------------------- reconciliation

    private fun closing(
        instrumentId: UUID?,
        quantity: String?,
        value: String?,
        price: String? = null,
        name: String = "Fund",
    ) = StatementClosingLine(
        instrumentId = instrumentId,
        name = name,
        statementQuantity = quantity?.let { BigDecimal(it) },
        statementValue = value?.let { BigDecimal(it) },
        unitPrice = price?.let { BigDecimal(it) },
    )

    @Test
    fun `reconciliation matches when ledger equals statement closing`() {
        val id = UUID.randomUUID()
        val summary = reconcileStatement(
            listOf(closing(id, "150", "16500", "110")),
            mapOf(id to BigDecimal("150")),
        )
        assertEquals(ReconciliationStatus.MATCHED, summary.status)
        assertAmount("16500", summary.statementTotal)
        assertAmount("16500", summary.ledgerTotal)
        assertAmount("0", summary.difference)
        assertEquals(1, summary.matchedCount)
        assertTrue("matches" in summary.explanation)
    }

    @Test
    fun `reconciliation reports difference and plain reasons`() {
        val id = UUID.randomUUID()
        val other = UUID.randomUUID()
        val summary = reconcileStatement(
            listOf(
                closing(id, "150", "16500", "110", "Fund A"),
                closing(other, "10", "1000", "100", "Fund B"),
            ),
            mapOf(id to BigDecimal("100"), other to BigDecimal("10")),
            needsReviewSkipped = 2,
            conflictsSkipped = 1,
        )
        assertEquals(ReconciliationStatus.DIFFERS, summary.status)
        assertAmount("17500", summary.statementTotal)
        assertAmount("12000", summary.ledgerTotal)
        assertAmount("-5500", summary.difference)
        assertEquals(1, summary.differingCount)
        assertEquals(1, summary.matchedCount)
        assertEquals("Fund A", summary.lines.first().name)
        assertTrue("lower" in summary.explanation)
        assertTrue("another folio" in summary.explanation)
        assertTrue("2 rows that needed review" in summary.explanation)
        // Explanation carries no amounts, so it is safe while hidden.
        assertFalse(summary.explanation.any { it == '₹' })
    }

    @Test
    fun `reconciliation without closing holdings is unknown not zero`() {
        val summary = reconcileStatement(emptyList(), emptyMap())
        assertEquals(ReconciliationStatus.UNKNOWN, summary.status)
        assertNull(summary.statementTotal)
        assertNull(summary.ledgerTotal)
        assertNull(summary.difference)
        assertTrue("did not state a closing total" in summary.explanation)
    }

    @Test
    fun `missing closing values keep totals unknown but check quantities`() {
        val id = UUID.randomUUID()
        val summary = reconcileStatement(
            listOf(closing(id, "150", null, null)),
            mapOf(id to BigDecimal("150")),
        )
        assertNull(summary.statementTotal)
        assertNull(summary.difference)
        assertEquals(ReconciliationStatus.MATCHED, summary.status)
    }

    @Test
    fun `same instrument across folios is compared in total`() {
        val id = UUID.randomUUID()
        val summary = reconcileStatement(
            listOf(
                closing(id, "100", "11000", "110"),
                closing(id, "50", "5500", "110"),
            ),
            mapOf(id to BigDecimal("150")),
        )
        assertEquals(ReconciliationStatus.MATCHED, summary.status)
        assertEquals(1, summary.lines.size)
        assertAmount("16500", summary.statementTotal)
    }

    @Test
    fun `ledger quantities drop reversed events and apply splits`() {
        val accountId = UUID.randomUUID()
        val instrumentId = UUID.randomUUID()
        fun meta(date: LocalDate) = EventMeta(
            accountId = accountId,
            instrumentId = instrumentId,
            businessDate = date,
            recordedAt = Instant.parse("2026-12-01T00:00:00Z"),
            source = EventSource.MANUAL,
        )
        val buy = Buy(
            meta = meta(LocalDate.of(2026, 1, 1)),
            quantity = BigDecimal("100"),
            totalCost = Money(BigDecimal("10000")),
        )
        val reversedBuy = Buy(
            meta = meta(LocalDate.of(2026, 2, 1)),
            quantity = BigDecimal("50"),
            totalCost = Money(BigDecimal("5000")),
        )
        val reversal = Reversal(
            meta = meta(LocalDate.of(2026, 3, 1)),
            reversesEventId = reversedBuy.id,
        )
        val split = Split(
            meta = meta(LocalDate.of(2026, 4, 1)),
            ratioNumerator = 2,
            ratioDenominator = 1,
        )
        val quantities = ledgerQuantities(listOf(buy, reversedBuy, reversal, split))
        assertAmount("200", quantities[instrumentId])
    }

    @Test
    fun `ledger quantities apply splits per account and order undated opening lots before splits`() {
        val accountA = UUID.randomUUID()
        val accountB = UUID.randomUUID()
        val instrumentId = UUID.randomUUID()
        val opening = com.homefolio.model.OpeningLot(
            meta = EventMeta(
                accountId = accountA,
                instrumentId = instrumentId,
                businessDate = null,
                recordedAt = Instant.parse("2026-12-01T00:00:00Z"),
                source = EventSource.MANUAL,
            ),
            quantity = BigDecimal("10"),
        )
        val buyOtherAccount = Buy(
            meta = EventMeta(
                accountId = accountB,
                instrumentId = instrumentId,
                businessDate = LocalDate.of(2025, 1, 1),
                recordedAt = Instant.parse("2026-12-01T00:00:00Z"),
                source = EventSource.MANUAL,
            ),
            quantity = BigDecimal("5"),
            totalCost = Money(BigDecimal("500")),
        )
        val splitAccountA = Split(
            meta = EventMeta(
                accountId = accountA,
                instrumentId = instrumentId,
                businessDate = LocalDate.of(2026, 4, 1),
                recordedAt = Instant.parse("2026-12-01T00:00:00Z"),
                source = EventSource.MANUAL,
            ),
            ratioNumerator = 2,
            ratioDenominator = 1,
        )
        // Account A: 10 * 2 = 20; Account B: 5 (split does not scale B) -> total 25.
        val quantities = ledgerQuantities(listOf(opening, buyOtherAccount, splitAccountA))
        assertAmount("25", quantities[instrumentId])
    }

    // ------------------------------------------------- commit integration

    @Test
    fun `commit replaces conflict inserts edited row and reconciles`() = runBlocking {
        val person = Person(displayName = "Keshav")
        val account = Account(
            personId = person.id,
            type = AccountType.MF_FOLIO,
            label = "CAMS folio",
        )
        val instrument = Instrument(
            assetClass = AssetClass.MUTUAL_FUND,
            name = "Parag Parikh Flexi Cap Fund",
            isin = "INF204K01UN5",
        )
        val existing = Buy(
            meta = EventMeta(
                accountId = account.id,
                instrumentId = instrument.id,
                personId = person.id,
                businessDate = LocalDate.of(2026, 12, 1),
                recordedAt = Instant.parse("2026-12-01T00:00:00Z"),
                dedupKey = "ingest:existing",
                source = EventSource.CAS_IMPORT,
            ),
            quantity = BigDecimal("100"),
            totalCost = Money(BigDecimal("10000")),
        )
        val data = PortfolioData(
            people = listOf(person),
            accounts = listOf(account),
            instruments = listOf(instrument),
            events = listOf(existing),
        )
        val source = InMemoryPortfolioDataSource(data)
        val imports = InMemoryImportRepository(source)
        val resolver = StatementIdentityResolver(data, SourceKind.CAMS_CAS)
        val preview = previewOf(
            tx(amount = "11000") to Classification.Conflict(
                existing.id.toString(), listOf("amount"), "amount differs",
            ),
            tx(quantity = null, amount = "5000") to Classification.New,
            tx(quantity = "10", amount = "1000") to Classification.New,
            holdings = listOf(
                ParsedHolding(
                    source = SourceKind.CAMS_CAS,
                    instrument = instrumentRef,
                    quantity = BigDecimal("150"),
                    price = BigDecimal("110"),
                    currentValue = BigDecimal("16500"),
                ),
            ),
        )
        val batch = imports.preview(preview, resolver)
        assertEquals(1, batch.needsReviewCount)
        val result = imports.commit(
            batch.id,
            ImportCommitOptions(
                conflictChoices = mapOf(0 to RowConflictChoice.REPLACE_EXISTING),
                reviewEdits = mapOf(
                    1 to NeedsReviewEdit(
                        dateText = "02/12/2026",
                        quantityText = "50",
                        amountText = "5000",
                    ),
                ),
                excludedIndexes = setOf(2),
            ),
        )
        assertEquals(2, result.inserted)
        assertEquals(1, result.conflictsReplaced)
        assertEquals(1, result.excludedCount)
        assertEquals(0, result.needsReviewSkipped)
        val reconciliation = result.reconciliation!!
        assertEquals(ReconciliationStatus.MATCHED, reconciliation.status)
        assertAmount("16500", reconciliation.statementTotal)
        assertAmount("16500", reconciliation.ledgerTotal)

        // Undo reverses the inserts and restores the replaced original.
        imports.undo(batch.id)
        val quantities = ledgerQuantities(source.current.events)
        assertAmount("100", quantities[instrument.id])
    }

    @Test
    fun `commit with invalid included edit refuses and inserts nothing`() = runBlocking {
        val person = Person(displayName = "Keshav")
        val account = Account(
            personId = person.id,
            type = AccountType.MF_FOLIO,
            label = "CAMS folio",
        )
        val instrument = Instrument(
            assetClass = AssetClass.MUTUAL_FUND,
            name = "Parag Parikh Flexi Cap Fund",
            isin = "INF204K01UN5",
        )
        val data = PortfolioData(
            people = listOf(person),
            accounts = listOf(account),
            instruments = listOf(instrument),
        )
        val source = InMemoryPortfolioDataSource(data)
        val imports = InMemoryImportRepository(source)
        val resolver = StatementIdentityResolver(data, SourceKind.CAMS_CAS)
        val preview = previewOf(
            tx(quantity = null, amount = "5000") to Classification.New,
            tx(quantity = "10", amount = "1000") to Classification.New,
        )
        val batch = imports.preview(preview, resolver)
        // Included + invalid + would-insert: refuse the whole
        // commit instead of silently committing a partial
        // statement around the row the user tried to correct.
        val error = org.junit.jupiter.api.Assertions.assertThrows(
            IllegalStateException::class.java,
        ) {
            kotlinx.coroutines.runBlocking {
                imports.commit(
                    batch.id,
                    ImportCommitOptions(
                        reviewEdits = mapOf(
                            0 to NeedsReviewEdit(
                                quantityText = "not-a-number",
                            ),
                        ),
                    ),
                )
            }
        }
        assertTrue("Import blocked" in error.message!!)
        assertEquals(0, source.current.events.size)
    }

    @Test
    fun `replace is one to one and stale or invalid target blocks`() {
        val ledgerId = UUID.randomUUID()
        val conflict = Classification.Conflict(
            ledgerId.toString(), listOf("amount"), "differs",
        )
        val preview = previewOf(
            tx(amount = "11000") to conflict,
            tx(amount = "12000") to conflict,
        )
        val plan = planImportRows(
            preview,
            choices = mapOf(
                0 to RowConflictChoice.REPLACE_EXISTING,
                1 to RowConflictChoice.REPLACE_EXISTING,
            ),
        )
        assertEquals(setOf(0), plan.insertIndexes)
        assertEquals(mapOf(0 to ledgerId), plan.replaceExistingIds)
        assertEquals(1, plan.conflictsReplaced)
        assertTrue(plan.blockers.any { "twice" in it }, plan.blockers.toString())

        // Stale target: gone from the current ledger.
        val stale = planImportRows(
            previewOf(tx(amount = "11000") to conflict),
            choices = mapOf(0 to RowConflictChoice.REPLACE_EXISTING),
            currentExistingIds = emptySet(),
        )
        assertTrue(stale.insertIndexes.isEmpty())
        assertTrue(stale.blockers.any { "no longer there" in it })

        // Invalid target id: never silently keep both.
        val invalid = planImportRows(
            previewOf(
                tx(amount = "11000") to Classification.Conflict(
                    "not-a-ledger-id", listOf("amount"), "differs",
                ),
            ),
            choices = mapOf(0 to RowConflictChoice.REPLACE_EXISTING),
        )
        assertTrue(invalid.insertIndexes.isEmpty())
        assertTrue(invalid.blockers.isNotEmpty())
    }

    @Test
    fun `partly settled remainder blocks until answered`() {
        val settled = Classification.Settled(
            settledQuantity = BigDecimal("6"),
            remainderQuantity = BigDecimal("4"),
            allocations = emptyList(),
            reason = "partly settles",
        )
        val preview = previewOf(tx() to settled)
        val unanswered = planImportRows(preview)
        assertTrue(unanswered.insertIndexes.isEmpty())
        assertTrue(
            unanswered.blockers.any { "Add or Skip" in it },
            unanswered.blockers.toString(),
        )
        val skippedPlan = planImportRows(preview, excludedIndexes = setOf(0))
        assertTrue(skippedPlan.blockers.isEmpty())
        val added = planImportRows(
            preview, settledRemainderIndexes = setOf(0),
        )
        assertTrue(added.blockers.isEmpty())
        assertEquals(setOf(0), added.insertIndexes)
        assertAmount("4", added.quantityOverrides[0])
    }

    @Test
    fun `excluded duplicate does not block and bad batch duplicate does`() {
        val goneId = UUID.randomUUID()
        val staleDuplicate = previewOf(
            tx() to Classification.Duplicate(goneId.toString(), "same"),
        )
        // Excluded = Skip: staleness of a row that will not insert
        // must not block the rest of the commit.
        assertTrue(
            planImportRows(
                staleDuplicate,
                excludedIndexes = setOf(0),
                currentExistingIds = emptySet(),
            ).blockers.isEmpty(),
        )
        assertTrue(
            planImportRows(
                staleDuplicate,
                currentExistingIds = emptySet(),
            ).blockers.any { "no longer there" in it },
        )
        // A duplicate of a batch row that is not earlier in this
        // preview is stale review state, not a silent skip.
        val badBatch = previewOf(
            tx() to Classification.Duplicate("batch:7", "same"),
        )
        assertTrue(
            planImportRows(badBatch).blockers
                .any { "not an earlier row" in it },
        )
    }

    @Test
    fun `repository refuses blocked commit and settled answer inserts remainder`() =
        runBlocking {
            val person = Person(displayName = "Keshav")
            val account = Account(
                personId = person.id,
                type = AccountType.MF_FOLIO,
                label = "CAMS folio",
            )
            val instrument = Instrument(
                assetClass = AssetClass.MUTUAL_FUND,
                name = "Parag Parikh Flexi Cap Fund",
                isin = "INF204K01UN5",
            )
            val data = PortfolioData(
                people = listOf(person),
                accounts = listOf(account),
                instruments = listOf(instrument),
            )
            val source = InMemoryPortfolioDataSource(data)
            val imports = InMemoryImportRepository(source)
            val resolver = StatementIdentityResolver(data, SourceKind.CAMS_CAS)
            val settled = Classification.Settled(
                settledQuantity = BigDecimal("6"),
                remainderQuantity = BigDecimal("4"),
                allocations = emptyList(),
                reason = "partly settles",
            )
            val preview = previewOf(
                tx(quantity = "10", amount = null, type = TxType.TRANSFER_IN)
                    to settled,
            )
            val batch = imports.preview(preview, resolver)
            // Unanswered remainder: refused, nothing written, and
            // the batch stays committable once answered.
            val refused = runCatching { imports.commit(batch.id) }
            assertTrue(refused.isFailure)
            assertTrue(
                refused.exceptionOrNull()?.message
                    ?.contains("Add or Skip") == true,
                refused.exceptionOrNull()?.message,
            )
            assertTrue(source.current.events.isEmpty())

            val result = imports.commit(
                batch.id,
                ImportCommitOptions(settledRemainderIndexes = setOf(0)),
            )
            assertEquals(1, result.inserted)
            // Only the 4-unit remainder inserted, not the full 10.
            assertAmount(
                "4", ledgerQuantities(source.current.events)[instrument.id],
            )
        }
}
