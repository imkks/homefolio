package com.homefolio.app.data.repository

import com.homefolio.app.data.importing.NeedsReviewEdit
import com.homefolio.app.data.importing.ReconciliationSummary
import com.homefolio.app.data.importing.RowConflictChoice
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
import com.homefolio.app.data.model.PortfolioSnapshot
import com.homefolio.app.data.model.PortfolioSnapshotBuilder
import com.homefolio.feeds.FeedConsent
import com.homefolio.feeds.FeedSource
import com.homefolio.feeds.RequestLog
import com.homefolio.feeds.RequestLogEntry
import com.homefolio.ingest.ImportPreview
import com.homefolio.ingest.SourceKind
import com.homefolio.ledger.AppendOnlyLedger
import com.homefolio.ledger.AppendResult
import com.homefolio.model.BusinessDates
import com.homefolio.model.EventMeta
import com.homefolio.model.EventSource
import com.homefolio.model.LedgerEvent
import com.homefolio.model.PanScope
import com.homefolio.model.Reversal
import com.homefolio.privacy.AmountVisibility
import com.homefolio.privacy.AppLockPolicy
import com.homefolio.privacy.DataCategory
import com.homefolio.privacy.DeleteDataPlan
import com.homefolio.privacy.DisclosureBuilder
import com.homefolio.privacy.NetworkDisclosure
import com.homefolio.privacy.SourceDisclosure
import java.time.Instant
import java.time.LocalDate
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
 * Repository layer. Features depend on these interfaces, never on DAOs,
 * parsers or feed clients directly (docs/architecture.md §2/§3).
 *
 * Persistence seam: [PortfolioDataSource] is the only thing Room has to
 * implement later (observe PortfolioData, append events transactionally).
 * The in-memory implementation below backs sample data, previews and tests
 * today; swapping it must not change any repository or UI code.
 *
 * Dependency note for the app module: kotlinx-coroutines (Flow/StateFlow)
 * plus core:model, core:ledger, core:tax, core:ingest, core:feeds,
 * core:privacy. No Android types appear in this file.
 */

// ------------------------------------------------------------------ source

interface PortfolioDataSource {
    fun observe(): Flow<PortfolioData>

    /** Append events honouring dedup; returns one result per event. */
    suspend fun appendEvents(events: List<LedgerEvent>): List<AppendResult>

    /** Replace all data (sample load / delete-all). Room: one transaction. */
    suspend fun replaceAll(data: PortfolioData)

    /** Insert people/accounts/instruments that do not exist yet (manual add). */
    suspend fun ensureReferenceData(
        people: List<com.homefolio.model.Person>,
        accounts: List<com.homefolio.model.Account>,
        instruments: List<com.homefolio.model.Instrument>,
    )
}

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

// -------------------------------------------------------------- portfolio

interface PortfolioRepository {
    /** Re-derives on every data change; scope is explicit, never ambient. */
    fun observeSnapshot(scope: PanScope = PanScope.Family): Flow<PortfolioSnapshot>

    suspend fun snapshot(scope: PanScope = PanScope.Family): PortfolioSnapshot

    fun observeData(): Flow<PortfolioData>
}

class DefaultPortfolioRepository(
    private val source: PortfolioDataSource,
    private val today: () -> LocalDate = { BusinessDates.today() },
) : PortfolioRepository {

    override fun observeSnapshot(scope: PanScope): Flow<PortfolioSnapshot> =
        source.observe().map { data ->
            PortfolioSnapshotBuilder.build(data, asOf = today(), scope = scope)
        }

    override suspend fun snapshot(scope: PanScope): PortfolioSnapshot =
        observeSnapshot(scope).first()

    override fun observeData(): Flow<PortfolioData> = source.observe()
}

// ----------------------------------------------------------------- import

enum class ImportBatchStatus { PREVIEW, COMMITTED, UNDONE }

data class ImportBatch(
    val id: UUID,
    val source: SourceKind,
    val fileName: String?,
    val createdAt: Instant,
    val status: ImportBatchStatus,
    val newCount: Int,
    val duplicateCount: Int,
    val conflictCount: Int,
    /** Rows the mapper could not turn into events (see review UI). */
    val needsReviewCount: Int,
    val insertedEventIds: List<UUID> = emptyList(),
    /** Events actually appended (persisted batches; 0 before commit). */
    val insertedCount: Int = insertedEventIds.size,
    val skippedRows: Int = 0,
    val panMasked: String? = null,
    val fileHash: String? = null,
    val undoneAt: Instant? = null,
)

/** Review decisions carried into commit. */
data class ImportCommitOptions(
    /**
     * Legacy global keep-both. Per-row [conflictChoices] win; this only
     * applies to conflict rows with no per-row choice.
     */
    val includeConflicts: Boolean = false,
    /** SHA-256 of the picked file bytes, for already-imported detection. */
    val fileHash: String? = null,
    /** Per preview index: keep existing / keep both / replace. */
    val conflictChoices: Map<Int, RowConflictChoice> = emptyMap(),
    /** Per preview index: the user's edit of a needs-review row. */
    val reviewEdits: Map<Int, NeedsReviewEdit> = emptyMap(),
    /** Preview indexes the user excluded in review. */
    val excludedIndexes: Set<Int> = emptySet(),
)

data class ImportCommitResult(
    val batch: ImportBatch,
    val inserted: Int,
    val duplicatesSkipped: Int,
    val conflictsSkipped: Int,
    val needsReviewSkipped: Int,
    /** Conflict rows imported alongside the existing row. */
    val conflictsKeptBoth: Int = 0,
    /** Existing rows reversed and replaced by the statement row. */
    val conflictsReplaced: Int = 0,
    /** Rows the user excluded in review. */
    val excludedCount: Int = 0,
    /** Statement closing total vs ledger total after this commit. */
    val reconciliation: ReconciliationSummary? = null,
)

interface ImportRepository {
    fun observeBatches(): Flow<List<ImportBatch>>

    /** Register a parsed preview. No ledger writes happen here. */
    suspend fun preview(
        preview: ImportPreview,
        resolver: ImportIdentityResolver,
    ): ImportBatch

    /**
     * Commit the reviewed rows. Duplicates and conflicts without an
     * explicit per-row keep-both/replace choice are skipped (never
     * auto-imported); needs-review rows insert only with a valid user
     * edit; re-committing is idempotent via dedup keys.
     */
    suspend fun commit(batchId: UUID, options: ImportCommitOptions = ImportCommitOptions()): ImportCommitResult

    /** Append-only undo: reversal events negate the batch's inserts. */
    suspend fun undo(batchId: UUID): ImportBatch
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
        val plan = planImportRows(
            preview, options.conflictChoices, options.includeConflicts, excluded,
        )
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
            row.index to tx
        }
        val insertRows = preview.transactions
            .filter { it.index in plan.insertIndexes }
            .mapNotNull { effective[it.index] }
        val mapped = IngestLedgerMapper.mapBatch(insertRows, entry.resolver, now)
        val txInstrumentKeys = preview.transactions
            .mapNotNull { it.transaction.instrument.identityKey() }.toSet()
        val statementResolver = entry.resolver as? StatementIdentityResolver
        val holdingEvents = preview.holdings
            .filter { it.instrument.identityKey() !in txInstrumentKeys }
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
            insertedEventIds = insertedEvents.map { it.id },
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

// ---------------------------------------------------------------- privacy

data class PrivacyState(
    val amountVisibility: AmountVisibility = AmountVisibility.SHOWN,
    val feedConsent: FeedConsent = FeedConsent(),
    val appLockPolicy: AppLockPolicy = AppLockPolicy(),
    /** "What left this phone" — newest last, as recorded. */
    val requestLog: List<RequestLogEntry> = emptyList(),
    /** False until persisted settings have loaded (app-lock cold-start gate). */
    val loaded: Boolean = false,
) {
    val amountsMasked: Boolean get() = amountVisibility == AmountVisibility.MASKED
}

interface PrivacyRepository {
    val state: StateFlow<PrivacyState>

    fun setAmountVisibility(visibility: AmountVisibility)
    fun grantFeedConsent()
    fun revokeFeedConsent()
    fun setFeedSourceEnabled(source: FeedSource, enabled: Boolean)
    fun setAppLockPolicy(policy: AppLockPolicy)
    fun recordRequest(entry: RequestLogEntry)

    /** Consent-sheet content, built from the real feed source list. */
    fun networkDisclosure(): NetworkDisclosure

    fun deletePlan(categories: Set<DataCategory>): DeleteDataPlan

    /**
     * Execute a delete plan after the user typed the confirmation phrase.
     * Returns false (and deletes nothing) on a wrong phrase.
     */
    suspend fun executeDelete(plan: DeleteDataPlan, typedConfirmation: String): Boolean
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

    override fun setFeedSourceEnabled(source: FeedSource, enabled: Boolean) =
        mutableState.update {
            it.copy(feedConsent = it.feedConsent.withToggle(source, enabled))
        }

    override fun setAppLockPolicy(policy: AppLockPolicy) =
        mutableState.update { it.copy(appLockPolicy = policy) }

    override fun recordRequest(entry: RequestLogEntry) {
        requestLog.record(entry)
        mutableState.update { it.copy(requestLog = requestLog.all()) }
    }

    override fun networkDisclosure(): NetworkDisclosure =
        DisclosureBuilder.build(
            FeedSource.entries.map { source ->
                SourceDisclosure(
                    displayName = source.displayName,
                    host = source.host,
                    whatIsSent = source.identifiersSent,
                    purpose = purposeFor(source),
                    enabledByDefault = source.enabledByDefaultAfterConsent,
                )
            },
        )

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

    private fun purposeFor(source: FeedSource): String = when (source) {
        FeedSource.AMFI_NAV -> "daily mutual fund NAVs"
        FeedSource.MFAPI_HISTORY -> "mutual fund NAV history"
        FeedSource.NSE_BHAVCOPY -> "daily stock closing prices"
        FeedSource.YAHOO_CHART -> "fallback stock prices"
        FeedSource.BENCHMARK_NIFTY50 -> "Nifty 50 benchmark history"
    }
}
