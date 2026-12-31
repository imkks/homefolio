package com.homefolio.app.data.feeds

import java.util.Locale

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
import com.homefolio.database.FeedSourceToggleEntity
import com.homefolio.database.FeedStateEntity
import com.homefolio.database.PriceEntity
import com.homefolio.database.RequestLogEntity
import com.homefolio.database.toDomain
import com.homefolio.database.upsert
import com.homefolio.database.toEntity
import com.homefolio.ledger.HoldingsProjector
import com.homefolio.ledger.ProjectionContext
import com.homefolio.feeds.ConsentState
import com.homefolio.feeds.FeedConsent
import com.homefolio.feeds.FeedGateway
import com.homefolio.feeds.HELD_PRICE_SERIES
import com.homefolio.feeds.EmptyFeedException
import com.homefolio.feeds.FeedHttpException
import com.homefolio.feeds.FeedStateCodec
import com.homefolio.feeds.FeedStateKeys
import com.homefolio.feeds.FeedStateSnapshot
import com.homefolio.feeds.FeedSource
import com.homefolio.feeds.FetchResponse
import com.homefolio.feeds.Fetcher
import com.homefolio.feeds.NiftyBenchmark
import com.homefolio.feeds.RateLimitPolicy
import com.homefolio.feeds.RequestLog
import com.homefolio.feeds.RedirectBlockedException
import com.homefolio.feeds.RequestLogEntry
import com.homefolio.feeds.SentIdentifier
import com.homefolio.feeds.rotateByAttempt
import com.homefolio.feeds.EquityMetadata
import com.homefolio.feeds.EquityMetadataFeed
import com.homefolio.feeds.IsinRegistryEntry
import com.homefolio.feeds.RegistryKind
import com.homefolio.feeds.RegistrySource
import com.homefolio.feeds.mergeRegistryEntries
import com.homefolio.feeds.validIsin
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
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Outcome of one refresh pass. Old prices are always kept on failure. */
data class PriceRefreshResult(
    val updatedInstruments: Int = 0,
    val sourcesSucceeded: List<FeedSource> = emptyList(),
    val sourcesFailed: List<FeedSource> = emptyList(),
    val blockedNoConsent: Boolean = false,
    /** Sold-out (matter-set) instruments whose history was priced. */
    val historyUpdatedInstruments: Int = 0,
    /** Consent granted but every relevant source toggled off. */
    val feedsOff: Boolean = false,
    /** Held, feed-eligible instruments no source priced this pass. */
    val unmatchedInstruments: Int = 0,
    /**
     * Per-source matched/unmatched held instruments for this pass
     * (Data Health). Matched = a usable (within 7 days) price from
     * that source; unmatched = that source's targets it did not
     * price. Sources with no targets are absent, never 0/0.
     */
    val perSource: Map<FeedSource, SourceMatchStats> = emptyMap(),
    val message: String,
)

/** One source's outcome counts for one refresh pass. */
data class SourceMatchStats(
    val matched: Int,
    val unmatched: Int,
)

/**
 * Identifiers a bulk-file match proved, to persist on the instrument:
 * AMFI scheme code (ISIN match) and/or exchange symbol (bhavcopy match,
 * only when none is saved — enforced again in the DAO). Without this,
 * an ISIN-only fund/equity re-matches by ISIN forever and the
 * per-holding mfapi/Yahoo fallback can never run for it.
 */
data class InstrumentIdentifierBackfill(
    val schemeCode: String? = null,
    val symbol: String? = null,
    /** Exchange file that proved [symbol]: "NSE" or "BSE". */
    val symbolExchange: String? = null,
)

/**
 * Everything a refresh pass needs beyond the instrument list, loaded
 * by [PriceRefreshRunner] from Room. Defaults keep direct/test
 * construction working: no held/matter split (all instruments held),
 * no persisted feed state, no first-event bound.
 */
data class PriceRefreshContext(
    /**
     * Stored price dates per instrument per source. Gap-fill covered
     * checks are source-aware: a Yahoo close for a date must not
     * suppress the bhavcopy fetch that would supply that date's
     * prev_close. Null = fall back to the all-source date map.
     */
    val existingBySource: Map<UUID, Map<FeedSource, Set<LocalDate>>>? = null,
    /** First ledger-event date per instrument (gap-fill lower bound). */
    val firstEventDates: Map<UUID, LocalDate> = emptyMap(),
    /**
     * Held (quantity > 0) instrument ids. Instruments passed to the
     * pass but not held are the matter set (sold-out history) and are
     * only passed on import-triggered passes. Null = all held.
     */
    val heldIds: Set<UUID>? = null,
    /** Proving exchange per instrument id ("NSE"/"BSE"), when known. */
    val symbolExchanges: Map<UUID, String> = emptyMap(),
    /** Persisted no-data/empty-retry/cooldown/rotation state. */
    val feedState: FeedStateSnapshot = FeedStateSnapshot(),
    /** Persist the updated feed state at the end of the pass. */
    val writeFeedState: suspend (FeedStateSnapshot) -> Unit = {},
    /** Import/ledger-change pass: price sold-out history too. */
    val importTriggered: Boolean = false,
)

/**
 * Refresh-request queue while a pass is running (Chavanni
 * immediate.py _running/_pending): a request mid-pass queues
 * exactly one more run, however many arrive; an import-triggered
 * request upgrades the queued run to a matter-set pass; a dedup
 * key (grant + app-open asking for the same first pass) already
 * active or queued queues nothing. Pure state, unit-tested; the
 * state holder owns the coroutine that drains it.
 */
internal class PriceRefreshQueue {
    var pending: Boolean = false
        private set
    private var pendingImportTriggered: Boolean = false
    private var pendingDedupKey: String? = null
    var activeDedupKey: String? = null

    /** Queue a rerun; false when [dedupKey] is already covered. */
    fun requestWhileRunning(
        importTriggered: Boolean,
        dedupKey: String?,
    ): Boolean {
        if (dedupKey != null &&
            (dedupKey == activeDedupKey || dedupKey == pendingDedupKey)
        ) {
            return false
        }
        pending = true
        pendingImportTriggered =
            pendingImportTriggered || importTriggered
        if (pendingDedupKey == null) pendingDedupKey = dedupKey
        return true
    }

    /** Take the queued rerun, if any: (importTriggered, dedupKey). */
    fun takePending(): Pair<Boolean, String?>? {
        if (!pending) return null
        val next = pendingImportTriggered to pendingDedupKey
        clear()
        return next
    }

    fun clear() {
        pending = false
        pendingImportTriggered = false
        pendingDedupKey = null
    }
}

/**
 * Bhavcopy walk-back dates: today back [maxLookbackDays] calendar
 * days, skipping weekends, newest first. Chavanni walks calendar
 * days (max_lookback_days=7, delta 0..7), not 7 weekdays — counting
 * weekdays reaches files older than the oracle would ever ask for
 * and delays the honest "could not download within 7 days" failure.
 */
internal fun bhavcopyWalkBackDates(
    today: LocalDate,
    maxLookbackDays: Int = 7,
): List<LocalDate> = (0..maxLookbackDays)
    .map { today.minusDays(it.toLong()) }
    .filter { it.dayOfWeek.value <= 5 }

/**
 * App-open staleness for one instrument: more than one trading
 * (week)day has passed since its latest stored price, or it has no
 * price at all. Friday's close checked on Monday is one trading
 * day old — fresh.
 */
internal fun isPriceStaleForAppOpen(latestAsOf: LocalDate?, today: LocalDate): Boolean {
    if (latestAsOf == null) return true
    if (!latestAsOf.isBefore(today)) return false
    var tradingDays = 0
    var date = latestAsOf.plusDays(1)
    while (!date.isAfter(today)) {
        if (date.dayOfWeek.value <= 5) tradingDays++
        date = date.plusDays(1)
    }
    return tradingDays > 1
}

/**
 * App-open staleness across held instruments: stale when ANY held
 * instrument is stale or unpriced. A global latest-price max hid a
 * newly imported/unpriced holding behind another holding's fresh
 * price, so it never refreshed on open. No held instruments = not
 * stale (nothing to price; the check must not be consumed either).
 */
internal fun isAnyHeldPriceStaleForAppOpen(
    heldLatestAsOf: Collection<LocalDate?>,
    today: LocalDate,
): Boolean = heldLatestAsOf.any { isPriceStaleForAppOpen(it, today) }

/** Last recorded attempt per source, from the persisted request log. */
internal fun lastRunBySource(
    entries: List<RequestLogEntry>,
): Map<FeedSource, RequestLogEntry> =
    entries.groupBy { it.source }
        .mapValues { (_, sourceEntries) -> sourceEntries.maxBy { it.timestamp } }

/**
 * Headers per feed host. AMFI/mfapi answer the identifying
 * Homefolio UA (live-verified 27 Dec 2026). Yahoo gets Chavanni's
 * generic recipe (historical_equity.py:30-34: a Chrome-claiming UA
 * earns HTTP 429 there). NSE's archive sits behind
 * Akamai bot protection and returned HTTP 403 to that UA the same day;
 * Chavanni's proven recipe for this public bulk file is browser headers
 * plus a Referer, so only the NSE host gets those. No cookies, no
 * identifiers in any header.
 */
internal fun feedHeadersFor(url: String): Map<String, String> =
    when (runCatching { URL(url).host }.getOrNull()) {
        // niftyindices fallback (Chavanni equity_metadata.py
        // BROWSER_HEADERS, verbatim, for both constituent hosts).
        "www.niftyindices.com" -> mapOf(
            "User-Agent" to "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
            "Accept" to "text/csv,text/plain,*/*;q=0.8",
            "Referer" to "https://www.nseindia.com/",
        )
        // NSE archive host (bhavcopy + index constituents share it).
        FeedSource.NSE_BHAVCOPY.host -> mapOf(
            "User-Agent" to "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
            // Index constituents are CSV (equity_metadata.py headers);
            // bhavcopy is a zip.
            "Accept" to if ("/content/indices/" in url) {
                "text/csv,text/plain,*/*;q=0.8"
            } else {
                "application/zip,application/octet-stream,*/*;q=0.8"
            },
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
        // Yahoo: Chavanni historical_equity.py HEADERS, verbatim.
        FeedSource.YAHOO_CHART.host -> mapOf(
            "User-Agent" to "Mozilla/5.0",
            "Accept" to "application/json,text/plain,*/*",
        )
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

/**
 * Redirect policy: HTTPS only, and only within the source's own
 * registrable domain (portal.amfiindia.com -> www.amfiindia.com,
 * query1 -> query2.finance.yahoo.com). Auto-following to any
 * host would send the scheme code/symbol in the URL to a host
 * the disclosure never named and the log never recorded.
 * Returns the resolved target, or null when blocked.
 */
internal fun allowedRedirectTarget(from: URL, location: String?): URL? {
    val target = runCatching { URL(from, location) }.getOrNull()
        ?: return null
    if (target.protocol != "https") return null
    fun registrable(host: String): String =
        host.lowercase().split('.').takeLast(2).joinToString(".")
    val fromHost = from.host.lowercase()
    val toHost = target.host.lowercase()
    if (toHost.isBlank() || registrable(toHost) != registrable(fromHost)) {
        return null
    }
    return target
}

/** HTTPS transport for core:feeds. No identifiers beyond the URL the gateway built. */
class HttpFetcher : Fetcher {
    override fun fetch(url: String): FetchResponse {
        var current = URL(url)
        var redirects = 0
        while (true) {
            val connection = current.openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 15_000
                connection.readTimeout = 60_000
                // Manual redirects, revalidated per hop (see
                // allowedRedirectTarget); headers are recomputed
                // for the answering host, never carried across.
                connection.instanceFollowRedirects = false
                feedHeadersFor(current.toString()).forEach { (name, value) ->
                    connection.setRequestProperty(name, value)
                }
                val status = connection.responseCode
                if (status in REDIRECT_STATUSES) {
                    val location = connection.getHeaderField("Location")
                    val target = allowedRedirectTarget(current, location)
                        ?: throw RedirectBlockedException(
                            runCatching {
                                URL(current, location).host
                            }.getOrNull(),
                        )
                    if (++redirects > MAX_REDIRECTS) {
                        throw IOException("Price feed redirected too many times")
                    }
                    current = target
                    continue
                }
                val stream = if (status in 200..299) {
                    connection.inputStream
                } else {
                    connection.errorStream
                }
                val body = stream?.use { input ->
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(16 * 1024)
                    var total = 0
                    while (true) {
                        val read = input.read(buf)
                        if (read < 0) break
                        total += read
                        if (total > MAX_RESPONSE_BYTES) {
                            throw IOException(
                                "Price feed response exceeds size limit",
                            )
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
                    contentType = connection.contentType,
                    finalHost = current.host.lowercase(),
                )
            } finally {
                connection.disconnect()
            }
        }
    }

    private companion object {
        const val MAX_RESPONSE_BYTES = 50 * 1024 * 1024
        const val MAX_REDIRECTS = 5
        val REDIRECT_STATUSES = setOf(301, 302, 303, 307, 308)
    }
}

/**
 * Price refresh orchestration. Bulk files first (AMFI NAVAll, NSE/BSE
 * bhavcopy — nothing user-derived sent). Per-holding mfapi/Yahoo
 * lookups then run for held instruments the bulk files did not price,
 * under the same overall consent grant (Chavanni lookups.py default;
 * Privacy centre can switch them off). Every attempt, including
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
    /** Persist scheme codes / symbols a bulk match proved (backfill). */
    private val writeIdentifierBackfills:
        suspend (Map<UUID, InstrumentIdentifierBackfill>) -> Unit = {},
    /**
     * Stored price dates per instrument, for 14-day gap-fill and
     * first-price full-history detection. Null disables gap-fill
     * (tests/tools that only want the latest file); the runner always
     * passes the real map, empty when nothing is stored yet.
     */
    private val existingPriceDates: Map<UUID, Set<LocalDate>>? = null,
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
    private val context: PriceRefreshContext = PriceRefreshContext(),
    /**
     * Persist ISIN registry facts the bulk files proved (AMFI ISIN ->
     * scheme code, NSE/BSE bhavcopy membership, index constituents), so
     * recognition works offline. Runner merges in Chavanni source order.
     */
    private val writeIsinRegistry:
        suspend (List<IsinRegistryEntry>) -> Unit = {},
    /** Persist sector/market-cap fills (equity metadata). */
    private val writeSectorCaps:
        suspend (Map<UUID, Pair<String?, String?>>) -> Unit = {},
    /** Backfill sector/cap on stored disclosure rows by ISIN. */
    private val writeDisclosureMeta:
        suspend (Map<String, EquityMetadata>) -> Unit = {},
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
            // as "priced" and block the per-holding fallback —
            // NAVAll keeps defunct schemes with years-old NAV dates.
            val usableFrom = today.minusDays(7)
            val prices = mutableListOf<PriceEntity>()
            val amfiCategories = mutableMapOf<UUID, String>()
            val identifierBackfills =
                mutableMapOf<UUID, InstrumentIdentifierBackfill>()
            val registryEntries = mutableListOf<IsinRegistryEntry>()
            val sectorCaps = mutableMapOf<UUID, Pair<String?, String?>>()
            var disclosureMeta: Map<String, EquityMetadata> = emptyMap()
            fun backfillSchemeCode(id: UUID, code: String) {
                val current = identifierBackfills[id]
                identifierBackfills[id] =
                    (current ?: InstrumentIdentifierBackfill())
                        .copy(schemeCode = code)
            }
            fun backfillSymbol(id: UUID, symbol: String, exchange: String) {
                if (symbol.isBlank()) return
                val current = identifierBackfills[id]
                identifierBackfills[id] =
                    (current ?: InstrumentIdentifierBackfill())
                        .copy(symbol = symbol, symbolExchange = exchange)
            }
            val succeeded = mutableListOf<FeedSource>()
            val failed = mutableListOf<FeedSource>()
            var blockedNoConsent = false
            // Persisted feed bookkeeping, mutated through the pass and
            // written back at the end (no-data days, empty retries,
            // gap cooldown, lookup rotation).
            var feedState = context.feedState
            // Total bulk-file requests this pass (AMFI/NSE/BSE/NPS
            // walk-backs + gap-fill). Latest files run first, so the
            // cap bites gap-fill, never the latest price.
            var bulkRequests = 0
            var gapNeedsCooldown = false
            val heldIdsSnapshot = context.heldIds
            fun isHeld(id: UUID): Boolean =
                heldIdsSnapshot == null || id in heldIdsSnapshot
            val gapCoolingDown = !context.importTriggered &&
                feedState.gapCooldownUntil?.isAfter(fetchedAt) == true

            // OTHER is a safety net, not a dead end: an INF ISIN is a
            // fund scheme (AMFI), an INE ISIN is a listed security
            // (bhavcopy), whatever class the import guessed.
            val funds = instruments.filter {
                it.assetClass == AssetClass.MUTUAL_FUND ||
                    (it.assetClass == AssetClass.OTHER &&
                        it.isin?.uppercase(Locale.ROOT)?.startsWith("INF") == true)
            }
            val equities = instruments.filter {
                it.assetClass == AssetClass.EQUITY ||
                    it.assetClass == AssetClass.SGB ||
                    (it.assetClass == AssetClass.OTHER &&
                        it.isin?.uppercase(Locale.ROOT)?.startsWith("INE") == true)
            }

            // Match one NSE bhavcopy file against held equities.
            // Series hard filter first (HELD_PRICE_SERIES + GB): a BL
            // row for the same ISIN must never price a holding.
            fun applyNseRows(
                rows: List<com.homefolio.feeds.BhavcopyRow>,
                targets: List<Instrument>,
                collectRegistry: Boolean = false,
            ): Set<UUID> {
                if (collectRegistry) {
                    // Latest-file membership snapshot (Chavanni
                    // record_nse_bhavcopy_membership): every ISIN in
                    // the file, EQ series preferred per ISIN. Gap-fill
                    // files never collect — an older file must not
                    // overwrite the latest snapshot.
                    val byIsinAll = LinkedHashMap<String, com.homefolio.feeds.BhavcopyRow>()
                    for (row in rows) {
                        val isin = validIsin(row.isin) ?: continue
                        val prev = byIsinAll[isin]
                        if (prev == null || row.series.equals("EQ", true)) {
                            byIsinAll[isin] = row
                        }
                    }
                    for ((isin, row) in byIsinAll) {
                        registryEntries += IsinRegistryEntry(
                            isin = isin,
                            kind = if (isin.startsWith("INF")) {
                                RegistryKind.MF_SCHEME
                            } else {
                                RegistryKind.EQUITY
                            },
                            symbol = row.symbol.takeIf { it.isNotBlank() },
                            exchange = "NSE",
                            series = row.series.takeIf { it.isNotBlank() },
                            source = RegistrySource.NSE_BHAVCOPY,
                        )
                    }
                }
                val matched = mutableSetOf<UUID>()
                val held = rows.filter {
                    it.series.uppercase(Locale.ROOT) in HELD_PRICE_SERIES
                }
                fun pickPreferred(rs: List<com.homefolio.feeds.BhavcopyRow>) =
                    rs.firstOrNull { it.series.equals("EQ", true) }
                        ?: rs.firstOrNull { it.series.equals("GB", true) }
                        ?: rs.first()
                val bySymbol = held.groupBy { it.symbol.uppercase(Locale.ROOT) }
                    .mapValues { (_, rs) -> pickPreferred(rs) }
                val byIsin = held.filter { !it.isin.isNullOrBlank() }
                    .groupBy { it.isin!!.uppercase(Locale.ROOT) }
                    .mapValues { (_, rs) -> pickPreferred(rs) }
                targets.forEach { instrument ->
                    // ISIN is the security's identity; a ticker can be
                    // reused by a different company. Symbol is the
                    // fallback (ISIN changes after splits/bonuses,
                    // symbol survives).
                    val row = instrument.isin?.uppercase(Locale.ROOT)?.let { byIsin[it] }
                        ?: instrument.symbol?.uppercase(Locale.ROOT)?.let { bySymbol[it] }
                    if (row != null) {
                        if (instrument.symbol.isNullOrBlank()) {
                            backfillSymbol(instrument.id, row.symbol, "NSE")
                        }
                        if (row.close.signum() > 0 &&
                            !row.date.isAfter(today)
                        ) {
                            matched += instrument.id
                            prices += PriceEntity(
                                instrumentId = instrument.id,
                                source = FeedSource.NSE_BHAVCOPY.name,
                                asOf = row.date,
                                price = row.close,
                                prevClose = row.prevClose
                                    ?.takeIf { it.signum() > 0 },
                                fetchedAt = fetchedAt,
                                feedInstrumentKey = row.symbol,
                            )
                        }
                    }
                }
                return matched
            }

            // Match one BSE bhavcopy file: ISIN only, no symbol fallback.
            fun applyBseRows(
                rows: List<com.homefolio.feeds.BseBhavcopyRow>,
                targets: List<Instrument>,
                collectRegistry: Boolean = false,
            ): Set<UUID> {
                if (collectRegistry) {
                    // BSE scrip registry observations (Chavanni
                    // _upsert_bse_registry): scrip -> ISIN/symbol/name.
                    for (row in rows) {
                        val isin = validIsin(row.isin) ?: continue
                        registryEntries += IsinRegistryEntry(
                            isin = isin,
                            kind = if (isin.startsWith("INF")) {
                                RegistryKind.MF_SCHEME
                            } else {
                                RegistryKind.EQUITY
                            },
                            name = row.name.takeIf { it.isNotBlank() },
                            symbol = row.symbol.takeIf { it.isNotBlank() },
                            exchange = "BSE",
                            scripCode = row.scripCode.takeIf { it.isNotBlank() },
                            series = row.series.takeIf { it.isNotBlank() },
                            source = RegistrySource.BSE_BHAVCOPY,
                        )
                    }
                }
                val matched = mutableSetOf<UUID>()
                val byIsin = rows.groupBy { it.isin.uppercase(Locale.ROOT) }
                targets.forEach { instrument ->
                    val row = instrument.isin?.uppercase(Locale.ROOT)
                        ?.let { byIsin[it]?.firstOrNull() }
                    if (row != null) {
                        if (instrument.symbol.isNullOrBlank()) {
                            backfillSymbol(instrument.id, row.symbol, "BSE")
                        }
                        if (row.closePrice.signum() > 0 &&
                            !row.tradeDate.isAfter(today)
                        ) {
                            matched += instrument.id
                            prices += PriceEntity(
                                instrumentId = instrument.id,
                                source = FeedSource.BSE_BHAVCOPY.name,
                                asOf = row.tradeDate,
                                price = row.closePrice,
                                prevClose = row.prevClose
                                    ?.takeIf { it.signum() > 0 },
                                fetchedAt = fetchedAt,
                                feedInstrumentKey = row.symbol
                                    .ifBlank { row.scripCode },
                            )
                        }
                    }
                }
                return matched
            }

            // Weekdays in the 14-day gap-fill window before [latest]
            // still worth asking [source] for (Chavanni
            // fill_bhavcopy_gaps / BSE gap-fill):
            // - only targets that could appear in the file (ISIN
            //   present; the oracle's held map is ISIN-keyed),
            // - never before a target's first ledger event,
            // - never a persisted no-data day,
            // - covered checks are source-aware: NSE a date is covered
            //   when any target already has an NSE price that date,
            //   BSE when every target has a BSE price (oracle
            //   asymmetry). A Yahoo close never covers a bhavcopy
            //   date, so its prev_close still gets filled.
            fun gapFillDates(
                source: FeedSource,
                latest: LocalDate,
                targets: List<Instrument>,
            ): List<LocalDate> {
                if (existingPriceDates == null &&
                    context.existingBySource == null
                ) {
                    return emptyList()
                }
                val gapTargets = targets.filter { !it.isin.isNullOrBlank() }
                if (gapTargets.isEmpty()) return emptyList()
                val writtenBySource = prices
                    .filter { it.source == source.name }
                    .groupBy({ it.instrumentId }, { it.asOf })
                val bySourceSnapshot = context.existingBySource
                fun sourceDates(id: UUID): Set<LocalDate> {
                    // Source-aware map present: only that source's
                    // dates cover. Falling back to the all-source map
                    // for a missing source entry would let a Yahoo
                    // date suppress the bhavcopy fill again.
                    val stored = if (bySourceSnapshot != null) {
                        bySourceSnapshot[id]?.get(source) ?: emptySet()
                    } else {
                        existingPriceDates?.get(id) ?: emptySet()
                    }
                    return stored + (writtenBySource[id] ?: emptyList())
                }
                val noData = feedState.noDataDays(source)
                val windowStart = latest.minusDays(GAP_FILL_DAYS)
                return generateSequence(windowStart) { it.plusDays(1) }
                    .takeWhile { it.isBefore(latest) }
                    .filter { it.dayOfWeek.value <= 5 }
                    .filter { it !in noData }
                    .filter { date ->
                        gapTargets.any { instrument ->
                            val first = context.firstEventDates[instrument.id]
                            first == null || !date.isBefore(first)
                        }
                    }
                    .filter { date ->
                        if (source == FeedSource.BSE_BHAVCOPY) {
                            !gapTargets.all { date in sourceDates(it.id) }
                        } else {
                            gapTargets.none { date in sourceDates(it.id) }
                        }
                    }
                    .toList()
            }

            /**
             * Fetch each gap date once, recording no-data days and
             * empty-file retries into [feedState] so the next pass
             * does not re-ask. A missing day is never a source
             * failure (the latest file already succeeded); errors and
             * budget exhaustion arm the gap cooldown instead of
             * storming on every refresh.
             */
            suspend fun fillGaps(
                source: FeedSource,
                latest: LocalDate,
                targets: List<Instrument>,
                fetchAndApply: (LocalDate) -> Set<UUID>,
            ) {
                if (gapCoolingDown) return
                val gapTargets = targets.filter { !it.isin.isNullOrBlank() }
                for (date in gapFillDates(source, latest, targets)) {
                    if (!liveConsent().canFetch(source)) break
                    if (bulkRequests >= MAX_BULK_REQUESTS_PER_PASS) {
                        gapNeedsCooldown = true
                        break
                    }
                    delay(300)
                    bulkRequests++
                    try {
                        val matched = fetchAndApply(date)
                            .intersect(gapTargets.map { it.id }.toSet())
                        feedState = feedState.clearEmptyRetries(source, date)
                        if (matched.isEmpty()) {
                            // File exists but none of our instruments
                            // are in it: no data for us that day.
                            feedState = feedState.recordNoData(source, date)
                        } else if (source == FeedSource.BSE_BHAVCOPY &&
                            matched.size < gapTargets.size
                        ) {
                            // Some BSE target still uncovered that
                            // date; the oracle re-asks, so cool down
                            // rather than re-asking every pass.
                            gapNeedsCooldown = true
                        }
                    } catch (e: EmptyFeedException) {
                        feedState = feedState.recordEmptyFile(source, date)
                        if (date !in feedState.noDataDays(source)) {
                            gapNeedsCooldown = true
                        }
                    } catch (e: FeedHttpException) {
                        if (e.httpStatus == 404 && !e.softNotFound) {
                            feedState = feedState.recordNoData(source, date)
                        } else {
                            // Soft-404 HTML / 403 / 5xx: ambiguous,
                            // never persisted as no-data; cool down.
                            gapNeedsCooldown = true
                        }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        gapNeedsCooldown = true
                    }
                }
            }

            // --- Bulk: AMFI NAVAll -------------------------------------
            if (funds.isNotEmpty()) {
                if (!liveConsent().canFetch(FeedSource.AMFI_NAV)) {
                    blockedNoConsent = currentConsent.state != ConsentState.GRANTED
                    // Record the blocked attempt in the log via gateway gate.
                    runCatching { gateway.latestNavs() }
                } else {
                    try {
                        bulkRequests++
                        val navs = gateway.latestNavs().items
                        // First row wins on duplicate scheme code / ISIN:
                        // a later duplicate (stale plan row) must never
                        // overwrite the first match.
                        val byCode = HashMap<String, com.homefolio.feeds.AmfiNav>()
                        val byIsin = HashMap<String, com.homefolio.feeds.AmfiNav>()
                        navs.forEach { nav ->
                            byCode.putIfAbsent(nav.schemeCode, nav)
                            nav.isinGrowthOrPayout?.uppercase(Locale.ROOT)?.let {
                                byIsin.putIfAbsent(it, nav)
                            }
                            nav.isinReinvestment?.uppercase(Locale.ROOT)?.let {
                                byIsin.putIfAbsent(it, nav)
                            }
                        }
                        // Registry: every scheme's ISIN -> AMFI code,
                        // so a fund imported later recognises offline.
                        for (nav in navs) {
                            for (isin in listOfNotNull(
                                nav.isinGrowthOrPayout,
                                nav.isinReinvestment,
                            )) {
                                val valid = validIsin(isin) ?: continue
                                registryEntries += IsinRegistryEntry(
                                    isin = valid,
                                    kind = RegistryKind.MF_SCHEME,
                                    name = nav.schemeName
                                        .takeIf { it.isNotBlank() },
                                    amfiCode = nav.schemeCode,
                                    source = RegistrySource.AMFI_NAV,
                                )
                            }
                        }
                        funds.forEach { instrument ->
                            // ISIN first (Chavanni amfi.py: ISIN match,
                            // scheme-code fallback): a saved code can be
                            // another plan's, the ISIN cannot.
                            val isinNav = instrument.isin?.uppercase(Locale.ROOT)
                                ?.let { byIsin[it] }
                            val nav = isinNav
                                ?: instrument.schemeCode?.let { byCode[it] }
                            // Scheme-code backfill only from a fresh
                            // (usable-window, non-future) ISIN-matched
                            // row: a defunct scheme's years-old NAV row
                            // must not stamp its code onto a live
                            // holding and poison mfapi lookups.
                            val fresh = nav != null &&
                                !nav.date.isAfter(today) &&
                                !nav.date.isBefore(usableFrom)
                            if (fresh && nav != null && isinNav != null &&
                                nav.schemeCode != instrument.schemeCode
                            ) {
                                backfillSchemeCode(instrument.id, nav.schemeCode)
                            }
                            if (fresh) {
                                nav?.category?.takeIf { it.isNotBlank() }
                                    ?.let { category ->
                                        amfiCategories[instrument.id] = category
                                    }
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
                    var latestDate: LocalDate? = null
                    // 7 calendar days skipping weekends (oracle), and
                    // a non-404 (403 Akamai, 5xx, empty/broken file)
                    // keeps walking to the previous day exactly like
                    // a 404: only a usable file ends the walk.
                    val candidates = bhavcopyWalkBackDates(today)
                    for ((index, date) in candidates.withIndex()) {
                        if (done) break
                        if (bulkRequests >= MAX_BULK_REQUESTS_PER_PASS) break
                        try {
                            bulkRequests++
                            val rows = gateway.equityCloses(date).items
                            val usableRows = rows.filter {
                                !it.date.isAfter(today)
                            }
                            if (usableRows.isEmpty()) {
                                // Only future-dated rows: corrupt file,
                                // keep walking, write nothing.
                                if (index < candidates.lastIndex) delay(300)
                                continue
                            }
                            feedState = feedState.clearEmptyRetries(
                                FeedSource.NSE_BHAVCOPY, date,
                            )
                            applyNseRows(usableRows, equities, collectRegistry = true)
                            latestDate = usableRows.maxOfOrNull { it.date }
                            succeeded += FeedSource.NSE_BHAVCOPY
                            done = true
                        } catch (e: EmptyFeedException) {
                            feedState = feedState.recordEmptyFile(
                                FeedSource.NSE_BHAVCOPY, date,
                            )
                            if (index < candidates.lastIndex) delay(300)
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            // 404 holiday, 403, IO, parse: previous
                            // day's file, spaced like every other
                            // per-source sequence.
                            if (index < candidates.lastIndex) delay(300)
                        }
                    }
                    if (!done) {
                        failed += FeedSource.NSE_BHAVCOPY
                    } else if (latestDate != null) {
                        fillGaps(
                            FeedSource.NSE_BHAVCOPY, latestDate, equities,
                        ) { date ->
                            applyNseRows(
                                gateway.equityCloses(date).items, equities,
                            )
                        }
                    }
                }
            }

            // --- Bulk: BSE bhavcopy, only for equities NSE did not price --
            // Chavanni's policy: a portfolio fully covered by NSE makes
            // zero BSE requests. BSE-only listings get priced here.
            // Matching is ISIN only. A 200 HTML soft-404 arrives as a
            // synthetic 404 from the gateway, so the walk-back below
            // tries the previous weekday exactly like a real 404.
            // Sold-out matter instruments only trigger BSE when they
            // have no price history yet (import pass).
            val nsePricedIds = prices
                .filter { !it.asOf.isBefore(usableFrom) }
                .map { it.instrumentId }.toSet()
            fun hasExistingHistory(id: UUID): Boolean =
                !(existingPriceDates?.get(id).isNullOrEmpty()) ||
                    prices.any { it.instrumentId == id }
            val bseCandidates = equities.filter {
                it.id !in nsePricedIds &&
                    (isHeld(it.id) ||
                        (context.importTriggered && !hasExistingHistory(it.id)))
            }
            if (bseCandidates.isNotEmpty() &&
                liveConsent().canFetch(FeedSource.BSE_BHAVCOPY)
            ) {
                var done = false
                var latestDate: LocalDate? = null
                val candidates = bhavcopyWalkBackDates(today)
                for ((index, date) in candidates.withIndex()) {
                    if (done) break
                    if (bulkRequests >= MAX_BULK_REQUESTS_PER_PASS) break
                    try {
                        bulkRequests++
                        val rows = gateway.bseEquityCloses(date, today).items
                        feedState = feedState.clearEmptyRetries(
                            FeedSource.BSE_BHAVCOPY, date,
                        )
                        applyBseRows(rows, bseCandidates, collectRegistry = true)
                        latestDate = rows.maxOfOrNull { it.tradeDate }
                        succeeded += FeedSource.BSE_BHAVCOPY
                        done = true
                    } catch (e: FeedHttpException) {
                        // 404 / soft-404 HTML: previous weekday. Any
                        // other status is a source failure (oracle
                        // raises), not a walk-back.
                        if (e.httpStatus != 404) break
                        if (index < candidates.lastIndex) delay(300)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        break
                    }
                }
                if (!done) {
                    failed += FeedSource.BSE_BHAVCOPY
                } else if (latestDate != null) {
                    fillGaps(
                        FeedSource.BSE_BHAVCOPY, latestDate, bseCandidates,
                    ) { date ->
                        applyBseRows(
                            gateway.bseEquityCloses(date, today).items,
                            bseCandidates,
                        )
                    }
                }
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
                    if (bulkRequests >= MAX_BULK_REQUESTS_PER_PASS) break
                    try {
                        bulkRequests++
                        val rows = gateway.npsNavs(date, today)
                        // Max navDate per scheme: the file repeats an
                        // earlier NAV beside the new one, and row order
                        // must not price from the stale row.
                        val byScheme = com.homefolio.feeds.NpsNavParser
                            .latestByScheme(rows)
                        npsInstruments.forEach { instrument ->
                            val row = byScheme[instrument.schemeCode!!.trim().uppercase(Locale.ROOT)]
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

            // --- Per-scheme mfapi fallback -----------------------------
            // Runs under the overall grant for held funds bulk did not
            // price (Privacy centre can switch it off), plus sold-out
            // matter funds with no history on import passes. A scheme
            // code backfilled by this pass's AMFI ISIN match is usable
            // at once. No stored history stores the full mfapi
            // history (even when bulk just wrote the latest NAV);
            // later passes take the latest NAV only. The per-pass cap
            // rotates: never-attempted first, then oldest attempt.
            val pricedIds = prices
                .filter { !it.asOf.isBefore(usableFrom) }
                .map { it.instrumentId }.toMutableSet()
            fun schemeCodeOf(instrument: Instrument): String? =
                identifierBackfills[instrument.id]?.schemeCode
                    ?: instrument.schemeCode
            fun symbolOf(instrument: Instrument): String? =
                instrument.symbol?.takeIf { it.isNotBlank() }
                    ?: identifierBackfills[instrument.id]?.symbol
            fun exchangeOf(instrument: Instrument): String? =
                identifierBackfills[instrument.id]?.symbolExchange
                    ?: context.symbolExchanges[instrument.id]
            fun isFirstPrice(instrument: Instrument): Boolean =
                existingPriceDates?.get(instrument.id).isNullOrEmpty()
            fun needsLookup(instrument: Instrument): Boolean =
                if (isHeld(instrument.id)) {
                    instrument.id !in pricedIds
                } else {
                    context.importTriggered && isFirstPrice(instrument)
                }
            val unpricedFunds = rotateByAttempt(
                funds.filter { instrument ->
                    val code = schemeCodeOf(instrument)
                    needsLookup(instrument) && !code.isNullOrBlank() &&
                        code.all { c -> c.isDigit() }
                },
                feedState.mfapiAttemptedAt,
            ) { it.id }
            if (unpricedFunds.isNotEmpty() &&
                liveConsent().canFetch(FeedSource.MFAPI_HISTORY)
            ) {
                var anySuccess = false
                var attempted = 0
                for (instrument in unpricedFunds.take(MAX_MFAPI_LOOKUPS)) {
                    if (!liveConsent().canFetch(FeedSource.MFAPI_HISTORY)) {
                        break
                    }
                    attempted++
                    feedState = feedState.copy(
                        mfapiAttemptedAt = feedState.mfapiAttemptedAt +
                            (instrument.id to
                                fetchedAt.plusMillis(attempted.toLong())),
                    )
                    val code = schemeCodeOf(instrument)!!
                    try {
                        val history = if (isFirstPrice(instrument)) {
                            gateway.navHistory(code)
                        } else {
                            gateway.latestNav(code)
                        }
                        val usable = history.navs
                            .filter { !it.date.isAfter(today) && it.nav.signum() > 0 }
                            .distinctBy { it.date }
                        usable.forEach { nav ->
                            prices += PriceEntity(
                                instrumentId = instrument.id,
                                source = FeedSource.MFAPI_HISTORY.name,
                                asOf = nav.date,
                                price = nav.nav,
                                fetchedAt = fetchedAt,
                                feedInstrumentKey = code,
                            )
                        }
                        if (usable.isNotEmpty()) {
                            if (usable.maxOf { it.date } >= usableFrom) {
                                pricedIds += instrument.id
                            }
                            anySuccess = true
                        }
                    } catch (e: FeedHttpException) {
                        if (e.httpStatus == 429) break
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // Per-scheme failure: keep old price, log recorded.
                    }
                    delay(300) // polite spacing
                }
                if (anySuccess) {
                    succeeded += FeedSource.MFAPI_HISTORY
                } else if (attempted > 0) {
                    // Every lookup failed/empty: source failure, not
                    // a silent success (zero rows = failure).
                    failed += FeedSource.MFAPI_HISTORY
                }
            }

            // --- Per-symbol Yahoo fallback -----------------------------
            // Same grant/policy/rotation as mfapi. No stored history
            // stores ~10 years of closes in one period1/period2
            // request; later passes fetch the last month and store
            // every close returned (idempotent upserts fill small
            // gaps). Closes are split-unadjusted with prev_close
            // pairing from the parser; BSE-provenance symbols ask
            // .BO first, others .NS then .BO.
            val unpricedEquities = rotateByAttempt(
                equities.filter {
                    needsLookup(it) && !symbolOf(it).isNullOrBlank()
                },
                feedState.yahooAttemptedAt,
            ) { it.id }
            if (unpricedEquities.isNotEmpty() &&
                liveConsent().canFetch(FeedSource.YAHOO_CHART)
            ) {
                var anySuccess = false
                var attempted = 0
                for (instrument in unpricedEquities.take(MAX_YAHOO_LOOKUPS)) {
                    if (!liveConsent().canFetch(FeedSource.YAHOO_CHART)) {
                        break
                    }
                    attempted++
                    feedState = feedState.copy(
                        yahooAttemptedAt = feedState.yahooAttemptedAt +
                            (instrument.id to
                                fetchedAt.plusMillis(attempted.toLong())),
                    )
                    val symbol = symbolOf(instrument)!!.trim().uppercase(Locale.ROOT)
                    try {
                        val from = if (isFirstPrice(instrument)) {
                            today.minusYears(HISTORY_YEARS)
                        } else {
                            today.minusMonths(1)
                        }
                        val chart = gateway.yahooFallback(
                            symbol,
                            from = from,
                            toExclusive = today.plusDays(1),
                            preferBse = exchangeOf(instrument) == "BSE",
                        )
                        val usable = chart.closesWithPrev
                            .filter {
                                !it.date.isAfter(today) &&
                                    it.close.signum() > 0
                            }
                            .distinctBy { it.date }
                        usable.forEach { close ->
                            prices += PriceEntity(
                                instrumentId = instrument.id,
                                source = FeedSource.YAHOO_CHART.name,
                                asOf = close.date,
                                price = close.close,
                                prevClose = close.prevClose
                                    ?.takeIf { it.signum() > 0 },
                                fetchedAt = fetchedAt,
                                feedInstrumentKey = chart.symbol.ifBlank { symbol },
                            )
                        }
                        if (usable.isNotEmpty()) {
                            if (usable.maxOf { it.date } >= usableFrom) {
                                pricedIds += instrument.id
                            }
                            anySuccess = true
                        }
                    } catch (e: FeedHttpException) {
                        if (e.httpStatus == 429) break
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // Per-symbol failure: keep old price, log recorded.
                    }
                    delay(300) // polite spacing
                }
                if (anySuccess) {
                    succeeded += FeedSource.YAHOO_CHART
                } else if (attempted > 0) {
                    failed += FeedSource.YAHOO_CHART
                }
            }

            // --- Equity metadata: index constituents ------------------
            // Sector/market-cap + ISIN registry from the five index
            // lists (Chavanni equity_metadata.py sync_equity_metadata):
            // NSE archive first, niftyindices fallback per file, first
            // non-null sector/cap wins in source order. Off by default;
            // only runs when the user switched EQUITY_METADATA on.
            // Failure keeps saved sector/cap and never blocks prices.
            if (equities.isNotEmpty() &&
                liveConsent().canFetch(FeedSource.EQUITY_METADATA)
            ) {
                val lists = ArrayList<Pair<List<com.homefolio.feeds.IndexConstituent>, String?>>()
                for ((fileName, capLabel) in
                    EquityMetadataFeed.INDEX_CAP_SOURCES) {
                    if (!liveConsent().canFetch(FeedSource.EQUITY_METADATA)) break
                    try {
                        lists += gateway.equityMetadata(fileName) to capLabel
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // Oracle: a list that cannot be read is skipped;
                        // zero lists read is the failure (below).
                    }
                    delay(300)
                }
                if (lists.isEmpty()) {
                    failed += FeedSource.EQUITY_METADATA
                } else {
                    val (byIsin, bySymbol) = EquityMetadataFeed.merge(lists)
                    disclosureMeta = byIsin
                    for (row in lists.flatMap { it.first }) {
                        val isin = validIsin(row.isin) ?: continue
                        val meta = byIsin[isin]
                        registryEntries += IsinRegistryEntry(
                            isin = isin,
                            kind = RegistryKind.EQUITY,
                            name = row.companyName.takeIf { it.isNotBlank() },
                            symbol = row.symbol.takeIf { it.isNotBlank() },
                            exchange = "NSE",
                            sector = meta?.sector,
                            marketCap = meta?.marketCap,
                            series = row.series.takeIf { it.isNotBlank() },
                            source = RegistrySource.EQUITY_METADATA,
                        )
                    }
                    for (instrument in equities) {
                        val meta = instrument.isin?.uppercase(Locale.ROOT)
                            ?.let { byIsin[it] }
                            ?: instrument.symbol?.uppercase(Locale.ROOT)
                                ?.let { bySymbol[it] }
                            ?: continue
                        if (meta.sector != null || meta.marketCap != null) {
                            sectorCaps[instrument.id] =
                                meta.sector to meta.marketCap
                        }
                    }
                    succeeded += FeedSource.EQUITY_METADATA
                }
            }

            // --- Benchmark proxy history (fixed public scheme code) ----
            // One mfapi request, consent-gated and request-logged like
            // every other fetch; observations cache in the prices table
            // under NiftyBenchmark.INSTRUMENT_ID. Failure keeps the old
            // cache and never blocks holding prices above. A
            // future-dated NAV is corrupt data: the source fails and
            // nothing is written, never a silent partial success.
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
                        require(history.navs.none { it.date.isAfter(today) }) {
                            "Benchmark proxy returned a future-dated NAV"
                        }
                        history.navs.distinctBy { it.date }.forEach { nav ->
                            if (nav.nav.signum() > 0) {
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
            // Feed state (no-data days etc.) is still persisted: it
            // records public-file facts from requests that did happen,
            // and dropping it would re-storm the same holiday files
            // on the next grant.
            val revokedMidRefresh =
                liveConsent().state != ConsentState.GRANTED &&
                    consent.state == ConsentState.GRANTED
            if (revokedMidRefresh) {
                prices.clear()
                amfiCategories.clear()
                identifierBackfills.clear()
                registryEntries.clear()
                sectorCaps.clear()
                disclosureMeta = emptyMap()
                blockedNoConsent = true
            }
            if (prices.isNotEmpty()) writePrices(prices)
            if (amfiCategories.isNotEmpty()) writeAmfiCategories(amfiCategories)
            if (identifierBackfills.isNotEmpty()) {
                writeIdentifierBackfills(identifierBackfills)
            }
            if (registryEntries.isNotEmpty()) {
                writeIsinRegistry(registryEntries)
            }
            if (sectorCaps.isNotEmpty()) {
                writeSectorCaps(sectorCaps)
            }
            if (disclosureMeta.isNotEmpty()) {
                writeDisclosureMeta(disclosureMeta)
            }
            if (gapNeedsCooldown) {
                feedState = feedState.copy(
                    gapCooldownUntil = fetchedAt.plus(GAP_COOLDOWN),
                )
            }
            feedState = feedState.pruned(
                nseWindowStart = today.minusDays(GAP_FILL_DAYS + 7),
                bseWindowStart = today.minusDays(30),
            )
            runCatching { context.writeFeedState(feedState) }
            log.all().forEach { recordLog(it) }

            // Honest counts: "updated" is held instruments with a
            // usable (within 7 days) price written this pass — a
            // stale history row or a sold-out history fill is not a
            // holding update. "Unmatched" is held instruments with
            // no usable price stored or written; an already-fresh
            // stored price is matched even if this pass failed.
            val updated = prices
                .filter {
                    !it.asOf.isBefore(usableFrom) &&
                        it.instrumentId != NiftyBenchmark.INSTRUMENT_ID &&
                        isHeld(it.instrumentId)
                }
                .map { it.instrumentId }.distinct().size
            val historyUpdated = prices
                .filter {
                    it.instrumentId != NiftyBenchmark.INSTRUMENT_ID &&
                        !isHeld(it.instrumentId)
                }
                .map { it.instrumentId }.distinct().size
            val consideredIds = (funds + equities + npsInstruments)
                .filter { isHeld(it.id) }
                .map { it.id }.toSet()
            val existingUsableIds = consideredIds.filter { id ->
                existingPriceDates?.get(id)?.any { date ->
                    !date.isBefore(usableFrom) && !date.isAfter(today)
                } == true
            }.toSet()
            val matchedIds = pricedIds + existingUsableIds
            val unmatched = if (revokedMidRefresh) {
                0
            } else {
                consideredIds.count { it !in matchedIds }
            }
            // Consent granted but every source that could price a
            // held instrument is toggled off: say feeds are off,
            // never "no matching prices".
            val relevantSources = buildSet {
                if (funds.any { isHeld(it.id) }) {
                    add(FeedSource.AMFI_NAV)
                    add(FeedSource.MFAPI_HISTORY)
                }
                if (equities.any { isHeld(it.id) }) {
                    add(FeedSource.NSE_BHAVCOPY)
                    add(FeedSource.BSE_BHAVCOPY)
                    add(FeedSource.YAHOO_CHART)
                }
                if (npsInstruments.any { isHeld(it.id) }) {
                    add(FeedSource.NPS_NAV)
                }
            }
            val feedsOff = !revokedMidRefresh &&
                currentConsent.state == ConsentState.GRANTED &&
                consideredIds.isNotEmpty() &&
                relevantSources.none { currentConsent.canFetch(it) }
            val unmatchedNote = if (
                unmatched > 0 && !feedsOff &&
                (succeeded.isNotEmpty() || failed.isNotEmpty())
            ) {
                " $unmatched holding${if (unmatched == 1) "" else "s"} " +
                    "had no matching price."
            } else {
                ""
            }
            val historyNote = if (historyUpdated > 0 && updated > 0) {
                " Price history also updated for $historyUpdated " +
                    "sold-out holding${if (historyUpdated == 1) "" else "s"}."
            } else {
                ""
            }
            val message = when {
                revokedMidRefresh ->
                    "Price feeds were turned off during the refresh, so " +
                        "nothing new was saved. Showing last known prices."
                feedsOff ->
                    "Price feeds are off for your holdings. Turn a " +
                        "source on in Privacy centre — bulk files send " +
                        "nothing about you."
                blockedNoConsent && succeeded.isEmpty() ->
                    "Price feeds are off. Allow them in Privacy centre — bulk files send nothing about you."
                succeeded.isNotEmpty() && failed.isEmpty() && updated > 0 ->
                    "Prices updated for $updated holding${if (updated == 1) "" else "s"}."
                succeeded.isNotEmpty() && failed.isEmpty() &&
                    historyUpdated > 0 ->
                    "Price history updated for $historyUpdated sold-out " +
                        "holding${if (historyUpdated == 1) "" else "s"}. " +
                        "Showing last known holding prices."
                succeeded.isNotEmpty() && failed.isEmpty() &&
                    consideredIds.isNotEmpty() && unmatched == 0 ->
                    "Prices are already up to date."
                succeeded.isNotEmpty() && failed.isEmpty() &&
                    FeedSource.BENCHMARK_NIFTY50 in succeeded ->
                    "Benchmark history updated. Showing last known holding prices."
                succeeded.isNotEmpty() && updated == 0 &&
                    historyUpdated == 0 ->
                    "No matching prices found. Showing last known prices."
                succeeded.isNotEmpty() ->
                    "Some prices updated ($updated holdings). ${failed.joinToString { it.displayName }} could not be reached — older prices kept."
                failed.isNotEmpty() ->
                    "Could not reach price sources. Showing last known prices."
                instruments.isEmpty() -> "No holdings to price yet."
                else -> "No matching prices found. Showing last known prices."
            }
            // Per-source matched/unmatched for Data Health. Targets
            // are each source's own held candidate set this pass
            // (bulk funds/equities, fallback subsets), matched by a
            // usable price from that source stored or written, so a
            // source that was blocked or failed honestly shows its
            // targets as unmatched; consent state is shown beside it.
            val usableBySource = prices
                .filter { !it.asOf.isBefore(usableFrom) }
                .groupBy(
                    { runCatching { FeedSource.valueOf(it.source) }.getOrNull() },
                    { it.instrumentId },
                )
                .mapValues { (_, ids) -> ids.toSet() }
            fun storedUsable(source: FeedSource): Set<UUID> =
                context.existingBySource?.entries
                    ?.filter { (_, bySource) ->
                        bySource[source]?.any { date ->
                            !date.isBefore(usableFrom) &&
                                !date.isAfter(today)
                        } == true
                    }
                    ?.map { it.key }?.toSet() ?: emptySet()
            val targetsBySource: Map<FeedSource, List<UUID>> = mapOf(
                FeedSource.AMFI_NAV to funds.filter { isHeld(it.id) }
                    .map { it.id },
                FeedSource.NSE_BHAVCOPY to equities.filter { isHeld(it.id) }
                    .map { it.id },
                FeedSource.BSE_BHAVCOPY to bseCandidates
                    .filter { isHeld(it.id) }.map { it.id },
                FeedSource.NPS_NAV to npsInstruments.filter { isHeld(it.id) }
                    .map { it.id },
                FeedSource.MFAPI_HISTORY to unpricedFunds
                    .filter { isHeld(it.id) }.map { it.id },
                FeedSource.YAHOO_CHART to unpricedEquities
                    .filter { isHeld(it.id) }.map { it.id },
                FeedSource.BENCHMARK_NIFTY50 to if (fetchBenchmark) {
                    listOf(NiftyBenchmark.INSTRUMENT_ID)
                } else {
                    emptyList()
                },
            )
            val perSource = if (revokedMidRefresh) {
                emptyMap()
            } else {
                targetsBySource
                    .filterValues { it.isNotEmpty() }
                    .mapValues { (source, targets) ->
                        val priced = (usableBySource[source] ?: emptySet()) +
                            storedUsable(source)
                        val matched = targets.count { it in priced }
                        SourceMatchStats(
                            matched = matched,
                            unmatched = targets.size - matched,
                        )
                    }
            }
            PriceRefreshResult(
                updatedInstruments = updated,
                sourcesSucceeded = succeeded,
                sourcesFailed = failed,
                blockedNoConsent = revokedMidRefresh ||
                    (blockedNoConsent && succeeded.isEmpty()),
                historyUpdatedInstruments = historyUpdated,
                feedsOff = feedsOff,
                unmatchedInstruments = unmatched,
                perSource = perSource,
                message = message + historyNote + unmatchedNote,
            )
        }

    companion object {
        val IST: ZoneId = ZoneId.of("Asia/Kolkata")
        const val MAX_MFAPI_LOOKUPS = 50
        const val MAX_YAHOO_LOOKUPS = 50
        /**
         * Total bulk-file requests per pass (walk-backs + gap-fill).
         * Worst legitimate pass: AMFI 1 + NSE walk ~6 + BSE walk ~6
         * leaves ~15 for gap-fill; the rest continues after the gap
         * cooldown, with no-data/covered progress persisted.
         */
        const val MAX_BULK_REQUESTS_PER_PASS = 28
        /** Gap-fill pause after errors / empty files / budget cap. */
        val GAP_COOLDOWN: Duration = Duration.ofHours(6)
        /** Chavanni DEFAULT_GAP_FILL_DAYS. */
        const val GAP_FILL_DAYS = 14L
        /** First-price Yahoo history window, years. */
        const val HISTORY_YEARS = 10L
    }
}

/** Room wiring shared by manual refresh and the WorkManager worker. */
object PriceRefreshRunner {

    /**
     * One refresh pass at a time process-wide: a manual refresh and
     * the WorkManager worker must never fetch/write concurrently
     * (double bulk requests, feed-state write-back races). The
     * second caller waits, then runs its own pass with fresh state.
     */
    // Shared with bulk-sync recognition: a bulk sync's
    // recognition/registry pass and a price-refresh pass must
    // never write instruments/registry concurrently.
    private val runMutex = FeedRecognitionLock.mutex

    /** Disclosure shown when the legacy consent trap is repaired. */
    const val CONSENT_TRAP_REPAIR_MESSAGE: String =
        "Price feed defaults were restored: an older version had " +
            "left only one source on. You can switch any source off " +
            "again in Privacy centre."

    /**
     * One-time repair of the legacy consent trap (GRANTED with
     * exactly one source on and every other default-on source
     * explicitly off — the old single-switch grant pattern).
     * Enables the defaults once, records the repair in feed_state
     * as the disclosure/audit record, and never repeats: a user who
     * later switches sources off deliberately stays off. Returns
     * true only when this call performed the repair.
     */
    suspend fun repairLegacyConsentTrap(db: HomefolioDatabase): Boolean =
        runMutex.withLock { repairLegacyConsentTrapLocked(db) }

    private suspend fun repairLegacyConsentTrapLocked(
        db: HomefolioDatabase,
    ): Boolean {
        val consent = readConsent(db)
        if (!consent.hasLegacyConsentTrapSignature()) return false
        val alreadyRepaired = runCatching {
            db.feedStateDao().get(FeedStateKeys.CONSENT_TRAP_REPAIRED_AT)
        }.getOrNull() != null
        if (alreadyRepaired) return false
        val now = Instant.now()
        val repaired = consent.repairedLegacyConsentTrap()
        db.withTransaction {
            // Re-check inside the transaction: a toggle landing
            // between the read and here must not be overwritten.
            val current = readConsent(db)
            if (!current.hasLegacyConsentTrapSignature()) {
                return@withTransaction
            }
            repaired.toggles.forEach { (source, enabled) ->
                db.settingsDao().upsertFeedToggle(
                    FeedSourceToggleEntity(source.name, enabled, now),
                )
            }
            db.feedStateDao().upsert(
                FeedStateEntity(
                    FeedStateKeys.CONSENT_TRAP_REPAIRED_AT,
                    now.toString(),
                    now,
                ),
            )
        }
        // Verify the repair actually landed (signature gone).
        return !readConsent(db).hasLegacyConsentTrapSignature()
    }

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

    suspend fun run(
        db: HomefolioDatabase,
        importTriggered: Boolean = false,
    ): PriceRefreshResult = runMutex.withLock {
        val repairedTrap = runCatching {
            repairLegacyConsentTrapLocked(db)
        }.getOrDefault(false)
        val consent = readConsent(db)
        // Held instruments always; sold-out matter instruments only
        // on import-triggered passes (see matter set below), so they
        // never consume lookup caps on routine refreshes. Quantity
        // comes from the FIFO projection (open holdings, qty > 0). If
        // projection itself fails, fall back to all instruments rather
        // than pricing nothing.
        val allInstruments = db.instrumentDao().observeAllSnapshot()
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
        val events = runCatching {
            db.ledgerEventDao().getAll().map { it.toDomain() }
        }.getOrDefault(emptyList())
        val heldIds: Set<UUID>? = runCatching {
            // Same projection as Holdings: intraday netting and
            // PAN pooling decide what is actually held.
            val context = ProjectionContext.from(
                allInstruments,
                db.accountDao().getAllSnapshot().map { it.toDomain() },
            )
            HoldingsProjector.project(events, context = context).holdings
                .filter { it.quantity.signum() > 0 }
                .map { it.key.instrumentId }
                .toSet()
        }.getOrNull()
        // Matter set (Chavanni instruments_that_matter): every
        // instrument with a ledger event, sold-out included — its
        // history still feeds XIRR/TWR. Priced on import-triggered
        // passes only; manual/worker/app-open passes price held
        // instruments so sold-out rows never consume lookup caps.
        val matterIds = events.map { it.meta.instrumentId }.toSet()
        val firstEventDates = events
            .mapNotNull { event ->
                event.meta.businessDate?.let { event.meta.instrumentId to it }
            }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, dates) -> dates.min() }
        val instrumentEntities = db.instrumentDao().observeAllSnapshot()
            .filter { it.id != NiftyBenchmark.INSTRUMENT_ID }
        val instruments = instrumentEntities
            .filter { entity ->
                when {
                    heldIds == null -> true
                    importTriggered ->
                        entity.id in heldIds || entity.id in matterIds
                    else -> entity.id in heldIds
                }
            }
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
        val symbolExchanges = instrumentEntities
            .mapNotNull { entity ->
                entity.symbolExchange?.takeIf { it.isNotBlank() }
                    ?.let { entity.id to it }
            }
            .toMap()
        // Benchmark observations cache in the prices table, whose FK
        // needs the synthetic instrument row to exist first. It carries
        // no ledger events and is excluded from holdings/instrument lists
        // in RoomPortfolioDataSource. It must carry NO identifiers:
        // the proxy fund's real ISIN/scheme on this placeholder
        // collided with (unique ISIN) and absorbed a genuine
        // holding of that fund. Heal rows written before this.
        runCatching {
            val existingBenchmark =
                db.instrumentDao().getById(NiftyBenchmark.INSTRUMENT_ID)
            if (existingBenchmark != null &&
                (existingBenchmark.isin != null ||
                    existingBenchmark.schemeCode != null ||
                    existingBenchmark.symbol != null ||
                    existingBenchmark.symbolExchange != null)
            ) {
                db.instrumentDao().update(
                    existingBenchmark.copy(
                        isin = null,
                        schemeCode = null,
                        symbol = null,
                        symbolExchange = null,
                        updatedAt = Instant.now(),
                    ),
                )
            }
        }
        if (consent.canFetch(FeedSource.BENCHMARK_NIFTY50)) {
            val now = Instant.now()
            runCatching {
                db.instrumentDao().insertAllIgnore(
                    listOf(
                        Instrument(
                            id = NiftyBenchmark.INSTRUMENT_ID,
                            assetClass = AssetClass.OTHER,
                            name = NiftyBenchmark.DISPLAY_NAME,
                            isin = null,
                            schemeCode = null,
                        ).toEntity(now, now),
                    ),
                )
            }
        }
        // Incremental benchmark fetch: overlap a week behind the newest
        // cached observation; a cold cache gets the full history window.
        val storedPrices = runCatching {
            db.priceDao().getAllSnapshot()
        }.getOrDefault(emptyList())
        val latestBenchmarkDate = storedPrices
            .filter { it.instrumentId == NiftyBenchmark.INSTRUMENT_ID }
            .maxOfOrNull { it.asOf }
        val existingPriceDates = storedPrices
            .groupBy({ it.instrumentId }, { it.asOf })
            .mapValues { (_, dates) -> dates.toSet() }
        val existingBySource = storedPrices
            .mapNotNull { price ->
                runCatching { FeedSource.valueOf(price.source) }.getOrNull()
                    ?.let { source -> Triple(price.instrumentId, source, price.asOf) }
            }
            .groupBy({ it.first }, { it.second to it.third })
            .mapValues { (_, pairs) ->
                pairs.groupBy({ it.first }, { it.second })
                    .mapValues { (_, dates) -> dates.toSet() }
            }
        val feedState = runCatching {
            FeedStateCodec.decode(
                db.feedStateDao().getAllSnapshot()
                    .associate { it.key to it.value },
            )
        }.getOrDefault(FeedStateSnapshot())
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
            writeIdentifierBackfills = { backfills ->
                val at = Instant.now()
                db.withTransaction {
                    backfills.forEach { (id, backfill) ->
                        backfill.schemeCode?.let { code ->
                            db.instrumentDao().updateSchemeCode(id, code, at)
                        }
                        backfill.symbol?.let { symbol ->
                            db.instrumentDao().updateSymbolIfMissing(
                                id, symbol, backfill.symbolExchange, at,
                            )
                        }
                    }
                }
            },
            writeIsinRegistry = { entries ->
                // Merge with stored rows in Chavanni source order, then
                // upsert; recognition backfill runs after the pass.
                val existing = db.bulkDao().getAllRegistry()
                    .map { it.toEntry() }
                    .groupBy { it.isin.uppercase(Locale.ROOT) }
                val merged = entries.groupBy {
                    it.isin.uppercase(Locale.ROOT)
                }.mapNotNull { (isin, fresh) ->
                    mergeRegistryEntries(fresh + existing[isin].orEmpty())
                }
                val at = Instant.now()
                db.withTransaction {
                    for (chunk in merged.chunked(500)) {
                        db.bulkDao().upsertRegistry(
                            chunk.map { it.toEntity(at) },
                        )
                    }
                }
            },
            writeSectorCaps = { fills ->
                val at = Instant.now()
                db.withTransaction {
                    for ((id, fill) in fills) {
                        db.instrumentDao().backfillSectorCap(
                            id, fill.first, fill.second, at,
                        )
                    }
                }
            },
            writeDisclosureMeta = { byIsin ->
                db.withTransaction {
                    for ((isin, meta) in byIsin) {
                        if (meta.sector == null && meta.marketCap == null) {
                            continue
                        }
                        db.bulkDao().backfillDisclosureMeta(
                            isin, meta.sector, meta.marketCap,
                        )
                    }
                }
            },
            existingPriceDates = existingPriceDates,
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
            context = PriceRefreshContext(
                existingBySource = existingBySource,
                firstEventDates = firstEventDates,
                heldIds = heldIds ?: matterIds,
                symbolExchanges = symbolExchanges,
                feedState = feedState,
                writeFeedState = { snapshot ->
                    val at = Instant.now()
                    db.withTransaction {
                        db.feedStateDao().upsertAll(
                            FeedStateCodec.encode(snapshot).map { (key, value) ->
                                FeedStateEntity(key, value, at)
                            },
                        )
                    }
                },
                importTriggered = importTriggered,
            ),
        )
        val result = refresher.refresh(instruments, consent)
        // Registry facts learned this pass heal unknown-ISIN
        // instruments without re-import (fill-only backfills).
        runCatching {
            BulkSyncRunner.recognitionBackfill(db, alreadyLocked = true)
        }
        if (repairedTrap) {
            result.copy(
                message = CONSENT_TRAP_REPAIR_MESSAGE + " " + result.message,
            )
        } else {
            result
        }
    }

    private fun RequestLogEntry.toLogEntity(): RequestLogEntity = RequestLogEntity(
        id = UUID.randomUUID(),
        timestamp = timestamp,
        source = source.name,
        purpose = purpose.name,
        identifiersSent = (
            identifiersSent.map { identifier ->
                when (identifier) {
                    SentIdentifier.NoneBulk ->
                        RequestLogEntity.IDENTIFIERS_NONE_BULK
                    is SentIdentifier.SchemeCode ->
                        "SCHEME:${identifier.code}"
                    is SentIdentifier.Symbol ->
                        "SYMBOL:${identifier.symbol}"
                }
            } + listOfNotNull(finalHost?.let { "HOST:$it" })
            ).joinToString(","),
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
