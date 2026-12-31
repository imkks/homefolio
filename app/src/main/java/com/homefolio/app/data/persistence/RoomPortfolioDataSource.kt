package com.homefolio.app.data.persistence

import androidx.room.withTransaction
import com.homefolio.app.data.model.PortfolioData
import com.homefolio.app.data.repository.PortfolioDataSource
import com.homefolio.database.HomefolioDatabase
import com.homefolio.database.PriceEntity
import com.homefolio.database.toDomain
import com.homefolio.database.toEntity
import com.homefolio.database.upsert
import com.homefolio.feeds.NiftyBenchmark
import com.homefolio.database.InstrumentEntity
import com.homefolio.database.LedgerEventType
import com.homefolio.database.SettingsEntity
import com.homefolio.ledger.AppendResult
import com.homefolio.ledger.RejectReason
import com.homefolio.model.AssetClass
import com.homefolio.model.BusinessDates
import com.homefolio.model.Reversal
import com.homefolio.ledger.DatedPrice
import com.homefolio.ledger.PriceQuote
import com.homefolio.ledger.SeriesPoint
import com.homefolio.model.Account
import com.homefolio.model.Instrument
import com.homefolio.model.LedgerEvent
import com.homefolio.model.Person
import com.homefolio.privacy.DataCategory
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.launch

/**
 * Room/SQLCipher-backed [PortfolioDataSource]: the persistence swap behind
 * the existing repository seam. UI/repositories see the same PortfolioData
 * flow as the in-memory source; Room is the source of truth, so state
 * survives process death and restart with no re-seeding.
 *
 * Append honours ledger dedup at the database level: inserts use IGNORE
 * on id / (dedup_key, occurrence_index), and ignored rows are reported as
 * [AppendResult.Duplicate] with the existing event id — mirroring
 * core:ledger AppendOnlyLedger semantics.
 */
class RoomPortfolioDataSource(
    private val db: HomefolioDatabase,
    isSample: Flow<Boolean>,
    scope: CoroutineScope,
    /** Async DB failures surface here (startup error screen), never silently. */
    private val onError: (Throwable) -> Unit = {},
) : PortfolioDataSource {

    private val _current = MutableStateFlow<PortfolioData?>(null)

    /** Latest observed data (empty until the first Room emission). */
    val current: PortfolioData get() = _current.value ?: PortfolioData()
    val currentFlow: StateFlow<PortfolioData?> = _current.asStateFlow()

    /** Suspend until Room has emitted at least once (first-run guards). */
    suspend fun awaitLoaded(): PortfolioData =
        _current.filterNotNull().first()

    private val observed: Flow<PortfolioData> = combine(
        combine(
            db.personDao().observeActive(),
            db.accountDao().observeActive(),
            db.instrumentDao().observeAll(),
            db.ledgerEventDao().observeAll(),
            db.priceDao().observeAll(),
        ) { people, accounts, instruments, events, prices ->
            listOf(people, accounts, instruments, events, prices)
        },
        db.importDao().observeProvenance(),
        isSample,
    ) { parts, provenance, sample ->
        @Suppress("UNCHECKED_CAST")
        val people = parts[0] as List<com.homefolio.database.PersonEntity>
        @Suppress("UNCHECKED_CAST")
        val accounts = parts[1] as List<com.homefolio.database.AccountEntity>
        @Suppress("UNCHECKED_CAST")
        val instruments = parts[2] as List<com.homefolio.database.InstrumentEntity>
        @Suppress("UNCHECKED_CAST")
        val events = parts[3] as List<com.homefolio.database.LedgerEventEntity>
        @Suppress("UNCHECKED_CAST")
        val prices = parts[4] as List<PriceEntity>
        // Benchmark NAV observations live in the prices table under a
        // fixed synthetic instrument id; they are not a holding and must
        // not surface as an instrument or a latest price.
        val holdingPrices = prices.filter { it.instrumentId != NiftyBenchmark.INSTRUMENT_ID }
        PortfolioData(
            people = people.map { it.toDomain() },
            accounts = accounts.map { it.toDomain() },
            instruments = instruments
                .filter { it.id != NiftyBenchmark.INSTRUMENT_ID }
                .map { it.toDomain() },
            events = events.map { it.toDomain() },
            prices = latestQuotes(
                holdingPrices,
                events.map { it.toDomain() },
                instruments.associate { it.id to it.assetClass },
            ),
            priceHistory = priceHistory(holdingPrices),
            benchmarkHistory = prices
                .filter { it.instrumentId == NiftyBenchmark.INSTRUMENT_ID }
                .groupBy { it.asOf }
                .map { (date, rows) ->
                    SeriesPoint(date, rows.maxByOrNull { it.fetchedAt }!!.price)
                }
                .sortedBy { it.date },
            amfiCategories = instruments
                .mapNotNull { entity ->
                    entity.amfiCategory?.takeIf { it.isNotBlank() }
                        ?.let { entity.id to it }
                }
                .toMap(),
            // First row per event wins: the DAO orders the creating
            // batch ahead of later duplicate matches.
            importProvenance = provenance
                .groupBy { it.eventId }
                .mapValues { (_, rows) ->
                    val first = rows.first()
                    com.homefolio.app.data.model.ImportProvenance(
                        sourceKind = first.sourceKind,
                        externalId = first.externalId,
                    )
                },
            isSample = sample,
        )
    }.distinctUntilChanged()
        // Mapping the whole ledger/prices must not run on the
        // collector's (Main) dispatcher, and every observe() caller
        // must share one set of DAO subscriptions instead of each
        // re-querying and re-mapping all tables on every write.
        .flowOn(Dispatchers.Default)
        .shareIn(scope, SharingStarted.Eagerly, replay = 1)

    init {
        scope.launch {
            observed
                .catch { error ->
                    if (error is kotlinx.coroutines.CancellationException) throw error
                    onError(error)
                }
                .collect { _current.value = it }
        }
        // Pre-create the synthetic benchmark instrument row (without
        // the proxy fund's real ISIN/scheme code — see
        // benchmarkPlaceholder) so price refresh can always write
        // benchmark observations, even when the user actually holds
        // that fund under their own instrument id.
        scope.launch {
            try {
                ensureBenchmarkInstrumentRow(db, Instant.now())
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Throwable) {
                onError(error)
            }
        }
    }

    override fun observe(): Flow<PortfolioData> = observed

    override suspend fun appendEvents(events: List<LedgerEvent>): List<AppendResult> {
        if (events.isEmpty()) return emptyList()
        return db.withTransaction {
            // Mirror core:ledger AppendOnlyLedger reversal rules, which
            // raw INSERT-IGNORE did not: reversal of a missing target
            // crashed on the FK, reversal of a reversal was stored,
            // and an already-reversed target was misreported as a
            // duplicate of itself. Rejected reversals are not inserted;
            // other events in the batch still append.
            // A reversal may target a batch row that dedup will IGNORE
            // (same dedup identity already in the ledger under another
            // id): inserting it as-is FK-crashes the whole batch.
            // Resolve such targets to the existing row id; a target
            // that resolves nowhere is rejected with a reason below.
            val resolvedTarget = HashMap<UUID, UUID>()
            for (event in events) {
                if (event is Reversal) continue
                val key = event.meta.dedupKey ?: continue
                val existing = db.ledgerEventDao()
                    .findByDedupIdentity(key, event.meta.occurrenceIndex)
                if (existing != null && existing.id != event.id) {
                    resolvedTarget[event.id] = existing.id
                }
            }
            val effectiveEvents = events.map { event ->
                if (event is Reversal &&
                    resolvedTarget.containsKey(event.reversesEventId)
                ) {
                    event.copy(
                        reversesEventId = resolvedTarget.getValue(event.reversesEventId),
                    )
                } else {
                    event
                }
            }
            val batchById = effectiveEvents.associateBy { it.id }
            val reversedInBatch = mutableSetOf<UUID>()
            val rejections = HashMap<UUID, AppendResult.Rejected>()
            for (event in effectiveEvents.filterIsInstance<Reversal>()) {
                val targetId = event.reversesEventId
                val targetType = batchById[targetId]?.let {
                    if (it is Reversal) LedgerEventType.REVERSAL else null
                } ?: db.ledgerEventDao().getById(targetId)?.type
                val alreadyReversed = targetId in reversedInBatch ||
                    (targetType != null && db.ledgerEventDao().isReversed(targetId))
                val reason = reversalRejection(
                    targetExists = targetType != null ||
                        batchById.containsKey(targetId),
                    targetIsReversal = targetType == LedgerEventType.REVERSAL,
                    alreadyReversed = alreadyReversed,
                )
                if (reason != null) {
                    rejections[event.id] = AppendResult.Rejected(
                        reason,
                        "reversal of $targetId rejected: $reason",
                    )
                } else {
                    reversedInBatch += targetId
                }
            }
            val insertable = effectiveEvents.filter { it.id !in rejections }
            val rowIds = if (insertable.isEmpty()) {
                emptyList()
            } else {
                db.ledgerEventDao().insertAll(insertable.map { it.toEntity() })
            }
            val rowIdByEventId = insertable.zip(rowIds)
                .associate { (event, rowId) -> event.id to rowId }
            val results = effectiveEvents.map { event ->
                rejections[event.id]?.let { return@map it }
                val rowId = rowIdByEventId[event.id] ?: -1L
                if (rowId != -1L) {
                    AppendResult.Appended(event)
                } else {
                    val existing = event.meta.dedupKey?.let { key ->
                        db.ledgerEventDao().findByDedupIdentity(key, event.meta.occurrenceIndex)
                    } ?: db.ledgerEventDao().getById(event.id)
                    AppendResult.Duplicate(
                        existingEventId = existing?.id ?: event.id,
                        dedupIdentity = event.meta.dedupKey,
                    )
                }
            }
            if (results.any { it is AppendResult.Appended }) {
                ensureSettingsRow(db, Instant.now())
                db.settingsDao().incrementLedgerVersion(Instant.now())
            }
            results
        }
    }

    override suspend fun ensureReferenceData(
        people: List<Person>,
        accounts: List<Account>,
        instruments: List<Instrument>,
    ) {
        val now = Instant.now()
        db.withTransaction {
            if (people.isNotEmpty()) {
                db.personDao().insertAllIgnore(people.map { it.toEntity(now, now) })
            }
            if (accounts.isNotEmpty()) {
                db.accountDao().insertAllIgnore(accounts.map { it.toEntity(now, now) })
            }
            if (instruments.isNotEmpty()) {
                insertInstrumentsHealingBenchmarkCollision(
                    db, instruments.map { it.toEntity(now, now) }, now,
                )
            }
            ensureBenchmarkInstrumentRow(db, now)
        }
    }


    /** Insert or update a person (manual entry / settings). Masked PAN only. */
    suspend fun upsertPerson(person: Person) {
        val now = Instant.now()
        db.withTransaction {
            val existing = db.personDao().getById(person.id)
            if (existing == null) {
                db.personDao().insert(person.toEntity(now, now))
            } else {
                db.personDao().update(
                    person.toEntity(existing.createdAt, now)
                        .copy(archivedAt = existing.archivedAt),
                )
            }
        }
    }

    /** Insert or update an account. Masked identifier only. */
    suspend fun upsertAccount(account: Account) {
        val now = Instant.now()
        db.withTransaction {
            val existing = db.accountDao().getById(account.id)
            if (existing == null) {
                db.accountDao().insert(account.toEntity(now, now))
            } else {
                db.accountDao().update(
                    account.toEntity(existing.createdAt, now)
                        .copy(archivedAt = existing.archivedAt),
                )
            }
        }
    }

    /** Soft-archive a person (history untouched; caller checks safety). */
    suspend fun archivePerson(id: UUID) {
        db.personDao().archive(id, Instant.now())
    }

    /** Soft-archive an account (history untouched; caller checks safety). */
    suspend fun archiveAccount(id: UUID) {
        db.accountDao().archive(id, Instant.now())
    }

    /**
     * Store a user-entered price/balance observation (manual balances,
     * SGB price per gram). Source LOCAL, so feed refresh can supersede it
     * with a newer as-of; it never regresses a newer feed price because
     * latest-quote selection is by as-of date.
     */
    suspend fun upsertManualPrice(
        instrumentId: UUID,
        pricePerUnit: java.math.BigDecimal,
        asOf: java.time.LocalDate,
    ) {
        db.priceDao().upsert(
            PriceEntity(
                instrumentId = instrumentId,
                source = PRICE_SOURCE_LOCAL,
                asOf = asOf,
                price = pricePerUnit,
                fetchedAt = Instant.now(),
                feedInstrumentKey = instrumentId.toString(),
            ),
        )
    }

    /**
     * Sample load / manual start / delete-all: one transaction, FK-safe
     * wipe order, then insert. Prices are stored as observations; a
     * previous-day price becomes an as-of-minus-one-day row so day change
     * survives restart exactly.
     */
    override suspend fun replaceAll(data: PortfolioData) {
        val now = Instant.now()
        db.withTransaction {
            wipePortfolioTables()
            // Statement snapshots describe the replaced ledger;
            // readers filter to committed batches so orphans
            // would be invisible, but their quantities/values
            // must not outlive the ledger they came from.
            // Feed bookkeeping for this device survives.
            db.feedStateDao().wipeFeedStateWithPrefix(
                StatementSnapshotStore.KEY_PREFIX,
            )
            if (data.people.isNotEmpty()) {
                db.personDao().insertAllIgnore(data.people.map { it.toEntity(now, now) })
            }
            if (data.accounts.isNotEmpty()) {
                db.accountDao().insertAllIgnore(data.accounts.map { it.toEntity(now, now) })
            }
            if (data.instruments.isNotEmpty()) {
                insertInstrumentsHealingBenchmarkCollision(
                    db, data.instruments.map { it.toEntity(now, now) }, now,
                )
            }
            ensureBenchmarkInstrumentRow(db, now)
            if (data.events.isNotEmpty()) {
                db.ledgerEventDao().insertAll(data.events.map { it.toEntity() })
            }
            val instrumentsById = data.instruments.associateBy { it.id }
            data.prices.values.forEach { quote ->
                val instrument = instrumentsById[quote.instrumentId]
                val feedKey = instrument?.schemeCode ?: instrument?.symbol
                    ?: quote.instrumentId.toString()
                val asOf = quote.asOfDate ?: return@forEach
                val isFund = instrument?.assetClass == AssetClass.MUTUAL_FUND ||
                    instrument?.assetClass == AssetClass.NPS
                db.priceDao().upsert(
                    PriceEntity(
                        instrumentId = quote.instrumentId,
                        source = PRICE_SOURCE_LOCAL,
                        asOf = asOf,
                        price = quote.pricePerUnit,
                        // Equity day change reads prev_close only, so
                        // the seeded previous price rides on the
                        // latest row; a separate asOf-1 observation
                        // would be ignored (and would fake a price
                        // history point). Funds keep the NAV row.
                        prevClose = if (isFund) {
                            null
                        } else {
                            quote.previousPricePerUnit
                                ?.takeIf { it.signum() > 0 }
                        },
                        fetchedAt = now,
                        feedInstrumentKey = feedKey,
                    ),
                )
                if (isFund) {
                    quote.previousPricePerUnit?.let { previous ->
                        db.priceDao().upsert(
                            PriceEntity(
                                instrumentId = quote.instrumentId,
                                source = PRICE_SOURCE_LOCAL,
                                asOf = quote.previousAsOfDate
                                    ?: asOf.minusDays(1),
                                price = previous,
                                fetchedAt = now,
                                feedInstrumentKey = feedKey,
                            ),
                        )
                    }
                }
            }
            ensureSettingsRow(db, now)
            db.settingsDao().incrementLedgerVersion(now)
        }
    }

    /** Delete-data plan categories, FK-safe order, one transaction. */
    suspend fun wipe(categories: Set<DataCategory>) {
        db.withTransaction {
            if (DataCategory.HOLDINGS_AND_TRANSACTIONS in categories ||
                DataCategory.IDENTITY in categories
            ) {
                wipePortfolioTables()
                ensureBenchmarkInstrumentRow(db, Instant.now())
            } else if (DataCategory.PRICE_CACHE in categories) {
                db.priceDao().wipeAllPrices()
                // Bulk reference data is price-cache-class data:
                // disclosures (FK to instruments), the ISIN
                // registry and instrument sector/cap all go, or a
                // "deleted" cache still proves holdings/sectors.
                db.bulkDao().wipeAllDisclosures()
                db.bulkDao().wipeAllRegistry()
                // Instruments survive a price-cache wipe; the
                // exchange provenance the cache proved does not.
                db.instrumentDao().clearAllSymbolExchange()
                db.instrumentDao().clearAllSectorCap()
            }
            // Feed bookkeeping (no-data days, retry/cooldown
            // state, consent-trap repair record) is derived
            // from the price cache and consent: wiping either
            // category, or the portfolio itself, clears it, or
            // remnants reveal feed activity after a delete.
            // Statement snapshots share the table but describe
            // the ledger, not the cache: they survive a
            // price-cache/consent wipe and go only with the
            // portfolio itself.
            if (DataCategory.HOLDINGS_AND_TRANSACTIONS in categories ||
                DataCategory.IDENTITY in categories
            ) {
                db.feedStateDao().wipeAllFeedState()
            } else if (DataCategory.PRICE_CACHE in categories ||
                DataCategory.CONSENT_AND_SETTINGS in categories
            ) {
                // Preserve statement snapshots AND the Chavanni-copy
                // tenant (`chavanni_copy_v1:` identity map +
                // preserved rows): both describe the ledger, not
                // the price cache. Deleting the identity map here
                // made a re-copy mint duplicate people/accounts.
                db.feedStateDao().wipeFeedStateExceptPrefixes(
                    StatementSnapshotStore.KEY_PREFIX,
                    CHAVANNI_COPY_TENANT_PREFIX,
                )
            }
            if (DataCategory.REQUEST_LOG in categories ||
                DataCategory.HOLDINGS_AND_TRANSACTIONS in categories ||
                DataCategory.IDENTITY in categories
            ) {
                db.requestLogDao().wipeAllRequestLog()
            }
            if (DataCategory.CONSENT_AND_SETTINGS in categories) {
                db.settingsDao().wipeAllFeedToggles()
                val existing = db.settingsDao().get()
                val now = Instant.now()
                db.settingsDao().wipeSettings()
                db.settingsDao().insertIfAbsent(
                    com.homefolio.database.SettingsEntity(
                        createdAt = existing?.createdAt ?: now,
                        updatedAt = now,
                    ),
                )
            }
        }
    }

    private suspend fun wipePortfolioTables() {
        // Disclosures FK-reference instruments (RESTRICT): they
        // must go before instruments or delete/sample-load crashes.
        // The registry is bulk reference data for the replaced
        // portfolio and goes with it.
        db.bulkDao().wipeAllDisclosures()
        db.bulkDao().wipeAllRegistry()
        db.importDao().wipeAllCancelledLegs()
        db.importDao().wipeAllImportItems()
        db.ledgerEventDao().wipeAllEvents()
        db.importDao().wipeAllImports()
        db.priceDao().wipeAllPrices()
        db.accountDao().wipeAllAccounts()
        // symbol_exchange cleared with the instruments: explicit
        // before the row delete so no ordering change can leave
        // exchange provenance behind on a surviving row.
        db.instrumentDao().clearAllSymbolExchange()
        db.instrumentDao().wipeAllInstruments()
        db.personDao().wipeAllPeople()
    }

    /**
     * Every stored observation, one per instrument/date (newest fetch wins
     * across sources), for value history / TWR. No backfill: dates with no
     * observation stay absent and render as gaps.
     */
    private fun priceHistory(prices: List<PriceEntity>): List<DatedPrice> =
        prices.groupBy { it.instrumentId to it.asOf }
            .map { (key, rows) ->
                DatedPrice(key.first, key.second, rows.maxByOrNull { it.fetchedAt }!!.price)
            }
            .sortedWith(compareBy({ it.date }, { it.instrumentId.toString() }))

    private fun latestQuotes(
        prices: List<PriceEntity>,
        events: List<LedgerEvent> = emptyList(),
        assetClasses: Map<UUID, AssetClass> = emptyMap(),
        today: java.time.LocalDate = BusinessDates.today(),
    ): Map<UUID, PriceQuote> = latestQuotesFor(prices, events, assetClasses, today)

    companion object {
        /** Prices seeded locally (sample/manual) before any feed fetch. */
        const val PRICE_SOURCE_LOCAL = "LOCAL"

        /** ChavanniCopyPlanner.TENANT_PREFIX, duplicated to avoid a
         *  persistence -> chavannicopy dependency cycle. */
        const val CHAVANNI_COPY_TENANT_PREFIX = "chavanni_copy_v1:"
    }
}

/** Pure reversal rule, mirroring core:ledger AppendOnlyLedger. */
internal fun reversalRejection(
    targetExists: Boolean,
    targetIsReversal: Boolean,
    alreadyReversed: Boolean,
): RejectReason? = when {
    !targetExists -> RejectReason.REVERSAL_TARGET_NOT_FOUND
    targetIsReversal -> RejectReason.REVERSAL_OF_REVERSAL
    alreadyReversed -> RejectReason.ALREADY_REVERSED
    else -> null
}

/** Insert the singleton settings row if a wipe/restore removed it. */
internal suspend fun ensureSettingsRow(db: HomefolioDatabase, now: Instant) {
    db.settingsDao().insertIfAbsent(SettingsEntity(createdAt = now, updatedAt = now))
}

/**
 * Synthetic benchmark instrument row. Deliberately carries NO ISIN and
 * NO scheme code: the proxy is a real fund (UTI Nifty 50) that the user
 * may actually hold, and stamping its real ISIN on this row made the
 * unique ISIN index collide with the user's own instrument — imports
 * of that fund then failed on FK, or benchmark price writes rolled
 * back every holding price in the same transaction. Prices identify
 * the proxy by [NiftyBenchmark.INSTRUMENT_ID] + feed key instead.
 */
internal fun benchmarkPlaceholder(now: Instant): InstrumentEntity = InstrumentEntity(
    id = NiftyBenchmark.INSTRUMENT_ID,
    assetClass = AssetClass.OTHER,
    name = NiftyBenchmark.DISPLAY_NAME,
    isin = null,
    schemeCode = null,
    symbol = null,
    createdAt = now,
    updatedAt = now,
)

internal suspend fun ensureBenchmarkInstrumentRow(db: HomefolioDatabase, now: Instant) {
    db.instrumentDao().insertAllIgnore(listOf(benchmarkPlaceholder(now)))
}

/**
 * If [existing] is the synthetic benchmark row squatting on
 * [incomingIsin] (created by older builds with the proxy fund's real
 * ISIN), return it with identifiers cleared so the user's real
 * instrument can be inserted; benchmark prices keep their FK target.
 * Null when no healing is needed.
 */
internal fun healedBenchmarkRow(
    existing: InstrumentEntity?,
    incomingIsin: String?,
    now: Instant,
): InstrumentEntity? {
    if (existing == null || incomingIsin == null) return null
    if (existing.id != NiftyBenchmark.INSTRUMENT_ID) return null
    if (existing.isin != incomingIsin) return null
    return existing.copy(isin = null, schemeCode = null, updatedAt = now)
}

/**
 * Insert instruments (IGNORE on id), first healing a benchmark-row
 * ISIN collision that would otherwise silently swallow the user's
 * real instrument and fail their events on the instrument FK.
 * Caller must hold a transaction.
 */
internal suspend fun insertInstrumentsHealingBenchmarkCollision(
    db: HomefolioDatabase,
    instruments: List<InstrumentEntity>,
    now: Instant,
) {
    for (instrument in instruments) {
        val isin = instrument.isin ?: continue
        if (instrument.id == NiftyBenchmark.INSTRUMENT_ID) continue
        val existing = db.instrumentDao().getByIsin(isin)
        healedBenchmarkRow(existing, isin, now)?.let { db.instrumentDao().update(it) }
    }
    db.instrumentDao().insertAllIgnore(instruments)
}

/** Chavanni DAY_CHANGE_MAX_PREVIOUS_DAYS. */
internal const val DAY_CHANGE_MAX_PREVIOUS_DAYS: Long = 5

private val NAV_PRICE_SOURCES = setOf("AMFI_NAV", "MFAPI_HISTORY", "NPS_NAV", "historical_mf_db")

/**
 * Latest observation per instrument, with Chavanni day-change rules:
 *
 * - Future-dated rows are ignored (a feed/manual typo must not
 *   become "latest").
 * - Mutual funds: previous price is the last stored NAV on a
 *   strictly earlier date within [DAY_CHANGE_MAX_PREVIOUS_DAYS]
 *   calendar days (previous_distinct_price); NAV sources may cross
 *   (AMFI/MFAPI/NPS), a hand-entered LOCAL row never pairs with a
 *   feed NAV. A split/bonus between the two NAV dates suppresses
 *   day change entirely (Chavanni engine.py:11275-11282
 *   split_between guard): the pre-split NAV is per old unit, and
 *   showing an adjusted figure would invent a move the fund never
 *   published.
 * - Equity/ETF/other: Chavanni engine.py day change uses only the
 *   latest row's feed prev_close and shows no day change without
 *   it. A stored earlier observation (same source or not, hand-
 *   entered or statement) never becomes the previous close: over
 *   a weekend/holiday or a gap in refreshes it would label a
 *   multi-day move as one day. prev_close is per-unit on the
 *   previous trading day in the latest row's own terms, so it is
 *   adjusted by the same post-latest corporate-action factor as
 *   the latest price; its exact date is not stored, so
 *   previousAsOfDate stays null rather than inventing asOf-1.
 *   On an ex-date the exchange publishes prev_close unadjusted
 *   (per pre-split/pre-bonus unit), so it is first divided by the
 *   ex-date unit multiplier (Chavanni engine.py:11283-11294 +
 *   _ex_date_prev_close_multiplier) — otherwise a 2:1 split reads
 *   as a ~-50% day.
 * - Stale pre-split/bonus prices are per-unit adjusted to today
 *   (Chavanni _per_unit_on/per_unit_factor): a price stored before
 *   a 2:1 split is halved, so it values post-split units correctly.
 *   The previous price is adjusted the same way. Corporate actions
 *   recorded in several accounts count once; reversed actions
 *   count never.
 * - A latest price older than 7 days is flagged stale for labelling
 *   (not a day-change window).
 */
internal fun latestQuotesFor(
    prices: List<PriceEntity>,
    events: List<LedgerEvent> = emptyList(),
    assetClasses: Map<UUID, AssetClass> = emptyMap(),
    today: java.time.LocalDate = BusinessDates.today(),
): Map<UUID, PriceQuote> {
    // Canonical corporate actions per instrument, deduped by
    // (kind, ratio, near-date window) exactly as value history
    // dedups them: the same split/bonus recorded per account on
    // ex-date in one and credit date in another adjusts a price
    // once, never twice. Reversed/undated actions never adjust.
    val actionsByInstrument =
        com.homefolio.ledger.canonicalPriceCorporateActions(events)

    // per_unit_factor: price per unit on `from` -> per unit on `to`.
    fun perUnitFactor(instrumentId: UUID, from: java.time.LocalDate, to: java.time.LocalDate):
        java.math.BigDecimal {
        var factor = java.math.BigDecimal.ONE
        for (action in actionsByInstrument[instrumentId].orEmpty()) {
            if (!action.date.isAfter(from) || action.date.isAfter(to)) continue
            factor = factor.multiply(
                if (!action.isBonus) {
                    java.math.BigDecimal(action.ratioDenominator)
                        .divide(
                            java.math.BigDecimal(action.ratioNumerator),
                            12, java.math.RoundingMode.HALF_UP,
                        )
                } else {
                    java.math.BigDecimal(action.ratioDenominator)
                        .divide(
                            java.math.BigDecimal(
                                action.ratioDenominator + action.ratioNumerator,
                            ),
                            12, java.math.RoundingMode.HALF_UP,
                        )
                },
            )
        }
        return factor
    }

    fun adjusted(
        instrumentId: UUID,
        price: java.math.BigDecimal,
        asOf: java.time.LocalDate,
    ): java.math.BigDecimal {
        val factor = perUnitFactor(instrumentId, asOf, today)
        return if (factor.compareTo(java.math.BigDecimal.ONE) == 0) price
        else price.multiply(factor)
    }

    return prices.filter { !it.asOf.isAfter(today) }
        .groupBy { it.instrumentId }.mapNotNull { (instrumentId, rows) ->
            val sorted = rows.sortedWith(compareBy({ it.asOf }, { it.fetchedAt }))
            val latest = sorted.lastOrNull() ?: return@mapNotNull null
            val isFund = assetClasses[instrumentId] == AssetClass.MUTUAL_FUND ||
                assetClasses[instrumentId] == AssetClass.NPS ||
                latest.source in NAV_PRICE_SOURCES
            // Funds: previous distinct NAV within 5 calendar days.
            // Everything else: latest row's prev_close only.
            val previousNav = if (!isFund) {
                null
            } else {
                sorted.dropLast(1).lastOrNull { candidate ->
                    candidate.asOf.isBefore(latest.asOf) &&
                        !candidate.asOf.isBefore(
                            latest.asOf.minusDays(DAY_CHANGE_MAX_PREVIOUS_DAYS),
                        ) &&
                        (candidate.source == latest.source ||
                            (candidate.source in NAV_PRICE_SOURCES &&
                                latest.source in NAV_PRICE_SOURCES))
                }
            }
            // Unit multiplier of split/bonus actions effective exactly
            // on `date` (units after for one unit before).
            fun exDateMultiplier(date: java.time.LocalDate): java.math.BigDecimal {
                var multiplier = java.math.BigDecimal.ONE
                for (action in actionsByInstrument[instrumentId].orEmpty()) {
                    if (action.date != date) continue
                    multiplier = multiplier.multiply(action.factor)
                }
                return multiplier
            }
            // A split/bonus strictly after the previous NAV and on or
            // before the latest NAV: units changed between the pair.
            fun splitBetween(
                earlier: java.time.LocalDate,
                later: java.time.LocalDate,
            ): Boolean = actionsByInstrument[instrumentId].orEmpty().any {
                it.date.isAfter(earlier) && !it.date.isAfter(later)
            }
            val previousPrice = if (isFund) {
                previousNav
                    ?.takeUnless { splitBetween(it.asOf, latest.asOf) }
                    ?.let { adjusted(instrumentId, it.price, it.asOf) }
            } else {
                latest.prevClose?.takeIf { it.signum() > 0 }?.let { prevClose ->
                    val exMultiplier = exDateMultiplier(latest.asOf)
                    val aligned = if (
                        exMultiplier.compareTo(java.math.BigDecimal.ONE) == 0
                    ) {
                        prevClose
                    } else {
                        prevClose.divide(
                            exMultiplier, 12, java.math.RoundingMode.HALF_UP,
                        )
                    }
                    adjusted(instrumentId, aligned, latest.asOf)
                }
            }
            instrumentId to PriceQuote(
                instrumentId = instrumentId,
                pricePerUnit = adjusted(instrumentId, latest.price, latest.asOf),
                previousPricePerUnit = previousPrice,
                asOfDate = latest.asOf,
                previousAsOfDate = if (previousPrice == null) {
                    null
                } else {
                    previousNav?.asOf
                },
                isStale = latest.asOf.isBefore(today.minusDays(7)),
            )
        }.toMap()
}
