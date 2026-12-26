package com.homefolio.app.data.feeds

import android.content.Context
import androidx.room.withTransaction
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.homefolio.database.DatabaseFactory
import com.homefolio.database.HomefolioDatabase
import com.homefolio.database.PriceEntity
import com.homefolio.database.RequestLogEntity
import com.homefolio.database.upsert
import com.homefolio.database.toEntity
import com.homefolio.feeds.ConsentState
import com.homefolio.feeds.FeedConsent
import com.homefolio.feeds.FeedGateway
import com.homefolio.feeds.FeedHttpException
import com.homefolio.feeds.FeedSource
import com.homefolio.feeds.FetchResponse
import com.homefolio.feeds.Fetcher
import com.homefolio.feeds.NiftyBenchmark
import com.homefolio.feeds.RateLimitPolicy
import com.homefolio.feeds.RequestLog
import com.homefolio.feeds.RequestLogEntry
import com.homefolio.feeds.SentIdentifier
import com.homefolio.model.AssetClass
import com.homefolio.model.Instrument
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** Outcome of one refresh pass. Old prices are always kept on failure. */
data class PriceRefreshResult(
    val updatedInstruments: Int = 0,
    val sourcesSucceeded: List<FeedSource> = emptyList(),
    val sourcesFailed: List<FeedSource> = emptyList(),
    val blockedNoConsent: Boolean = false,
    val message: String,
)

/** HTTPS transport for core:feeds. No identifiers beyond the URL the gateway built. */
class HttpFetcher : Fetcher {
    override fun fetch(url: String): FetchResponse {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 60_000
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("User-Agent", "Homefolio/0.1 (offline-first portfolio ledger)")
            connection.setRequestProperty("Accept", "*/*")
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val read = input.read(buf)
                    if (read < 0) break
                    total += read
                    if (total > MAX_RESPONSE_BYTES) {
                        throw IOException("Price feed response exceeds size limit")
                    }
                    out.write(buf, 0, read)
                }
                out.toByteArray()
            } ?: ByteArray(0)
            return FetchResponse(
                httpStatus = status,
                body = body,
                retryAfterSeconds = connection.getHeaderField("Retry-After")?.toLongOrNull(),
            )
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val MAX_RESPONSE_BYTES = 50 * 1024 * 1024
    }
}

/**
 * Price refresh orchestration. Bulk files first (AMFI NAVAll, NSE
 * bhavcopy — nothing user-derived sent). Per-scheme mfapi lookups run
 * only for instruments still unpriced AND only when that source is
 * explicitly enabled in consent toggles. Every attempt, including
 * consent-blocked ones, is handed to [recordLog] for the persisted
 * "what left this phone" log. Failures never delete existing prices.
 */
class PriceRefresher(
    private val fetcher: Fetcher,
    private val writePrices: suspend (List<PriceEntity>) -> Unit,
    private val recordLog: suspend (RequestLogEntry) -> Unit,
    private val clock: () -> Instant = Instant::now,
    private val todayIst: () -> LocalDate = { LocalDate.now(IST) },
    /**
     * Also fetch the Nifty 50 benchmark proxy history (fixed public scheme
     * code, consent-gated, request-logged; see core:feeds Benchmark.kt).
     * Off by default so plain price refreshes in tests/tools stay exactly
     * that; [PriceRefreshRunner] turns it on.
     */
    private val fetchBenchmark: Boolean = false,
    /** Incremental lower bound for the benchmark fetch; null = full history window. */
    private val benchmarkFrom: LocalDate? = null,
) {
    suspend fun refresh(instruments: List<Instrument>, consent: FeedConsent): PriceRefreshResult =
        withContext(Dispatchers.IO) {
            val log = RequestLog()
            val gateway = FeedGateway(
                fetcher = fetcher,
                consent = { consent },
                log = log,
                rateLimit = RateLimitPolicy(minIntervalPerSource = Duration.ZERO),
                clock = clock,
            )
            val fetchedAt = clock()
            val prices = mutableListOf<PriceEntity>()
            val succeeded = mutableListOf<FeedSource>()
            val failed = mutableListOf<FeedSource>()
            var blockedNoConsent = false

            val funds = instruments.filter { it.assetClass == AssetClass.MUTUAL_FUND }
            val equities = instruments.filter {
                it.assetClass == AssetClass.EQUITY || it.assetClass == AssetClass.SGB
            }

            // --- Bulk: AMFI NAVAll -------------------------------------
            if (funds.isNotEmpty()) {
                if (!consent.canFetch(FeedSource.AMFI_NAV)) {
                    blockedNoConsent = consent.state != ConsentState.GRANTED
                    // Record the blocked attempt in the log via gateway gate.
                    runCatching { gateway.latestNavs() }
                } else {
                    try {
                        val navs = gateway.latestNavs().items
                        val byCode = navs.associateBy { it.schemeCode }
                        val byIsin = HashMap<String, com.homefolio.feeds.AmfiNav>()
                        navs.forEach { nav ->
                            nav.isinGrowthOrPayout?.uppercase()?.let { byIsin[it] = nav }
                            nav.isinReinvestment?.uppercase()?.let { byIsin[it] = nav }
                        }
                        funds.forEach { instrument ->
                            val nav = instrument.schemeCode?.let { byCode[it] }
                                ?: instrument.isin?.uppercase()?.let { byIsin[it] }
                            if (nav != null && nav.nav.signum() > 0) {
                                prices += PriceEntity(
                                    instrumentId = instrument.id,
                                    source = FeedSource.AMFI_NAV.name,
                                    asOf = nav.date,
                                    price = nav.nav,
                                    fetchedAt = fetchedAt,
                                    feedInstrumentKey = nav.schemeCode,
                                )
                            }
                        }
                        succeeded += FeedSource.AMFI_NAV
                    } catch (e: Exception) {
                        failed += FeedSource.AMFI_NAV
                    }
                }
            }

            // --- Bulk: NSE bhavcopy (walk back over holidays) ----------
            if (equities.isNotEmpty()) {
                if (!consent.canFetch(FeedSource.NSE_BHAVCOPY)) {
                    blockedNoConsent = blockedNoConsent || consent.state != ConsentState.GRANTED
                    runCatching { gateway.equityCloses(todayIst()) }
                } else {
                    var done = false
                    var lastError: Exception? = null
                    for (daysBack in 0..6) {
                        if (done) break
                        try {
                            val rows = gateway.equityCloses(todayIst().minusDays(daysBack.toLong())).items
                            // Prefer EQ series; SGBs trade in GB series.
                            fun pickPreferred(rs: List<com.homefolio.feeds.BhavcopyRow>) =
                                rs.firstOrNull { it.series.equals("EQ", true) }
                                    ?: rs.firstOrNull { it.series.equals("GB", true) }
                                    ?: rs.first()
                            val bySymbol = rows.groupBy { it.symbol.uppercase() }
                                .mapValues { (_, rs) -> pickPreferred(rs) }
                            val byIsin = rows.filter { !it.isin.isNullOrBlank() }
                                .groupBy { it.isin!!.uppercase() }
                                .mapValues { (_, rs) -> pickPreferred(rs) }
                            equities.forEach { instrument ->
                                val row = instrument.symbol?.uppercase()?.let { bySymbol[it] }
                                    ?: instrument.isin?.uppercase()?.let { byIsin[it] }
                                if (row != null && row.close.signum() > 0) {
                                    prices += PriceEntity(
                                        instrumentId = instrument.id,
                                        source = FeedSource.NSE_BHAVCOPY.name,
                                        asOf = row.date,
                                        price = row.close,
                                        fetchedAt = fetchedAt,
                                        feedInstrumentKey = row.symbol,
                                    )
                                }
                            }
                            succeeded += FeedSource.NSE_BHAVCOPY
                            done = true
                        } catch (e: FeedHttpException) {
                            lastError = e
                            if (e.httpStatus != 404) break
                            // Holiday/weekend: previous trading day's file.
                        } catch (e: IOException) {
                            lastError = e
                            break
                        } catch (e: Exception) {
                            lastError = e
                            break
                        }
                    }
                    if (!done) failed += FeedSource.NSE_BHAVCOPY
                }
            }

            // --- Per-scheme mfapi: explicit opt-in only ----------------
            val pricedIds = prices.map { it.instrumentId }.toMutableSet()
            val unpricedFunds = funds.filter {
                it.id !in pricedIds && !it.schemeCode.isNullOrBlank() &&
                    it.schemeCode!!.all { c -> c.isDigit() }
            }
            if (unpricedFunds.isNotEmpty() && consent.canFetch(FeedSource.MFAPI_HISTORY)) {
                var anySuccess = false
                var rateLimited = false
                for (instrument in unpricedFunds.take(MAX_MFAPI_LOOKUPS)) {
                    try {
                        val history = gateway.latestNav(instrument.schemeCode!!)
                        val latest = history.navs.maxByOrNull { it.date }
                        if (latest != null && latest.nav.signum() > 0) {
                            prices += PriceEntity(
                                instrumentId = instrument.id,
                                source = FeedSource.MFAPI_HISTORY.name,
                                asOf = latest.date,
                                price = latest.nav,
                                fetchedAt = fetchedAt,
                                feedInstrumentKey = instrument.schemeCode!!,
                            )
                            pricedIds += instrument.id
                            anySuccess = true
                        }
                    } catch (e: FeedHttpException) {
                        if (e.httpStatus == 429) {
                            rateLimited = true
                            break
                        }
                    } catch (e: Exception) {
                        // Per-scheme failure: keep old price, log already recorded.
                    }
                    delay(300) // polite spacing
                }
                if (anySuccess) succeeded += FeedSource.MFAPI_HISTORY
                if (rateLimited) failed += FeedSource.MFAPI_HISTORY
            }

            // --- Per-symbol Yahoo fallback: explicit opt-in only -------
            val unpricedEquities = equities.filter {
                it.id !in pricedIds && !it.symbol.isNullOrBlank()
            }
            if (unpricedEquities.isNotEmpty() && consent.canFetch(FeedSource.YAHOO_CHART)) {
                var anySuccess = false
                var rateLimited = false
                for (instrument in unpricedEquities.take(MAX_YAHOO_LOOKUPS)) {
                    val symbol = instrument.symbol!!.trim().uppercase()
                    try {
                        val chart = gateway.yahooFallback(symbol)
                        val latest = chart.closes.maxByOrNull { it.date }
                        if (latest != null && latest.nav.signum() > 0) {
                            prices += PriceEntity(
                                instrumentId = instrument.id,
                                source = FeedSource.YAHOO_CHART.name,
                                asOf = latest.date,
                                price = latest.nav,
                                fetchedAt = fetchedAt,
                                feedInstrumentKey = chart.symbol.ifBlank { symbol },
                            )
                            pricedIds += instrument.id
                            anySuccess = true
                        }
                    } catch (e: FeedHttpException) {
                        if (e.httpStatus == 429) {
                            rateLimited = true
                            break
                        }
                    } catch (e: Exception) {
                        // Per-symbol failure: keep old price, log already recorded.
                    }
                    delay(300) // polite spacing
                }
                if (anySuccess) succeeded += FeedSource.YAHOO_CHART
                if (rateLimited) failed += FeedSource.YAHOO_CHART
            }

            // --- Benchmark proxy history (fixed public scheme code) ----
            // One mfapi request, consent-gated and request-logged like
            // every other fetch; observations cache in the prices table
            // under NiftyBenchmark.INSTRUMENT_ID. Failure keeps the old
            // cache and never blocks holding prices above.
            if (fetchBenchmark) {
                if (!consent.canFetch(FeedSource.BENCHMARK_NIFTY50)) {
                    blockedNoConsent = blockedNoConsent ||
                        consent.state != ConsentState.GRANTED
                    // Record the blocked attempt in the log via gateway gate.
                    runCatching { gateway.benchmarkHistory(benchmarkFrom) }
                } else {
                    try {
                        val from = benchmarkFrom
                            ?: todayIst().minusYears(NiftyBenchmark.HISTORY_YEARS)
                        val history = gateway.benchmarkHistory(from)
                        history.navs.forEach { nav ->
                            if (nav.nav.signum() > 0 && !nav.date.isAfter(todayIst())) {
                                prices += PriceEntity(
                                    instrumentId = NiftyBenchmark.INSTRUMENT_ID,
                                    source = FeedSource.BENCHMARK_NIFTY50.name,
                                    asOf = nav.date,
                                    price = nav.nav,
                                    fetchedAt = fetchedAt,
                                    feedInstrumentKey = NiftyBenchmark.SCHEME_CODE,
                                )
                            }
                        }
                        succeeded += FeedSource.BENCHMARK_NIFTY50
                    } catch (e: Exception) {
                        failed += FeedSource.BENCHMARK_NIFTY50
                    }
                }
            }

            if (prices.isNotEmpty()) writePrices(prices)
            log.all().forEach { recordLog(it) }

            val updated = prices.map { it.instrumentId }
                .filter { it != NiftyBenchmark.INSTRUMENT_ID }
                .distinct().size
            val message = when {
                blockedNoConsent && succeeded.isEmpty() ->
                    "Price feeds are off. Allow them in Privacy centre — bulk files send nothing about you."
                succeeded.isNotEmpty() && failed.isEmpty() && updated > 0 ->
                    "Prices updated for $updated holding${if (updated == 1) "" else "s"}."
                succeeded.isNotEmpty() && failed.isEmpty() &&
                    FeedSource.BENCHMARK_NIFTY50 in succeeded ->
                    "Benchmark history updated. Showing last known holding prices."
                succeeded.isNotEmpty() && failed.isEmpty() ->
                    "No matching prices found. Showing last known prices."
                succeeded.isNotEmpty() ->
                    "Some prices updated ($updated holdings). ${failed.joinToString { it.displayName }} could not be reached — older prices kept."
                failed.isNotEmpty() ->
                    "Could not reach price sources. Showing last known prices."
                instruments.isEmpty() -> "No holdings to price yet."
                else -> "No matching prices found. Showing last known prices."
            }
            PriceRefreshResult(
                updatedInstruments = updated,
                sourcesSucceeded = succeeded,
                sourcesFailed = failed,
                blockedNoConsent = blockedNoConsent && succeeded.isEmpty(),
                message = message,
            )
        }

    companion object {
        val IST: ZoneId = ZoneId.of("Asia/Kolkata")
        const val MAX_MFAPI_LOOKUPS = 50
        const val MAX_YAHOO_LOOKUPS = 50
    }
}

/** Room wiring shared by manual refresh and the WorkManager worker. */
object PriceRefreshRunner {
    suspend fun run(db: HomefolioDatabase): PriceRefreshResult {
        val settings = db.settingsDao().get()
        val toggles = db.settingsDao().feedTogglesSnapshot()
            .mapNotNull { toggle ->
                runCatching { FeedSource.valueOf(toggle.source) }.getOrNull()
                    ?.let { it to toggle.enabled }
            }.toMap()
        val consent = FeedConsent(
            state = settings?.feedConsentState
                ?.let { runCatching { ConsentState.valueOf(it) }.getOrNull() }
                ?: ConsentState.NOT_ASKED,
            decidedAt = settings?.feedConsentDecidedAt,
            toggles = toggles,
        )
        val instruments = db.instrumentDao().observeAllSnapshot()
            .filter { it.id != NiftyBenchmark.INSTRUMENT_ID }
            .map { entity ->
                Instrument(
                    id = entity.id,
                    assetClass = entity.assetClass,
                    name = entity.name,
                    isin = entity.isin,
                    schemeCode = entity.schemeCode,
                    symbol = entity.symbol,
                    currency = entity.currency,
                )
            }
        // Benchmark observations cache in the prices table, whose FK
        // needs the synthetic instrument row to exist first. It carries
        // no ledger events and is excluded from holdings/instrument lists
        // in RoomPortfolioDataSource.
        if (consent.canFetch(FeedSource.BENCHMARK_NIFTY50)) {
            val now = Instant.now()
            runCatching {
                db.instrumentDao().insertAllIgnore(
                    listOf(
                        Instrument(
                            id = NiftyBenchmark.INSTRUMENT_ID,
                            assetClass = AssetClass.OTHER,
                            name = NiftyBenchmark.DISPLAY_NAME,
                            isin = NiftyBenchmark.ISIN,
                            schemeCode = NiftyBenchmark.SCHEME_CODE,
                        ).toEntity(now, now),
                    ),
                )
            }
        }
        // Incremental benchmark fetch: overlap a week behind the newest
        // cached observation; a cold cache gets the full history window.
        val latestBenchmarkDate = runCatching {
            db.priceDao().observeAll().first()
                .filter { it.instrumentId == NiftyBenchmark.INSTRUMENT_ID }
                .maxOfOrNull { it.asOf }
        }.getOrNull()
        val refresher = PriceRefresher(
            fetcher = HttpFetcher(),
            writePrices = { prices ->
                db.withTransaction {
                    prices.forEach { db.priceDao().upsert(it) }
                }
            },
            recordLog = { entry ->
                db.requestLogDao().insert(entry.toLogEntity())
                db.requestLogDao().pruneToNewest(500)
            },
            fetchBenchmark = true,
            benchmarkFrom = latestBenchmarkDate?.minusDays(7),
        )
        return refresher.refresh(instruments, consent)
    }

    private fun RequestLogEntry.toLogEntity(): RequestLogEntity = RequestLogEntity(
        id = UUID.randomUUID(),
        timestamp = timestamp,
        source = source.name,
        purpose = purpose.name,
        identifiersSent = identifiersSent.joinToString(",") { identifier ->
            when (identifier) {
                SentIdentifier.NoneBulk -> RequestLogEntity.IDENTIFIERS_NONE_BULK
                is SentIdentifier.SchemeCode -> "SCHEME:${identifier.code}"
                is SentIdentifier.Symbol -> "SYMBOL:${identifier.symbol}"
            }
        },
        responseBytes = responseBytes,
        outcome = outcome.name,
        httpStatus = httpStatus,
    )
}

/** Periodic background refresh. Consent is re-checked inside every run. */
class PriceRefreshWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        var db: HomefolioDatabase? = null
        return try {
            db = DatabaseFactory.create(applicationContext)
            val result = PriceRefreshRunner.run(db)
            if (result.sourcesFailed.isNotEmpty() && result.sourcesSucceeded.isEmpty() &&
                !result.blockedNoConsent
            ) {
                Result.retry()
            } else {
                Result.success()
            }
        } catch (e: Exception) {
            Result.retry()
        } finally {
            runCatching { db?.close() }
        }
    }

    companion object {
        private const val UNIQUE_NAME = "homefolio-price-refresh"

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<PriceRefreshWorker>(12, TimeUnit.HOURS)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build(),
                )
                .setInitialDelay(1, TimeUnit.HOURS)
                .build()
            runCatching { WorkManager.getInstance(context.applicationContext)
                .enqueueUniquePeriodicWork(
                    UNIQUE_NAME,
                    ExistingPeriodicWorkPolicy.KEEP,
                    request,
                ) }
        }

        fun cancel(context: Context) {
            runCatching { WorkManager.getInstance(context.applicationContext)
                .cancelUniqueWork(UNIQUE_NAME) }
        }
    }
}
