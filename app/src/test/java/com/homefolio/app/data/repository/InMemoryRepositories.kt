package com.homefolio.app.data.repository

import com.homefolio.app.data.importing.StatementIdentityResolver
import com.homefolio.app.data.importing.ledgerQuantities
import com.homefolio.app.data.importing.needsReviewRows
import com.homefolio.app.data.importing.planImportRows
import com.homefolio.app.data.importing.reconcileStatement
import com.homefolio.app.data.importing.statementClosingLines
import com.homefolio.app.data.importing.validateNeedsReviewEdit
import com.homefolio.app.data.importing.withMeta
import com.homefolio.app.data.mapper.ImportIdentityResolver
import com.homefolio.app.data.mapper.IngestLedgerMapper
import com.homefolio.app.data.mapper.MappingResult
import com.homefolio.app.data.model.PortfolioData
import com.homefolio.feeds.FeedSource
import com.homefolio.feeds.RequestLog
import com.homefolio.feeds.RequestLogEntry
import com.homefolio.ingest.ImportPreview
import com.homefolio.ledger.AppendOnlyLedger
import com.homefolio.ledger.AppendResult
import com.homefolio.model.BusinessDates
import com.homefolio.model.EventMeta
import com.homefolio.model.EventSource
import com.homefolio.model.LedgerEvent
import com.homefolio.model.Reversal
import com.homefolio.privacy.AmountVisibility
import com.homefolio.privacy.AppLockPolicy
import com.homefolio.privacy.DataCategory
import com.homefolio.privacy.DeleteDataPlan
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * In-memory test doubles for the repository interfaces. These lived in
 * production source until the v0.3.7 dead-code sweep proved nothing in
 * the app constructs them (Room implementations are the only production
 * ones); they ship in tests only now. Same package as the interfaces,
 * so tests need no import changes.
 */

class InMemoryPortfolioDataSource(
    initial: PortfolioData = PortfolioData(),
) : PortfolioDataSource {
    private val state = MutableStateFlow(initial)
    private var ledger = AppendOnlyLedger(initial.events)
    private val mutex = Mutex()

    override fun observe(): Flow<PortfolioData> = state.asStateFlow()

    val current: PortfolioData get() = state.value

    override suspend fun appendEvents(events: List<LedgerEvent>): List<AppendResult> = mutex.withLock {
        val results = ledger.appendAll(events)
        val appended = results.filterIsInstance<AppendResult.Appended>()
            .map { it.event }
        if (appended.isNotEmpty()) {
            state.update { it.copy(events = it.events + appended) }
        }
        results
    }

    override suspend fun ensureReferenceData(
        people: List<com.homefolio.model.Person>,
        accounts: List<com.homefolio.model.Account>,
        instruments: List<com.homefolio.model.Instrument>,
    ) { mutex.withLock {
        state.update { current ->
            current.copy(
                people = current.people + people.filter { p -> current.people.none { it.id == p.id } },
                accounts = current.accounts + accounts.filter { a -> current.accounts.none { it.id == a.id } },
                instruments = current.instruments + instruments.filter { i -> current.instruments.none { it.id == i.id } },
            )
        }
    } }

    override suspend fun replaceAll(data: PortfolioData) { mutex.withLock {
        // Rebuild the dedup ledger so stale identities cannot block imports
        // after a delete-all / sample reload.
        ledger = AppendOnlyLedger(data.events)
        state.value = data
    } }
}

class InMemoryImportRepository(
    private val source: PortfolioDataSource,
    private val clock: () -> Instant = Instant::now,
) : ImportRepository {

    private data class PendingBatch(
        val batch: ImportBatch,
        val preview: ImportPreview,
        val resolver: ImportIdentityResolver,
        val insertedEvents: List<LedgerEvent> = emptyList(),
        /** Ledger rows a replace decision reversed; undo restores them. */
        val replacedOriginals: List<LedgerEvent> = emptyList(),
    )

    private val pending = mutableMapOf<UUID, PendingBatch>()
    private val mutex = Mutex()
    private val batches = MutableStateFlow<List<ImportBatch>>(emptyList())

    override fun observeBatches(): Flow<List<ImportBatch>> = batches.asStateFlow()

    override suspend fun preview(
        preview: ImportPreview,
        resolver: ImportIdentityResolver,
    ): ImportBatch = mutex.withLock {
        val needsReviewCount = needsReviewRows(preview, resolver).size
        val batch = ImportBatch(
            id = UUID.randomUUID(),
            source = preview.source,
            fileName = preview.fileName,
            createdAt = clock(),
            status = ImportBatchStatus.PREVIEW,
            newCount = preview.newCount,
            duplicateCount = preview.duplicateCount,
            conflictCount = preview.conflictCount,
            needsReviewCount = needsReviewCount,
        )
        pending[batch.id] = PendingBatch(batch, preview, resolver)
        publish()
        batch
    }

    override suspend fun commit(batchId: UUID, options: ImportCommitOptions): ImportCommitResult {
        val entry = synchronized(this) { pending[batchId] }
            ?: throw NoSuchElementException("Unknown import batch $batchId")
        check(entry.batch.status == ImportBatchStatus.PREVIEW) {
            "Batch $batchId is ${entry.batch.status}, not PREVIEW"
        }
        val preview = entry.preview
        val now = clock()
        val excluded = options.excludedIndexes +
            options.reviewEdits.filterValues { !it.included }.keys
        // Same pre-validation as the Room repository: blockers
        // refuse the commit before any write.
        val beforeCommit = source.observe().first()
        val reversedIds = beforeCommit.events
            .filterIsInstance<Reversal>()
            .map { it.reversesEventId }.toSet()
        val currentExistingIds = beforeCommit.events
            .filter { it !is Reversal && it.id !in reversedIds }
            .map { it.id }.toSet()
        val plan = planImportRows(
            preview, options.conflictChoices, options.includeConflicts,
            excluded,
            currentExistingIds = currentExistingIds,
            settledRemainderIndexes = options.settledRemainderIndexes,
        )
        check(plan.blockers.isEmpty()) {
            "Import blocked: " + plan.blockers.joinToString(" ")
        }
        // Effective row per index: a valid included edit replaces the
        // statement row; an invalid edit never reaches the ledger.
        var invalidEdits = 0
        val effective = preview.transactions.associate { row ->
            val edit = options.reviewEdits[row.index]
            val tx = if (edit != null && edit.included) {
                val validation = validateNeedsReviewEdit(row.transaction, edit)
                if (validation.isValid) {
                    validation.transaction!!
                } else {
                    invalidEdits++
                    null
                }
            } else {
                row.transaction
            }
            // Settled-remainder / released quantity, as in Room.
            row.index to tx?.let { t ->
                plan.quantityOverrides[row.index]
                    ?.let { q -> t.copy(quantity = q) } ?: t
            }
        }
        val insertRows = preview.transactions
            .filter { it.index in plan.insertIndexes }
            .mapNotNull { effective[it.index] }
        val mapped = IngestLedgerMapper.mapBatch(insertRows, entry.resolver, now)
        val txInstrumentKeys = preview.transactions
            .mapNotNull { it.transaction.instrument.identityKey() }.toSet()
        val statementResolver = entry.resolver as? StatementIdentityResolver
        val holdingEvents = preview.holdings
            .filter { it.rawFields["openingLot"] == "true" || it.instrument.identityKey() !in txInstrumentKeys }
            .mapNotNull { holding ->
                val context = statementResolver?.resolve(holding)
                    ?: return@mapNotNull null
                (IngestLedgerMapper.mapHolding(holding, context, recordedAt = now)
                    as? MappingResult.Mapped)?.event
            }
        statementResolver?.let { resolver ->
            source.ensureReferenceData(
                resolver.plannedPeople.values.toList(),
                resolver.plannedAccounts.values.toList(),
                resolver.plannedInstruments.values.toList(),
            )
        }
        val events = mapped.filterIsInstance<MappingResult.Mapped>()
            .map { it.event } + holdingEvents

        // Replace decisions reverse the existing ledger row first.
        val before = source.observe().first()
        val alreadyReversed = before.events.filterIsInstance<Reversal>()
            .map { it.reversesEventId }.toSet()
        val replacedOriginals = plan.replaceExistingIds.values.distinct()
            .mapNotNull { id -> before.events.firstOrNull { it.id == id } }
            .filter { it.id !in alreadyReversed && it !is Reversal }
        val replaceReversals = replacedOriginals.map { original ->
            Reversal(
                meta = EventMeta(
                    accountId = original.meta.accountId,
                    instrumentId = original.meta.instrumentId,
                    personId = original.meta.personId,
                    businessDate = BusinessDates.toBusinessDate(now),
                    recordedAt = now,
                    dedupKey = "replace:$batchId:${original.id}",
                    source = EventSource.SYSTEM,
                ),
                reversesEventId = original.id,
                reason = "Replaced by corrected statement row",
            )
        }
        val results = source.appendEvents(replaceReversals + events)
        val insertedEvents = results.drop(replaceReversals.size)
            .filterIsInstance<AppendResult.Appended>().map { it.event }
        val needsReviewSkipped = mapped.count { it is MappingResult.NeedsReview } +
            invalidEdits
        val after = source.observe().first()
        val reconciliation = runCatching {
            reconcileStatement(
                closingLines = statementClosingLines(preview, statementResolver),
                ledgerQuantities = ledgerQuantities(after.events),
                skippedRows = preview.skippedRows,
                needsReviewSkipped = needsReviewSkipped,
                conflictsSkipped = plan.conflictsSkipped,
            )
        }.getOrNull()
        val updated = entry.batch.copy(
            status = ImportBatchStatus.COMMITTED,
            insertedCount = insertedEvents.size,
        )
        synchronized(this) {
            pending[batchId] = entry.copy(
                batch = updated,
                insertedEvents = insertedEvents,
                replacedOriginals = replacedOriginals,
            )
            publish()
        }
        return ImportCommitResult(
            batch = updated,
            inserted = insertedEvents.size,
            duplicatesSkipped = preview.duplicateCount +
                results.count { it is AppendResult.Duplicate },
            conflictsSkipped = plan.conflictsSkipped,
            needsReviewSkipped = needsReviewSkipped,
            conflictsKeptBoth = plan.conflictsKeptBoth,
            conflictsReplaced = plan.conflictsReplaced,
            excludedCount = excluded.count { index ->
                preview.transactions.any { it.index == index }
            },
            supersededCount = plan.supersededIndexes.size,
            reconciliation = reconciliation,
        )
    }

    override suspend fun undo(batchId: UUID): ImportBatch {
        val entry = synchronized(this) { pending[batchId] }
            ?: throw NoSuchElementException("Unknown import batch $batchId")
        check(entry.batch.status == ImportBatchStatus.COMMITTED) {
            "Only a committed batch can be undone (was ${entry.batch.status})"
        }
        val now = clock()
        val reversals = entry.insertedEvents.map { original ->
            Reversal(
                meta = EventMeta(
                    accountId = original.meta.accountId,
                    instrumentId = original.meta.instrumentId,
                    personId = original.meta.personId,
                    businessDate = BusinessDates.toBusinessDate(now),
                    recordedAt = now,
                    dedupKey = "undo:${entry.batch.id}:${original.id}",
                    source = EventSource.SYSTEM,
                ),
                reversesEventId = original.id,
                reason = "Import undone (${entry.batch.fileName ?: entry.batch.source})",
            )
        }
        source.appendEvents(reversals)
        // A replace decision reversed a pre-existing row; undo puts a
        // copy of it back so the ledger returns to its earlier state.
        if (entry.replacedOriginals.isNotEmpty()) {
            source.appendEvents(
                entry.replacedOriginals.map { original ->
                    original.withMeta(
                        original.meta.copy(
                            id = UUID.randomUUID(),
                            recordedAt = now,
                            dedupKey = "undo-restore:${entry.batch.id}:${original.id}",
                            occurrenceIndex = 0,
                            source = EventSource.SYSTEM,
                        ),
                    )
                },
            )
        }
        val updated = entry.batch.copy(status = ImportBatchStatus.UNDONE)
        synchronized(this) {
            pending[batchId] = entry.copy(batch = updated)
            publish()
        }
        return updated
    }

    private fun publish() {
        batches.value = pending.values.map { it.batch }
            .sortedByDescending { it.createdAt }
    }
}

class InMemoryPrivacyRepository(
    private val clock: () -> Instant = Instant::now,
    /** Wired by the app to clear Room/sample data; default is a no-op. */
    private val onDeleteData: suspend (DeleteDataPlan) -> Unit = {},
) : PrivacyRepository {

    private val requestLog = RequestLog()
    private val mutableState = MutableStateFlow(PrivacyState())
    override val state: StateFlow<PrivacyState> = mutableState.asStateFlow()

    override fun setAmountVisibility(visibility: AmountVisibility) =
        mutableState.update { it.copy(amountVisibility = visibility) }

    override fun grantFeedConsent() =
        mutableState.update { it.copy(feedConsent = it.feedConsent.grant(clock())) }

    override fun revokeFeedConsent() =
        mutableState.update { it.copy(feedConsent = it.feedConsent.revoke(clock())) }

    override fun grantFeedConsentWithToggles(
        toggles: Map<FeedSource, Boolean>,
    ) = mutableState.update { state ->
        var consent = state.feedConsent.grant(clock())
        toggles.forEach { (source, enabled) ->
            consent = consent.withToggle(source, enabled)
        }
        state.copy(feedConsent = consent)
    }

    override fun setFeedSourcesEnabled(toggles: Map<FeedSource, Boolean>) =
        mutableState.update { state ->
            var consent = state.feedConsent
            toggles.forEach { (source, enabled) ->
                consent = consent.withToggle(source, enabled)
            }
            state.copy(feedConsent = consent)
        }

    override fun setAppLockPolicy(policy: AppLockPolicy) =
        mutableState.update { it.copy(appLockPolicy = policy) }

    override fun recordRequest(entry: RequestLogEntry) {
        requestLog.record(entry)
        mutableState.update { it.copy(requestLog = requestLog.all()) }
    }

    override fun deletePlan(categories: Set<DataCategory>): DeleteDataPlan =
        DeleteDataPlan.planFor(categories)

    override suspend fun executeDelete(
        plan: DeleteDataPlan,
        typedConfirmation: String,
    ): Boolean {
        if (!plan.isConfirmed(typedConfirmation)) return false
        onDeleteData(plan)
        if (DataCategory.REQUEST_LOG in plan.categories) {
            requestLog.clear()
        }
        if (DataCategory.CONSENT_AND_SETTINGS in plan.categories) {
            mutableState.value = PrivacyState(requestLog = requestLog.all(), loaded = true)
        } else {
            mutableState.update { it.copy(requestLog = requestLog.all()) }
        }
        return true
    }
}
