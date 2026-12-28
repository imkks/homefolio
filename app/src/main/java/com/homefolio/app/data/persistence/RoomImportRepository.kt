package com.homefolio.app.data.persistence

import androidx.room.withTransaction
import com.homefolio.app.data.importing.ReconciliationStatus
import com.homefolio.app.data.importing.RowConflictChoice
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
import com.homefolio.database.LedgerEventType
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
        // Pre-validation against the ledger as it is NOW
        // (Chavanni prepare_commit, commit.py:399-470): a stale
        // duplicate/replace target or an unanswered depository
        // remainder refuses the whole commit before any write,
        // instead of inserting around the blocked row. The same
        // check repeats inside the transaction below, so a target
        // reversed between this read and the write still refuses.
        val plan = planImportRows(
            preview, options.conflictChoices, options.includeConflicts,
            excluded,
            currentExistingIds = currentActiveLedgerIds(),
            settledRemainderIndexes = options.settledRemainderIndexes,
        )
        check(plan.blockers.isEmpty()) {
            "Import blocked: " + plan.blockers.joinToString(" ")
        }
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
            val overridden = tx?.let { t ->
                plan.quantityOverrides[row.index]?.let { q -> t.copy(quantity = q) } ?: t
            }
            row.index to overridden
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
        // Suppression by INSERTED transactions only (decided inside
        // the transaction below): a dedup-ignored / needs-review /
        // excluded transaction must not suppress the opening lot that
        // explains the position.
        val mappedInstrumentKeys = mappedByIndex.entries
            .filter { it.value is MappingResult.Mapped }
            .mapNotNull { (index, _) ->
                preview.transactions.firstOrNull { it.index == index }
                    ?.transaction?.instrument?.identityKey()
            }.toSet()
        val statementResolver = entry.resolver as? StatementIdentityResolver
        // Holdings that cannot become opening lots (unmatched
        // account/instrument, unknown or zero quantity) are counted
        // as skipped, never silently dropped: the preview promised
        // them in its add count. Occurrence index distinguishes
        // identical holdings in different folios, whose dedup keys
        // would otherwise collide and lose all but the first.
        val holdingCandidates = preview.holdings
            .filter {
                it.rawFields["openingLot"] == "true" ||
                    it.instrument.identityKey() !in mappedInstrumentKeys
            }
        val holdingOccurrences = mutableMapOf<String, Int>()
        val holdingEvents = holdingCandidates.mapNotNull { holding ->
            val context = statementResolver?.resolve(holding)
                ?: return@mapNotNull null
            val occurrenceKey = listOf(
                holding.instrument.identityKey().orEmpty(),
                holding.asOfDate?.toString().orEmpty(),
                holding.quantity?.stripTrailingZeros()
                    ?.toPlainString().orEmpty(),
            ).joinToString("|")
            val occurrence = holdingOccurrences[occurrenceKey] ?: 0
            holdingOccurrences[occurrenceKey] = occurrence + 1
            (IngestLedgerMapper.mapHolding(
                holding, context,
                occurrenceIndex = occurrence,
                recordedAt = now,
            ) as? MappingResult.Mapped)?.event
        }
        val holdingsSkipped = holdingCandidates.size - holdingEvents.size

        val txEventsToInsert = mappedByIndex.values
            .filterIsInstance<MappingResult.Mapped>()
            .map { it.event }
        val eventsToInsert = txEventsToInsert + holdingEvents
        val needsReviewSkipped = mappedByIndex.values
            .count { it is MappingResult.NeedsReview } + invalidEdits +
            holdingsSkipped

        var insertedIds: List<UUID> = emptyList()
        var dedupDuplicates = 0
        // Actual conflict outcomes, counted after insert: the plan
        // counts decisions, but a dedup-ignored row was not kept
        // both and an already-reversed row was not replaced.
        var conflictsKeptBothActual = 0
        var conflictsReplacedActual = 0
        var reconciliation: ReconciliationSummary? = null
        val committedBatch = db.withTransaction {
            // Re-validate inside the transaction: if a duplicate /
            // replace target left the active ledger after the
            // pre-check, throwing here rolls back before any write.
            val recheck = planImportRows(
                preview, options.conflictChoices,
                options.includeConflicts, excluded,
                currentExistingIds = currentActiveLedgerIds(),
                settledRemainderIndexes =
                    options.settledRemainderIndexes,
            )
            check(recheck.blockers.isEmpty()) {
                "Import blocked: " + recheck.blockers.joinToString(" ")
            }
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
            // Insert transaction rows first so replace reversals and
            // holding suppression key off what ACTUALLY inserted
            // (not NeedsReview / dedup-ignored rows).
            val txRowIds = if (txEventsToInsert.isEmpty()) emptyList() else
                db.ledgerEventDao().insertAll(
                    txEventsToInsert.map { it.toEntity(importId = batchId) })
            val txInsertedById = txEventsToInsert.zip(txRowIds)
                .associate { (e, r) -> e.id to (r != -1L) }
            val insertedReplaceExistingIds = plan.replaceExistingIds
                .filter { (index, _) ->
                    val mapped = mappedByIndex[index] as? MappingResult.Mapped
                    mapped != null && txInsertedById[mapped.event.id] == true
                }.values.distinct()
            val replaceReversals = insertedReplaceExistingIds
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
            val secondPhase = replaceReversals + holdingEvents
            val secondRowIds = if (secondPhase.isEmpty()) {
                emptyList()
            } else {
                db.ledgerEventDao().insertAll(
                    secondPhase.map { it.toEntity(importId = batchId) },
                )
            }
            val rowIds = txRowIds + secondRowIds
            val insertedByEventId = txInsertedById + secondPhase.zip(secondRowIds)
                .associate { (event, rowId) -> event.id to (rowId != -1L) }
            insertedIds = eventsToInsert
                .filter { insertedByEventId[it.id] == true }
                .map { it.id }
            dedupDuplicates = eventsToInsert.count {
                insertedByEventId[it.id] != true
            }
            val reversalInsertedByExistingId = replaceReversals
                .filter { insertedByEventId[it.id] == true }
                .associateBy { it.reversesEventId }
            for (row in preview.transactions) {
                val classification = row.classification
                    as? Classification.Conflict ?: continue
                val mapped = mappedByIndex[row.index]
                    as? MappingResult.Mapped ?: continue
                if (insertedByEventId[mapped.event.id] != true) continue
                val choice = options.conflictChoices[row.index]
                    ?: if (options.includeConflicts) {
                        RowConflictChoice.KEEP_BOTH
                    } else {
                        null
                    }
                when (choice) {
                    RowConflictChoice.KEEP_BOTH ->
                        conflictsKeptBothActual++
                    RowConflictChoice.REPLACE_EXISTING -> {
                        val ledgerId = runCatching {
                            UUID.fromString(classification.existingId)
                        }.getOrNull()
                        // Batch-internal replace supersedes the
                        // earlier statement row; ledger replace counts
                        // only when its reversal actually landed.
                        if (ledgerId == null ||
                            ledgerId in reversalInsertedByExistingId
                        ) {
                            conflictsReplacedActual++
                        }
                    }
                    else -> Unit
                }
            }
            val anyInserted = rowIds.any { it != -1L }

            val items = mutableListOf<ImportItemEntity>()
            for (row in preview.transactions) {
                val mapped = mappedByIndex[row.index] as? MappingResult.Mapped
                // A duplicate row links to the ledger event it
                // matched, so that event gains this batch's source
                // kind/external id as provenance (a manual entry
                // later matched by a tradebook is thereafter known
                // to dedup by trade id). DUPLICATE items are never
                // undone, so linking cannot reverse a pre-existing
                // row. Batch-internal duplicates (batch:<index>)
                // need no link: the earlier row's item carries it.
                // Conflict rows are NOT linked this way: undo treats
                // CONFLICT items with an event as batch-created.
                val duplicateLedgerId =
                    (row.classification as? Classification.Duplicate)
                        ?.let {
                            runCatching {
                                UUID.fromString(it.existingId)
                            }.getOrNull()
                        }
                val eventId = mapped?.event?.id
                    ?.takeIf { insertedByEventId[it] == true }
                    ?: duplicateLedgerId
                val classification = when (row.classification) {
                    Classification.New -> ImportItemEntity.NEW
                    is Classification.Duplicate -> ImportItemEntity.DUPLICATE
                    // Persisted with duplicates: already counted via
                    // the broker trade it settles.
                    is Classification.Settled -> ImportItemEntity.DUPLICATE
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
            // the transaction. A failure here must not fail the import,
            // but it is reported as an explicit unknown summary, never
            // as a missing card the user could read as "matched".
            reconciliation = runCatching {
                val entities = db.ledgerEventDao().getAll()
                val allEvents = entities
                    .mapNotNull { runCatching { it.toDomain() }.getOrNull() }
                val unreadable = entities.size - allEvents.size
                val summary = reconcileStatement(
                    closingLines = statementClosingLines(
                        preview, statementResolver,
                    ),
                    ledgerQuantities = ledgerQuantities(allEvents),
                    skippedRows = preview.skippedRows,
                    needsReviewSkipped = needsReviewSkipped,
                    conflictsSkipped = plan.conflictsSkipped,
                )
                if (unreadable > 0) {
                    summary.copy(
                        explanation = summary.explanation +
                            " $unreadable ledger " +
                            (if (unreadable == 1) {
                                "row could"
                            } else {
                                "rows could"
                            }) +
                            " not be read, so this comparison may " +
                            "be incomplete.",
                    )
                } else {
                    summary
                }
            }.getOrElse {
                ReconciliationSummary(
                    status = ReconciliationStatus.UNKNOWN,
                    statementTotal = null,
                    ledgerTotal = null,
                    difference = null,
                    lines = emptyList(),
                    matchedCount = 0,
                    differingCount = 0,
                    explanation = "The import was added, but the " +
                        "statement closing total could not be " +
                        "compared with your ledger. Check Holdings " +
                        "against the statement before relying on " +
                        "the totals.",
                )
            }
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
            conflictsKeptBoth = conflictsKeptBothActual,
            conflictsReplaced = conflictsReplacedActual,
            // Excluded conflict rows are already counted in
            // conflictsSkipped; counting them here too would make
            // the committed summary double-count one row.
            excludedCount = excluded.count { index ->
                preview.transactions.any {
                    it.index == index &&
                        it.classification !is Classification.Conflict
                }
            },
            supersededCount = plan.supersededIndexes.size,
            reconciliation = reconciliation,
        )
    }

    /**
     * Ids of ledger rows still held: not reversals and not reversed.
     * Same active set [com.homefolio.app.data.importing
     * .existingTransactions] classified the preview against, so a
     * target reversed since preview reads as gone (commit.py
     * `_check_duplicate_is_held`), not as still present.
     */
    private suspend fun currentActiveLedgerIds(): Set<UUID> {
        val entities = db.ledgerEventDao().getAll()
        val reversedIds = entities
            .filter { it.type == LedgerEventType.REVERSAL }
            .mapNotNull { it.reversalOf }.toSet()
        return entities
            .filter {
                it.type != LedgerEventType.REVERSAL &&
                    it.id !in reversedIds
            }
            .map { it.id }.toSet()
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
            var expectedRestores = 0
            val restored = replaceReversals.mapNotNull { replaceReversal ->
                if (db.ledgerEventDao().isReversed(replaceReversal.id)) {
                    return@mapNotNull null
                }
                expectedRestores++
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
            // Marking the batch undone while a replaced row could not
            // be restored would silently leave the ledger with
            // neither version. Roll the whole undo back instead.
            check(restored.size == expectedRestores) {
                "undo could not restore every replaced row; " +
                    "nothing was undone"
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
