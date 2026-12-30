package com.homefolio.app.data.persistence

import androidx.room.withTransaction
import com.homefolio.app.data.importing.ReconciliationStatus
import com.homefolio.app.data.importing.RowConflictChoice
import com.homefolio.app.data.importing.ReconciliationSummary
import com.homefolio.app.data.importing.StatementIdentityResolver
import com.homefolio.app.data.importing.ledgerQuantities
import com.homefolio.app.data.importing.ledgerQuantitiesByAccount
import com.homefolio.app.data.importing.unexplainedOpeningRemainder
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
import com.homefolio.database.ImportCancelledLegEntity
import com.homefolio.database.ImportEntity
import com.homefolio.database.ImportItemEntity
import com.homefolio.database.ImportStatus
import com.homefolio.database.LedgerEventType
import com.homefolio.database.toDomain
import com.homefolio.database.toEntity
import com.homefolio.ingest.CancelledLeg
import com.homefolio.ingest.CancelledLegMemory
import com.homefolio.ingest.Classification
import com.homefolio.ledger.ProjectionContext
import com.homefolio.ingest.ImportPreview
import com.homefolio.ingest.staleCancelledMemoryRows
import com.homefolio.ingest.SourceKind
import com.homefolio.model.BusinessDates
import com.homefolio.model.EventMeta
import com.homefolio.model.Buy
import com.homefolio.model.DividendReinvest
import com.homefolio.model.EventSource
import com.homefolio.model.LedgerEvent
import com.homefolio.model.OpeningLot
import com.homefolio.model.Sell
import com.homefolio.model.TransferIn
import com.homefolio.model.TransferOut
import com.homefolio.model.Reversal
import java.math.BigDecimal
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

    /** Thrown inside the commit transaction when the file
     *  hash re-check finds the file already committed;
     *  rolling back is the point — nothing was written. */
    private class AlreadyImportedSignal(
        val existing: ImportEntity,
    ) : Exception()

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
                    parserVersion = entity.parserVersion,
                    undoneAt = entity.undoneAt,
                    periodStart = entity.periodStart,
                    periodEnd = entity.periodEnd,
                )
            }
        }

    override fun observeCancelledLegMemory():
        Flow<List<CancelledLegMemory>> =
        db.importDao().observeCommittedCancelledLegs().map { legs ->
            legs.groupBy { it.importId }.map { (importId, rows) ->
                CancelledLegMemory(
                    importId = importId.toString(),
                    legs = rows.map { row ->
                        CancelledLeg(
                            accountKey = row.accountKey,
                            instrumentKey = row.instrumentKey,
                            eventType = row.eventType,
                            tradeDate = row.tradeDate,
                            quantity = row.quantity,
                            amount = row.amount,
                            folioMasked = row.folioMasked,
                            panMasked = row.panMasked,
                            mfIdentityHash = row.mfIdentityHash,
                            holderIdentityHash = row.holderIdentityHash,
                        )
                    },
                )
            }
        }

    override suspend fun preview(
        preview: ImportPreview,
        resolver: ImportIdentityResolver,
    ): ImportBatch = kotlinx.coroutines.withContext(
        // needsReviewRows maps every row: CPU, off Main.
        kotlinx.coroutines.Dispatchers.Default,
    ) {
        mutex.withLock {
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
            fileHash = preview.fileHash,
            parserVersion = preview.parserVersion,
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
    }

    override suspend fun commit(
        batchId: UUID,
        options: ImportCommitOptions,
    ): ImportCommitResult =
        // CPU work (plan, per-row mapping, reconciliation) runs
        // on Default, never the caller's thread: the holder
        // calls from viewModelScope (Main), and only the Room
        // transaction itself switched executors — a large CAS
        // froze the UI on Add (ANR "kill app or wait").
        kotlinx.coroutines.withContext(
            kotlinx.coroutines.Dispatchers.Default,
        ) {
            // Serialise the whole commit: previously only the
            // pending-map read was locked, so two concurrent
            // commits of the same batch both passed the PREVIEW
            // check and the second died on the import PK inside
            // its transaction.
            mutex.withLock { commitLocked(batchId, options) }
        }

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

        if (preview.alreadyImported) {
            // Chavanni commit.py:724-732: the exact file (hash +
            // parser version) is already committed; return the
            // original batch with nothing inserted, no new batch
            // row, no cancelled-leg removals re-applied.
            val existing = db.importDao().getAllSnapshot()
                .firstOrNull {
                    it.status == ImportStatus.COMMITTED &&
                        it.fileHash != null &&
                        it.fileHash.equals(
                            preview.fileHash, ignoreCase = true,
                        ) &&
                        it.parserVersion == preview.parserVersion
                }
            // The original may have been undone since the
            // preview; then this preview's duplicate
            // classifications are stale and committing it as
            // already-imported would silently add nothing.
            val original = checkNotNull(existing) {
                "This file is no longer imported; preview it " +
                    "again before committing."
            }
            pending.remove(batchId)
            return ImportCommitResult(
                batch = original.let { entity ->
                    ImportBatch(
                        id = entity.id,
                        source = runCatching {
                            SourceKind.valueOf(entity.sourceKind)
                        }.getOrDefault(SourceKind.UNKNOWN),
                        fileName = entity.fileNameSanitised,
                        createdAt = entity.committedAt,
                        status = ImportBatchStatus.COMMITTED,
                        newCount = entity.newCount,
                        duplicateCount = entity.duplicateCount,
                        conflictCount = entity.conflictCount,
                        needsReviewCount = 0,
                        skippedRows = entity.skippedRows,
                        panMasked = entity.panMasked,
                        fileHash = entity.fileHash,
                        parserVersion = entity.parserVersion,
                    )
                },
                inserted = 0,
                duplicatesSkipped = preview.duplicateCount,
                conflictsSkipped = preview.conflictCount,
                needsReviewSkipped = 0,
                alreadyImported = true,
            )
        }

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
        // Effective row per index: a valid included edit replaces
        // the statement row. An invalid included edit on a row
        // that would insert REFUSES the whole commit: silently
        // skipping it committed a partial statement the user
        // thought they had corrected. (The UI blocks first;
        // this is the repository safety net.)
        var invalidEdits = 0
        val invalidInsertRows = mutableListOf<String>()
        val effectiveByIndex = preview.transactions.associate { row ->
            val edit = options.reviewEdits[row.index]
            val tx = if (edit != null && edit.included) {
                val validation = validateNeedsReviewEdit(row.transaction, edit)
                if (validation.isValid) {
                    validation.transaction!!
                } else {
                    invalidEdits++
                    if (row.index in plan.insertIndexes) {
                        invalidInsertRows += "Row ${row.index}: " +
                            validation.errors.joinToString(" ")
                    }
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
        check(invalidInsertRows.isEmpty()) {
            "Import blocked: fix or exclude the edited row(s). " +
                invalidInsertRows.joinToString(" ")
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

        // An included edit that still maps to NeedsReview is
        // invalid for insertion: refuse rather than commit
        // around a row the user explicitly included.
        val stillNeedsReview = mappedByIndex.entries
            .filter { (index, mapped) ->
                mapped is MappingResult.NeedsReview &&
                    options.reviewEdits[index]?.included == true
            }
            .map { it.key }
        check(stillNeedsReview.isEmpty()) {
            "Import blocked: edited row(s) " +
                stillNeedsReview.joinToString() +
                " still need review. Fix or exclude them."
        }

        // Holding consumption, folio-scoped (account+instrument,
        // never instrument alone: the same ISIN in two folios
        // must not explain each other):
        // - closing snapshots (openingLot=false) are reconcile
        //   only, non-committable;
        // - snapshot-reconcile holdings are consumed into an
        //   unexplained-remainder opening lot (cost unknown):
        //   detailed opening units enter the ledger exactly
        //   once, and a re-import whose existing quantity
        //   already reaches closing adds nothing;
        // - explicit opening lots (summary/MFCentral/depository)
        //   likewise add only the unexplained remainder.
        val statementResolver = entry.resolver as? StatementIdentityResolver
        val existingEvents = db.ledgerEventDao().getAll()
            .mapNotNull { runCatching { it.toDomain() }.getOrNull() }
        val existingByScope = ledgerQuantitiesByAccount(existingEvents)
            .toMutableMap()
        // Rows this commit reverses (replace/cancelled) leave
        // the effective existing quantity.
        val reversedIds = plan.replaceExistingIds.values.toSet() +
            plan.cancelledExistingIds
        for (event in existingEvents) {
            if (event.id !in reversedIds) continue
            val signed = when (event) {
                is Buy -> event.quantity
                is DividendReinvest -> event.quantity
                is TransferIn -> event.quantity
                is OpeningLot -> event.quantity
                is Sell -> event.quantity.negate()
                is TransferOut -> event.quantity.negate()
                else -> BigDecimal.ZERO
            }
            val scope = event.meta.accountId to event.meta.instrumentId
            existingByScope[scope] =
                (existingByScope[scope] ?: BigDecimal.ZERO).subtract(signed)
        }
        // Net quantity this statement inserts, per folio scope.
        val insertedNetByScope = mutableMapOf<Pair<UUID, UUID>, BigDecimal>()
        for ((index, mapped) in mappedByIndex) {
            val event = (mapped as? MappingResult.Mapped)?.event
                ?: continue
            val tx = effectiveByIndex[index] ?: continue
            val signed = tx.rawFields["signedUnits"]
                ?.toBigDecimalOrNull()
                ?: tx.quantity?.let { qty ->
                    when (tx.type?.name) {
                        "SELL", "REDEMPTION", "SWITCH_OUT",
                        "TRANSFER_OUT" -> qty.negate()
                        "DIVIDEND", "INTEREST", "CHARGE" ->
                            BigDecimal.ZERO
                        else -> qty
                    }
                } ?: BigDecimal.ZERO
            val scope = event.meta.accountId to event.meta.instrumentId
            insertedNetByScope[scope] =
                (insertedNetByScope[scope] ?: BigDecimal.ZERO).add(signed)
        }
        val holdingEvents = mutableListOf<LedgerEvent>()
        var holdingsSkipped = 0
        val holdingOccurrences = mutableMapOf<String, Int>()
        for (holding in preview.holdings) {
            val kind = holding.rawFields["holdingKind"]
            val isSnapshotReconcile =
                holding.rawFields["snapshotReconcile"] == "true" ||
                    kind == "snapshot-reconcile"
            val explicitOpening = holding.rawFields["openingLot"] == "true"
            val genericHolding = holding.rawFields["openingLot"] == null &&
                kind == null
            if (!isSnapshotReconcile && !explicitOpening &&
                !genericHolding
            ) {
                // Closing snapshot: reconcile only.
                continue
            }
            val context = statementResolver?.resolve(holding)
            val openingQty = holding.quantity
            if (context == null || openingQty == null ||
                openingQty.signum() <= 0
            ) {
                holdingsSkipped++
                continue
            }
            val scope = context.accountId to context.instrumentId
            val closingQty = holding.rawFields["closingUnits"]
                ?.toBigDecimalOrNull()
                ?: if (isSnapshotReconcile) null else openingQty
            val remainder = unexplainedOpeningRemainder(
                openingQuantity = openingQty,
                closingQuantity = closingQty,
                existingQuantity = existingByScope[scope]
                    ?: BigDecimal.ZERO,
                insertedNetQuantity = insertedNetByScope[scope]
                    ?: BigDecimal.ZERO,
            )
            if (remainder.signum() <= 0) {
                // Already explained by existing + inserted rows.
                continue
            }
            val fullRemainder = remainder.compareTo(openingQty) == 0
            val transformed = holding.copy(
                quantity = remainder,
                averageCost = if (fullRemainder) {
                    holding.averageCost
                } else {
                    null
                },
                currentValue = if (fullRemainder) {
                    holding.currentValue
                } else {
                    null
                },
                price = if (fullRemainder) holding.price else null,
                rawFields = holding.rawFields + mapOf(
                    "holdingKind" to if (isSnapshotReconcile) {
                        "opening-remainder"
                    } else {
                        kind ?: "opening"
                    },
                    "openingLot" to "true",
                    "snapshotReconcile" to "false",
                    "committable" to "true",
                    "remainderQuantity" to
                        remainder.stripTrailingZeros().toPlainString(),
                    "costKnown" to if (fullRemainder) {
                        holding.rawFields["costKnown"] ?: "false"
                    } else {
                        "false"
                    },
                    "acquiredKnown" to "false",
                ),
            )
            val occurrenceKey = listOf(
                scope.first.toString(), scope.second.toString(),
                holding.instrument.identityKey().orEmpty(),
                holding.rawFields["amc"]?.lowercase().orEmpty(),
                holding.rawFields["mfIdentityHash"].orEmpty(),
                holding.rawFields["holderIdentityHash"].orEmpty(),
                kind.orEmpty(),
                holding.asOfDate?.toString().orEmpty(),
                remainder.stripTrailingZeros().toPlainString(),
            ).joinToString("|")
            val occurrence = holdingOccurrences[occurrenceKey] ?: 0
            holdingOccurrences[occurrenceKey] = occurrence + 1
            val event = (IngestLedgerMapper.mapHolding(
                transformed, context,
                occurrenceIndex = occurrence,
                recordedAt = now,
            ) as? MappingResult.Mapped)?.event
            if (event == null) {
                holdingsSkipped++
            } else {
                holdingEvents += event
                insertedNetByScope[scope] =
                    (insertedNetByScope[scope] ?: BigDecimal.ZERO)
                        .add(remainder)
            }
        }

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
        var cancelledRemovedActual = 0
        var reconciliation: ReconciliationSummary? = null
        val committedBatch = try {
            db.withTransaction {
            // Commit-time file-hash re-check inside the
            // transaction (Chavanni commit.py:863-877 reads
            // import_files by sha256 + parser_version in the
            // commit itself): the preview flag alone races a
            // commit/restore of the same file between preview
            // and commit, which would insert a second batch,
            // re-apply cancelled removals and double-remember
            // its legs.
            val commitFileHash = options.fileHash ?: preview.fileHash
            if (!commitFileHash.isNullOrBlank()) {
                db.importDao().getAllSnapshot().firstOrNull {
                    it.id != batchId &&
                        it.status == ImportStatus.COMMITTED &&
                        it.fileHash != null &&
                        it.fileHash.equals(
                            commitFileHash, ignoreCase = true,
                        ) &&
                        it.parserVersion == preview.parserVersion
                }?.let { throw AlreadyImportedSignal(it) }
            }
            // Cancelled-memory staleness, same transaction: a
            // statement reversing a row this preview would
            // insert may have committed since the preview.
            // Inserting now would resurrect the cancelled row;
            // refuse and preview again instead.
            val committedMemory = db.importDao()
                .getCommittedCancelledLegsSnapshot()
                .groupBy { it.importId }
                .map { (importId, rows) ->
                    CancelledLegMemory(
                        importId = importId.toString(),
                        legs = rows.map { row ->
                            CancelledLeg(
                                accountKey = row.accountKey,
                                instrumentKey = row.instrumentKey,
                                eventType = row.eventType,
                                tradeDate = row.tradeDate,
                                quantity = row.quantity,
                                amount = row.amount,
                                folioMasked = row.folioMasked,
                                panMasked = row.panMasked,
                                mfIdentityHash = row.mfIdentityHash,
                                holderIdentityHash =
                                    row.holderIdentityHash,
                            )
                        },
                    )
                }
            val staleRows = staleCancelledMemoryRows(
                preview, committedMemory, plan.insertIndexes,
            )
            check(staleRows.isEmpty()) {
                "Import blocked: row(s) " +
                    staleRows.joinToString() +
                    " were reversed by a statement imported " +
                    "after this preview. Preview the file again."
            }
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
                    fileHash = options.fileHash ?: preview.fileHash,
                    parserVersion = preview.parserVersion,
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

            // Remember this statement's cancelled legs with the
            // batch (Chavanni summary.$.cancelled), same
            // transaction: a later statement still showing the
            // reversed row must not resurrect it. PAN stored in
            // bullet display form, as on the batch row.
            if (preview.cancelled.isNotEmpty()) {
                db.importDao().insertCancelledLegs(
                    preview.cancelled.map { leg ->
                        ImportCancelledLegEntity(
                            id = UUID.randomUUID(),
                            importId = batchId,
                            accountKey = leg.accountKey,
                            instrumentKey = leg.instrumentKey,
                            eventType = leg.eventType,
                            tradeDate = leg.tradeDate,
                            quantity = leg.quantity,
                            amount = leg.amount,
                            folioMasked = leg.folioMasked,
                            panMasked = displayMaskedPan(leg.panMasked),
                            mfIdentityHash = leg.mfIdentityHash,
                            holderIdentityHash = leg.holderIdentityHash,
                        )
                    },
                )
            }

            // Keep the statement's closing balances with the
            // batch (Chavanni reconcile rows), same transaction:
            // Reconcile compares them against the ledger on
            // their statement date long after import, instead
            // of the check evaporating with the preview.
            // Ambiguous-identity holdings are skipped by
            // capture (resolve returns null), never guessed.
            StatementSnapshotStore.entityFor(
                batchId = batchId,
                snapshots = StatementSnapshotStore.capture(
                    batchId = batchId,
                    preview = preview,
                    resolve = { holding ->
                        statementResolver?.resolve(holding)
                            ?.takeIf { it.reviewReason == null }
                            ?.let {
                                Triple(
                                    it.accountId,
                                    it.instrumentId,
                                    it.personId,
                                )
                            }
                    },
                ),
                at = now,
            )?.let { db.feedStateDao().upsert(it) }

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
            // Cancelled-leg removals: reverse the stored copy the
            // statement proves never settled, same transaction.
            // Dedup key "cancelled:<batch>:<id>" is what undo
            // looks for to restore the original.
            val cancelledReversals = plan.cancelledExistingIds
                .filter { it !in insertedReplaceExistingIds }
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
                            dedupKey = "cancelled:$batchId:${original.id}",
                            source = EventSource.SYSTEM,
                        ),
                        reversesEventId = original.id,
                        reason = "Cancelled in statement " +
                            "(${preview.fileName ?: preview.source}); " +
                            "the stored copy never settled",
                    )
                }
            val secondPhase = replaceReversals + cancelledReversals +
                holdingEvents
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
            cancelledRemovedActual = cancelledReversals.count {
                insertedByEventId[it.id] == true
            }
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
                    // Same projection as Holdings (intraday netting,
                    // PAN pooling), or reconciliation disagrees
                    // with the holdings it is checking.
                    ledgerQuantities = ledgerQuantities(
                        allEvents,
                        ProjectionContext.from(
                            db.instrumentDao().observeAllSnapshot()
                                .mapNotNull {
                                    runCatching { it.toDomain() }.getOrNull()
                                },
                            db.accountDao().getAllSnapshot()
                                .mapNotNull {
                                    runCatching { it.toDomain() }.getOrNull()
                                },
                        ),
                    ),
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
                fileHash = options.fileHash ?: preview.fileHash,
                parserVersion = preview.parserVersion,
            )
            }
        } catch (signal: AlreadyImportedSignal) {
            // The exact file committed between preview and
            // commit: original batch, nothing inserted — the
            // same answer as a preview that knew.
            pending.remove(batchId)
            val entity = signal.existing
            return ImportCommitResult(
                batch = ImportBatch(
                    id = entity.id,
                    source = runCatching {
                        SourceKind.valueOf(entity.sourceKind)
                    }.getOrDefault(SourceKind.UNKNOWN),
                    fileName = entity.fileNameSanitised,
                    createdAt = entity.committedAt,
                    status = ImportBatchStatus.COMMITTED,
                    newCount = entity.newCount,
                    duplicateCount = entity.duplicateCount,
                    conflictCount = entity.conflictCount,
                    needsReviewCount = 0,
                    skippedRows = entity.skippedRows,
                    panMasked = entity.panMasked,
                    fileHash = entity.fileHash,
                    parserVersion = entity.parserVersion,
                ),
                inserted = 0,
                duplicatesSkipped = preview.duplicateCount,
                conflictsSkipped = preview.conflictCount,
                needsReviewSkipped = 0,
                alreadyImported = true,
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
            cancelledRemoved = cancelledRemovedActual,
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
        // Same threading rule as commit: mapping/reversal
        // construction off the caller's (Main) thread.
        kotlinx.coroutines.withContext(
            kotlinx.coroutines.Dispatchers.Default,
        ) {
            mutex.withLock { undoLocked(batchId) }
        }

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
            // Rows this batch replaced or removed as statement-
            // cancelled: the batch reversed a pre-existing event
            // (dedup key "replace:<batch>:<id>" /
            // "cancelled:<batch>:<id>"). Undo restores a copy of
            // each such original so the ledger returns to its
            // pre-import state, not to neither version.
            val replaceReversals = db.ledgerEventDao().getAll()
                .mapNotNull { runCatching { it.toDomain() }.getOrNull() }
                .filterIsInstance<Reversal>()
                .filter {
                    it.meta.dedupKey?.startsWith("replace:$batchId:") == true ||
                        it.meta.dedupKey
                            ?.startsWith("cancelled:$batchId:") == true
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
            parserVersion = updated.parserVersion,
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
