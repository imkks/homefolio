package com.homefolio.app.data.repository

import com.homefolio.app.data.importing.NeedsReviewEdit
import com.homefolio.app.data.importing.ReconciliationSummary
import com.homefolio.app.data.importing.RowConflictChoice
import com.homefolio.app.data.mapper.ImportIdentityResolver
import com.homefolio.app.data.model.PortfolioData
import com.homefolio.app.data.model.PortfolioSnapshot
import com.homefolio.app.data.model.PortfolioSnapshotBuilder
import com.homefolio.feeds.FeedConsent
import com.homefolio.feeds.FeedSource
import com.homefolio.feeds.RequestLogEntry
import com.homefolio.ingest.CancelledLegMemory
import com.homefolio.ingest.ImportPreview
import com.homefolio.ingest.SourceKind
import com.homefolio.ledger.AppendResult
import com.homefolio.model.BusinessDates
import com.homefolio.model.LedgerEvent
import com.homefolio.model.PanScope
import com.homefolio.privacy.AmountVisibility
import com.homefolio.privacy.AppLockPolicy
import com.homefolio.privacy.DataCategory
import com.homefolio.privacy.DeleteDataPlan
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/**
 * Repository layer. Features depend on these interfaces, never on DAOs,
 * parsers or feed clients directly (docs/architecture.md §2/§3).
 *
 * Persistence seam: [PortfolioDataSource] is implemented by Room in
 * production (observe PortfolioData, append events transactionally).
 * The in-memory implementations live in the test source set
 * (InMemoryRepositories.kt) — they are test doubles, not shipped code.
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
            // Projection/XIRR over the whole ledger is CPU work:
            // without flowOn it ran in the collector's context —
            // viewModelScope (Main) in the holder, twice per
            // emission (scoped + family) — freezing the UI after
            // a large import commit (ANR "kill app or wait").
            .flowOn(kotlinx.coroutines.Dispatchers.Default)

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
    /** Events actually appended (persisted batches; 0 before commit). */
    val insertedCount: Int = 0,
    val skippedRows: Int = 0,
    val panMasked: String? = null,
    val fileHash: String? = null,
    /** Parser version that read the file; null on pre-v5 batches. */
    val parserVersion: String? = null,
    val undoneAt: Instant? = null,
    /**
     * Statement period the file covers, when the parser stated
     * one (persisted on the import row since v1). Null = not
     * stated, never guessed from the import date: Quality's
     * coverage/gap lines use only real periods.
     */
    val periodStart: java.time.LocalDate? = null,
    val periodEnd: java.time.LocalDate? = null,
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
    /**
     * Partly-settled depository rows whose unmatched remainder the
     * user answered Add for (Chavanni depository question,
     * common.py:172-179). Skip is [excludedIndexes]; a remainder
     * answered neither way blocks the commit.
     */
    val settledRemainderIndexes: Set<Int> = emptySet(),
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
    /**
     * Earlier statement rows superseded by a batch-internal replace
     * decision, so they were not added. Defaults to 0 so repositories
     * that do not populate it yet still compile; the review plan
     * (ImportRowPlan.supersededIndexes) is the source to fill it from.
     */
    val supersededCount: Int = 0,
    /** Stored rows removed because the statement cancels them. */
    val cancelledRemoved: Int = 0,
    /**
     * The exact file was already committed (hash + parser
     * version): nothing was inserted and [batch] is the
     * original batch (Chavanni commit already_imported).
     */
    val alreadyImported: Boolean = false,
    /** Statement closing total vs ledger total after this commit. */
    val reconciliation: ReconciliationSummary? = null,
)

interface ImportRepository {
    fun observeBatches(): Flow<List<ImportBatch>>

    /**
     * Cancelled legs remembered by committed folio-CAS batches,
     * grouped by batch: preview suppresses re-imported copies
     * of reversed rows instead of resurrecting them.
     */
    fun observeCancelledLegMemory(): Flow<List<CancelledLegMemory>>

    /** Register a parsed preview. No ledger writes happen here. */
    suspend fun preview(
        preview: ImportPreview,
        resolver: ImportIdentityResolver,
    ): ImportBatch

    /**
     * Commit the reviewed rows. Duplicates and conflicts without an
     * explicit per-row keep-both/replace choice are skipped (never
     * auto-imported); needs-review rows insert only with a valid user
     * edit; re-committing is idempotent via dedup keys. When the
     * review plan has blockers (unanswered depository remainder,
     * stale duplicate/replace target, answer naming a row not in
     * the preview) the commit is refused before any write —
     * Chavanni prepare_commit raises the same way (commit.py:459).
     */
    suspend fun commit(batchId: UUID, options: ImportCommitOptions = ImportCommitOptions()): ImportCommitResult

    /** Append-only undo: reversal events negate the batch's inserts. */
    suspend fun undo(batchId: UUID): ImportBatch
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
    /** Grant with per-source defaults (the "Allow price feeds" path). */
    fun grantFeedConsent()

    /**
     * Grant consent and write explicit toggles for [toggles] as ONE
     * ordered operation, so a single-switch grant can never land as
     * "granted with defaults" if the toggle write is delayed/reordered.
     */
    fun grantFeedConsentWithToggles(toggles: Map<FeedSource, Boolean>)
    fun revokeFeedConsent()

    /** Write per-source toggles as one ordered operation. */
    fun setFeedSourcesEnabled(toggles: Map<FeedSource, Boolean>)
    fun setAppLockPolicy(policy: AppLockPolicy)
    fun recordRequest(entry: RequestLogEntry)

    fun deletePlan(categories: Set<DataCategory>): DeleteDataPlan

    /**
     * Execute a delete plan after the user typed the confirmation phrase.
     * Returns false (and deletes nothing) on a wrong phrase.
     */
    suspend fun executeDelete(plan: DeleteDataPlan, typedConfirmation: String): Boolean
}
