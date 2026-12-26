package com.homefolio.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.flow.Flow

/**
 * DAOs for reference data, prices, request log, imports and settings.
 *
 * Cross-DAO atomicity (import commit, undo, delete-data) is the
 * repository's job via `database.withTransaction { ... }` (room-ktx):
 * e.g. commit = insert import + items + events + increment ledger
 * version, all or nothing. UI observes the Flow queries; Room re-emits
 * after each committed transaction.
 *
 * `wipe*` methods exist ONLY for the user-confirmed delete-data plan
 * (core:privacy DeleteDataPlan). They are named to be unmissable in
 * review. Normal operation archives reference rows and appends ledger
 * reversals; it never hard-deletes.
 */

@Dao
interface PersonDao {
    @Query("SELECT * FROM people WHERE archived_at IS NULL ORDER BY display_name ASC")
    fun observeActive(): Flow<List<PersonEntity>>

    @Query("SELECT * FROM people ORDER BY display_name ASC")
    fun observeAll(): Flow<List<PersonEntity>>

    @Query("SELECT * FROM people WHERE id = :id")
    suspend fun getById(id: UUID): PersonEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(person: PersonEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(people: List<PersonEntity>)

    @Update
    suspend fun update(person: PersonEntity)

    @Query("UPDATE people SET archived_at = :at, updated_at = :at WHERE id = :id")
    suspend fun archive(id: UUID, at: Instant)

    /** One-shot snapshot incl. archived rows, for encrypted backup export. */
    @Query("SELECT * FROM people ORDER BY display_name ASC")
    suspend fun getAllSnapshot(): List<PersonEntity>

    /** Delete-data plan ONLY (identity category). Accounts/events referencing people must go first. */
    @Query("DELETE FROM people")
    suspend fun wipeAllPeople()
}

@Dao
interface AccountDao {
    @Query("SELECT * FROM accounts WHERE archived_at IS NULL ORDER BY label ASC")
    fun observeActive(): Flow<List<AccountEntity>>

    @Query(
        "SELECT * FROM accounts WHERE person_id = :personId AND archived_at IS NULL " +
            "ORDER BY label ASC",
    )
    fun observeActiveByPerson(personId: UUID): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts WHERE id = :id")
    suspend fun getById(id: UUID): AccountEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(account: AccountEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(accounts: List<AccountEntity>)

    @Update
    suspend fun update(account: AccountEntity)

    @Query("UPDATE accounts SET archived_at = :at, updated_at = :at WHERE id = :id")
    suspend fun archive(id: UUID, at: Instant)

    /** One-shot snapshot incl. archived rows, for encrypted backup export. */
    @Query("SELECT * FROM accounts ORDER BY label ASC")
    suspend fun getAllSnapshot(): List<AccountEntity>

    /** Delete-data plan ONLY. Ledger events referencing accounts must go first. */
    @Query("DELETE FROM accounts")
    suspend fun wipeAllAccounts()
}

@Dao
interface InstrumentDao {
    @Query("SELECT * FROM instruments ORDER BY name ASC")
    fun observeAll(): Flow<List<InstrumentEntity>>

    /** One-shot snapshot for background price refresh. */
    @Query("SELECT * FROM instruments ORDER BY name ASC")
    suspend fun observeAllSnapshot(): List<InstrumentEntity>

    @Query("SELECT * FROM instruments WHERE id = :id")
    suspend fun getById(id: UUID): InstrumentEntity?

    /** Identity lookup for import matching: ISIN wins when present. */
    @Query("SELECT * FROM instruments WHERE isin = :isin")
    suspend fun findByIsin(isin: String): InstrumentEntity?

    @Query(
        "SELECT * FROM instruments WHERE asset_class = :assetClass AND scheme_code = :schemeCode",
    )
    suspend fun findBySchemeCode(assetClass: String, schemeCode: String): List<InstrumentEntity>

    @Query(
        "SELECT * FROM instruments WHERE asset_class = :assetClass AND symbol = :symbol",
    )
    suspend fun findBySymbol(assetClass: String, symbol: String): List<InstrumentEntity>

    /**
     * ABORT on conflict: a duplicate ISIN means the caller should have
     * reused/merged the existing instrument, and silently ignoring would
     * leave ledger events pointing at a non-existent instrument id.
     */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(instrument: InstrumentEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(instruments: List<InstrumentEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(instruments: List<InstrumentEntity>)

    @Update
    suspend fun update(instrument: InstrumentEntity)

    /** Delete-data plan ONLY. Events/prices referencing instruments must go first. */
    @Query("DELETE FROM instruments")
    suspend fun wipeAllInstruments()
}

@Dao
interface PriceDao {
    /**
     * Insert or refresh one observation. No-regress rule: for the same
     * (instrument, source, as_of) only a strictly later fetch may replace
     * the row, and an older as_of is a different row that can never shadow
     * the newer one in latest-price queries. Requires SQLite >= 3.24
     * UPSERT syntax — satisfied by SQLCipher's bundled SQLite; do not
     * reuse this query against a plain pre-3.24 system SQLite.
     */
    @Query(
        """
        INSERT INTO prices (instrument_id, source, as_of, price, fetched_at, feed_instrument_key, currency)
        VALUES (:instrumentId, :source, :asOf, :price, :fetchedAt, :feedInstrumentKey, :currency)
        ON CONFLICT(instrument_id, source, as_of) DO UPDATE SET
            price = excluded.price,
            fetched_at = excluded.fetched_at,
            feed_instrument_key = excluded.feed_instrument_key,
            currency = excluded.currency
        WHERE excluded.fetched_at > prices.fetched_at
        """,
    )
    suspend fun upsert(
        instrumentId: UUID,
        source: String,
        asOf: LocalDate,
        price: BigDecimal,
        fetchedAt: Instant,
        feedInstrumentKey: String,
        currency: String,
    )

    /** Latest observation for one instrument across sources (newest as-of, then newest fetch). */
    @Query(
        "SELECT * FROM prices WHERE instrument_id = :instrumentId " +
            "ORDER BY as_of DESC, fetched_at DESC LIMIT 1",
    )
    fun observeLatest(instrumentId: UUID): Flow<PriceEntity?>

    /**
     * Latest-as-of rows for every instrument. Ties across sources on the
     * same as-of date return multiple rows; the repository picks the
     * winner (newest fetched_at / source priority, mirroring
     * core:feeds PriceCache.bestFor). A missing instrument here means
     * "no price" — valuation must be NULL, never cost or zero.
     */
    @Query(
        """
        SELECT p.* FROM prices p
        WHERE p.as_of = (SELECT MAX(as_of) FROM prices WHERE instrument_id = p.instrument_id)
        """,
    )
    fun observeLatestForAll(): Flow<List<PriceEntity>>

    /** Price history for one instrument, newest first (charts, TWR periods). */
    @Query(
        "SELECT * FROM prices WHERE instrument_id = :instrumentId " +
            "ORDER BY as_of DESC, fetched_at DESC",
    )
    fun observeHistory(instrumentId: UUID): Flow<List<PriceEntity>>

    @Query("SELECT COUNT(*) FROM prices")
    suspend fun count(): Int

    /** All observations; repository derives latest + previous per instrument. */
    @Query("SELECT * FROM prices ORDER BY instrument_id ASC, as_of ASC, fetched_at ASC")
    fun observeAll(): Flow<List<PriceEntity>>

    /** One-shot snapshot of every observation, for encrypted backup export. */
    @Query("SELECT * FROM prices ORDER BY instrument_id ASC, as_of ASC, fetched_at ASC")
    suspend fun getAllSnapshot(): List<PriceEntity>

    /** Delete-data plan ONLY (price-cache category; also auto-included when holdings/identity are deleted). */
    @Query("DELETE FROM prices")
    suspend fun wipeAllPrices()
}

/** Convenience wrapper so callers can pass a whole [PriceEntity]. */
suspend fun PriceDao.upsert(price: PriceEntity) = upsert(
    instrumentId = price.instrumentId,
    source = price.source,
    asOf = price.asOf,
    price = price.price,
    fetchedAt = price.fetchedAt,
    feedInstrumentKey = price.feedInstrumentKey,
    currency = price.currency,
)

@Dao
interface RequestLogDao {
    /** Append-only in normal operation; every attempt is recorded, including blocked ones. */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entry: RequestLogEntity)

    @Query("SELECT * FROM request_log ORDER BY timestamp DESC, id DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<RequestLogEntity>>

    @Query(
        "SELECT * FROM request_log WHERE source = :source " +
            "ORDER BY timestamp DESC, id DESC LIMIT :limit",
    )
    fun observeRecentForSource(source: String, limit: Int): Flow<List<RequestLogEntity>>

    @Query("SELECT COALESCE(SUM(response_bytes), 0) FROM request_log")
    suspend fun totalResponseBytes(): Long

    /**
     * Retention cap (mirrors core:feeds RequestLog maxEntries = 500):
     * keep the newest [keep] rows, drop the rest. This is log rotation,
     * not ledger deletion; the privacy centre shows the retained window.
     */
    @Query(
        """
        DELETE FROM request_log
        WHERE id NOT IN (SELECT id FROM request_log ORDER BY timestamp DESC, id DESC LIMIT :keep)
        """,
    )
    suspend fun pruneToNewest(keep: Int)

    /** Delete-data plan ONLY (request-log category; also auto-included when holdings/identity are deleted). */
    @Query("DELETE FROM request_log")
    suspend fun wipeAllRequestLog()

    companion object {
        const val DEFAULT_LIMIT = 500
    }
}

@Dao
interface ImportDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertImport(importBatch: ImportEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertItems(items: List<ImportItemEntity>)

    @Query("SELECT * FROM imports ORDER BY committed_at DESC")
    fun observeAll(): Flow<List<ImportEntity>>

    /** History list with the number of events each batch actually inserted. */
    @Query(
        """
        SELECT i.*, COUNT(it.id) AS inserted_count FROM imports i
        LEFT JOIN import_items it
          ON it.import_id = i.id AND it.event_id IS NOT NULL
         AND it.classification IN ('NEW', 'CONFLICT')
        GROUP BY i.id
        ORDER BY i.committed_at DESC
        """,
    )
    fun observeAllWithInsertedCount(): Flow<List<ImportWithInsertedCount>>

    @Query("SELECT * FROM imports WHERE id = :id")
    suspend fun getById(id: UUID): ImportEntity?

    /** "You already imported this file" check by content hash. */
    @Query("SELECT * FROM imports WHERE file_hash = :fileHash ORDER BY committed_at DESC")
    suspend fun findByFileHash(fileHash: String): List<ImportEntity>

    @Query("SELECT * FROM import_items WHERE import_id = :importId ORDER BY source_row ASC")
    suspend fun itemsForImport(importId: UUID): List<ImportItemEntity>

    /** One-shot snapshots of every batch/item, for encrypted backup export. */
    @Query("SELECT * FROM imports ORDER BY committed_at ASC")
    suspend fun getAllSnapshot(): List<ImportEntity>

    @Query("SELECT * FROM import_items ORDER BY import_id ASC, source_row ASC")
    suspend fun getAllItemsSnapshot(): List<ImportItemEntity>

    /**
     * Events an undo of this batch must reverse: created by the batch
     * (classification NEW) and not already reversed individually.
     * The repository appends one REVERSAL per returned event and marks
     * the batch UNDONE, in a single transaction. DUPLICATE items are
     * excluded — those events predate the batch.
     */
    @Query(
        """
        SELECT e.* FROM ledger_events e
        JOIN import_items i ON i.event_id = e.id
        WHERE i.import_id = :importId
          AND i.classification IN ('NEW', 'CONFLICT')
          AND e.id NOT IN (SELECT reversal_of FROM ledger_events WHERE reversal_of IS NOT NULL)
        ORDER BY e.recorded_at ASC, e.id ASC
        """,
    )
    suspend fun undoableEvents(importId: UUID): List<LedgerEventEntity>

    @Query("UPDATE imports SET status = 'UNDONE', undone_at = :at WHERE id = :id")
    suspend fun markUndone(id: UUID, at: Instant)

    /** Delete-data plan ONLY. Items reference imports/events, so wipe items first. */
    @Query("DELETE FROM import_items")
    suspend fun wipeAllImportItems()

    /** Delete-data plan ONLY. Ledger events reference imports, so wipe events before imports. */
    @Query("DELETE FROM imports")
    suspend fun wipeAllImports()
}

@Dao
interface SettingsDao {
    @Query("SELECT * FROM settings WHERE id = 1")
    fun observe(): Flow<SettingsEntity?>

    @Query("SELECT * FROM settings WHERE id = 1")
    suspend fun get(): SettingsEntity?

    /** Seed the singleton row on first run; IGNORE keeps an existing row untouched. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(settings: SettingsEntity): Long

    @Update
    suspend fun update(settings: SettingsEntity)

    /**
     * Bump the derived-state version. Call inside the same transaction as
     * every ledger commit/reversal so caches can never observe new events
     * under the old version.
     */
    @Query("UPDATE settings SET ledger_version = ledger_version + 1, updated_at = :at WHERE id = 1")
    suspend fun incrementLedgerVersion(at: Instant)

    @Query("SELECT * FROM feed_source_toggles")
    fun observeFeedToggles(): Flow<List<FeedSourceToggleEntity>>

    /** One-shot toggles for background price refresh, keyed by source name. */
    @Query("SELECT * FROM feed_source_toggles")
    suspend fun feedTogglesSnapshot(): List<FeedSourceToggleEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFeedToggle(toggle: FeedSourceToggleEntity)

    /** Revoking consent clears toggles so re-granting starts from source defaults (core:feeds). */
    @Query("DELETE FROM feed_source_toggles")
    suspend fun clearFeedToggles()

    /** Delete-data plan ONLY (consent & settings category). */
    @Query("DELETE FROM feed_source_toggles")
    suspend fun wipeAllFeedToggles()

    /** Delete-data plan ONLY (consent & settings category). */
    @Query("DELETE FROM settings")
    suspend fun wipeSettings()
}


/** [ImportEntity] plus how many ledger events the batch inserted. */
data class ImportWithInsertedCount(
    @androidx.room.Embedded val importBatch: ImportEntity,
    @androidx.room.ColumnInfo(name = "inserted_count") val insertedCount: Int,
)
