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

    /** Existing row for an ISIN (unique index), for collision healing. */
    @Query("SELECT * FROM instruments WHERE isin = :isin")
    suspend fun getByIsin(isin: String): InstrumentEntity?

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

    /** Record the AMFI category heading seen on price refresh (tax class input). */
    @Query(
        "UPDATE instruments SET amfi_category = :category, updated_at = :at WHERE id = :id",
    )
    suspend fun updateAmfiCategory(id: UUID, category: String, at: Instant)

    /**
     * Backfill the AMFI scheme code an ISIN match proved (Chavanni
     * amfi.py: amfi_code = COALESCE(new, old) — the matched row's code
     * wins over a stale saved one). Targeted column update, like
     * [updateAmfiCategory], so a concurrent edit is never reverted.
     */
    @Query(
        "UPDATE instruments SET scheme_code = :schemeCode, updated_at = :at WHERE id = :id",
    )
    suspend fun updateSchemeCode(id: UUID, schemeCode: String, at: Instant)

    /**
     * Backfill an exchange symbol only when none is saved (Chavanni
     * nse_bhavcopy.py: ticker = COALESCE(ticker, symbol)); a saved
     * symbol is never overwritten by a bulk-file match. An empty
     * string is "none saved" too — plain COALESCE(symbol, ...) kept
     * '' forever, so the backfill silently never landed. The proving
     * exchange is recorded in the same update, only when the symbol
     * was actually backfilled.
     */
    @Query(
        "UPDATE instruments SET " +
            "symbol_exchange = CASE WHEN symbol IS NULL OR symbol = '' " +
            "THEN :exchange ELSE symbol_exchange END, " +
            "symbol = CASE WHEN symbol IS NULL OR symbol = '' " +
            "THEN :symbol ELSE symbol END, " +
            "updated_at = :at WHERE id = :id",
    )
    suspend fun updateSymbolIfMissing(
        id: UUID,
        symbol: String,
        exchange: String?,
        at: Instant,
    )

    /**
     * Recognition backfill (bulk registry): fill only what is missing.
     * A saved name is replaced only when it is a placeholder (blank, the
     * ISIN itself, or "Unknown instrument"); asset class only moves out
     * of OTHER; sector/cap only fill when empty. Targeted columns so a
     * concurrent edit is never reverted. Null parameters keep the
     * stored value (COALESCE), except name/class which need the
     * placeholder/OTHER guard in SQL.
     */
    @Query(
        "UPDATE instruments SET " +
            "name = CASE WHEN :name IS NOT NULL AND " +
            "(trim(name) = '' OR upper(name) = upper(COALESCE(isin, '')) OR " +
            "name = 'Unknown instrument') THEN :name ELSE name END, " +
            "asset_class = CASE WHEN :assetClass IS NOT NULL AND " +
            "asset_class = 'OTHER' THEN :assetClass ELSE asset_class END, " +
            "scheme_code = COALESCE(NULLIF(trim(scheme_code), ''), :schemeCode), " +
            "symbol_exchange = CASE WHEN symbol IS NULL OR symbol = '' " +
            "THEN COALESCE(:symbolExchange, symbol_exchange) " +
            "ELSE symbol_exchange END, " +
            "symbol = COALESCE(NULLIF(trim(symbol), ''), :symbol), " +
            "sector = COALESCE(NULLIF(trim(sector), ''), :sector), " +
            "market_cap = COALESCE(NULLIF(trim(market_cap), ''), :marketCap), " +
            "updated_at = :at WHERE id = :id",
    )
    suspend fun applyRecognitionBackfill(
        id: UUID,
        name: String?,
        assetClass: String?,
        schemeCode: String?,
        symbol: String?,
        symbolExchange: String?,
        sector: String?,
        marketCap: String?,
        at: Instant,
    )

    /** Sector/cap fill-only update (equity metadata / industry votes). */
    @Query(
        "UPDATE instruments SET " +
            "sector = COALESCE(NULLIF(trim(sector), ''), :sector), " +
            "market_cap = COALESCE(NULLIF(trim(market_cap), ''), :marketCap), " +
            "updated_at = :at WHERE id = :id",
    )
    suspend fun backfillSectorCap(
        id: UUID,
        sector: String?,
        marketCap: String?,
        at: Instant,
    )

    /**
     * Delete-data plan ONLY: clear feed-proved symbol provenance
     * when the price cache (or the instruments themselves) is
     * wiped, so a surviving instrument row never keeps claiming
     * an exchange a deleted cache proved.
     */
    @Query("UPDATE instruments SET symbol_exchange = NULL")
    suspend fun clearAllSymbolExchange()

    /** Delete-data plan ONLY: sector/cap are bulk reference data. */
    @Query("UPDATE instruments SET sector = NULL, market_cap = NULL")
    suspend fun clearAllSectorCap()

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
        INSERT INTO prices (instrument_id, source, as_of, price, prev_close, fetched_at, feed_instrument_key, currency)
        VALUES (:instrumentId, :source, :asOf, :price, :prevClose, :fetchedAt, :feedInstrumentKey, :currency)
        ON CONFLICT(instrument_id, source, as_of) DO UPDATE SET
            price = excluded.price,
            prev_close = excluded.prev_close,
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
        prevClose: BigDecimal?,
        fetchedAt: Instant,
        feedInstrumentKey: String,
        currency: String,
    )

    /**
     * Insert-or-ignore batch (Chavanni historical_mf.py:
     * ON CONFLICT(instrument_id, as_of, source) DO NOTHING). The bulk
     * archive must never overwrite a price another source already
     * proved for the same day; [upsert] is for latest-file refresh.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertPricesIgnore(prices: List<PriceEntity>): List<Long>

    /** Dates already priced by one source, per instrument (AMFI skip set). */
    @Query(
        "SELECT instrument_id, as_of FROM prices WHERE source = :source",
    )
    suspend fun datesBySource(source: String): List<PriceDateRow>

    /** All observations; repository derives latest + previous per instrument. */
    @Query("SELECT * FROM prices ORDER BY instrument_id ASC, as_of ASC, fetched_at ASC")
    fun observeAll(): Flow<List<PriceEntity>>

    /** One-shot snapshot of every observation, for encrypted backup export. */
    @Query("SELECT * FROM prices ORDER BY instrument_id ASC, as_of ASC, fetched_at ASC")
    suspend fun getAllSnapshot(): List<PriceEntity>

    /** Delete-data plan ONLY (price-cache category; also auto-included when holdings/identity are deleted). */
    @Query("DELETE FROM prices")
    suspend fun wipeAllPrices()

    /** Chavanni copy: a zero/negative cash balance clears its price. */
    @Query(
        "DELETE FROM prices WHERE instrument_id = :instrumentId " +
            "AND source = :source",
    )
    suspend fun deletePricesForSource(instrumentId: UUID, source: String)
}

/** Convenience wrapper so callers can pass a whole [PriceEntity]. */
suspend fun PriceDao.upsert(price: PriceEntity) = upsert(
    instrumentId = price.instrumentId,
    source = price.source,
    asOf = price.asOf,
    price = price.price,
    prevClose = price.prevClose,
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

    @Query("SELECT COALESCE(SUM(response_bytes), 0) FROM request_log")
    suspend fun totalResponseBytes(): Long

    /** One-shot newest-first snapshot, for background refresh bookkeeping. */
    @Query("SELECT * FROM request_log ORDER BY timestamp DESC, id DESC LIMIT :limit")
    suspend fun recentSnapshot(limit: Int): List<RequestLogEntity>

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

    /**
     * Provenance of every ledger event an import created or matched:
     * the batch's source kind and the source row's external id.
     * Ordered so the batch that created the event (NEW/CONFLICT)
     * wins over a later batch that merely matched it as a
     * DUPLICATE, earliest first within each class; callers keep
     * the first row per event.
     */
    @Query(
        """
        SELECT it.event_id AS event_id, i.source_kind AS source_kind,
               it.external_id AS external_id
        FROM import_items it
        JOIN imports i ON i.id = it.import_id
        WHERE it.event_id IS NOT NULL
        ORDER BY CASE WHEN it.classification IN ('NEW', 'CONFLICT')
                      THEN 0 ELSE 1 END,
                 i.committed_at ASC, it.id ASC
        """,
    )
    fun observeProvenance(): Flow<List<ImportProvenanceRow>>

    @Query("SELECT * FROM imports WHERE id = :id")
    suspend fun getById(id: UUID): ImportEntity?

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

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertCancelledLegs(legs: List<ImportCancelledLegEntity>)

    /**
     * Cancelled legs remembered by COMMITTED folio-CAS batches
     * (Chavanni `_cancelled_counts` reads only committed
     * cas_cams/cas_kfintech/cas_mfcentral files): undoing a
     * batch drops its legs from this set with it.
     */
    @Query(
        """
        SELECT l.* FROM import_cancelled_legs l
        JOIN imports i ON i.id = l.import_id
        WHERE i.status = 'COMMITTED'
          AND i.source_kind IN ('CAMS_CAS', 'KFINTECH_CAS', 'MFCENTRAL_CAS')
        ORDER BY i.committed_at ASC, l.id ASC
        """,
    )
    fun observeCommittedCancelledLegs(): Flow<List<ImportCancelledLegEntity>>

    /** One-shot form of [observeCommittedCancelledLegs], for
     *  the commit transaction's staleness re-check. */
    @Query(
        """
        SELECT l.* FROM import_cancelled_legs l
        JOIN imports i ON i.id = l.import_id
        WHERE i.status = 'COMMITTED'
          AND i.source_kind IN ('CAMS_CAS', 'KFINTECH_CAS', 'MFCENTRAL_CAS')
        ORDER BY i.committed_at ASC, l.id ASC
        """,
    )
    suspend fun getCommittedCancelledLegsSnapshot():
        List<ImportCancelledLegEntity>

    /** One-shot snapshot of every remembered leg, for encrypted backup export. */
    @Query("SELECT * FROM import_cancelled_legs ORDER BY import_id ASC, id ASC")
    suspend fun getAllCancelledLegsSnapshot(): List<ImportCancelledLegEntity>

    /** Delete-data plan ONLY. Legs reference imports, so wipe legs first. */
    @Query("DELETE FROM import_cancelled_legs")
    suspend fun wipeAllCancelledLegs()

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

    /**
     * Targeted column updates: a whole-row @Update from a stale read
     * would silently revert concurrent ledger_version increments (or
     * consent/lock changes) made by other repositories.
     */
    @Query(
        "UPDATE settings SET feed_consent_state = :state, " +
            "feed_consent_decided_at = :decidedAt, updated_at = :at WHERE id = 1",
    )
    suspend fun updateFeedConsent(state: String, decidedAt: Instant?, at: Instant)

    @Query(
        "UPDATE settings SET app_lock_method = :method, " +
            "auto_lock_seconds = :autoLockSeconds, hide_in_recents = :hideInRecents, " +
            "mask_amounts_while_locked = :maskAmountsWhileLocked, updated_at = :at WHERE id = 1",
    )
    suspend fun updateAppLock(
        method: String,
        autoLockSeconds: Long,
        hideInRecents: Boolean,
        maskAmountsWhileLocked: Boolean,
        at: Instant,
    )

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

/** One import item's provenance for its ledger event. */
data class ImportProvenanceRow(
    @androidx.room.ColumnInfo(name = "event_id") val eventId: UUID,
    @androidx.room.ColumnInfo(name = "source_kind") val sourceKind: String,
    @androidx.room.ColumnInfo(name = "external_id") val externalId: String?,
)

/**
 * Persisted feed bookkeeping (see FeedStateEntity). Key/value rows
 * written by price refresh in one transaction per pass; a missing
 * row means empty state, never an error. The app layer also keeps
 * per-import statement closing-balance snapshots here under its
 * own key prefix (StatementSnapshotStore): same encrypted store,
 * same delete-all/restore wipe, no schema change.
 */
@Dao
interface FeedStateDao {
    @Query("SELECT * FROM feed_state")
    suspend fun getAllSnapshot(): List<FeedStateEntity>

    @Query("SELECT * FROM feed_state")
    fun observeAll(): Flow<List<FeedStateEntity>>

    @Query("SELECT * FROM feed_state WHERE key = :key")
    suspend fun get(key: String): FeedStateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(rows: List<FeedStateEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(row: FeedStateEntity)

    /** Delete-data plan ONLY (consent & settings / price-cache category). */
    @Query("DELETE FROM feed_state")
    suspend fun wipeAllFeedState()

    /**
     * Delete-data plan, price-cache/consent categories only: feed
     * bookkeeping goes, but rows under [keepPrefix] (statement
     * snapshots, which describe the ledger, not the price cache)
     * survive. Holdings/identity deletes and backup restore use
     * [wipeAllFeedState] instead. substr comparison, not LIKE:
     * prefixes contain `_`, a LIKE wildcard.
     */
    @Query(
        "DELETE FROM feed_state " +
            "WHERE substr(key, 1, length(:keepPrefix)) <> :keepPrefix",
    )
    suspend fun wipeFeedStateExceptPrefix(keepPrefix: String)

    /**
     * Price-cache wipe: feed bookkeeping goes, but statement
     * snapshots AND the Chavanni-copy tenant (identity map +
     * preserved rows, which describe the ledger, not the cache)
     * survive. substr, not LIKE, as above.
     */
    @Query(
        "DELETE FROM feed_state " +
            "WHERE substr(key, 1, length(:keepPrefixA)) <> :keepPrefixA " +
            "AND substr(key, 1, length(:keepPrefixB)) <> :keepPrefixB",
    )
    suspend fun wipeFeedStateExceptPrefixes(
        keepPrefixA: String,
        keepPrefixB: String,
    )

    /**
     * Ledger-replace paths only (sample load / manual start):
     * rows under [deletePrefix] (statement snapshots) describe
     * the replaced ledger and must not outlive it as orphans,
     * while feed bookkeeping for this device survives.
     * substr comparison, not LIKE, as above.
     */
    @Query(
        "DELETE FROM feed_state " +
            "WHERE substr(key, 1, length(:deletePrefix)) = :deletePrefix",
    )
    suspend fun wipeFeedStateWithPrefix(deletePrefix: String)
}

/**
 * Bulk-download reference data (DB v7): MF disclosures + ISIN registry.
 * Replace rules live with the callers' transactions: disclosure
 * delete+insert per scheme/month/source, registry upsert-merged in
 * Chavanni source order. A failed/cancelled sync writes nothing here.
 */
@Dao
interface BulkDao {
    @Query(
        "DELETE FROM mf_portfolio_holdings " +
            "WHERE scheme_id = :schemeId AND month = :month AND source = :source",
    )
    suspend fun deleteDisclosures(schemeId: UUID, month: String, source: String)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertDisclosures(rows: List<MfPortfolioHoldingEntity>)

    /** Merge-restore / re-copy: existing disclosure ids win. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertDisclosuresIgnore(
        rows: List<MfPortfolioHoldingEntity>,
    ): List<Long>

    /** All stored disclosure rows, newest month first per scheme. */
    @Query(
        "SELECT * FROM mf_portfolio_holdings " +
            "ORDER BY scheme_id ASC, month DESC, holding_name ASC",
    )
    suspend fun getAllDisclosures(): List<MfPortfolioHoldingEntity>

    @Query("SELECT * FROM mf_portfolio_holdings ORDER BY scheme_id ASC, month DESC")
    fun observeDisclosures(): Flow<List<MfPortfolioHoldingEntity>>

    @Query("SELECT COUNT(*) FROM mf_portfolio_holdings")
    suspend fun disclosureCount(): Int

    /**
     * Backfill sector/market-cap on disclosure rows that lack them
     * (Chavanni equity_metadata.py mf_holdings update: COALESCE fill,
     * never overwrite a published value).
     */
    @Query(
        "UPDATE mf_portfolio_holdings SET " +
            "market_cap = COALESCE(NULLIF(trim(market_cap), ''), :marketCap), " +
            "sector = COALESCE(NULLIF(trim(sector), ''), :sector) " +
            "WHERE UPPER(holding_isin) = :isin AND " +
            "(market_cap IS NULL OR trim(market_cap) = '' OR " +
            "sector IS NULL OR trim(sector) = '')",
    )
    suspend fun backfillDisclosureMeta(
        isin: String,
        sector: String?,
        marketCap: String?,
    ): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRegistry(rows: List<IsinRegistryEntity>)

    @Query("SELECT * FROM isin_registry ORDER BY isin ASC")
    suspend fun getAllRegistry(): List<IsinRegistryEntity>

    @Query("SELECT * FROM isin_registry WHERE isin IN (:isins)")
    suspend fun getRegistry(isins: List<String>): List<IsinRegistryEntity>

    @Query("SELECT COUNT(*) FROM isin_registry")
    suspend fun registryCount(): Int

    /** Delete-data plan ONLY (price-cache/reference category). */
    @Query("DELETE FROM mf_portfolio_holdings")
    suspend fun wipeAllDisclosures()

    /** Delete-data plan ONLY (price-cache/reference category). */
    @Query("DELETE FROM isin_registry")
    suspend fun wipeAllRegistry()
}

/** One (instrument, date) price observation key. */
data class PriceDateRow(
    @androidx.room.ColumnInfo(name = "instrument_id") val instrumentId: UUID,
    @androidx.room.ColumnInfo(name = "as_of") val asOf: LocalDate,
)
