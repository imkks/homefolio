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

/**
 * Headers per feed host. AMFI/mfapi/Yahoo answer the identifying
 * Homefolio UA (live-verified 27 Dec 2026). NSE's archive sits behind
 * Akamai bot protection and returned HTTP 403 to that UA the same day;
 * Chavanni's proven recipe for this public bulk file is browser headers
 * plus a Referer, so only the NSE host gets those. No cookies, no
 * identifiers in any header.
 */
internal fun feedHeadersFor(url: String): Map<String, String> =
    when (runCatching { URL(url).host }.getOrNull()) {
        // NSE archive host (bhavcopy + index constituents share it).
        FeedSource.NSE_BHAVCOPY.host -> mapOf(
            "User-Agent" to "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
            "Accept" to "application/zip,application/octet-stream,*/*;q=0.8",
            "Referer" to "https://www.nseindia.com/",
        )
        // BSE's bulk CSV wants browser headers + its own Referer
        // (Chavanni's proven recipe for this public file).
        FeedSource.BSE_BHAVCOPY.host -> mapOf(
            "User-Agent" to "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
            "Accept" to "text/csv,text/plain,*/*;q=0.8",
            "Referer" to "https://www.bseindia.com/",
        )
        // Protean CRA: generic UA, nothing about the user or the app
        // (Chavanni's NPS recipe).
        FeedSource.NPS_NAV.host -> mapOf("User-Agent" to "Mozilla/5.0")
        else ->
        mapOf(
            "User-Agent" to "Homefolio/0.1 (offline-first portfolio ledger)",
            "Accept" to "*/*",
        )
    }

/** Retry-After is either delta-seconds or an HTTP-date; honour both. */
internal fun parseRetryAfterSeconds(header: String?, now: Instant): Long? {
    val value = header?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    value.toLongOrNull()?.let { return it.coerceAtLeast(0) }
    val date = runCatching {
        java.time.ZonedDateTime.parse(
            value,
            java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME,
        ).toInstant()
    }.getOrNull() ?: return null
    return Duration.between(now, date).seconds.coerceAtLeast(0)
}

/** HTTPS transport for core:feeds. No identifiers beyond the URL the gateway built. */
class HttpFetcher : Fetcher {
    override fun fetch(url: String): FetchResponse {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 60_000
            connection.instanceFollowRedirects = true
            feedHeadersFor(url).forEach { (name, value) ->
                connection.setRequestProperty(name, value)
            }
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
                retryAfterSeconds = parseRetryAfterSeconds(
                    connection.getHeaderField("Retry-After"),
                    Instant.now(),
                ),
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
    /**
     * Persist AMFI category headings by instrument id, captured from the
     * NAVAll heading lines in the same bulk file as the NAVs. Feeds
     * mutual-fund tax classification; nothing extra leaves the phone.
     */
    private val writeAmfiCategories: suspend (Map<UUID, String>) -> Unit = {},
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
    /**
     * Live consent re-read, consulted before each source and before
     * writing. Revoking consent mid-refresh (manual or worker) must
     * stop further fetches and discard unwritten prices, not merely
     * take effect on the next pass. Null = snapshot-only (tests).
     */
    private val consentNow: (suspend () -> FeedConsent)? = null,
) {
    suspend fun refresh(instruments: List<Instrument>, consent: FeedConsent): PriceRefreshResult =
        withContext(Dispatchers.IO) {
            val log = RequestLog()
            // Live consent: starts as the caller's snapshot, refreshed
            // from storage before each source (see consentNow).
            var currentConsent = consent
            suspend fun liveConsent(): FeedConsent {
                consentNow?.let { currentConsent = it() }
                return currentConsent
            }
            val gateway = FeedGateway(
                fetcher = fetcher,
                consent = { currentConsent },
                log = log,
                rateLimit = RateLimitPolicy(minIntervalPerSource = Duration.ZERO),
                clock = clock,
            )
            val fetchedAt = clock()
            // One IST "today" for the whole pass (no midnight-boundary
            // disagreement between sources). A price dated after today is
            // corrupt/clock-skewed data: written, it would become the
            // "latest" observation and shadow every real price until that
            // date arrives, so future-dated rows are never written.
            val today = todayIst()
            // Bulk rows older than the usable window (StalenessPolicy:
            // 7 days) still get written as history, but must not count
            // as "priced" and block the opt-in per-holding fallback —
            // NAVAll keeps defunct schemes with years-old NAV dates.
            val usableFrom = today.minusDays(7)
            val prices = mutableListOf<PriceEntity>()
            val amfiCategories = mutableMapOf<UUID, String>()
            val succeeded = mutableListOf<FeedSource>()
            val failed = mutableListOf<FeedSource>()
            var blockedNoConsent = false

            val funds = instruments.filter { it.assetClass == AssetClass.MUTUAL_FUND }
            val equities = instruments.filter {
                it.assetClass == AssetClass.EQUITY || it.assetClass == AssetClass.SGB
            }

            // --- Bulk: AMFI NAVAll -------------------------------------
            if (funds.isNotEmpty()) {
                if (!liveConsent().canFetch(FeedSource.AMFI_NAV)) {
                    blockedNoConsent = currentConsent.state != ConsentState.GRANTED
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
                            nav?.category?.takeIf { it.isNotBlank() }?.let { category ->
                                amfiCategories[instrument.id] = category
                            }
                            if (nav != null && nav.nav.signum() > 0 &&
                                !nav.date.isAfter(today)
                            ) {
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
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failed += FeedSource.AMFI_NAV
                    }
                }
            }

            // --- Bulk: NSE bhavcopy (walk back over holidays) ----------
            if (equities.isNotEmpty()) {
                if (!liveConsent().canFetch(FeedSource.NSE_BHAVCOPY)) {
                    blockedNoConsent = blockedNoConsent ||
                        currentConsent.state != ConsentState.GRANTED
                    runCatching { gateway.equityCloses(today) }
                } else {
                    var done = false
                    var lastError: Exception? = null
                    for (daysBack in 0..6) {
                        if (done) break
                        try {
                            val rows = gateway.equityCloses(today.minusDays(daysBack.toLong())).items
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
                                // ISIN is the security's identity; a ticker
                                // can be reused by a different company.
                                // Symbol is the fallback (ISIN changes
                                // after splits/bonuses, symbol survives).
                                val row = instrument.isin?.uppercase()?.let { byIsin[it] }
                                    ?: instrument.symbol?.uppercase()?.let { bySymbol[it] }
                                if (row != null && row.close.signum() > 0 &&
                                    !row.date.isAfter(today)
                                ) {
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
                            // Space the walk-back out like every other
                            // per-source request sequence.
                            if (daysBack < 6) delay(300)
                        } catch (e: IOException) {
                            lastError = e
                            break
                        } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                            lastError = e
                            break
                        }
                    }
                    if (!done) failed += FeedSource.NSE_BHAVCOPY
                }
            }

            // --- Bulk: BSE bhavcopy, only for equities NSE did not price --
            // Chavanni's policy: a portfolio fully covered by NSE makes
            // zero BSE requests. BSE-only listings get priced here instead
            // of falling to the per-symbol Yahoo opt-in.
            val nsePricedIds = prices
                .filter { !it.asOf.isBefore(usableFrom) }
                .map { it.instrumentId }.toSet()
            val bseCandidates = equities.filter { it.id !in nsePricedIds }
            if (bseCandidates.isNotEmpty() &&
                liveConsent().canFetch(FeedSource.BSE_BHAVCOPY)
            ) {
                var done = false
                for (daysBack in 0..6) {
                    if (done) break
                    try {
                        val rows = gateway.bseEquityCloses(
                            today.minusDays(daysBack.toLong()), today,
                        ).items
                        val byIsin = rows.groupBy { it.isin.uppercase() }
                        val bySymbol = rows.filter { it.symbol.isNotBlank() }
                            .groupBy { it.symbol.uppercase() }
                        bseCandidates.forEach { instrument ->
                            val row = instrument.isin?.uppercase()
                                ?.let { byIsin[it]?.firstOrNull() }
                                ?: instrument.symbol?.uppercase()
                                    ?.let { bySymbol[it]?.firstOrNull() }
                            if (row != null && row.closePrice.signum() > 0 &&
                                !row.tradeDate.isAfter(today)
                            ) {
                                prices += PriceEntity(
                                    instrumentId = instrument.id,
                                    source = FeedSource.BSE_BHAVCOPY.name,
                                    asOf = row.tradeDate,
                                    price = row.closePrice,
                                    fetchedAt = fetchedAt,
                                    feedInstrumentKey = row.symbol
                                        .ifBlank { row.scripCode },
                                )
                            }
                        }
                        succeeded += FeedSource.BSE_BHAVCOPY
                        done = true
                    } catch (e: FeedHttpException) {
                        if (e.httpStatus != 404) break
                        if (daysBack < 6) delay(300)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        break
                    }
                }
                if (!done) failed += FeedSource.BSE_BHAVCOPY
            }

            // --- Bulk: NPS NAV file, explicit opt-in only ---------------
            // Protean's terms do not clearly permit automatic fetching,
            // so this source is off by default (see core:feeds NpsNav.kt)
            // and only runs when the user switched it on. Instruments
            // without a scheme code make zero requests.
            val npsInstruments = instruments.filter {
                it.assetClass == AssetClass.NPS && !it.schemeCode.isNullOrBlank()
            }
            if (npsInstruments.isNotEmpty() &&
                liveConsent().canFetch(FeedSource.NPS_NAV)
            ) {
                var done = false
                for (date in com.homefolio.feeds.NpsNavParser.candidateDates(today)) {
                    if (done) break
                    try {
                        val rows = gateway.npsNavs(date, today)
                        val byScheme = rows.associateBy { it.schemeCode.uppercase() }
                        npsInstruments.forEach { instrument ->
                            val row = byScheme[instrument.schemeCode!!.trim().uppercase()]
                            if (row != null && row.nav.signum() > 0 &&
                                !row.navDate.isAfter(today)
                            ) {
                                prices += PriceEntity(
                                    instrumentId = instrument.id,
                                    source = FeedSource.NPS_NAV.name,
                                    asOf = row.navDate,
                                    price = row.nav,
                                    fetchedAt = fetchedAt,
                                    feedInstrumentKey = row.schemeCode,
                                )
                            }
                        }
                        succeeded += FeedSource.NPS_NAV
                        done = true
                    } catch (e: FeedHttpException) {
                        if (e.httpStatus != 404) break
                        delay(300)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        break
                    }
                }
                if (!done) failed += FeedSource.NPS_NAV
            }

            // --- Per-scheme mfapi: explicit opt-in only ----------------
            val pricedIds = prices
                .filter { !it.asOf.isBefore(usableFrom) }
                .map { it.instrumentId }.toMutableSet()
            val unpricedFunds = funds.filter {
                it.id !in pricedIds && !it.schemeCode.isNullOrBlank() &&
                    it.schemeCode!!.all { c -> c.isDigit() }
            }
            if (unpricedFunds.isNotEmpty() &&
                liveConsent().canFetch(FeedSource.MFAPI_HISTORY)
            ) {
                var anySuccess = false
                var rateLimited = false
                for (instrument in unpricedFunds.take(MAX_MFAPI_LOOKUPS)) {
                    try {
                        val history = gateway.latestNav(instrument.schemeCode!!)
                        val latest = history.navs.filter { !it.date.isAfter(today) }.maxByOrNull { it.date }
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
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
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
            if (unpricedEquities.isNotEmpty() &&
                liveConsent().canFetch(FeedSource.YAHOO_CHART)
            ) {
                var anySuccess = false
                var rateLimited = false
                for (instrument in unpricedEquities.take(MAX_YAHOO_LOOKUPS)) {
                    val symbol = instrument.symbol!!.trim().uppercase()
                    try {
                        val chart = gateway.yahooFallback(symbol)
                        val latest = chart.closes.filter { !it.date.isAfter(today) }.maxByOrNull { it.date }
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
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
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
                if (!liveConsent().canFetch(FeedSource.BENCHMARK_NIFTY50)) {
                    blockedNoConsent = blockedNoConsent ||
                        currentConsent.state != ConsentState.GRANTED
                    // Record the blocked attempt in the log via gateway gate.
                    runCatching { gateway.benchmarkHistory(benchmarkFrom) }
                } else {
                    try {
                        val from = benchmarkFrom
                            ?: today.minusYears(NiftyBenchmark.HISTORY_YEARS)
                        val history = gateway.benchmarkHistory(from)
                        history.navs.distinctBy { it.date }.forEach { nav ->
                            if (nav.nav.signum() > 0 && !nav.date.isAfter(today)) {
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
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failed += FeedSource.BENCHMARK_NIFTY50
                    }
                }
            }

            // Final gate: consent revoked while fetching discards the
            // unwritten prices/categories. The request log is still
            // recorded — those requests really did leave the phone.
            val revokedMidRefresh =
                liveConsent().state != ConsentState.GRANTED &&
                    consent.state == ConsentState.GRANTED
            if (revokedMidRefresh) {
                prices.clear()
                amfiCategories.clear()
                blockedNoConsent = true
            }
            if (prices.isNotEmpty()) writePrices(prices)
            if (amfiCategories.isNotEmpty()) writeAmfiCategories(amfiCategories)
            log.all().forEach { recordLog(it) }

            val updated = prices.map { it.instrumentId }
                .filter { it != NiftyBenchmark.INSTRUMENT_ID }
                .distinct().size
            val message = when {
                revokedMidRefresh ->
                    "Price feeds were turned off during the refresh, so " +
                        "nothing new was saved. Showing last known prices."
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
                blockedNoConsent = revokedMidRefresh ||
                    (blockedNoConsent && succeeded.isEmpty()),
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

    /** Consent exactly as stored right now (revoke-aware re-reads). */
    suspend fun readConsent(db: HomefolioDatabase): FeedConsent {
        val settings = db.settingsDao().get()
        val toggles = db.settingsDao().feedTogglesSnapshot()
            .mapNotNull { toggle ->
                runCatching { FeedSource.valueOf(toggle.source) }.getOrNull()
                    ?.let { it to toggle.enabled }
            }.toMap()
        return FeedConsent(
            state = settings?.feedConsentState
                ?.let { runCatching { ConsentState.valueOf(it) }.getOrNull() }
                ?: ConsentState.NOT_ASKED,
            decidedAt = settings?.feedConsentDecidedAt,
            toggles = toggles,
        )
    }

    suspend fun run(db: HomefolioDatabase): PriceRefreshResult {
        val consent = readConsent(db)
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
            writeAmfiCategories = { categories ->
                val at = Instant.now()
                db.withTransaction {
                    categories.forEach { (id, category) ->
                        db.instrumentDao().updateAmfiCategory(id, category, at)
                    }
                }
            },
            recordLog = { entry ->
                db.requestLogDao().insert(entry.toLogEntity())
                db.requestLogDao().pruneToNewest(500)
            },
            fetchBenchmark = true,
            // A future-dated cached row (legacy poison) must not push the
            // incremental window past today, which would return empty
            // history and fail every refresh from then on.
            benchmarkFrom = latestBenchmarkDate
                ?.takeIf { !it.isAfter(LocalDate.now(PriceRefresher.IST)) }
                ?.minusDays(7),
            consentNow = { readConsent(db) },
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
            if (result.sourcesFailed.isNotEmpty() &&
                result.sourcesSucceeded.isEmpty() &&
                !result.blockedNoConsent &&
                runAttemptCount < MAX_RETRY_ATTEMPTS
            ) {
                Result.retry()
            } else {
                // Success, blocked-by-consent, or retries exhausted:
                // the next periodic run is the retry. Retrying a
                // permanent failure forever only burns battery and
                // hammers sources that asked us to slow down.
                Result.success()
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            // WorkManager stopped us (revoke/constraint loss): never
            // convert cancellation into a retry.
            throw e
        } catch (e: Exception) {
            if (isTransientRefreshFailure(e) &&
                runAttemptCount < MAX_RETRY_ATTEMPTS
            ) {
                Result.retry()
            } else {
                Result.failure()
            }
        } finally {
            runCatching { db?.close() }
        }
    }

    companion object {
        private const val UNIQUE_NAME = "homefolio-price-refresh"
        private const val MAX_RETRY_ATTEMPTS = 3

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<PriceRefreshWorker>(12, TimeUnit.HOURS)
                // A total failure (incl. HTTP 429) retries after an hour,
                // doubling — never WorkManager's 30s default against
                // sources that just asked us to slow down. (KEEP policy:
                // applies when work is first enqueued / after revoke.)
                .setBackoffCriteria(
                    androidx.work.BackoffPolicy.EXPONENTIAL,
                    1,
                    TimeUnit.HOURS,
                )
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

/**
 * Worker retry classification: only I/O-shaped failures are transient.
 * Anything else (key unavailable, schema/programming errors) would fail
 * identically on every retry, so the worker reports failure and waits
 * for the next periodic run instead of looping.
 */
internal fun isTransientRefreshFailure(error: Throwable): Boolean =
    error is IOException ||
        error.cause?.let { it is IOException } == true
