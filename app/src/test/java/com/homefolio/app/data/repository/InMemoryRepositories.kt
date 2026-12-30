package com.homefolio.app.data.repository

import com.homefolio.app.data.importing.StatementIdentityResolver
import com.homefolio.app.data.importing.ledgerQuantities
import com.homefolio.app.data.importing.ledgerQuantitiesByAccount
import com.homefolio.app.data.importing.needsReviewRows
import com.homefolio.app.data.importing.planImportRows
import com.homefolio.app.data.importing.reconcileStatement
import com.homefolio.app.data.importing.statementClosingLines
import com.homefolio.app.data.importing.unexplainedOpeningRemainder
import com.homefolio.app.data.importing.validateNeedsReviewEdit
import com.homefolio.app.data.importing.withMeta
import com.homefolio.app.data.mapper.ImportIdentityResolver
import com.homefolio.app.data.mapper.IngestLedgerMapper
import com.homefolio.app.data.mapper.MappingResult
import com.homefolio.app.data.model.PortfolioData
import com.homefolio.feeds.FeedSource
import com.homefolio.feeds.RequestLog
import com.homefolio.feeds.RequestLogEntry
import com.homefolio.ingest.CancelledLeg
import com.homefolio.ingest.CancelledLegMemory
import com.homefolio.ingest.ImportPreview
import com.homefolio.ingest.SourceKind
import com.homefolio.ingest.staleCancelledMemoryRows
import com.homefolio.ledger.AppendOnlyLedger
import com.homefolio.ledger.AppendResult
import com.homefolio.model.BusinessDates
import com.homefolio.model.Buy
import com.homefolio.model.DividendReinvest
import com.homefolio.model.EventMeta
import com.homefolio.model.EventSource
import com.homefolio.model.LedgerEvent
import com.homefolio.model.OpeningLot
import com.homefolio.model.Reversal
import com.homefolio.model.Sell
import com.homefolio.model.TransferIn
import com.homefolio.model.TransferOut
import com.homefolio.privacy.AmountVisibility
import com.homefolio.privacy.AppLockPolicy
import com.homefolio.privacy.DataCategory
import com.homefolio.privacy.DeleteDataPlan
import java.math.BigDecimal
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
        /** Cancelled legs remembered with the batch, as in Room. */
        val cancelledLegs: List<CancelledLeg> = emptyList(),
    )

    private val pending = mutableMapOf<UUID, PendingBatch>()
    private val mutex = Mutex()
    private val batches = MutableStateFlow<List<ImportBatch>>(emptyList())

    override fun observeBatches(): Flow<List<ImportBatch>> = batches.asStateFlow()

    private val cancelledMemory =
        MutableStateFlow<List<CancelledLegMemory>>(emptyList())

    override fun observeCancelledLegMemory():
        Flow<List<CancelledLegMemory>> = cancelledMemory.asStateFlow()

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
            fileHash = preview.fileHash,
            parserVersion = preview.parserVersion,
        )
        pending[batch.id] = PendingBatch(
            batch, preview, resolver,
            cancelledLegs = preview.cancelled,
        )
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
        // Commit-time file-hash re-check, as in Room's
        // transaction: a same-file commit between preview and
        // commit answers already-imported even when the
        // preview flag did not know.
        val commitFileHash = options.fileHash ?: preview.fileHash
        val alreadyCommitted = synchronized(this) {
            pending.values.firstOrNull {
                it.batch.id != batchId &&
                    it.batch.status == ImportBatchStatus.COMMITTED &&
                    it.batch.fileHash != null &&
                    commitFileHash != null &&
                    it.batch.fileHash.equals(
                        commitFileHash, ignoreCase = true,
                    ) &&
                    it.batch.parserVersion == preview.parserVersion
            }?.batch
        }
        if (preview.alreadyImported || alreadyCommitted != null) {
            // As in Room: original batch, nothing inserted.
            val existing = checkNotNull(alreadyCommitted) {
                "This file is no longer imported; preview it " +
                    "again before committing."
            }
            return ImportCommitResult(
                batch = existing,
                inserted = 0,
                duplicatesSkipped = preview.duplicateCount,
                conflictsSkipped = preview.conflictCount,
                needsReviewSkipped = 0,
                alreadyImported = true,
            )
        }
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
        // Cancelled-memory staleness, as in Room.
        val staleRows = staleCancelledMemoryRows(
            preview, cancelledMemory.value, plan.insertIndexes,
        )
        check(staleRows.isEmpty()) {
            "Import blocked: row(s) " + staleRows.joinToString() +
                " were reversed by a statement imported after " +
                "this preview. Preview the file again."
        }
        // Effective row per index: a valid included edit replaces
        // the statement row; an invalid included edit on an
        // insert row refuses the commit, as in Room.
        var invalidEdits = 0
        val invalidInsertRows = mutableListOf<String>()
        val effective = preview.transactions.associate { row ->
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
            // Settled-remainder / released quantity, as in Room.
            row.index to tx?.let { t ->
                plan.quantityOverrides[row.index]
                    ?.let { q -> t.copy(quantity = q) } ?: t
            }
        }
        // Map per preview index with occurrence counting over
        // every row, exactly as Room does, so dedup identities
        // in tests match production.
        check(invalidInsertRows.isEmpty()) {
            "Import blocked: fix or exclude the edited row(s). " +
                invalidInsertRows.joinToString(" ")
        }
        val mappedByIndex = mutableMapOf<Int, MappingResult>()
        val seenFingerprints = mutableMapOf<String, Int>()
        for (row in preview.transactions) {
            val effectiveTx = effective[row.index] ?: row.transaction
            val key = IngestLedgerMapper.dedupKeyFor(effectiveTx)
            val occurrence = seenFingerprints[key] ?: 0
            seenFingerprints[key] = occurrence + 1
            if (row.index in plan.insertIndexes &&
                effective[row.index] != null
            ) {
                mappedByIndex[row.index] = IngestLedgerMapper.map(
                    effectiveTx,
                    entry.resolver.resolve(effectiveTx),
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

        // Holding consumption mirrors RoomImportRepository
        // folio-scoped (account+instrument, never instrument
        // alone: the same ISIN in two folios must not explain
        // each other):
        // - closing snapshots (openingLot=false) are reconcile
        //   only, non-committable;
        // - snapshot-reconcile holdings are consumed into an
        //   unexplained-remainder opening lot (cost unknown):
        //   detailed opening units enter the ledger exactly
        //   once, and a re-import whose existing quantity
        //   already reaches closing adds nothing;
        // - explicit opening lots (summary/MFCentral/
        //   depository) likewise add only the unexplained
        //   remainder.
        val statementResolver = entry.resolver as? StatementIdentityResolver
        val existingEvents = beforeCommit.events
        val existingByScope = ledgerQuantitiesByAccount(existingEvents)
            .toMutableMap()
        // Rows this commit reverses (replace/cancelled) leave
        // the effective existing quantity.
        val planReversedIds = plan.replaceExistingIds.values.toSet() +
            plan.cancelledExistingIds
        for (event in existingEvents) {
            if (event.id !in planReversedIds) continue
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
            val tx = effective[index] ?: continue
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
        statementResolver?.let { resolver ->
            source.ensureReferenceData(
                resolver.plannedPeople.values.toList(),
                resolver.plannedAccounts.values.toList(),
                resolver.plannedInstruments.values.toList(),
            )
        }
        val events = mappedByIndex.values
            .filterIsInstance<MappingResult.Mapped>()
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
        // Cancelled-leg removals, as in Room: reverse the stored
        // copy; undo restores it via replacedOriginals.
        val cancelledOriginals = plan.cancelledExistingIds
            .filter { id -> replacedOriginals.none { it.id == id } }
            .mapNotNull { id -> before.events.firstOrNull { it.id == id } }
            .filter { it.id !in alreadyReversed && it !is Reversal }
        val cancelledReversals = cancelledOriginals.map { original ->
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
                reason = "Cancelled in statement; the stored copy " +
                    "never settled",
            )
        }
        val results = source.appendEvents(
            replaceReversals + cancelledReversals + events,
        )
        val insertedEvents = results
            .drop(replaceReversals.size + cancelledReversals.size)
            .filterIsInstance<AppendResult.Appended>().map { it.event }
        val cancelledRemoved = results
            .drop(replaceReversals.size)
            .take(cancelledReversals.size)
            .count { it is AppendResult.Appended }
        val needsReviewSkipped = mappedByIndex.values
            .count { it is MappingResult.NeedsReview } +
            invalidEdits + holdingsSkipped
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
            fileHash = options.fileHash ?: preview.fileHash,
            parserVersion = preview.parserVersion,
        )
        synchronized(this) {
            pending[batchId] = entry.copy(
                batch = updated,
                insertedEvents = insertedEvents,
                replacedOriginals = replacedOriginals + cancelledOriginals,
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
            cancelledRemoved = cancelledRemoved,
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
        cancelledMemory.value = pending.values
            .filter {
                it.batch.status == ImportBatchStatus.COMMITTED &&
                    it.batch.source in setOf(
                        SourceKind.CAMS_CAS, SourceKind.KFINTECH_CAS,
                        SourceKind.MFCENTRAL_CAS,
                    ) &&
                    it.cancelledLegs.isNotEmpty()
            }
            .map {
                CancelledLegMemory(
                    it.batch.id.toString(), it.cancelledLegs,
                )
            }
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
