package com.homefolio.app.data.persistence

import androidx.room.withTransaction
import com.homefolio.app.data.importing.StatementIdentityResolver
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
 * (NEW items, plus conflict rows the user chose to keep).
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

    private val pending = mutableMapOf<UUID, PendingBatch>()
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
        val mapped = IngestLedgerMapper.mapBatch(
            preview.transactions.map { it.transaction }, resolver, clock(),
        )
        val batch = ImportBatch(
            id = UUID.randomUUID(),
            source = preview.source,
            fileName = preview.fileName,
            createdAt = clock(),
            status = ImportBatchStatus.PREVIEW,
            newCount = preview.newCount,
            duplicateCount = preview.duplicateCount,
            conflictCount = preview.conflictCount,
            needsReviewCount = mapped.count { it is MappingResult.NeedsReview },
            skippedRows = preview.skippedRows,
            panMasked = displayMaskedPan(preview.panMasked),
        )
        pending[batch.id] = PendingBatch(batch, preview, resolver)
        batch
    }

    override suspend fun commit(
        batchId: UUID,
        options: ImportCommitOptions,
    ): ImportCommitResult {
        val entry = mutex.withLock { pending[batchId] }
            ?: throw NoSuchElementException("Unknown import batch $batchId")
        check(entry.batch.status == ImportBatchStatus.PREVIEW) {
            "Batch $batchId is ${entry.batch.status}, not PREVIEW"
        }
        val preview = entry.preview
        val now = clock()

        // Rows to insert: New, plus conflicts the user chose to keep.
        val insertRows = preview.transactions.filter { row ->
            row.classification is Classification.New ||
                (options.includeConflicts && row.classification is Classification.Conflict)
        }
        val mappedByIndex = mutableMapOf<Int, MappingResult>()
        val seenFingerprints = mutableMapOf<String, Int>()
        for (row in preview.transactions) {
            val key = IngestLedgerMapper.dedupKeyFor(row.transaction)
            val occurrence = seenFingerprints[key] ?: 0
            seenFingerprints[key] = occurrence + 1
            if (row in insertRows) {
                mappedByIndex[row.index] = IngestLedgerMapper.map(
                    row.transaction,
                    entry.resolver.resolve(row.transaction),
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
            .count { it is MappingResult.NeedsReview }

        var insertedIds: List<UUID> = emptyList()
        var dedupDuplicates = 0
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
                    db.instrumentDao().insertAllIgnore(
                        resolver.plannedInstruments.values.map { it.toEntity(now, now) },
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

            val rowIds = if (eventsToInsert.isEmpty()) {
                emptyList()
            } else {
                db.ledgerEventDao().insertAll(
                    eventsToInsert.map { it.toEntity(importId = batchId) },
                )
            }
            val insertedByEventId = eventsToInsert.zip(rowIds)
                .associate { (event, rowId) -> event.id to (rowId != -1L) }
            insertedIds = eventsToInsert
                .filter { insertedByEventId[it.id] == true }
                .map { it.id }
            dedupDuplicates = rowIds.count { it == -1L }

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
                    dedupKey = IngestLedgerMapper.dedupKeyFor(row.transaction),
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
            if (items.isNotEmpty()) db.importDao().insertItems(items)
            if (insertedIds.isNotEmpty()) {
                db.settingsDao().incrementLedgerVersion(now)
            }
            entry.batch.copy(
                status = ImportBatchStatus.COMMITTED,
                insertedEventIds = insertedIds,
                insertedCount = insertedIds.size,
                fileHash = options.fileHash,
            )
        }

        mutex.withLock { pending[batchId] = entry.copy(batch = committedBatch) }
        return ImportCommitResult(
            batch = committedBatch,
            inserted = insertedIds.size,
            duplicatesSkipped = preview.duplicateCount + dedupDuplicates,
            conflictsSkipped = if (options.includeConflicts) 0 else preview.conflictCount,
            needsReviewSkipped = needsReviewSkipped,
        )
    }

    override suspend fun undo(batchId: UUID): ImportBatch {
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
            if (reversals.isNotEmpty()) {
                db.ledgerEventDao().insertAll(reversals.map { it.toEntity() })
                db.settingsDao().incrementLedgerVersion(now)
            }
            db.importDao().markUndone(batchId, now)
            entity
        }
        mutex.withLock {
            pending[batchId]?.let { entry ->
                pending[batchId] = entry.copy(
                    batch = entry.batch.copy(
                        status = ImportBatchStatus.UNDONE,
                        undoneAt = now,
                    ),
                )
            }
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
