package com.homefolio.app.data.persistence

import androidx.room.withTransaction
import com.homefolio.app.data.importing.ReconciliationSummary
import com.homefolio.app.data.importing.StatementIdentityResolver
import com.homefolio.app.data.importing.ledgerQuantities
import com.homefolio.app.data.importing.needsReviewRows
import com.homefolio.app.data.importing.planImportRows
import com.homefolio.app.data.importing.reconcileStatement
import com.homefolio.app.data.importing.statementClosingLines
import com.homefolio.app.data.importing.validateNeedsReviewEdit
import com.homefolio.app.data.importing.withMeta
import com.homefolio.app.data.importing.displayMaskedPan
import com.homefolio.app.data.mapper.ImportIdentityResolver
import com.homefolio.app.data.mapper.IngestLedgerMapper
import com.homefolio.app.data.mapper.MappingResult
import com.homefolio.app.data.repository.ImportBatch
import com.homefolio.app.data.repository.ImportBatchStatus
import com.homefolio.app.data.repository.ImportCommitOptions
import com.homefolio.app.data.repository.ImportCommitResult
import com.homefolio.app.data.repository.ImportRepository
import com.homefolio.database.HomefolioDatabase
import com.homefolio.database.ImportEntity
import com.homefolio.database.ImportItemEntity
import com.homefolio.database.ImportStatus
import com.homefolio.database.toDomain
import com.homefolio.database.toEntity
import com.homefolio.ingest.Classification
import com.homefolio.ingest.ImportPreview
import com.homefolio.ingest.SourceKind
import com.homefolio.model.BusinessDates
import com.homefolio.model.EventMeta
import com.homefolio.model.EventSource
import com.homefolio.model.Reversal
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Room-backed import batches: preview stays in memory (no writes),
 * commit is ONE transaction — planned people/accounts/instruments,
 * ledger events (dedup IGNORE), the import row and its provenance
 * items, ledger-version bump — so killing the app mid-import leaves
 * the old state or the fully committed new state, never a half-import.
 *
 * History and undo survive restart: batches are read from `imports`,
 * undo appends reversals for exactly the events the batch inserted
 * (NEW items, plus conflict rows the user kept both / replaced with),
 * and restores any pre-existing row a replace decision reversed.
 *
 * Review decisions arrive in [ImportCommitOptions]: per-row conflict
 * choices, needs-review edits, exclusions. The pure rules live in
 * data/importing/ImportReviewDecisions.kt; this class only executes
 * them inside the one commit transaction and derives the
 * reconciliation summary from the post-commit ledger in the same
 * transaction, so the summary can never describe a half-import.
 */
class RoomImportRepository(
    private val db: HomefolioDatabase,
    private val clock: () -> Instant = Instant::now,
) : ImportRepository {

    private data class PendingBatch(
        val batch: ImportBatch,
        val preview: ImportPreview,
        val resolver: ImportIdentityResolver,
    )

    // LinkedHashMap: insertion order for oldest-first eviction.
    private val pending = LinkedHashMap<UUID, PendingBatch>()
    private val mutex = Mutex()

    override fun observeBatches(): Flow<List<ImportBatch>> =
        db.importDao().observeAllWithInsertedCount().map { rows ->
            rows.map { row ->
                val entity = row.importBatch
                ImportBatch(
                    id = entity.id,
                    source = runCatching { SourceKind.valueOf(entity.sourceKind) }
                        .getOrDefault(SourceKind.UNKNOWN),
                    fileName = entity.fileNameSanitised,
                    createdAt = entity.committedAt,
                    status = when (entity.status) {
                        ImportStatus.COMMITTED -> ImportBatchStatus.COMMITTED
                        ImportStatus.UNDONE -> ImportBatchStatus.UNDONE
                    },
                    newCount = entity.newCount,
                    duplicateCount = entity.duplicateCount,
                    conflictCount = entity.conflictCount,
                    needsReviewCount = 0,
                    insertedCount = row.insertedCount,
                    skippedRows = entity.skippedRows,
                    panMasked = entity.panMasked,
                    fileHash = entity.fileHash,
                    undoneAt = entity.undoneAt,
                )
            }
        }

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
            skippedRows = preview.skippedRows,
            panMasked = displayMaskedPan(preview.panMasked),
        )
        pending[batch.id] = PendingBatch(batch, preview, resolver)
        // Bound retained previews: each holds a full parsed statement
        // in memory, and abandoned previews (cancel/reset/new pick)
        // were never removed, leaking sensitive rows for the process
        // lifetime. Keep only the newest few; commit uses the latest.
        while (pending.size > MAX_PENDING_BATCHES) {
            pending.remove(pending.keys.first())
        }
        batch
    }

    override suspend fun commit(
        batchId: UUID,
        options: ImportCommitOptions,
    ): ImportCommitResult =
        // Serialise the whole commit: previously only the pending-map
        // read was locked, so two concurrent commits of the same batch
        // both passed the PREVIEW check and the second died on the
        // import PK inside its transaction.
        mutex.withLock { commitLocked(batchId, options) }

    private suspend fun commitLocked(
        batchId: UUID,
        options: ImportCommitOptions,
    ): ImportCommitResult {
        val entry = pending[batchId]
            ?: throw NoSuchElementException("Unknown import batch $batchId")
        check(entry.batch.status == ImportBatchStatus.PREVIEW) {
            "Batch $batchId is ${entry.batch.status}, not PREVIEW"
        }
        val preview = entry.preview
        val now = clock()

        // Per-row review decisions: conflicts insert only on an
        // explicit keep-both/replace choice for that row; excluded
        // rows never insert; duplicates never insert.
        val excluded = options.excludedIndexes +
            options.reviewEdits.filterValues { !it.included }.keys
        val plan = planImportRows(
            preview, options.conflictChoices, options.includeConflicts, excluded,
        )
        // Effective row per index: a valid included edit replaces the
        // statement row. An invalid edit is counted and skipped here
        // too (the UI blocks commit first; this is the safety net, so
        // malformed text can never reach the ledger or crash commit).
        var invalidEdits = 0
        val effectiveByIndex = preview.transactions.associate { row ->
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
        val mappedByIndex = mutableMapOf<Int, MappingResult>()
        val seenFingerprints = mutableMapOf<String, Int>()
        for (row in preview.transactions) {
            val effective = effectiveByIndex[row.index] ?: row.transaction
            val key = IngestLedgerMapper.dedupKeyFor(effective)
            val occurrence = seenFingerprints[key] ?: 0
            seenFingerprints[key] = occurrence + 1
            if (row.index in plan.insertIndexes &&
                effectiveByIndex[row.index] != null
            ) {
                mappedByIndex[row.index] = IngestLedgerMapper.map(
                    effective,
                    entry.resolver.resolve(effective),
                    occurrence,
                    now,
                )
            }
        }

        // Holdings snapshots become opening lots only for instruments
        // with no transactions in this statement (otherwise the
        // transactions already explain the position; importing both
        // would double-count).
        val txInstrumentKeys = preview.transactions
            .mapNotNull { it.transaction.instrument.identityKey() }
            .toSet()
        val statementResolver = entry.resolver as? StatementIdentityResolver
        val holdingEvents = preview.holdings
            .filter { it.instrument.identityKey() !in txInstrumentKeys }
            .mapNotNull { holding ->
                val context = statementResolver?.resolve(holding) ?: return@mapNotNull null
                (IngestLedgerMapper.mapHolding(holding, context, recordedAt = now)
                    as? MappingResult.Mapped)?.event
            }

        val eventsToInsert = mappedByIndex.values
            .filterIsInstance<MappingResult.Mapped>()
            .map { it.event } + holdingEvents
        val needsReviewSkipped = mappedByIndex.values
            .count { it is MappingResult.NeedsReview } + invalidEdits

        var insertedIds: List<UUID> = emptyList()
        var dedupDuplicates = 0
        var reconciliation: ReconciliationSummary? = null
        val committedBatch = db.withTransaction {
            // Reference data first (FK targets), INSERT-IGNORE so
            // re-imports and sample rows are reused, never duplicated.
            statementResolver?.let { resolver ->
                if (resolver.plannedPeople.isNotEmpty()) {
                    db.personDao().insertAllIgnore(
                        resolver.plannedPeople.values.map { it.toEntity(now, now) },
                    )
                }
                if (resolver.plannedAccounts.isNotEmpty()) {
                    db.accountDao().insertAllIgnore(
                        resolver.plannedAccounts.values.map { it.toEntity(now, now) },
                    )
                }
                if (resolver.plannedInstruments.isNotEmpty()) {
                    insertInstrumentsHealingBenchmarkCollision(
                        db,
                        resolver.plannedInstruments.values.map { it.toEntity(now, now) },
                        now,
                    )
                }
            }

            // Person attribution for the batch row, when resolvable.
            val personId = statementResolver?.plannedPeople?.keys?.firstOrNull()
                ?: eventsToInsert.firstNotNullOfOrNull { it.meta.personId }

            db.importDao().insertImport(
                ImportEntity(
                    id = batchId,
                    sourceKind = preview.source.name,
                    fileNameSanitised = preview.fileName,
                    fileHash = options.fileHash,
                    panMasked = displayMaskedPan(preview.panMasked),
                    personId = personId,
                    periodStart = preview.periodStart,
                    periodEnd = preview.periodEnd,
                    status = ImportStatus.COMMITTED,
                    committedAt = now,
                    totalRows = preview.transactions.size + preview.holdings.size,
                    newCount = preview.newCount,
                    duplicateCount = preview.duplicateCount,
                    conflictCount = preview.conflictCount,
                    skippedRows = preview.skippedRows,
                    warnings = preview.warnings.joinToString("\n").ifEmpty { null },
                ),
            )

            // Replace decisions: reverse the existing ledger row the
            // statement row corrects, in this same transaction. A row
            // already reversed (or no longer present) needs no reversal;
            // the corrected row still inserts.
            val replaceReversals = plan.replaceExistingIds.values.distinct()
                .mapNotNull { existingId ->
                    val original = db.ledgerEventDao().getById(existingId)
                        ?.let { runCatching { it.toDomain() }.getOrNull() }
                        ?: return@mapNotNull null
                    if (original is Reversal ||
                        db.ledgerEventDao().isReversed(existingId)
                    ) {
                        return@mapNotNull null
                    }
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
                        reason = "Replaced by corrected statement row " +
                            "(${preview.fileName ?: preview.source})",
                    )
                }
            val allToInsert = replaceReversals + eventsToInsert
            val rowIds = if (allToInsert.isEmpty()) {
                emptyList()
            } else {
                db.ledgerEventDao().insertAll(
                    allToInsert.map { it.toEntity(importId = batchId) },
                )
            }
            val insertedByEventId = allToInsert.zip(rowIds)
                .associate { (event, rowId) -> event.id to (rowId != -1L) }
            insertedIds = eventsToInsert
                .filter { insertedByEventId[it.id] == true }
                .map { it.id }
            dedupDuplicates = eventsToInsert.count {
                insertedByEventId[it.id] != true
            }
            val anyInserted = rowIds.any { it != -1L }

            val items = mutableListOf<ImportItemEntity>()
            for (row in preview.transactions) {
                val mapped = mappedByIndex[row.index] as? MappingResult.Mapped
                val eventId = mapped?.event?.id
                    ?.takeIf { insertedByEventId[it] == true }
                val classification = when (row.classification) {
                    Classification.New -> ImportItemEntity.NEW
                    is Classification.Duplicate -> ImportItemEntity.DUPLICATE
                    is Classification.Conflict -> ImportItemEntity.CONFLICT
                }
                items += ImportItemEntity(
                    id = UUID.randomUUID(),
                    importId = batchId,
                    eventId = eventId,
                    classification = classification,
                    sourceRow = row.transaction.sourceRow,
                    externalId = row.transaction.externalId,
                    dedupKey = IngestLedgerMapper.dedupKeyFor(
                        effectiveByIndex[row.index] ?: row.transaction,
                    ),
                    occurrenceIndex = mapped?.event?.meta?.occurrenceIndex,
                )
            }
            for (event in holdingEvents) {
                if (insertedByEventId[event.id] == true) {
                    items += ImportItemEntity(
                        id = UUID.randomUUID(),
                        importId = batchId,
                        eventId = event.id,
                        classification = ImportItemEntity.NEW,
                        dedupKey = event.meta.dedupKey,
                        occurrenceIndex = event.meta.occurrenceIndex,
                    )
                }
            }
            val uniqueItems = withUniqueSourceRows(items)
            if (uniqueItems.isNotEmpty()) db.importDao().insertItems(uniqueItems)
            ensureBenchmarkInstrumentRow(db, now)
            if (anyInserted) {
                ensureSettingsRow(db, now)
                db.settingsDao().incrementLedgerVersion(now)
            }
            // Reconciliation from the post-commit ledger, still inside
            // the transaction. A failure here must not fail the import:
            // the summary is reported as unknown instead.
            reconciliation = runCatching {
                val allEvents = db.ledgerEventDao().getAll()
                    .mapNotNull { runCatching { it.toDomain() }.getOrNull() }
                reconcileStatement(
                    closingLines = statementClosingLines(
                        preview, statementResolver,
                    ),
                    ledgerQuantities = ledgerQuantities(allEvents),
                    skippedRows = preview.skippedRows,
                    needsReviewSkipped = needsReviewSkipped,
                    conflictsSkipped = plan.conflictsSkipped,
                )
            }.getOrNull()
            entry.batch.copy(
                status = ImportBatchStatus.COMMITTED,
                insertedCount = insertedIds.size,
                fileHash = options.fileHash,
            )
        }

        pending.remove(batchId)
        return ImportCommitResult(
            batch = committedBatch,
            inserted = insertedIds.size,
            duplicatesSkipped = preview.duplicateCount + dedupDuplicates,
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

    override suspend fun undo(batchId: UUID): ImportBatch =
        mutex.withLock { undoLocked(batchId) }

    private suspend fun undoLocked(batchId: UUID): ImportBatch {
        val now = clock()
        val updated = db.withTransaction {
            val entity = db.importDao().getById(batchId)
                ?: throw NoSuchElementException("Unknown import batch $batchId")
            check(entity.status == ImportStatus.COMMITTED) {
                "Only a committed batch can be undone (was ${entity.status})"
            }
            val undoable = db.importDao().undoableEvents(batchId)
                .map { it.toDomain() }
            val reversals = undoable.map { original ->
                Reversal(
                    meta = EventMeta(
                        accountId = original.meta.accountId,
                        instrumentId = original.meta.instrumentId,
                        personId = original.meta.personId,
                        businessDate = BusinessDates.toBusinessDate(now),
                        recordedAt = now,
                        dedupKey = "undo:$batchId:${original.id}",
                        source = EventSource.SYSTEM,
                    ),
                    reversesEventId = original.id,
                    reason = "Import undone (${entity.fileNameSanitised ?: entity.sourceKind})",
                )
            }
            // Rows this batch replaced: the batch reversed a
            // pre-existing event (dedup key "replace:<batch>:<id>").
            // Undo restores a copy of each such original so the ledger
            // returns to its pre-import state, not to neither version.
            val replaceReversals = db.ledgerEventDao().getAll()
                .mapNotNull { runCatching { it.toDomain() }.getOrNull() }
                .filterIsInstance<Reversal>()
                .filter {
                    it.meta.dedupKey?.startsWith("replace:$batchId:") == true
                }
            val restored = replaceReversals.mapNotNull { replaceReversal ->
                if (db.ledgerEventDao().isReversed(replaceReversal.id)) {
                    return@mapNotNull null
                }
                val original = db.ledgerEventDao()
                    .getById(replaceReversal.reversesEventId)
                    ?.let { runCatching { it.toDomain() }.getOrNull() }
                    ?: return@mapNotNull null
                if (original is Reversal) return@mapNotNull null
                original.withMeta(
                    original.meta.copy(
                        id = UUID.randomUUID(),
                        recordedAt = now,
                        dedupKey = "undo-restore:$batchId:${original.id}",
                        occurrenceIndex = 0,
                        source = EventSource.SYSTEM,
                    ),
                )
            }
            val undoEvents = reversals + restored
            if (undoEvents.isNotEmpty()) {
                val rowIds = db.ledgerEventDao()
                    .insertAll(undoEvents.map { it.toEntity() })
                // An IGNORE here means the plan and DB disagree (e.g. a
                // reversal landed concurrently); marking the batch
                // UNDONE anyway would silently leave events live.
                // Throwing rolls the whole undo back.
                check(rowIds.none { it == -1L }) {
                    "undo hit an unexpected duplicate; nothing was undone"
                }
                ensureSettingsRow(db, now)
                db.settingsDao().incrementLedgerVersion(now)
            }
            db.importDao().markUndone(batchId, now)
            entity
        }
        pending[batchId]?.let { entry ->
            pending[batchId] = entry.copy(
                batch = entry.batch.copy(
                    status = ImportBatchStatus.UNDONE,
                    undoneAt = now,
                ),
            )
        }
        return ImportBatch(
            id = updated.id,
            source = runCatching { SourceKind.valueOf(updated.sourceKind) }
                .getOrDefault(SourceKind.UNKNOWN),
            fileName = updated.fileNameSanitised,
            createdAt = updated.committedAt,
            status = ImportBatchStatus.UNDONE,
            newCount = updated.newCount,
            duplicateCount = updated.duplicateCount,
            conflictCount = updated.conflictCount,
            needsReviewCount = 0,
            skippedRows = updated.skippedRows,
            panMasked = updated.panMasked,
            fileHash = updated.fileHash,
            undoneAt = now,
        )
    }
}

private const val MAX_PENDING_BATCHES = 4

/**
 * Make (import_id, source_row) unique before insert: a statement whose
 * rows repeat a source row (parser quirk, edited rows) previously
 * aborted the ENTIRE commit on the unique index. Later duplicates keep
 * their provenance row with sourceRow cleared instead of losing the
 * whole import.
 */
internal fun withUniqueSourceRows(
    items: List<ImportItemEntity>,
): List<ImportItemEntity> {
    val seen = HashSet<Pair<UUID, Int>>()
    return items.map { item ->
        val row = item.sourceRow ?: return@map item
        if (seen.add(item.importId to row)) item else item.copy(sourceRow = null)
    }
}
