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
            prices = latestQuotes(holdingPrices, events.map { it.toDomain() }),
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
                db.priceDao().upsert(
                    PriceEntity(
                        instrumentId = quote.instrumentId,
                        source = PRICE_SOURCE_LOCAL,
                        asOf = asOf,
                        price = quote.pricePerUnit,
                        fetchedAt = now,
                        feedInstrumentKey = feedKey,
                    ),
                )
                quote.previousPricePerUnit?.let { previous ->
                    db.priceDao().upsert(
                        PriceEntity(
                            instrumentId = quote.instrumentId,
                            source = PRICE_SOURCE_LOCAL,
                            asOf = asOf.minusDays(1),
                            price = previous,
                            fetchedAt = now,
                            feedInstrumentKey = feedKey,
                        ),
                    )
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
        db.importDao().wipeAllImportItems()
        db.ledgerEventDao().wipeAllEvents()
        db.importDao().wipeAllImports()
        db.priceDao().wipeAllPrices()
        db.accountDao().wipeAllAccounts()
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

    /**
     * Latest observation per instrument. Future-dated rows are
     * ignored (a feed/manual typo must not become "latest"); the
     * previous price only counts inside a 7-day window (older is not
     * a day change) and is split/bonus-adjusted across any corporate
     * action between the two dates; a latest price older than 7 days
     * is flagged stale for labelling.
     */
    private fun latestQuotes(
        prices: List<PriceEntity>,
        events: List<LedgerEvent> = emptyList(),
        today: java.time.LocalDate = java.time.LocalDate.now(),
    ): Map<UUID, PriceQuote> =
        prices.filter { !it.asOf.isAfter(today) }
            .groupBy { it.instrumentId }.mapNotNull { (instrumentId, rows) ->
                val sorted = rows.sortedWith(
                    compareBy({ it.asOf }, { it.fetchedAt }),
                )
                val latest = sorted.lastOrNull() ?: return@mapNotNull null
                val previous = sorted.dropLast(1).lastOrNull {
                    it.asOf.isBefore(latest.asOf) &&
                        !it.asOf.isBefore(latest.asOf.minusDays(7))
                }
                val previousAdjusted = previous?.let { prev ->
                    var factor = java.math.BigDecimal.ONE
                    for (event in events) {
                        if (event.meta.instrumentId != instrumentId) continue
                        val date = event.meta.businessDate ?: continue
                        if (!date.isAfter(prev.asOf) || date.isAfter(latest.asOf)) continue
                        factor = factor.multiply(
                            when (event) {
                                is com.homefolio.model.Split -> event.factor
                                is com.homefolio.model.Bonus -> event.factor
                                else -> java.math.BigDecimal.ONE
                            },
                        )
                    }
                    if (factor.signum() > 0) {
                        prev.price.divide(factor, 8, java.math.RoundingMode.HALF_UP)
                    } else {
                        prev.price
                    }
                }
                instrumentId to PriceQuote(
                    instrumentId = instrumentId,
                    pricePerUnit = latest.price,
                    previousPricePerUnit = previousAdjusted,
                    asOfDate = latest.asOf,
                    isStale = latest.asOf.isBefore(today.minusDays(7)),
                )
            }.toMap()

    companion object {
        /** Prices seeded locally (sample/manual) before any feed fetch. */
        const val PRICE_SOURCE_LOCAL = "LOCAL"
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
