package com.homefolio.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.flow.Flow

/**
 * Insert-only access to the append-only ledger.
 *
 * There is deliberately NO @Update and NO per-row @Delete here:
 * corrections and import undo append REVERSAL events (see
 * ImportDao.undoableEvents), so the audit trail is complete and replay
 * is deterministic. The single exception is [wipeAllEvents], which exists
 * only for the user-confirmed delete-data plan (core:privacy) — deleting
 * holdings is the one deliberate break in append-only, and it must also
 * drop prices + request log so no remnant reveals what was held.
 *
 * Inserts use IGNORE so re-import is idempotent: a row whose id or
 * (dedup_key, occurrence_index) already exists is skipped and reported
 * as -1, mirroring core:ledger AppendResult.Duplicate. Callers must
 * check the returned row ids — IGNORE also swallows a reversal_of
 * uniqueness clash (double reversal), which the app must surface as
 * "already reversed", not as success.
 *
 * Read order here is stable storage order only (recorded_at, id).
 * Projection order (IST business date, same-day type priority, ...) is
 * core:ledger LedgerOrdering's job, applied after mapping to domain
 * events; do not encode it in SQL where it would drift from the ledger.
 */
@Dao
interface LedgerEventDao {

    /** Returns the new row id, or -1 if ignored as a duplicate. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(event: LedgerEventEntity): Long

    /** Returns one row id per input; -1 marks each ignored duplicate. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(events: List<LedgerEventEntity>): List<Long>

    @Query("SELECT * FROM ledger_events ORDER BY recorded_at ASC, id ASC")
    fun observeAll(): Flow<List<LedgerEventEntity>>

    @Query("SELECT * FROM ledger_events ORDER BY recorded_at ASC, id ASC")
    suspend fun getAll(): List<LedgerEventEntity>

    /** Family scope is [observeAll]; this is PanScope.PersonScope. Unattributed (NULL person) rows are excluded. */
    @Query(
        "SELECT * FROM ledger_events WHERE person_id = :personId " +
            "ORDER BY recorded_at ASC, id ASC",
    )
    fun observeByPerson(personId: UUID): Flow<List<LedgerEventEntity>>

    @Query(
        "SELECT * FROM ledger_events WHERE account_id = :accountId " +
            "ORDER BY recorded_at ASC, id ASC",
    )
    fun observeByAccount(accountId: UUID): Flow<List<LedgerEventEntity>>

    @Query(
        "SELECT * FROM ledger_events WHERE instrument_id = :instrumentId " +
            "ORDER BY recorded_at ASC, id ASC",
    )
    fun observeByInstrument(instrumentId: UUID): Flow<List<LedgerEventEntity>>

    @Query("SELECT * FROM ledger_events WHERE id = :id")
    suspend fun getById(id: UUID): LedgerEventEntity?

    @Query("SELECT COUNT(*) FROM ledger_events")
    fun observeCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM ledger_events")
    suspend fun count(): Int

    /** Existing event for a dedup identity, for duplicate reporting in import review. */
    @Query(
        "SELECT * FROM ledger_events WHERE dedup_key = :dedupKey " +
            "AND occurrence_index = :occurrenceIndex",
    )
    suspend fun findByDedupIdentity(dedupKey: String, occurrenceIndex: Int): LedgerEventEntity?

    /** Ids of all events that have been reversed (audit / effective-view computation). */
    @Query("SELECT reversal_of FROM ledger_events WHERE reversal_of IS NOT NULL")
    suspend fun reversedEventIds(): List<UUID>

    @Query("SELECT EXISTS(SELECT 1 FROM ledger_events WHERE reversal_of = :eventId)")
    suspend fun isReversed(eventId: UUID): Boolean

    /**
     * Dated events up to an IST as-of date, plus undated events (which the
     * ledger includes in as-of projections). Reversal applicability by
     * date is decided in core:ledger, not here.
     */
    @Query(
        "SELECT * FROM ledger_events WHERE business_date IS NULL OR business_date <= :asOf " +
            "ORDER BY recorded_at ASC, id ASC",
    )
    suspend fun getAsOf(asOf: LocalDate): List<LedgerEventEntity>

    /**
     * Delete-data plan ONLY (holdings category). Never call in normal
     * operation. FK order: import_items referencing events must be wiped
     * first (ImportDao.wipeAllImportItems), then events, then imports.
     */
    @Query("DELETE FROM ledger_events")
    suspend fun wipeAllEvents()
}
